"""Regression tests for CI decisions and evidence guards; never Android-test evidence."""
import copy
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import sys
import tarfile
import tempfile
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET

import compose_matrix

HERE = Path(__file__).resolve().parent


def load(name):
    spec = importlib.util.spec_from_file_location(name, HERE / (name + '.py'))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


ci = load('ci_plan')
gate = load('full_gate')

POLICY = json.loads((HERE.parent / 'ci-policy.json').read_text())


class Decisions(unittest.TestCase):
    def test_docs_only_delta_skips_android_even_when_pr_contains_app(self):
        self.assertEqual(ci.plan('quick', POLICY, ['app/build.gradle.kts', 'README.md'], ['README.md'])['android'], 'false')

    def test_unknown_or_empty_delta_builds(self):
        for paths in [None, [], ['LICENSE'], ['.github/workflows/android.yml'], ['docs/image.png']]:
            with self.subTest(paths=paths):
                self.assertEqual(ci.plan('quick', POLICY, ['README.md'], paths)['android'], 'true')

    def test_deleted_or_renamed_code_in_delta_builds(self):
        self.assertFalse(ci.documentation_only(['README.md', 'app/src/main/java/Old.kt']))
        self.assertFalse(ci.documentation_only(['app/src/main/java/Old.kt', 'docs/notes.md']))

    def test_full_request_rebuilds_document_only_head(self):
        self.assertEqual(ci.plan('full', POLICY, ['README.md'], ['README.md'])['android'], 'true')

    def test_current_task_rejects_secrets_archives_and_other_layers(self):
        for name in ['.env', 'docs/backup.zip', 'docs/archive/x.md', 'local.properties',
                     'docs/key.properties', 'docs/credentials-owner.json', 'docs/.git-credentials',
                     'app/data.sqlite', 'app/src/main/java/ru/gleb/readingjournal/data/Store.kt', '../README.md']:
            with self.subTest(path=name), self.assertRaises(ValueError):
                ci.validate_scope([name], POLICY)

    def test_floors_and_matrix_cannot_be_weakened(self):
        for key, value in [('minimum_jvm', 2), ('minimum_compose', 9), ('compose_apis', [35, 36])]:
            p = copy.deepcopy(POLICY);p[key] = value
            with self.subTest(key=key), self.assertRaises(ValueError):
                ci.validate_policy(p)

    def test_future_task_floor_cannot_decrease(self):
        for key in ('minimum_jvm', 'minimum_compose'):
            previous = copy.deepcopy(POLICY)
            previous[key] = POLICY[key] + 1
            with self.subTest(key=key), self.assertRaises(ValueError):
                ci.validate_policy(POLICY, previous)

    def test_full_api_matrix_shards_api_35_and_api_36(self):
        plan = ci.plan('full', {**POLICY, 'compose_apis': [34, 35, 36, 37]}, [], [])
        self.assertEqual(json.loads(plan['full_apis']), [34, 37])

    def test_api_34_replaces_26_and_preserves_other_base_apis(self):
        previous = {**POLICY, 'compose_apis': [26, 35, 36]}
        ci.validate_policy(POLICY, previous)

        for apis in ([26, 34, 35, 36], [34, 36], [34, 35]):
            with self.subTest(apis=apis), self.assertRaises(ValueError):
                ci.validate_policy({**POLICY, 'compose_apis': apis}, previous)

        extended = {**POLICY, 'compose_apis': [34, 35, 36, 37]}
        with self.assertRaisesRegex(ValueError, 'Required API removed'):
            ci.validate_policy(POLICY, extended)

    def test_full_gate_rejects_skips_failures_cancellation_and_missing_jobs(self):
        success = {k: {'result': 'success'} for k in
                   ('checks', 'build', 'compose', 'compose-api35', 'compose-api36')}
        gate.verify(success)
        for job in success:
            for value in ['skipped', 'failure', 'cancelled', None]:
                bad = copy.deepcopy(success)
                bad[job]['result'] = value
                with self.subTest(job=job, value=value), self.assertRaises(ValueError):
                    gate.verify(bad)
            with self.subTest(missing=job), self.assertRaises(ValueError):
                gate.verify({name: result for name, result in success.items() if name != job})


