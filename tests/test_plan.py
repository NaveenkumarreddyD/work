import sys
import unittest
from pathlib import Path
from copy import deepcopy
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'scripts'))
from plan import check_diff, compare_plans, redact


class PlanTests(unittest.TestCase):
    def setUp(self):
        self.plan = {'summary': {'creating':0,'updating':1,'deleting':0,'total':1},
                     'changes': {'creating':[],'updating':[{'kind':'service','name':'billing-payments'}],'deleting':[]}}

    def test_changed_plan_requires_review(self):
        changed = deepcopy(self.plan)
        changed['changes']['updating'][0]['name']='customer-profiles'
        with self.assertRaisesRegex(ValueError,'plan changed'):
            compare_plans(self.plan,changed)

    def test_deletion_blocked(self):
        self.plan['summary'].update(total=2,deleting=1)
        self.plan['changes']['deleting'].append({'kind':'route'})
        with self.assertRaisesRegex(ValueError,'deletion'):
            check_diff(self.plan,False)

    def test_redacted_plan_masks_secrets(self):
        self.assertEqual(redact({'config':{'password':'private'}}),{'config':{'password':'[REDACTED]'}})
