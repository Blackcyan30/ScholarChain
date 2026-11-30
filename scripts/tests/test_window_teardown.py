"""Exercise a mediated window retirement with no cloud calls or Terraform apply."""

import base64
from dataclasses import asdict, replace
from datetime import datetime, timezone
import hashlib
import io
import json
import shutil
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch
import os
import zipfile
import zlib

from test_release_tools import screenshot

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "lib"))
import retirement_core as core
import retirement_io as readback
import phase12_ops as ops
import window_teardown as window


ACCOUNT = "111122223333"
COMMIT = "1" * 40
RUN = "smoke-01"
NAME = "scholarchain-course-bounded-pipeline"
BASE = f"arn:aws:states:us-east-2:{ACCOUNT}:stateMachine:{NAME}"
VERSION = f"{BASE}:4"
EXECUTION = f"arn:aws:states:us-east-2:{ACCOUNT}:execution:{NAME}:{RUN}"
ROLE = f"arn:aws:iam::{ACCOUNT}:role/{NAME}"
DEADLINE = "2026-11-24T22:00:00Z"
NOW = datetime(2026, 11, 24, 22, 1, tzinfo=timezone.utc)
PAYLOAD = json.dumps({"runId": RUN}, separators=(",", ":"))
STOPPED = "2026-11-24T21:59:00Z"
STARTED = "2026-11-24T21:57:00Z"
CLUSTER = "j-SAMPLE"
RELEASE = "emr-spark-8.2.0"
STATE_MACHINE = {
    "StartAt": "ValidateRequest",
    "States": {
        "ValidateRequest": {
            "Type": "Choice",
            "Choices": [{"Condition": (
                "{% $type($states.input) = 'object' and $count($keys($states.input)) = 1 "
                "and $type($states.input.runId) = 'string' "
                "and $contains($string($states.input.runId), /^[a-z0-9][a-z0-9-]{0,47}$/) "
                f"and $states.input.runId = '{RUN}' and $states.context.Execution.Name = '{RUN}' "
                f"and $toMillis($states.context.Execution.StartTime) < $toMillis('{DEADLINE}') %}}"
            ), "Next": "DescribeWindowExecution"}],
            "Default": "InvalidRequest",
        },
        "InvalidRequest": {"Type": "Fail", "Error": "InvalidRunId"},
        "DescribeWindowExecution": {
            "Type": "Task", "Resource": "arn:aws:states:::aws-sdk:sfn:describeExecution",
            "Arguments": {"ExecutionArn": "{% $states.context.Execution.Id %}", "IncludedData": "METADATA_ONLY"},
            "Next": "ReadWindowVersion", "TimeoutSeconds": 15,
            "Retry": [{"ErrorEquals": ["Sfn.ExecutionDoesNotExistException"], "IntervalSeconds": 1,
                       "MaxAttempts": 2, "BackoffRate": 2}],
            "Assign": {"windowExecution": "{% $states.result %}"}, "Output": "{% $states.input %}",
            "Catch": [{"ErrorEquals": ["States.ALL"], "Next": "WindowAdmissionUnavailable"}],
        },
        "ReadWindowVersion": {
            "Type": "Task", "Resource": "arn:aws:states:::aws-sdk:ssm:getParameter", "Next": "VerifyWindowVersion",
            "Arguments": {"Name": "/scholarchain-course/pipeline/window-version", "WithDecryption": False},
            "TimeoutSeconds": 15, "Output": "{% $states.input %}",
            "Assign": {"approvedWindowVersion": (
                "{% $exists($states.result.Parameter.Value) ? $states.result.Parameter.Value : '' %}"
            )},
            "Catch": [{"ErrorEquals": ["States.ALL"], "Next": "WindowAdmissionUnavailable"}],
        },
        "VerifyWindowVersion": {"Type": "Choice", "Default": "UnapprovedWindowVersion",
                                "Choices": [{"Condition": (
            "{% $windowExecution.ExecutionArn = $states.context.Execution.Id "
            "and $windowExecution.Name = $states.context.Execution.Name "
            f"and $windowExecution.StateMachineArn = '{BASE}' and $windowExecution.Status = 'RUNNING' "
            "and ($not($exists($windowExecution.StateMachineAliasArn)) "
            "or $type($windowExecution.StateMachineAliasArn) = 'null') "
            "and ($type($windowExecution.StateMachineVersionArn) = 'string' ? "
            f"$contains($windowExecution.StateMachineVersionArn, /^{BASE}:[1-9][0-9]*$/) : false) "
            "and $windowExecution.StateMachineVersionArn = $approvedWindowVersion %}"
        ), "Next": "UseRequest"}]},
        "UnapprovedWindowVersion": {"Type": "Fail", "Error": "UnapprovedWindowVersion"},
        "WindowAdmissionUnavailable": {"Type": "Fail", "Error": "WindowAdmissionUnavailable"},
        "UseRequest": {"Type": "Succeed"},
    },
}
DEFINITION = json.dumps(STATE_MACHINE)
_, DEFINITION_SHA = ops.workflow_definition_digest(DEFINITION, "fixture")


def approval():
    return SimpleNamespace(target=core.RetirementTarget(ACCOUNT, COMMIT), run_id=RUN,
                           machine=BASE, version=VERSION, definition_sha256=DEFINITION_SHA,
                           launch_by=DEADLINE, release=RELEASE)


def event(number, kind, previous=0, **details):
    return {"id": number, "type": kind, "previousEventId": previous, **details}


class CloudStandIn:
    account = ACCOUNT

    def __init__(self, outcome):
        self.outcome = outcome
        self.listings = 0
        self.descriptions = 0
        self.fenced = True
        self.redriven = False
        self.active_cluster = False
        self.truncated = False
        self.appear_on_second_probe = False
        self.create_error = None
        self.version_pointer = VERSION
        self.run_version = VERSION
        self.run_alias = None
        self.rejected_qualifier = False
        self.foreign_definition = False
        self.admission_failure = None
        self.run_input = PAYLOAD
        self.history_input = PAYLOAD
        self.terminal_cluster_on_second_read = False
        self.pointer_error = None

    def output(self, name):
        if name == "pipeline_state_machine_arn":
            return BASE
        raise AssertionError(name)

    def aws(self, service, command, *args, **options):
        if (service, command) == ("stepfunctions", "describe-state-machine"):
            return {"stateMachineArn": args[1], "status": "ACTIVE", "type": "STANDARD",
                    "roleArn": ROLE, "definition": DEFINITION, "revisionId": "approved"}
        if (service, command) == ("stepfunctions", "describe-state-machine-for-execution"):
            return {"stateMachineArn": BASE, "name": NAME, "roleArn": ROLE,
                    "definition": DEFINITION if not self.foreign_definition else '{"StartAt":"Old","States":{}}'}
        if (service, command) == ("ssm", "get-parameter"):
            if self.pointer_error is not None:
                raise ops.AwsCommandError(self.pointer_error)
            if self.version_pointer is None:
                raise ops.AwsCommandError("ParameterNotFound")
            return {"Parameter": {"Name": args[1], "ARN": f"arn:aws:ssm:us-east-2:{ACCOUNT}:parameter{args[1]}",
                                  "Type": "String", "Value": self.version_pointer}}
        if (service, command) == ("iam", "get-role-policy"):
            return {"PolicyDocument": {"Statement": [{
                "Sid": "DenyExpiredWindowClusterStarts", "Effect": "Deny", "Resource": "*",
                "Action": "elasticmapreduce:RunJobFlow",
                "Condition": {"DateGreaterThanEquals": {"aws:CurrentTime": DEADLINE}},
            }, {
                "Sid": "DenyUnapprovedWindowClusterStarts", "Effect": "Deny", "Resource": "*",
                "Action": "elasticmapreduce:RunJobFlow",
                "Condition": {"StringNotEquals": {"aws:RequestTag/ScholarChainRun": RUN}},
            }] if self.fenced else []}}
        if (service, command) == ("iam", "simulate-principal-policy"):
            return {"EvaluationResults": [{"EvalActionName": "elasticmapreduce:RunJobFlow",
                                            "EvalResourceName": "*", "EvalDecision": "explicitDeny"}],
                    "IsTruncated": False}
        if (service, command) == ("stepfunctions", "list-executions"):
            return {"executions": []}
        if (service, command) == ("stepfunctions", "describe-execution"):
            self.descriptions += 1
            if self.outcome == "not-started" and not (self.appear_on_second_probe and self.descriptions > 1):
                raise ops.AwsCommandError("ExecutionDoesNotExist")
            return {"executionArn": EXECUTION, "name": RUN, "stateMachineArn": BASE,
                    "stateMachineVersionArn": self.run_version, "stateMachineAliasArn": self.run_alias,
                    "input": self.run_input,
                    "status": "SUCCEEDED" if self.outcome == "succeeded" else "FAILED",
                    "redriveCount": int(self.redriven), "startDate": "2026-11-24T21:57:00Z", "stopDate": STOPPED,
                    "output": json.dumps({"runId": RUN, "clusterId": CLUSTER, "mode": "spark-j09",
                                          "logUri": "s3://sample/logs/",
                                          "evidencePrefix": "s3://sample/evidence/",
                                          "manifestS3Uri": "s3://sample/evidence/run.json"})}
        if (service, command) == ("stepfunctions", "get-execution-history"):
            start = event(1, "ExecutionStarted", executionStartedEventDetails={"input": self.history_input})
            if self.admission_failure:
                stage, kind, code = self.admission_failure
                first, second = "DescribeWindowExecution", "ReadWindowVersion"
                visited = [("ChoiceStateEntered", "ValidateRequest"), ("TaskStateEntered", first)]
                if stage == second:
                    visited.extend((("TaskStateExited", first), ("TaskStateEntered", second)))
                steps = [event(i, entry, i - 1, **{
                    "stateExitedEventDetails" if entry == "TaskStateExited" else "stateEnteredEventDetails": {"name": name},
                }) for i, (entry, name) in enumerate(visited, 2)]
                n = len(steps) + 2
                action, aws_service = ("describeExecution", "aws-sdk:sfn") if stage == first else ("getParameter", "aws-sdk:ssm")
                details = {"resource": action, "resourceType": aws_service, "error": code}
                return {"events": [start, *steps, event(n, "TaskScheduled", n - 1, taskScheduledEventDetails=details),
                        event(n + 1, kind, n, **{kind[0].lower() + kind[1:] + "EventDetails": details}),
                        event(n + 2, "FailStateEntered", n + 1,
                              stateEnteredEventDetails={"name": "WindowAdmissionUnavailable"}),
                        event(n + 3, "ExecutionFailed", n + 2,
                              executionFailedEventDetails={"error": "WindowAdmissionUnavailable"})]}
            if self.rejected_qualifier:
                exits = [("ChoiceStateEntered", "ValidateRequest"), ("TaskStateEntered", "DescribeWindowExecution"),
                         ("TaskStateEntered", "ReadWindowVersion"), ("ChoiceStateEntered", "VerifyWindowVersion"),
                         ("FailStateEntered", "UnapprovedWindowVersion")]
                events = [event(i, kind, i - 1, stateEnteredEventDetails={"name": name})
                          for i, (kind, name) in enumerate(exits, start=2)]
                return {"events": [start, *events, event(7, "ExecutionFailed", 6,
                        executionFailedEventDetails={"error": "UnapprovedWindowVersion"})]}
            if self.create_error is not None:
                action = {"resource": "createCluster", "resourceType": "elasticmapreduce"}
                return {"events": [start, event(2, "TaskStateEntered", 1,
                        stateEnteredEventDetails={"name": "CreateCluster"}),
                        event(3, "TaskScheduled", 2, taskScheduledEventDetails=action),
                        event(4, "TaskStarted", 3, taskStartedEventDetails=action),
                        event(5, "TaskFailed", 4, taskFailedEventDetails={**action, "error": self.create_error}),
                        event(6, "FailStateEntered", 5,
                              stateEnteredEventDetails={"name": "CreationUnconfirmed"}),
                        event(7, "ExecutionFailed", 6,
                              executionFailedEventDetails={"error": "ClusterCreationUnconfirmed"})]}
            if self.outcome == "failed":
                return {"events": [start, event(2, "FailStateEntered", 1,
                        stateEnteredEventDetails={"name": "InvalidInput"}),
                        event(3, "ExecutionFailed", 2)]}
            return {"events": [start, event(2, "TaskStateEntered", 1,
                    stateEnteredEventDetails={"name": "CreateCluster"}),
                    event(3, "TaskStateExited", 2, stateExitedEventDetails={"name": "CreateCluster",
                          "output": json.dumps({"ClusterId": CLUSTER})}),
                    event(4, "ExecutionSucceeded", 3)]}
        if (service, command) == ("emr", "list-clusters"):
            self.listings += 1
            clusters = []
            if self.outcome == "succeeded" or self.active_cluster or (self.terminal_cluster_on_second_read and self.listings >= 2):
                clusters = [{"Id": CLUSTER, "Name": f"{NAME}-{RUN}",
                             "Status": {"State": "WAITING" if self.active_cluster else "TERMINATED"}}]
            return {"Clusters": clusters} | ({"NextToken": "more"} if self.truncated else {})
        if (service, command) == ("emr", "describe-cluster"):
            return {"Cluster": {"Id": CLUSTER, "Name": f"{NAME}-{RUN}", "ReleaseLabel": RELEASE,
                                "Tags": [{"Key": "ScholarChainWorkflow", "Value": NAME},
                                         {"Key": "ScholarChainRun", "Value": RUN}],
                                "Status": {"State": "TERMINATED", "Timeline": {"EndDateTime": STOPPED}}}}
        raise AssertionError((service, command, args))


