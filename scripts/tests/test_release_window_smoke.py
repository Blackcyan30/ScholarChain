"""P14-T2 G4 and G5: the release smoke derives its origin from the applied state, and the
evidence query smoke runs as its own step after a verified Neptune load. No AWS or HTTP."""

from datetime import datetime, timedelta, timezone
import hashlib
import json
import os
from pathlib import Path
from tempfile import TemporaryDirectory
from types import SimpleNamespace
import unittest
from unittest.mock import patch

from test_phase12_ops import ACCOUNT, COMMIT, DIGEST, GATE, REGISTRY, gate_text, operator, ops, planned_runtime

ALB = "scholarchain-course-runtime-1234567890.us-east-2.elb.amazonaws.com"
ORIGIN = f"https://{ALB}"
EVIDENCE = "evidence:" + "5" * 32
CITED = {"queryId": "query:fixture", "claims": [{"verificationStatus": "VERIFIED", "evidenceIds": [EVIDENCE]}]}
RECORD = {"evidenceId": EVIDENCE, "sourceUri": "s3://fixture/paper", "sourceRecordId": "paper"}
QUESTION = "Who has the most distinct coauthors from 1989 to 2026?"
WINDOW_RUN = "p14-spark-1"
PUBLICATION_RUN = "run:" + "9" * 32
NEPTUNE_ID = "cluster-ABCDEFGHIJ"
LOADER_DEFINITION = f"arn:aws:ecs:us-east-2:{ACCOUNT}:task-definition/scholarchain-course-neptune-loader:1"
LOADER_CLUSTER = f"arn:aws:ecs:us-east-2:{ACCOUNT}:cluster/scholarchain-course-runtime"
LOADER_TASK = f"arn:aws:ecs:us-east-2:{ACCOUNT}:task/scholarchain-course-runtime/{'a' * 32}"
LOAD_ID = "11111111-2222-3333-4444-555555555555"
SCALING_ACTION = f"arn:aws:autoscaling:us-east-2:{ACCOUNT}:scalingPolicy:1:resource/ecs/service/x:policyName/wake"


def alarm(name, state="OK", actions=()):
    return {"AlarmName": f"scholarchain-course-{name}", "StateValue": state, "AlarmActions": list(actions)}


class AlarmCloud:
    """CloudWatch stand-in through the ops.Target surface (finding 3)."""

    def __init__(self, *alarms, truncated=False):
        self.account, self.environment = ACCOUNT, "course"
        self.alarms = list(alarms) or [alarm("query-errors"), alarm("worker-dlq"),
                                       alarm("worker-wake-from-zero", "ALARM", [SCALING_ACTION])]
        self.truncated = truncated
        self.calls = []

    def aws(self, service, command, *args, **_):
        self.calls.append((service, command, args))
        assert (service, command) == ("cloudwatch", "describe-alarms"), (service, command)
        assert args[args.index("--alarm-name-prefix") + 1] == "scholarchain-course-"
        return {"MetricAlarms": self.alarms, "CompositeAlarms": []} | ({"NextToken": "more"} if self.truncated else {})


def stamp(delta):
    return (datetime.now(timezone.utc) + delta).strftime("%Y-%m-%dT%H:%M:%SZ")


class HttpFixture:
    """curl stand-in keyed by route; records every argument vector."""

    def __init__(self, *, unready=0, query=CITED):
        self.calls = []
        self.unready = unready
        self.query = query

    def __call__(self, arguments, *, stdin=None, **_):
        self.calls.append((arguments, stdin))
        route = arguments[-1]
        if route.endswith("/healthz"):
            return '{"status":"ok"}\n200'
        if route.endswith("/readyz"):
            if self.unready:
                self.unready -= 1
                return '{"status":"starting"}\n503'
            return '{"status":"ready"}\n200'
        if route.endswith("/v1/query"):
            if arguments[arguments.index("--data-binary") + 1] == "{":
                return '{"error":"INVALID_JSON","traceId":"trace:fixture"}\n400'
            return json.dumps(self.query) + "\n200"
        if route.endswith(EVIDENCE):
            return json.dumps(RECORD) + "\n200"
        raise AssertionError(route)


