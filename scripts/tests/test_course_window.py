"""Offline tests for the Phase 15 window experiments and reused traces (P15-T1)."""

from contextlib import ExitStack, redirect_stderr, redirect_stdout
from datetime import datetime, timedelta, timezone
import base64
import hashlib
import importlib.util
from io import StringIO
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch


ROOT = Path(__file__).resolve().parents[2]
BENCHMARK_PATH = "modules/rag/evaluation/collaboration-v1.json"
COMMIT = "a" * 40
MAIN = "e" * 40
ACCOUNT = "123456789012"
PROFILE = "local-test-course"
GATE = "docs/agent-runs/phase-15/human-gate.md"
START = datetime(2026, 11, 30, 12, 0, 0, tzinfo=timezone.utc)
STOP_AT = "2026-11-30T17:00:00Z"
PREFIX = "pipeline-work/integrated-spark/spark/run_id=" + "c" * 32 + "/window=1990-2025"
GRAPH = f"scholarchain-course-{ACCOUNT}-us-east-2-graph"
QUEUE = f"https://sqs.us-east-2.amazonaws.com/{ACCOUNT}/scholarchain-course-embedding"
DLQ = f"https://sqs.us-east-2.amazonaws.com/{ACCOUNT}/scholarchain-course-embedding-dlq"
INDEXES = ["collaboration-community-v1", "collaboration-path-v1", "paper-abstract-v1",
           "researcher-profile-v1", "topic-institution-summary-v1"]


def digest(data):
    return hashlib.sha256(data).hexdigest()


def load_line(index, records, destination="S3_VECTORS"):
    uri = f"s3://{GRAPH}/{PREFIX}/replay/vector-jobs/part-r-{index:05d}-00000000"
    if destination != "S3_VECTORS":
        uri = f"s3://{GRAPH}/{PREFIX}/replay/dynamodb/part-{index:05d}"
    return json.dumps({
        "recordType": "LoadManifest", "schemaVersion": 1, "runId": "run:" + "c" * 32,
        "destination": destination, "artifactUri": uri, "contentHash": "sha256:" + f"{index:064x}",
        "recordCount": records, "sourcePointers": ["run:" + "d" * 32],
        "provenance": {"runId": "run:" + "c" * 32},
    }, separators=(",", ":"))


def publication(shards=16, records=625):
    lines = [load_line(index, records) for index in range(shards)]
    lines.append(load_line(99, 7, destination="DYNAMODB"))
    return ("\n".join(lines) + "\n").encode()