class RunObservationTest(unittest.TestCase):
    def observe(self, cloud, outcome=None, now=NOW):
        return window.observe_window(cloud, approval(), outcome or cloud.outcome,
                                     now=lambda: now, sleep=lambda _: None)

    def test_success_reconciles_exact_terminal_emr_cluster(self):
        cloud = CloudStandIn("succeeded")
        proof = self.observe(cloud)
        self.assertEqual(proof["clusterId"], CLUSTER)
        self.assertEqual(proof["clusterState"], "TERMINATED")

    def test_failed_execution_and_confirmed_no_cluster(self):
        cloud = CloudStandIn("failed")
        proof = self.observe(cloud)
        self.assertEqual(proof["awsStatus"], "FAILED")
        self.assertEqual(proof["noClusterState"], "InvalidInput")

    def test_exact_create_cluster_authorization_rejection_is_non_billable(self):
        cloud = CloudStandIn("failed")
        cloud.create_error = "ElasticMapReduce.AccessDeniedException"
        proof = self.observe(cloud)
        self.assertEqual(proof["noClusterState"], "CreationUnconfirmed")
        self.assertEqual(proof["historyEventId"], 5)
        self.assertEqual(proof["createAuthorizationError"], cloud.create_error)
        with self.assertRaisesRegex(ops.NatDrainError, "creation is ambiguous"):
            ops.drain_create_evidence(cloud, EXECUTION, "FAILED", PAYLOAD)

    def test_create_timeouts_and_app_errors_do_not_prove_absence(self):
        for error in ("States.Timeout", "App.AccessDeniedException", "ElasticMapReduce.InternalServerError"):
            cloud = CloudStandIn("failed")
            cloud.create_error = error
            with self.subTest(error=error), self.assertRaises(ops.NatDrainError):
                self.observe(cloud)

    def test_guarded_unqualified_or_alias_start_is_archived_as_failed_rejection(self):
        for version, alias in ((None, None), (VERSION, f"{BASE}:preview")):
            cloud = CloudStandIn("failed")
            cloud.run_version, cloud.run_alias = version, alias
            cloud.rejected_qualifier = True
            with self.subTest(version=version, alias=alias):
                proof = self.observe(cloud)
                self.assertEqual((proof["awsStatus"], proof["noClusterState"], proof["absenceObservations"]),
                                 ("FAILED", "UnapprovedWindowVersion", 2))
                self.assertEqual(proof["stateMachineVersionArn"], VERSION)
                self.assertEqual(proof["rejectedExecution"]["stateMachineVersionArn"], version)
                self.assertEqual(proof["rejectedExecution"]["stateMachineAliasArn"], alias)
                self.assertGreaterEqual(cloud.listings, 2)

    def test_unrelated_execution_definition_and_moved_pointer_block_retirement(self):
        cloud = CloudStandIn("failed")
        cloud.run_version, cloud.rejected_qualifier, cloud.foreign_definition = f"{BASE}:7", True, True
        with self.assertRaisesRegex(ops.OperationError, "approved guarded definition"):
            self.observe(cloud)
        cloud.foreign_definition = False
        cloud.version_pointer = f"{BASE}:7"
        with self.assertRaisesRegex(ops.OperationError, "live window pointer"):
            self.observe(cloud)

    def test_matching_version_early_admission_lookup_failure_is_archived_as_failed(self):
        cases = (("DescribeWindowExecution", "TaskFailed", "Sfn.ExecutionDoesNotExistException"),
                 ("ReadWindowVersion", "TaskTimedOut", "States.Timeout"))
        for failure in cases:
            cloud = CloudStandIn("failed")
            cloud.admission_failure = failure
            with self.subTest(failure=failure):
                proof = self.observe(cloud)
                self.assertEqual((proof["awsStatus"], proof["noClusterState"], proof["absenceObservations"]),
                                 ("FAILED", "WindowAdmissionUnavailable", 2))
                self.assertEqual((proof["admissionFailure"]["state"], proof["admissionFailure"]["error"]),
                                 (failure[0], failure[2]))
                self.assertNotIn("rejectedExecution", proof)
                with self.assertRaisesRegex(ops.NatDrainError, "creation is ambiguous"):
                    ops.drain_create_evidence(cloud, EXECUTION, "FAILED", PAYLOAD)

    def test_admission_failure_requires_twice_empty_inventory_and_current_pointer(self):
        cloud = CloudStandIn("failed")
        cloud.admission_failure = ("ReadWindowVersion", "TaskTimedOut", "States.Timeout")
        cloud.version_pointer = None
        proof = window.observe_window(cloud, approval(), "failed", now=lambda: NOW,
                                     sleep=lambda _: setattr(cloud, "version_pointer", VERSION))
        self.assertEqual(proof["absenceObservations"], 2)
        cloud.version_pointer = None
        with self.assertRaisesRegex(ops.NatDrainError, "live window pointer is unavailable"):
            self.observe(cloud)
        cloud.version_pointer = VERSION
        cloud.terminal_cluster_on_second_read = True
        cloud.listings = 0
        with self.assertRaisesRegex(ops.OperationError, "inventory changed"):
            self.observe(cloud)

    def test_matching_numeric_version_guard_rejection_waits_for_correct_pointer(self):
        cloud = CloudStandIn("failed")
        cloud.rejected_qualifier = True
        cloud.version_pointer = f"{BASE}:8"
        proof = window.observe_window(cloud, approval(), "failed", now=lambda: NOW,
                                     sleep=lambda _: setattr(cloud, "version_pointer", VERSION))
        self.assertEqual((proof["awsStatus"], proof["noClusterState"], proof["absenceObservations"]),
                         ("FAILED", "UnapprovedWindowVersion", 2))
        self.assertNotIn("rejectedExecution", proof)
        self.assertEqual(proof["versionGuardFailure"]["definitionSha256"], DEFINITION_SHA)
        cloud.version_pointer = f"{BASE}:8"
        with self.assertRaisesRegex(ops.OperationError, "live window pointer"):
            self.observe(cloud)

    def test_unqualified_early_lookup_failure_is_also_a_guarded_failed_run(self):
        cloud = CloudStandIn("failed")
        cloud.run_version = None
        cloud.admission_failure = ("ReadWindowVersion", "TaskTimedOut", "States.Timeout")
        proof = self.observe(cloud)
        self.assertEqual((proof["awsStatus"], proof["noClusterState"], proof["absenceObservations"]),
                         ("FAILED", "WindowAdmissionUnavailable", 2))
        self.assertIsNone(proof["rejectedExecution"]["stateMachineVersionArn"])
        self.assertEqual(proof["admissionFailure"]["state"], "ReadWindowVersion")

    def test_wrong_qualifier_rejection_matches_typed_json_and_rejects_duplicates(self):
        cloud = CloudStandIn("failed")
        cloud.run_version, cloud.rejected_qualifier = None, True
        cloud.run_input = '{"runId": "smoke-01"}'
        cloud.history_input = '\n {"runId" : "smoke-01"}\n'
        self.assertEqual(self.observe(cloud)["awsStatus"], "FAILED")
        for malformed in ('{"runId":"smoke-01","runId":"smoke-01"}', '{"runId":123}',
                          '{"runId":"smoke-01","extra":true}'):
            cloud.history_input = malformed
            with self.subTest(payload=malformed), self.assertRaises(ops.OperationError):
                self.observe(cloud)

    def test_never_started_requires_repeated_complete_absence(self):
        cloud = CloudStandIn("not-started")
        proof = self.observe(cloud)
        self.assertEqual(proof["awsStatus"], "NEVER_STARTED")
        self.assertGreaterEqual(cloud.descriptions, 2)
        self.assertGreaterEqual(cloud.listings, 2)

    def test_late_appearance_or_active_cluster_refuses_teardown(self):
        for flag in ("appear_on_second_probe", "active_cluster", "truncated"):
            cloud = CloudStandIn("not-started")
            setattr(cloud, flag, True)
            with self.subTest(flag=flag), self.assertRaises(ops.OperationError):
                self.observe(cloud)

    def test_unexpired_or_unverified_admission_refuses_teardown(self):
        cloud = CloudStandIn("not-started")
        with self.assertRaises(ops.OperationError):
            self.observe(cloud, now=datetime(2026, 11, 24, 21, 59, tzinfo=timezone.utc))
        cloud.fenced = False
        with self.assertRaises(ops.OperationError):
            self.observe(cloud)

    def test_terminal_outcome_requires_matching_run_history(self):
        cloud = CloudStandIn("failed")
        with self.assertRaises(ops.OperationError):
            self.observe(cloud, outcome="succeeded")
        cloud.redriven = True
        with self.assertRaises(ops.OperationError):
            self.observe(cloud)

    @unittest.skipUnless(os.environ.get("SC_TERRAFORM"), "set the reviewed local Terraform console executable")
    def test_watcher_guard_matches_real_provider_free_terraform_render(self):
        from test_bounded_workflow_render import BoundedWorkflowRenderTest

        render = BoundedWorkflowRenderTest()
        settings = render.graph_settings()
        lease = {"run_id": RUN, "launch_by": DEADLINE}
        states = render.render(settings, window=lease)
        definition = json.dumps({"StartAt": "ValidateRequest", "States": states}).replace(
            "fixture-course", "scholarchain-course",
        )
        cloud = CloudStandIn("not-started")
        real_calls = cloud.aws

        def dispatch(service, command, *args, **kwargs):
            result = real_calls(service, command, *args, **kwargs)
            if (service, command) == ("stepfunctions", "describe-state-machine"):
                return {**result, "definition": definition}
            return result

        cloud.aws = dispatch
        signed = approval()
        _, signed.definition_sha256 = ops.workflow_definition_digest(definition, "real Terraform fixture")
        observed = window.observe_window(cloud, signed, "not-started", now=lambda: NOW, sleep=lambda _: None)
        self.assertEqual(observed["absenceObservations"], 2)


NAT = "aws_nat_gateway.private_egress[0]"
EIP = "aws_eip.nat[0]"
ROUTE = 'aws_route.app_egress["us-east-2a"]'
NEPTUNE = "aws_neptune_cluster.graph[0]"
WRITER = "aws_neptune_cluster_instance.graph[0]"
ECS = 'aws_ecs_service.runtime["graph"]'
SCALING = 'aws_appautoscaling_target.runtime["graph"]'
POINTER = "aws_ssm_parameter.pipeline_window_version[0]"
KMS = f"arn:aws:kms:us-east-2:{ACCOUNT}:key/11111111-2222-3333-4444-555555555555"
PROTECTED = core.ProtectedResources("course-archive-111122223333", KMS,
                                    "course-backend-111122223333", "terraform/course.tfstate")
PLAN_SHA = hashlib.sha256(b"approved window retirement plan").hexdigest()
DASHBOARDS = ("scholarchain-course", "scholarchain-course-pipeline", "scholarchain-course-elasticity")


def row(address, actions, before, after=None):
    return {"address": address, "mode": "managed", "type": address.split(".", 1)[0],
            "provider_name": core.AWS_PROVIDER, "change": {"actions": actions, "before": before,
                                                          "after": after, "after_unknown": {}}}


def plan_document():
    route_table = "rtb-aaaaaaaa"
    nat = {"id": "nat-aaaaaaaa", "allocation_id": "eipalloc-aaaaaaaa"}
    graph = {"id": "scholarchain-course-graph", "deletion_protection": False, "cluster_resource_id": NEPTUNE_ID,
             "final_snapshot_identifier": f"scholarchain-course-graph-final-{hashlib.sha256(RUN.encode()).hexdigest()[:12]}",
             "skip_final_snapshot": False, "backup_retention_period": 1, "storage_encrypted": True}
    ecs = {"id": f"arn:aws:ecs:us-east-2:{ACCOUNT}:service/scholarchain-course-runtime/graph",
           "desired_count": 1, "task_definition": "unchanged"}
    scaling = {"id": "service/scholarchain-course-runtime/graph", "min_capacity": 0, "max_capacity": 1}
    pointer_name = "/scholarchain-course/pipeline/window-version"
    pointer = {"id": pointer_name, "name": pointer_name, "type": "String", "tier": "Standard",
               "insecure_value": VERSION, "allowed_pattern": f"^{BASE}:[1-9][0-9]*$"}
    dashboards = [
        row(f'aws_cloudwatch_dashboard.course["{purpose}"]', ["no-op"], {"id": name}, {"id": name})
        for purpose, name in zip(("service-health", "pipeline", "elasticity"), DASHBOARDS)
    ]
    return {"format_version": core.PLAN_FORMAT_VERSION, "applyable": True, "complete": True, "errored": False,
            "variables": {name: {"value": value} for name, value in {
                "ephemeral": True, "environment": "course", "region": "us-east-2", "aws_account_id": ACCOUNT,
                "course_cleanup_enabled": False, "course_window_retirement_enabled": True,
                "course_window_neptune_deletion_waiver": True, "course_retire_nat": True,
                "course_retire_neptune": True, "pipeline_accepts_new_runs": True,
                "course_window_admission": {"run_id": RUN, "launch_by": DEADLINE},
                "bounded_pipeline": {"mode": "spark-j09", "revision": COMMIT},
                "runtime_desired_counts": {"graph": 0},
            }.items()}, "resource_changes": [
                row(NAT, ["delete"], nat), row(EIP, ["delete"], {"id": nat["allocation_id"]}),
                row(ROUTE, ["delete"], {"id": f"r-{route_table}1234", "route_table_id": route_table,
                                        "destination_cidr_block": "0.0.0.0/0", "nat_gateway_id": nat["id"]}),
                row(NEPTUNE, ["delete"], graph), row(WRITER, ["delete"], {
                    "id": "scholarchain-course-graph-writer", "cluster_identifier": graph["id"],
                }), row(ECS, ["update"], ecs, ecs | {"desired_count": 0}),
                row(SCALING, ["update"], scaling, scaling | {"max_capacity": 0}), *dashboards,
                row(POINTER, ["no-op"], pointer, pointer),
            ]}


class RetirementPlanTest(unittest.TestCase):
    def test_exact_plan_contains_only_expected_retirements_and_scale_down(self):
        scoped = window.inspect_plan(plan_document(), approval())
        self.assertEqual({x.address for x in scoped.deletions}, {NAT, EIP, ROUTE, NEPTUNE, WRITER})
        self.assertEqual(scoped.dashboard_names, set(DASHBOARDS))

    def test_review_actions_are_sorted_and_expose_no_provider_values(self):
        plan = plan_document()
        plan["resource_changes"][0]["change"]["before"]["synthetic_secret"] = "demo-never-print"
        summary = window.review_actions(plan)
        self.assertEqual([row["address"] for row in summary], sorted(row["address"] for row in summary))
        self.assertEqual({row["address"] for row in summary}, {row["address"] for row in plan["resource_changes"]})
        self.assertTrue(all(set(row) == {"address", "actions"} for row in summary))
        self.assertNotIn("demo-never-print", json.dumps(summary))

    def test_window_cannot_change_the_retained_immutable_version_pointer(self):
        plan = plan_document()
        change = next(item["change"] for item in plan["resource_changes"] if item["address"] == POINTER)
        change["after"] = change["before"] | {"insecure_value": f"{BASE}:8"}
        with self.assertRaisesRegex(ops.OperationError, "retain the exact published"):
            window.inspect_plan(plan, approval())

    def test_cannot_include_retained_cloudwatch_or_protected_resources(self):
        for extra in ('aws_cloudwatch_dashboard.course["pipeline"]', 'aws_s3_bucket.lake["report"]',
                      "aws_kms_key.data", "aws_dynamodb_table.data"):
            plan = plan_document()
            plan["resource_changes"].append(row(extra, ["delete"], {"id": "retained"}))
            with self.subTest(extra=extra), self.assertRaises(ops.OperationError):
                window.inspect_plan(plan, approval())

    def test_cannot_mix_scale_down_with_an_unapproved_configuration_change(self):
        plan = plan_document()
        change = next(item["change"] for item in plan["resource_changes"] if item["address"] == ECS)
        change["after"]["task_definition"] = "changed"
        with self.assertRaises(ops.OperationError):
            window.inspect_plan(plan, approval())

    def test_snapshot_retains_encryption_and_matches_the_run(self):
        for field, value in (("deletion_protection", True), ("storage_encrypted", False),
                             ("backup_retention_period", 0), ("final_snapshot_identifier", "other")):
            plan = plan_document()
            change = next(item["change"] for item in plan["resource_changes"] if item["address"] == NEPTUNE)
            change["before"][field] = value
            with self.subTest(field=field), self.assertRaises(ops.OperationError):
                window.inspect_plan(plan, approval())


SAMPLE = "sample-2020"
LOADER_FAMILY = "scholarchain-course-neptune-loader"
TASK_DEFINITION = f"arn:aws:ecs:us-east-2:{ACCOUNT}:task-definition/{LOADER_FAMILY}:3"
ECS_CLUSTER = f"arn:aws:ecs:us-east-2:{ACCOUNT}:cluster/scholarchain-course-runtime"
NEPTUNE_ID = "cluster-ABCDEFGHIJKLMNOPQRSTUVWXYZ"
LOADER_TASK = f"arn:aws:ecs:us-east-2:{ACCOUNT}:task/scholarchain-course-runtime/{'a' * 32}"
LOAD_ID = "11111111-2222-3333-4444-555555555555"


EXPORT = f"s3://scholarchain-course-{ACCOUNT}-us-east-2-lake/exports/{RUN}/"
# The loader document names the Spark publication run (runtime_graph_views[...].run_id), never the
# window run ID; P14-T2 found the two were conflated because this fixture used RUN for both.
PUBLICATION_RUN = "run:" + "9" * 32
DESCRIBED = {"runId": PUBLICATION_RUN, "exportUri": EXPORT, "clusterResourceId": NEPTUNE_ID,
             "publicationIndexHash": "a" * 64, "loadManifestsHash": "b" * 64}
