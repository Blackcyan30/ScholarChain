"""Run the assembled service JAR against loopback AWS protocol stand-ins."""

import argparse
import base64
from collections import Counter, deque
from contextlib import contextmanager
from hashlib import md5, sha256
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from math import isfinite
from pathlib import Path
import re
import socket
import subprocess
from tempfile import TemporaryFile
from threading import Event, Lock, Thread
from time import monotonic, sleep, time_ns
from urllib.error import HTTPError, URLError
from urllib.parse import unquote, urlsplit
from urllib.request import Request, urlopen


RESEARCHER = "researcher:sc1:" + "b" * 32
SECOND_RESEARCHER = "researcher:sc1:" + "c" * 32
THIRD_RESEARCHER = "researcher:sc1:" + "d" * 32
TOPIC = "topic:sc1:" + "e" * 32
WORK = "work:dblp:conf/test/Local00"
SNAPSHOT = "snapshot:dblp:local-packaged-smoke"
METRIC_VERSION = "researcher-graph-analytics-v1"
TOKEN = "fixture-only-bearer-token-used-by-the-local-packaged-smoke"
BUCKET = "scholarchain-local-fixture"
METRICS = "replay/runtime-metrics/part-00000"
MANIFEST = "_load-manifests.ndjson"
INDEX = "_publication-index.ndjson"
RUN_MANIFEST = "_run-manifest.json"
NEPTUNE_ERROR_TEXT = "fixture-specific private Neptune error"
TABLES = {name: f"fixture-{name}" for name in (
    "RunLedger", "EntityLinkCache", "QuerySession", "EvidenceBundle", "ArtifactRegistry"
)}
SHARD_ROWS = 9


def encoded(document):
    return json.dumps(document, separators=(",", ":")).encode("utf-8")


def digest(raw):
    return "sha256:" + sha256(raw).hexdigest()


def stable_key(prefix, *fields):
    return prefix + ":" + sha256("\x1f".join(fields).encode()).hexdigest()[:32]


def provenance(policy, records):
    return dict(sourceType="SCHOLARCHAIN", sourceRecordIds=records, snapshotId=None,
                runId=RUN, policyVersion=policy, promptVersion=None)


def wire(record_type, **fields):
    return dict(recordType=record_type, schemaVersion=1, **fields)


RUN_CONFIG_DIGEST = digest(b"local packaged smoke configuration")
RUN = stable_key("run", "scholarchain/run/v1", "spark-graph-export", "fixture-v1",
                 "1", RUN_CONFIG_DIGEST, "1", "1", SNAPSHOT, "0", "2",
                 "windowEndYear", "2024", "windowStartYear", "2000")
ROOT = f"local-publication/run_id={RUN.split(':')[1]}/window=2000-2024"


def run_manifest():
    return encoded(wire("RunManifest", runId=RUN, jobName="spark-graph-export",
                        codeVersion="fixture-v1", configVersion=1, configDigest=RUN_CONFIG_DIGEST,
                        attempt=1, inputSnapshotIds=[SNAPSHOT], inputRunIds=[],
                        parameters={"windowStartYear": "2000", "windowEndYear": "2024"}))


def metric(researcher, count):
    return wire(
        "ResearcherMetrics", researcherId=researcher, publicationCount=1,
        distinctCoauthorCount=count, totalCoauthorOccurrences=count,
        averageCoauthorsPerPaper=count, maximumCoauthorsOnOnePaper=count,
        maximumTeamWorkIds=[WORK], weightedDegree=1.0, componentId=RESEARCHER,
        componentSize=3, communityId=None, bridgeScore=None, coreness=None,
        windowStartYear=2000, windowEndYear=2024,
        provenance=provenance(METRIC_VERSION, [researcher, WORK]),
    )


def load_manifest(destination, key, data, count, sources):
    return wire("LoadManifest", runId=RUN, destination=destination,
                artifactUri=f"s3://{BUCKET}/{key}", contentHash=digest(data),
                recordCount=count, sourcePointers=sources,
                provenance=provenance("local-publication-v1", [RUN]))


