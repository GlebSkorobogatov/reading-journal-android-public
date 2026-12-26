"""Only a completed full workflow can emit the Full acceptance success check."""
import json
import os
from pathlib import Path
import subprocess

from compose_matrix import verify_matrix


def verify(needs):
    if set(needs) != {'checks', 'build', 'compose', 'compose-api35', 'compose-api36'}:
        raise ValueError('Full job set is incomplete')
    if any(job.get('result') != 'success' for job in needs.values()):
        raise ValueError('Full acceptance BLOCKED: missing, skipped, failed or cancelled job')


if __name__ == '__main__':
    verify(json.loads(os.environ['NEEDS_JSON']))
    head = subprocess.check_output(('git', 'rev-parse', 'HEAD'), text=True).strip()
    if head != os.environ['CI_HEAD']:
        raise SystemExit('Checkout does not match the requested Head')
    policy = json.loads(Path('.github/ci-policy.json').read_text())
    verify_matrix(policy['compose_apis'], policy['minimum_compose'])
    print('PASS: full Build/lint/JVM and the complete required Android matrix succeeded in this run.')
    with open(os.environ['GITHUB_STEP_SUMMARY'], 'a') as f:
        f.write('Full automatic checks: PASS. Owner acceptance and merge require separate authorization.\n')
