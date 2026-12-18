"""Run and verify the F-15 CI #45 diagnostic on a single emulator."""
import argparse
from collections import Counter
from pathlib import Path
from queue import Empty, Queue
import re
import subprocess
import sys
import threading
import time
import xml.etree.ElementTree as ET

from run_android_instrumentation import GRADLE, PACKAGE, capture, collect


BUILD = Path('app/build')
DIAGNOSTICS = BUILD / 'android-diagnostics'
RESULTS = BUILD / 'outputs/androidTest-results/connected/debug'
TRACE = DIAGNOSTICS / 'test-runner.log'
STALL_SECONDS = 120
RESTORE = f'{PACKAGE}.LocalLibraryFlowTest#restorePickerAndUnreadableDocumentLeaveTheLocalLibraryUntouched'
CASES = {
    '35': (
        f'{PACKAGE}.LocalAnalyticsFlowTest#actualPeriodsAndCalendarEditUseOneRoomSnapshotThroughMainActivity',
        f'{PACKAGE}.LocalAnalyticsFlowTest#emptyLibraryHasNoDemoFiguresOrExamples',
        f'{PACKAGE}.LocalAnalyticsFlowTest#coldCatalogHasOneGlobalLevelAndDatedSourcesAcrossPeriodChanges',
        RESTORE,
        f'{PACKAGE}.LocalLibraryFlowTest#localNotesSearchCopyDiscardAndConfirmedDeletionThroughLauncher',
    ),
    '26': (
        RESTORE,
        f'{PACKAGE}.LocalLibraryFlowTest#xpFromTheLauncherFollowsTodayEditAndDeletionWithoutReplayingNotices',
    ),
    '26-remaining': (
        f'{PACKAGE}.BookScreenTest#rotationAndFontScalesKeepTheBookAndTheFullTabLabels',
        f'{PACKAGE}.LocalLibraryFlowTest#localReviewUsesSelectedCycleAndLibraryKeepsLatestRatedCycle',
        f'{PACKAGE}.PreviewRenderTest#previewContentAndThemeSurviveActivityRecreation',
        f'{PACKAGE}.PreviousPagesIntegrationTest#previousRangeRequiresExplicitSaveOnTheOfferedEditionAndAnExactDay',
        f'{PACKAGE}.ReadingRecordFlowTest#mapAddEditAndDeleteUpdateTheSameHistoryWithConfirmation',
    ),
}
EVENT = re.compile(r'^\S+\s+\S+\s+(\d+)\s+\d+\s+I TestRunner:\s+(started|finished): (\w+)\(([\w.$]+)\)')


def read_trace(stream, events):
    with TRACE.open('w', buffering=1) as trace:
        for line in stream:
            trace.write(line)
            events.put(line)


def watch(events, stopped):
    active = None
    while not stopped.is_set():
        try:
            line = events.get(timeout=1)
        except Empty:
            line = ''
        if event := EVENT.match(line):
            pid, state, method, cls = event.groups()
            active = (pid, f'{cls}#{method}', time.monotonic()) if state == 'started' else None
        if active is None:
            continue
        pid, name, started = active
        if 'UI03Test:' in line and ' STALL ' in line:
            reason = 'test watchdog'
        elif time.monotonic() - started >= STALL_SECONDS:
            reason = 'host observed a test start without a finish'
        else:
            continue
        output = DIAGNOSTICS / 'stall'
        output.mkdir(parents=True, exist_ok=True)
        (output / 'trigger.txt').write_text(f'{reason}: {name} (pid {pid})\n')
        capture(('adb', 'shell', 'debuggerd', '-j', pid), output / 'android-java-threads.txt', timeout=8)
        collect(output)
        return


def run(api):
    DIAGNOSTICS.mkdir(parents=True, exist_ok=True)
    events = Queue()
    stopped = threading.Event()
    with subprocess.Popen(('adb', 'logcat', '-T', '1', '-v', 'threadtime', '-s', 'TestRunner:I', 'UI03Test:I'),
                          text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT) as logcat:
        reader = threading.Thread(target=read_trace, args=(logcat.stdout, events), daemon=True)
        monitor = threading.Thread(target=watch, args=(events, stopped), daemon=True)
        reader.start()
        monitor.start()
        try:
            selected = ','.join(CASES[api])
            command = ('timeout', '--kill-after=15s', '10m', *GRADLE,
                       f'-Pandroid.testInstrumentationRunnerArguments.class={selected}')
            with (BUILD / 'connected-debug.log').open('w', buffering=1) as output, subprocess.Popen(
                command, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
            ) as suite:
                for line in suite.stdout:
                    output.write(line)
                    print(line, end='', flush=True)
                status = suite.wait()
            if status:
                collect(DIAGNOSTICS / 'failure')
        finally:
            stopped.set()
            logcat.terminate()
            try:
                logcat.wait(timeout=5)
            except subprocess.TimeoutExpired:
                logcat.kill()
            reader.join(timeout=5)
            monitor.join(timeout=45)
    return status


def verify(api):
    expected = CASES[api]
    status = subprocess.run((sys.executable, str(Path(__file__).with_name('verify_test_results.py')),
                             str(RESULTS), '--minimum', str(len(expected)), '--diagnostic-log',
                             str(BUILD / 'connected-debug.log'))).returncode
    actual = Counter()
    try:
        for path in sorted(RESULTS.rglob('TEST-*.xml')):
            for case in ET.parse(path).getroot().iter('testcase'):
                actual[f'{case.get("classname")}#{case.get("name")}'] += 1
    except ET.ParseError as error:
        print(f'Incomplete JUnit XML: {error}')
        return 1
    missing = list((Counter(expected) - actual).elements())
    unexpected = list((actual - Counter(expected)).elements())
    print(f'JUnit missing: {missing}; unexpected or duplicated: {unexpected}')

    events = [match.groups() for line in TRACE.read_text(errors='replace').splitlines()
              if (match := EVENT.match(line))] if TRACE.is_file() else []
    starts = tuple(f'{cls}#{method}' for _, state, method, cls in events if state == 'started')
    finishes = tuple(f'{cls}#{method}' for _, state, method, cls in events if state == 'finished')
    pids = sorted({pid for pid, _, _, _ in events})
    print(f'TestRunner PIDs: {pids}\nStarted in order: {starts}\nFinished in order: {finishes}')
    if api == '35' and (starts != expected or finishes != expected or len(pids) != 1):
        print('API 35 sequence unconfirmed: expected all five methods, in order, in one process.')
        return 1
    if status or missing or unexpected:
        return 1
    print(f'PASS: exact API {api} JUnit set ({len(expected)} tests)')
    return 0


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('action', choices=('run', 'verify'))
    parser.add_argument('api', choices=CASES)
    args = parser.parse_args()
    raise SystemExit(run(args.api) if args.action == 'run' else verify(args.api))