def retention_headers(data, sources):
    return {"x-amz-meta-sha256": digest(data),
            "x-amz-meta-sources": base64.b64encode(encoded(sources)).decode("ascii")}


def graph_node(researcher, label):
    return {"nodeId": researcher, "nodeClasses": ["Researcher"],
            "properties": {"displayName": label, "runId": RUN, "graphRunId": RUN,
                           "sourceType": "SCHOLARCHAIN", "sourceRecordIds": encoded([WORK]).decode(),
                           "policyVersion": "fixture-graph-v1"}}


def graph_neighbor(researcher, label):
    policy = "fixture-graph-v1"
    key = stable_key("edge", "scholarchain/graph-edge/v1", "COAUTHORED_WITH", RESEARCHER,
                     researcher, policy, "1", WORK)
    return {"node": graph_node(researcher, label), "path": [
        {"edgeId": key, "fromId": RESEARCHER, "toId": researcher, "edgeType": "COAUTHORED_WITH",
         "properties": {"runId": RUN, "graphRunId": RUN, "sourceType": "SCHOLARCHAIN",
                        "sourceRecordIds": encoded([WORK]).decode(), "policyVersion": policy,
                        "coauthorEdgeId": "coauthor:" + researcher[-32:],
                        "jointPublicationCount": 1, "firstCollaborationYear": 2020,
                        "lastCollaborationYear": 2020}}
    ]}