class Base(unittest.TestCase):
    def setUp(self):
        temporary = TemporaryDirectory(dir=ops.ROOT / "target")
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.ca = self.root / "alb-cert.pem"
        self.ca.write_text("-----BEGIN CERTIFICATE-----\nZml4dHVyZQ==\n-----END CERTIFICATE-----\n")
        sleeper = patch.object(ops.time, "sleep")
        sleeper.start()
        self.addCleanup(sleeper.stop)

    def environment(self, **extra):
        return patch.dict(os.environ, {"CURL_CA_BUNDLE": str(self.ca),
                                       "SCHOLARCHAIN_SMOKE_BEARER_TOKEN": "fixture-token", **extra})

    def assert_verified_tls(self, http):
        for arguments, _ in http.calls:
            self.assertEqual(arguments[arguments.index("--cacert") + 1], str(self.ca.resolve()))
            self.assertIn("=https", arguments)
            self.assertFalse({"-k", "--insecure", "--proxy-insecure"} & set(arguments))


class ReleaseOriginTest(Base):
    """G5: no human can sign the ALB name before it exists, so deploy derives it after apply."""

    def deploy_fixture(self, *, dns=ALB, base_url=None, question=None, rollback=False):
        stop_at = stamp(timedelta(hours=2))
        document = {"resource_changes": planned_runtime("query", f"{REGISTRY}@{DIGEST}"),
                    "variables": {"runtime_stop_at": {"value": stop_at}}}
        path = self.root / "release.tfplan"
        path.write_text("plan fixture")
        backend = self.root / "backend.hcl"
        backend.write_text("backend fixture")
        revision = "9" * 40 if rollback else COMMIT
        receipt = {
            "account": ACCOUNT, "region": ops.REGION, "environment": "course",
            "operation": "rollback" if rollback else "release", "commit": COMMIT,
            "planSha256": ops.sha256(path), "runtimeRevision": revision, "imageDigest": DIGEST,
            "activeServices": {"query": 1},
            "summary": {**ops.change_summary(document, "release"), "runtimeStopAt": stop_at},
        }
        target = operator()
        target.tf.return_value = json.dumps(document)
        outputs = {"runtime_repository_url": REGISTRY, "environment": "course", "region": ops.REGION,
                   "runtime_ingress_dns_name": dns}
        target.output.side_effect = outputs.__getitem__
        args = SimpleNamespace(rollback=rollback, receipt=self.root / f"deployed-{dns}.json", base_url=base_url,
                               question=question, human_gate=GATE, environment="course")
        return args, target, receipt, path, backend

    def run_deploy(self, args, target, receipt, path, backend, http):
        with (patch.object(ops, "candidate", return_value=(path, backend, receipt)),
              patch.object(ops, "verify_ecr", return_value=f"{REGISTRY}@{DIGEST}"),
              patch.object(ops, "verify_services", return_value={"query": "task-definition:1"}),
              patch.object(ops, "command", side_effect=http)):
            ops.deploy(args, target)

    def test_release_needs_no_signed_origin_and_waits_for_health_at_the_applied_alb(self):
        args, target, receipt, path, backend = self.deploy_fixture()
        http = HttpFixture(unready=2)
        with self.environment(), patch.object(ops, "git", return_value=gate_text(receipt["planSha256"])):
            self.run_deploy(args, target, receipt, path, backend, http)
        evidence = ops.load_receipt(args.receipt)
        self.assertEqual(evidence["status"], "READY")
        self.assertEqual(evidence["origin"], ORIGIN)
        self.assertEqual(evidence["smoke"], {"origin": ORIGIN, "liveness": "ok", "readiness": "ready"})
        self.assertEqual([call[0][-1] for call in http.calls][-2:], [f"{ORIGIN}/healthz", f"{ORIGIN}/readyz"])
        self.assertFalse([call for call in http.calls if "--request" in call[0]],
                         "the release smoke must not query an empty graph")
        self.assert_verified_tls(http)
        self.assertEqual([call.args[0] for call in target.tf.call_args_list], ["show", "apply"])

    def test_dns_name_outside_the_signed_certificate_stops_before_any_request(self):
        for dns in ("evil.example.com", f"a.b.{ALB}", "x.us-east-1.elb.amazonaws.com", "-bad.us-east-2.elb.amazonaws.com"):
            with self.subTest(dns=dns):
                args, target, receipt, path, backend = self.deploy_fixture(dns=dns)
                http = HttpFixture()
                with self.environment(), self.assertRaisesRegex(ops.OperationError, "certificate"):
                    self.run_deploy(args, target, receipt, path, backend, http)
                self.assertEqual(http.calls, [])
                self.assertEqual(ops.load_receipt(args.receipt)["status"], "REVISION_VERIFIED")

    def test_an_operator_origin_must_equal_the_applied_alb(self):
        args, target, receipt, path, backend = self.deploy_fixture(base_url="https://other.us-east-2.elb.amazonaws.com")
        http = HttpFixture()
        with self.environment(), self.assertRaisesRegex(ops.OperationError, "applied load balancer"):
            self.run_deploy(args, target, receipt, path, backend, http)
        self.assertEqual(http.calls, [])

    def test_missing_ca_bundle_stops_before_apply_and_never_skips_verification(self):
        args, target, receipt, path, backend = self.deploy_fixture()
        with patch.dict(os.environ, {"CURL_CA_BUNDLE": ""}), self.assertRaisesRegex(ops.OperationError, "CURL_CA_BUNDLE"):
            self.run_deploy(args, target, receipt, path, backend, HttpFixture())
        target.tf.assert_not_called()
        self.assertFalse(args.receipt.exists())

    def test_a_ca_bundle_that_is_not_a_pem_certificate_stops_before_apply(self):
        # Finding 5: the check is honest about what it proves before apply: a bounded PEM
        # certificate file; curl then verifies the chain and the host name against it.
        for content in ("not a certificate", "-----BEGIN PRIVATE KEY-----\nx\n-----END PRIVATE KEY-----\n",
                        "-----BEGIN CERTIFICATE-----\n" + "A" * 70000 + "\n-----END CERTIFICATE-----\n"):
            with self.subTest(content=content[:20]):
                self.ca.write_text(content)
                args, target, receipt, path, backend = self.deploy_fixture()
                with self.environment(), self.assertRaisesRegex(ops.OperationError, "PEM certificate"):
                    self.run_deploy(args, target, receipt, path, backend, HttpFixture())
                target.tf.assert_not_called()

    def test_release_refuses_a_question_because_the_query_smoke_runs_after_the_load(self):
        args, target, receipt, path, backend = self.deploy_fixture(question=QUESTION)
        with self.environment(), self.assertRaisesRegex(ops.OperationError, "smoke-test.sh --query"):
            self.run_deploy(args, target, receipt, path, backend, HttpFixture())
        target.tf.assert_not_called()

    def test_rollback_keeps_the_full_evidence_query_smoke_at_the_applied_alb(self):
        args, target, receipt, path, backend = self.deploy_fixture(question=QUESTION, rollback=True)
        http = HttpFixture()
        # The rollback plan shape is covered by test_rollback_plan_policies; here only the smoke matters.
        with self.environment(), patch.object(ops, "inspect_plan",
                                              return_value=(receipt["summary"], receipt["activeServices"])):
            self.run_deploy(args, target, receipt, path, backend, http)
        evidence = ops.load_receipt(args.receipt)
        self.assertEqual((evidence["status"], evidence["smoke"]["evidenceId"]), ("READY", EVIDENCE))
        self.assert_verified_tls(http)

    def test_a_kms_key_change_is_listed_with_the_stateful_resources(self):
        document = {"resource_changes": [{"address": "aws_kms_key.emr_ebs[0]", "type": "aws_kms_key",
                                          "change": {"actions": ["create"], "before": None, "after": {}}}]}
        self.assertEqual(ops.change_summary(document, "foundation")["stateful"],
                         [{"address": "aws_kms_key.emr_ebs[0]", "actions": ["create"]}])