LOADED = {**DESCRIBED, "loadId": LOAD_ID}
COUNTERS = {"totalRecords": 120, "totalDuplicates": 0, "parsingErrors": 0, "datatypeMismatchErrors": 0,
            "insertErrors": 0}
# The documents NeptuneLoadCommand prints and the exit code it returns, one per outcome.
LOADER_OUTPUTS = {
    "verified": (0, {"schemaVersion": 1, "outcome": "verified", **LOADED, "loadStatus": "LOAD_COMPLETED", "approvedRows": 100,
                     "sourceUri": EXPORT + "load.csv", "counters": COUNTERS}),
    "pending": (3, {"schemaVersion": 1, "outcome": "pending", **LOADED, "loadStatus": "LOAD_IN_PROGRESS"}),
    "rejected": (4, {"schemaVersion": 1, "outcome": "rejected", **LOADED, "loadStatus": "LOAD_FAILED"}),
    "rejected-counters": (4, {"schemaVersion": 1, "outcome": "rejected", **LOADED, "loadStatus": "LOAD_COMPLETED",
                              "counters": COUNTERS | {"insertErrors": 3}}),
    "held-in-progress": (4, {"schemaVersion": 1, "outcome": "held-in-progress", **DESCRIBED}),
    "held-conflict": (4, {"schemaVersion": 1, "outcome": "held-conflict", **DESCRIBED}),
    "held-unknown": (4, {"schemaVersion": 1, "outcome": "held-unknown", **DESCRIBED}),
    "failed": (1, {"schemaVersion": 1, "outcome": "failed"}),
    "timed-out": (1, {"schemaVersion": 1, "outcome": "timed-out"}),
    "invalid-config": (1, {"schemaVersion": 1, "outcome": "invalid-config"}),
}


LOADER_TASKS = [LOADER_TASK, LOADER_TASK.replace("a" * 32, "b" * 32), LOADER_TASK.replace("a" * 32, "c" * 32)]


def loader_attempt(kind="verified", index=0):
    """One launcher attempt: ECS task facts around the loader's own outcome document."""
    if kind == "refused":
        return {"launch": None, "task": None, "loader": None}
    stopped = {"lastStatus": "STOPPED", "stoppedAt": STOPPED}
    launch = {"taskArn": LOADER_TASKS[index]}
    if kind == "never-ran":
        task = {**stopped, "stopCode": "TaskFailedToStart", "exitCode": None, "startedAt": None,
                "stoppedReason": "ResourceInitializationError: unable to pull secrets or registry auth"}
        return {"launch": launch, "task": task, "loader": None}
    code, output = LOADER_OUTPUTS[kind]
    task = {**stopped, "stopCode": "EssentialContainerExited", "exitCode": code, "startedAt": STARTED,
            "stoppedReason": "Essential container in task exited"}
    return {"launch": launch, "task": task, "loader": json.loads(json.dumps(output))}


def loader_document(*kinds):
    """The launcher receipt, one attempt per kind; `not-launched` is the watcher's receipt with none."""
    kinds = kinds or ("verified",)
    document = {"schemaVersion": 1, **asdict(core.RetirementTarget(ACCOUNT, COMMIT)), "runId": RUN,
                "sample": SAMPLE, "taskDefinitionArn": TASK_DEFINITION, "clusterArn": ECS_CLUSTER,
                "neptuneClusterResourceId": NEPTUNE_ID, "attempts": []}
    if kinds != ("not-launched",):
        document["attempts"] = [loader_attempt(kind, index) for index, kind in enumerate(kinds)]
    return document


def place_receipt(pins, document, records=None):
    """Write the receipt and the numbered attempt records the launcher writes before each RunTask."""
    pins.evidence.write_text(json.dumps(document))
    for number in range(1, (len(document["attempts"]) if records is None else records) + 1):
        pins.attempt(number).write_text("{}")


def loader_summary(outcome):
    ran = outcome != "not-launched"
    return {"outcome": outcome, "taskArn": LOADER_TASK if ran else None, "loadId": LOAD_ID if ran else None,
            "loadStatus": {"succeeded": "LOAD_COMPLETED", "failed": "LOAD_FAILED"}.get(outcome, "ABSENT")}


class LoaderCloud:
    """Read-only ECS stand-in for the pinned one-shot loader family, one stopped task per launched attempt."""

    def __init__(self, *kinds):
        kinds = kinds or ("verified",)
        self.running = []
        self.missing = False
        self.unavailable = False
        self.live = {}
        for index, kind in enumerate(kinds):
            task = loader_attempt(kind, index)["task"] if kind not in ("not-launched", "refused") else None
            if task is None:
                continue
            exited = {"name": "neptune-loader", "exitCode": task.get("exitCode")}
            live = {"taskArn": LOADER_TASKS[index], "clusterArn": ECS_CLUSTER, "taskDefinitionArn": TASK_DEFINITION,
                    "lastStatus": "STOPPED", "stoppedAt": STOPPED, "containers": [exited]}
            if task.get("startedAt"):
                live["startedAt"] = task["startedAt"]
            self.live[live["taskArn"]] = live
        self.stopped = list(self.live)
        self.task = next(iter(self.live.values()), None)
        self.truncated = False
        self.calls = []

    def aws(self, service, command, *args, **options):
        self.calls.append((service, command))

        def flag(name):
            return args[args.index(name) + 1]

        if self.unavailable:
            raise ops.AwsCommandError("ThrottlingException")
        if (service, command) == ("ecs", "list-tasks"):
            if (flag("--cluster"), flag("--family")) != (ECS_CLUSTER, LOADER_FAMILY):
                raise AssertionError(args)
            tasks = self.running if flag("--desired-status") == "RUNNING" else self.stopped
            return {"taskArns": list(tasks)} | ({"nextToken": "more"} if self.truncated else {})
        if (service, command) == ("ecs", "describe-tasks"):
            arn = flag("--tasks")
            if flag("--cluster") != ECS_CLUSTER or arn not in self.live:
                raise AssertionError(args)
            if self.missing:
                return {"tasks": [], "failures": [{"arn": arn, "reason": "MISSING"}]}
            return {"tasks": [self.live[arn]], "failures": []}
        raise AssertionError((service, command, args))


class Clock:
    def __init__(self):
        self.now, self.sleeps, self.hooks = 0.0, [], []

    def monotonic(self):
        return self.now

    def sleep(self, seconds):
        self.sleeps.append(seconds)
        self.now += seconds
        for hook in self.hooks:
            hook()