class CloudFixture:
    def __init__(self):
        self.lock = Lock()
        self.calls = Counter()
        self.items = {}
        self.failures = []
        self.deleted = Event()
        self.published = []
        self.embed_failed = False
        self.retried = False
        self.visibility_receipts = []
        self.messages = deque()
        self.objects = {}
        metrics = b"".join(encoded(metric(row, count)) + b"\n" for row, count in (
            (RESEARCHER, 2), (SECOND_RESEARCHER, 1),
        ))
        manifest = encoded(load_manifest("S3", f"{ROOT}/{METRICS}", metrics, 2, [RUN])) + b"\n"
        published = ((MANIFEST, manifest), (METRICS, metrics), (RUN_MANIFEST, run_manifest()))
        index = b"".join(encoded({"path": path, "sha256": digest(raw).split(":")[1]}) + b"\n"
                         for path, raw in published)
        self.manifest_hash = digest(manifest)
        for name, raw in (*published, (INDEX, index),
                          ("_SUCCESS", (digest(index) + "\n").encode())):
            self.objects[f"/{BUCKET}/{ROOT}/{name}"] = (raw, {})

        sources = [WORK]
        documents = []
        for index in range(SHARD_ROWS):
            text = f"Researcher A collaborates on the local known-answer graph. Fixture row {index}.".encode()
            text_key = f"{ROOT}/texts/chunk-{index}.txt"
            entity = RESEARCHER if index == 0 else TOPIC if index == 1 else f"researcher:sc1:{index:032x}"
            document_type = "TOPIC_INSTITUTION_SUMMARY" if index == 1 else "RESEARCHER_PROFILE"
            text_hash = digest(text)
            documents.append(wire(
                "SemanticDocument", documentId=stable_key("chunk", "scholarchain/chunk/v1", entity,
                                                            "profile-v1", document_type, "", text_hash),
                documentType=document_type, entityId=entity, sourceVersion="profile-v1",
                ordinal=None, windowStartYear=2000, windowEndYear=2024, textHash=text_hash,
                textS3Uri=f"s3://{BUCKET}/{text_key}", sourcePointers=sources,
                provenance=provenance("profile-v1", sources),
            ))
            self.objects[f"/{BUCKET}/{text_key}"] = (text, retention_headers(text, sources))
        work_key = f"{ROOT}/replay/vector-jobs/part-00000"
        jobs = b"".join(encoded(row) + b"\n" for row in documents)
        self.objects[f"/{BUCKET}/{work_key}"] = (jobs, retention_headers(jobs, sources))
        self.work = encoded(load_manifest("S3_VECTORS", work_key, jobs, SHARD_ROWS, sources)).decode()
        self.messages.extend((
            ("poison", "this is not a LoadManifest"),
            ("work", self.work),
        ))

    def dynamo(self, operation, body):
        with self.lock:
            if operation == "GetItem":
                key = self.key(body["TableName"], body["Key"])
                return 200, {"Item": self.items[key]} if key in self.items else {}
            assert operation == "PutItem", operation
            item = body["Item"]
            key = self.key(body["TableName"], item)
            previous = self.items.get(key)
            condition = body["ConditionExpression"]
            if condition == "attribute_not_exists(#pk)":
                accepts = previous is None
            else:
                assert condition == "#revision = :expected", condition
                expected = body["ExpressionAttributeValues"][":expected"]
                accepts = previous is not None and previous["revision"] == expected
            if not accepts:
                return 400, {"__type": "ConditionalCheckFailedException"}
            self.items[key] = item
            return 200, {}

    @staticmethod
    def key(table, row):
        assert table in TABLES.values(), table
        return table, row["pk"]["S"], row["sk"]["S"]

    def queue(self, operation, body):
        assert body["QueueUrl"].endswith("/123456789012/embedding")
        with self.lock:
            if operation == "ReceiveMessage":
                assert body["MaxNumberOfMessages"] == 1
                if self.messages:
                    receipt, message = self.messages.popleft()
                    return {"Messages": [{"MessageId": receipt, "ReceiptHandle": receipt,
                                          "Body": message,
                                          "MD5OfBody": md5(message.encode(), usedforsecurity=False).hexdigest()}]}
            elif operation == "DeleteMessage":
                assert body["ReceiptHandle"] == "work", "incomplete or malformed delivery acknowledged"
                assert len(self.published) == SHARD_ROWS, "acknowledged before the shard completed"
                self.deleted.set()
                return {}
            elif operation == "ChangeMessageVisibility":
                assert 60 <= body["VisibilityTimeout"] <= 180, body["VisibilityTimeout"]
                assert body["ReceiptHandle"] == "work"
                self.visibility_receipts.append(body["ReceiptHandle"])
                return {}
            else:
                raise AssertionError(operation)
        sleep(0.05)
        return {"Messages": []}

    def dispatch(self, method, path, target, body):
        if target.startswith("DynamoDB_"):
            return self.dynamo(target.rsplit(".", 1)[1], body)
        if target.startswith("AmazonSQS."):
            return 200, self.queue(target.rsplit(".", 1)[1], body)
        if method == "GET":
            return (200, self.objects[path]) if path in self.objects else (404, {})
        if path.endswith("/converse"):
            assert "/model/amazon.nova-lite-v1:0/" in path
            prompt_data = json.loads(body["messages"][0]["content"][0]["text"])
            claims = [row["claim"] for row in prompt_data["descriptiveSources"]]
            if "most distinct coauthors" in prompt_data["question"]:
                claim = next(row for row in prompt_data["authoritativeClaims"]
                             if row["field"] == "DISTINCT_COAUTHOR_COUNT")
                assert claim["subjects"] == [RESEARCHER] and claim["value"] == "2", claim
                claims.insert(0, claim)
            else:
                assert not prompt_data["authoritativeClaims"] and claims
            proposal = {"schemaVersion": "answer-claims-v1", "claims": claims}
            return 200, {"output": {"message": {"role": "assistant", "content": [
                {"text": encoded(proposal).decode()}
            ]}}, "stopReason": "end_turn", "usage": {"inputTokens": 20, "outputTokens": 10,
                                                       "totalTokens": 30}}
        if path.endswith("/invoke"):
            assert "/model/amazon.titan-embed-text-v2:0/" in path
            assert body["dimensions"] == 256
            assert ("Researcher A collaborates" in body["inputText"] or
                    "most distinct coauthors" in body["inputText"] or
                    "Describe the research context" in body["inputText"])
            if f"Fixture row {SHARD_ROWS - 1}." in body["inputText"] and not self.embed_failed:
                self.embed_failed = True
                return 500, {"message": "fixture upstream failure"}
            return 200, {"embedding": [1.0] + [0.0] * 255}
        if path == "/PutVectors":
            assert body["vectorBucketName"] == "fixture-vectors"
            assert body["indexName"] in ("researcher-profile-v1", "topic-institution-summary-v1")
            for item in body["vectors"]:
                assert item["metadata"]["runId"] == RUN
                assert not any(current["key"] == item["key"] for current in self.published)
                self.published.append({**item, "index": body["indexName"]})
            return 200, {}
        if path == "/QueryVectors":
            assert body["filter"]["runId"] == RUN
            matches = [{"key": item["key"], "metadata": item["metadata"], "distance": 0.0}
                       for item in self.published if body["indexName"] == item["index"]
                       and all(item["metadata"].get(k) == v for k, v in body["filter"].items())]
            return 200, {"vectors": matches[:body["topK"]]}
        if path == "/opencypher":
            params = json.loads(body["parameters"])
            assert params["runId"] == RUN
            if " AS path" in body["query"]:
                assert params["nodeId"] == RESEARCHER and "COAUTHORED_WITH" in params["edgeTypes"]
                rows = [graph_neighbor(SECOND_RESEARCHER, "Researcher B"),
                        graph_neighbor(THIRD_RESEARCHER, "Researcher C")]
                return 200, {"results": [row for row in rows if row["node"]["nodeId"] > params["afterId"]]}
            if params["nodeId"] == RESEARCHER:
                return 200, {"results": [graph_node(RESEARCHER, "Researcher A")]}
            if params["nodeId"] == SECOND_RESEARCHER:
                sleep(0.060)
                return 500, {"message": NEPTUNE_ERROR_TEXT}
            return 200, {"results": []}
        raise AssertionError((method, path, target))


