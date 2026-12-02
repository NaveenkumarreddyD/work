"""Release integrity tests reject altered files and unsafe package metadata."""
import subprocess
import sys
import hashlib
import importlib.util
import json
import tempfile
import unittest
from pathlib import Path

ROOT=Path(__file__).resolve().parents[1]
class ReleaseTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        spec=importlib.util.spec_from_file_location('release',ROOT/'scripts/release.py')
        cls.r=importlib.util.module_from_spec(spec); spec.loader.exec_module(cls.r)
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.addCleanup(self.tmp.cleanup)
        self.p=Path(self.tmp.name)
        (self.p/'dev').mkdir(); (self.p/'dev/state.yaml').write_text('state')
        self.manifest={'schema':2,'api':'orders-api','tier':'internal','tag':'kong-v1.0.0','tag_object':'c'*40,'commit':'a'*40,'deck':'1.70.0','files':{'dev/state.yaml':hashlib.sha256(b'state').hexdigest()},'environments':{'dev':{'enabled':True,'control_plane':'dev-internal','konnect_addr':'https://us.api.konghq.com','state':'dev/state.yaml'}}}
        self.save()
    def save(self): (self.p/'manifest.json').write_text(json.dumps(self.manifest))
    def verify(self): return self.r.verify_package(self.p,'orders-api','dev','dev-internal','https://us.api.konghq.com')
    def test_valid_package(self): self.assertEqual(self.verify()['commit'],'a'*40)
    def test_retained_v1_package_for_rollback(self):
        self.manifest['schema']=1
        self.manifest['environments']['dev']['gateway_url']='https://dev.example.com'
        (self.p/'tests.json').write_bytes(b'[]')
        self.manifest['files']['tests.json']=hashlib.sha256(b'[]').hexdigest()
        self.save()
        self.assertEqual(self.verify()['schema'],1)
        (self.p/'tests.json').write_bytes(b'{}')
        with self.assertRaisesRegex(ValueError,'checksum'):self.verify()
    def test_tampered_state_rejected(self):
        (self.p/'dev/state.yaml').write_text('altered')
        with self.assertRaisesRegex(ValueError,'checksum'):self.verify()
    def test_wrong_target_rejected(self):
        with self.assertRaisesRegex(ValueError,'target'):self.r.verify_package(self.p,'orders-api','dev','prod-internal','https://us.api.konghq.com')
    def test_disabled_target_rejected(self):
        self.manifest['environments']['dev']['enabled']=False;self.save()
        with self.assertRaisesRegex(ValueError,'disabled'):self.verify()
    def test_traversal_rejected(self):
        self.manifest['files']['../escape']='0'*64;self.save()
        with self.assertRaises(ValueError):self.verify()
    def test_symlink_rejected(self):
        (self.p/'dev/state.yaml').unlink();(self.p/'dev/state.yaml').symlink_to(self.p/'manifest.json')
        with self.assertRaisesRegex(ValueError,'symlink'):self.verify()
    def test_unlisted_file_rejected(self):
        (self.p/'extra').write_text('unreviewed')
        with self.assertRaisesRegex(ValueError,'unexpected'):self.verify()
    def test_missing_manifest_entry_rejected(self):
        del self.manifest['files']['dev/state.yaml'];self.save()
        with self.assertRaises(ValueError):self.verify()
    def test_diff_deletion_gate(self):
        with self.assertRaisesRegex(ValueError,'deletion'):
            self.r.check_diff({'summary':{'creating':0,'updating':0,'deleting':1,'total':1},'changes':{'creating':[],'updating':[],'deleting':[{'kind':'service'}]},'errors':[],'warnings':[]},False)
    def test_missing_diff_summary_fails_closed(self):
        with self.assertRaises(ValueError):self.r.check_diff({},True)
    def plan(self, suffix):
        service = {'id':'service-'+suffix,'name':'payments','host':'backend.example.com'}
        route = {'id':'route-'+suffix,'name':'pay','service':{'id':service['id']},'paths':['/pay']}
        plugin = {'id':'plugin-'+suffix,'name':'rate-limiting','service':{'id':service['id']}}
        entries = [{'kind':kind,'name':entity['name'],'body':{'new':entity}}
                   for kind,entity in [('service',service),('route',route),('plugin',plugin)]]
        return {'summary':{'creating':3,'updating':0,'deleting':0,'total':3},
                'changes':{'creating':entries,'updating':[],'deleting':[]},'warnings':[],'errors':[]}

    def test_replanned_creates_accept_new_ids_and_order(self):
        current=self.plan('second')
        current['changes']['creating'].reverse()
        self.r.compare_plans(self.plan('first'), current)

    def test_replanned_creates_reject_configuration_and_relationship_changes(self):
        for index,fields in [(0,{'host':'different.example.com'}),(1,{'paths':['/other']}),
                             (2,{'service':{'id':'existing-service'}})]:
            with self.subTest(fields=fields):
                current=self.plan('second')
                current['changes']['creating'][index]['body']['new'].update(fields)
                with self.assertRaisesRegex(ValueError,'changed'):
                    self.r.compare_plans(self.plan('first'),current)

    def test_delete_keeps_existing_identity(self):
        def deletion(uid):
            item={'kind':'service','name':'payments','body':{'old':{'id':uid},'new':None}}
            return {'summary':{'creating':0,'updating':0,'deleting':1,'total':1},
                    'changes':{'creating':[],'updating':[],'deleting':[item]}}
        self.r.compare_plans(deletion('existing'),deletion('existing'))
        with self.assertRaisesRegex(ValueError,'changed'):
            self.r.compare_plans(deletion('existing'),deletion('other'))


    def receipt(self,env='dev'):
        return {'schema':1,'status':'success','api':'orders-api','environment':env,'commit':'a'*40,
                'state_sha256':self.manifest['files']['dev/state.yaml'],'tag':'kong-v1.0.0','manifest_sha256':self.r.sha(self.p/'manifest.json'),
                'control_plane':'dev-internal','konnect_addr':'https://us.api.konghq.com',
                'build_url':'https://jenkins.example.invalid/job/Deploy-dev/1/'}
    def test_same_commit_predecessor_accepted(self):
        self.r.check_receipt(self.manifest,'uat',self.receipt(),'DEPLOY',self.p)
    def test_changed_dev_state_cannot_promote(self):
        receipt = self.receipt()
        receipt['state_sha256'] = '0' * 64
        with self.assertRaisesRegex(ValueError,'tested DEV artifact'):
            self.r.check_receipt(self.manifest,'uat',receipt,'DEPLOY',self.p)

    def test_wrong_commit_cannot_promote(self):
        r=self.receipt();r['commit']='b'*40
        with self.assertRaisesRegex(ValueError,'commit'):self.r.check_receipt(self.manifest,'uat',r,'DEPLOY',self.p)
    def test_cannot_skip_uat_before_preprod(self):
        with self.assertRaisesRegex(ValueError,'predecessor'):self.r.check_receipt(self.manifest,'preprod',self.receipt(),'DEPLOY',self.p)
    def test_failed_predecessor_rejected(self):
        r=self.receipt();r['status']='failed'
        with self.assertRaises(ValueError):self.r.check_receipt(self.manifest,'uat',r,'DEPLOY',self.p)
    def test_rollback_requires_known_good_destination_package(self):
        r=self.receipt();self.r.check_receipt(self.manifest,'dev',r,'ROLLBACK',self.p)
        r['manifest_sha256']='f'*64
        with self.assertRaisesRegex(ValueError,'package'):self.r.check_receipt(self.manifest,'dev',r,'ROLLBACK',self.p)
    def test_release_identity_checks_tag_and_object(self):
        self.manifest['tag_object']='c'*40;self.save()
        self.r.check_identity(self.p,'kong-v1.0.0','a'*40,'c'*40)
        with self.assertRaisesRegex(ValueError,'identity'):self.r.check_identity(self.p,'kong-v1.0.0','a'*40,'d'*40)
    def test_dev_package_cannot_deploy_to_higher_environment(self):
        self.manifest['tag']='dev-'+'a'*40;self.save()
        with self.assertRaisesRegex(ValueError,'DEV'):self.r.check_receipt(self.manifest,'uat',self.receipt(),'DEPLOY',self.p)