class QuerySmokeTest(Base):
    """G4: the graph-only evidence query smoke runs after the verified load, never before it."""

    def setUp(self):
        super().setUp()
        self.plan_sha = "3" * 64
        self.deployed = {
            "account": ACCOUNT, "region": ops.REGION, "environment": "course", "commit": COMMIT,
            "operation": "release", "status": "READY", "planSha256": self.plan_sha,
            "runtimeRevision": COMMIT, "imageDigest": DIGEST, "origin": ORIGIN,
            "runtimeStopAt": stamp(timedelta(hours=1)),
        }
        self.loader = {
            "schemaVersion": 1, "account": ACCOUNT, "commit": COMMIT, "environment": "course",
            "region": ops.REGION, "runId": WINDOW_RUN, "sample": "dblp-sample",
            "taskDefinitionArn": LOADER_DEFINITION, "clusterArn": LOADER_CLUSTER,
            "neptuneClusterResourceId": NEPTUNE_ID,
            "attempts": [{"launch": {"taskArn": LOADER_TASK}, "task": {"exitCode": 0, "lastStatus": "STOPPED"},
                          "loader": {"schemaVersion": 1, "outcome": "verified", "loadStatus": "LOAD_COMPLETED",
                                     "runId": PUBLICATION_RUN, "clusterResourceId": NEPTUNE_ID, "loadId": LOAD_ID}}],
        }
        self.cloud = AlarmCloud()
        self.window = {"APPROVED-WINDOW-RUN-ID": WINDOW_RUN, "APPROVED-WINDOW-LOADER-SAMPLE": "dblp-sample",
                       "APPROVED-WINDOW-LOADER-TASK-DEFINITION-ARN": LOADER_DEFINITION,
                       "APPROVED-WINDOW-LOADER-CLUSTER-ARN": LOADER_CLUSTER,
                       "APPROVED-WINDOW-LOADER-NEPTUNE-RESOURCE-ID": NEPTUNE_ID,
                       "APPROVED-WINDOW-LOADER-PUBLICATION-RUN-ID": PUBLICATION_RUN}

    def args(self):
        deployed = self.root / "release.json"
        deployed.write_text(json.dumps(self.deployed))
        loader = self.root / "loader.json"
        loader.write_text(json.dumps(self.loader))
        return SimpleNamespace(environment="course", account=ACCOUNT, profile="scholarchain-project",
                               human_gate=GATE, deployment_receipt=deployed,
                               loader_evidence=loader, question=QUESTION,
                               receipt=self.root / f"query-{len(list(self.root.iterdir()))}.json")

    def smoke(self, args, http):
        with (self.environment(), patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=gate_text(self.plan_sha) + "".join(
                  f"{key}: {value}\n" for key, value in self.window.items())),
              patch.object(ops, "command", side_effect=http)):
            return ops.query_smoke(args, self.cloud)

    def test_verified_load_then_query_citation_evidence_replay_and_typed_error(self):
        args, http = self.args(), HttpFixture()
        self.smoke(args, http)
        receipt = ops.load_receipt(args.receipt)
        self.assertEqual(receipt["status"], "VERIFIED")
        self.assertEqual((receipt["smoke"]["evidenceId"], receipt["smoke"]["queryId"]), (EVIDENCE, "query:fixture"))
        self.assertEqual(receipt["deploymentReceiptSha256"], ops.sha256(args.deployment_receipt))
        self.assertEqual(receipt["loaderEvidenceSha256"], ops.sha256(args.loader_evidence))
        self.assertEqual(receipt["imageDigest"], DIGEST)  # finding 1: the archive binds plan and image
        self.assertEqual(receipt["load"], {"windowRunId": WINDOW_RUN, "publicationRunId": PUBLICATION_RUN,
                                           "neptuneClusterResourceId": NEPTUNE_ID, "taskArn": LOADER_TASK,
                                           "loadId": LOAD_ID})
        # Finding 3: alarm state is read and recorded; the scaling wake alarm is not critical.
        self.assertEqual(receipt["alarms"], [
            {"name": "scholarchain-course-query-errors", "state": "OK", "critical": True},
            {"name": "scholarchain-course-worker-dlq", "state": "OK", "critical": True},
            {"name": "scholarchain-course-worker-wake-from-zero", "state": "ALARM", "critical": False}])
        routes = [call[0][-1] for call in http.calls]
        self.assertEqual(routes, [f"{ORIGIN}/healthz", f"{ORIGIN}/readyz", f"{ORIGIN}/v1/query",
                                  f"{ORIGIN}/v1/evidence/{EVIDENCE}", f"{ORIGIN}/v1/query", f"{ORIGIN}/v1/query"])
        body = json.loads(http.calls[2][0][http.calls[2][0].index("--data-binary") + 1])
        self.assertEqual(body["retrieval"]["mode"], "graph-only")
        self.assertEqual(http.calls[2][1], "Authorization: Bearer fixture-token\n")
        self.assertNotIn("fixture-token", " ".join(http.calls[2][0]))
        self.assert_verified_tls(http)
        # The key differs from the deploy-time identity, so an earlier empty-graph answer is never replayed.
        key = next(flag for flag in http.calls[2][0] if flag.startswith("Idempotency-Key:"))
        deploy_identity = f"{COMMIT}:{self.plan_sha}:{ORIGIN}".encode()
        self.assertNotEqual(key, "Idempotency-Key: smoke-" + hashlib.sha256(deploy_identity).hexdigest()[:32])

    def test_no_query_before_a_verified_load(self):
        for outcome, exit_code in (("pending", 3), ("rejected", 4), ("verified", 1)):
            with self.subTest(outcome=outcome):
                self.loader["attempts"][-1]["loader"]["outcome"] = outcome
                self.loader["attempts"][-1]["task"]["exitCode"] = exit_code
                args, http = self.args(), HttpFixture()
                with self.assertRaisesRegex(ops.OperationError, "verified Neptune load"):
                    self.smoke(args, http)
                self.assertEqual(http.calls, [])
        self.loader["attempts"] = []
        args, http = self.args(), HttpFixture()
        with self.assertRaisesRegex(ops.OperationError, "verified Neptune load"):
            self.smoke(args, http)

    def test_receipts_must_bind_the_signed_release_and_the_same_commit(self):
        changes = (("planSha256", "4" * 64), ("status", "REVISION_VERIFIED"), ("commit", "2" * 40),
                   ("operation", "rollback"), ("origin", "https://evil.example.com"),
                   ("runtimeStopAt", stamp(timedelta(minutes=-1))))
        for key, value in changes:
            with self.subTest(key=key):
                saved = self.deployed[key]
                self.deployed[key] = value
                args, http = self.args(), HttpFixture()
                with self.assertRaises(ops.OperationError):
                    self.smoke(args, http)
                self.assertEqual(http.calls, [])
                self.deployed[key] = saved
        self.loader["commit"] = "2" * 40
        args, http = self.args(), HttpFixture()
        with self.assertRaisesRegex(ops.OperationError, "loader receipt"):
            self.smoke(args, http)

    def test_an_unverified_claim_is_a_failed_receipt(self):
        args = self.args()
        http = HttpFixture(query={"queryId": "query:fixture", "claims": [
            {"verificationStatus": "UNVERIFIED", "evidenceIds": [EVIDENCE]}]})
        with self.assertRaisesRegex(ops.OperationError, "verified citation"):
            self.smoke(args, http)
        receipt = ops.load_receipt(args.receipt)
        self.assertEqual(receipt["status"], "FAILED")
        self.assertIn("verified citation", receipt["error"])

    def test_an_active_critical_alarm_is_a_failed_receipt_that_records_every_alarm(self):
        self.cloud = AlarmCloud(alarm("query-errors", "ALARM"), alarm("worker-dlq"))
        args = self.args()
        with self.assertRaisesRegex(ops.OperationError, "critical alarm.*query-errors"):
            self.smoke(args, HttpFixture())
        receipt = ops.load_receipt(args.receipt)
        self.assertEqual((receipt["status"], len(receipt["alarms"])), ("FAILED", 2))

    def test_no_course_alarm_or_a_truncated_listing_is_not_evidence(self):
        for cloud in (AlarmCloud(alarm("worker-wake-from-zero", "OK", [SCALING_ACTION])),
                      AlarmCloud(truncated=True)):
            with self.subTest(cloud=cloud.alarms):
                self.cloud = cloud
                args = self.args()
                with self.assertRaisesRegex(ops.OperationError, "alarm"):
                    self.smoke(args, HttpFixture())
                self.assertEqual(ops.load_receipt(args.receipt)["status"], "FAILED")

    def test_the_loader_receipt_must_match_the_signed_window_pins(self):
        # Finding 6: runId, sample, task definition, cluster, Neptune resource, publication run, task ARN.
        def first(document):
            return document["attempts"][-1]
        cases = {
            "window run": lambda d: d.update(runId="other-run"),
            "sample": lambda d: d.update(sample="other"),
            "task definition": lambda d: d.update(taskDefinitionArn=LOADER_DEFINITION[:-1] + "2"),
            "cluster": lambda d: d.update(clusterArn=LOADER_CLUSTER + "x"),
            "neptune": lambda d: d.update(neptuneClusterResourceId="cluster-OTHERONE12"),
            "publication run": lambda d: first(d)["loader"].update(runId="run:" + "8" * 32),
            "loaded cluster": lambda d: first(d)["loader"].update(clusterResourceId="cluster-OTHERONE12"),
            "task ARN": lambda d: first(d).update(launch={"taskArn": "arn:aws:ecs:us-east-2:999:task/x/y"}),
            "load ID": lambda d: first(d)["loader"].update(loadId="not-an-id"),
        }
        for name, mutate in cases.items():
            with self.subTest(name=name):
                saved = json.loads(json.dumps(self.loader))
                mutate(self.loader)
                args, http = self.args(), HttpFixture()
                with self.assertRaisesRegex(ops.OperationError, "loader receipt"):
                    self.smoke(args, http)
                self.assertEqual(http.calls, [])
                self.loader = saved

    def test_cli_wrapper_dispatches_the_query_smoke(self):
        wrapper = (ops.ROOT / "scripts/smoke-test.sh").read_text()
        self.assertIn('--query)', wrapper)
        self.assertIn('phase12_ops.py" query-smoke', wrapper)


if __name__ == "__main__":
    unittest.main()