def handler_for(fixture):
    class Handler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, *args):
            pass

        def do_GET(self):
            self.respond()

        def do_POST(self):
            self.respond()

        def respond(self):
            path = unquote(urlsplit(self.path).path)
            target = self.headers.get("X-Amz-Target", "")
            fixture.calls[target or path] += 1
            try:
                raw = self.rfile.read(int(self.headers.get("Content-Length", "0")))
                status, response = fixture.dispatch(self.command, path, target,
                                                    json.loads(raw) if raw else None)
            except (BrokenPipeError, ConnectionResetError):
                self.close_connection = True
                return
            except (AssertionError, KeyError, StopIteration, ValueError) as error:
                fixture.failures.append(f"{self.command} {path} {target}: {error}")
                status, response = 500, {}
            if isinstance(response, tuple):
                data, headers = response
            else:
                data, headers = encoded(response), {"Content-Type": "application/json"}
            try:
                self.send_response(status)
                self.send_header("Content-Length", str(len(data)))
                self.send_header("Connection", "close")
                for key, value in headers.items():
                    self.send_header(key, value)
                self.end_headers()
                self.wfile.write(data)
            except (BrokenPipeError, ConnectionResetError):
                self.close_connection = True

    return Handler


@contextmanager
def cloud_server(fixture):
    with ThreadingHTTPServer(("127.0.0.1", 0), handler_for(fixture)) as server:
        thread = Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            yield f"http://127.0.0.1:{server.server_port}"
        finally:
            server.shutdown()
            thread.join()


