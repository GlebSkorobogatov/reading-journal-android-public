"""Run the F-15 diagnostic cases and capture emulator state without changing it."""
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
import os
from pathlib import Path
import re
import signal
import subprocess
import sys
from threading import Thread
import xml.etree.ElementTree as ET


EVIDENCE = Path('targeted-evidence')
JUNIT = Path('app/build/outputs/androidTest-results/connected/debug')
RUN_TIMEOUT = 18 * 60  # Leave time for diagnostics and artifact upload.
LOGCAT = (
    'adb', 'logcat', '-b', 'main', '-b', 'system', '-b', 'events', '-b', 'crash',
    '-T', '1', '-v', 'threadtime', '-s', 'TestRunner:I', 'UI03Test:I', 'am_anr:I',
    'am_focus_activity:I', 'wm_set_resumed_activity:I', 'input_focus:I',
    'UiModeManager:I', 'UiModeManagerService:I', 'AndroidRuntime:E',
    'ActivityManager:I', 'WindowManager:I',
)


def adb(*args):
    return subprocess.check_output(
        ('adb', *args), stderr=subprocess.STDOUT, text=True, errors='replace', timeout=6
    ).strip()


def snapshot(label):
    queries = (
        (('cmd', 'uimode', 'night'), None),
        (('dumpsys', '-t', '4', 'uimode'), r'uimode|night|twilight'),
        (('dumpsys', '-t', '4', 'window'), r'mCurrentFocus|mFocusedApp|mTopFocusedDisplay|ANR|not responding'),
        (('dumpsys', '-t', '4', 'activity', 'activities'), r'ResumedActivity|mLastPausedActivity|launcher3'),
    )
    with (EVIDENCE / f'{label}.txt').open('w', buffering=1) as output:
        print(datetime.now(timezone.utc).isoformat(), file=output)
        for args, pattern in queries:
            print(f'\n$ adb shell {" ".join(args)}', file=output)
            try:
                lines = adb('shell', *args).splitlines()
                selected = [line for line in lines if not pattern or re.search(pattern, line, re.I)]
                print('\n'.join(selected) or '(no matching fields)', file=output)
            except (OSError, subprocess.SubprocessError) as error:
                print(error, file=output)


def record_logcat(stream, snapshots):
    captured = set()
    with (EVIDENCE / 'logcat.txt').open('w', buffering=1) as output:
        for line in stream:
            if re.search(r'\b(?:ActivityManager|WindowManager)\s*:', line) and not re.search(
                r'launcher3|not responding|\bANR\b|focus|ru\.gleb\.readingjournal', line, re.I
            ):
                continue
            output.write(line)
            if re.search(r'\bTestRunner\s*:\s*started:', line):
                (EVIDENCE / 'last-test-start.txt').write_text(line)
            failure = re.search(r'\b(?:TestRunner\s*:\s*failed:|am_anr\s*:)\s*(.*)', line)
            if failure and failure.group(1) not in captured and len(captured) < 4:
                captured.add(failure.group(1))
                snapshots.submit(snapshot, f'failure-event-{len(captured)}')


def stop(process, group=False):
    if process.poll() is not None:
        return
    if group:
        try:
            os.killpg(process.pid, signal.SIGTERM)
        except ProcessLookupError:
            pass
    else:
        process.terminate()
    try:
        process.wait(timeout=8)
    except subprocess.TimeoutExpired:
        if group:
            os.killpg(process.pid, signal.SIGKILL)
        else:
            process.kill()
        process.wait()


def run(tests):
    EVIDENCE.mkdir(exist_ok=True)
    sdk = adb('shell', 'getprop', 'ro.build.version.sdk')
    (EVIDENCE / 'device.txt').write_text(f'{sdk}\n{adb("shell", "getprop", "ro.build.fingerprint")}\n')
    if sdk != os.environ['TARGET_API']:
        raise SystemExit(f'Expected API {os.environ["TARGET_API"]}, booted API {sdk}.')

    start = EVIDENCE / 'last-test-start.txt'
    start.write_text('No AndroidJUnitRunner test-start event recorded.\n')
    command = (
        './gradlew', ':app:connectedDebugAndroidTest', '--console=plain',
        '-Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true',
        '-Pandroid.testInstrumentationRunnerArguments.class=' + ','.join(tests),
    )
    with ThreadPoolExecutor(max_workers=1) as snapshots, subprocess.Popen(
        LOGCAT, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors='replace'
    ) as logcat:
        listener = Thread(target=record_logcat, args=(logcat.stdout, snapshots))
        listener.start()
        try:
            snapshot('before')
            with (EVIDENCE / 'gradle.txt').open('w') as log, subprocess.Popen(
                command, stdout=log, stderr=subprocess.STDOUT, start_new_session=True,
            ) as gradle:
                try:
                    status = gradle.wait(timeout=RUN_TIMEOUT)
                except subprocess.TimeoutExpired:
                    print(f'Gradle exceeded {RUN_TIMEOUT // 60} minutes.', flush=True)
                    snapshot('timeout')
                    status = 124
                finally:
                    stop(gradle, group=True)
            if status != 124:
                snapshot('after')
        finally:
            stop(logcat)
            listener.join()
        print('Last AndroidJUnitRunner start:', start.read_text().strip())
        print('Gradle output (last 60 lines):')
        print('\n'.join((EVIDENCE / 'gradle.txt').read_text(errors='replace').splitlines()[-60:]))
    return status


def verify(tests):
    reports = sorted(JUNIT.rglob('TEST-*.xml'))
    if not reports:
        raise SystemExit(f'No JUnit XML in {JUNIT}. Check emulator setup and the Gradle/test-start logs.')
    observed = Counter()
    for report in reports:
        for case in ET.parse(report).iter('testcase'):
            method = f"{case.get('classname')}#{case.get('name')}"
            observed[method] += 1
            status = 'PASS'
            if case.find('skipped') is not None:
                status = 'NOT RUN (JUnit skipped)'
            if case.find('failure') is not None or case.find('error') is not None:
                status = 'FAIL'
            print(f'{status} {method}')

    expected = Counter(tests)
    if observed != expected:
        raise SystemExit(f'JUnit membership mismatch. Missing: {expected - observed}. '
                         f'Unexpected or duplicated: {observed - expected}.')
    print(f'Exact JUnit membership verified for {len(tests)} method(s).')


if __name__ == '__main__':
    methods = os.environ['TARGET_TESTS'].splitlines()
    if len(set(methods)) != len(methods) or len(methods) != int(os.environ['TARGET_TEST_COUNT']):
        raise SystemExit('Invalid targeted test list.')
    if sys.argv[1:] == ['run']:
        raise SystemExit(run(methods))
    if sys.argv[1:] == ['verify']:
        verify(methods)
    else:
        raise SystemExit('Specify run or verify.')
