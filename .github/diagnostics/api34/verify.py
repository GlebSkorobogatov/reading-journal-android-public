"""Reconcile one unfiltered API 34 run with the Full #47 JUnit inventory."""

from collections import Counter
import os
from pathlib import Path
import sys
import xml.etree.ElementTree as ET


EXPECTED_COUNT = 268
INVENTORY = Path(__file__).with_name("expected-tests.txt")


def verify(results):
    expected = Counter(INVENTORY.read_text().splitlines())
    if len(expected) != EXPECTED_COUNT or expected.total() != EXPECTED_COUNT:
        raise ValueError(f"Expected {EXPECTED_COUNT} distinct fixture methods")

    files = sorted(results.rglob("TEST-*.xml"))
    if not files:
        print("NOT RUN: no JUnit reports were produced. See Maven preflight and Gradle logs.")
        return 1

    actual = Counter()
    outcomes = Counter()
    for path in files:
        root = ET.parse(path).getroot()
        suites = list(root.iter("testsuite"))
        if root.tag not in {"testsuite", "testsuites"} or not suites:
            raise ValueError(f"Invalid JUnit report: {path}")
        containers = [root, *suites] if root.tag == "testsuites" else suites
        for container in containers:
            cases = list(container.iter("testcase"))
            declared = int(container.get("tests", len(cases)))
            if declared != len(cases):
                raise ValueError(f"JUnit count mismatch in {path}: {declared} declared, {len(cases)} listed")
            for counter, tag in (("failures", "failure"), ("errors", "error"), ("skipped", "skipped")):
                declared_outcome = int(container.get(counter, "0"))
                if declared_outcome != sum(case.find(tag) is not None for case in cases):
                    raise ValueError(f"Inconsistent JUnit {counter} count in {path}")
        for case in root.iter("testcase"):
            method = f"{case.attrib['classname']}#{case.attrib['name']}"
            actual[method] += 1
            outcome = next((tag for tag in ("error", "failure", "skipped") if case.find(tag) is not None), "pass")
            outcomes[outcome] += 1
            if outcome != "pass":
                print(f"{outcome}: {method}")

    print(f"JUnit: {actual.total()} cases, {len(actual)} unique; {outcomes['pass']} passed, "
          f"{outcomes['failure']} failed, {outcomes['error']} errors, {outcomes['skipped']} skipped.")
    for label, methods in (("Missing", expected.keys() - actual.keys()),
                           ("Unexpected", actual.keys() - expected.keys()),
                           ("Duplicates", {method for method, count in actual.items() if count > 1})):
        if methods:
            print(f"{label} ({len(methods)}): {', '.join(sorted(methods))}")

    if actual != expected or outcomes["pass"] != EXPECTED_COUNT:
        return 1
    print(f"All {EXPECTED_COUNT} expected methods passed exactly once.")
    return 0 if os.environ.get("SUITE_OUTCOME") == "success" else 1


if __name__ == "__main__":
    try:
        sys.exit(verify(Path(sys.argv[1])))
    except (OSError, ValueError, KeyError, ET.ParseError) as error:
        sys.exit(f"Invalid API 34 test evidence: {error}")
