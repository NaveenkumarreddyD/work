"""Loopback-only upstream for the example Payments and Profiles contracts."""
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PAYMENT = {"paymentId": "PAY-123", "amount": 1250, "currency": "USD"}
PROFILE = {"profileId": "DEMO-1001", "displayName": "Demo Customer"}
RESPONSES = {
    "/billing/payments/v1": {"payments": [PAYMENT]},
    "/billing/payments/v1/PAY-123": PAYMENT,
    "/customer/profiles/v1": {"profiles": [PROFILE]},
}


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        body = RESPONSES.get(self.path)
        payload = json.dumps(body if body is not None else {"message": "Not found"}).encode()
        self.send_response(200 if body is not None else 404)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", 8080), Handler).serve_forever()
