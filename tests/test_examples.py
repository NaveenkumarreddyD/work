"""Exercise the sample upstream via HTTP using the paths from the smoke definitions."""
import json
import sys
import threading
import unittest
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import urlopen

import yaml

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT/'examples'))
from demo_backend import Handler, ThreadingHTTPServer


class ExampleTests(unittest.TestCase):
    def test_live_example_responses(self):
        with ThreadingHTTPServer(('127.0.0.1', 0), Handler) as server:
            thread = threading.Thread(target=server.serve_forever)
            thread.start()
            try:
                base = f'http://127.0.0.1:{server.server_port}'
                for path in (ROOT/'apis').glob('*/*/tests.yaml'):
                    for case in yaml.safe_load(path.read_text())['tests']:
                        if case['auth'] != 'valid':
                            continue  # Authentication is enforced by the gateway.
                        with self.subTest(case=case['path']), urlopen(base+case['path'],timeout=3) as response:
                            body = response.read().decode()
                            self.assertIsInstance(json.loads(body), dict)
                            self.assertEqual(response.status, case['expected_status'])
                            self.assertIn(case['body_contains'], body)
                with self.assertRaises(HTTPError) as missing:
                    urlopen(base+'/billing/payments/v1/UNKNOWN',timeout=3)
                self.assertEqual(missing.exception.code, 404)
            finally:
                server.shutdown()
                thread.join()
