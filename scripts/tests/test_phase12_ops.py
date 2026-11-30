"""P12-T4 local tests. Cloud, Terraform and HTTP calls are replaced by fixtures."""

from contextlib import redirect_stderr
from datetime import datetime, timedelta, timezone
import importlib.util
import hashlib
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
VERSION = MACHINE + ":3"
ROLE = f"arn:aws:iam::{ACCOUNT}:role/scholarchain-course"
PLAN_BYTES = b"reviewed bounded setup plan"
DEFINITION = '{"StartAt":"ValidateRequest","States":{"ValidateRequest":{"Type":"Succeed"}}}'
GRAPH_BINDING = {"mode": "hadoop-j09", "revision": COMMIT, "snapshotLabel": "sample",
                 "curatedBucket": "fixture-curated", "logBucket": "fixture-logs"}
SPARK_BINDING = GRAPH_BINDING | {
    "mode": "spark-j09", "startYear": 1989, "endYear": 2026,
    "graphBucket": "fixture-graph",
    "hadoopJ09RunId": "run:" + "e" * 32,
    "hadoopRunId": "prior-hadoop", "j09ManifestSha256": "a" * 64,
    "inputInventorySha256": "b" * 64,
}
GATE = "docs/agent-runs/phase-14/human-gate.md"
REGISTRY = f"{ACCOUNT}.dkr.ecr.us-east-2.amazonaws.com/scholarchain-course"


def operator():
    return Mock(account=ACCOUNT, environment="course", profile="approved-course", env={})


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


def deployment_receipt(binding=None):
    return {
        "account": ACCOUNT, "environment": "course", "region": "us-east-2",
        "commit": COMMIT, "operation": "foundation", "status": "WORKFLOW_VERIFIED",
        "planSha256": hashlib.sha256(PLAN_BYTES).hexdigest(),
        "workflow": {
            "arn": MACHINE, "versionArn": VERSION, "roleArn": ROLE,
            "definitionSha256": hashlib.sha256(DEFINITION.encode()).hexdigest(),
            "binding": binding,
        },
    }