class PromotionCatalogTests(unittest.TestCase):
    def test_tag_selection_requires_exact_predecessor(self):
        sys.path.insert(0,str(ROOT/'scripts'))
        from catalog import publish, receipt
        self.addCleanup(sys.path.pop,0)
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            package = root/'source'
            package.mkdir()
            api = 'billing-payments'
            commit = 'a'*40
            tag = 'kong-v1.0.0'
            manifest = dict(api=api, tag=tag, commit=commit, files={'dev/state.yaml':'abc'},
                            environments={env:dict(control_plane=env, konnect_addr='region')
                                          for env in ('dev','uat','preprod','prod')})
            source = package/'manifest.json'
            source.write_text(json.dumps(manifest))
            publish(root, package)
            publish(root, package)
            stored = root/'packages'/tag/api
            with self.assertRaisesRegex(ValueError,'Missing successful dev'):
                receipt(root,stored,'uat')
            with self.assertRaisesRegex(ValueError,'Missing successful uat'):
                receipt(root,stored,'preprod')

            evidence = root/'receipt.json'
            for env, following in [('dev','uat'),('uat','preprod'),('preprod','prod')]:
                evidence.write_text(json.dumps(dict(schema=1,status='success',api=api,environment=env,
                    commit=commit,manifest_sha256=hashlib.sha256(source.read_bytes()).hexdigest(),
                    state_sha256='abc',control_plane=env,konnect_addr='region')))
                receipt(root,stored,env,evidence)
                receipt(root,stored,following)
            manifest['commit']='b'*40
            source.write_text(json.dumps(manifest))
            with self.assertRaisesRegex(ValueError,'already bound'):
                publish(root,package)
            with self.assertRaisesRegex(ValueError,'Missing successful dev'):
                receipt(root,package,'uat')


class RegistryTests(unittest.TestCase):
    def test_ref_binding_is_append_only(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d);pkg=p/'pkg';pkg.mkdir();reg=p/'registry';reg.mkdir()
            m={'api':'orders-api','tag':'kong-v1.0.0','commit':'a'*40,'tag_object':'b'*40}
            (pkg/'manifest.json').write_text(json.dumps(m))
            run=lambda:subprocess.run([sys.executable,str(ROOT/'scripts/release.py'),'register',str(reg),str(pkg)],capture_output=True,text=True)
            self.assertEqual(run().returncode,0)
            self.assertEqual(run().returncode,0)
            m['tag_object']='c'*40;(pkg/'manifest.json').write_text(json.dumps(m))
            self.assertNotEqual(run().returncode,0)
    def test_registry_directory_must_be_provisioned(self):
        with tempfile.TemporaryDirectory() as d:
            r=subprocess.run([sys.executable,str(ROOT/'scripts/release.py'),'register',d+'/missing',d],capture_output=True,text=True)
            self.assertNotEqual(r.returncode,0)
