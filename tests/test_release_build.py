"""Build real decK packages in an isolated Git repo and verify the promotion handoff."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest

import yaml

ROOT = Path(__file__).resolve().parents[1]


sys.path.insert(0, str(ROOT/'scripts'))
from validate import validate_state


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
                values['enabled']=True
                if environment != 'dev':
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
                run('bash','scripts/check.sh','package',ref,'billing-payments',str(package))
                manifests.append(json.loads((repo/package/'manifest.json').read_text()))
            self.assertEqual(manifests[0]['files'], manifests[1]['files'])
            self.assertEqual(len(manifests[1]['environments']),5)
            statefile = repo/package/'dev/state.yaml'
            self.assertEqual(hashlib.sha256(statefile.read_bytes()).hexdigest(),
                             manifests[1]['files']['dev/state.yaml'])
            state = yaml.safe_load(statefile.read_text())
            self.assertEqual(state['_info']['select_tags'],['owner-billing-payments'])
            self.assertEqual(len(state['services'][0]['routes']),2)
            service = state['services'][0]
            self.assertIs(service['enabled'], False)
            self.assertEqual(service['host'], 'payments-demo.invalid')
            self.assertEqual(service['plugins'], [])
            uat = yaml.safe_load((repo/package/'uat/state.yaml').read_text())['services'][0]
            self.assertIn('openid-connect', [plugin['name'] for plugin in uat['plugins']])
            for destination, enabled in [('dev',True),('uat',False)]:
                service['enabled'] = enabled
                with self.assertRaises(ValueError):
                    validate_state(state,'billing-payments','internal',destination)
            self.assertEqual({k for k,v in manifests[1]['environments'].items() if v['enabled']},
                             {'dev','uat'})
            report = run(os.environ.get('PYTHON','python3'),'scripts/release.py','verify',
                         str(package),'billing-payments','uat','spire-uat','https://us.api.konghq.com')
            self.assertEqual(json.loads(report)['control_plane'],'spire-uat')

    def test_enabled_placeholder_cannot_pass_draft_build(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/'repo';shutil.copytree(ROOT,p,ignore=shutil.ignore_patterns('.git','.venv','build','evidence','__pycache__'))
            for f in ['environments/nonprod/dev/target.yaml','environments/nonprod/dev/apis/billing/payments.yaml']:
                q=p/f;q.write_text(q.read_text().replace('enabled: false','enabled: true'))
            import subprocess
            r=subprocess.run(['bash','scripts/check.sh','render','billing-payments','dev','build/state'],cwd=p,capture_output=True,text=True)
            self.assertNotEqual(r.returncode,0)
            self.assertIn('placeholder',r.stderr.lower())


class SourceTests(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.addCleanup(self.tmp.cleanup);self.root=Path(self.tmp.name)
        self.git('init','-b','main');self.git('config','user.email','test@example.com');self.git('config','user.name','Test')
        (self.root/'file').write_text('reviewed');self.git('add','.');self.git('commit','-m','Reviewed')
        self.git('update-ref','refs/remotes/origin/main','HEAD')
    def git(self,*args):return subprocess.check_output(['git',*args],cwd=self.root,text=True,stderr=subprocess.DEVNULL).strip()
    def verify(self, signed=False):
        return subprocess.run(['bash',str(ROOT/'scripts/verify-source.sh'),'kong-v1.0.0'], cwd=self.root,
                              env=dict(os.environ, REQUIRE_SIGNED_TAG=str(signed).lower()), capture_output=True,text=True)
    def test_annotated_main_tag_accepted(self):
        self.git('tag','-a','kong-v1.0.0','-m','release');r=self.verify()
        self.assertEqual(r.returncode,0,r.stderr);self.assertEqual(r.stdout.strip(),self.git('rev-parse','HEAD'))
    def test_lightweight_tag_rejected(self):
        self.git('tag','kong-v1.0.0');self.assertNotEqual(self.verify().returncode,0)
    def test_unreviewed_tag_rejected(self):
        self.git('checkout','-b','unreviewed');(self.root/'file').write_text('unreviewed');self.git('commit','-am','Unreviewed')
        self.git('tag','-a','kong-v1.0.0','-m','unsafe');self.assertNotEqual(self.verify().returncode,0)

    def test_unsigned_tag_rejected_when_signature_required(self):
        self.git('tag','-a','kong-v1.0.0','-m','unsigned')
        self.assertNotEqual(self.verify(signed=True).returncode,0)


class TagCreationTests(unittest.TestCase):
    def test_sign_push_retry_stamp_and_reject_moved_commit(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            repo = root/'repo'
            repo.mkdir()
            def run(*args, check=True):
                return subprocess.run(args, cwd=repo, text=True, capture_output=True, check=check)
            run('git','init','-b','main')
            run('git','init','--bare',str(root/'remote'))
            run('git','remote','add','origin',str(root/'remote'))
            key = root/'signing'
            run('ssh-keygen','-q','-t','ed25519','-N','','-f',str(key))
            allowed = root/'signers'
            allowed.write_text('ci@example.org '+key.with_suffix('.pub').read_text())
            for setting,value in [('user.name','CI'),('user.email','ci@example.org'),
                                  ('gpg.format','ssh'),('user.signingkey',str(key)),
                                  ('gpg.ssh.allowedSignersFile',str(allowed))]:
                run('git','config',setting,value)
            run('git','commit','--allow-empty','-m','DEV')
            run('git','push','origin','main')
            commit=run('git','rev-parse','HEAD').stdout.strip()
            tag='kong-v1.2.3'
            command=['bash',str(ROOT/'scripts/create-release-tag.sh'),tag]
            run(*command,commit)
            obj=run('git','rev-parse','refs/tags/'+tag).stdout.strip()
            run(*command,commit)
            self.assertEqual(run('git','ls-remote','--refs','origin','refs/tags/'+tag).stdout.split()[0],obj)
            manifest=repo/'manifest.json'
            manifest.write_text(json.dumps(dict(tag='dev-'+commit,commit=commit,tag_object=commit,files={'dev/state.yaml':'same'})))
            run(sys.executable,str(ROOT/'scripts/release.py'),'stamp',str(repo),tag,commit)
            stamped=json.loads(manifest.read_text())
            self.assertEqual((stamped['tag'],stamped['tag_object'],stamped['files']),(tag,obj,{'dev/state.yaml':'same'}))
            run('git','commit','--allow-empty','-m','next DEV')
            run('git','push','origin','main')
            newer=run('git','rev-parse','HEAD').stdout.strip()
            self.assertNotEqual(run(*command,newer,check=False).returncode,0)