def pipeline_gate(run_id, *, limit="0.50", binding=None):
    deployed = deployment_receipt(binding)
    digest = hashlib.sha256(json.dumps(deployed).encode()).hexdigest()
    return gate_text(deployed["planSha256"]) + f"""
APPROVED-RUN-ID: {run_id}
APPROVED-AWS-ACCOUNT: {ACCOUNT}
APPROVED-AWS-PROFILE: approved-course
APPROVED-STATE-MACHINE-ARN: {MACHINE}
APPROVED-STATE-MACHINE-VERSION-ARN: {VERSION}
APPROVED-DEPLOYMENT-RECEIPT-SHA256: {digest}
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
        target.output.side_effect = {"pipeline_state_machine_arn": MACHINE,
                                     "pipeline_run_binding": "null"}.__getitem__
        execution = MACHINE.replace(":stateMachine:", ":execution:") + ":" + run_id
        args = SimpleNamespace(
            run_id=run_id, wait_seconds=120, receipt=self.root / f"{run_id}.json",
            state_machine_arn=MACHINE, human_gate=GATE, resume=False,
            plan=self.root / f"{run_id}.tfplan",
            deployment_receipt=self.root / f"{run_id}-deployed.json",
        )
        self.approval_fixture(args, target, [
            {"executionArn": execution},
            {"status": "SUCCEEDED", "output": output or json.dumps(pipeline_output(run_id))},
        ])
        return args

    def approval_fixture(self, args, target, responses, *, mutate_definition=False,
                         binding=None, existing=None):
        args.plan.write_bytes(PLAN_BYTES)
        args.deployment_receipt.write_text(json.dumps(deployment_receipt(binding)))
        previous = target.output.side_effect
        target.output.side_effect = lambda field: (
            VERSION if field == "pipeline_state_machine_version_arn" else previous(field)
        )
        queue = iter(responses)
        start_called = False

        def aws(service, operation, *flags, **options):
            nonlocal start_called
            if operation == "describe-state-machine":
                arn = flags[-1]
                return {"stateMachineArn": arn, "roleArn": ROLE, "status": "ACTIVE",
                        "type": "STANDARD",
                        "definition": DEFINITION if not mutate_definition else
                        '{"StartAt":"Tampered","States":{}}'}
            if operation == "start-execution":
                start_called = True
            if operation == "describe-execution" and not args.resume and not start_called and not existing:
                raise ops.AwsCommandError("ExecutionDoesNotExist")
            result = existing if operation == "describe-execution" and existing else next(queue)
            if isinstance(result, Exception):
                raise result
            if operation == "describe-execution":
                execution = MACHINE.replace(":stateMachine:", ":execution:") + ":" + args.run_id
                return {"executionArn": execution, "name": args.run_id, "stateMachineArn": MACHINE,
                        "stateMachineVersionArn": VERSION,
                        "input": json.dumps({"runId": args.run_id}, separators=(",", ":")), **result}
            return result

        target.aws.side_effect = aws

    def test_signed_pipeline_refuses_mutated_plan_before_start(self):
        target = operator()
        args = self.bounded("bounded-1", target)
        self.approval_fixture(args, target, [])
        args.plan.write_bytes(b"substituted")
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=pipeline_gate("bounded-1"))):
            with self.assertRaisesRegex(ops.OperationError, "plan"):
                ops.pipeline(args, target)

    def test_signed_pipeline_refuses_changed_definition_before_start(self):
        target = operator()
        args = self.bounded("bounded-1", target)
        self.approval_fixture(args, target, [], mutate_definition=True)
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=pipeline_gate("bounded-1"))):
            with self.assertRaisesRegex(ops.OperationError, "definition"):
                ops.pipeline(args, target)

    def test_ambiguous_start_recovers_exact_closed_version_without_second_start(self):
        target = operator()
        args = self.bounded("bounded-1", target)
        self.approval_fixture(args, target, [
            ops.OperationError("lost StartExecution response"),
            {"status": "SUCCEEDED", "output": json.dumps(pipeline_output("bounded-1"))},
        ])
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=pipeline_gate("bounded-1"))):
            ops.pipeline(args, target)
        starts = [call.args for call in target.aws.call_args_list
                  if call.args[1] == "start-execution"]
        self.assertEqual(len(starts), 1)
        self.assertIn(VERSION, starts[0])
        self.assertEqual(ops.load_receipt(args.receipt)["status"], "SUCCEEDED")

    def test_ambiguous_start_retries_read_only_visibility_before_recovering(self):
        target = operator()
        args = self.bounded("bounded-1", target)
        self.approval_fixture(args, target, [
            ops.AwsCommandError("ExecutionAlreadyExists"),
            ops.AwsCommandError("ExecutionDoesNotExist"),
            {"status": "SUCCEEDED", "output": json.dumps(pipeline_output("bounded-1"))},
        ])
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=pipeline_gate("bounded-1")),
              patch.object(ops.time, "sleep") as wait):
            ops.pipeline(args, target)
        self.assertEqual(ops.load_receipt(args.receipt)["status"], "SUCCEEDED")
        self.assertEqual(sum(call.args[1] == "start-execution"
                             for call in target.aws.call_args_list), 1)
        self.assertEqual(sum(call.args[1] == "describe-execution"
                             for call in target.aws.call_args_list), 3)
        wait.assert_called_once()

    def test_visibility_timeout_never_resubmits_and_caps_each_lookup(self):
        target = operator()
        args = self.bounded("bounded-1", target)
        args.wait_seconds = 60
        self.approval_fixture(args, target, [
            ops.AwsCommandError("ExecutionAlreadyExists"),
            *[ops.AwsCommandError("ExecutionDoesNotExist")] * 6,
        ])
        elapsed = [0]

        def sleep(seconds):
            elapsed[0] += seconds

        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=pipeline_gate("bounded-1")),
              patch.object(ops.time, "monotonic", side_effect=lambda: elapsed[0]),
              patch.object(ops.time, "sleep", side_effect=sleep)):
            with self.assertRaisesRegex(ops.OperationError, "visibility deadline"):
                ops.pipeline(args, target)
        self.assertEqual(ops.load_receipt(args.receipt)["status"], "VISIBILITY_TIMEOUT")
        self.assertEqual(sum(call.args[1] == "start-execution"
                             for call in target.aws.call_args_list), 1)
        reads = [call for call in target.aws.call_args_list if call.args[1] == "describe-execution"]
        self.assertEqual(reads[-1].kwargs.get("timeout"), 10)
        self.assertEqual(elapsed[0], 60)

    def test_versioned_plan_fails_closed_when_workflow_definition_is_unknown(self):
        target = operator()
        document = {"variables": {"bounded_pipeline": {"value": {"mode": "hadoop-j09"}}},
                    "resource_changes": [{
                        "address": "aws_sfn_state_machine.bounded", "type": "aws_sfn_state_machine",
                        "change": {"actions": ["create"], "after": {
                            "name": "scholarchain-course", "type": "STANDARD", "publish": True,
                        }, "after_unknown": {"definition": True, "role_arn": True}},
                    }]}
        target.tf.return_value = json.dumps(document)
        with self.assertRaisesRegex(ops.OperationError, "inert foundation"):
            ops.inspect_plan(target, "candidate.tfplan", "foundation", None)

        document["variables"]["bounded_pipeline"] = {"value": None}
        target.tf.return_value = json.dumps(document)
        summary, _ = ops.inspect_plan(target, "bootstrap.tfplan", "foundation", None)
        self.assertNotIn("pipelineVersioned", summary)

        document["variables"]["bounded_pipeline"] = {"value": {"mode": "hadoop-j09"}}
        workflow = document["resource_changes"][0]["change"]
        workflow["after_unknown"] = {}
        workflow["after"].update(definition=DEFINITION, role_arn=ROLE)
        target.tf.return_value = json.dumps(document)
        summary, _ = ops.inspect_plan(target, "enable.tfplan", "foundation", None)
        self.assertEqual(summary["pipelineVersioned"]["definitionSha256"],
                         hashlib.sha256(DEFINITION.encode()).hexdigest())

    def test_deploy_rejects_interleaved_definition_from_another_same_commit_plan(self):
        target = operator()
        plan = self.file("approved.tfplan", "reviewed plan A")
        backend = self.file("backend.hcl", "approved backend")
        output = self.root / "deployment.json"
        fixture = {"variables": {"bounded_pipeline": {"value": {"mode": "hadoop-j09"}}},
                   "resource_changes": [{
                       "address": "aws_sfn_state_machine.bounded", "type": "aws_sfn_state_machine",
                       "change": {"actions": ["update"], "after": {
                           "name": "scholarchain-course", "role_arn": ROLE, "type": "STANDARD",
                           "publish": True, "definition": DEFINITION,
                       }},
                   }]}
        target.tf.side_effect = lambda operation, *_args, **_kwargs: (
            json.dumps(fixture) if operation == "show" else ""
        )
        target.output.side_effect = {
            "region": "us-east-2", "environment": "course", "pipeline_state_machine_arn": MACHINE,
            "pipeline_run_binding": json.dumps(GRAPH_BINDING),
            "pipeline_state_machine_version_arn": VERSION,
        }.__getitem__
        live_plan_b = '{"StartAt":"ValidateRequest","States":{"ValidateRequest":{"Type":"Fail"}}}'
        target.aws.side_effect = lambda _service, _operation, *_args: {
            "stateMachineArn": _args[-1], "roleArn": ROLE, "type": "STANDARD",
            "status": "ACTIVE", "definition": live_plan_b,
        }
        summary, active = ops.inspect_plan(target, plan, "foundation", None)
        ops.sidecar(plan).write_text(json.dumps({
            "account": ACCOUNT, "region": "us-east-2", "environment": "course", "commit": COMMIT,
            "planSha256": ops.sha256(plan), "backendSha256": ops.sha256(backend),
            "operation": "foundation", "estimatedCostUsd": "0.25", "activeServices": active,
            "summary": summary, "runtimeRevision": None, "imageDigest": None,
        }))
        args = SimpleNamespace(plan=plan, backend_config=backend, receipt=output,
                               human_gate=GATE, rollback=False)
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=gate_text(ops.sha256(plan)))):
            with self.assertRaisesRegex(ops.OperationError, "approved saved plan"):
                ops.deploy(args, target)
        self.assertEqual(ops.load_receipt(output)["status"], "APPLIED")
        self.assertNotIn("workflow", ops.load_receipt(output))

    def test_already_closed_run_is_recovered_without_submitting_again(self):
        target = operator()
        args = self.bounded("bounded-1", target)
        self.approval_fixture(args, target, [], existing={
            "status": "SUCCEEDED", "output": json.dumps(pipeline_output("bounded-1")),
        })
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=pipeline_gate("bounded-1"))):
            ops.pipeline(args, target)
        self.assertFalse(any(call.args[1] == "start-execution"
                             for call in target.aws.call_args_list))
        self.assertEqual(ops.load_receipt(args.receipt)["status"], "SUCCEEDED")

    def test_resume_refuses_closed_execution_with_another_immutable_version(self):
        target = operator()
        args = self.bounded("bounded-1", target)
        args.resume = True
        self.approval_fixture(args, target, [{"status": "SUCCEEDED",
            "stateMachineVersionArn": MACHINE + ":99"}])
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=pipeline_gate("bounded-1"))):
            with self.assertRaisesRegex(ops.OperationError, "execution identity"):
                ops.pipeline(args, target)
        self.assertFalse(any(call.args[1] == "start-execution"
                             for call in target.aws.call_args_list))

    def test_nat_off_allows_only_exact_egress_removals(self):
        removals = [
            change("aws_nat_gateway", ["delete"]) | {"address": "aws_nat_gateway.private_egress[0]"},
            change("aws_eip", ["delete"]) | {"address": "aws_eip.nat[0]"},
            change("aws_route", ["delete"]) | {"address": 'aws_route.app_egress["us-east-2a"]'},
        ]
        document = {"resource_changes": removals, "variables": {
            "enable_private_egress": {"value": False},
            "enable_public_ingress": {"value": False},
            "pipeline_accepts_new_runs": {"value": False},
            "course_cleanup_enabled": {"value": False},
            "bounded_pipeline": {"value": {"mode": "hadoop-j09"}},
        }}
        target = operator()
        target.tf.return_value = json.dumps(document)
        summary, active = ops.inspect_plan(target, "candidate.tfplan", "nat-off", None)
        self.assertEqual(summary["actions"]["delete"], 3)
        self.assertEqual(active, {})
        for extra in (change("aws_s3_bucket", ["delete"]),
                      change("aws_sfn_state_machine", ["update"])):
            target.tf.return_value = json.dumps(document | {"resource_changes": removals + [extra]})
            with self.assertRaisesRegex(ops.OperationError, "NAT-off"):
                ops.inspect_plan(target, "candidate.tfplan", "nat-off", None)

    def nat_fixtures(self):
        run = "bounded-1"
        execution_arn = MACHINE.replace(":stateMachine:", ":execution:") + ":" + run
        payload = json.dumps({"runId": run}, separators=(",", ":"))
        receipt = {"account": ACCOUNT, "environment": "course", "region": "us-east-2",
                   "commit": COMMIT, "stateMachineArn": MACHINE, "stateMachineVersionArn": VERSION,
                   "executionArn": execution_arn, "runId": run, "status": "FAILED",
                   "stoppedAt": "2026-11-24T12:03:00Z",
                   "awsStatus": "FAILED", "definitionSha256": hashlib.sha256(DEFINITION.encode()).hexdigest(),
                   "approval": {"planSha256": "a" * 64, "deploymentReceiptSha256": "b" * 64},
                   "clusterReconciliation": {"clusterName": "scholarchain-course-bounded-1",
                                             "workflowTag": "scholarchain-course",
                                             "releaseLabel": "emr-7.14.0"}}
        execution = {"executionArn": execution_arn, "stateMachineArn": MACHINE,
                     "stateMachineVersionArn": VERSION, "name": run, "input": payload,
                     "status": "FAILED", "stopDate": "2026-11-24T12:03:00Z"}
        version = {"stateMachineArn": VERSION, "roleArn": ROLE, "status": "ACTIVE",
                   "type": "STANDARD", "definition": DEFINITION}
        start = {"id": 1, "type": "ExecutionStarted", "previousEventId": 0,
                 "executionStartedEventDetails": {"input": payload}}
        precreate = {"events": [
            start, {"id": 2, "type": "FailStateEntered", "previousEventId": 1,
                    "stateEnteredEventDetails": {"name": "InvalidInput"}},
            {"id": 3, "type": "ExecutionFailed", "previousEventId": 2},
        ]}
        created = {"events": [
            start, {"id": 2, "type": "TaskStateEntered", "previousEventId": 1,
                    "stateEnteredEventDetails": {"name": "CreateCluster"}},
            {"id": 3, "type": "TaskSucceeded", "previousEventId": 2},
            {"id": 4, "type": "TaskStateExited", "previousEventId": 3,
             "stateExitedEventDetails": {"name": "CreateCluster", "output": '{"ClusterId":"j-FIXTURE"}'}},
            {"id": 5, "type": "ExecutionFailed", "previousEventId": 4},
        ]}
        cluster = {"Cluster": {"Id": "j-FIXTURE", "Name": "scholarchain-course-bounded-1",
                               "ReleaseLabel": "emr-7.14.0",
                               "Tags": [{"Key": "ScholarChainWorkflow", "Value": "scholarchain-course"}],
                               "Status": {"State": "TERMINATED",
                                          "Timeline": {"EndDateTime": "2026-11-24T12:04:00Z"}}}}
        return receipt, version, execution, precreate, created, cluster

    def test_nat_off_requires_signed_exact_run_receipt(self):
        target = operator()
        plan = self.file("stop.tfplan", "NAT-off plan")
        backend = self.file("stop-backend.hcl", "approved backend")
        run, _, _, _, _, _ = self.nat_fixtures()
        run_file = self.file("run.json", json.dumps(run))
        args = SimpleNamespace(plan=plan, backend_config=backend, drain_receipt=run_file,
                               human_gate=GATE)
        ops.sidecar(plan).write_text(json.dumps({
            "account": ACCOUNT, "region": "us-east-2", "environment": "course",
            "commit": COMMIT, "planSha256": ops.sha256(plan), "backendSha256": ops.sha256(backend),
            "operation": "nat-off", "estimatedCostUsd": "0.25",
        }))
        gate = gate_text(ops.sha256(plan)) + "APPROVED-OPERATION: nat-off\n"
        signed = gate + (f"APPROVED-DRAIN-RECEIPT-SHA256: {ops.sha256(run_file)}\n"
                         f"APPROVED-RUN-ID: {run['runId']}\n"
                         f"APPROVED-STATE-MACHINE-VERSION-ARN: {VERSION}\n")
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=gate)):
            with self.assertRaisesRegex(ops.OperationError, "APPROVED-DRAIN-RECEIPT-SHA256"):
                ops.candidate(args, target, {"nat-off"})
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=signed)):
            _, _, verified = ops.candidate(args, target, {"nat-off"})
            self.assertEqual(verified["drainRun"]["executionArn"], run["executionArn"])
            run_file.write_text(json.dumps(run | {"runId": "different"}))
            with self.assertRaisesRegex(ops.OperationError, "SHA-256"):
                ops.candidate(args, target, {"nat-off"})
        target.aws.assert_not_called()

    def test_nat_off_drains_the_base_workflow_across_versions_and_emr_clusters(self):
        target = operator()
        target.output.return_value = MACHINE
        deny = {"Sid": "DenyHistoricalWorkflowClusterStarts", "Effect": "Deny",
                "Action": "elasticmapreduce:RunJobFlow", "Resource": "*"}
        disabled = {"stateMachineArn": MACHINE, "roleArn": ROLE, "status": "ACTIVE",
                    "revisionId": "disable-revision",
                    "type": "STANDARD", "definition": json.dumps({
                        "StartAt": "PipelineDisabled",
                        "States": {"PipelineDisabled": {"Type": "Fail"}},
                    })}
        simulation = {"IsTruncated": False, "EvaluationResults": [{
            "EvalActionName": "elasticmapreduce:RunJobFlow", "EvalResourceName": "*",
            "EvalDecision": "explicitDeny",
        }]}
        fence = [disabled, {"PolicyDocument": {"Statement": [deny]}}, simulation]
        idle = fence + [{"executions": []}, {"Clusters": []}]
        run, version, execution, early, created, cluster = self.nat_fixtures()
        target.aws.side_effect = [version, execution, created, cluster] + idle
        proof = ops.verify_nat_drain(target, run)
        self.assertEqual(proof["stateMachineArn"], MACHINE)
        self.assertEqual(proof["run"]["clusterId"], "j-FIXTURE")
        target.aws.assert_any_call(
            "stepfunctions", "list-executions", "--state-machine-arn", MACHINE,
            "--status-filter", "RUNNING", "--no-paginate",
        )
        for executions, clusters in (
            ([{"stateMachineVersionArn": MACHINE + ":1", "status": "RUNNING"}], []),
            ([], [{"Name": "scholarchain-course-bounded-1", "Id": "j-STILL-BILLING"}]),
        ):
            target.aws.side_effect = ([version, execution, created, cluster] +
                                      fence + [{"executions": executions}, {"Clusters": clusters}])
            with self.assertRaisesRegex(ops.OperationError, "drain"):
                ops.verify_nat_drain(target, run)
        for responses, expected_status, expected_error in (
            ([version, execution, {"events": created["events"][:2] + [{
                "id": 3, "type": "ExecutionFailed", "previousEventId": 2,
            }]}] + idle * 2, "DRAIN_UNKNOWN", "ambiguous"),
            ([version, ops.AwsCommandError("ExecutionDoesNotExist")], "DRAIN_UNKNOWN", "history"),
            ([version, execution | {"status": "RUNNING"}], "DRAIN_RETRY", "RUNNING"),
            ([version, execution | {"stopDate": "2026-11-25T12:03:00Z"}] + idle * 2,
             "DRAIN_UNKNOWN", "stop time"),
            ([version, execution, created, {"Cluster": cluster["Cluster"] | {"Id": "j-OTHER"}}],
             "DRAIN_UNKNOWN", "matching"),
            ([version, execution, early] + fence + [{"executions": []},
             {"Clusters": [], "Marker": "incomplete"}], "DRAIN_UNKNOWN", "inventory"),
        ):
            target.aws.side_effect = responses
            with self.assertRaisesRegex(ops.OperationError, expected_error) as caught:
                ops.verify_nat_drain(target, run)
            self.assertEqual(caught.exception.status, expected_status)
        target.aws.side_effect = [version, execution, early] + idle
        proof = ops.verify_nat_drain(target, run)
        self.assertEqual(proof["run"]["noClusterState"], "InvalidInput")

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
                               base_url=None, question=None)
        with (patch.object(ops, "candidate", return_value=(path, backend, receipt)),
              patch.object(ops, "ca_bundle", return_value="/fixture/ca-bundle"),
              patch.object(ops, "datetime", wraps=datetime) as clock):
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
        # P14-T2: the checks live in query_checks, run after the load by smoke-test.sh --query
        # (test_release_window_smoke covers its gate, receipts and origin).
        identity = f"{COMMIT}:{'3' * 64}:https://runtime.invalid"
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
        with patch.object(ops, "command", side_effect=[
            json.dumps(body) + f"\n{status}" for body, status in responses * 2
        ]) as command:
            results = []
            for _ in range(2):
                ops.smoke_health("https://runtime.invalid")
                results.append(ops.query_checks("https://runtime.invalid", "test-token", "Who worked with Ada?",
                                                identity))
            result = results[0]
            self.assertEqual(results[1], result)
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
        start = next(call.args for call in target.aws.call_args_list
                     if call.args[1] == "start-execution")
        self.assertEqual(json.loads(start[start.index("--input") + 1]), {"runId": "bounded-1"})
        receipt = ops.load_receipt(args.receipt)
        self.assertEqual(receipt["approval"]["approvedLimitUsd"], "0.50")
        self.assertEqual((receipt["status"], receipt["awsStatus"]), ("SUCCEEDED", "SUCCEEDED"))
        self.assertEqual(receipt["output"], pipeline_output("bounded-1"))
        self.assertEqual(receipt["missingPointers"], ["datasetSnapshot"])

    def test_wrong_pipeline_target_fails_without_submission(self):
        target = operator()
        args = self.bounded("bounded-1", target)
        target.output.side_effect = None
        target.output.return_value = MACHINE + "-wrong"
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=pipeline_gate("bounded-1"))):
            with self.assertRaisesRegex(ops.OperationError, "ARN mismatch"):
                ops.pipeline(args, target)
        target.aws.assert_not_called()

    def graph_pipeline(self, run_id, target, *, state="TERMINATED", mode="hadoop-j09",
                       time_wire=False):
        name = MACHINE.split(":")[-1]
        prefix = f"s3://fixture-curated/pipeline-work/{run_id}/hadoop/"
        report = {
            "runId": run_id, "clusterId": "j-FIXTURE", "mode": mode,
            "logUri": "s3://fixture-logs/emr/j-FIXTURE/", "evidencePrefix": prefix,
            "manifestS3Uri": prefix + "j09/_run-manifest.json",
            "publicationSealS3Uri": prefix + "_PUBLICATION_SUCCESS",
            "datasetSnapshot": "sample", "codeVersion": COMMIT, "releaseLabel": "emr-7.14.0",
        }
        args = self.bounded(run_id, target, json.dumps(report))
        target.output.side_effect = {
            "pipeline_state_machine_arn": MACHINE, "pipeline_run_binding": json.dumps(GRAPH_BINDING),
        }.__getitem__
        terminal = {"Cluster": {
            "Id": "j-FIXTURE", "Name": f"{name}-{run_id}", "ReleaseLabel": "emr-7.14.0",
            "Applications": [{"Name": "Hadoop"}],
            "Status": {"State": state, "Timeline": {"EndDateTime": (
                datetime(2026, 11, 24, 12, tzinfo=timezone.utc).timestamp() if time_wire else
                "2026-11-24T12:00:00Z"
            )}},
            "Tags": [{"Key": "ScholarChainWorkflow", "Value": name}],
        }}
        execution = MACHINE.replace(":stateMachine:", ":execution:") + ":" + run_id
        self.approval_fixture(args, target, [
            {"executionArn": execution}, {"status": "SUCCEEDED", "output": json.dumps(report)},
            terminal,
        ], binding=GRAPH_BINDING)
        readback = {
            key: report[key] for key in (
                "runId", "mode", "evidencePrefix", "manifestS3Uri", "publicationSealS3Uri",
                "datasetSnapshot", "codeVersion",
            )
        }
        readback.update(
            schemaVersion=1, acceptedRecords=264, rejectedRecords=0, pairRecords=107,
            j09S3Uri=prefix + "j09/", inputInventoryS3Uri=prefix + "j09/_input-inventory.json",
            publicationIndexS3Uri=prefix + "_publication-index.json",
            j09ManifestSha256="a" * 64, inputInventorySha256="b" * 64,
            publicationIndexSha256="c" * 64,
            stageRunIds=[f"run:{n:032x}" for n in range(1, 5)],
        )
        return args, readback

    def test_graph_pipeline_requires_termination_and_independent_j09_readback(self):
        target = operator()
        args, readback = self.graph_pipeline("bounded-1", target)
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=pipeline_gate("bounded-1", binding=GRAPH_BINDING)),
              patch.object(ops, "command", return_value=json.dumps(readback)) as command):
            ops.pipeline(args, target)
        receipt = ops.load_receipt(args.receipt)
        self.assertEqual(receipt["status"], "SUCCEEDED")
        self.assertEqual(receipt["clusterTermination"]["state"], "TERMINATED")
        self.assertEqual(receipt["hadoopReadback"], readback)
        target.aws.assert_called_with("emr", "describe-cluster", "--cluster-id", "j-FIXTURE")
        checked = command.call_args.args[0]
        self.assertIn("verify", checked)
        self.assertIn("fixture-curated", checked)
        self.assertIn(ACCOUNT, checked)

    def test_larger_hadoop_readback_signs_input_bounds_and_exposes_accepted_records(self):
        run_id = "bounded-large"
        prefix = f"s3://fixture-curated/pipeline-work/{run_id}/hadoop/"
        larger = "ab" * 32
        binding = GRAPH_BINDING | {
            "sourceSha256": larger, "minAcceptedWorks": 100000,
            "maxInputBytes": 1 << 30, "maxInputObjects": 4096, "executionSeconds": 7200,
        }
        self.assertEqual(ops.pipeline_binding(binding, COMMIT), binding)
        report = {
            "runId": run_id, "clusterId": "j-FIXTURE", "mode": "hadoop-j09",
            "evidencePrefix": prefix, "manifestS3Uri": prefix + "j09/_run-manifest.json",
            "publicationSealS3Uri": prefix + "_PUBLICATION_SUCCESS",
            "datasetSnapshot": "sample", "codeVersion": COMMIT, "releaseLabel": "emr-7.14.0",
            "logUri": "s3://fixture-logs/emr/j-FIXTURE/",
        }
        readback = {key: report[key] for key in (
            "runId", "mode", "evidencePrefix", "manifestS3Uri", "publicationSealS3Uri",
            "datasetSnapshot", "codeVersion")} | {
            "schemaVersion": 1, "sourceSha256": larger, "acceptedRecords": 2640000,
            "rejectedRecords": 0, "pairRecords": 1070000, "hadoopAcceptedRecords": 100100,
            "hadoopInputRecords": 100123,
            "j09S3Uri": prefix + "j09/", "inputInventoryS3Uri": prefix + "j09/_input-inventory.json",
            "publicationIndexS3Uri": prefix + "_publication-index.json",
            "j09ManifestSha256": "a" * 64, "inputInventorySha256": "b" * 64,
            "publicationIndexSha256": "c" * 64,
            "stageRunIds": [f"run:{n:032x}" for n in range(1, 5)],
        }
        for changed, accepted in ((None, True), ({"hadoopAcceptedRecords": 99999}, False),
                                  ({"sourceSha256": ops.HADOOP_SOURCE_SHA}, False),
                                  ({"acceptedRecords": 0}, False)):
            evidence = {"output": report, "stateMachineArn": MACHINE}
            with (patch.object(ops, "verify_pipeline_cluster"),
                  patch.object(ops, "command", return_value=json.dumps(readback | (changed or {})))
                  as command):
                if accepted:
                    ops.verify_hadoop_execution(operator(), binding, evidence, ops.time.monotonic() + 60)
                    self.assertEqual(evidence["hadoopReadback"]["hadoopAcceptedRecords"], 100100)
                else:
                    with self.assertRaisesRegex(ops.OperationError, "readback differs"):
                        ops.verify_hadoop_execution(operator(), binding, evidence,
                                                    ops.time.monotonic() + 60)
            flags = command.call_args.args[0]
            self.assertEqual(flags[flags.index("--source-sha256") + 1], larger)
            self.assertEqual(flags[flags.index("--min-accepted-works") + 1], "100000")
            self.assertEqual(flags[flags.index("--max-bytes") + 1], str(1 << 30))
            self.assertEqual(flags[flags.index("--max-objects") + 1], "4096")

    def test_the_operator_wait_covers_the_signed_run_window_and_no_more(self):
        sample = ops.pipeline_binding(GRAPH_BINDING, COMMIT)
        self.assertEqual(ops.pipeline_wait_limit(sample), 3900)
        self.assertEqual(ops.pipeline_wait_limit(None), 1800)
        signed = SPARK_BINDING | {"maxInputBytes": 1 << 30, "maxInputObjects": 4096,
                                  "executionSeconds": 14400}
        self.assertEqual(ops.pipeline_wait_limit(ops.pipeline_binding(signed, COMMIT)), 14880)
        burst = ops.pipeline_binding(signed | {"executionSeconds": 18000}, COMMIT)
        self.assertEqual(ops.pipeline_wait_limit(burst), 18480)
        for bad in (59, 18001, 14400.5, "14400"):
            with self.subTest(bad=bad), self.assertRaises(ops.OperationError):
                ops.pipeline_binding(signed | {"executionSeconds": bad}, COMMIT)
        # The window is its own optional field; an older binding without it keeps 3900.
        alone = GRAPH_BINDING | {"executionSeconds": 7200}
        self.assertEqual(ops.pipeline_wait_limit(ops.pipeline_binding(alone, COMMIT)), 7680)

    def test_an_unsigned_run_still_cannot_wait_longer_than_the_sample_window(self):
        target = operator()
        args, _ = self.graph_pipeline("bounded-wait", target)
        args.wait_seconds = 3901
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=pipeline_gate("bounded-wait", binding=GRAPH_BINDING))):
            with self.assertRaisesRegex(ops.OperationError, "permits at most 3900"):
                ops.pipeline(args, target)

    def test_signed_bounds_in_a_pipeline_binding_are_all_or_none_and_capped(self):
        signed = {"maxInputBytes": 1 << 30, "maxInputObjects": 4096}
        self.assertEqual(ops.pipeline_binding(SPARK_BINDING | signed, COMMIT), SPARK_BINDING | signed)
        for changed in ({"maxInputBytes": 1 << 30}, signed | {"maxInputBytes": (2 << 30) + 1},
                        signed | {"maxInputObjects": 0}, signed | {"maxInputObjects": 8193},
                        signed | {"maxInputBytes": "1"}, signed | {"sourceSha256": "a" * 64}):
            with self.subTest(changed=changed), self.assertRaises(ops.OperationError):
                ops.pipeline_binding(SPARK_BINDING | changed, COMMIT)
        partial = GRAPH_BINDING | signed | {"sourceSha256": "a" * 64}
        with self.assertRaises(ops.OperationError):
            ops.pipeline_binding(partial, COMMIT)

    def test_only_a_spark_binding_may_sign_a_whole_vector_document_cap(self):
        # P15-T14: the signed cap is optional and independent of the handoff bounds.
        for cap in (1, 11000, 50000):
            with self.subTest(cap=cap):
                capped = SPARK_BINDING | {"maxVectorDocuments": cap}
                self.assertEqual(ops.pipeline_binding(capped, COMMIT), capped)
        signed = {"maxInputBytes": 1 << 30, "maxInputObjects": 4096, "maxVectorDocuments": 11000}
        self.assertEqual(ops.pipeline_binding(SPARK_BINDING | signed, COMMIT), SPARK_BINDING | signed)
        for bad in (0, 50001, "11000", 11000.0, True, None):
            with self.subTest(bad=bad), self.assertRaises(ops.OperationError):
                ops.pipeline_binding(SPARK_BINDING | {"maxVectorDocuments": bad}, COMMIT)
        with self.assertRaises(ops.OperationError):
            ops.pipeline_binding(GRAPH_BINDING | {"maxVectorDocuments": 11000}, COMMIT)

    def test_spark_pipeline_binding_requires_pinned_hadoop_digests(self):
        self.assertEqual(ops.pipeline_binding(SPARK_BINDING, COMMIT), SPARK_BINDING)
        for changed in ({"hadoopRunId": "../other"}, {"startYear": 1989.5},
                        {"j09ManifestSha256": "bad"}, {"endYear": 1988}):
            with self.subTest(changed=changed), self.assertRaises(ops.OperationError):
                ops.pipeline_binding(SPARK_BINDING | changed, COMMIT)

    def test_replacing_active_emr_data_grants_requires_live_admission_fence(self):
        target = operator()
        prior_policy = {
            **change("aws_iam_role_policy", ["update"], before={"role": "pipeline"}),
            "address": "aws_iam_role_policy.pipeline_emr[0]",
        }
        narrowed = {
            **change("aws_iam_policy", ["update"], before={"policy": "Hadoop grants"},
                     after={"policy": "Spark grants"}),
            "address": "aws_iam_policy.data_emr",
        }
        plan = {
            "resource_changes": [prior_policy, narrowed],
            "variables": {"pipeline_accepts_new_runs": {"value": False}},
        }
        target.tf.return_value = json.dumps(plan | {"variables": {}})
        with self.assertRaisesRegex(ops.OperationError, "keep pipeline starts disabled"):
            ops.inspect_plan(target, self.root / "plan", "foundation", None)
        target.tf.reset_mock()
        target.tf.return_value = json.dumps(plan)
        summary, _ = ops.inspect_plan(target, self.root / "plan", "foundation", None)
        self.assertIs(summary.get("emrDataFence"), True)
        target.tf.return_value = json.dumps({"resource_changes": [narrowed]})
        summary, _ = ops.inspect_plan(target, self.root / "plan", "foundation", None)
        self.assertNotIn("emrDataFence", summary)

        path = self.file("saved.tfplan", "mode transition")
        backend = self.file("backend.hcl", "backend fixture")
        summary = ops.change_summary(plan, "foundation") | {"emrDataFence": True}
        receipt = {
            "account": ACCOUNT, "region": ops.REGION, "environment": "course", "commit": COMMIT,
            "operation": "foundation", "planSha256": ops.sha256(path),
            "backendSha256": ops.sha256(backend), "estimatedCostUsd": "0.25",
            "runtimeRevision": None, "imageDigest": None, "activeServices": {}, "summary": summary,
        }
        ops.sidecar(path).write_text(json.dumps(receipt), encoding="utf-8")
        disabled = {
            "stateMachineArn": MACHINE, "roleArn": ROLE, "status": "ACTIVE",
            "revisionId": "disable-revision", "type": "STANDARD",
            "definition": json.dumps({"StartAt": "PipelineDisabled",
                                      "States": {"PipelineDisabled": {"Type": "Fail"}}}),
        }
        denial = {"Sid": "DenyHistoricalWorkflowClusterStarts", "Effect": "Deny",
                  "Action": "elasticmapreduce:RunJobFlow", "Resource": "*"}
        simulation = {"IsTruncated": False, "EvaluationResults": [{
            "EvalActionName": denial["Action"], "EvalResourceName": "*", "EvalDecision": "explicitDeny",
        }]}
        fence = [disabled, {"PolicyDocument": {"Statement": [denial]}}, simulation]
        for label, inventory, block in (
            ("workflow", [{"executions": [{"stateMachineVersionArn": MACHINE + ":1"}]}],
             "execution is still running"),
            ("cluster", [{"executions": []}, {"Clusters": [{"Name": MACHINE.split(":")[-1] + "-old"}]}],
             "cluster is still active"),
            ("drained", [{"executions": []}, {"Clusters": []}], ""),
        ):
            with self.subTest(label=label):
                target = operator()
                target.tf.side_effect = [json.dumps(plan), ""]
                target.aws.side_effect = fence + inventory
                target.output.side_effect = [MACHINE, "course", ops.REGION]
                output = self.root / f"{label}.json"
                args = SimpleNamespace(plan=path, backend_config=backend, human_gate=GATE,
                                       rollback=False, receipt=output)
                with (patch.object(ops, "clean_commit", return_value=COMMIT),
                      patch.object(ops, "git", return_value=gate_text(receipt["planSha256"]))):
                    if block:
                        with self.assertRaisesRegex(ops.NatDrainError, block):
                            ops.deploy(args, target)
                        self.assertEqual(target.tf.call_count, 1)
                        self.assertEqual(ops.load_receipt(output)["status"], "DRAIN_RETRY")
                    else:
                        ops.deploy(args, target)
                        self.assertEqual(target.tf.call_args_list[1].args[0], "apply")
                        self.assertEqual(ops.load_receipt(output)["emrDataFence"]["revisionId"],
                                         "disable-revision")

    def test_spark_readback_requires_verified_graph_files_after_termination(self):
        target = operator()
        run_id, graph_run, cluster_id = "bounded-spark", "f" * 32, "j-FIXTURE"
        root = f"s3://fixture-graph/pipeline-work/{run_id}/spark"
        prefix = f"{root}/run_id={graph_run}/window=1989-2026/"
        report = {
            "runId": run_id, "clusterId": cluster_id, "mode": "spark-j09",
            "releaseLabel": "emr-spark-8.2.0", "datasetSnapshot": "sample",
            "codeVersion": COMMIT, "evidencePrefix": prefix,
            "manifestS3Uri": prefix + "_run-manifest.json",
            "publicationSealS3Uri": prefix + "_SUCCESS",
            "logUri": f"s3://fixture-logs/emr/{cluster_id}/",
        }
        evidence = {"output": report, "stateMachineArn": MACHINE}
        cluster = {"Cluster": {
            "Id": cluster_id, "Name": f"scholarchain-course-{run_id}",
            "ReleaseLabel": report["releaseLabel"], "Applications": [{"Name": "Spark"}],
            "Tags": [{"Key": "ScholarChainWorkflow", "Value": "scholarchain-course"}],
            "Status": {"State": "TERMINATED", "Timeline": {"EndDateTime": "2026-11-24T12:00:00Z"}},
        }}
        params = {
            "publishRoot": root, "j09ManifestSha256": "a" * 64,
            "inputInventory": "s3://fixture-curated/pipeline-work/prior-hadoop/hadoop/j09/"
                              "_input-inventory.json",
            "inputInventorySha256": "b" * 64, "sparkVersion": "4.1.3-amzn-0",
            "scalaVersion": "2.13.17", "windowStartYear": "1989", "windowEndYear": "2026",
            "exportFormatVersion": "4", "bucket": "fixture-graph",
        }
        vertex_file = "replay/neptune/vertices-part-00000.csv"
        edge_file = "replay/neptune/edges-part-00000.csv"
        metric_file = "replay/runtime-metrics/part-00000"
        objects = {
            "_run-manifest.json": json.dumps({
                "recordType": "RunManifest", "schemaVersion": 1,
                "runId": f"run:{graph_run}", "codeVersion": COMMIT, "parameters": params,
                "inputSnapshotIds": ["snapshot:dblp:sample"],
                "inputRunIds": [SPARK_BINDING["hadoopJ09RunId"]],
            }).encode(),
            "_counters.json": b'{"integrity-violations":0,"runtime-metrics":2,"nodes":2,"edges":1,'
                              b'"coauthor-edges":1,"researcher-metrics":2,"load-manifests":2}',
            vertex_file: b"", edge_file: b"", "replay/neptune-files.ndjson": b"",
            metric_file: b"{}\n" * 2, "_load-manifests.ndjson": b"",
        }
        def seal():
            index = b"".join(
                (json.dumps({"path": name, "sha256": hashlib.sha256(content).hexdigest()})
                 + "\n").encode()
                for name, content in objects.items()
                if name not in {"_publication-index.ndjson", "_SUCCESS"}
            )
            objects["_publication-index.ndjson"] = index
            objects["_SUCCESS"] = f"sha256:{hashlib.sha256(index).hexdigest()}\n".encode()

        seal()

        def aws(service, operation, *flags, **options):
            if service == "emr":
                return cluster
            key = flags[flags.index("--key") + 1]
            relative = prefix.split("/", 3)[-1]
            self.assertTrue(key.startswith(relative))
            content = objects[key.removeprefix(relative)]
            etag = '"' + hashlib.md5(content).hexdigest() + '"'
            if operation == "get-object":
                self.assertIn(etag, flags)
                Path(flags[-1]).write_bytes(content)
            return {"ContentLength": len(content), "ETag": etag}

        target.aws.side_effect = aws
        with self.assertRaisesRegex(ops.OperationError, "Spark load manifest|Spark graph"):
            ops.verify_spark_execution(target, SPARK_BINDING, evidence, ops.time.monotonic() + 30)

        run = f"run:{graph_run}"
        first, second = [f"researcher:sc1:{value:032x}" for value in (1, 2)]
        coauthor = "coauthor:" + "2" * 32
        edge = "edge:" + "3" * 32
        work = "work:dblp:conf/fixture"
        prov = ("policyVersion", "promptVersion", "runId", "snapshotId",
                "sourceRecordIds", "sourceType")

        def csv_bytes(header, rows):
            content = ops.StringIO()
            writer = ops.csv.writer(content)
            writer.writerow(header)
            writer.writerows(rows)
            return content.getvalue().encode()

        def vertices(*rows):
            fields = (*prov, "displayName", "identityStatus", "year", "graphRunId")
            return csv_bytes(
                ("~id", "~label", *(key + ":String(single)" for key in fields)),
                [(node, label, "temporal-coauthorship-v1", "", run, "", '["source-fixture"]',
                  "SCHOLARCHAIN", name, "", "", run) for node, label, name in rows],
            )

        def edge_contents(endpoint=second, weight="1.5", publications="1"):
            return csv_bytes(
                ("~id", "~label", "~from", "~to", *(key + ":String" for key in prov),
                 "coauthorEdgeId:String", "firstCollaborationYear:Int", "influenceWeight:String",
                 "jointPublicationCount:Long", "lastCollaborationYear:Int", "matchConfidence:String",
                 "mentionId:String", "position:String", "windowEndYear:Int", "windowStartYear:Int"),
                [(edge, "COAUTHORED_WITH", first, endpoint, "temporal-coauthorship-v1", "", run, "",
                  json.dumps([coauthor]), "SCHOLARCHAIN", coauthor, 2024, weight, publications, 2024,
                  "", "", "", 2026, 1989)],
            )

        objects[vertex_file] = vertices((first, "Researcher", "Ada"), (second, "Researcher", "Grace"),
                                        (work, "Work", "A collaboration"))
        objects[edge_file] = edge_contents()
        counters = json.loads(objects["_counters.json"]) | {"nodes": 3}
        objects["_counters.json"] = json.dumps(counters).encode()

        def ndjson(rows):
            return "".join(json.dumps(row) + "\n" for row in rows).encode()

        def hash_content(name):
            return "sha256:" + hashlib.sha256(objects[name]).hexdigest()

        metrics = [{
            "recordType": "ResearcherMetrics", "schemaVersion": 1, "researcherId": researcher,
            "windowStartYear": 1989, "windowEndYear": 2026, "publicationCount": 1,
            "distinctCoauthorCount": 1, "totalCoauthorOccurrences": 1, "averageCoauthorsPerPaper": 1,
            "maximumCoauthorsOnOnePaper": 1, "maximumTeamWorkIds": [work], "weightedDegree": 1.5,
            "componentId": first, "componentSize": 2, "communityId": "community:fixture",
            "bridgeScore": 0.0, "coreness": 1, "provenance": {
                "runId": run, "policyVersion": "researcher-graph-analytics-v1",
                "sourceType": "SCHOLARCHAIN", "sourceRecordIds": [researcher, work],
                "snapshotId": None, "promptVersion": None,
            },
        } for researcher in (first, second)]
        objects[metric_file] = ndjson(metrics)
        neptune_index = "replay/neptune-files.ndjson"
        load = {"recordType": "LoadManifest", "schemaVersion": 1, "runId": run,
                "provenance": {"runId": run}}
        sources = [SPARK_BINDING["hadoopJ09RunId"]]

        def load_metrics(metric_count=2, graph_count=4):
            objects[neptune_index] = ndjson({"artifactUri": prefix + name,
                                             "contentHash": hash_content(name)}
                                            for name in (vertex_file, edge_file))
            neptune_load = load | {
                "destination": "NEPTUNE", "artifactUri": prefix + "replay/neptune/",
                "contentHash": hash_content(neptune_index), "recordCount": graph_count,
                "sourcePointers": [prefix + neptune_index, *sources],
            }
            metric_load = load | {"destination": "S3", "artifactUri": prefix + metric_file,
                                  "contentHash": hash_content(metric_file), "recordCount": metric_count,
                                  "sourcePointers": sources}
            objects["_load-manifests.ndjson"] = ndjson([metric_load, neptune_load])
            seal()

        load_metrics()
        requested = []
        real_verify = ops.verify_spark_publication

        def spy(read, prefix_uri, binding):
            return real_verify(lambda name, limit: (requested.append(limit), read(name, limit))[1],
                               prefix_uri, binding)

        with patch.object(ops, "verify_spark_publication", spy):
            ops.verify_spark_execution(target, SPARK_BINDING, evidence, ops.time.monotonic() + 30)
        # Without a signed bound the reader keeps the sample's 64 MiB budget, never 2 GiB.
        self.assertEqual(max(requested), 64 * 1024 * 1024)
        self.assertEqual(evidence["sparkReadback"]["coauthorEdges"], 1)
        self.assertEqual(evidence["sparkReadback"]["runtimeMetricShards"], 1)
        self.assertEqual(evidence["clusterTermination"]["state"], "TERMINATED")
        # Signed handoff bounds must appear in the manifest and cap the readback budget.
        signed = SPARK_BINDING | {"maxInputBytes": 1 << 30, "maxInputObjects": 4096}
        with self.assertRaisesRegex(ops.OperationError, "Spark manifest does not match"):
            ops.verify_spark_execution(target, signed, evidence, ops.time.monotonic() + 30)
        plain_manifest = objects["_run-manifest.json"]
        bounded = json.loads(plain_manifest)
        bounded["parameters"] |= {"maxInputBytes": str(1 << 30), "maxInputObjects": "4096"}
        objects["_run-manifest.json"] = json.dumps(bounded).encode()
        seal()
        ops.verify_spark_execution(target, signed, evidence, ops.time.monotonic() + 30)
        with self.assertRaisesRegex(ops.OperationError, "oversized|budget|exceeds|Spark"):
            ops.verify_spark_execution(target, signed | {"maxInputBytes": 50}, evidence,
                                       ops.time.monotonic() + 30)
        objects["_run-manifest.json"] = plain_manifest
        seal()
        # P15-T14: a signed vector cap must equal the manifest's maxVectorDocuments exactly.
        capped = SPARK_BINDING | {"maxVectorDocuments": 11000}
        with self.assertRaisesRegex(ops.OperationError, "Spark manifest does not match"):
            ops.verify_spark_execution(target, capped, evidence, ops.time.monotonic() + 30)
        for recorded in ("1100", "11001", "011000"):
            recorded_manifest = json.loads(plain_manifest)
            recorded_manifest["parameters"]["maxVectorDocuments"] = recorded
            objects["_run-manifest.json"] = json.dumps(recorded_manifest).encode()
            seal()
            with self.subTest(recorded=recorded), self.assertRaisesRegex(
                ops.OperationError, "Spark manifest does not match",
            ):
                ops.verify_spark_execution(target, capped, evidence, ops.time.monotonic() + 30)
        recorded_manifest["parameters"]["maxVectorDocuments"] = "11000"
        objects["_run-manifest.json"] = json.dumps(recorded_manifest).encode()
        seal()
        ops.verify_spark_execution(target, capped, evidence, ops.time.monotonic() + 30)
        # Without a signed cap the readback stays as before and ignores the manifest field.
        ops.verify_spark_execution(target, SPARK_BINDING, evidence, ops.time.monotonic() + 30)
        objects["_run-manifest.json"] = plain_manifest
        seal()
        original = objects[edge_file]
        objects[edge_file] = b"changed content"
        with self.assertRaisesRegex(ops.OperationError, "Spark publication checksum mismatch"):
            ops.verify_spark_execution(target, SPARK_BINDING, evidence, ops.time.monotonic() + 30)
        objects[edge_file] = original
        objects[metric_file] = objects[metric_file].splitlines(keepends=True)[0]
        load_metrics()
        with self.assertRaisesRegex(ops.OperationError, "Spark runtime metric shard count differs"):
            ops.verify_spark_execution(target, SPARK_BINDING, evidence, ops.time.monotonic() + 30)

        for corrupt_metrics in ({"weightedDegree": float("nan")}, {"distinctCoauthorCount": 0},
                                {"maximumTeamWorkIds": ["work:dblp:missing"]},
                                {"maximumTeamWorkIds": []}, {"maximumTeamWorkIds": [work, work]},
                                {"provenance": metrics[0]["provenance"]
                                 | {"sourceRecordIds": [first]}},
                                {"publicationCount": 2**63}):
            objects[metric_file] = ndjson([metrics[0] | corrupt_metrics, metrics[1]])
            load_metrics()
            with self.subTest(metric=corrupt_metrics), self.assertRaisesRegex(
                    ops.OperationError, "Spark runtime metric"):
                ops.verify_spark_execution(target, SPARK_BINDING, evidence, ops.time.monotonic() + 30)
        missing = metrics[0].copy()
        del missing["totalCoauthorOccurrences"]
        objects[metric_file] = ndjson([missing, metrics[1]])
        load_metrics()
        with self.assertRaisesRegex(ops.OperationError, "Spark runtime metric"):
            ops.verify_spark_execution(target, SPARK_BINDING, evidence, ops.time.monotonic() + 30)
        objects[metric_file] = ndjson(metrics)
        for bad_edge in (edge_contents(endpoint=first), edge_contents(weight="NaN"),
                         edge_contents(publications=""), edge_contents(publications=str(2**63))):
            objects[edge_file] = bad_edge
            load_metrics()
            with self.assertRaisesRegex(ops.OperationError, "Spark graph collaboration"):
                ops.verify_spark_execution(target, SPARK_BINDING, evidence, ops.time.monotonic() + 30)
        objects[edge_file] = edge_contents(publications=str(2**63 - 1))
        load_metrics()
        ops.verify_spark_execution(target, SPARK_BINDING, evidence, ops.time.monotonic() + 30)
        load_metrics(metric_count=2**63)
        with self.assertRaisesRegex(ops.OperationError, "invalid Spark load manifest identity"):
            ops.verify_spark_execution(target, SPARK_BINDING, evidence, ops.time.monotonic() + 30)

        objects["_counters.json"] = json.dumps(counters | {
            "nodes": 1, "runtime-metrics": 1, "researcher-metrics": 1,
        }).encode()
        objects[vertex_file] = vertices((first, "Researcher", "Ada"))
        objects[edge_file] = edge_contents(endpoint=first, weight="", publications="")
        objects[metric_file] = ndjson([{"recordType": "ResearcherMetrics", "schemaVersion": 1,
                                       "researcherId": first, "distinctCoauthorCount": 0}])
        load_metrics(metric_count=1, graph_count=2)
        with self.assertRaisesRegex(ops.OperationError, "Spark graph collaboration"):
            ops.verify_spark_execution(target, SPARK_BINDING, evidence, ops.time.monotonic() + 30)

    def test_graph_pipeline_refuses_mode_downgrade(self):
        target = operator()
        args, _ = self.graph_pipeline("bounded-1", target, mode="legacy")
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=pipeline_gate("bounded-1", binding=GRAPH_BINDING))):
            with self.assertRaisesRegex(ops.OperationError, "mode"):
                ops.pipeline(args, target)
        self.assertEqual(ops.load_receipt(args.receipt)["status"], "VALIDATION_FAILED")

    def test_graph_pipeline_refuses_unterminated_cluster(self):
        target = operator()
        args, readback = self.graph_pipeline("bounded-1", target, state="TERMINATING")
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=pipeline_gate("bounded-1", binding=GRAPH_BINDING)),
              patch.object(ops, "command", return_value=json.dumps(readback)) as command):
            with self.assertRaisesRegex(ops.OperationError, "termination"):
                ops.pipeline(args, target)
        command.assert_not_called()
        self.assertEqual(ops.load_receipt(args.receipt)["status"], "VALIDATION_FAILED")

    def test_graph_pipeline_records_corrupt_artifacts_as_validation_failure(self):
        target = operator()
        args, _ = self.graph_pipeline("bounded-1", target)
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=pipeline_gate("bounded-1", binding=GRAPH_BINDING)),
              patch.object(ops, "command", side_effect=ops.OperationError("SHA-256 mismatch"))):
            with self.assertRaisesRegex(ops.OperationError, "SHA-256"):
                ops.pipeline(args, target)
        receipt = ops.load_receipt(args.receipt)
        self.assertEqual(receipt["status"], "VALIDATION_FAILED")
        self.assertEqual(receipt["clusterTermination"]["state"], "TERMINATED")

    def test_graph_pipeline_rejects_incomplete_j09_handoff(self):
        target = operator()
        args, readback = self.graph_pipeline("bounded-1", target)
        for key in ("j09ManifestSha256", "j09S3Uri", "inputInventorySha256"):
            readback.pop(key, None)
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=pipeline_gate("bounded-1", binding=GRAPH_BINDING)),
              patch.object(ops, "command", return_value=json.dumps(readback))):
            with self.assertRaisesRegex(ops.OperationError, "handoff"):
                ops.pipeline(args, target)

    def test_graph_pipeline_accepts_a_wire_timestamp(self):
        target = operator()
        args, readback = self.graph_pipeline("bounded-1", target, time_wire=True)
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=pipeline_gate("bounded-1", binding=GRAPH_BINDING)),
              patch.object(ops, "command", return_value=json.dumps(readback))):
            ops.pipeline(args, target)
        self.assertEqual(ops.load_receipt(args.receipt)["clusterTermination"]["endedAt"],
                         "2026-11-24T12:00:00+00:00")

    def test_graph_timeout_keeps_reconciliation_evidence_without_mutating_cluster(self):
        target = operator()
        args, _ = self.graph_pipeline("bounded-1", target)
        args.wait_seconds = 60
        execution = MACHINE.replace(":stateMachine:", ":execution:") + ":bounded-1"
        self.approval_fixture(args, target, [
            {"executionArn": execution}, {"status": "RUNNING"},
        ], binding=GRAPH_BINDING)
        with (patch.object(ops, "clean_commit", return_value=COMMIT),
              patch.object(ops, "git", return_value=pipeline_gate("bounded-1", binding=GRAPH_BINDING)),
              patch.object(ops.time, "monotonic", side_effect=[0, 1, 61, 62]),
              patch.object(ops.time, "sleep")):
            with self.assertRaisesRegex(ops.OperationError, "polling deadline"):
                ops.pipeline(args, target)
        receipt = ops.load_receipt(args.receipt)
        self.assertEqual(receipt["status"], "POLL_TIMEOUT")
        self.assertEqual(receipt["executionArn"], execution)
        self.assertEqual(receipt["clusterReconciliation"]["clusterName"],
                         "scholarchain-course-bounded-1")
        self.assertEqual([call.args[:2] for call in target.aws.call_args_list
                          if call.args[1] != "describe-state-machine"],
                         [("stepfunctions", "describe-execution"), ("stepfunctions", "start-execution"),
                          ("stepfunctions", "describe-execution")])

    def test_graph_terminal_failures_preserve_execution_and_expected_cluster(self):
        for status in ("FAILED", "ABORTED", "TIMED_OUT"):
            with self.subTest(status=status):
                target = operator()
                run_id = "bounded-" + status.lower().replace("_", "-")
                args, _ = self.graph_pipeline(run_id, target)
                args.wait_seconds = 3300
                execution = MACHINE.replace(":stateMachine:", ":execution:") + ":" + run_id
                self.approval_fixture(args, target, [
                    {"executionArn": execution},
                    {"status": status, "error": "ClusterTerminationUnconfirmed"},
                ], binding=GRAPH_BINDING)
                with (patch.object(ops, "clean_commit", return_value=COMMIT),
                      patch.object(ops, "git", return_value=pipeline_gate(run_id, binding=GRAPH_BINDING))):
                    with self.assertRaisesRegex(ops.OperationError, status):
                        ops.pipeline(args, target)
                receipt = ops.load_receipt(args.receipt)
                self.assertEqual(receipt["status"], status)
                self.assertEqual(receipt["workflowError"], "ClusterTerminationUnconfirmed")
                self.assertEqual(receipt["clusterReconciliation"]["workflowTag"],
                                 "scholarchain-course")
                self.assertEqual(target.aws.call_count, 5)



class SparkIndexBoundTests(unittest.TestCase):
    """P15-T45: the sealed Spark publication index of the 100k export (p15-spark-100k-2) is
    34,365,456 bytes and 220,290 rows; the operator readback bounds it at 64 MiB and 400,000."""

    @staticmethod
    def publication(rows):
        index = "".join(json.dumps({"path": f"replay/vector-jobs/part-{n:06d}",
                                    "sha256": f"{n:064x}"}) + "\n" for n in range(rows)).encode()
        seal = f"sha256:{hashlib.sha256(index).hexdigest()}\n".encode()
        requested = {}

        def read(name, limit):
            requested[name] = limit
            content = {"_publication-index.ndjson": index, "_SUCCESS": seal}[name]
            if len(content) > limit:
                raise ops.OperationError(f"oversized or incomplete Spark object {name}")
            return content

        return read, requested

    def test_the_bounds_cover_the_measured_100k_export(self):
        self.assertEqual(ops.SPARK_INDEX_MAX_BYTES, 64 * 1024 * 1024)
        self.assertEqual(ops.SPARK_INDEX_MAX_ROWS, 400_000)
        self.assertLessEqual(34_365_456, ops.SPARK_INDEX_MAX_BYTES)
        self.assertLessEqual(220_290, ops.SPARK_INDEX_MAX_ROWS)
        self.assertGreater(34_365_456, 4 * 1024 * 1024)

    def test_the_index_is_read_with_the_64_mib_bound(self):
        read, requested = self.publication(2)
        # Two valid rows pass the index stage; the run manifest is not indexed, so it stops there.
        with self.assertRaisesRegex(ops.OperationError, "does not index _run-manifest.json"):
            ops.verify_spark_publication(read, "s3://fixture-graph/p/", SPARK_BINDING)
        self.assertEqual(requested["_publication-index.ndjson"], ops.SPARK_INDEX_MAX_BYTES)

    def test_the_row_bound_admits_exactly_its_limit_and_refuses_one_more(self):
        with patch.object(ops, "SPARK_INDEX_MAX_ROWS", 3):
            read, _ = self.publication(3)
            with self.assertRaisesRegex(ops.OperationError, "does not index _run-manifest.json"):
                ops.verify_spark_publication(read, "s3://fixture-graph/p/", SPARK_BINDING)
            read, _ = self.publication(4)
            with self.assertRaisesRegex(ops.OperationError, "exceeds 3 objects"):
                ops.verify_spark_publication(read, "s3://fixture-graph/p/", SPARK_BINDING)

    def readback(self, cap, stated=None):
        """Drive verify_spark_execution's real S3 reader (head-object size check, then get-object)
        against a one-row sealed index whose head-object size is `stated` (default: its length)."""
        target = operator()
        run_id, graph_run, cluster_id = "bounded-spark", "f" * 32, "j-FIXTURE"
        prefix = f"s3://fixture-graph/pipeline-work/{run_id}/spark/run_id={graph_run}/window=1989-2026/"
        report = {
            "runId": run_id, "clusterId": cluster_id, "mode": "spark-j09",
            "releaseLabel": "emr-spark-8.2.0", "datasetSnapshot": "sample",
            "codeVersion": COMMIT, "evidencePrefix": prefix,
            "manifestS3Uri": prefix + "_run-manifest.json",
            "publicationSealS3Uri": prefix + "_SUCCESS",
            "logUri": f"s3://fixture-logs/emr/{cluster_id}/",
        }
        cluster = {"Cluster": {
            "Id": cluster_id, "Name": f"scholarchain-course-{run_id}",
            "ReleaseLabel": report["releaseLabel"], "Applications": [{"Name": "Spark"}],
            "Tags": [{"Key": "ScholarChainWorkflow", "Value": "scholarchain-course"}],
            "Status": {"State": "TERMINATED", "Timeline": {"EndDateTime": "2026-11-24T12:00:00Z"}},
        }}
        index = (json.dumps({"path": "replay/vector-jobs/part-000000", "sha256": "0" * 64}) + "\n").encode()
        objects = {"_publication-index.ndjson": index,
                   "_SUCCESS": f"sha256:{hashlib.sha256(index).hexdigest()}\n".encode()}
        sizes = {"_publication-index.ndjson": len(index) if stated is None else stated}

        def aws(service, operation, *flags, **options):
            if service == "emr":
                return cluster
            name = flags[flags.index("--key") + 1].rsplit("/", 1)[-1]
            content = objects[name]
            etag = '"' + hashlib.md5(content).hexdigest() + '"'
            if operation == "get-object":
                Path(flags[-1]).write_bytes(content)
            return {"ContentLength": sizes.get(name, len(content)), "ETag": etag}

        target.aws.side_effect = aws
        evidence = {"output": report, "stateMachineArn": MACHINE}
        with patch.object(ops, "SPARK_INDEX_MAX_BYTES", cap):
            ops.verify_spark_execution(target, SPARK_BINDING, evidence, ops.time.monotonic() + 30)
        return len(index)

    def test_the_real_head_object_check_admits_exactly_the_cap(self):
        # Review MINOR (P15-T45): the head-object size check in verify_spark_execution's reader,
        # not a test reader, decides. At exactly the cap it reads on and stops at the next object.
        length = len((json.dumps({"path": "replay/vector-jobs/part-000000", "sha256": "0" * 64})
                      + "\n").encode())
        with self.assertRaisesRegex(ops.OperationError, "does not index _run-manifest.json"):
            self.readback(length)

    def test_the_real_head_object_check_refuses_one_byte_over_the_cap(self):
        length = len((json.dumps({"path": "replay/vector-jobs/part-000000", "sha256": "0" * 64})
                      + "\n").encode())
        with self.assertRaisesRegex(ops.OperationError,
                                    "oversized or incomplete Spark object _publication-index.ndjson"):
            self.readback(length - 1)
        # A head-object size one byte over the real 64 MiB cap is refused before any download.
        with self.assertRaisesRegex(ops.OperationError,
                                    "oversized or incomplete Spark object _publication-index.ndjson"):
            self.readback(ops.SPARK_INDEX_MAX_BYTES, stated=ops.SPARK_INDEX_MAX_BYTES + 1)

    def test_an_index_over_the_byte_bound_is_refused(self):
        with patch.object(ops, "SPARK_INDEX_MAX_BYTES", 200):
            read, _ = self.publication(3)
            with self.assertRaisesRegex(ops.OperationError, "oversized or incomplete Spark object"):
                ops.verify_spark_publication(read, "s3://fixture-graph/p/", SPARK_BINDING)



class HealthWaitTests(unittest.TestCase):
    """P15-T53: the deploy readiness wait covers the query service's startup graph replay."""

    def test_the_readiness_wait_is_900_seconds_by_default(self):
        self.assertEqual(ops.HEALTH_WAIT_SECONDS, 900)
        self.assertEqual(ops.wait_healthy.__defaults__, (900,))

    def test_it_keeps_retrying_inside_the_bound_and_stops_after_it(self):
        clock = {"now": 0.0}

        def monotonic():
            return clock["now"]

        def sleep(seconds):
            clock["now"] += seconds

        attempts = []

        def not_ready(base, cacert):
            attempts.append(clock["now"])
            raise ops.OperationError("not ready")

        with patch.object(ops.time, "monotonic", monotonic), patch.object(ops.time, "sleep", sleep), \
                patch.object(ops, "smoke_health", not_ready), patch.object(ops, "step", lambda *a: None):
            with self.assertRaisesRegex(ops.OperationError, "runtime not healthy within 900s"):
                ops.wait_healthy("https://fixture", None)
        # A replay of 5 to 11 min (300 to 660 s) is inside the window; the old 240 s was not.
        self.assertGreaterEqual(max(attempts), 660)
        self.assertLess(max(attempts), 900 + 10)

        clock["now"] = 0.0
        calls = []

        def ready_after_600(base, cacert):
            calls.append(clock["now"])
            if clock["now"] < 600:
                raise ops.OperationError("not ready")
            return {"status": "ready"}

        with patch.object(ops.time, "monotonic", monotonic), patch.object(ops.time, "sleep", sleep), \
                patch.object(ops, "smoke_health", ready_after_600), patch.object(ops, "step", lambda *a: None):
            self.assertEqual(ops.wait_healthy("https://fixture", None), {"status": "ready"})
        self.assertGreaterEqual(calls[-1], 600)