class JunitGuard(unittest.TestCase):
    def invoke(self, body, minimum=1):
        with tempfile.TemporaryDirectory() as tmp:
            if body is not None:Path(tmp, 'TEST-synthetic.xml').write_text(body)
            return subprocess.run(['python3', str(HERE / 'verify_test_results.py'), tmp, '--minimum', str(minimum)], capture_output=True).returncode

    def test_accepts_actual_cases(self):
        self.assertEqual(self.invoke('<testsuite tests="1"><testcase name="synthetic"/></testsuite>'), 0)

    def test_rejects_missing_zero_and_inconsistent_results(self):
        for body in [None, '<testsuite tests="0"/>', '<testsuite tests="2"><testcase/></testsuite>']:
            with self.subTest(body=body):self.assertNotEqual(self.invoke(body), 0)

    def test_rejects_failed_errored_and_skipped_cases(self):
        for tag in ['failure', 'error', 'skipped']:
            with self.subTest(tag=tag):self.assertNotEqual(self.invoke(f'<testsuite tests="1"><testcase><{tag}/></testcase></testsuite>'), 0)

    def test_rejects_below_required_count(self):
        self.assertNotEqual(self.invoke('<testsuite tests="1"><testcase/></testsuite>', 3), 0)


class GitIntegration(unittest.TestCase):
    """Exercise real before/base/head comparisons in isolated synthetic repositories."""
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.env = {**os.environ, 'GIT_CONFIG_GLOBAL': os.devnull,
                    'GIT_AUTHOR_NAME': 'CI Fixture', 'GIT_COMMITTER_NAME': 'CI Fixture',
                    'GIT_AUTHOR_EMAIL': 'ci-fixture@example.invalid',
                    'GIT_COMMITTER_EMAIL': 'ci-fixture@example.invalid',
                    'GITHUB_OUTPUT': str(self.root / 'outputs')}
        self.git('init', '--initial-branch=main')
        (self.root / '.github').mkdir()
        (self.root / '.github/ci-policy.json').write_text(json.dumps(POLICY))
        (self.root / 'README.md').write_text('Synthetic CI fixture\n')
        self.base = self.commit()

    def git(self, *args):
        return subprocess.check_output(['git', *args], cwd=self.root, env=self.env,
                                       stderr=subprocess.DEVNULL, text=True).strip()

    def commit(self):
        self.git('add', '--all')
        self.git('commit', '-m', 'Synthetic fixture')
        return self.git('rev-parse', 'HEAD')

    def invoke(self, before=None, requested_head=None, requested_base=None):
        env = {**self.env, 'CI_HEAD': requested_head or self.git('rev-parse', 'HEAD'),
               'CI_BASE': requested_base or self.base, 'CI_BEFORE': before or self.base}
        return subprocess.run(['python3', str(HERE / 'ci_plan.py'), '--mode', 'quick'],
                              cwd=self.root, env=env, capture_output=True, text=True)

    def test_real_docs_delta_does_not_rebuild_the_entire_pr(self):
        path = self.root / 'app/src/main/java/ru/gleb/readingjournal/app/Fixture.kt'
        path.parent.mkdir(parents=True)
        path.write_text('// Synthetic fixture, never application code\n')
        code_head = self.commit()
        (self.root / 'README.md').write_text('Updated synthetic fixture\n')
        self.commit()
        result = self.invoke(before=code_head)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(json.loads(result.stdout)['android'], 'false')

    def test_missing_delta_endpoint_fails_closed_to_build(self):
        (self.root / 'README.md').write_text('Updated fixture\n')
        self.commit()
        result = self.invoke(before='0' * 40)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(json.loads(result.stdout)['android'], 'true')

    def test_missing_scope_baseline_checks_whole_tree_and_builds(self):
        result = self.invoke(requested_base='0' * 40, before='0' * 40)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(json.loads(result.stdout)['android'], 'true')

    def test_whitespace_failure_is_not_swallowed_as_unknown_diff(self):
        (self.root / 'README.md').write_text('Synthetic trailing whitespace   \n')
        self.commit()
        self.assertNotEqual(self.invoke().returncode, 0)

    def test_requested_head_must_match_checkout(self):
        (self.root / 'README.md').write_text('Updated fixture\n')
        self.commit()
        self.assertNotEqual(self.invoke(requested_head=self.base).returncode, 0)


