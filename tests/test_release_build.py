"""Build real decK packages in an isolated Git repo and verify the promotion handoff."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

import yaml

ROOT = Path(__file__).resolve().parents[1]


class ReleaseBuildTests(unittest.TestCase):
    def test_tagged_release_contains_identical_tested_dev_state(self):
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)/'repo'
            shutil.copytree(ROOT, repo, ignore=shutil.ignore_patterns(
                '.git', '.venv', 'build', 'releases', 'evidence', '__pycache__'))
            env = dict(os.environ, REQUIRE_SIGNED_TAG='false', DECK_ANALYTICS='false')

            def run(*args):
                return subprocess.check_output(args, cwd=repo, env=env, text=True).strip()

            # Use test-only values inside the disposable repo to exercise the live gates.
            metadata = repo/'apis/billing/payments/metadata.yaml'
            metadata.write_text(metadata.read_text().replace('REPLACE_TEAM_EMAIL','team@example.org')
                                .replace('REPLACE_TEAM_ID','billing'))
            for environment in ('dev','uat'):
                folder = repo/'environments/nonprod'/environment
                target = folder/'target.yaml'
                target.write_text(target.read_text().replace('enabled: false','enabled: true'))
                overlay = folder/'apis/billing/payments.yaml'
                values = yaml.safe_load(overlay.read_text())
                values.update(enabled=True,gateway_url=f'https://{environment}.example.org')
                values['variables'].update(DECK_BACKEND_HOST='backend.example.org',
                    DECK_OIDC_ISSUER='https://issuer.example.org',DECK_OIDC_AUDIENCE='api://payments',
                    DECK_REQUIRED_ROLE='Payments.Read')
                overlay.write_text(yaml.safe_dump(values))

            run('git','init','-q','-b','main')
            run('git','config','user.name','Fixture')
            run('git','config','user.email','fixture@example.com')
            run('git','add','.')
            run('git','-c','commit.gpgsign=false','commit','-qm','Test release')
            commit = run('git','rev-parse','HEAD')
            run('git','update-ref','refs/remotes/origin/main',commit)
            run('git','-c','tag.gpgsign=false','tag','-a','kong-v1.0.0','-m','Test tag')
            manifests = []
            for ref in ('dev-'+commit,'kong-v1.0.0'):
                package = Path('releases')/ref/'billing-payments'
                run('bash','scripts/release.sh',ref,'billing-payments',str(package))
                manifests.append(json.loads((repo/package/'manifest.json').read_text()))
            self.assertEqual(manifests[0]['files'], manifests[1]['files'])
            self.assertEqual(len(manifests[1]['environments']),5)
            statefile = repo/package/'dev/state.yaml'
            self.assertEqual(hashlib.sha256(statefile.read_bytes()).hexdigest(),
                             manifests[1]['files']['dev/state.yaml'])
            state = yaml.safe_load(statefile.read_text())
            self.assertEqual(state['_info']['select_tags'],['owner-billing-payments'])
            self.assertEqual(len(state['services'][0]['routes']),2)
            self.assertEqual({k for k,v in manifests[1]['environments'].items() if v['enabled']},
                             {'dev','uat'})
            report = run(os.environ.get('PYTHON','python3'),'scripts/release.py','verify',
                         str(package),'billing-payments','uat','spire-uat','https://us.api.konghq.com')
            self.assertEqual(json.loads(report)['gateway_url'],'https://uat.example.org')