class WindowDispatcherTest(unittest.TestCase):
    def setUp(self):
        temporary = TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        self.release_root = patch.object(window.release_tools, "ROOT", self.root)
        self.release_root.start()
        self.addCleanup(self.release_root.stop)
        self.archive_dir = self.root / "scripts/target/evidence" / COMMIT / RUN
        self.source = self.root / "scripts/target/incoming"
        self.source.mkdir(parents=True)
        self.plan = self.root / "approved.tfplan"
        self.plan.write_bytes(b"approved window retirement plan")
        self.backend = self.root / "backend.hcl"
        self.request = SimpleNamespace(approval=approval(), plan=self.plan, backend=self.backend,
                                       plan_sha256=PLAN_SHA, protected=PROTECTED,
                                       archive_prefix="grading/windows", archive_dir=self.archive_dir,
                                       watch_seconds=60, allowed_outcomes=frozenset(window.OUTCOMES), capture_end=None,
                                       reconcile=False, extra_evidence=(), capture_digest=None,
                                       loader=window.Loader(SAMPLE, TASK_DEFINITION, ECS_CLUSTER, NEPTUNE_ID,
                                                            self.root / "loader.json", PUBLICATION_RUN))
        self.release = patch.object(window.release_tools, "clean_commit", return_value=COMMIT)
        self.release.start()
        self.addCleanup(self.release.stop)

    def seal(self, outcome):
        artifacts = [{"kind": "run-manifest", "path": "run-window.json"}]
        proof = window.observe_window(CloudStandIn(outcome), self.request.approval, outcome,
                                      now=lambda: NOW, sleep=lambda _: None)
        evidence = window.run_evidence(self.request.approval, outcome, proof)
        (self.source / "run-window.json").write_text(json.dumps(evidence))
        for index, name in enumerate(DASHBOARDS):
            definition, image = f"dashboard-{index}.json", f"dashboard-{index}.png"
            (self.source / definition).write_text('{"widgets":[{"type":"metric","properties":{"metrics":[]}}]}')
            (self.source / image).write_bytes(screenshot(zlib.compress(b"\x00\x00\x00\x00")))
            artifacts.extend(({"kind": "dashboard-definition", "dashboard": name, "path": definition},
                              {"kind": "dashboard-screenshot", "dashboard": name, "path": image}))
        spec = {"schemaVersion": 1, "commit": COMMIT, "runId": RUN, "outcome": outcome, "artifacts": artifacts}
        window.release_tools.archive(self.source, spec, self.archive_dir)

    def exercise(self, outcome, fault=None, watched=False, loader=None, wrong_pointer=False, receipt=None,
                 expect_hold=False):
        cloud = CloudStandIn(outcome)
        if wrong_pointer:
            cloud.version_pointer = f"{BASE}:8"
        document = plan_document()
        plan = window.inspect_plan(document, self.request.approval)
        resources = tuple(sorted(core.managed_identity(r["address"], r["change"]["before"])
                                 for r in document["resource_changes"]))
        before = core.Inventory(ACCOUNT, PROTECTED, resources)
        after = core.Inventory(ACCOUNT, PROTECTED, tuple(r for r in resources if r not in plan.deletions))
        provider = Mock(spec=window.AwsWindowProvider)
        provider.show_saved_plan.return_value = document
        provider.verify_loader.return_value = loader_summary(loader or {
            "succeeded": "succeeded", "failed": "failed", "not-started": "not-launched"}[outcome])
        provider.observe_run.side_effect = lambda *args: window.observe_window(cloud, *args,
                                                        now=lambda: NOW, sleep=lambda _: None)
        provider.observe.side_effect = [before, after]
        provider.publish_archive.side_effect = lambda bundle: self.assertEqual(
            (bundle.reviewed.run_id, bundle.reviewed.outcome), (RUN, outcome),
        )
        provider.claim_attempt.side_effect = lambda _bundle, _directory, evidence, observed: setattr(
            provider.read_attempt, "return_value", (json.loads(json.dumps(evidence)), observed),
        )
        if receipt is not None:
            # The real verify_loader against a real receipt file; "none" means the launcher left nothing.
            loader_cloud = LoaderCloud("not-launched" if receipt == "none" else receipt)
            if receipt != "none":
                place_receipt(self.request.loader, loader_document(receipt))
            provider.verify_loader.side_effect = lambda signed, pins: window.verify_loader(
                loader_cloud, signed, pins, now=lambda: NOW)
        if fault == "archive":
            provider.verify_archive.side_effect = ops.OperationError("missing approved object")
        if fault == "presealed":
            self.seal(outcome)
            provider.verify_published_archive.side_effect = ops.OperationError("no matching protected S3 archive")
        if fault == "after":
            provider.observe.side_effect = [before, ops.OperationError("unavailable after-inventory")]
        if fault == "lost":
            retained = [item for item in after.resources if item not in plan.updates]
            provider.observe.side_effect = [before, core.Inventory(ACCOUNT, PROTECTED, tuple(
                item for item in after.resources if item != retained[0]))]
        if fault == "apply":
            provider.apply_saved_plan.side_effect = ops.OperationError("indeterminate provider apply")
        if fault == "duplicate":
            provider.claim_attempt.side_effect = ops.OperationError("plan attempt already exists")
        self.request.capture_start = "2026-11-24T21:20:00Z"
        self.request.capture_end = DEADLINE
        provider.capture_archive.side_effect = lambda _, selected, proof: self.seal(selected)
        if watched:
            provider.discover_outcome.side_effect = [None, outcome]
        else:
            provider.discover_outcome.return_value = outcome
        receipt = self.root / f"{outcome}.json"
        with TemporaryDirectory(dir=self.root) as staging, readback._reserve_receipts(receipt) as outputs:
            pauses, clock = [], Clock()

            def sleep(seconds):
                pauses.append(seconds)
                clock.sleep(seconds)
                cloud.version_pointer = VERSION

            with patch.object(window, "_now", return_value=NOW):
                if fault or expect_hold:
                    with self.assertRaises((ops.OperationError, core.RetirementError)):
                        window.retire(self.request, provider, Path(staging), outputs,
                                      monotonic=clock.monotonic, sleep=sleep)
                else:
                    window.retire(self.request, provider, Path(staging), outputs,
                                  monotonic=clock.monotonic, sleep=sleep)
        return provider, receipt, pauses

    def test_watched_success_publishes_before_exact_saved_plan_runs(self):
        provider, receipt, pauses = self.exercise("succeeded", watched=True)
        self.assertEqual(len(pauses), 1)
        methods = [login[0] for login in provider.method_calls]
        self.assertLess(methods.index("verify_archive"), methods.index("apply_saved_plan"))
        self.assertLess(methods.index("apply_saved_plan"), methods.index("verify_removed"))
        self.assertEqual(json.loads(receipt.read_bytes())["status"], "VERIFIED")
        self.assertTrue(receipt.with_suffix(".after.json").is_file())

    def test_failed_window_can_also_retire_after_verified_archive(self):
        _, receipt, _ = self.exercise("failed", watched=True)
        result = json.loads(receipt.read_bytes())
        self.assertEqual(result["status"], "VERIFIED")
        self.assertEqual(result["run"]["awsStatus"], "FAILED")

    def test_armed_window_runs_automatic_camera_without_a_preexisting_archive(self):
        provider, receipt, pauses = self.exercise("succeeded", watched=True)
        self.assertEqual(len(pauses), 1)
        provider.preflight_capture.assert_called_once_with(self.request)
        provider.capture_archive.assert_called_once()
        methods = [login[0] for login in provider.method_calls]
        self.assertLess(methods.index("capture_archive"), methods.index("publish_archive"))
        self.assertEqual(json.loads(receipt.read_bytes())["status"], "VERIFIED")

    def test_fenced_no_launch_can_also_retire_after_verified_archive(self):
        _, receipt, _ = self.exercise("not-started", watched=True)
        result = json.loads(receipt.read_bytes())
        self.assertEqual(result["status"], "VERIFIED")
        self.assertEqual(result["run"]["absenceObservations"], 2)

    def test_archive_verification_failure_never_applies(self):
        provider, receipt, _ = self.exercise("succeeded", fault="archive")
        provider.apply_saved_plan.assert_not_called()
        self.assertFalse(receipt.exists())

    def test_presealed_local_archive_cannot_bypass_camera_and_publish(self):
        provider, receipt, _ = self.exercise("succeeded", fault="presealed")
        provider.verify_published_archive.assert_called_once()
        provider.publish_archive.assert_not_called()
        provider.apply_saved_plan.assert_not_called()
        self.assertFalse(receipt.exists())

    def test_after_inventory_failure_holds_unverified_evidence(self):
        _, receipt, _ = self.exercise("succeeded", fault="after")
        self.assertEqual(json.loads(receipt.read_bytes())["status"], "APPLIED_UNVERIFIED")
        self.assertTrue(receipt.with_suffix(".before.json").is_file())

    def test_uncertain_apply_records_inventory_and_stays_unverified(self):
        _, receipt, _ = self.exercise("succeeded", fault="apply")
        self.assertEqual(json.loads(receipt.read_bytes())["status"], "APPLY_UNKNOWN")
        self.assertTrue(receipt.with_suffix(".after.json").is_file())

    def test_provider_triggers_no_second_apply_when_attempt_already_exists(self):
        provider, receipt, _ = self.exercise("succeeded", fault="duplicate")
        provider.claim_attempt.assert_called_once()
        provider.apply_saved_plan.assert_not_called()
        self.assertTrue(receipt.with_suffix(".before.json").is_file())

    def test_read_only_reconciliation_refuses_an_unexpected_after_state(self):
        provider, receipt, _ = self.exercise("succeeded")
        _, observed = provider.read_attempt.return_value
        self.request.reconcile = True
        target = self.root / "reconciled.json"
        with TemporaryDirectory(dir=self.root) as staging, readback._reserve_receipts(target) as outputs:
            provider.reset_mock()
            provider.observe.side_effect = [observed]
            with self.assertRaises(core.RetirementError):
                window.retire(self.request, provider, Path(staging), outputs)
        provider.publish_archive.assert_not_called()
        provider.claim_attempt.assert_not_called()
        provider.apply_saved_plan.assert_not_called()
        self.assertEqual(json.loads(target.read_bytes())["status"], "RECONCILIATION_UNVERIFIED")
        self.assertTrue(receipt.is_file())

    def test_read_only_reconciliation_after_apply_deadline_still_verifies_existing_attempt(self):
        provider, _, _ = self.exercise("succeeded")
        _, before = provider.read_attempt.return_value
        deletions = window.inspect_plan(plan_document(), self.request.approval).deletions
        after = core.Inventory(ACCOUNT, PROTECTED, tuple(r for r in before.resources if r not in deletions))
        self.request.reconcile = True
        target = self.root / "later.json"
        after_deadline = datetime(2026, 11, 27, 22, 1, tzinfo=timezone.utc)
        with self.assertRaisesRegex(ops.OperationError, "recently expired"):
            window._lease_expired(self.request.approval, lambda: after_deadline)
        with TemporaryDirectory(dir=self.root) as staging, readback._reserve_receipts(target) as outputs:
            provider.reset_mock()
            provider.discover_outcome.side_effect = AssertionError("reconciliation must read sealed proof")
            provider.observe.side_effect = [after]
            with patch.object(window, "_now", return_value=after_deadline):
                window.retire(self.request, provider, Path(staging), outputs)
        provider.read_attempt.assert_called_once()
        provider.verify_published_archive.assert_called_once()
        provider.verify_fence.assert_called_once()
        self.assertEqual(provider.verify_fence.call_args.kwargs, {"enforce_apply_age": False})
        provider.apply_saved_plan.assert_not_called()
        self.assertEqual(json.loads(target.read_bytes())["status"], "VERIFIED")

    def test_old_reconciliation_pointer_drift_is_recorded_and_held(self):
        provider, _, _ = self.exercise("succeeded")
        _, before = provider.read_attempt.return_value
        deletions = window.inspect_plan(plan_document(), self.request.approval).deletions
        provider.observe.side_effect = [core.Inventory(ACCOUNT, PROTECTED, tuple(
            resource for resource in before.resources if resource not in deletions
        ))]
        provider.verify_fence.side_effect = ops.OperationError("live window pointer differs")
        self.request.reconcile = True
        target = self.root / "later-drift.json"
        with TemporaryDirectory(dir=self.root) as staging, readback._reserve_receipts(target) as outputs:
            provider.reset_mock()
            with patch.object(window, "_now", return_value=datetime(2026, 11, 27, 22, tzinfo=timezone.utc)), \
                    self.assertRaisesRegex(ops.OperationError, "live window pointer"):
                window.retire(self.request, provider, Path(staging), outputs)
        provider.apply_saved_plan.assert_not_called()
        self.assertEqual(json.loads(target.read_bytes())["status"], "RECONCILIATION_UNVERIFIED")

    def held_provider(self, cloud):
        document = plan_document()
        resources = tuple(sorted(core.managed_identity(r["address"], r["change"]["before"])
                                 for r in document["resource_changes"]))
        provider = Mock(spec=window.AwsWindowProvider)
        provider.show_saved_plan.return_value = document
        provider.observe.return_value = core.Inventory(ACCOUNT, PROTECTED, resources)
        provider.discover_outcome.return_value = cloud.outcome
        provider.observe_run.side_effect = lambda *args: window.observe_window(
            cloud, *args, now=lambda: NOW, sleep=lambda _: None)
        provider.verify_loader.return_value = loader_summary("not-launched")
        self.request.capture_start, self.request.capture_end = "2026-11-24T21:20:00Z", DEADLINE
        return provider

    def retire_held(self, provider, name="held.json"):
        clock, receipt = Clock(), self.root / name
        with TemporaryDirectory(dir=self.root) as staging, readback._reserve_receipts(receipt) as outputs, \
                patch.object(window, "_now", return_value=NOW):
            with self.assertRaises(window.WindowHeld) as caught:
                window.retire(self.request, provider, Path(staging), outputs,
                              monotonic=clock.monotonic, sleep=clock.sleep)
        return receipt, caught.exception, clock

    def assert_nothing_deleted(self, provider):
        for method in ("publish_archive", "claim_attempt", "apply_saved_plan", "capture_archive"):
            getattr(provider, method).assert_not_called()

    def test_wrong_pointer_repaired_inside_the_watch_reverifies_then_retires(self):
        for outcome in ("not-started", "failed"):
            with self.subTest(outcome=outcome):
                provider, receipt, pauses = self.exercise(outcome, wrong_pointer=True)
                self.assertEqual(pauses, [10])
                self.assertEqual(provider.observe_run.call_count, 2)
                provider.apply_saved_plan.assert_called_once()
                self.assertEqual(json.loads(receipt.read_bytes())["status"], "VERIFIED")
                receipt.unlink(), receipt.with_suffix(".before.json").unlink(), receipt.with_suffix(".after.json").unlink()
                shutil.rmtree(self.archive_dir)

    def test_wrong_pointer_at_the_deadline_holds_with_receipt_and_current_inventory(self):
        cloud = CloudStandIn("not-started")
        cloud.version_pointer = f"{BASE}:8"
        provider = self.held_provider(cloud)
        receipt, held, clock = self.retire_held(provider)
        self.assertRegex(str(held), "bounded watch ended.*live window pointer differs")
        self.assertEqual(clock.sleeps, [10] * 6)
        self.assertEqual(provider.observe_run.call_count, 7)
        self.assert_nothing_deleted(provider)
        result = json.loads(receipt.read_bytes())
        self.assertEqual((result["status"], result["planSha256"], result["runId"]), ("HELD", PLAN_SHA, RUN))
        self.assertIn("live window pointer", result["reason"])
        self.assertEqual(json.loads(receipt.with_suffix(".before.json").read_bytes())["account"], ACCOUNT)

    def test_loader_hold_stops_before_archive_attempt_or_apply_and_keeps_evidence(self):
        provider = self.held_provider(CloudStandIn("succeeded"))
        provider.verify_loader.side_effect = window.WindowHeld(
            "the pinned loader task is still running", {"loaderEvidenceSha256": "5" * 64})
        receipt, held, clock = self.retire_held(provider)
        self.assertEqual(clock.sleeps, [])
        self.assert_nothing_deleted(provider)
        result = json.loads(receipt.read_bytes())
        self.assertEqual((result["status"], result["reason"], result["loaderEvidenceSha256"]),
                         ("HELD", "the pinned loader task is still running", "5" * 64))
        self.assertTrue(receipt.with_suffix(".before.json").is_file())

    def test_running_loader_is_retried_inside_the_same_bounded_watch_then_held(self):
        provider = self.held_provider(CloudStandIn("succeeded"))
        provider.verify_loader.side_effect = ops.NatDrainError("DRAIN_RETRY", "the pinned loader task is still running")
        receipt, held, clock = self.retire_held(provider)
        self.assertRegex(str(held), "bounded watch ended.*loader task is still running")
        self.assertEqual(provider.verify_loader.call_count, 7)
        self.assert_nothing_deleted(provider)
        self.assertEqual(json.loads(receipt.read_bytes())["status"], "HELD")

    def test_unavailable_inventory_still_records_the_held_receipt(self):
        provider = self.held_provider(CloudStandIn("succeeded"))
        provider.verify_loader.side_effect = window.WindowHeld("loader state unknown")
        provider.observe.side_effect = ops.OperationError("inventory unavailable")
        receipt, _, _ = self.retire_held(provider)
        self.assertEqual(json.loads(receipt.read_bytes())["inventory"], "unavailable")
        self.assertFalse(receipt.with_suffix(".before.json").exists())

    def test_reconciliation_also_requires_the_loader_proof(self):
        provider = self.held_provider(CloudStandIn("succeeded"))
        provider.verify_loader.side_effect = window.WindowHeld("loader state unknown")
        self.request.reconcile = True
        receipt, held, _ = self.retire_held(provider, "reconcile-held.json")
        self.assertEqual(str(held), "loader state unknown")
        self.assert_nothing_deleted(provider)
        provider.read_attempt.assert_not_called()
        self.assertEqual(json.loads(receipt.read_bytes())["status"], "HELD")

    def test_each_outcome_reads_back_the_archive_and_loader_before_deleting_exactly_the_plan(self):
        for outcome, loader in (("succeeded", "succeeded"), ("failed", "failed"), ("not-started", "not-launched")):
            with self.subTest(outcome=outcome):
                provider, receipt, _ = self.exercise(outcome, loader=loader)
                methods = [call[0] for call in provider.method_calls]
                self.assertLess(methods.index("verify_archive"), methods.index("claim_attempt"))
                self.assertLess(methods.index("verify_loader"), methods.index("claim_attempt"))
                self.assertLess(methods.index("claim_attempt"), methods.index("apply_saved_plan"))
                result = json.loads(receipt.read_bytes())
                self.assertEqual((result["status"], result["loader"]), ("VERIFIED", loader_summary(loader)))
                plan = window.inspect_plan(plan_document(), approval())
                self.assertEqual(result["deletions"], [asdict(item) for item in plan.deletions])
                self.assertEqual(result["afterSha256"], core.inventory_digest(
                    core.Inventory(ACCOUNT, PROTECTED, tuple(r for r in (
                        core.managed_identity(x["address"], x["change"]["before"])
                        for x in plan_document()["resource_changes"]) if r not in plan.deletions))))
                self.assertEqual(provider.verify_removed.call_count, 1)
                receipt.unlink(), receipt.with_suffix(".before.json").unlink(), receipt.with_suffix(".after.json").unlink()
                shutil.rmtree(self.archive_dir)
                for staged in self.source.iterdir():
                    staged.unlink()

    def test_real_loader_receipts_that_are_terminal_retire_and_record_their_evidence(self):
        cases = (("verified", "succeeded", "LOAD_COMPLETED"), ("rejected", "failed", "LOAD_FAILED"),
                 ("rejected-counters", "failed", "LOAD_COMPLETED"), ("never-ran", "failed", "ABSENT"),
                 ("invalid-config", "failed", "ABSENT"), ("none", "not-launched", "ABSENT"))
        for receipt, outcome, status in cases:
            with self.subTest(receipt=receipt):
                self.request.loader.evidence.unlink(missing_ok=True)
                provider, path, _ = self.exercise("succeeded", receipt=receipt)
                provider.apply_saved_plan.assert_called_once()
                result = json.loads(path.read_bytes())
                self.assertEqual((result["status"], result["loader"]["outcome"], result["loader"]["loadStatus"]),
                                 ("VERIFIED", outcome, status))
                self.assertEqual(result["loader"]["evidenceSha256"], ops.sha256(self.request.loader.evidence))
                path.unlink()
                for sidecar in path.parent.glob(f"{path.stem}.*.json"):
                    sidecar.unlink()
                for stale in (self.request.loader.seal, self.request.loader.intent, self.request.loader.attempt(1)):
                    stale.unlink(missing_ok=True)
                shutil.rmtree(self.archive_dir, ignore_errors=True)

    def test_real_loader_receipts_that_are_not_terminal_or_not_proven_absent_hold_deletion(self):
        for receipt in ("pending", "held-in-progress", "held-conflict", "held-unknown", "failed", "timed-out"):
            with self.subTest(receipt=receipt):
                provider, path, _ = self.exercise("succeeded", receipt=receipt, expect_hold=True)
                for method in ("claim_attempt", "apply_saved_plan"):
                    getattr(provider, method).assert_not_called()
                result = json.loads(path.read_bytes())
                self.assertEqual(result["status"], "HELD")
                if receipt != "pending":
                    self.assertEqual(result["loaderEvidenceSha256"], ops.sha256(self.request.loader.evidence))
                path.unlink()
                for sidecar in path.parent.glob(f"{path.stem}.*.json"):
                    sidecar.unlink()
                shutil.rmtree(self.archive_dir, ignore_errors=True)

    def test_signed_neptune_resource_id_must_be_the_cluster_the_plan_deletes(self):
        self.assertEqual(window.inspect_plan(plan_document(), self.request.approval).neptune_resource_id, NEPTUNE_ID)
        self.request.loader = replace(self.request.loader, neptune_cluster_id="cluster-ZZZZZZZZZZZZZZZZZZZZZZZZZZ")
        provider, path, _ = self.exercise("succeeded", expect_hold=True)
        provider.apply_saved_plan.assert_not_called()
        provider.verify_loader.assert_not_called()

    def test_plan_without_a_neptune_resource_id_cannot_match_the_signed_pin(self):
        plan = plan_document()
        next(item["change"] for item in plan["resource_changes"] if item["address"] == NEPTUNE)["before"].pop(
            "cluster_resource_id")
        self.assertIsNone(window.inspect_plan(plan, self.request.approval).neptune_resource_id)
        provider = Mock(spec=window.AwsWindowProvider)
        provider.show_saved_plan.return_value = plan
        receipt = self.root / "unmatched.json"
        with readback._reserve_receipts(receipt) as outputs, self.assertRaisesRegex(ops.OperationError, "Neptune"):
            window.retire(self.request, provider, self.root, outputs)
        provider.connect.assert_not_called()

    def test_extra_resource_missing_after_apply_is_not_verified(self):
        provider, receipt, _ = self.exercise("succeeded", fault="lost")
        provider.apply_saved_plan.assert_called_once()
        result = json.loads(receipt.read_bytes())
        self.assertEqual(result["status"], "APPLIED_UNVERIFIED")
        self.assertTrue(receipt.with_suffix(".after.json").is_file())