class AndroidEvidence(unittest.TestCase):
    def setUp(self):
        workspace = tempfile.TemporaryDirectory()
        self.addCleanup(workspace.cleanup)
        self.root = Path(workspace.name)
        self.build = self.root / 'build'
        self.archive = self.root / 'fixture.tar'
        fixture = self.root / 'focus-restore-failure.txt'
        fixture.write_text('Synthetic instrumentation evidence\n')
        with tarfile.open(self.archive, 'w') as archive:
            archive.add(fixture, arcname=f'screenshots/{fixture.name}')
        adb = self.root / 'adb'
        adb.write_text('''#!/usr/bin/env python3
import os
from pathlib import Path
import sys

if 'tar' in sys.argv:
    if os.environ['FIXTURE_EXPORT'] != 'yes':
        sys.exit(5)
    sys.stdout.buffer.write(Path(os.environ['FIXTURE_TAR']).read_bytes())
else:
    print('Synthetic device diagnostic')
''')
        adb.chmod(0o755)

    def invoke(self, test_exit, export=True):
        environment = {**os.environ, 'PATH': f"{self.root}{os.pathsep}{os.environ['PATH']}",
                       'ANDROID_TEST_BUILD_DIR': str(self.build), 'FIXTURE_TAR': str(self.archive),
                       'FIXTURE_EXPORT': 'yes' if export else 'no'}
        return subprocess.run(
            [sys.executable, str(HERE / 'run_android_instrumentation.py'),
             sys.executable, '-c', f'print("Suite output"); raise SystemExit({test_exit})'],
            env=environment, capture_output=True, text=True, timeout=20,
        )

    def test_failed_suite_keeps_exit_code_and_failure_evidence(self):
        result = self.invoke(7)
        self.assertEqual(result.returncode, 7, result.stderr)
        self.assertIn('Suite output', (self.build / 'connected-debug.log').read_text())
        self.assertTrue((self.build / 'android-diagnostics/failure/activities.txt').is_file())
        self.assertTrue((self.build / 'emulator-screenshots/screenshots/focus-restore-failure.txt').is_file())

    def test_export_failure_cannot_hide_suite_failure_or_pass_a_successful_suite(self):
        self.assertEqual(self.invoke(7, export=False).returncode, 7)
        self.assertEqual(self.invoke(0, export=False).returncode, 1)
        self.assertEqual(self.invoke(0).returncode, 0)



