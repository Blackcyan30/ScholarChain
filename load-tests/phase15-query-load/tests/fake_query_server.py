"""TEST SCOPE ONLY: a loopback stand-in for the deployed query API.

FakeQueryServer is a clearly named fake for the load generator tests.
It never serves real data and is never imported by loadgen.py or derive.py.
"""

import json
import threading
import time
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


class Drip:
    """A reply body sent one byte at a time, `interval` seconds apart (slow-drip server)."""

    def __init__(self, body, interval):
        self.body, self.interval = body, interval


class FakeQueryServer:
    """Serve POST /v1/query and GET /v1/evidence/<id> on 127.0.0.1 with scripted behavior.

    `behavior(body_dict) -> (status, delay_seconds, document)` decides each POST reply.
    """

    def __init__(self, behavior=None, evidence_status=200):
        self.behavior = behavior or (lambda body: (200, 0.0, None))
        self.evidence_status = evidence_status
        self.lock = threading.Lock()
        self.posts = []
        self.gets = []
        self.inflight = 0
        self.max_inflight = 0
        server = self

        class Handler(BaseHTTPRequestHandler):
            protocol_version = "HTTP/1.1"

            def log_message(self, *args):
                pass

            def reply(self, status, document):
                drip = document if isinstance(document, Drip) else None
                if drip:
                    payload = drip.body
                elif isinstance(document, bytes):
                    payload = document
                else:
                    payload = json.dumps(document).encode("utf-8")
                self.send_response(status)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.send_header("Content-Length", str(len(payload)))
                self.send_header("X-Trace-Id", f"trace-{uuid.uuid4()}")
                self.send_header("X-Request-Id", f"req-{uuid.uuid4()}")
                self.send_header("Connection", "close")
                self.end_headers()
                try:
                    if drip:
                        for index in range(len(payload)):
                            self.wfile.write(payload[index:index + 1])
                            self.wfile.flush()
                            time.sleep(drip.interval)
                    else:
                        self.wfile.write(payload)
                except OSError:
                    pass

            def do_POST(self):
                length = int(self.headers.get("Content-Length", "0"))
                raw = self.rfile.read(length)
                body = json.loads(raw)
                with server.lock:
                    server.posts.append({
                        "path": self.path,
                        "authorization": self.headers.get("Authorization"),
                        "idempotency_key": self.headers.get("Idempotency-Key"),
                        "body": body,
                    })
                    server.inflight += 1
                    server.max_inflight = max(server.max_inflight, server.inflight)
                try:
                    status, delay, document = server.behavior(body)
                    time.sleep(delay)
                    if document is None:
                        document = server.answer(body, status)
                    self.reply(status, document)
                finally:
                    with server.lock:
                        server.inflight -= 1

            def do_GET(self):
                with server.lock:
                    server.gets.append({"path": self.path,
                                        "authorization": self.headers.get("Authorization")})
                evidence = self.path.rsplit("/", 1)[-1]
                self.reply(server.evidence_status, {
                    "evidenceId": evidence, "sourceUri": "fixture://fake",
                    "sourceRecordId": "fake-record"})

        self.httpd = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.httpd.daemon_threads = True
        self.thread = threading.Thread(target=self.httpd.serve_forever, daemon=True)

    @staticmethod
    def answer(body, status):
        if status == 200:
            evidence = [f"evidence:{uuid.uuid4().hex}" for _ in range(3)]
            return {"schemaVersion": 1, "queryId": f"query-{uuid.uuid4().hex}",
                    "mode": "synchronous", "answer": {"summary": "fake", "researchers": []},
                    "claims": [{"claimId": "c1", "text": "fake", "evidenceIds": evidence,
                                "verificationStatus": "VERIFIED"}],
                    "abstained": False, "links": {}}
        if status == 202:
            return {"schemaVersion": 1, "queryId": f"query-{uuid.uuid4().hex}",
                    "mode": "asynchronous", "status": "QUEUED"}
        return {"error": "SERVICE_UNAVAILABLE" if status >= 500 else "INVALID_REQUEST",
                "traceId": "trace-in-body"}

    @property
    def origin(self):
        host, port = self.httpd.server_address[:2]
        return f"http://{host}:{port}"

    def __enter__(self):
        self.thread.start()
        return self

    def __exit__(self, *exc):
        self.httpd.shutdown()
        self.httpd.server_close()
