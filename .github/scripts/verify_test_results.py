"""Require real, successful JUnit execution and expose results in CI annotations."""
import argparse
from pathlib import Path
import xml.etree.ElementTree as ET


def annotation(level: str, message: str) -> None:
    # Escape GitHub workflow commands; XML messages can contain newlines or '%'.
    escaped = message.replace('%', '%25').replace('\r', '%0D').replace('\n', '%0A')
    print(f'::{level}::{escaped}')


def verify(directory, minimum, *, exact=False):
    files = sorted(directory.rglob('TEST-*.xml'))
    if not files:
        raise ValueError(f'No JUnit results in {directory}')
    count = 0
    identities = set()
    unsuccessful = []
    for path in files:
        root = ET.parse(path).getroot()
        cases = list(root.iter('testcase'))
        # AGP 9 emits a testsuites container; AGP 8 used a single testsuite.
        # Validate every declared aggregate without counting nested cases twice.
        if root.tag not in ('testsuite', 'testsuites'):
            raise ValueError(f'Unsupported JUnit root {root.tag}: {path}')
        suites = list(root.iter('testsuite'))
        if not suites:
            raise ValueError(f'No JUnit suites in {path}; root={root.tag}, attributes={root.attrib}')
        if exact and len(cases) != sum(len(suite.findall('testcase')) for suite in suites):
            raise ValueError(f'JUnit test case outside a suite in {path}')
        containers = [root, *suites] if root.tag == 'testsuites' else suites
        for container in containers:
            actual = len(list(container.iter('testcase')))
            declared = container.get('tests')
            if (container.tag == 'testsuite' and declared is None) or (
                declared is not None and actual != int(declared)
            ):
                raise ValueError(f'Inconsistent test count: {path}; root={root.tag}, '
                                 f'container={container.tag}, declared={declared}, actual={actual}')
            for outcome in ('failures', 'errors', 'skipped'):
                if int(container.get(outcome, '0')):
                    unsuccessful.append(f'{outcome} in {path}')
        for case in cases:
            identity = (case.get('classname'), case.get('name'))
            if exact:
                if not all(value and value == value.strip() for value in identity):
                    raise ValueError(f'Absent or invalid JUnit test identity in {path}')
                if identity in identities:
                    raise ValueError(f'Duplicate JUnit test {identity} in {path}')
                identities.add(identity)
            for outcome in ('failure', 'error', 'skipped'):
                result = case.find(outcome)
                if result is not None:
                    detail = result.get('message') or result.text or outcome
                    annotation('error', f'{identity[0]}.{identity[1]}: {detail}')
                    unsuccessful.append(f'{outcome}: {identity[1]}')
        count += len(cases)
    if unsuccessful:
        raise ValueError(f'{count} tests executed; unsuccessful results: {"; ".join(unsuccessful)}')
    if count < minimum:
        raise ValueError(f'Only {count} tests executed; expected at least {minimum}')
    message = f'PASS: {count} executed, 0 failed, 0 errors, 0 skipped ({len(files)} report files)'
    print(message)
    annotation('notice', message)
    return identities


def report_failure(error, diagnostic_log=None):
    annotation('error', str(error))
    if diagnostic_log is not None:
        if diagnostic_log.is_file():
            output = diagnostic_log.read_text(errors='replace')
            excerpt = output if len(output) <= 16000 else output[:6000] + '\n[... log truncated ...]\n' + output[-10000:]
            annotation('error', f'Instrumentation Gradle output:\n{excerpt}')
        else:
            annotation('error', 'Instrumentation Gradle log is absent; no test-command output was captured.')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('directory', type=Path)
    parser.add_argument('--minimum', type=int, required=True)
    parser.add_argument('--diagnostic-log', type=Path)
    args = parser.parse_args()
    try:
        verify(args.directory, args.minimum)
    except (OSError, ValueError, ET.ParseError) as error:
        report_failure(error, args.diagnostic_log)
        raise SystemExit(1) from error


if __name__ == '__main__':
    main()