class WatcherRetryTest(unittest.TestCase):
    """The watcher keeps one bounded retry lane for drain, pointer and loader waits."""

    def setUp(self):
        temporary = TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        (self.root / "archive").mkdir()
        self.clock = Clock()
        self.request = SimpleNamespace(
            approval=approval(), watch_seconds=60, archive_dir=self.root / "archive", capture_end=None,
            allowed_outcomes=frozenset(window.OUTCOMES),
            extra_evidence=(), loader=window.Loader(SAMPLE, TASK_DEFINITION, ECS_CLUSTER, NEPTUNE_ID,
                                                    self.root / "loader.json", PUBLICATION_RUN))

    def provider(self, cloud):
        provider = Mock()
        provider.discover_outcome.return_value = cloud.outcome
        provider.observe_run.side_effect = lambda signed, outcome: window.observe_window(
            cloud, signed, outcome, now=lambda: NOW, sleep=lambda _: None)
        provider.verify_loader.return_value = loader_summary("not-launched")
        return provider

    def watch(self, provider):
        return window._await_archive(self.request, provider, monotonic=self.clock.monotonic, sleep=self.clock.sleep)

    def test_valid_but_unsigned_pointer_or_failed_lookup_is_retried_and_the_drain_reverified(self):
        wrong = {"version_pointer": f"{BASE}:8"}
        unqualified = {"version_pointer": BASE}
        denied = {"pointer_error": "AccessDeniedException"}
        cases = (
            ("not-started", {}, wrong), ("not-started", {}, unqualified), ("not-started", {}, denied),
            ("failed", {"rejected_qualifier": True}, wrong), ("failed", {"rejected_qualifier": True}, denied),
            ("failed", {"admission_failure": ("ReadWindowVersion", "TaskTimedOut", "States.Timeout")}, wrong),
            ("failed", {"admission_failure": ("ReadWindowVersion", "TaskTimedOut", "States.Timeout")},
             {"version_pointer": None}),
        )
        for outcome, setup, fault in cases:
            with self.subTest(outcome=outcome, setup=setup, fault=fault):
                self.clock = Clock()
                cloud = CloudStandIn(outcome)
                for name, value in {**setup, **fault}.items():
                    setattr(cloud, name, value)
                reads = []

                def repair():
                    reads.append(cloud.listings)
                    cloud.version_pointer, cloud.pointer_error = VERSION, None

                self.clock.hooks[:] = [repair]
                provider = self.provider(cloud)
                found, proof, staged, loader = self.watch(provider)
                self.assertEqual((found, staged, self.clock.sleeps), (outcome, True, [10]))
                self.assertEqual(proof["absenceObservations"], 2)
                self.assertEqual(provider.observe_run.call_count, 2)
                self.assertGreaterEqual(cloud.listings - reads[0], 2)

    def test_pointer_wrong_until_the_deadline_is_a_bounded_held_outcome(self):
        for wrong in ({"version_pointer": f"{BASE}:8"}, {"pointer_error": "AccessDeniedException"}):
            with self.subTest(wrong=wrong):
                self.clock = Clock()
                self.request.watch_seconds = 35
                cloud = CloudStandIn("not-started")
                for name, value in wrong.items():
                    setattr(cloud, name, value)
                provider = self.provider(cloud)
                with self.assertRaisesRegex(window.WindowHeld, "bounded watch ended.*live window pointer"):
                    self.watch(provider)
                self.assertEqual(self.clock.sleeps, [10, 10, 10, 5])
                self.assertEqual(provider.observe_run.call_count, 5)
                provider.capture_archive.assert_not_called()

    def test_drain_retry_remains_bounded_without_a_pointer_fault(self):
        cloud = CloudStandIn("not-started")
        cloud.active_cluster = True
        with self.assertRaisesRegex(window.WindowHeld, "a course workflow cluster is still active"):
            self.watch(self.provider(cloud))
        self.assertEqual(self.clock.sleeps, [10] * 6)

    def test_other_operation_errors_still_stop_immediately(self):
        cloud = CloudStandIn("not-started")
        cloud.fenced = False
        with self.assertRaises(ops.OperationError) as caught:
            self.watch(self.provider(cloud))
        self.assertNotIsInstance(caught.exception, window.WindowHeld)
        self.assertEqual(self.clock.sleeps, [])

    def loader_provider(self, loader_cloud):
        provider = self.provider(CloudStandIn("not-started"))
        provider.verify_loader.side_effect = lambda signed, pins: window.verify_loader(
            loader_cloud, signed, pins, now=lambda: NOW)
        return provider

    def test_running_loader_and_late_evidence_are_retried_until_terminal(self):
        loader_cloud = LoaderCloud("verified")
        loader_cloud.running = [LOADER_TASK]
        self.request.loader.intent.write_text("{}")
        provider = self.loader_provider(loader_cloud)

        def finish():
            loader_cloud.running = []
            if len(self.clock.sleeps) == 2:
                place_receipt(self.request.loader, loader_document("verified"))

        self.clock.hooks[:] = [finish]
        found, proof, _, loader = self.watch(provider)
        self.assertEqual((found, self.clock.sleeps, loader["outcome"]), ("not-started", [10, 10], "succeeded"))
        self.assertEqual(provider.verify_loader.call_count, 3)

    def test_loader_running_at_the_deadline_is_held(self):
        loader_cloud = LoaderCloud("verified")
        loader_cloud.running = [LOADER_TASK]
        place_receipt(self.request.loader, loader_document("verified"))
        provider = self.loader_provider(loader_cloud)
        with self.assertRaisesRegex(window.WindowHeld, "bounded watch ended.*loader task is still running"):
            self.watch(provider)
        provider.capture_archive.assert_not_called()

    def test_pending_native_load_is_retried_inside_the_watch_until_the_launcher_reports_it_terminal(self):
        place_receipt(self.request.loader, loader_document("pending"))
        loader_cloud = LoaderCloud("pending")
        provider = self.loader_provider(loader_cloud)

        def advance():
            loader_cloud.task["containers"][0]["exitCode"] = 4
            place_receipt(self.request.loader, loader_document("rejected"))

        self.clock.hooks[:] = [advance]
        found, proof, _, loader = self.watch(provider)
        self.assertEqual((self.clock.sleeps, loader["outcome"], loader["loadStatus"]), ([10], "failed", "LOAD_FAILED"))
        self.assertEqual(provider.verify_loader.call_count, 2)

    def test_a_rerun_appends_its_attempt_record_first_and_the_sequence_settles_the_load(self):
        # The launcher contract: intent once, then attempt 1; each re-run records attempt N before RunTask.
        place_receipt(self.request.loader, loader_document("pending"))
        loader_cloud = LoaderCloud("pending", "verified")
        loader_cloud.stopped = [LOADER_TASKS[0]]
        provider = self.loader_provider(loader_cloud)
        steps = []

        def launcher():
            steps.append(len(self.clock.sleeps))
            if len(steps) == 1:
                self.request.loader.attempt(2).write_text("{}")
            if len(steps) == 2:
                loader_cloud.stopped = list(loader_cloud.live)
                place_receipt(self.request.loader, loader_document("pending", "verified"))

        self.clock.hooks[:] = [launcher]
        found, proof, _, loader = self.watch(provider)
        self.assertEqual((self.clock.sleeps, loader["outcome"], loader["taskArn"], loader["loadId"]),
                         ([10, 10], "succeeded", LOADER_TASKS[1], LOAD_ID))
        self.assertEqual(provider.verify_loader.call_count, 3)

    def test_pending_then_a_task_that_never_ran_holds_deletion_instead_of_recording_absent(self):
        place_receipt(self.request.loader, loader_document("pending", "never-ran"))
        provider = self.loader_provider(LoaderCloud("pending", "never-ran"))
        with self.assertRaisesRegex(window.WindowHeld, "no later attempt shows it terminal"):
            self.watch(provider)
        provider.capture_archive.assert_not_called()

    def test_pending_native_load_that_never_finishes_is_held_at_the_deadline(self):
        place_receipt(self.request.loader, loader_document("pending"))
        provider = self.loader_provider(LoaderCloud("pending"))
        with self.assertRaisesRegex(window.WindowHeld, "bounded watch ended.*native Neptune load is still pending"):
            self.watch(provider)
        self.assertEqual(self.clock.sleeps, [10] * 6)
        provider.capture_archive.assert_not_called()

    def test_missing_receipt_is_proven_as_no_launch_by_the_watcher_after_the_deadline(self):
        provider = self.loader_provider(LoaderCloud("not-launched"))
        found, proof, _, loader = self.watch(provider)
        self.assertEqual((self.clock.sleeps, loader["outcome"], loader["reason"]), ([], "not-launched", "no-launch-proven"))
        self.assertTrue(self.request.loader.evidence.is_file())

    def test_launch_intent_without_a_receipt_is_held_at_the_deadline(self):
        self.request.loader.intent.write_text("{}")
        provider = self.loader_provider(LoaderCloud("not-launched"))
        with self.assertRaisesRegex(window.WindowHeld, "bounded watch ended.*launch intent exists"):
            self.watch(provider)
        self.assertFalse(self.request.loader.evidence.exists())