def load_fake_server():
    """The experiment-engineer's TEST SCOPE loopback server, loaded by path (not a package)."""
    path = ROOT / "load-tests/phase15-query-load/tests/fake_query_server.py"
    spec = importlib.util.spec_from_file_location("p15_fake_query_server", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def base(mode, experiment, run_id, **extra):
    document = {
        "schemaVersion": 1, "state": "APPROVED", "experimentId": experiment, "mode": mode,
        "commit": COMMIT, "region": "us-east-2", "environment": "course", "account": ACCOUNT,
        "profile": PROFILE, "runId": run_id,
    }
    document.update(extra)
    return document


def scaling():
    return {"targetPerTask": 4, "countsInFlight": True, "minCapacity": 0, "maxCapacity": 2}


def ingestion_manifest(receipt, load_bytes, **changes):
    spec = {"publication": {"prefix": PREFIX, "loadManifestsSha256": digest(load_bytes)},
            "priorVectors": 0, "priorDeadLetters": 0, "minChunks": 10000, "maxChunks": 10000,
            "maxMessages": 64, "expectedFirstWrites": 10000,
            "scaling": scaling(), "drainSamples": 2}
    spec.update(changes)
    return base("vector-ingestion", "ingestion", "integrated-ingestion",
                deploymentReceiptSha256=receipt,
                limits={"workflowSeconds": 14400, "pollSeconds": 60, "maxCostUsd": "1.20"},
                ingestion=spec)


class FakeClock:
    def __init__(self):
        self.elapsed = 0.0

    def now(self):
        return START + timedelta(seconds=self.elapsed)

    def monotonic(self):
        return self.elapsed

    def sleep(self, seconds):
        self.elapsed += seconds


class FakeAws:
    """A scripted course account: queue depths and worker counts follow the sent messages."""

    def __init__(self, test, load_bytes, *, target=4, in_flight=True, max_capacity=2, queue_busy=False,
                 vectors_before=0, writes_per_message=625, dead_letter=False, workers=None, api_running=None,
                 services_fail_after=None):
        self.test, self.load_bytes = test, load_bytes
        self.calls, self.sent, self.dlq = [], [], []
        self.target, self.in_flight, self.max_capacity = target, in_flight, max_capacity
        self.queue_busy, self.vectors, self.writes = queue_busy, vectors_before, writes_per_message
        self.dead_letter = dead_letter
        self.api_running = api_running or {"query": 1, "graph": 1}
        self.services_fail_after, self.service_calls = services_fail_after, 0
        self.ticks = 0
        # The first describe is the idle pre-check, then one per sample.
        self.workers = workers if workers is not None else [0, 0, 1, 2, 2, 2, 1, 0]
        self.profile, self.account, self.environment, self.env = PROFILE, ACCOUNT, "course", {}

    def build(self, args):
        self.test.assertEqual((PROFILE, ACCOUNT), (args.profile, args.account))
        return self

    def identify(self):
        self.calls.append(("identify",))

    def pending(self):
        return [body for body in self.sent if body is not None]

    def aws(self, *args, json_output=True, timeout=30):
        self.calls.append(args)
        service, operation = args[0], args[1]
        if (service, operation) == ("application-autoscaling", "describe-scalable-targets"):
            return {"ScalableTargets": [{"ResourceId": "service/scholarchain-course-runtime/worker",
                                         "MinCapacity": 0, "MaxCapacity": self.max_capacity}]}
        if (service, operation) == ("application-autoscaling", "describe-scaling-policies"):
            metrics = [{"Id": "m1"}, {"Id": "m2"}, {"Id": "e1", "Expression": "m1 / m2"}]
            if self.in_flight:
                metrics = [{"Id": "m1"}, {"Id": "m2"}, {"Id": "m3"},
                           {"Id": "e1", "Expression": "(m1 + m3) / m2"}]
            return {"ScalingPolicies": [{
                "PolicyName": "worker-backlog-target", "PolicyType": "TargetTrackingScaling",
                "TargetTrackingScalingPolicyConfiguration": {
                    "TargetValue": float(self.target),
                    "CustomizedMetricSpecification": {"Metrics": metrics},
                },
            }, {"PolicyName": "worker-wake-from-zero", "PolicyType": "StepScaling"}]}
        if (service, operation) == ("sqs", "get-queue-attributes"):
            url = args[args.index("--queue-url") + 1]
            if url == DLQ:
                count = len(self.dlq)
                return {"Attributes": {"ApproximateNumberOfMessages": str(count),
                                       "ApproximateNumberOfMessagesNotVisible": "0",
                                       "ApproximateNumberOfMessagesDelayed": "0"}}
            self.test.assertEqual(QUEUE, url)
            depth = len(self.pending()) + (3 if self.queue_busy else 0)
            return {"Attributes": {
                "ApproximateNumberOfMessages": str(depth), "ApproximateNumberOfMessagesNotVisible": "0",
                "ApproximateNumberOfMessagesDelayed": "0",
                "RedrivePolicy": json.dumps({"deadLetterTargetArn":
                                             f"arn:aws:sqs:us-east-2:{ACCOUNT}:scholarchain-course-embedding-dlq",
                                             "maxReceiveCount": 3}),
            }}
        if (service, operation) == ("ecs", "describe-services") and "worker" not in args:
            self.service_calls += 1
            if self.services_fail_after is not None and self.service_calls > self.services_fail_after:
                from scripts.lib import phase12_ops
                raise phase12_ops.AwsCommandError("ThrottlingException")
            return {"services": [{"serviceName": name, "desiredCount": self.api_running[name],
                                  "runningCount": self.api_running[name], "pendingCount": 0}
                                 for name in ("query", "graph")]}
        if (service, operation) == ("ecs", "describe-services"):
            # Each sample advances the scripted fleet and drains messages once workers run.
            running = self.workers[min(self.ticks, len(self.workers) - 1)]
            self.ticks += 1
            if self.ticks >= len(self.workers) - 2:
                self.drain()
            return {"services": [{"serviceName": "worker", "desiredCount": running, "runningCount": running,
                                  "pendingCount": 0}]}
        if (service, operation) == ("s3vectors", "list-vectors"):
            index = args[args.index("--index-name") + 1]
            count = self.vectors if index == "paper-abstract-v1" else 0
            return {"vectors": [{"key": f"v{n}"} for n in range(count)]}
        if (service, operation) == ("s3api", "get-object"):
            self.test.assertEqual((GRAPH, f"{PREFIX}/_load-manifests.ndjson"),
                                  (args[args.index("--bucket") + 1], args[args.index("--key") + 1]))
            Path(args[-1]).write_bytes(self.load_bytes)
            return {"ContentLength": len(self.load_bytes)}
        if (service, operation) == ("sqs", "send-message"):
            body = args[args.index("--message-body") + 1]
            self.sent.append(body)
            return {"MessageId": f"m-{len(self.sent)}",
                    "MD5OfMessageBody": hashlib.md5(body.encode(), usedforsecurity=False).hexdigest()}
        if (service, operation) == ("sqs", "receive-message"):
            self.test.assertEqual(DLQ, args[args.index("--queue-url") + 1])
            self.test.assertNotIn("delete-message", [call[1] for call in self.calls if len(call) > 1])
            body = self.dlq[0]
            return {"Messages": [{"MessageId": "dlq-1", "Body": body,
                                  "MD5OfBody": hashlib.md5(body.encode(), usedforsecurity=False).hexdigest(),
                                  "Attributes": {"ApproximateReceiveCount": "4", "SentTimestamp": "1"}}]}
        self.test.fail(f"unexpected AWS call {args}")

    def drain(self):
        for position, body in enumerate(self.sent):
            if body is None:
                continue
            if '"recordType":"LoadManifest"' not in body:
                self.dlq.append(body)
            elif self.dead_letter:
                self.dlq.append(body)
            else:
                record = json.loads(body)
                fresh = record["artifactUri"] not in getattr(self, "published", set())
                self.published = getattr(self, "published", set()) | {record["artifactUri"]}
                if fresh:
                    self.vectors += min(self.writes, record["recordCount"])
            self.sent[position] = None


class WindowExperimentTest(unittest.TestCase):
    def setUp(self):
        local = tempfile.TemporaryDirectory()
        self.addCleanup(local.cleanup)
        self.root = Path(local.name).resolve()
        self.receipt = self.root / "window-deployment.json"
        self.manifest_path = self.root / "candidate.json"
        # C14 override (P15-B3): a runtime temp file named ca-bundle.txt with fake plain text.
        self.cacert = self.root / "ca-bundle.txt"
        self.cacert.write_text("fake CA bundle placeholder for runner tests only\n")
        self.token_patch = patch.dict(os.environ, {"SCHOLARCHAIN_SMOKE_BEARER_TOKEN": "fixture-token",
                                                   "AWS_PROFILE": "must-not-leak",
                                                   "CURL_CA_BUNDLE": str(self.cacert)})
        self.token_patch.start()
        self.addCleanup(self.token_patch.stop)

    def write_receipt(self, *, stop_at=STOP_AT, status="READY", operation="release",
                      origin="https://scholarchain-course.us-east-2.elb.amazonaws.com"):
        self.receipt.write_text(json.dumps({
            "account": ACCOUNT, "region": "us-east-2", "environment": "course", "commit": COMMIT,
            "planSha256": "b" * 64, "operation": operation, "runtimeRevision": COMMIT,
            "imageDigest": "sha256:" + "d" * 64, "status": status, "runtimeStopAt": stop_at,
            "origin": origin,
        }))
        return digest(self.receipt.read_bytes())

    def run_window(self, document, aws=None, *, gate_sha=None, cost="1.20", budget="20.00", blobs=None,
                   argv_extra=None, clock=None, committed=True, patches=()):
        from scripts.lib import course_experiment as adapter
        from scripts.lib import course_window as window

        self.manifest_path.write_text(json.dumps(document))
        raw = self.manifest_path.read_bytes()
        path = f"docs/agent-runs/phase-15/approved/{document['runId']}.json"

        def git(*args):
            if args == ("rev-parse", "refs/heads/main^{commit}"):
                return MAIN
            if args == ("merge-base", "--is-ancestor", COMMIT, MAIN):
                return ""
            if args == ("ls-tree", MAIN, "--", path):
                stored = raw if committed else raw + b" "
                oid = hashlib.sha1(f"blob {len(stored)}\0".encode() + stored).hexdigest()
                return f"100644 blob {oid}\t{path}"
            if args == ("show", f"{MAIN}:{GATE}"):
                return (f"APPROVED-EXPERIMENT-MANIFEST-SHA256: {gate_sha or digest(raw)}\n"
                        f"APPROVED-EXPERIMENT-COST-LIMIT-USD: {cost}\nBUDGET-REMAINING-USD: {budget}\n")
            self.fail(f"unscoped Git read: {args}")

        def blob(commit, name, maximum):
            self.assertEqual(COMMIT, commit)
            return (blobs or {})[name]

        clock = clock or FakeClock()
        argv = ["--manifest", str(self.manifest_path), "--execute"] + (argv_extra if argv_extra is not None else (
            [] if document["mode"] in window.RECORD_MODES else ["--deployment-receipt", str(self.receipt)]))
        stdout, stderr = StringIO(), StringIO()
        fake = aws or FakeAws(self, b"")
        with redirect_stdout(stdout), redirect_stderr(stderr), patch.object(adapter.ops, "git", git), \
                patch.object(adapter.release, "ROOT", self.root), \
                patch.object(adapter.release, "clean_commit", return_value=COMMIT), \
                patch.object(adapter.ops, "Target", fake.build), patch.object(window, "Clock", lambda: clock), \
                patch.object(window, "committed_blob", blob), patch.object(window, "WAIT_SLICE_SECONDS", 0.2), \
                patch.object(window.ops, "ca_bundle", return_value=str(self.cacert)):
            with ExitStack() as stack:
                for owner, name, value in patches:
                    stack.enter_context(patch.object(owner, name, value))
                code = adapter.main(argv)
        self.stdout = stdout.getvalue()
        return code, stderr.getvalue(), fake

    def output(self, run_id):
        return self.root / "scripts/target/experiments" / COMMIT / run_id

    # ---- shape ---------------------------------------------------------------------------

    def test_every_window_mode_validates_offline_and_unknown_fields_are_refused(self):
        from scripts.lib import course_experiment as adapter

        load = publication()
        samples = [ingestion_manifest("c" * 64, load), self.trace_manifest(), self.record_manifest("f" * 64),
                   self.load_manifest(), self.recovery_manifest("c" * 64, load)]
        for document in samples:
            with self.subTest(mode=document["mode"]):
                manifest = adapter.validate(json.dumps(document).encode())
                self.assertEqual(document["mode"], manifest["mode"])
                for change in ({"extra": 1}, {"experimentId": "Z"}, {"region": "us-east-1"},
                               {"state": "DRAFT"}, {"runId": "Not-A-Run"}):
                    with self.assertRaises(adapter.ops.OperationError):
                        adapter.validate(json.dumps(document | change).encode())

    # ---- A: reuse the integrated trace --------------------------------------------------

    def stage_result(self, mode, run_id, **changes):
        result = {"experimentId": "integrated", "mode": mode, "status": "SUCCEEDED", "account": ACCOUNT,
                  "region": "us-east-2", "environment": "course", "commit": COMMIT, "runId": run_id,
                  "dataset": {"snapshot": "integrated-100k", "inputSha256": "1" * 64},
                  "limits": {"instanceType": "m6g.xlarge", "primaryOnDemand": 1, "coreOnDemand": 1,
                             "spotTasks": 0, "workflowSeconds": 7200},
                  "startedAt": "2026-11-30T10:00:00+00:00", "endedAt": "2026-11-30T11:00:00+00:00",
                  "metricLocations": {"emr": {"dimensions": {"JobFlowId": "j-FIXTURE"}}}}
        result.update(changes)
        folder = self.output(run_id)
        folder.mkdir(parents=True, exist_ok=True)
        (folder / "result.json").write_text(json.dumps(result))
        return digest((folder / "result.json").read_bytes())

    def trace_manifest(self, hadoop="f" * 64, spark="f" * 64):
        return base("trace-reuse", "A", "a-baseline-reuse", limits={"maxCostUsd": "0.00"}, integrated={
            "hadoop": {"commit": COMMIT, "runId": "integrated-hadoop", "resultSha256": hadoop},
            "spark": {"commit": COMMIT, "runId": "integrated-spark", "resultSha256": spark},
        })

    def test_a_records_the_integrated_fixed_capacity_trace_without_any_cloud_call(self):
        hadoop = self.stage_result("hadoop-j09", "integrated-hadoop")
        spark = self.stage_result("spark-j09", "integrated-spark")
        code, error, fake = self.run_window(self.trace_manifest(hadoop, spark), cost="0.00")
        self.assertEqual(0, code, error)
        self.assertEqual([], fake.calls)
        result = json.loads((self.output("a-baseline-reuse") / "result.json").read_bytes())
        self.assertEqual("REUSED_INTEGRATED_TRACE", result["status"])
        self.assertEqual((1, 1, 0), (result["capacity"]["primaryOnDemand"], result["capacity"]["coreOnDemand"],
                                     result["capacity"]["spotTasks"]))
        self.assertEqual(spark, result["reused"]["spark"]["resultSha256"])
        self.assertEqual("j-FIXTURE", result["reused"]["hadoop"]["metricLocations"]["emr"]["dimensions"]["JobFlowId"])
        self.assertNotEqual(0, self.run_window(self.trace_manifest(hadoop, spark), cost="0.00")[0])

    def test_a_refuses_a_trace_that_is_not_the_fixed_successful_integrated_run(self):
        for changes in ({"limits": {"instanceType": "m6g.xlarge", "primaryOnDemand": 1, "coreOnDemand": 1,
                                    "spotTasks": 2, "workflowSeconds": 7200}},
                        {"status": "RECONCILE_REQUIRED"}, {"experimentId": "B"},
                        {"dataset": {"snapshot": "burst-250k", "inputSha256": "1" * 64}}):
            with self.subTest(changes=changes):
                hadoop = self.stage_result("hadoop-j09", "integrated-hadoop")
                spark = self.stage_result("spark-j09", "integrated-spark", **changes)
                code, _, _ = self.run_window(self.trace_manifest(hadoop, spark), cost="0.00")
                self.assertNotEqual(0, code)
                self.assertFalse(self.output("a-baseline-reuse").exists())
        hadoop = self.stage_result("hadoop-j09", "integrated-hadoop")
        code, _, _ = self.run_window(self.trace_manifest(hadoop, "0" * 64), cost="0.00")
        self.assertNotEqual(0, code)

    # ---- the integrated ingestion and C --------------------------------------------------

    def test_ingestion_enqueues_each_vector_shard_once_and_records_scale_out_and_back(self):
        load = publication()
        aws = FakeAws(self, load)
        code, error, _ = self.run_window(ingestion_manifest(self.write_receipt(), load), aws)
        self.assertEqual(0, code, error)
        output = self.output("integrated-ingestion")
        enqueued = [json.loads(line) for line in (output / "enqueue.jsonl").read_text().splitlines()]
        self.assertEqual(16, len(enqueued))
        self.assertEqual(16, len([call for call in aws.calls if call[:2] == ("sqs", "send-message")]))
        self.assertTrue(all('"destination":"S3_VECTORS"' in body for body in
                            [call[call.index("--message-body") + 1] for call in aws.calls
                             if call[:2] == ("sqs", "send-message")]))
        result = json.loads((output / "result.json").read_bytes())
        self.assertEqual("DRAINED", result["status"])
        self.assertEqual({"messages": 16, "chunks": 10000, "chunksPerMessageMax": 625},
                         {key: result["enqueue"][key] for key in ("messages", "chunks", "chunksPerMessageMax")})
        self.assertEqual(10000, result["vectors"]["firstWrites"])
        self.assertEqual(2, result["workers"]["maxRunning"])
        self.assertEqual(0, result["workers"]["initialRunning"])
        self.assertEqual([1, 2], [event["running"] for event in result["workers"]["scaleOut"]])
        self.assertTrue(result["workers"]["scaleIn"])
        self.assertEqual(0, result["workers"]["finalRunning"])
        self.assertTrue((output / "queue.jsonl").read_text().strip())
        self.assertTrue((output / "workers.jsonl").read_text().strip())
        self.assertIn("==> window experiment ingestion vector-ingestion", self.stdout)
        self.assertNotEqual(0, self.run_window(ingestion_manifest(self.write_receipt(), load), FakeAws(self, load))[0])

    def test_ingestion_refuses_before_any_send_when_its_scale_out_cannot_happen(self):
        load = publication()
        cases = {
            "backlog under the signed target": (dict(maxMessages=64), dict(target=8)),
            "policy differs from the manifest": (dict(), dict(in_flight=False)),
            "fleet bound differs": (dict(), dict(max_capacity=3)),
            "queue not empty": (dict(), dict(queue_busy=True)),
            "index not empty": (dict(), dict(vectors_before=5)),
            "message bound": (dict(maxMessages=15), dict()),
            "chunk bound": (dict(minChunks=10001, maxChunks=10001), dict()),
            "worker already running": (dict(), dict(workers=[1, 1, 1])),
        }
        for name, (changes, account) in cases.items():
            with self.subTest(name):
                document = ingestion_manifest(self.write_receipt(), load, **changes)
                if "target" in account:
                    document["ingestion"]["scaling"]["targetPerTask"] = account["target"]
                aws = FakeAws(self, load, **account)
                code, _, _ = self.run_window(document, aws)
                self.assertNotEqual(0, code)
                self.assertNotIn(("sqs", "send-message"), [call[:2] for call in aws.calls])
                # Every pre-check runs before the evidence folder, so the run ID stays unused.
                self.assertFalse(self.output("integrated-ingestion").exists())

    def test_window_needs_the_signed_receipt_bound_and_budget_before_any_cloud_call(self):
        load = publication()
        for name, receipt, kwargs in (
            ("window ends too soon", dict(stop_at="2026-11-30T15:00:00Z"), {}),
            ("not a ready release", dict(status="APPLIED"), {}),
            ("cost over the gate limit", {}, dict(cost="1.00")),
            ("cost over the budget", {}, dict(budget="1.00")),
            ("unsigned manifest bytes", {}, dict(committed=False)),
            ("gate signs another manifest", {}, dict(gate_sha="0" * 64)),
        ):
            with self.subTest(name):
                aws = FakeAws(self, load)
                code, _, _ = self.run_window(ingestion_manifest(self.write_receipt(**receipt), load), aws, **kwargs)
                self.assertNotEqual(0, code)
                self.assertEqual([], aws.calls)
                self.assertFalse(self.output("integrated-ingestion").exists())

    def test_an_ingestion_after_f_signs_the_retained_poison_and_the_already_published_shard(self):
        load = publication()
        aws = FakeAws(self, load, vectors_before=625)
        aws.dlq.append('{"phase15Fixture":"poison","runId":"f-recovery"}')
        aws.published = {json.loads(load_line(3, 625))["artifactUri"]}
        refused = ingestion_manifest(self.write_receipt(), load, priorVectors=625)
        code, _, _ = self.run_window(refused, aws)
        self.assertNotEqual(0, code)
        self.assertNotIn(("sqs", "send-message"), [call[:2] for call in aws.calls])
        self.assertFalse(self.output("integrated-ingestion").exists())
        aws.calls.clear()
        aws.ticks = 0
        signed = ingestion_manifest(self.write_receipt(), load, priorVectors=625, priorDeadLetters=1,
                                    expectedFirstWrites=9375)
        code, error, _ = self.run_window(signed, aws)
        self.assertEqual(0, code, error)
        result = json.loads((self.output("integrated-ingestion") / "result.json").read_bytes())
        self.assertEqual(("DRAINED", 9375), (result["status"], result["vectors"]["firstWrites"]))

    def test_dead_lettered_ingestion_is_a_failed_terminal_result(self):
        load = publication()
        aws = FakeAws(self, load, dead_letter=True)
        code, _, _ = self.run_window(ingestion_manifest(self.write_receipt(), load), aws)
        self.assertNotEqual(0, code)
        result = json.loads((self.output("integrated-ingestion") / "result.json").read_bytes())
        self.assertEqual("DEAD_LETTERED", result["status"])

    def record_manifest(self, source_sha):
        return base("backlog-record", "C", "c-backlog-record", limits={"maxCostUsd": "0.00"}, source={
            "commit": COMMIT, "runId": "integrated-ingestion", "resultSha256": source_sha,
        })

    def test_c_is_recorded_from_the_drained_ingestion_only_with_a_real_scale_out_and_in(self):
        load = publication()
        code, error, _ = self.run_window(ingestion_manifest(self.write_receipt(), load), FakeAws(self, load))
        self.assertEqual(0, code, error)
        source = digest((self.output("integrated-ingestion") / "result.json").read_bytes())
        code, error, fake = self.run_window(self.record_manifest(source), cost="0.00")
        self.assertEqual(0, code, error)
        self.assertEqual([], fake.calls)
        result = json.loads((self.output("c-backlog-record") / "result.json").read_bytes())
        self.assertEqual("REUSED_INGESTION_TRACE", result["status"])
        self.assertEqual(2, result["workers"]["maxRunning"])
        self.assertEqual(source, result["source"]["resultSha256"])

    def test_c_refuses_an_ingestion_that_never_reached_two_workers(self):
        load = publication()
        aws = FakeAws(self, load, workers=[0, 0, 1, 1, 1, 1, 0])
        code, error, _ = self.run_window(ingestion_manifest(self.write_receipt(), load), aws)
        self.assertEqual(0, code, error)
        source = digest((self.output("integrated-ingestion") / "result.json").read_bytes())
        code, _, _ = self.run_window(self.record_manifest(source), cost="0.00")
        self.assertNotEqual(0, code)
        self.assertFalse(self.output("c-backlog-record").exists())

    # ---- D and E: the reviewed load generator -------------------------------------------

    # A test-scope stand-in generator: it honors the runner contract and nothing else.
    GENERATOR = b"""
EXTRA = 0
HANG = False
import json, os, signal, sys, time
from pathlib import Path
args = sys.argv[1:]
plan = json.loads(Path(args[args.index("--plan") + 1]).read_text())
out = Path(args[args.index("--out") + 1])
assert os.environ["SCHOLARCHAIN_SMOKE_BEARER_TOKEN"] == "fixture-token"
assert os.path.isabs(os.environ["CURL_CA_BUNDLE"]) and os.path.isfile(os.environ["CURL_CA_BUNDLE"])
assert "AWS_PROFILE" not in os.environ
if "--plan-only" in args:
    sys.exit(0 if plan["maxRequests"] <= 300 else 2)
(out / "pid").write_text(str(os.getpid()))
count = plan["maxRequests"] + EXTRA
with (out / "requests.jsonl").open("x") as rows:
    for n in range(3 if HANG else count):
        rows.write(json.dumps({"n": n, "origin": plan["origin"]}) + "\\n")
if HANG:
    signal.signal(signal.SIGTERM, signal.SIG_IGN)
    time.sleep(600)
(out / "summary.json").write_text(json.dumps({"requestsSent": count, "status": "COMPLETE"}))
"""
    DERIVE = b"""
import sys
from pathlib import Path
args = sys.argv[1:]
out = Path(args[args.index("--out") + 1])
if "--check" not in args:
    out.mkdir(parents=True, exist_ok=True)
    (out / "summary.json").write_text("{}\\n")
"""
    QUESTIONS = b'{"cohortId": "fixture", "questions": [{"id": "Q1", "question": "Who?"}]}\n'
    BENCHMARK = b'{"cases": []}\n'

    def blobs(self, generator=None):
        return {"load-tests/phase15/generate.py": generator or self.GENERATOR,
                "load-tests/phase15/derive.py": self.DERIVE,
                "load-tests/phase15/cohort.json": self.QUESTIONS, BENCHMARK_PATH: self.BENCHMARK}

    def load_manifest(self, mode="query-load", generator=None, blobs=None):
        blobs = blobs or self.blobs(generator)
        cohort = next(name for name in blobs if name.startswith("load-tests/") and name.endswith(".json"))
        workload = ({"levels": [{"clients": c, "requests": r} for c, r in ((1, 40), (10, 60), (50, 100), (100, 100))],
                     "requestTimeoutMs": 20000, "retrievalMode": "fused",
                     "questionsPath": cohort, "questionsSha256": digest(blobs[cohort])}
                    if mode == "query-load" else
                    {"benchmarkPath": BENCHMARK_PATH, "benchmarkSha256": digest(blobs[BENCHMARK_PATH]),
                     "modes": ["graph-only", "vector-only", "fused"], "caseCount": 30, "requestTimeoutMs": 20000})
        generator_path = next(name for name in blobs if name.endswith(("generate.py", "loadgen.py")))
        derive_path = next(name for name in blobs if name.endswith("derive.py"))
        return base(mode, "D" if mode == "query-load" else "E", "d-query-load" if mode == "query-load" else "e-modes",
                    deploymentReceiptSha256=digest(self.receipt.read_bytes()) if self.receipt.exists() else "c" * 64,
                    limits={"workflowSeconds": 1800, "pollSeconds": 30, "maxCostUsd": "0.40"},
                    generator={"path": generator_path, "sha256": digest(blobs[generator_path]),
                               "derivationPath": derive_path, "derivationSha256": digest(blobs[derive_path])},
                    workload=workload)

    def test_d_and_e_pass_the_signed_documents_derivation_pin_and_ca_path_and_stay_in_bound(self):
        for mode, run_id, requests in (("query-load", "d-query-load", 300), ("retrieval-modes", "e-modes", 90)):
            with self.subTest(mode=mode):
                self.write_receipt()
                code, error, _ = self.run_window(self.load_manifest(mode), FakeAws(self, b"", workers=[2]), cost="0.40",
                                                 blobs=self.blobs())
                self.assertEqual(0, code, error)
                output = self.output(run_id)
                result = json.loads((output / "result.json").read_bytes())
                self.assertEqual("COMPLETE", result["status"])
                self.assertEqual((requests, requests), (result["generator"]["requestsSent"], result["generator"]["rows"]))
                self.assertEqual("DERIVED", result["derivation"]["status"])
                plan = json.loads((output / "plan.json").read_bytes())
                self.assertEqual("https://scholarchain-course.us-east-2.elb.amazonaws.com", plan["origin"])
                self.assertEqual(requests, plan["maxRequests"])
                self.assertEqual(digest(self.DERIVE), plan["workload"]["derivationSha256"])
                document = "questionsDocument" if mode == "query-load" else "benchmarkDocument"
                self.assertEqual((self.QUESTIONS if mode == "query-load" else self.BENCHMARK).decode(),
                                 plan["workload"][document])
                # The generator's deadline ends the seal margin before the runner would stop it.
                self.assertEqual("2026-11-30T12:28:00Z", plan["deadlineUtc"])
                self.assertNotIn(str(self.cacert), (output / "result.json").read_text())

    def test_every_generator_pre_check_runs_before_the_evidence_folder(self):
        self.write_receipt()
        cases = {
            "no CA bundle path": ({"CURL_CA_BUNDLE": ""}, {}, None),
            "unreadable CA bundle path": ({"CURL_CA_BUNDLE": str(self.root / "missing" / "ca-bundle.txt")}, {}, None),
            "no token": ({"SCHOLARCHAIN_SMOKE_BEARER_TOKEN": ""}, {}, None),
            "graph not running": ({}, {"api_running": {"query": 1, "graph": 0}}, None),
            "generator off its digest": ({}, {}, lambda value: value["generator"].update(sha256="0" * 64)),
            "cohort off its digest": ({}, {}, lambda value: value["workload"].update(questionsSha256="0" * 64)),
        }
        for name, (environment, account, change) in cases.items():
            with self.subTest(name), patch.dict(os.environ, environment):
                document = self.load_manifest()
                if change:
                    change(document)
                code, _, aws = self.run_window(document, FakeAws(self, b"", workers=[2], **account), cost="0.40",
                                               blobs=self.blobs())
                self.assertNotEqual(0, code)
                self.assertFalse(self.output("d-query-load").exists())

    def test_a_relative_ca_bundle_path_reaches_the_generator_as_an_absolute_path(self):
        self.write_receipt()
        previous = os.getcwd()
        os.chdir(self.root)
        self.addCleanup(os.chdir, previous)
        with patch.dict(os.environ, {"CURL_CA_BUNDLE": "ca-bundle.txt"}):
            code, error, _ = self.run_window(self.load_manifest(), FakeAws(self, b"", workers=[2]), cost="0.40",
                                             blobs=self.blobs())
        self.assertEqual(0, code, error)
        self.assertEqual("COMPLETE", json.loads((self.output("d-query-load") / "result.json").read_bytes())["status"])

    def test_the_signed_generator_checks_the_plan_before_the_evidence_folder(self):
        """A plan the real committed generator refuses (E caseCount 29 of 30) uses no run ID."""
        from scripts.lib import course_window as window

        committed = {name: subprocess.run(["git", "cat-file", "blob", f"HEAD:{name}"], cwd=ROOT, capture_output=True,
                                          timeout=30, check=True).stdout
                     for name in ("load-tests/phase15-query-load/loadgen.py", "load-tests/phase15-query-load/derive.py",
                                  "load-tests/phase15-query-load/d-query-cohort.json", BENCHMARK_PATH)}
        now = datetime.now(timezone.utc).replace(microsecond=0)
        self.write_receipt(stop_at=(now + timedelta(hours=3)).strftime("%Y-%m-%dT%H:%M:%SZ"))

        class Wall(FakeClock):
            def now(self):
                return datetime.now(timezone.utc)

        def rehearsal(script, plan, raw):
            return [sys.executable, "-I", "-B", str(script), "--plan", str(plan), "--out", str(raw), "--rehearsal"]

        document = self.load_manifest("retrieval-modes", blobs=committed)
        document["workload"]["caseCount"] = 29
        code, error, _ = self.run_window(
            document, FakeAws(self, b"", workers=[2]), cost="0.40", blobs=committed, clock=Wall(),
            patches=[(window, "generator_argv", rehearsal), (window, "api_origin", lambda deployed: "http://127.0.0.1:9")])
        self.assertNotEqual(0, code)
        self.assertIn("generator refused the plan", error)
        self.assertFalse(self.output("e-modes").exists())

    def test_d_and_e_are_bounded_by_the_generator_caps_and_the_recording_window(self):
        from scripts.lib import course_experiment as adapter

        self.write_receipt()
        over = self.load_manifest()
        over["workload"]["levels"][3]["requests"] = 101
        with self.assertRaises(adapter.ops.OperationError):
            adapter.validate(json.dumps(over).encode())
        wide = self.load_manifest("retrieval-modes")
        wide["workload"]["caseCount"] = 31
        with self.assertRaises(adapter.ops.OperationError):
            adapter.validate(json.dumps(wide).encode())
        # 12:00 plus 30 min, the 5 min margin and the 45 min recording window is 13:20.
        self.write_receipt(stop_at="2026-11-30T13:19:59Z")
        code, _, aws = self.run_window(self.load_manifest(), FakeAws(self, b"", workers=[2]), cost="0.40",
                                       blobs=self.blobs())
        self.assertNotEqual(0, code)
        self.assertEqual([], aws.calls)
        self.write_receipt(stop_at="2026-11-30T13:20:00Z")
        code, error, _ = self.run_window(self.load_manifest(), FakeAws(self, b"", workers=[2]), cost="0.40",
                                         blobs=self.blobs())
        self.assertEqual(0, code, error)

    def test_generator_over_its_request_bound_fails_with_its_rows_counted(self):
        self.write_receipt()
        greedy = self.GENERATOR.replace(b"EXTRA = 0", b"EXTRA = 1")
        code, _, _ = self.run_window(self.load_manifest(generator=greedy), FakeAws(self, b"", workers=[2]),
                                     cost="0.40", blobs=self.blobs(greedy))
        self.assertNotEqual(0, code)
        result = json.loads((self.output("d-query-load") / "result.json").read_bytes())
        self.assertEqual(("OVER_REQUEST_BOUND", 301), (result["status"], result["generator"]["rows"]))

    def test_the_generator_gets_at_least_25_seconds_to_seal_after_sigterm(self):
        from scripts.lib import course_window as window

        self.assertGreaterEqual(window.KILL_GRACE_SECONDS, 25)
        self.assertGreater(window.SEAL_MARGIN_SECONDS, window.KILL_GRACE_SECONDS)

    def test_a_generator_that_ignores_sigterm_is_killed_with_its_group_and_its_rows_counted(self):
        from scripts.lib import course_window as window

        self.write_receipt()
        hanging = self.GENERATOR.replace(b"HANG = False", b"HANG = True")

        class Ticking(FakeClock):
            def monotonic(self):
                self.elapsed += 900
                return self.elapsed

        code, _, _ = self.run_window(self.load_manifest(generator=hanging), FakeAws(self, b"", workers=[2]),
                                     cost="0.40", blobs=self.blobs(hanging), clock=Ticking(),
                                     patches=[(window, "KILL_GRACE_SECONDS", 1)])
        self.assertNotEqual(0, code)
        output = self.output("d-query-load")
        result = json.loads((output / "result.json").read_bytes())
        self.assertEqual(("DEADLINE", 3, True), (result["status"], result["generator"]["rows"],
                                                 result["generator"]["stoppedAtDeadline"]))
        self.assertEqual(-9, result["generator"]["exit"])
        with self.assertRaises(ProcessLookupError):
            os.kill(int((output / "generator/pid").read_text()), 0)

    def test_an_aws_error_while_the_generator_runs_still_stops_its_group(self):
        from scripts.lib import course_window as window

        self.write_receipt()
        hanging = self.GENERATOR.replace(b"HANG = False", b"HANG = True")
        code, _, _ = self.run_window(self.load_manifest(generator=hanging),
                                     FakeAws(self, b"", workers=[2], services_fail_after=2), cost="0.40",
                                     blobs=self.blobs(hanging), patches=[(window, "KILL_GRACE_SECONDS", 1)])
        self.assertNotEqual(0, code)
        output = self.output("d-query-load")
        result = json.loads((output / "result.json").read_bytes())
        self.assertEqual(("FAILED", 3), (result["status"], result["generator"]["rows"]))
        self.assertIn("ThrottlingException", result["error"])
        with self.assertRaises(ProcessLookupError):
            os.kill(int((output / "generator/pid").read_text()), 0)

    def test_e_runs_the_real_committed_generator_and_derivation_against_a_loopback_fake(self):
        """Rehearsal of the committed load-tests/phase15-query-load bytes through the runner."""
        from scripts.lib import course_window as window

        committed = {}
        for name in ("load-tests/phase15-query-load/loadgen.py", "load-tests/phase15-query-load/derive.py",
                     "load-tests/phase15-query-load/d-query-cohort.json", BENCHMARK_PATH):
            blob = subprocess.run(["git", "cat-file", "blob", f"HEAD:{name}"], cwd=ROOT, capture_output=True,
                                  timeout=30, check=True)
            committed[name] = blob.stdout
        server_module = load_fake_server()
        now = datetime.now(timezone.utc).replace(microsecond=0)
        self.write_receipt(stop_at=(now + timedelta(hours=3)).strftime("%Y-%m-%dT%H:%M:%SZ"))

        class Wall(FakeClock):
            def now(self):
                return datetime.now(timezone.utc)

        def rehearsal(script, plan, raw):
            return [sys.executable, "-I", "-B", str(script), "--plan", str(plan), "--out", str(raw), "--rehearsal"]

        with server_module.FakeQueryServer() as server:
            document = self.load_manifest("retrieval-modes", blobs=committed)
            code, error, _ = self.run_window(
                document, FakeAws(self, b"", workers=[2]), cost="0.40", blobs=committed, clock=Wall(),
                patches=[(window, "generator_argv", rehearsal), (window, "api_origin", lambda deployed: server.origin)])
            self.assertEqual(0, code, error)
            self.assertEqual(90, len(server.posts))
        output = self.output("e-modes")
        result = json.loads((output / "result.json").read_bytes())
        self.assertEqual(("COMPLETE", 90, 90), (result["status"], result["generator"]["requestsSent"],
                                                result["generator"]["rows"]))
        self.assertEqual(("DERIVED", [0, 0]), (result["derivation"]["status"], result["derivation"]["exitCodes"]))
        self.assertIn("summary.json", result["derivation"]["files"])
        self.assertTrue((output / "generator/generator.json").is_file())

    def test_d_plan_from_the_runner_is_accepted_by_the_real_committed_generator(self):
        """The real loadgen.py --plan-only validates the D plan.json the runner writes."""
        from scripts.lib import course_window as window

        committed = {}
        for name in ("load-tests/phase15-query-load/loadgen.py", "load-tests/phase15-query-load/derive.py",
                     "load-tests/phase15-query-load/d-query-cohort.json"):
            committed[name] = subprocess.run(["git", "cat-file", "blob", f"HEAD:{name}"], cwd=ROOT, capture_output=True,
                                             timeout=30, check=True).stdout
        committed[BENCHMARK_PATH] = self.BENCHMARK
        document = self.load_manifest(blobs=committed)
        document["workload"]["questionsPath"] = "load-tests/phase15-query-load/d-query-cohort.json"
        document["workload"]["questionsSha256"] = digest(committed["load-tests/phase15-query-load/d-query-cohort.json"])
        manifest = window.validate(document)
        scratch = self.root / "scratch"
        scratch.mkdir()
        class Wall(FakeClock):
            def now(self):
                return datetime.now(timezone.utc)

        def rehearsal(script, plan, raw):
            return [sys.executable, "-I", "-B", str(script), "--plan", str(plan), "--out", str(raw), "--rehearsal"]

        with patch.object(window, "committed_blob", lambda commit, name, maximum: committed[name]), \
                patch.object(window, "generator_argv", rehearsal), \
                patch.object(window, "api_origin", lambda deployed: "http://127.0.0.1:9"):
            # prepare_generator itself runs the real generator's --plan-only on this plan.
            prepared = window.prepare_generator(manifest, FakeAws(self, b"", workers=[2]), scratch,
                                                {"origin": "https://scholarchain-course.us-east-2.elb.amazonaws.com"},
                                                Wall())
        plan = dict(prepared["plan"], origin="http://127.0.0.1:9",
                    deadlineUtc=(datetime.now(timezone.utc) + timedelta(minutes=28)).strftime("%Y-%m-%dT%H:%M:%SZ"))
        (scratch / "plan.json").write_text(json.dumps(plan))
        (scratch / "out").mkdir()
        checked = subprocess.run([sys.executable, "-I", "-B", str(scratch / "generator.py"), "--plan",
                                  str(scratch / "plan.json"), "--out", str(scratch / "out"), "--rehearsal",
                                  "--plan-only"], capture_output=True, text=True, timeout=60,
                                 env={"PATH": os.defpath, "SCHOLARCHAIN_RUN_ID": "d-query-load",
                                      "CURL_CA_BUNDLE": str(self.cacert)})
        self.assertEqual(0, checked.returncode, checked.stderr)
        shown = json.loads(checked.stdout)
        self.assertEqual([40, 60, 100, 100], [level["posts"] for level in shown["levels"]])

    # ---- F: poison, dead letter, corrected delivery and idempotent replay ---------------

    def recovery_manifest(self, receipt, load_bytes, expected=(625, 0)):
        document = ingestion_manifest(receipt, load_bytes, minChunks=1, maxChunks=1024, maxMessages=1,
                                      expectedFirstWrites=expected[0])
        document.update(experimentId="F", mode="embedding-recovery", runId="f-recovery",
                        limits={"workflowSeconds": 1800, "pollSeconds": 60, "maxCostUsd": "0.30"},
                        recovery={"lineSha256": digest(load_line(3, 625).encode()),
                                  "expectedFirstWrites": list(expected)})
        return document

    def test_f_dead_letters_one_poison_then_writes_once_and_replays_with_zero_writes(self):
        load = publication()
        aws = FakeAws(self, load, workers=[0, 0, 1, 1, 0, 0])
        code, error, _ = self.run_window(self.recovery_manifest(self.write_receipt(), load), aws, cost="0.30")
        self.assertEqual(0, code, error)
        result = json.loads((self.output("f-recovery") / "result.json").read_bytes())
        self.assertEqual("RECOVERED", result["status"])
        self.assertEqual([625, 0], result["recovery"]["firstWrites"])
        self.assertEqual(1, result["failure"]["deadLetterDepth"])
        self.assertEqual("dlq-1", result["failure"]["deadLetterMessage"]["MessageId"])
        sends = [call[call.index("--message-body") + 1] for call in aws.calls if call[:2] == ("sqs", "send-message")]
        self.assertEqual(3, len(sends))
        self.assertNotIn('"recordType":"LoadManifest"', sends[0])
        self.assertEqual(sends[1], sends[2])
        self.assertNotIn("delete-message", [call[1] for call in aws.calls if len(call) > 1])

    def test_f_with_unexpected_writes_is_not_a_recovery(self):
        load = publication()
        aws = FakeAws(self, load, workers=[0, 0, 1, 1, 0, 0])
        code, _, _ = self.run_window(self.recovery_manifest(self.write_receipt(), load, expected=(1, 0)), aws,
                                     cost="0.30")
        self.assertNotEqual(0, code)
        result = json.loads((self.output("f-recovery") / "result.json").read_bytes())
        self.assertEqual("UNEXPECTED_WRITES", result["status"])


if __name__ == "__main__":
    unittest.main()
