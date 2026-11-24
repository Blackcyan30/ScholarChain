"""P12-T4 local tests. Cloud, Terraform and HTTP calls are replaced by fixtures."""

from contextlib import redirect_stderr
from datetime import datetime, timedelta, timezone
import importlib.util
from io import StringIO
import json
import os
from pathlib import Path
from tempfile import TemporaryDirectory
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch


SPEC = importlib.util.spec_from_file_location(
    "phase12_ops", Path(__file__).resolve().parents[1] / "lib/phase12_ops.py",
)
ops = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(ops)

ACCOUNT = "111122223333"
COMMIT = "1" * 40
DIGEST = "sha256:" + "2" * 64
MACHINE = f"arn:aws:states:us-east-2:{ACCOUNT}:stateMachine:scholarchain-course"
GATE = "docs/agent-runs/phase-14/human-gate.md"
REGISTRY = f"{ACCOUNT}.dkr.ecr.us-east-2.amazonaws.com/scholarchain-course"


def operator():
    return Mock(account=ACCOUNT, environment="course", profile="approved-course")


def change(kind, actions, before=None, after=None):
    return {
        "address": f"{kind}.fixture",
        "type": kind,
        "change": {"actions": actions, "before": before, "after": after},
    }


def gate_text(plan_digest, *, balance="25.00"):
    return f"""
APPROVED-COMMIT: {COMMIT}
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: {plan_digest}
COST-ESTIMATE-USD: 0.25
BUDGET-REMAINING-USD: {balance}
"""


def pipeline_gate(run_id, *, limit="0.50"):
    return gate_text("3" * 64) + f"""
APPROVED-RUN-ID: {run_id}
APPROVED-AWS-ACCOUNT: {ACCOUNT}
APPROVED-AWS-PROFILE: approved-course
APPROVED-STATE-MACHINE-ARN: {MACHINE}
APPROVED-RUN-LIMIT-USD: {limit}
"""


def pipeline_output(run_id, *, include_manifest=True):
    output = {
        "runId": run_id, "clusterId": "j-FIXTURE",
        "logUri": "s3://fixture/logs/emr/", "evidencePrefix": "s3://fixture/work/hadoop/",
    }
    if include_manifest:
        output["manifestS3Uri"] = "s3://fixture/curated/manifests/run.json"
    return output


def smoke_gate(origin):
    return gate_text("3" * 64) + f"APPROVED-SMOKE-ORIGIN: {origin}\n"


def planned_runtime(role, image):
    arn = f"arn:aws:ecs:us-east-2:{ACCOUNT}:task-definition/scholarchain-course-{role}:1"
    return [
        {
            **change("aws_ecs_service", ["create"], after={
                "name": role, "desired_count": 1, "task_definition": arn,
            }),
            "address": f'aws_ecs_service.runtime["{role}"]',
        },
        {
            **change("aws_ecs_task_definition", ["create"], after={
                "arn": arn, "container_definitions": json.dumps([{"name": role, "image": image}]),
            }),
            "address": f'aws_ecs_task_definition.runtime["{role}"]',
        },
    ]


