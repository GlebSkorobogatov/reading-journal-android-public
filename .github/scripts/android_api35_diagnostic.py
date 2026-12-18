"""Run and validate the one-emulator Android 15 diagnostic."""
from collections import Counter
from pathlib import Path
import subprocess
import sys
import xml.etree.ElementTree as ET

PACKAGE = "ru.gleb.readingjournal"
METHODS = (
    (f"{PACKAGE}.LocalLibraryFlowTest", "localReviewUsesSelectedCycleAndLibraryKeepsLatestRatedCycle"),
    (f"{PACKAGE}.LocalLibraryFlowTest", "xpFromTheLauncherFollowsTodayEditAndDeletionWithoutReplayingNotices"),
    (f"{PACKAGE}.ReadingRecordFlowTest", "mapAddEditAndDeleteUpdateTheSameHistoryWithConfirmation"),
)
EVIDENCE = Path("app/build/api35-flow-evidence")
RESULTS = Path("app/build/outputs/androidTest-results/connected/debug")


def capture(command, path):
    try:
        with path.open("wb") as output:
            subprocess.run(command, stdout=output, stderr=subprocess.PIPE, timeout=20, check=True)
        return True
    except (OSError, subprocess.SubprocessError) as error:
        path.unlink(missing_ok=True)
        path.with_suffix(path.suffix + ".unavailable.txt").write_text(f"{error}\n")
        return False


def run():
    EVIDENCE.mkdir(parents=True, exist_ok=True)
    sdk = subprocess.check_output(("adb", "shell", "getprop", "ro.build.version.sdk"), text=True).strip()
    if sdk != "35":
        raise SystemExit(f"Expected a single API 35 emulator, adb reported {sdk!r}")
    capture(("adb", "shell", "wm size && wm density && getprop ro.build.fingerprint"), EVIDENCE / "display.txt")
    selectors = ",".join(f"{cls}#{method}" for cls, method in METHODS)
    command = (
        "./gradlew", ":app:connectedDebugAndroidTest", "--console=plain",
        "-Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true",
        f"-Pandroid.testInstrumentationRunnerArguments.class={selectors}",
    )
    with (EVIDENCE / "trace.log").open("wb") as trace, subprocess.Popen(
        ("adb", "logcat", "-T", "1", "-v", "threadtime", "-s", "Api35FlowEvidence:I", "TestRunner:I"),
        stdout=trace,
        stderr=subprocess.STDOUT,
    ) as logcat:
        try:
            with (EVIDENCE / "gradle.log").open("w", buffering=1) as output, subprocess.Popen(
                command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
            ) as gradle:
                for line in gradle.stdout:
                    output.write(line)
                    print(line, end="", flush=True)
                status = gradle.wait()
            if status:
                capture(("adb", "exec-out", "screencap", "-p"), EVIDENCE / "runner-failure.png")
                capture(("adb", "exec-out", "run-as", PACKAGE, "tar", "-C", "files",
                         "-cf", "-", "api35-flow-evidence"), EVIDENCE / "per-test-screenshots.tar")
        finally:
            logcat.terminate()
            try:
                logcat.wait(timeout=5)
            except subprocess.TimeoutExpired:
                logcat.kill()
                logcat.wait()
    return status


def verify(directory):
    expected = Counter(METHODS)
    actual = Counter()
    unsuccessful = []
    paths = sorted(directory.rglob("TEST-*.xml"))
    for path in paths:
        root = ET.parse(path).getroot()
        if root.tag not in ("testsuite", "testsuites"):
            raise SystemExit(f"Unsupported JUnit root {root.tag} in {path}")
        for case in root.iter("testcase"):
            identity = (case.get("classname"), case.get("name"))
            actual[identity] += 1
            for outcome in ("failure", "error", "skipped"):
                if case.find(outcome) is not None:
                    unsuccessful.append((identity, outcome))
        suites = list(root.iter("testsuite"))
        if not suites:
            raise SystemExit(f"No JUnit suites in {path}")
        aggregates = [root, *suites] if root.tag == "testsuites" else suites
        for suite in aggregates:
            declared = suite.get("tests")
            if declared is not None and int(declared) != len(list(suite.iter("testcase"))):
                raise SystemExit(f"Inconsistent declared JUnit count in {path}")
            for count in ("failures", "errors", "skipped", "disabled"):
                if int(suite.get(count, "0")):
                    unsuccessful.append((path.name, f"{count}={suite.get(count)}"))
    if actual != expected:
        raise SystemExit(f"JUnit membership mismatch: missing={dict(expected - actual)}, extra={dict(actual - expected)}")
    print(f"JUnit membership verified: exactly {sum(actual.values())} requested methods, each once")
    if unsuccessful:
        raise SystemExit(f"Unsuccessful JUnit outcomes: {unsuccessful}")
    print("JUnit: 3 passed, 0 failed, 0 skipped")


if __name__ == "__main__":
    if sys.argv[1:] == ["run"]:
        raise SystemExit(run())
    if sys.argv[1:] == ["verify"]:
        verify(RESULTS)
    else:
        raise SystemExit("Usage: android_api35_diagnostic.py run|verify")