class ComposeMatrix(unittest.TestCase):
    EARLY = ('ru.gleb.readingjournal.BookTabsTest', 'touch')
    LATE = ('ru.gleb.readingjournal.LibraryTest', 'save')

    def setUp(self):
        workspace = tempfile.TemporaryDirectory()
        self.addCleanup(workspace.cleanup)
        self.root = Path(workspace.name)
        self.artifacts = self.root / 'artifacts'
        self.results = self.root / 'results'
        self.results.mkdir()
        self.evidence = self.root / 'evidence'
        self.enterContext(patch.multiple(compose_matrix, ARTIFACTS=self.artifacts,
                                         RESULTS=self.results, EVIDENCE=self.evidence))
        self.enterContext(patch.dict(os.environ, CI_HEAD='a' * 40, GITHUB_RUN_ID='123',
                                     GITHUB_RUN_ATTEMPT='1'))
        self.suite = {self.EARLY, self.LATE}

    def write_results(self, cases, outcome=None):
        root = ET.Element('testsuites')
        suite = ET.SubElement(root, 'testsuite', tests=str(len(cases)))
        for classname, method in sorted(cases, key=repr):
            attributes = {'name': method}
            if classname is not None:
                attributes['classname'] = classname
            case = ET.SubElement(suite, 'testcase', attributes)
            if outcome:
                ET.SubElement(case, outcome)
        ET.ElementTree(root).write(self.results / 'TEST-fixture.xml')

    def package(self, api, shard, cases, outcome=None):
        self.write_results(cases, outcome)
        compose_matrix.save_evidence(api, shard)
        destination = self.artifacts / compose_matrix.artifact_name(api, shard)
        if destination.exists():
            for path in destination.iterdir():
                path.unlink()
            destination.rmdir()
        self.artifacts.mkdir(exist_ok=True)
        self.evidence.rename(destination)
        return destination

    def complete_matrix(self):
        self.package(34, 'full', self.suite)
        for api in (35, 36):
            for shard, tests in compose_matrix.partition(self.suite).items():
                self.package(api, shard, tests)

    def verify(self, apis=(34, 35, 36), minimum=2):
        compose_matrix.verify_matrix(apis, minimum)

    def test_accepts_complete_matrix_with_added_and_renamed_tests(self):
        self.suite = {('ru.gleb.readingjournal.BookHeaderRenamedTest', 'renamed'),
                      self.LATE, ('ru.gleb.readingjournal.NewFlowTest', 'added')}
        self.complete_matrix()
        self.package(37, 'full', self.suite)
        self.verify((34, 35, 36, 37), 3)
        expected = compose_matrix.partition(self.suite)
        early = 'ru.gleb.readingjournal.BookHeaderRenamedTest'
        self.assertTrue(compose_matrix.gradle_args('early', expected)[-1].endswith('class=' + early))
        self.assertTrue(compose_matrix.gradle_args('late', expected)[-1].endswith('notClass=' + early))

    def test_missing_and_unexpected_artifacts_are_rejected(self):
        self.complete_matrix()
        path = self.artifacts / compose_matrix.artifact_name(35, 'late')
        swapped = path.rename(self.artifacts / 'unrelated-result')
        with self.assertRaisesRegex(ValueError, 'artifact set'):
            self.verify()
        swapped.rename(path)
        (self.artifacts / 'unrelated-result').mkdir()
        with self.assertRaisesRegex(ValueError, 'artifact set'):
            self.verify()

    def test_other_attempt_head_api_or_shard_is_rejected(self):
        self.complete_matrix()
        path = self.artifacts / compose_matrix.artifact_name(35, 'late') / 'evidence.json'
        good = json.loads(path.read_text())
        for wrong in ({'attempt': '2'}, {'head': 'b' * 40}, {'run': '999'},
                      {'api': 34}, {'shard': 'early'}):
            with self.subTest(wrong=wrong), self.assertRaisesRegex(ValueError, 'provenance'):
                path.write_text(json.dumps({**good, **wrong}))
                self.verify()

    def test_missing_or_substituted_xml_is_rejected(self):
        self.complete_matrix()
        path = self.artifacts / compose_matrix.artifact_name(35, 'late') / 'TEST-0.xml'
        path.write_text(path.read_text().replace('save', 'different'))
        with self.assertRaisesRegex(ValueError, 'provenance'):
            self.verify()
        path.unlink()
        with self.assertRaisesRegex(ValueError, 'provenance'):
            self.verify()

    def test_reference_rejects_malformed_and_misplaced_cases_with_matching_hashes(self):
        self.complete_matrix()
        directory = self.artifacts / compose_matrix.artifact_name(34, 'full')
        manifest_path = directory / 'evidence.json'
        manifest = json.loads(manifest_path.read_text())
        xml = directory / 'TEST-0.xml'
        xml.write_text('<testsuites>')
        manifest_path.write_text(json.dumps({**manifest, 'files': compose_matrix.hashes(directory)}))
        with self.assertRaises(ET.ParseError):
            self.verify()
        xml.write_text('<testsuites><testsuite tests="0"/><testcase name="orphan"/></testsuites>')
        manifest_path.write_text(json.dumps({**manifest, 'files': compose_matrix.hashes(directory)}))
        with self.assertRaisesRegex(ValueError, 'outside a suite'):
            self.verify()

    def test_equal_counts_cannot_replace_the_full_or_shard_test_sets(self):
        self.complete_matrix()
        unexpected = ('ru.gleb.readingjournal.LibraryTest', 'unexpected')
        for api in (35, 36):
            for cases in ({unexpected}, {self.EARLY}, {self.LATE, unexpected}):
                with self.subTest(api=api, cases=cases), self.assertRaisesRegex(ValueError, f'API {api}/late:'):
                    self.package(api, 'late', cases)
                    self.verify()
            self.package(api, 'late', {self.LATE})

    def test_duplicate_identity_missing_identity_and_bad_outcomes_are_rejected(self):
        self.complete_matrix()
        for cases, outcome, error in [
            ([self.LATE, self.LATE], None, 'Duplicate'),
            ([(None, 'save')], None, 'invalid JUnit test identity'),
            ([(self.LATE[0], 'save ')], None, 'invalid JUnit test identity'),
            ([], None, 'Only 0 tests'),
            ([self.LATE], 'skipped', 'unsuccessful'),
            ([self.LATE], 'error', 'unsuccessful'),
            ([self.LATE], 'failure', 'unsuccessful'),
        ]:
            with self.subTest(cases=cases, outcome=outcome), self.assertRaisesRegex(ValueError, error):
                self.package(35, 'late', cases, outcome)
                self.verify()

    def test_both_apis_run_shards_once_with_the_same_filters(self):
        self.complete_matrix()
        self.results.joinpath('TEST-fixture.xml').unlink()
        self.results.rmdir()
        devices = 'List of devices attached\nemulator-5554\tdevice\n'
        for api in (35, 36):
            for shard, argument in [('early', 'class'), ('late', 'notClass')]:
                with self.subTest(api=api, shard=shard), \
                        patch.object(compose_matrix.subprocess, 'check_output', side_effect=[devices, str(api)]), \
                        patch.object(compose_matrix.subprocess, 'run', side_effect=subprocess.CalledProcessError(1, 'fixture')) as run:
                    with self.assertRaises(subprocess.CalledProcessError):
                        compose_matrix.run(api, shard, 2)
                    run.assert_called_once()
                    command = run.call_args.args[0]
                    self.assertIn(':app:connectedDebugAndroidTest', command)
                    self.assertTrue(command[-1].endswith(f'.{argument}=ru.gleb.readingjournal.BookTabsTest'))
        self.assertFalse(self.evidence.exists())

    def test_api_36_requires_both_valid_api_35_shards(self):
        self.complete_matrix()
        missing = self.artifacts / compose_matrix.artifact_name(35, 'late')
        missing.rename(self.root / missing.name)
        self.assertEqual(compose_matrix.shard_expectations(35, 2), compose_matrix.partition(self.suite))
        with self.assertRaises(FileNotFoundError):
            compose_matrix.shard_expectations(36, 2)
        self.package(35, 'late', {self.EARLY})
        with self.assertRaisesRegex(ValueError, 'API 35/late:'):
            compose_matrix.shard_expectations(36, 2)

    def test_refuses_stale_results_or_wrong_emulator_api(self):
        with self.assertRaisesRegex(ValueError, 'pre-existing'):
            compose_matrix.run(34, 'full', 2)
        self.results.rmdir()
        devices = 'List of devices attached\nemulator-5554\tdevice\n'
        with patch.object(compose_matrix.subprocess, 'check_output', side_effect=[devices, '35']), \
                patch.object(compose_matrix.subprocess, 'run') as run:
            with self.assertRaisesRegex(ValueError, 'Expected API 34'):
                compose_matrix.run(34, 'full', 2)
        run.assert_not_called()


if __name__ == '__main__':
    unittest.main()