def environment(fixture, endpoint, role):
    public_routes = ["query", "job", "job-result", "evidence", "query-evidence", "explain",
                     "graph-node", "graph-neighbors"]
    secret = {"version": 1, "authorization": [{"sha256": sha256(TOKEN.encode()).hexdigest(),
              "subject": "local-reader", "tenant": "course", "routes": public_routes}],
              "dynamoTables": TABLES, "graphCursorKey": "01" * 32}
    graph = {"version": 1, "tenants": {"course": {"runId": RUN, "metricVersion": METRIC_VERSION,
             "yearFrom": 2000, "yearTo": 2024, "snapshotId": SNAPSHOT,
             "manifestUri": f"s3://{BUCKET}/{ROOT}/{MANIFEST}",
             "manifestSha256": fixture.manifest_hash}}}
    env = {
        "AWS_REGION": "us-east-2",
        "AWS_ENDPOINT_URL": endpoint,
        "AWS_ENDPOINT_URL_DYNAMODB": endpoint,
        "AWS_ENDPOINT_URL_S3": endpoint,
        "AWS_ENDPOINT_URL_S3_VECTORS": endpoint,
        "AWS_ENDPOINT_URL_BEDROCK_RUNTIME": endpoint,
        "AWS_ENDPOINT_URL_SQS": endpoint,
        "AWS_ACCESS_KEY_ID": "fixture",
        "AWS_SECRET_ACCESS_KEY": "fixture",
        "AWS_EC2_METADATA_DISABLED": "true",
        "AWS_MAX_ATTEMPTS": "1",
        "SCHOLARCHAIN_COMPONENT": role,
        "SCHOLARCHAIN_NEPTUNE_ENDPOINT": endpoint,
        "SCHOLARCHAIN_GRAPH_CONFIG": encoded(graph).decode(),
        "SCHOLARCHAIN_ANSWER_MODEL": "amazon.nova-lite-v1:0",
        "SCHOLARCHAIN_ANSWER_MODEL_VERSION": "v1",
        "SCHOLARCHAIN_EMBEDDING_MODEL": "amazon.titan-embed-text-v2:0",
        "SCHOLARCHAIN_VECTOR_BUCKET": "fixture-vectors",
        "SCHOLARCHAIN_VECTOR_DIMENSION": "256",
        "SCHOLARCHAIN_RAG_BUCKET": BUCKET,
    }
    if role == "worker":
        env["SCHOLARCHAIN_DYNAMO_TABLES"] = encoded(TABLES).decode()
        env["SCHOLARCHAIN_EMBEDDING_QUEUE"] = f"{endpoint}/123456789012/embedding"
    else:
        env["SCHOLARCHAIN_API_CONFIG"] = encoded(secret).decode()
        with socket.socket() as reserved:
            reserved.bind(("127.0.0.1", 0))
            env["SCHOLARCHAIN_PORT"] = str(reserved.getsockname()[1])
    return env


def request(endpoint, path, *, body=None, authorize=True, key=None):
    headers = {"Content-Type": "application/json"}
    if authorize:
        headers["Authorization"] = f"Bearer {TOKEN}"
    if key:
        headers["Idempotency-Key"] = key
    data = encoded(body) if body is not None else None
    try:
        with urlopen(Request(endpoint + path, data, headers), timeout=18) as response:
            return response.status, json.load(response)
    except HTTPError as error:
        return error.code, json.load(error)


def wait_until_ready(process, endpoint):
    deadline = monotonic() + 15
    while monotonic() < deadline and process.poll() is None:
        try:
            if request(endpoint, "/readyz", authorize=False)[0] == 200:
                return
        except URLError:
            pass
        sleep(0.1)
    raise AssertionError("packaged service did not become ready")


@contextmanager
def service(java, jar, environment, *, stdout=subprocess.PIPE):
    process = subprocess.Popen([java, "-Xmx256m", "-jar", jar], env=environment,
                               stdout=stdout, stderr=subprocess.PIPE, text=True)
    try:
        yield process
    finally:
        terminated_early = process.poll() is not None
        if not terminated_early:
            process.terminate()
        try:
            _, err = process.communicate(timeout=8)
        except subprocess.TimeoutExpired:
            process.kill()
            process.communicate()
            raise AssertionError("packaged service did not shut down") from None
        assert not terminated_early, f"packaged role exited {process.returncode}: {err.strip()}"