class LoaderReconciliationTest(unittest.TestCase):
    def setUp(self):
        temporary = TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        self.path = self.root / "loader.json"
        self.pins = window.Loader(SAMPLE, TASK_DEFINITION, ECS_CLUSTER, NEPTUNE_ID, self.path, PUBLICATION_RUN)

    def verify(self, cloud, document=None, kind="verified"):
        document = loader_document(kind) if document is None else document
        place_receipt(self.pins, document)
        return window.verify_loader(cloud, approval(), self.pins, now=lambda: NOW)

    def settle(self, kind):
        """Run the real verify_loader against the receipt and the live stand-in of that kind."""
        return self.verify(LoaderCloud(kind), kind=kind)

    def mutated(self, kind="verified", **changes):
        document = loader_document(kind)
        document.update(changes)
        return document

    def test_verified_load_is_recorded_as_success_with_the_loaders_own_document(self):
        self.assertEqual(self.settle("verified"), {
            "outcome": "succeeded", "sample": SAMPLE, "taskDefinitionArn": TASK_DEFINITION, "clusterArn": ECS_CLUSTER,
            "neptuneClusterResourceId": NEPTUNE_ID, "taskArn": LOADER_TASK, "exitCode": 0, "loadId": LOAD_ID,
            "loadStatus": "LOAD_COMPLETED", "loaderOutcome": "verified", "reason": "load-verified",
            "counters": COUNTERS, "evidenceSha256": ops.sha256(self.path)})

    def test_a_loader_document_naming_the_window_run_instead_of_the_publication_run_is_held(self):
        document = loader_document("verified")
        document["attempts"][0]["loader"]["runId"] = RUN
        with self.assertRaisesRegex(window.WindowHeld, "another run"):
            self.verify(LoaderCloud("verified"), document)

    def test_rejected_terminal_load_is_a_recorded_failure_that_allows_retirement(self):
        summary = self.settle("rejected")
        self.assertEqual((summary["outcome"], summary["loaderOutcome"], summary["loadStatus"], summary["exitCode"],
                          summary["reason"]), ("failed", "rejected", "LOAD_FAILED", 4, "load-failed"))
        self.assertEqual(summary["evidenceSha256"], ops.sha256(self.path))

    def test_every_documented_terminal_failure_status_is_a_failure(self):
        for status in sorted(window.LOADER_FAILURES):
            document = loader_document("rejected")
            document["attempts"][0]["loader"]["loadStatus"] = status
            with self.subTest(status=status):
                self.assertEqual(self.verify(LoaderCloud("rejected"), document)["outcome"], "failed")

    def test_completed_load_with_a_counter_mismatch_is_a_terminal_failure_not_inconsistent(self):
        summary = self.settle("rejected-counters")
        self.assertEqual((summary["outcome"], summary["loadStatus"], summary["reason"], summary["counters"]),
                         ("failed", "LOAD_COMPLETED", "load-completed-with-rejected-counters",
                          COUNTERS | {"insertErrors": 3}))
        document = loader_document("rejected-counters")
        del document["attempts"][0]["loader"]["counters"]
        with self.assertRaises(window.WindowHeld):
            self.verify(LoaderCloud("rejected-counters"), document)

    def test_pending_load_is_retried_not_held_at_once(self):
        for status in sorted(window.LOADER_RUNNING):
            document = loader_document("pending")
            document["attempts"][0]["loader"]["loadStatus"] = status
            with self.subTest(status=status), self.assertRaises(ops.NatDrainError) as caught:
                self.verify(LoaderCloud("pending"), document)
            self.assertEqual(caught.exception.status, "DRAIN_RETRY")
        for status in ("LOAD_FAILED", "LOAD_COMPLETED", "LOAD_SOMETHING_NEW", ""):
            document = loader_document("pending")
            document["attempts"][0]["loader"]["loadStatus"] = status
            with self.subTest(status=status), self.assertRaises(window.WindowHeld):
                self.verify(LoaderCloud("pending"), document)

    def attempts(self, *kinds, records=None):
        for stale in self.root.glob("loader.attempt-*.json"):
            stale.unlink()
        document = loader_document(*kinds)
        self.path.write_text(json.dumps(document))
        for number in range(1, (len(kinds) if records is None else records) + 1):
            self.pins.attempt(number).write_text("{}")
        return LoaderCloud(*kinds)

    def settle_attempts(self, *kinds, **options):
        return window.verify_loader(self.attempts(*kinds, **options), approval(), self.pins, now=lambda: NOW)

    def test_a_later_attempt_that_never_ran_cannot_prove_a_recorded_load_absent(self):
        # R1: task A returned pending with load X; task B stopped with TaskFailedToStart.
        for later in ("never-ran", "invalid-config", "failed", "timed-out", "held-unknown"):
            with self.subTest(later=later), self.assertRaises(window.WindowHeld) as caught:
                self.settle_attempts("pending", later)
            self.assertEqual(caught.exception.details["loaderEvidenceSha256"], ops.sha256(self.path))

    def test_every_attempt_counts_and_the_recorded_load_must_reach_a_terminal_state(self):
        summary = self.settle_attempts("pending", "pending", "rejected")
        self.assertEqual((summary["outcome"], summary["loadId"], summary["loadStatus"], summary["taskArn"],
                          summary["exitCode"]), ("failed", LOAD_ID, "LOAD_FAILED", LOADER_TASKS[2], 4))
        summary = self.settle_attempts("pending", "verified")
        self.assertEqual((summary["outcome"], summary["taskArn"], summary["evidenceSha256"]),
                         ("succeeded", LOADER_TASKS[1], ops.sha256(self.path)))
        for kinds in (("pending", "pending"), ("pending", "refused")):
            with self.subTest(kinds=kinds), self.assertRaises(ops.NatDrainError) as caught:
                self.settle_attempts(*kinds)
            self.assertEqual(caught.exception.status, "DRAIN_RETRY")

    def test_a_terminal_load_is_never_reported_absent_by_a_later_attempt(self):
        for first, later, outcome, status in (("rejected", "never-ran", "failed", "LOAD_FAILED"),
                                              ("verified", "invalid-config", "succeeded", "LOAD_COMPLETED"),
                                              ("verified", "refused", "succeeded", "LOAD_COMPLETED"),
                                              ("never-ran", "verified", "succeeded", "LOAD_COMPLETED")):
            with self.subTest(first=first, later=later):
                summary = self.settle_attempts(first, later)
                self.assertEqual((summary["outcome"], summary["loadId"], summary["loadStatus"]),
                                 (outcome, LOAD_ID, status))

    def test_one_load_must_not_change_its_terminal_state_or_return_to_pending(self):
        for kinds in (("rejected", "verified"), ("verified", "rejected"), ("verified", "pending"),
                      ("rejected", "pending", "rejected")):
            with self.subTest(kinds=kinds), self.assertRaises(window.WindowHeld):
                self.settle_attempts(*kinds)

    def test_a_second_native_load_identifier_holds(self):
        document = loader_document("pending", "verified")
        document["attempts"][1]["loader"]["loadId"] = "99999999-2222-3333-4444-555555555555"
        self.path.write_text(json.dumps(document))
        for number in (1, 2):
            self.pins.attempt(number).write_text("{}")
        with self.assertRaisesRegex(window.WindowHeld, "more than one native load"):
            window.verify_loader(LoaderCloud("pending", "verified"), approval(), self.pins, now=lambda: NOW)

    def test_every_stopped_loader_task_must_be_in_the_receipt(self):
        # The earlier stopped task is not hidden by the last attempt's verdict.
        cloud = self.attempts("rejected")
        for stopped in ([LOADER_TASKS[0], LOADER_TASKS[1]], [LOADER_TASKS[1]], [LOADER_TASKS[0], "arn:other"]):
            cloud.stopped = stopped
            with self.subTest(stopped=stopped), self.assertRaisesRegex(window.WindowHeld, "not accounted for"):
                window.verify_loader(cloud, approval(), self.pins, now=lambda: NOW)
        cloud.stopped = [LOADER_TASKS[0]]
        self.assertEqual(window.verify_loader(cloud, approval(), self.pins, now=lambda: NOW)["outcome"], "failed")

    def test_receipt_that_names_one_task_twice_holds(self):
        document = loader_document("pending", "rejected")
        document["attempts"][1]["launch"] = document["attempts"][0]["launch"]
        self.path.write_text(json.dumps(document))
        for number in (1, 2):
            self.pins.attempt(number).write_text("{}")
        with self.assertRaisesRegex(window.WindowHeld, "one task twice"):
            window.verify_loader(LoaderCloud("pending", "rejected"), approval(), self.pins, now=lambda: NOW)

    def test_an_attempt_record_without_a_receipt_entry_is_retried_never_settled(self):
        with self.assertRaises(ops.NatDrainError) as caught:
            self.settle_attempts("rejected", records=2)
        self.assertEqual(caught.exception.status, "DRAIN_RETRY")

    def test_a_receipt_attempt_without_its_recorded_intent_holds(self):
        with self.assertRaisesRegex(window.WindowHeld, "no recorded launch intent"):
            self.settle_attempts("pending", "rejected", records=1)
        with self.assertRaises(window.WindowHeld):
            self.settle_attempts("rejected", records=0)

    def test_attempt_records_must_be_numbered_one_to_n(self):
        cloud = self.attempts("rejected")
        self.pins.attempt(1).rename(self.pins.attempt(2))
        with self.assertRaisesRegex(window.WindowHeld, "without gaps"):
            window.verify_loader(cloud, approval(), self.pins, now=lambda: NOW)
        self.pins.attempt(2).rename(self.path.with_name("loader.attempt-01.json"))
        with self.assertRaisesRegex(window.WindowHeld, "malformed number"):
            window.verify_loader(cloud, approval(), self.pins, now=lambda: NOW)

    def test_refused_attempts_alone_are_a_no_launch_proven_by_live_absence(self):
        summary = self.settle_attempts("refused", "refused")
        self.assertEqual((summary["outcome"], summary["reason"], summary["taskArn"], summary["loadStatus"]),
                         ("not-launched", "launch-refused", None, "ABSENT"))
        cloud = self.attempts("refused")
        cloud.stopped = [LOADER_TASK]
        with self.assertRaisesRegex(window.WindowHeld, "contradicts"):
            window.verify_loader(cloud, approval(), self.pins, now=lambda: NOW)

    def test_watcher_receipt_with_attempt_records_needs_the_seal_that_stopped_the_launcher(self):
        document = loader_document("not-launched")
        self.path.write_text(json.dumps(document))
        self.pins.attempt(1).write_text("{}")
        with self.assertRaisesRegex(window.WindowHeld, "no attempts although"):
            window.verify_loader(LoaderCloud("not-launched"), approval(), self.pins, now=lambda: NOW)
        self.pins.seal.write_text("{}")
        self.assertEqual(window.verify_loader(LoaderCloud("not-launched"), approval(), self.pins,
                                              now=lambda: NOW)["outcome"], "not-launched")

    def test_unresolved_submission_holds_and_never_counts_as_absent(self):
        for kind in ("held-in-progress", "held-conflict", "held-unknown", "failed", "timed-out"):
            with self.subTest(kind=kind), self.assertRaises(window.WindowHeld) as caught:
                self.settle(kind)
            self.assertEqual(caught.exception.details["loaderEvidenceSha256"], ops.sha256(self.path))

    def test_only_a_configuration_rejection_proves_that_no_load_was_submitted(self):
        summary = self.settle("invalid-config")
        self.assertEqual((summary["outcome"], summary["loadId"], summary["loadStatus"], summary["reason"]),
                         ("failed", None, "ABSENT", "configuration-rejected-before-any-load"))

    def test_stopped_task_that_never_ran_its_container_is_a_failure_with_absent_load(self):
        for code, reason in (("TaskFailedToStart", "something new"),
                             (None, "ResourceInitializationError: failed to validate logger args"),
                             ("TaskFailedToStart", None)):
            document = loader_document("never-ran")
            document["attempts"][0]["task"].update(stopCode=code, stoppedReason=reason)
            with self.subTest(code=code, reason=reason):
                summary = self.verify(LoaderCloud("never-ran"), document)
                self.assertEqual((summary["outcome"], summary["exitCode"], summary["loadId"], summary["loadStatus"],
                                  summary["reason"], summary["loaderOutcome"]),
                                 ("failed", None, None, "ABSENT", "task-never-ran", None))

    def test_a_missing_exit_code_is_not_proof_without_a_start_failure(self):
        edits = {"unknown stop": dict(stopCode="EssentialContainerExited", stoppedReason="Essential container exited"),
                 "spot interruption": dict(stopCode="SpotInterruption", stoppedReason=None),
                 "started container": dict(startedAt=STARTED)}
        for label, edit in edits.items():
            document = loader_document("never-ran")
            document["attempts"][0]["task"].update(edit)
            with self.subTest(label=label), self.assertRaises(window.WindowHeld):
                self.verify(LoaderCloud("never-ran"), document)
        document = loader_document("never-ran")
        document["attempts"][0]["loader"] = LOADER_OUTPUTS["verified"][1]
        with self.assertRaises(window.WindowHeld):
            self.verify(LoaderCloud("never-ran"), document)

    def test_live_task_must_agree_that_the_container_never_started(self):
        cloud = LoaderCloud("never-ran")
        cloud.task["startedAt"] = STARTED
        with self.assertRaises(window.WindowHeld):
            self.verify(cloud, kind="never-ran")
        cloud = LoaderCloud("never-ran")
        cloud.task["containers"][0]["exitCode"] = 0
        with self.assertRaises(window.WindowHeld):
            self.verify(cloud, kind="never-ran")

    def test_launcher_no_launch_receipt_is_proven_by_live_absence_of_every_loader_task(self):
        cloud = LoaderCloud("not-launched")
        summary = self.verify(cloud, kind="not-launched")
        self.assertEqual((summary["outcome"], summary["taskArn"], summary["loadId"], summary["loadStatus"]),
                         ("not-launched", None, None, "ABSENT"))
        self.assertEqual(cloud.calls, [("ecs", "list-tasks")] * 2)
        cloud = LoaderCloud("not-launched")
        cloud.running = [LOADER_TASK]
        with self.assertRaises(ops.NatDrainError):
            self.verify(cloud, kind="not-launched")
        cloud = LoaderCloud("not-launched")
        cloud.stopped = [LOADER_TASK]
        with self.assertRaisesRegex(window.WindowHeld, "contradicts"):
            self.verify(cloud, kind="not-launched")

    def test_running_task_is_retryable_and_never_accepted(self):
        cloud = LoaderCloud("verified")
        cloud.running = [LOADER_TASK]
        with self.assertRaises(ops.NatDrainError) as caught:
            self.verify(cloud)
        self.assertEqual(caught.exception.status, "DRAIN_RETRY")
        cloud.running = []
        cloud.task["lastStatus"] = "DEPROVISIONING"
        with self.assertRaises(ops.NatDrainError):
            self.verify(cloud)

    def test_receipt_that_reports_a_running_task_holds(self):
        document = loader_document("verified")
        document["attempts"][0]["task"]["lastStatus"] = "RUNNING"
        with self.assertRaises(window.WindowHeld):
            self.verify(LoaderCloud("verified"), document)

    def test_receipt_must_be_tied_to_release_sample_definition_cluster_and_neptune_resource(self):
        for field, value in (("commit", "2" * 40), ("account", "999900001111"), ("runId", "other-run"),
                             ("sample", "other-sample"), ("taskDefinitionArn", TASK_DEFINITION[:-1] + "4"),
                             ("clusterArn", ECS_CLUSTER + "-other"),
                             ("neptuneClusterResourceId", "cluster-ZZZZZZZZZZZZZZZZZZZZZZZZZZ")):
            with self.subTest(field=field), self.assertRaises(window.WindowHeld):
                self.verify(LoaderCloud("verified"), self.mutated(**{field: value}))

    def test_loader_document_must_belong_to_this_run_and_neptune_cluster(self):
        for field, value in (("runId", "other-run"), ("clusterResourceId", "cluster-ZZZZZZZZZZZZZZZZZZZZZZZZZZ")):
            document = loader_document("verified")
            document["attempts"][0]["loader"][field] = value
            with self.subTest(field=field), self.assertRaises(window.WindowHeld):
                self.verify(LoaderCloud("verified"), document)

    def test_inconsistent_receipts_hold(self):
        def first(document):
            return document["attempts"][0]

        cases = {"verified with a failing exit": ("verified", lambda d: first(d)["task"].update(exitCode=4)),
                 "rejected with a zero exit": ("rejected", lambda d: first(d)["task"].update(exitCode=0)),
                 "pending with a failing exit": ("pending", lambda d: first(d)["task"].update(exitCode=1)),
                 "verified with a failed load": ("verified", lambda d: first(d)["loader"].update(
                     loadStatus="LOAD_FAILED")),
                 "verified without a load id": ("verified", lambda d: first(d)["loader"].pop("loadId")),
                 "verified with a malformed load id": ("verified", lambda d: first(d)["loader"].update(
                     loadId="load-1")),
                 "verified with negative counters": ("verified", lambda d: first(d)["loader"]["counters"].update(
                     insertErrors=-1)),
                 "unexpected loader field": ("verified", lambda d: first(d)["loader"].update(extra=True)),
                 "task ARN of another cluster": ("verified", lambda d: first(d)["launch"].update(
                     taskArn=LOADER_TASK.replace("runtime", "x"))),
                 "unknown loader outcome": ("verified", lambda d: first(d)["loader"].update(outcome="skipped")),
                 "unhashable loader outcome": ("verified", lambda d: first(d)["loader"].update(
                     outcome=["verified"])),
                 "ran without a loader document": ("verified", lambda d: first(d).update(loader=None)),
                 "exit code without a start": ("verified", lambda d: first(d)["task"].update(startedAt=None)),
                 "refused attempt that names a launch": ("refused", lambda d: first(d).update(
                     launch={"taskArn": LOADER_TASK})),
                 "refused attempt that names a task": ("refused", lambda d: first(d).update(
                     task={"lastStatus": "STOPPED"})),
                 "refused attempt that names a load": ("refused", lambda d: first(d).update(
                     loader=LOADER_OUTPUTS["verified"][1])),
                 "attempt with an extra field": ("verified", lambda d: first(d).update(extra=True)),
                 "attempt that is not an object": ("verified", lambda d: d["attempts"].append("x")),
                 "attempts that are not a list": ("verified", lambda d: d.update(attempts=first(d))),
                 "the old top-level shape": ("verified", lambda d: d.update(launch=None))}
        for label, (kind, edit) in cases.items():
            document = loader_document(kind)
            edit(document)
            with self.subTest(label=label), self.assertRaises(window.WindowHeld):
                self.verify(LoaderCloud(kind), document)

    def test_malformed_duplicate_or_extended_evidence_holds_with_its_digest(self):
        for text in ('{"schemaVersion":1,"schemaVersion":1}', "[]", "not json", json.dumps({
                **loader_document("verified"), "extra": True})):
            self.path.write_text(text)
            with self.subTest(text=text[:20]), self.assertRaises(window.WindowHeld) as caught:
                window.verify_loader(LoaderCloud("verified"), approval(), self.pins, now=lambda: NOW)
            self.assertEqual(caught.exception.details["loaderEvidenceSha256"], ops.sha256(self.path))

    def test_live_task_must_be_the_stopped_pinned_definition_with_the_recorded_exit(self):
        for label, edit in {"definition": lambda t: t.update(taskDefinitionArn=TASK_DEFINITION[:-1] + "4"),
                            "cluster": lambda t: t.update(clusterArn=ECS_CLUSTER + "-other"),
                            "exit": lambda t: t["containers"][0].update(exitCode=1)}.items():
            cloud = LoaderCloud("verified")
            edit(cloud.task)
            with self.subTest(label=label), self.assertRaises(window.WindowHeld):
                self.verify(cloud)

    def test_task_aged_out_of_ecs_history_is_accepted_only_when_nothing_is_running(self):
        cloud = LoaderCloud("verified")
        cloud.missing, cloud.stopped = True, []
        self.assertEqual(self.verify(cloud)["outcome"], "succeeded")
        cloud.running = [LOADER_TASK]
        with self.assertRaises(ops.NatDrainError):
            self.verify(cloud)

    def test_unavailable_or_incomplete_live_state_is_not_proof(self):
        cloud = LoaderCloud("verified")
        cloud.unavailable = True
        with self.assertRaises(ops.NatDrainError):
            self.verify(cloud)
        cloud = LoaderCloud("verified")
        cloud.truncated = True
        with self.assertRaises(window.WindowHeld):
            self.verify(cloud)


class LaunchProofTest(unittest.TestCase):
    """With no receipt the watcher proves, after the launch deadline, that the launcher never ran."""

    def setUp(self):
        temporary = TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        self.path = self.root / "loader.json"
        self.pins = window.Loader(SAMPLE, TASK_DEFINITION, ECS_CLUSTER, NEPTUNE_ID, self.path, PUBLICATION_RUN)

    def verify(self, cloud=None, now=NOW):
        return window.verify_loader(cloud or LoaderCloud("not-launched"), approval(), self.pins, now=lambda: now)

    def test_no_receipt_before_the_launch_deadline_is_retried_and_writes_nothing(self):
        with self.assertRaisesRegex(ops.NatDrainError, "deadline has not passed"):
            self.verify(now=datetime(2026, 11, 24, 21, 59, tzinfo=timezone.utc))
        self.assertEqual(sorted(path.name for path in self.root.iterdir()), [])

    def test_no_intent_after_the_deadline_is_proven_by_the_watcher_which_writes_the_receipt(self):
        summary = self.verify()
        self.assertEqual((summary["outcome"], summary["reason"], summary["taskArn"], summary["loadStatus"]),
                         ("not-launched", "no-launch-proven", None, "ABSENT"))
        self.assertEqual(json.loads(self.path.read_bytes()), loader_document("not-launched"))
        self.assertEqual(summary["evidenceSha256"], ops.sha256(self.path))
        seal = json.loads(self.pins.seal.read_bytes())
        self.assertEqual((seal["runId"], seal["sealedAt"]), (RUN, "2026-11-24T22:01:00Z"))
        self.assertFalse(self.pins.intent.exists())
        again = self.verify()
        self.assertEqual(again, summary)

    def test_launcher_intent_without_a_receipt_is_retried_never_proven_absent(self):
        self.pins.intent.write_text("{}")
        with self.assertRaisesRegex(ops.NatDrainError, "intent exists"):
            self.verify()
        self.assertFalse(self.path.exists())
        self.assertFalse(self.pins.seal.exists())

    def test_intent_written_after_the_seal_is_still_seen_and_blocks_the_proof(self):
        original = window._create_once

        def seal_then_intent(path, document):
            created = original(path, document)
            if path == self.pins.seal:
                self.pins.intent.write_text("{}")
            return created

        with patch.object(window, "_create_once", side_effect=seal_then_intent):
            with self.assertRaisesRegex(ops.NatDrainError, "intent exists"):
                self.verify()
        self.assertTrue(self.pins.seal.exists())
        self.assertFalse(self.path.exists())

    def test_a_launcher_receipt_that_arrives_later_wins_over_the_seal(self):
        self.pins.seal.write_text("{}")
        self.pins.intent.write_text("{}")
        place_receipt(self.pins, loader_document("verified"))
        self.assertEqual(self.verify(LoaderCloud("verified"))["outcome"], "succeeded")

    def test_loader_tasks_without_an_intent_hold_instead_of_a_no_launch_receipt(self):
        cloud = LoaderCloud("not-launched")
        cloud.stopped = [LOADER_TASK]
        with self.assertRaisesRegex(window.WindowHeld, "no launch intent"):
            self.verify(cloud)
        self.assertFalse(self.path.exists())
        cloud = LoaderCloud("not-launched")
        cloud.running = [LOADER_TASK]
        with self.assertRaises(ops.NatDrainError):
            self.verify(cloud)
        self.assertFalse(self.path.exists())

    def test_unavailable_ecs_is_retried_without_writing_a_receipt(self):
        cloud = LoaderCloud("not-launched")
        cloud.unavailable = True
        with self.assertRaises(ops.NatDrainError):
            self.verify(cloud)
        self.assertFalse(self.path.exists())

    def test_unwritable_evidence_directory_holds(self):
        self.pins = window.Loader(SAMPLE, TASK_DEFINITION, ECS_CLUSTER, NEPTUNE_ID, self.root / "gone" / "loader.json",
                                  PUBLICATION_RUN)
        with self.assertRaises(window.WindowHeld):
            self.verify()

    def test_watcher_writes_one_receipt_even_when_the_launcher_wrote_first(self):
        self.path.write_text("launcher receipt")
        self.assertFalse(window._create_once(self.path, {"x": 1}))
        self.assertEqual(self.path.read_text(), "launcher receipt")
        self.assertEqual([path.name for path in self.root.iterdir()], ["loader.json"])


