"""Run one API 36 group and reconcile its JUnit with the pinned inventory."""

import argparse
from collections import Counter, deque
from concurrent.futures import ThreadPoolExecutor
import os
from pathlib import Path
import re
import subprocess
import threading
import xml.etree.ElementTree as ET


HERE = Path(__file__).resolve().parent
GROUP_SIZES = {"early": 95, "late": 173}
BUILD = Path("app/build")
RESULTS = BUILD / "outputs/androidTest-results/connected/debug"
DIAGNOSTICS = BUILD / "api36-diagnostic"
ANR = re.compile(r"\bam_anr\s*:|\bActivityManager\s*:\s*ANR in\b|Application Not Responding:", re.I)
TEST_EVENT = re.compile(r"\bTestRunner:\s*(started|finished):\s*(\w+)\(([^)]+)\)")


def inventory():
    groups = {name: [] for name in GROUP_SIZES}
    for line in (HERE / "baseline.tsv").read_text().splitlines():
        if line.startswith("#"):
            continue
        group, method = line.split("\t")
        if not re.fullmatch(r"[\w.]+#[\w]+", method, re.ASCII):
            raise ValueError(f"Invalid selector {method!r}")
        groups[group].append(method)
    if {group: len(methods) for group, methods in groups.items()} != GROUP_SIZES:
        raise ValueError("Unexpected baseline group sizes")
    if len(set(groups["early"] + groups["late"])) != sum(GROUP_SIZES.values()):
        raise ValueError("Duplicate method in the baseline inventory")
    return groups


def read_junit(directory):
    files = sorted(directory.rglob("TEST-*.xml"))
    if not files:
        raise ValueError(f"No JUnit under {directory}")
    observed = Counter()
    skipped = []
    for path in files:
        root = ET.parse(path).getroot()
        if root.tag not in {"testsuite", "testsuites"}:
            raise ValueError(f"Unexpected JUnit root in {path}")
        suites = list(root.iter("testsuite"))
        if not suites:
            raise ValueError(f"No test suites in {path}")
        containers = [root, *suites] if root.tag == "testsuites" else suites
        for container in containers:
            cases = list(container.iter("testcase"))
            declared = container.get("tests")
            if (declared is None and container.tag == "testsuite") or (
                declared is not None and int(declared) != len(cases)
            ):
                raise ValueError(f"Inconsistent test count in {path}")
            if int(container.get("skipped", "0")):
                skipped.append(str(path))
        for case in root.iter("testcase"):
            method = f"{case.attrib['classname']}#{case.attrib['name']}"
            observed[method] += 1
            if case.find("skipped") is not None:
                skipped.append(method)
    return observed, skipped


def compare(name, expected, actual):
    missing = list((expected - actual).elements())
    unexpected = sorted(actual.keys() - expected.keys())
    duplicates = sorted((method, count) for method, count in actual.items() if count > 1)
    for label, entries in (("missing", missing), ("unexpected", unexpected), ("duplicates", duplicates)):
        if entries:
            print(f"{name} {label}: {entries}")
    return actual == expected


def verify(roots):
    groups = inventory()
    combined = Counter()
    complete = True
    expected_union = Counter()
    for name in roots:
        expected = Counter(groups[name])
        expected_union.update(expected)
        try:
            actual, skipped = read_junit(roots[name])
        except (OSError, ValueError, KeyError, ET.ParseError) as error:
            print(error)
            complete = False
            continue
        combined.update(actual)
        complete = compare(name, expected, actual) and complete
        if skipped:
            print(f"{name} skipped: {skipped}")
            complete = False
        print(f"{name}: {sum(actual.values())} JUnit cases, {len(actual)} unique")
    if len(roots) == len(groups):
        complete = compare("union", expected_union, combined) and complete
        if complete:
            print(f"Verified the exact union: {sum(combined.values())} executed methods, each once.")
    return 0 if complete else 1


def dump(adb, path, *args):
    try:
        with path.open("wb") as stream:
            subprocess.run([*adb, "shell", "dumpsys", *args], stdout=stream,
                           stderr=subprocess.STDOUT, timeout=8, check=True)
    except (OSError, subprocess.SubprocessError) as error:
        path.with_suffix(".error.txt").write_text(f"{error}\n")


def snapshot(adb, directory):
    for name, args in (
        ("window-lastanr", ("window", "lastanr")),
        ("activity-lastanr", ("activity", "lastanr")),
        ("windows", ("window", "windows")),
        ("input", ("input",)),
    ):
        dump(adb, directory / f"{name}.txt", *args)


