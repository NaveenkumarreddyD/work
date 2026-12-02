"""Exercise the sample upstream via HTTP using its fixture endpoints."""
import json
import sys
import threading
import unittest
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import urlopen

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
                for path in ('/billing/payments/v1', '/billing/payments/v1/PAY-123', '/customer/profiles/v1'):
                    with self.subTest(path=path), urlopen(base+path,timeout=3) as response:
                        self.assertEqual(response.status, 200)
                        self.assertIsInstance(json.load(response), dict)
                with self.assertRaises(HTTPError) as missing:
                    urlopen(base+'/billing/payments/v1/UNKNOWN',timeout=3)
                self.assertEqual(missing.exception.code, 404)
            finally:
                server.shutdown()
                thread.join()
