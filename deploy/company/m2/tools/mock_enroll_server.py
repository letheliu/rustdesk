#!/usr/bin/env python3
"""Minimal local POST /api/enroll receiver for M2 acceptance (M3 replaces it)."""
import json
import sys
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, HTTPServer


class Handler(BaseHTTPRequestHandler):
    log_path = "enroll-requests.jsonl"

    def do_POST(self):
        if self.path != "/api/enroll":
            self.send_error(404)
            return
        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length)
        try:
            body = json.loads(raw.decode("utf-8"))
        except Exception:
            self.send_error(400, "invalid json")
            return
        token = self.headers.get("X-Enroll-Token", "")
        record = {
            "received_at": datetime.now(timezone.utc).isoformat(),
            "token_present": bool(token),
            "token_length": len(token),
            "body": body,
        }
        with open(self.log_path, "a", encoding="utf-8") as handle:
            handle.write(json.dumps(record, ensure_ascii=False) + "\n")
        payload = b'{"ok":true}'
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def log_message(self, *args):
        pass


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8899
    if len(sys.argv) > 2:
        Handler.log_path = sys.argv[2]
    print(f"mock enroll server listening on http://127.0.0.1:{port}/api/enroll", flush=True)
    HTTPServer(("127.0.0.1", port), Handler).serve_forever()