class CarriedPipelineRevisionTests(unittest.TestCase):
    """P15-T66: a release at a later commit may verify the deployed pipeline binding against the
    earlier, signed pipeline revision only when its plan leaves every pipeline resource unchanged."""

    X, RELEASE = "7" * 40, "9" * 40

    def document(self, revision=None, actions=None):
        revision = self.X if revision is None else revision
        actions = actions or {}
        return {
            "output_changes": {"pipeline_run_binding": {"after": json.dumps({"revision": revision})}},
            "resource_changes": [
                {"address": address, "change": {"actions": actions.get(address, ["no-op"])}}
                for address in ops.PIPELINE_FENCE_ADDRESSES
            ],
        }

    def carried(self, document, ancestor=True):
        changes = {item["address"]: item["change"] for item in document["resource_changes"]}
        calls = []

        def git(*args):
            calls.append(args)
            if not ancestor:
                raise ops.OperationError("git failed with exit 1")
            return ""

        with patch.object(ops, "git", git):
            result = ops.carried_pipeline_revision(document, changes, self.RELEASE)
        return result, calls

    def test_an_untouched_earlier_revision_is_carried(self):
        result, calls = self.carried(self.document())
        self.assertEqual(result, self.X)
        self.assertEqual(calls, [("merge-base", "--is-ancestor", self.X, self.RELEASE)])

    def test_the_same_commit_keeps_the_strict_check(self):
        result, calls = self.carried(self.document(revision=self.RELEASE))
        self.assertIsNone(result)
        self.assertEqual(calls, [])

    def test_any_pipeline_change_keeps_the_strict_check(self):
        for address in ops.PIPELINE_FENCE_ADDRESSES:
            for actions in (["update"], ["delete", "create"], ["create"]):
                with self.subTest(address=address, actions=actions):
                    result, _ = self.carried(self.document(actions={address: actions}))
                    self.assertIsNone(result)

    def test_a_missing_pipeline_resource_keeps_the_strict_check(self):
        document = self.document()
        document["resource_changes"] = document["resource_changes"][1:]
        self.assertIsNone(self.carried(document)[0])

    def test_a_revision_that_is_not_an_ancestor_is_refused(self):
        self.assertIsNone(self.carried(self.document(), ancestor=False)[0])

    def test_an_invalid_or_unknown_revision_is_refused(self):
        for revision in ("x" * 40, "7" * 39, ""):
            with self.subTest(revision=revision):
                self.assertIsNone(self.carried(self.document(revision=revision))[0])
        unknown = self.document()
        unknown["output_changes"]["pipeline_run_binding"]["after"] = None
        self.assertIsNone(self.carried(unknown)[0])

    def test_capture_verifies_the_binding_against_the_carried_revision_only(self):
        target = operator()
        binding = json.dumps(SPARK_BINDING | {"revision": self.X})
        outputs = {"pipeline_state_machine_arn": MACHINE,
                   "pipeline_state_machine_version_arn": MACHINE + ":9",
                   "pipeline_run_binding": binding}
        target.output.side_effect = lambda name: outputs[name]
        proof = {"arn": MACHINE + ":9", "roleArn": "arn:aws:iam::1:role/r", "definitionSha256": "a" * 64}
        with patch.object(ops, "pipeline_machine_arn", lambda t, arn: arn), \
                patch.object(ops, "check_workflow_version", lambda *a: proof), \
                patch.object(ops, "workflow_definition",
                             lambda *a: ({}, {"roleArn": proof["roleArn"], "definitionSha256": "a" * 64})):
            planned = dict(proof)
            captured = ops.capture_workflow(target, self.RELEASE, planned, carried=self.X)
            self.assertEqual(captured["binding"]["revision"], self.X)
            with self.assertRaisesRegex(ops.OperationError, "does not match the approved mode and revision"):
                ops.capture_workflow(target, self.RELEASE, planned)
            with self.assertRaisesRegex(ops.OperationError, "invalid carried pipeline revision"):
                ops.capture_workflow(target, self.RELEASE, planned, carried=self.RELEASE)


if __name__ == "__main__":
    unittest.main()