def expect_foreign_snapshot_rejected(java, jar, fixture, endpoint):
    config = environment(fixture, endpoint, "query")
    graph = json.loads(config["SCHOLARCHAIN_GRAPH_CONFIG"])
    graph["tenants"]["course"]["snapshotId"] = "snapshot:dblp:foreign-2024"
    config["SCHOLARCHAIN_GRAPH_CONFIG"] = encoded(graph).decode()
    try:
        failed = subprocess.run([java, "-Xmx256m", "-jar", jar], env=config, capture_output=True,
                                text=True, timeout=8, check=False)
    except subprocess.TimeoutExpired as error:
        raise AssertionError(
            "query stayed running with a foreign snapshot and the right digest"
        ) from error
    assert failed.returncode == 1
    assert "The approved graph publication could not be verified." in failed.stderr


def verify_neptune_metrics(output, environment_name, query_count, started_ms, finished_ms):
    emitted = [json.loads(line) for line in output.splitlines() if line.startswith('{"_aws":')]
    # The service also emits its own ApiErrors metric (namespace ScholarChain) for the 503;
    # only the per-query Neptune metrics are counted here.
    metrics = [m for m in emitted if m["_aws"]["CloudWatchMetrics"][0]["Namespace"] == "ScholarChain/Neptune"]
    assert len(metrics) == query_count, metrics
    others = [m for m in emitted if m not in metrics]
    assert all(m.keys() == {"_aws", "Environment", "ApiErrors"} for m in others), others
    labels = [{"Name": "QueryDurationMs", "Unit": "Milliseconds"},
              {"Name": "QueryErrors", "Unit": "Count"}]
    for metric in metrics:
        assert metric.keys() == {"_aws", "Environment", "QueryDurationMs", "QueryErrors"}, metric
        assert metric["Environment"] == environment_name
        aws = metric["_aws"]
        timestamp = aws["Timestamp"]
        assert type(timestamp) is int and started_ms <= timestamp <= finished_ms, aws
        assert aws["CloudWatchMetrics"] == [
            {"Namespace": "ScholarChain/Neptune", "Dimensions": [["Environment"]], "Metrics": labels}
        ]
        duration = metric["QueryDurationMs"]
        assert type(duration) in (int, float) and isfinite(duration) and duration >= 0, metric
        assert type(metric["QueryErrors"]) is int and metric["QueryErrors"] in (0, 1)
    assert [metric["QueryErrors"] for metric in metrics] == [0] * (query_count - 1) + [1]
    assert metrics[-1]["QueryDurationMs"] >= 50, metrics[-1]
    assert all(value not in output for value in (NEPTUNE_ERROR_TEXT, "MATCH (n)", RESEARCHER, TOKEN))


