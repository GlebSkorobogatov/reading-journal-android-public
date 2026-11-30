"""Run the existing instrumentation suite and retain bounded failure evidence."""
from concurrent.futures import ThreadPoolExecutor
import os
from pathlib import Path
import subprocess
import sys
import threading


PACKAGE = 'ru.gleb.readingjournal'
GRADLE = ('./gradlew', ':app:connectedDebugAndroidTest',
          '-Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true')


def capture(command, path, timeout=12):
    try:
        with path.open('wb') as output:
            subprocess.run(command, stdout=output, stderr=subprocess.STDOUT,
                           timeout=timeout, check=True)
    except (OSError, subprocess.SubprocessError) as failure:
        path.with_suffix(path.suffix + '.error.txt').write_text(f'{failure}\n')


def screenshot_archive(archive):
    with archive.open('wb') as output:
        subprocess.run(('adb', 'exec-out', 'run-as', PACKAGE, 'tar', '-C', 'files', '-cf', '-', 'screenshots'),
                       stdout=output, timeout=18, check=True)


def collect(directory):
    directory.mkdir(parents=True, exist_ok=True)
    commands = {
        'logcat.txt': ('adb', 'logcat', '-d', '-v', 'threadtime', '-t', '3500'),
        'activities.txt': ('adb', 'shell', 'dumpsys', 'activity', 'activities'),
        'windows.txt': ('adb', 'shell', 'dumpsys', 'window', 'windows'),
        'input-method.txt': ('adb', 'shell', 'dumpsys', 'input_method'),
        'threads.txt': ('adb', 'shell', 'ps', '-A', '-T'),
        'android-memory.txt': ('adb', 'shell', 'cat', '/proc/meminfo'),
        'emulator.txt': ('adb', 'shell', 'getprop', 'ro.build.fingerprint'),
        'display.txt': ('adb', 'shell', 'wm size; wm density; settings get system font_scale'),
        'runner.txt': ('sh', '-c', 'nproc; free -m; df -h .; ps -eo pid,ppid,pcpu,pmem,stat,comm --sort=-pcpu | head -20'),
        'screen.png': ('adb', 'exec-out', 'screencap', '-p'),
    }
    with ThreadPoolExecutor(max_workers=len(commands)) as workers:
        for name, command in commands.items():
            workers.submit(capture, command, directory / name)
    # The test watchdog writes its JVM stacks while the host captures the system state.
    try:
        screenshot_archive(directory / 'test-evidence.tar')
    except (OSError, subprocess.SubprocessError) as failure:
        (directory / 'test-evidence-error.txt').write_text(f'{failure}\n')


def watch_progress(stream, output):
    with (output / 'ui03-test-progress.log').open('w', buffering=1) as trace:
        recorded_stall = False
        for line in stream:
            trace.write(line)
            if ' STALL ' in line and not recorded_stall:
                recorded_stall = True
                trace.flush()
                collect(output / 'stall')


def run_android_tests(command, build):
    diagnostics = build / 'android-diagnostics'
    diagnostics.mkdir(parents=True, exist_ok=True)
    with subprocess.Popen(('adb', 'logcat', '-T', '1', '-v', 'threadtime', '-s', 'UI03Test:I'),
                          stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True) as logcat:
        monitor = threading.Thread(target=watch_progress, args=(logcat.stdout, diagnostics), daemon=True)
        monitor.start()
        try:
            with (build / 'connected-debug.log').open('w', buffering=1) as log, subprocess.Popen(
                command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
            ) as suite:
                for line in suite.stdout:
                    log.write(line)
                    print(line, end='', flush=True)
                status = suite.wait()
            if status:
                collect(diagnostics / 'failure')
        finally:
            if logcat.poll() is None:
                logcat.terminate()
            try:
                logcat.wait(timeout=5)
            except subprocess.TimeoutExpired:
                logcat.kill()
            monitor.join(timeout=35)

    evidence = build / 'emulator-screenshots'
    evidence.mkdir(parents=True, exist_ok=True)
    archive = build / 'screenshots.tar'
    try:
        screenshot_archive(archive)
        subprocess.run(('tar', '-xf', archive, '-C', evidence), timeout=15, check=True)
    except (OSError, subprocess.SubprocessError) as failure:
        print(f'Could not extract Android screenshots: {failure}', file=sys.stderr)
        return status or 1
    return status


if __name__ == '__main__':
    raise SystemExit(run_android_tests(sys.argv[1:] or GRADLE, Path(os.environ.get('ANDROID_TEST_BUILD_DIR', 'app/build'))))