def _varint(number):
    encoded = bytearray()
    while number >= 128:
        encoded.append((number & 127) | 128)
        number >>= 7
    encoded.append(number)
    return bytes(encoded)


def _proto(number, value):
    if type(value) is int:
        return _varint(number << 3) + _varint(value)
    return _varint((number << 3) + 2) + _varint(len(value)) + value


def _mp_str(value):
    raw = value.encode()
    tag = bytes([0xA0 + len(raw)]) if len(raw) < 32 else bytes([0xD9, len(raw)])
    return tag + raw


def saved_plan(*, workspace="default", backend_type="s3", **options):
    config = {"bucket": "course-backend-111122223333", "key": "scholarchain/course/terraform.tfstate",
              "region": "us-east-2", "encrypt": True, "use_lockfile": True,
              "allowed_account_ids": [ACCOUNT], **dict.fromkeys((
                  "access_key", "acl", "assume_role", "dynamodb_table", "endpoint", "endpoints",
                  "forbidden_account_ids", "profile", "secret_key", "session_token", "workspace_key_prefix",
              ))}
    config.update(options)

    def value(item):
        if item is None or item is True or item is False:
            return bytes([{None: 0xC0, True: 0xC3, False: 0xC2}[item]])
        if isinstance(item, list):
            return bytes([0x90 + len(item)]) + b"".join(_mp_str(entry) for entry in item)
        return _mp_str(item)

    encoded = bytes([0xDE]) + len(config).to_bytes(2, "big")
    encoded += b"".join(_mp_str(key) + value(item) for key, item in config.items())
    backend = _proto(1, backend_type.encode()) + _proto(2, _proto(1, encoded)) + _proto(3, workspace.encode())
    archive = io.BytesIO()
    with zipfile.ZipFile(archive, "w") as plan:
        plan.writestr("tfplan", _proto(1, 3) + _proto(13, backend) + _proto(14, b"1.17.2"))
    return archive.getvalue()


class SignedWindowTest(unittest.TestCase):
    def setUp(self):
        temporary = TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        self.target = SimpleNamespace(account=ACCOUNT, profile="scholarchain-project", environment="course")
        self.args = SimpleNamespace(plan=self.root / "input.tfplan", backend_config=self.root / "backend.hcl",
                                    human_gate="docs/agent-runs/phase-13/human-gate.md", run_id=RUN,
                                    watch_seconds=1800, receipt=self.root / "result.json", reconcile=False,
                                    extra_evidence_spec=None, dashboard_hashes=self.root / "dashboards.json",
                                    loader_evidence=self.root / "loader-evidence.json")
        p = PROTECTED
        self.args.plan.write_bytes(saved_plan(bucket=p.backend_bucket, key=p.backend_state_key,
                                              region="us-east-2", allowed_account_ids=[ACCOUNT]))
        self.args.backend_config.write_text(f'bucket = "{p.backend_bucket}"\nkey = "{p.backend_state_key}"\n'
                                            f'allowed_account_ids = ["{ACCOUNT}"]\n')
        self.args.dashboard_hashes.write_text(json.dumps({name: "3" * 64 for name in DASHBOARDS}))
        fields = {"ACCOUNT": ACCOUNT, "PROFILE": self.target.profile, "RUN-ID": RUN, "LAUNCH-BY": DEADLINE,
                  "RELEASE-LABEL": RELEASE, "MACHINE-ARN": BASE, "MACHINE-VERSION-ARN": VERSION,
                  "DEFINITION-SHA256": DEFINITION_SHA, "PLAN-SHA256": ops.sha256(self.args.plan),
                  "BACKEND-SHA256": ops.sha256(self.args.backend_config), "BACKEND-BUCKET": p.backend_bucket,
                  "BACKEND-STATE-KEY": p.backend_state_key, "BACKEND-KMS-ARN": "none",
                  "ARCHIVE-BUCKET": f"scholarchain-course-{ACCOUNT}-us-east-2-report", "ARCHIVE-PREFIX": "windows",
                  "ARCHIVE-KMS-ARN": KMS, "OUTCOMES": "succeeded,failed,not-started", "WATCH-SECONDS": "3600",
                  "CAPTURE-START": "2026-11-24T21:25:00Z", "CAPTURE-END": "2026-11-24T22:20:00Z",
                  "CAPTURE-ALB": "none", "COST-ESTIMATE-USD": "0.20", "EXTRA-EVIDENCE-SHA256": "none",
                  "DASHBOARD-HASHES-SHA256": ops.sha256(self.args.dashboard_hashes),
                  "WRITER-ARN": f"arn:aws:sts::{ACCOUNT}:assumed-role/Project/cli-session",
                  "LOADER-SAMPLE": SAMPLE, "LOADER-TASK-DEFINITION-ARN": TASK_DEFINITION,
                  "LOADER-CLUSTER-ARN": ECS_CLUSTER, "LOADER-NEPTUNE-RESOURCE-ID": NEPTUNE_ID,
                  "LOADER-PUBLICATION-RUN-ID": PUBLICATION_RUN}
        self.gate = {"APPROVED-COMMIT": COMMIT, "APPROVED-ENVIRONMENT": "course", "BUDGET-REMAINING-USD": "0.30",
                     "APPROVED-DASHBOARD-CAPTURE-SHA256": "2" * 64}
        self.gate.update({f"APPROVED-WINDOW-{name}": value for name, value in fields.items()})
        clean = patch.object(window.release_tools, "clean_commit", return_value=COMMIT)
        clean.start()
        self.addCleanup(clean.stop)

    def read(self):
        with TemporaryDirectory(dir=self.root) as stage, patch.object(window.release_tools, "git", return_value=
                    "\n".join(f"{name}: {value}" for name, value in self.gate.items())) as gate:
            request = window.read_request(self.args, self.target, Path(stage))
            gate.assert_called_once_with(["show", f"refs/heads/main:{self.args.human_gate}"])
            return request

    def test_signed_gate_accepts_exact_plan_without_signing_dynamic_manifest(self):
        request = self.read()
        self.assertEqual(request.plan_sha256, ops.sha256(self.args.plan))
        self.assertEqual(request.approval.version, VERSION)
        self.assertEqual(request.archive_prefix, "windows")

    def test_signed_gate_pins_the_loader_task_cluster_sample_and_neptune_resource(self):
        request = self.read()
        self.assertEqual((request.loader.sample, request.loader.task_definition, request.loader.cluster_arn,
                          request.loader.neptune_cluster_id, request.loader.publication_run_id),
                         (SAMPLE, TASK_DEFINITION, ECS_CLUSTER, NEPTUNE_ID, PUBLICATION_RUN))
        self.assertEqual(request.loader.evidence, self.args.loader_evidence.resolve())

    def test_malformed_loader_pins_are_refused(self):
        for name, value in (("SAMPLE", "bad sample"), ("TASK-DEFINITION-ARN", TASK_DEFINITION.replace(ACCOUNT, "1")),
                            ("CLUSTER-ARN", ECS_CLUSTER.replace("runtime", "other")),
                            ("NEPTUNE-RESOURCE-ID", "cluster-lower"), ("PUBLICATION-RUN-ID", RUN),
                            ("PUBLICATION-RUN-ID", "run:" + "A" * 32)):
            with self.subTest(name=name):
                gate = dict(self.gate)
                self.gate[f"APPROVED-WINDOW-LOADER-{name}"] = value
                with self.assertRaisesRegex(ops.OperationError, "loader"):
                    self.read()
                self.gate = gate

    def test_changed_plan_even_with_unchanged_sidecar_is_refused(self):
        original = self.args.plan.read_bytes()
        self.args.plan.write_bytes(original + b"modified plan")
        with self.assertRaisesRegex(ops.OperationError, "saved window plan differs"):
            self.read()

    def test_invalid_archive_prefix_or_watch_bound_is_refused(self):
        self.gate["APPROVED-WINDOW-ARCHIVE-PREFIX"] = "other"
        with self.assertRaisesRegex(ops.OperationError, "protected course report prefix"):
            self.read()
        self.gate["APPROVED-WINDOW-ARCHIVE-PREFIX"] = "windows"
        self.args.watch_seconds = 3601
        with self.assertRaisesRegex(ops.OperationError, "watch duration exceeds"):
            self.read()

    def test_success_receipt_selection_is_signed_and_uses_only_grading_paths(self):
        path = self.root / "grading-spec.json"
        selected = [{"kind": "release-smoke", "path": "grading/smoke.json", "deploymentPlanSha256": PLAN_SHA,
                     "imageDigest": "sha256:" + "4" * 64}]
        path.write_text(json.dumps({"schemaVersion": 1, "artifacts": selected}))
        self.args.extra_evidence_spec = path
        self.gate["APPROVED-WINDOW-EXTRA-EVIDENCE-SHA256"] = ops.sha256(path)
        self.assertEqual(self.read().extra_evidence, tuple(selected))
        signed = self.gate["APPROVED-WINDOW-EXTRA-EVIDENCE-SHA256"]
        path.write_text(path.read_text().replace("grading/smoke.json", "grading/companion-status.json"))
        self.gate["APPROVED-WINDOW-EXTRA-EVIDENCE-SHA256"] = ops.sha256(path)
        with self.assertRaisesRegex(ops.OperationError, "invalid or duplicate companion"):
            self.read()  # the watcher's own status file name is reserved
        self.gate["APPROVED-WINDOW-EXTRA-EVIDENCE-SHA256"] = signed
        path.write_text(path.read_text().replace("grading/companion-status.json", "unapproved/smoke.json"))
        with self.assertRaisesRegex(ops.OperationError, "selection differs"):
            self.read()
        self.gate["APPROVED-WINDOW-EXTRA-EVIDENCE-SHA256"] = ops.sha256(path)
        with self.assertRaisesRegex(ops.OperationError, "invalid or duplicate companion"):
            self.read()


class GradingCompanionTest(unittest.TestCase):
    def setUp(self):
        temporary = TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        self.path = self.root / "grading/smoke.json"
        self.path.parent.mkdir()
        self.digest = "sha256:" + "4" * 64
        entries = ({"kind": "release-smoke", "path": "grading/smoke.json", "deploymentPlanSha256": PLAN_SHA,
                    "imageDigest": self.digest},)
        self.request = SimpleNamespace(approval=approval(), extra_evidence=entries)

    def check(self, report):
        """The companions accepted for a success, and the status of every signed entry."""
        if report is not None:
            self.path.write_text(json.dumps(report))
        statuses = []
        return window._companion_evidence(self.request, "succeeded", self.root, statuses), statuses

    def base(self, **changes):
        report = {"account": ACCOUNT, "environment": "course", "region": "us-east-2", "commit": COMMIT,
                  "planSha256": PLAN_SHA, "imageDigest": self.digest}
        report.update(changes)
        return report

    def test_the_query_smoke_receipt_and_the_health_only_release_receipt_both_reach_the_archive(self):
        # P14-T2-R1 finding 1: the reviewer's two shapes, both refused before this repair.
        accepted = [{"kind": "release-metadata", "path": "grading/smoke.json"}]
        query = self.base(operation="query-smoke", status="VERIFIED", origin="https://alb.us-east-2.elb.amazonaws.com",
                          smoke={"evidenceId": "evidence:" + "3" * 32, "origin": "https://alb.us-east-2.elb.amazonaws.com",
                                 "queryId": "query-example", "expectedErrorTrace": "trace-example"})
        self.assertEqual(self.check(query), (accepted, [{"path": "grading/smoke.json", "status": "accepted"}]))
        release = self.base(operation="release", status="READY", runtimeRevision=COMMIT,
                            origin="https://alb.us-east-2.elb.amazonaws.com",
                            smoke={"origin": "https://alb.us-east-2.elb.amazonaws.com", "liveness": "ok",
                                   "readiness": "ready"})
        self.assertEqual(self.check(release)[0], accepted)
        legacy = self.base(operation="release", status="READY", runtimeRevision=COMMIT,
                           smoke={"evidenceId": "evidence:" + "3" * 32, "origin": "https://course.example.edu",
                                  "queryId": "query-example", "expectedErrorTrace": "trace-example"})
        self.assertEqual(self.check(legacy)[0], accepted)

    def test_a_missing_or_wrong_companion_is_reported_and_never_raises(self):
        self.assertEqual(self.check(None), ([], [{"path": "grading/smoke.json", "status": "missing"}]))
        wrong = (self.base(operation="query-smoke", status="FAILED", smoke={}),
                 self.base(operation="release", status="READY", runtimeRevision=COMMIT, account="999900001111",
                           smoke={"origin": "https://alb.us-east-2.elb.amazonaws.com", "liveness": "ok",
                                  "readiness": "ready"}),
                 self.base(operation="release", status="READY", runtimeRevision=COMMIT, smoke={"liveness": "ok"}),
                 self.base(operation="query-smoke", status="VERIFIED", imageDigest="sha256:" + "5" * 64,
                           smoke={"evidenceId": "evidence:" + "3" * 32, "origin": "https://a.example",
                                  "queryId": "q", "expectedErrorTrace": "t"}))
        for report in wrong:
            with self.subTest(report=report):
                accepted, statuses = self.check(report)
                self.assertEqual(accepted, [])
                self.assertEqual((statuses[0]["path"], statuses[0]["status"]), ("grading/smoke.json", "rejected"))
                self.assertTrue(statuses[0]["reason"])
        self.path.write_text("not json")
        self.assertEqual(self.check(None)[1][0]["status"], "rejected")

    def test_failed_or_never_started_needs_no_fabricated_success_receipt(self):
        for outcome in ("failed", "not-started"):
            self.assertEqual(window._companion_evidence(self.request, outcome, self.root), [])

    def test_experiment_needs_a_reviewed_real_result_producer(self):
        data = {"schemaVersion": 1, "artifacts": [{"kind": "experiment-result", "path": "grading/run.json"}]}
        with self.assertRaisesRegex(ops.OperationError, "approved deployed smoke producer"):
            window._extra_spec(json.dumps(data).encode())