def smoke(java, jar):
    fixture = CloudFixture()
    with cloud_server(fixture) as endpoint:
        query = environment(fixture, endpoint, "query")
        base = f"http://127.0.0.1:{query['SCHOLARCHAIN_PORT']}"
        with service(java, jar, query) as process:
            wait_until_ready(process, base)
            assert request(base, "/healthz", authorize=False) == (200, {"status": "ok"})
            question = {"question": "Who has the most distinct coauthors?",
                        "retrieval": {"mode": "graph-only"}}
            status, answer = request(base, "/v1/query", body=question, key="packaged-proof")
            audits = [json.loads(row["payload"]["S"]) for (_, _, sort), row in fixture.items.items()
                      if sort == "audit-v1"]
            assert status == 200 and not answer["abstained"], (status, answer, fixture.failures,
                                                              [audit["stages"] for audit in audits])
            assert len(answer["claims"]) == 1, answer
            claim = answer["claims"][0]
            assert claim["verificationStatus"] == "VERIFIED" and RESEARCHER in claim["text"]
            evidence_id = claim["evidenceIds"][0]
            assert re.fullmatch(r"evidence:[0-9a-f]{32}", evidence_id), evidence_id
            status, evidence = request(base, f"/v1/evidence/{evidence_id}")
            assert status == 200 and evidence["evidenceId"] == evidence_id, (status, evidence)
            assert evidence["evidenceType"] == "METRIC" and evidence["provenance"]["runId"] == RUN
            assert evidence["subjectIds"] == [RESEARCHER]
            assert evidence["sourceUri"].startswith("urn:scholarchain:researcher-metric:")
            assert f"s3://{BUCKET}/{ROOT}/{METRICS}" in evidence["sourceUri"]
            status, audit = request(base, f"/v1/explain/{answer['queryId']}")
            assert status == 200 and audit["evidenceIds"] == [evidence_id], (status, audit)
            assert audit["plan"]["provenance"]["snapshotId"] == SNAPSHOT
            assert request(base, "/v1/query", body=question, key="packaged-proof") == (200, answer)
            assert request(base, f"/v1/evidence/{evidence_id}", authorize=False)[0] == 401
            question["retrieval"]["mode"] = "hybrid"
            assert request(base, "/v1/query", body=question)[0] == 422
        assert sum(value for key, value in fixture.calls.items() if key.endswith("/converse")) == 1
        print(f"query: verified claim, matching evidence {evidence_id}, idempotent replay")

        evidence_role = environment(fixture, endpoint, "evidence")
        base = f"http://127.0.0.1:{evidence_role['SCHOLARCHAIN_PORT']}"
        with service(java, jar, evidence_role) as process:
            wait_until_ready(process, base)
            status, evidence = request(base, f"/v1/evidence/{evidence_id}")
            assert status == 200 and evidence["evidenceId"] == evidence_id, (status, evidence)
        print("evidence: the separate packaged role reads the same stored evidence")

        graph = environment(fixture, endpoint, "graph")
        graph["SCHOLARCHAIN_ENVIRONMENT"] = "course"
        base = f"http://127.0.0.1:{graph['SCHOLARCHAIN_PORT']}"
        with TemporaryFile(mode="w+t", encoding="utf-8") as metrics:
            with service(java, jar, graph, stdout=metrics) as process:
                wait_until_ready(process, base)
                # Isolate authenticated calls from any cold-start readiness probes.
                metric_start = metrics.seek(0, 2)
                graph_calls = fixture.calls["/opencypher"]
                started_ms = time_ns() // 1_000_000
                status, node = request(base, f"/v1/graph/nodes/{RESEARCHER}")
                assert status == 200 and node["label"] == "Researcher A", (status, node)
                assert node["provenance"]["runId"] == RUN
                neighbors = f"/v1/graph/nodes/{RESEARCHER}/neighbors?limit=1"
                status, first = request(base, neighbors)
                assert status == 200, (status, first)
                assert first["neighbors"][0]["node"]["nodeId"] == SECOND_RESEARCHER, first
                token = first["nextCursor"]
                assert token and SECOND_RESEARCHER not in token
                status, second = request(base, f"{neighbors}&cursor={token}")
                assert status == 200, (status, second)
                assert second["neighbors"][0]["node"]["nodeId"] == THIRD_RESEARCHER, second
                assert second["nextCursor"] is None
                wrong_limit = neighbors.replace("limit=1", "limit=2")
                assert request(base, f"{wrong_limit}&cursor={token}")[0] == 400
                status, failure = request(base, f"/v1/graph/nodes/{SECOND_RESEARCHER}")
                assert status == 503 and failure["traceId"], (status, failure)
                finished_ms = time_ns() // 1_000_000
            metrics.seek(metric_start)
            verify_neptune_metrics(metrics.read(), "course", fixture.calls["/opencypher"] - graph_calls,
                                   started_ms, finished_ms)
        print("graph: scoped node and two authenticated cursor pages from the Neptune stand-in")
        print("Neptune telemetry: one redacted duration and error count per SDK query")

        worker = environment(fixture, endpoint, "worker")
        with service(java, jar, worker):
            assert fixture.deleted.wait(30), (fixture.calls, fixture.failures)
            assert len(fixture.published) == SHARD_ROWS
            assert fixture.calls["AmazonSQS.DeleteMessage"] == 1
            assert fixture.visibility_receipts.count("work") >= 2
            # The injected upstream failure is absorbed by the in-call embed retry, so the
            # first delivery completes and no redelivery happens.
            assert fixture.embed_failed
        print("worker: published nine unique vectors, retried one failed embed and acknowledged once")

        with service(java, jar, query) as process:
            base = f"http://127.0.0.1:{query['SCHOLARCHAIN_PORT']}"
            wait_until_ready(process, base)
            question["retrieval"]["mode"] = "fused"
            status, answer = request(base, "/v1/query", body=question, key="packaged-fused")
            assert status == 200 and not answer["abstained"], (status, answer)
            items = [request(base, f"/v1/evidence/{item}")[1] for item in answer["evidenceIds"]]
            assert {item["evidenceType"] for item in items} == {"METRIC", "TEXT_CHUNK"}, items
            assert fixture.calls["/QueryVectors"] > 0
            question["retrieval"]["mode"] = "vector-only"
            graph_calls = fixture.calls["/opencypher"]
            model_calls = fixture.calls["/model/amazon.nova-lite-v1:0/converse"]
            status, rejected = request(base, "/v1/query", body=question, key="packaged-vector-abstain")
            assert status == 200 and rejected["abstained"] and not rejected["evidenceIds"], (status, rejected)
            assert fixture.calls["/opencypher"] == graph_calls and fixture.calls["/model/amazon.nova-lite-v1:0/converse"] == model_calls
            question["question"] = "Describe the research context"
            status, answer = request(base, "/v1/query", body=question, key="packaged-vector-only")
            assert status == 200 and not answer["abstained"], (status, answer)
            items = [request(base, f"/v1/evidence/{item}")[1] for item in answer["evidenceIds"]]
            assert items and {item["evidenceType"] for item in items} == {"TEXT_CHUNK"}, items
            assert fixture.calls["/opencypher"] == graph_calls
        print("fused: retrieved graph metrics and the worker's run-scoped semantic vector")
        print("vector-only: retrieved descriptive evidence and abstained from graph ranking")

        graph.pop("SCHOLARCHAIN_GRAPH_CONFIG")
        failed = subprocess.run([java, "-Xmx256m", "-jar", jar], env=graph, capture_output=True,
                                text=True, timeout=8, check=False)
        assert failed.returncode == 1 and "Invalid Neptune endpoint or graph configuration." in failed.stderr
        assert not fixture.failures, fixture.failures
        print("invalid graph configuration: exited before listening")

        broken = environment(fixture, endpoint, "query")
        broken["SCHOLARCHAIN_GRAPH_CONFIG"] = broken["SCHOLARCHAIN_GRAPH_CONFIG"].replace(
            fixture.manifest_hash, "sha256:" + "0" * 64)
        failed = subprocess.run([java, "-Xmx256m", "-jar", jar], env=broken, capture_output=True,
                                text=True, timeout=8, check=False)
        assert failed.returncode == 1 and "The approved graph publication could not be verified." in failed.stderr
        print("mismatched publication hash: exited before listening")
        expect_foreign_snapshot_rejected(java, jar, fixture, endpoint)
        print("foreign snapshot with the right publication hash: exited before listening")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--java", required=True, type=lambda raw: str(Path(raw).resolve(strict=True)))
    parser.add_argument("--jar", required=True, type=lambda raw: str(Path(raw).resolve(strict=True)))
    args = parser.parse_args()
    smoke(args.java, args.jar)
