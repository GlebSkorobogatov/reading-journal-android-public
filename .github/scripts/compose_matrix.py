"""Run an Android matrix entry and reconcile the same attempt's JUnit evidence."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import xml.etree.ElementTree as ET

from run_android_instrumentation import GRADLE
from verify_test_results import report_failure, verify


BUILD = Path('app/build')
RESULTS = BUILD / 'outputs/androidTest-results/connected/debug'
EVIDENCE = Path('compose-evidence')
ARTIFACTS = Path('compose-artifacts')
API_36_SHARDS = ('early', 'late')
# The published 95/173 split is at this class boundary. Whole classes keep new
# or renamed methods in the suite without maintaining a table of selectors.
FIRST_LATE_CLASS = 'ru.gleb.readingjournal.LibraryTest'
CLASS = re.compile(r'(?:[\w$]+\.)+[\w$]+', re.ASCII)


def entries(apis):
    return [(api, 'full') for api in apis if api != 36] + [(36, shard) for shard in API_36_SHARDS]


def partition(tests):
    early = {test for test in tests if test[0] < FIRST_LATE_CLASS}
    late = tests - early
    if not early or not late:
        raise ValueError('API 36 partition must contain two nonempty shards')
    return {'early': early, 'late': late}


def require_exact(label, expected, actual):
    if actual != expected:
        raise ValueError(f'{label}: missing {sorted(expected - actual)}, unexpected {sorted(actual - expected)}')


def gradle_args(shard, expectations):
    classes = sorted({test[0] for test in expectations['early']})
    if not classes or any(not CLASS.fullmatch(name) for name in classes):
        raise ValueError('Invalid early shard classes')
    # The complement discovers any extra classes/methods on API 36. Exact
    # JUnit reconciliation rejects them if the full runs did not see them.
    argument = 'class' if shard == 'early' else 'notClass'
    return (*GRADLE, f'-Pandroid.testInstrumentationRunnerArguments.{argument}={",".join(classes)}')


def identity(api, shard):
    return {
        'head': os.environ['CI_HEAD'], 'run': os.environ['GITHUB_RUN_ID'],
        'attempt': os.environ['GITHUB_RUN_ATTEMPT'], 'api': api, 'shard': shard,
    }


def artifact_name(api, shard):
    tag = identity(api, shard)
    return f'compose-junit-{tag["run"]}-{tag["attempt"]}-api-{api}-{shard}'


def hashes(directory):
    return {path.name: hashlib.sha256(path.read_bytes()).hexdigest()
            for path in sorted(directory.glob('TEST-*.xml'))}


def save_evidence(api, shard):
    EVIDENCE.mkdir()
    for index, path in enumerate(sorted(RESULTS.rglob('TEST-*.xml'))):
        shutil.copyfile(path, EVIDENCE / f'TEST-{index}.xml')
    (EVIDENCE / 'evidence.json').write_text(json.dumps({
        **identity(api, shard), 'files': hashes(EVIDENCE),
    }) + '\n')


def load_evidence(api, shard, minimum):
    directory = ARTIFACTS / artifact_name(api, shard)
    manifest = json.loads((directory / 'evidence.json').read_text())
    actual_hashes = hashes(directory)
    if (not actual_hashes or manifest != {**identity(api, shard), 'files': actual_hashes}
            or set(p.name for p in directory.iterdir()) != {'evidence.json', *actual_hashes}):
        raise ValueError(f'JUnit files or provenance differ for API {api}/{shard}')
    return verify(directory, minimum, exact=True)


def reference_suite(minimum):
    reference = load_evidence(34, 'full', minimum)
    require_exact('API 35', reference, load_evidence(35, 'full', minimum))
    return reference


def verify_matrix(apis, minimum):
    expected_artifacts = {artifact_name(api, shard) for api, shard in entries(apis)}
    if {path.name for path in ARTIFACTS.iterdir()} != expected_artifacts:
        raise ValueError('Required JUnit artifact set is incomplete or unexpected')
    reference = reference_suite(minimum)
    expectations = partition(reference)
    for api, shard in entries(apis):
        if api in (34, 35):
            continue  # Both full runs have already been checked.
        expected = expectations[shard] if api == 36 else reference
        actual = load_evidence(api, shard, 1 if api == 36 else minimum)
        require_exact(f'API {api}/{shard}', expected, actual)
    print(f'PASS: all required APIs executed the same {len(reference)} tests exactly once per API')


def run(api, shard, minimum):
    if (api == 36 and shard not in API_36_SHARDS) or (api != 36 and shard != 'full'):
        raise ValueError(f'Unexpected matrix entry: {api}/{shard}')
    if RESULTS.exists() or EVIDENCE.exists():
        raise ValueError('Refusing to use pre-existing Android test results')

    devices = subprocess.check_output(('adb', 'devices'), text=True, timeout=15).splitlines()
    online = [line.split() for line in devices[1:] if line.strip()]
    if len(online) != 1 or not re.fullmatch(r'emulator-\d+', online[0][0]) or online[0][1:] != ['device']:
        raise ValueError('Expected exactly one online emulator')
    serial = online[0][0]
    actual_api = subprocess.check_output(
        ('adb', '-s', serial, 'shell', 'getprop', 'ro.build.version.sdk'), text=True, timeout=15,
    ).strip()
    if actual_api != str(api):
        raise ValueError(f'Expected API {api}, found API {actual_api}')

    expectations = partition(reference_suite(minimum)) if api == 36 else None
    command = gradle_args(shard, expectations) if expectations else GRADLE
    subprocess.run(
        ('python3', '.github/scripts/run_android_instrumentation.py', *command),
        env={**os.environ, 'ANDROID_SERIAL': serial}, check=True,
    )
    actual = verify(RESULTS, 1 if expectations else minimum, exact=True)
    if expectations:
        require_exact(f'API {api}/{shard}', expectations[shard], actual)
    save_evidence(api, shard)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--minimum', type=int, required=True)
    parser.add_argument('--api', type=int, required=True)
    parser.add_argument('--shard', choices=('full', *API_36_SHARDS), required=True)
    args = parser.parse_args()
    try:
        head = subprocess.check_output(('git', 'rev-parse', 'HEAD'), text=True).strip()
        if head != os.environ['CI_HEAD']:
            raise ValueError('Checkout does not match the requested Head')
        run(args.api, args.shard, args.minimum)
    except (KeyError, OSError, ValueError, ET.ParseError, subprocess.SubprocessError) as error:
        report_failure(error, BUILD / 'connected-debug.log')
        raise SystemExit(1) from error


if __name__ == '__main__':
    main()