class Phase12OpsTests(unittest.TestCase):
    def setUp(self):
        self.temporary = TemporaryDirectory(dir=ops.ROOT / "target")
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)

    def file(self, name, content):
        path = self.root / name
        path.write_text(content, encoding="utf-8")
        return path

    def bounded(self, run_id, target, output=None):
        target.output.return_value = MACHINE
        execution = MACHINE.replace(":stateMachine:", ":execution:") + ":" + run_id
        target.aws.side_effect = [
            {"executionArn": execution},
            {"status": "SUCCEEDED", "output": output or json.dumps(pipeline_output(run_id))},
        ]
        return SimpleNamespace(
            run_id=run_id, wait_seconds=120, receipt=self.root / f"{run_id}.json",
            state_machine_arn=MACHINE, human_gate=GATE,
        )

    def test_pipeline_requires_exact_trusted_gate_before_submission(self):
        target = operator()
        args = self.bounded("bounded-1", target)
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=gate_text("3" * 64))):
            with self.assertRaisesRegex(ops.OperationError, "APPROVED-RUN-ID"):
                ops.pipeline(args, target)
        target.aws.assert_not_called()

    def test_pipeline_rejects_run_ids_outside_workflow_contract_before_submission(self):
        for run_id in ("bounded_1", "Bounded-1"):
            target = operator()
            args = self.bounded(run_id, target)
            with (self.subTest(run_id=run_id), patch.object(ops, "clean_commit", return_value=COMMIT),
                  patch.object(ops, "git", return_value=pipeline_gate(run_id))):
                with self.assertRaisesRegex(ops.OperationError, "invalid bounded run ID"):
                    ops.pipeline(args, target)
                target.aws.assert_not_called()

    def test_pipeline_rejects_wrong_account_profile_machine_and_cost_before_submit(self):
        valid_gate = pipeline_gate("bounded-1")
        for content, match in (
            (valid_gate.replace(ACCOUNT, "444455556666"), "AWS-ACCOUNT"),
            (valid_gate.replace("approved-course", "other-course"), "AWS-PROFILE"),
            (valid_gate.replace(MACHINE, MACHINE + "-wrong"), "STATE-MACHINE-ARN"),
            (pipeline_gate("bounded-1", limit="0.20"), "exceeds the budget"),
        ):
            target = operator()
            args = self.bounded("bounded-1", target)
            with (self.subTest(match=match), patch.object(ops, "clean_commit", return_value=COMMIT),
                  patch.object(ops, "git", return_value=content)):
                with self.assertRaisesRegex(ops.OperationError, match):
                    ops.pipeline(args, target)
                self.assertEqual(target.mock_calls, [])

    def test_pipeline_terminal_aws_success_does_not_claim_unverified_output(self):
        for index, payload in enumerate((
            "invalid json", '{"runId":"other"}', '{"runId":"bounded-2"}',
            json.dumps(pipeline_output("bounded-3", include_manifest=False)),
        )):
            target = operator()
            run_id = f"bounded-{index}"
            args = self.bounded(run_id, target, payload)
            with (self.subTest(payload=payload), patch.object(ops, "clean_commit", return_value=COMMIT),
                  patch.object(ops, "git", return_value=pipeline_gate(run_id))):
                with self.assertRaises(ops.OperationError):
                    ops.pipeline(args, target)
                record = ops.load_receipt(args.receipt)
                self.assertEqual(record["status"], "VALIDATION_FAILED")
                self.assertEqual(record["awsStatus"], "SUCCEEDED")

    def test_release_rejects_one_divergent_task_definition(self):
        target = operator()
        target.output.return_value = REGISTRY
        items = planned_runtime("query", f"{REGISTRY}@{DIGEST}") + planned_runtime(
            "graph", f"{REGISTRY}@sha256:{'6' * 64}",
        )
        target.tf.return_value = json.dumps({"resource_changes": items})
        with self.assertRaisesRegex(ops.OperationError, "reviewed image"):
            ops.inspect_plan(target, self.root / "saved.tfplan", "release", DIGEST)

    def test_active_saved_plan_requires_current_bounded_stop_time(self):
        target = operator()
        target.output.return_value = REGISTRY
        now = datetime.now(timezone.utc)
        document = {"resource_changes": planned_runtime("query", f"{REGISTRY}@{DIGEST}")}
        for stop_at in (
            None, "not-a-timestamp", "2026-02-31T00:00:00Z",
            (now - timedelta(minutes=1)).strftime("%Y-%m-%dT%H:%M:%SZ"),
            (now + timedelta(minutes=9)).strftime("%Y-%m-%dT%H:%M:%SZ"),
            (now + timedelta(hours=9)).strftime("%Y-%m-%dT%H:%M:%SZ"),
        ):
            document["variables"] = {} if stop_at is None else {"runtime_stop_at": {"value": stop_at}}
            target.tf.return_value = json.dumps(document)
            with self.subTest(stop_at=stop_at), self.assertRaisesRegex(ops.OperationError, "runtime_stop_at"):
                ops.inspect_plan(target, self.root / "saved.tfplan", "release", DIGEST)
        valid = (now + timedelta(hours=2)).strftime("%Y-%m-%dT%H:%M:%SZ")
        document["variables"]["runtime_stop_at"]["value"] = valid
        target.tf.return_value = json.dumps(document)
        summary, active = ops.inspect_plan(target, self.root / "saved.tfplan", "release", DIGEST)
        self.assertEqual(active, {"query": 1})
        self.assertEqual(summary["runtimeStopAt"], valid)

    def test_release_rechecks_stop_time_at_apply_boundary(self):
        now = datetime(2026, 11, 23, 17, 0, tzinfo=timezone.utc)
        stop_at = "2026-11-23T17:11:00Z"
        document = {
            "resource_changes": planned_runtime("query", f"{REGISTRY}@{DIGEST}"),
            "variables": {"runtime_stop_at": {"value": stop_at}},
        }
        path = self.file("release.tfplan", "plan fixture")
        backend = self.file("backend.hcl", "backend fixture")
        receipt = {
            "operation": "release", "commit": COMMIT, "planSha256": ops.sha256(path),
            "runtimeRevision": COMMIT, "imageDigest": DIGEST, "activeServices": {"query": 1},
            "summary": {**ops.change_summary(document, "release"), "runtimeStopAt": stop_at},
        }
        target = operator()
        target.tf.return_value = json.dumps(document)
        target.output.return_value = REGISTRY
        target.aws.return_value = {"imageDetails": [{"imageDigest": DIGEST}]}
        args = SimpleNamespace(rollback=False, receipt=self.root / "release.json",
                               base_url="https://runtime.invalid", question="Who worked with Ada?")
        with (patch.object(ops, "candidate", return_value=(path, backend, receipt)),
              patch.object(ops, "smoke_preflight"), patch.object(ops, "datetime", wraps=datetime) as clock):
            clock.now.side_effect = [now, now + timedelta(minutes=2)]
            with self.assertRaisesRegex(ops.OperationError, "runtime_stop_at"):
                ops.deploy(args, target)
        self.assertEqual([call.args[0] for call in target.tf.call_args_list], ["show"])
        self.assertFalse(args.receipt.exists())

    def test_release_checks_every_service_binding_and_exact_repository(self):
        two_services = planned_runtime("query", f"{REGISTRY}@{DIGEST}") + planned_runtime(
            "graph", f"{REGISTRY}@{DIGEST}",
        )
        known = {"resource_changes": two_services}
        ops.verify_planned_images(known, f"{REGISTRY}@{DIGEST}")
        with self.assertRaisesRegex(ops.OperationError, "reviewed image"):
            ops.verify_planned_images(known, f"{REGISTRY}-wrong@{DIGEST}")

        query = two_services[0]["change"]
        query["after"]["task_definition"] = None
        query["after_unknown"] = {"task_definition": True}
        with self.assertRaisesRegex(ops.OperationError, "unbound planned task definition"):
            ops.verify_planned_images(known, f"{REGISTRY}@{DIGEST}")
        known["configuration"] = {"root_module": {"resources": [{
            "address": "aws_ecs_service.runtime",
            "expressions": {"task_definition": {"references": [
                "aws_ecs_task_definition.runtime", "each.value",
            ]}},
        }]}}
        ops.verify_planned_images(known, f"{REGISTRY}@{DIGEST}")

    def test_rejects_unapproved_smoke_origin_before_any_request(self):
        args = SimpleNamespace(
            base_url="https://wrong.invalid", question="Who collaborated with Ada?",
            environment="course", human_gate=GATE,
        )
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=smoke_gate("https://runtime.invalid")),
              patch.dict(os.environ, {"SCHOLARCHAIN_SMOKE_BEARER_TOKEN": "fixture-token"}),
              patch.object(ops, "command", return_value='{"status":"ok"}\n200') as command):
            with self.assertRaisesRegex(ops.OperationError, "smoke origin"):
                ops.smoke(args)
        command.assert_not_called()

    def test_standalone_smoke_cannot_reuse_release_gate_to_submit_queries(self):
        args = SimpleNamespace(
            base_url="https://runtime.invalid", question="Who worked with Ada?",
            environment="course", human_gate=GATE,
        )
        evidence = "evidence:" + "5" * 32
        citation = {"queryId": "query:fixture", "claims": [
            {"verificationStatus": "VERIFIED", "evidenceIds": [evidence]},
        ]}

        def fixture(arguments, *, stdin):
            route = arguments[-1]
            if route.endswith("/healthz"):
                return '{"status":"ok"}\n200'
            if route.endswith("/readyz"):
                return '{"status":"ready"}\n200'
            if route.endswith("/v1/query"):
                if arguments[arguments.index("--data-binary") + 1] == "{":
                    return '{"error":"INVALID_JSON","traceId":"trace:fixture"}\n400'
                return json.dumps(citation) + "\n200"
            if route.endswith(evidence):
                return json.dumps({
                    "evidenceId": evidence, "sourceUri": "s3://fixture/paper",
                    "sourceRecordId": "paper",
                }) + "\n200"
            self.fail(f"unexpected fixture route {route}")

        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=smoke_gate("https://runtime.invalid")),
              patch.dict(os.environ, {"SCHOLARCHAIN_SMOKE_BEARER_TOKEN": "fixture-token"}),
              patch.object(ops, "command", side_effect=fixture) as command):
            ops.smoke(args)
            ops.smoke(args)
        writes = [call for call in command.call_args_list if "--request" in call.args[0]]
        self.assertEqual(len(writes), 0, "standalone release gate replay issued HTTP writes")
        self.assertEqual([call.args[0][-1] for call in command.call_args_list], [
            "https://runtime.invalid/healthz", "https://runtime.invalid/readyz",
        ] * 2)
        self.assertTrue(all(call.kwargs["stdin"] is None for call in command.call_args_list))

    def test_dirty_checkout_fails_before_cloud(self):
        target = operator()
        with patch.object(ops, "git", return_value=" M build.sbt"):
            with self.assertRaisesRegex(ops.OperationError, "dirty"):
                ops.plan(SimpleNamespace(operation="foundation"), target)
        self.assertEqual(target.mock_calls, [])

    def test_standalone_smoke_cli_requires_no_query_or_bearer(self):
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=smoke_gate("https://runtime.invalid")),
              patch.dict(os.environ, clear=True),
              patch.object(ops, "command", side_effect=[
                  '{"status":"ok"}\n200', '{"status":"ready"}\n200',
              ]) as command):
            self.assertEqual(ops.main("smoke", [
                "--environment", "course", "--base-url", "https://runtime.invalid",
                "--human-gate", GATE,
            ]), 0)
        self.assertEqual(command.call_count, 2)
        self.assertTrue(all(call.kwargs["stdin"] is None for call in command.call_args_list))

    def test_release_smoke_rejects_missing_or_mismatched_plan_binding(self):
        args = SimpleNamespace(
            base_url="https://runtime.invalid", question="Who worked with Ada?",
            environment="course", human_gate=GATE,
        )
        with (patch.object(ops, "git", return_value=smoke_gate("https://runtime.invalid")),
              patch.object(ops, "command") as command):
            for digest in (None, "4" * 64):
                with self.subTest(digest=digest):
                    with self.assertRaisesRegex(ops.OperationError, "plan SHA-256"):
                        ops.release_smoke(args, COMMIT, digest)
        command.assert_not_called()

    def test_plan_records_hash_summary_and_visible_output(self):
        target = operator()
        backend = self.file("backend.hcl", 'key = "course/test"')
        variables = self.file("course.tfvars", 'environment = "course"')
        output = self.root / "saved.tfplan"
        responses = iter([
            "", json.dumps({"resource_changes": [change("aws_s3_bucket", ["create"])]}),
        ])
        args = SimpleNamespace(
            operation="foundation", cost_usd="0.25", plan=output,
            backend_config=backend, var_file=variables, runtime_revision=None, image_digest=None,
        )
        def tf(*arguments, **kwargs):
            if arguments[0] == "plan":
                output.write_text("fixture saved plan", encoding="utf-8")
            return next(responses)

        target.tf.side_effect = tf
        with patch.object(ops, "clean_commit", return_value=COMMIT):
            ops.plan(args, target)
        self.assertTrue(target.tf.call_args_list[0].kwargs["live_output"])
        self.assertIn(f"-var=aws_account_id={ACCOUNT}", target.tf.call_args_list[0].args)
        record = ops.load_receipt(ops.sidecar(output))
        self.assertEqual((record["commit"], record["planSha256"]), (COMMIT, ops.sha256(output)))
        self.assertEqual(record["summary"]["actions"], {"create": 1, "update": 0, "delete": 0})
        self.assertEqual(record["estimatedCostUsd"], "0.25")
        self.assertNotIn("fixture saved plan", ops.sidecar(output).read_text())

    def test_refuses_tampered_plan_before_any_cloud_calls(self):
        target = operator()
        path = self.file("saved.tfplan", "fixture A")
        backend = self.file("backend.hcl", "fixture backend")
        ops.sidecar(path).write_text(json.dumps({
            "account": ACCOUNT, "region": ops.REGION, "environment": "course",
            "commit": COMMIT, "operation": "foundation", "planSha256": ops.sha256(path),
            "backendSha256": ops.sha256(backend), "estimatedCostUsd": "0.25",
        }), encoding="utf-8")
        path.write_text("fixture B", encoding="utf-8")
        args = SimpleNamespace(plan=path, backend_config=backend, human_gate=GATE, rollback=False)
        with patch.object(ops, "clean_commit", return_value=COMMIT):
            with self.assertRaisesRegex(ops.OperationError, "does not match"):
                ops.deploy(args, target)
        self.assertEqual(target.mock_calls, [])

    def test_human_gate_duplicates_and_budget_mismatch_fail(self):
        digest = "3" * 64
        for text, reason in (
            (gate_text(digest) + f"APPROVED-PLAN-SHA256: {digest}\n", "exactly one"),
            (gate_text(digest, balance="0.20"), "exceeds remaining budget"),
            (gate_text("4" * 64), "SHA-256 mismatch"),
        ):
            with self.subTest(reason=reason), patch.object(ops, "git", return_value=text) as git:
                with self.assertRaisesRegex(ops.OperationError, reason):
                    ops.approvals(GATE, COMMIT, "course", digest, ops.usd("0.25"))
                git.assert_called_once_with("show", f"refs/heads/main:{GATE}")

    def test_rollback_plan_policies(self):
        data_update = change("aws_dynamodb_table", ["update"])
        service_update = change(
            "aws_ecs_service", ["update"], {"desired_count": 1}, {"desired_count": 1},
        )
        raised_count = change(
            "aws_ecs_service", ["update"], {"desired_count": 1}, {"desired_count": 2},
        )
        changed_network = change(
            "aws_ecs_service", ["update"], {"security_groups": ["old"]}, {"security_groups": ["new"]},
        )
        for operation, changes, reason in (
            ("foundation", [change("aws_s3_bucket", ["delete", "create"])], "replacement"),
            ("rollback", [service_update, data_update], "non-runtime"),
            ("rollback", [raised_count], "desired count"),
            ("rollback", [changed_network], "only the service task definition"),
        ):
            with self.subTest(operation=operation, reason=reason):
                with self.assertRaisesRegex(ops.OperationError, reason):
                    ops.change_summary({"resource_changes": changes}, operation)
        summary = ops.change_summary({"resource_changes": [service_update]}, "rollback")
        self.assertEqual(summary["actions"]["update"], 1)

    def test_independent_package_has_no_destructive_entry_point(self):
        target = operator()
        with (redirect_stderr(StringIO()), patch.object(ops, "Target") as factory,
              patch.object(ops, "command") as command):
            self.assertEqual(ops.main("cleanup", []), 1)
            with self.assertRaises(SystemExit) as invalid:
                ops.parser("plan").parse_args([
                    "--environment", "course", "--profile", "approved-course",
                    "--account", ACCOUNT, "--plan", "saved.tfplan",
                    "--backend-config", "backend.hcl", "--operation", "cleanup",
                    "--var-file", "course.tfvars", "--cost-usd", "0.00",
                ])
            with self.assertRaisesRegex(ops.OperationError, "unsupported plan operation"):
                ops.plan(SimpleNamespace(operation="cleanup"), target)
        self.assertEqual(invalid.exception.code, 2)
        self.assertEqual(target.mock_calls, [])
        factory.assert_not_called()
        command.assert_not_called()

    def test_foundation_deploy_needs_no_runtime_artifact(self):
        target = operator()
        backend = self.file("backend.hcl", "backend fixture")
        path = self.file("saved.tfplan", "plan fixture")
        receipt = {
            "account": ACCOUNT, "region": ops.REGION, "environment": "course", "commit": COMMIT,
            "operation": "foundation", "planSha256": ops.sha256(path),
            "backendSha256": ops.sha256(backend), "estimatedCostUsd": "0.25",
            "runtimeRevision": None, "imageDigest": None, "activeServices": {},
            "summary": ops.change_summary({}, "foundation"),
        }
        ops.sidecar(path).write_text(json.dumps(receipt), encoding="utf-8")
        target.tf.side_effect = ["{}", ""]
        target.output.side_effect = ["course", ops.REGION]
        evidence = self.root / "deploy.json"
        args = SimpleNamespace(plan=path, backend_config=backend, human_gate=GATE, rollback=False,
                               receipt=evidence)
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=gate_text(receipt["planSha256"]))):
            ops.deploy(args, target)
        self.assertEqual(target.tf.call_args_list[1].args[0], "apply")
        target.aws.assert_not_called()
        self.assertEqual(ops.load_receipt(evidence)["status"], "APPLIED")

    def test_release_smoke_uses_claim_evidence_stable_key_and_typed_error(self):
        args = SimpleNamespace(
            base_url="https://RUNTIME.INVALID:443/", question="Who worked with Ada?",
            environment="course", human_gate=GATE,
        )
        evidence = "evidence:" + "5" * 32
        cited = {"queryId": "query:fixture", "claims": [
            {"verificationStatus": "VERIFIED", "evidenceIds": [evidence]},
        ]}
        responses = [
            ({"status": "ok"}, 200),
            ({"status": "ready"}, 200),
            (cited, 200),
            ({"evidenceId": evidence, "sourceUri": "s3://fixture/paper", "sourceRecordId": "paper"}, 200),
            (cited, 200),
            ({"error": "INVALID_JSON", "traceId": "trace:fixture"}, 400),
        ]
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=smoke_gate("https://runtime.invalid")),
              patch.dict(os.environ, {"SCHOLARCHAIN_SMOKE_BEARER_TOKEN": "test-token"}),
              patch.object(ops, "command", side_effect=[
                  json.dumps(body) + f"\n{status}" for body, status in responses * 2
              ]) as command):
            result = ops.release_smoke(args, COMMIT, "3" * 64)
            self.assertEqual(ops.release_smoke(args, COMMIT, "3" * 64), result)
        self.assertEqual(result["evidenceId"], evidence)
        self.assertEqual(result["origin"], "https://runtime.invalid")
        calls = command.call_args_list
        self.assertEqual(calls[3].args[0][-1], f"https://runtime.invalid/v1/evidence/{evidence}")
        first_key = next(flag for flag in calls[2].args[0] if flag.startswith("Idempotency-Key:"))
        self.assertIn(first_key, calls[4].args[0])
        self.assertIn(first_key, calls[8].args[0])
        self.assertIn(first_key, calls[10].args[0])
        self.assertNotIn("test-token", " ".join(calls[2].args[0]))
        self.assertEqual(calls[2].kwargs["stdin"], "Authorization: Bearer test-token\n")
        self.assertIsNone(calls[0].kwargs["stdin"])

    def test_pipeline_sends_only_run_id_and_records_missing_pointers(self):
        target = operator()
        args = self.bounded("bounded-1", target)
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=pipeline_gate("bounded-1"))):
            ops.pipeline(args, target)
        start = target.aws.call_args_list[0].args
        self.assertEqual(json.loads(start[start.index("--input") + 1]), {"runId": "bounded-1"})
        receipt = ops.load_receipt(args.receipt)
        self.assertEqual(receipt["approval"]["approvedLimitUsd"], "0.50")
        self.assertEqual((receipt["status"], receipt["awsStatus"]), ("SUCCEEDED", "SUCCEEDED"))
        self.assertEqual(receipt["output"], pipeline_output("bounded-1"))
        self.assertEqual(receipt["missingPointers"], ["datasetSnapshot"])

    def test_wrong_pipeline_target_fails_without_submission(self):
        target = operator()
        args = self.bounded("bounded-1", target)
        target.output.return_value = MACHINE + "-wrong"
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=pipeline_gate("bounded-1"))):
            with self.assertRaisesRegex(ops.OperationError, "ARN mismatch"):
                ops.pipeline(args, target)
        target.aws.assert_not_called()


if __name__ == "__main__":
    unittest.main()