class CompanionNeverBlocksTest(unittest.TestCase):
    """P14-T2-R1 finding 1: signed extra evidence that never arrives must not hold NAT and Neptune."""

    def test_capture_proceeds_after_the_capture_end_without_the_companion_file(self):
        temporary = TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        root = Path(temporary.name).resolve()
        entries = ({"kind": "release-smoke", "path": "grading/query-smoke.json", "deploymentPlanSha256": PLAN_SHA,
                    "imageDigest": "sha256:" + "4" * 64},)
        request = SimpleNamespace(approval=approval(), watch_seconds=60, archive_dir=root / "archive",
                                  capture_start="2026-11-24T21:00:00Z", capture_end="2026-11-24T22:00:00Z",
                                  allowed_outcomes=frozenset(window.OUTCOMES), extra_evidence=entries, loader=None)
        provider = Mock()
        provider.discover_outcome.return_value = "succeeded"
        provider.observe_run.return_value = {}
        provider.verify_loader.return_value = loader_summary("succeeded")
        clock = Clock()
        with patch.object(window, "_staging_directory", return_value=root / "staging"), \
                patch.object(window, "_now", return_value=NOW):
            outcome, _, staged, _ = window._await_archive(request, provider, monotonic=clock.monotonic,
                                                          sleep=clock.sleep)
        self.assertEqual((outcome, staged, clock.sleeps), ("succeeded", False, []))
        provider.capture_archive.assert_called_once()


class CameraProvenanceTest(unittest.TestCase):
    def test_copied_approval_or_foreign_dashboard_cannot_pass(self):
        with TemporaryDirectory() as dirs:
            root = Path(dirs).resolve()
            (root / "dashboards").mkdir()
            report = root / "run-window.json"
            report.write_bytes(b'{"verified":"run data"}')
            expected_definition = {"widgets": [{"type": "metric", "x": 1}]}
            expected = hashlib.sha256(window.release_tools.encode_json(expected_definition)).hexdigest()
            dashboard_map = {DASHBOARDS[0]: expected}
            hashes = root / "hashes.json"
            hashes.write_text(json.dumps(dashboard_map))
            canonical_request = {"account": ACCOUNT, "dashboardBodySha256": dashboard_map}
            approval_sha = hashlib.sha256(window.release_tools.encode_json(canonical_request)).hexdigest()
            request = SimpleNamespace(capture_digest=approval_sha, dashboard_hashes=hashes)
            definition = root / "dashboards/service.json"
            metadata = root / "dashboards/capture-metadata.json"

            def verify(body, camera_request):
                definition.write_text(json.dumps(body))
                file = {"bytes": definition.stat().st_size, "sha256": ops.sha256(definition)}
                relative = "dashboards/service.json"
                metadata.write_text(json.dumps({"approvalSha256": approval_sha, "request": camera_request,
                                                "terminalSelection": {"proofSha256": ops.sha256(report)},
                                                "fileBindings": {relative: file}}))
                entries = [{"kind": "dashboard-definition", "path": relative, "dashboard": DASHBOARDS[0], **file},
                           {"kind": "release-metadata", "path": "dashboards/capture-metadata.json"}]
                window._verify_camera_binding(request, root, entries)

            verify(expected_definition, canonical_request)
            with self.assertRaisesRegex(ops.OperationError, "approved camera"):
                verify(expected_definition, {**canonical_request, "account": "999900001111"})
            with self.assertRaisesRegex(ops.OperationError, "signed definition"):
                verify({"widgets": [{"type": "metric", "x": 2}]}, canonical_request)


class ProtectedS3StandIn:
    account = ACCOUNT

    def __init__(self):
        self.objects = {}
        self.log = []
        self.policy_intact = True

    def aws(self, service, command, *args, **options):
        def flag(name):
            return args[args.index(name) + 1]

        if service == "kms" and command == "describe-key":
            return {"KeyMetadata": {"Arn": flag("--key-id"), "KeyState": "Enabled"}}
        if service != "s3api":
            raise AssertionError((service, command))
        bucket = flag("--bucket")
        if flag("--expected-bucket-owner") != self.account:
            raise AssertionError("owner missing")
        if command == "get-bucket-versioning":
            return {"Status": "Enabled"}
        if command == "get-bucket-policy":
            deny = {"Effect": "Deny", "Principal": "*", "Resource": [f"arn:aws:s3:::{bucket}/windows/*"]}
            return {"Policy": json.dumps({"Statement": [
                {**deny, "Sid": "RequireCreateOnlyPipelineWrites", "Action": "s3:PutObject",
                 "Condition": {"Null": {"s3:if-none-match": "true"},
                               "Bool": {"s3:ObjectCreationOperation": "true"}}},
                {**deny, "Sid": "ProtectApprovedPipelineObjects", "Action": ["s3:DeleteObject", "s3:DeleteObjectVersion"]},
            ] if self.policy_intact else []})}
        key = flag("--key")
        self.log.append((command, key))
        if command == "put-object":
            if key in self.objects:
                raise ops.AwsCommandError("PreconditionFailed")
            data = Path(flag("--body")).read_bytes()
            checksum = base64.b64encode(hashlib.sha256(data).digest()).decode()
            if (flag("--if-none-match"), flag("--checksum-sha256"), flag("--ssekms-key-id")) != ("*", checksum, KMS):
                raise AssertionError("unprotected object upload")
            self.objects[key] = data
            return {}
        if command == "head-object":
            checksum = base64.b64encode(hashlib.sha256(self.objects[key]).digest()).decode()
            return {"ContentLength": len(self.objects[key]), "ChecksumSHA256": checksum,
                    "ChecksumType": "FULL_OBJECT", "ServerSideEncryption": "aws:kms", "SSEKMSKeyId": KMS,
                    "VersionId": "v1"}
        if command == "get-object" and flag("--version-id") == "v1":
            Path(args[-1]).write_bytes(self.objects[key])
            return {}
        raise AssertionError((service, command))


class ProtectedPublicationTest(unittest.TestCase):
    def setUp(self):
        temporary = TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.directory = Path(temporary.name).resolve()
        self.cloud = ProtectedS3StandIn()
        self.provider = window.AwsWindowProvider.__new__(window.AwsWindowProvider)
        self.provider.target = self.cloud
        files = []
        for name, body in (("artifact.txt", b"durable test evidence"), ("archive-manifest.json", b"seal")):
            path = self.directory / name
            path.write_bytes(body)
            files.append((readback.ArchiveObject(f"windows/{COMMIT}/{RUN}/{name}",
                                                hashlib.sha256(body).hexdigest(), len(body)), path))
        records = tuple(record for record, _ in reversed(files))
        acceptance = core.ArchiveAcceptance(core.RetirementTarget(ACCOUNT, COMMIT), PROTECTED.archive_bucket,
                                            KMS, records[0].sha256)
        archive = readback.ReviewedArchive(acceptance, records, RUN, "succeeded")
        self.bundle = window.PreparedArchive(archive, {}, tuple(files), {})

    def test_existing_matching_artifact_is_checked_before_manifest_and_recoverable(self):
        object_key = self.bundle.files[0][0].key
        manifest_key = self.bundle.files[1][0].key
        self.cloud.objects[object_key] = self.bundle.files[0][1].read_bytes()
        self.provider.publish_archive(self.bundle)
        self.assertEqual(self.cloud.log, [("put-object", object_key), ("head-object", object_key),
                                         ("put-object", manifest_key)])
        self.provider.verify_archive(self.bundle.reviewed)

    def test_existing_different_artifact_never_publishes_manifest(self):
        self.cloud.objects[self.bundle.files[0][0].key] = b"different bytes"
        with self.assertRaisesRegex(ops.OperationError, "differs from its accepted"):
            self.provider.publish_archive(self.bundle)
        self.assertNotIn(self.bundle.files[1][0].key, self.cloud.objects)

    def test_missing_object_policy_never_writes(self):
        self.cloud.policy_intact = False
        with self.assertRaisesRegex(ops.OperationError, "lacks create-only"):
            self.provider.publish_archive(self.bundle)
        self.assertEqual(self.cloud.objects, {})

    def test_remote_attempt_is_create_once_and_verified_by_version(self):
        before = core.Inventory(ACCOUNT, PROTECTED, ())
        evidence = {"planSha256": PLAN_SHA, "status": "APPLY_UNKNOWN"}
        self.provider.claim_attempt(self.bundle, self.directory, evidence, before)
        attempt_key = f"windows/{COMMIT}/{RUN}/{window.ATTEMPT}"
        saved = self.cloud.objects[attempt_key]
        with TemporaryDirectory(dir=self.directory) as second:
            with self.assertRaisesRegex(ops.OperationError, "already exists"):
                self.provider.claim_attempt(self.bundle, Path(second), evidence, before)
        with TemporaryDirectory(dir=self.directory) as read:
            self.assertEqual(self.provider.read_attempt(self.bundle, Path(read)), (evidence, before))
        self.assertEqual(self.cloud.objects[attempt_key], saved)


class PhysicalVerificationTest(unittest.TestCase):
    def test_read_only_late_fence_uses_live_pointer_without_reopening_apply_lease(self):
        cloud = CloudStandIn("succeeded")
        signed = approval()
        run = window.observe_window(cloud, signed, "succeeded", now=lambda: NOW, sleep=lambda _: None)
        provider = window.AwsWindowProvider.__new__(window.AwsWindowProvider)
        provider.target = cloud
        later = datetime(2026, 11, 27, 22, tzinfo=timezone.utc)
        with patch.object(window, "_now", return_value=later):
            provider.verify_fence(signed, run, enforce_apply_age=False)
            with self.assertRaisesRegex(ops.OperationError, "recently expired"):
                provider.verify_fence(signed, run)
            cloud.version_pointer = f"{BASE}:8"
            with self.assertRaisesRegex(ops.OperationError, "live window pointer"):
                provider.verify_fence(signed, run, enforce_apply_age=False)

    def test_target_drops_terraform_tracing_and_cloud_commands_capture_output(self):
        args = SimpleNamespace(account=ACCOUNT, profile="scholarchain-project", environment="course")
        harmful = {"TF_LOG": "TRACE", "TF_LOG_CORE": "TRACE", "TF_LOG_PROVIDER": "TRACE",
                   "TF_LOG_PATH": "/tmp/terraform-exposure", "TF_REATTACH_PROVIDERS": "bad-plugin",
                   "TF_ACC_LOG": "TRACE", "AWS_DEBUG": "1", "GIT_DIR": "/tmp/wrong-gate"}
        approved = approval()
        approved.caller_arn = f"arn:aws:iam::{ACCOUNT}:user/local-test"
        with patch.dict(os.environ, harmful):
            provider = window.AwsWindowProvider(args, approved)
        self.assertEqual(set(harmful) & provider.target.env.keys(), set())
        self.assertEqual(provider.target.env["AWS_PROFILE"], "scholarchain-project")
        provider.target.aws = Mock(return_value={"Account": ACCOUNT, "Arn": approved.caller_arn})
        provider.target.tf = Mock(side_effect=["ignored backend output", "default", "ignored apply output"])
        provider.connect(Path("backend.hcl"))
        provider.apply_saved_plan(Path("approved.tfplan"))
        self.assertEqual([call.args[0] for call in provider.target.tf.call_args_list], ["init", "workspace", "apply"])
        self.assertFalse(any(call.kwargs.get("live_output", False) for call in provider.target.tf.call_args_list))

    def test_exact_service_and_autoscaling_capacity_reach_zero(self):
        provider = window.AwsWindowProvider.__new__(window.AwsWindowProvider)
        provider.target = SimpleNamespace(account=ACCOUNT, aws=Mock())
        arn = f"arn:aws:ecs:us-east-2:{ACCOUNT}:service/scholarchain-course-runtime/graph"
        cluster = {"clusters": [{"clusterName": "scholarchain-course-runtime", "status": "ACTIVE",
                                 "runningTasksCount": 0, "pendingTasksCount": 0}], "failures": []}
        inventory = {"serviceArns": [arn]}
        service = {"services": [{"serviceArn": arn, "desiredCount": 0, "runningCount": 0, "pendingCount": 0}],
                   "failures": []}
        limits = {"ScalableTargets": [{"ResourceId": "service/scholarchain-course-runtime/graph",
                                     "MinCapacity": 0, "MaxCapacity": 0}]}
        provider.target.aws.side_effect = [cluster, inventory, service, limits]
        provider.verify_capacity({"graph"})
        limits["ScalableTargets"][0]["MaxCapacity"] = 1
        provider.target.aws.side_effect = [cluster, inventory, service, limits]
        with self.assertRaisesRegex(ops.OperationError, "limits are not both zero"):
            provider.verify_capacity({"graph"})

    def test_companion_status_refuses_a_symlink_planted_in_staging(self):
        # P14-SWEEP-INFRA item 4: the status write must never follow a planted link out of staging.
        for planted in ("file", "directory"):
            with self.subTest(planted=planted), TemporaryDirectory() as temporary:
                root = Path(temporary).resolve()
                request = SimpleNamespace(approval=approval(), archive_dir=root / "scripts/target/evidence" / COMMIT / RUN)
                source = root / "scripts/target/staging" / COMMIT / RUN
                source.mkdir(parents=True)
                outside = root / "outside"
                outside.mkdir()
                victim = outside / "companion-status.json"
                victim.write_text("keep")
                if planted == "file":
                    (source / "grading").mkdir()
                    (source / window.COMPANION_STATUS).symlink_to(victim)
                else:
                    (source / "grading").symlink_to(outside, target_is_directory=True)

                def companions(_request, _outcome, _source, statuses=None):
                    statuses.append({"path": "grading/smoke.json", "status": "missing"})
                    return []

                provider = window.AwsWindowProvider.__new__(window.AwsWindowProvider)
                with patch.object(window.ops, "ROOT", root), patch.object(window.release_tools, "ROOT", root), \
                        patch.object(window, "_companion_evidence", side_effect=companions), \
                        patch.object(window.subprocess, "run") as camera:
                    with self.assertRaisesRegex(ops.OperationError, "symbolic link"):
                        provider.capture_archive(request, "succeeded", {})
                camera.assert_not_called()
                self.assertEqual(victim.read_text(), "keep")

    def test_camera_wrapper_builds_fixed_argv_and_proof_before_sealing(self):
        with TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            destination = root / "scripts/target/evidence" / COMMIT / RUN
            request = SimpleNamespace(approval=approval(), archive_dir=destination, extra_evidence=(),
                                      capture_start="2026-11-24T21:25:00Z", capture_end=DEADLINE,
                                      dashboard_hashes=root / "dashboard-hashes.json",
                                      load_balancer=None, human_gate="docs/agent-runs/phase-13/human-gate.md")
            provider = window.AwsWindowProvider.__new__(window.AwsWindowProvider)
            provider.target = SimpleNamespace(account=ACCOUNT, profile="scholarchain-project", env={"GIT_DIR": "ignored"})
            cloud = CloudStandIn("not-started")
            proof = window.observe_window(cloud, request.approval, "not-started", now=lambda: NOW, sleep=lambda _: None)
            expected_source = root / "scripts/target/staging" / COMMIT / RUN

            def camera(argv, **kwargs):
                self.assertEqual(argv[:2], ["bash", "scripts/capture-dashboards.sh"])
                self.assertIn("--emr-from-terminal", argv)
                for name, value in (("--dashboard-hashes", str(request.dashboard_hashes)),
                                    ("--state-machine-version-arn", VERSION), ("--launch-by", DEADLINE)):
                    self.assertEqual(argv[argv.index(name) + 1], value)
                self.assertNotIn("GIT_DIR", kwargs["env"])
                path = Path(argv[argv.index("--terminal-proof") + 1])
                self.assertEqual(path.parent, expected_source)
                self.assertEqual(json.loads(path.read_bytes())["awsStatus"], "NEVER_STARTED")
                return SimpleNamespace(returncode=0, stdout=json.dumps({"source": str(expected_source),
                                                                       "artifacts": []}).encode())

            with patch.object(window.ops, "ROOT", root), patch.object(window.release_tools, "ROOT", root), \
                    patch.object(window.subprocess, "run", side_effect=camera):
                provider.capture_archive(request, "not-started", proof)
                assets = window.release_tools.verify_archive(destination, None)
                self.assertEqual(assets["outcome"], "not-started")


if __name__ == "__main__":
    unittest.main()