def watch(stream, adb, executor):
    recent = deque(maxlen=150)
    seen = set()
    active = None
    statuses = []
    with (DIAGNOSTICS / "logcat.txt").open("w", buffering=1) as log:
        for line in stream:
            log.write(line)
            recent.append(line)
            event = TEST_EVENT.search(line)
            if event:
                verb, method, test_class = event.groups()
                identifier = f"{test_class}#{method}"
                if verb == "started":
                    active = (identifier, line.rstrip())
                elif active and active[0] == identifier:
                    active = None
            if not ANR.search(line):
                continue
            labels = {"first-anr"}
            if "com.android.launcher3" in line:
                labels.add("first-launcher-anr")
            if labels <= seen:
                continue
            directory = DIAGNOSTICS / ("first-anr" if "first-anr" not in seen else "first-launcher-anr")
            unseen = sorted(labels - seen)
            seen.update(labels)
            directory.mkdir()
            test_start = active[1] if active else "(no active TestRunner method observed)"
            event_text = f"{', '.join(unseen)}\n{line.rstrip()}\nActive test: {test_start}\n"
            statuses.append(event_text)
            (directory / "event.txt").write_text(event_text)
            (directory / "preceding-logcat.txt").write_text("".join(recent))
            executor.submit(snapshot, adb, directory)
    (DIAGNOSTICS / "anr-summary.txt").write_text(
        "\n".join(statuses) or "No ANR marker observed in the captured logcat buffers.\n"
    )


def run(group):
    methods = inventory()[group]
    listing = subprocess.check_output(["adb", "devices"], text=True, timeout=15)
    devices = [line.split() for line in listing.splitlines()[1:] if line.strip()]
    if len(devices) != 1 or len(devices[0]) != 2 or devices[0][1] != "device":
        raise ValueError(f"Expected exactly one online emulator: {listing}")
    serial = devices[0][0]
    if not re.fullmatch(r"emulator-\d+", serial):
        raise ValueError(f"Expected an emulator, found {serial}")
    adb = ["adb", "-s", serial]
    api = subprocess.check_output([*adb, "shell", "getprop", "ro.build.version.sdk"], text=True, timeout=15)
    if api.strip() != "36":
        raise ValueError(f"Expected API 36, found {api.strip()}")
    if RESULTS.exists():
        raise ValueError(f"Remove stale results before running: {RESULTS}")
    DIAGNOSTICS.mkdir(parents=True)
    (DIAGNOSTICS / "selected.txt").write_text("\n".join(methods) + "\n")
    with (DIAGNOSTICS / "device.txt").open("wb") as stream:
        subprocess.run([*adb, "shell", "date; getprop ro.build.fingerprint"], stdout=stream,
                       timeout=15, check=True)

    command = [
        "./gradlew", ":app:connectedDebugAndroidTest",
        "-Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true",
        f"-Pandroid.testInstrumentationRunnerArguments.class={','.join(methods)}",
    ]
    with ThreadPoolExecutor(max_workers=1) as snapshots, ThreadPoolExecutor(max_workers=1) as monitor:
        with subprocess.Popen([*adb, "logcat", "-b", "all", "-v", "threadtime"],
                              stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                              text=True, errors="replace") as logcat:
            watcher = monitor.submit(watch, logcat.stdout, adb, snapshots)
            try:
                dump(adb, DIAGNOSTICS / "window-lastanr-before.txt", "window", "lastanr")
                with (DIAGNOSTICS / "gradle.log").open("w", buffering=1) as log, subprocess.Popen(
                    command, env={**os.environ, "ANDROID_SERIAL": serial}, stdout=subprocess.PIPE,
                    stderr=subprocess.STDOUT, text=True, errors="replace",
                ) as suite:
                    for line in suite.stdout:
                        log.write(line)
                        print(line, end="", flush=True)
                    result = suite.wait()
                interrupted = logcat.poll() is not None or watcher.done()
                dump(adb, DIAGNOSTICS / "window-lastanr-after.txt", "window", "lastanr")
            finally:
                if logcat.poll() is None:
                    logcat.terminate()
                    try:
                        logcat.wait(timeout=5)
                    except subprocess.TimeoutExpired:
                        logcat.kill()
                watcher.result()
    if interrupted:
        print("Logcat stopped before Gradle completed.")
        return result or 1
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="action", required=True)
    for action in ("run", "verify-group"):
        commands.add_parser(action).add_argument("group", choices=GROUP_SIZES)
    commands.add_parser("verify-union").add_argument("artifacts", type=Path)
    args = parser.parse_args()
    if args.action == "run":
        return run(args.group)
    if args.action == "verify-group":
        return verify({args.group: RESULTS})
    return verify({name: args.artifacts / f"api36-{name}" for name in GROUP_SIZES})


if __name__ == "__main__":
    raise SystemExit(main())
