"""Offline tests for a signed, bounded course experiment stage."""

from contextlib import redirect_stderr, redirect_stdout
from copy import deepcopy
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
import hashlib
from io import StringIO
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch


ROOT = Path(__file__).resolve().parents[2]
COMMIT = "a" * 40
ACCOUNT = "123456789012"
PROFILE = "local-test-course"
MAIN = "e" * 40
MACHINE = f"arn:aws:states:us-east-2:{ACCOUNT}:stateMachine:scholarchain-course-bounded-pipeline"
VERSION = f"{MACHINE}:71"
RUN = "baseline-spark-example"
RUN_GATE = "docs/agent-runs/phase-14/human-gate.md"
EXPERIMENT_GATE = "docs/agent-runs/phase-15/human-gate.md"
COMMITTED_MANIFEST = f"docs/agent-runs/phase-15/approved/{RUN}.json"
PLAN = b"test saved plan representation"
INVENTORY = "b" * 64
SAMPLE_SHA = "60070d172bf81e6afc44d8d1678e8a2ccb330a1713764cac1c21dca37c06a30f"
OBSERVED_START = "2026-11-24T23:37:00Z"
REMOTE_START = "2026-11-24T23:37:10Z"
REMOTE_END = "2026-11-24T23:38:00Z"
OBSERVED_END = "2026-11-24T23:38:05Z"


def digest(data):
    return hashlib.sha256(data).hexdigest()


def manifest(deploy_digest="c" * 64):
    return {
        "schemaVersion": 1, "state": "APPROVED", "experimentId": "A", "mode": "spark-j09",
        "commit": COMMIT, "region": "us-east-2", "environment": "course", "account": ACCOUNT,
        "profile": PROFILE, "runId": RUN, "stateMachineArn": MACHINE,
        "dataset": {"snapshot": "sample-pinned", "inputSha256": INVENTORY},
        "limits": {"instanceType": "m5.xlarge", "workflowSeconds": 3420, "pollSeconds": 3900,
                   "maxCostUsd": "1.50"},
        "planSha256": digest(PLAN), "deploymentReceiptSha256": deploy_digest,
    }


def definition(*, hadoop=False):
    def catches(destination):
        return [{"ErrorEquals": ["States.ALL"], "Next": destination}]

    def choice(destination, default="TerminateFailed"):
        return {"Type": "Choice", "Choices": [{"Condition": "{% true %}", "Next": destination}],
                "Default": default}

    def asset(index):
        verified = choice(f"VerifiedAsset{index}", f"InvalidAsset{index}")
        verified["Choices"][0]["Condition"] = (
            "{% $states.input.ContentLength > 0 and $states.input.ContentLength <= 1048576 "
            "and $states.input.ChecksumType = 'FULL_OBJECT' "
            "and $states.input.ChecksumSHA256 = '" + "a" * 43 + "=' %}"
        )
        return {"StartAt": f"HeadAsset{index}", "States": {
            f"HeadAsset{index}": {"Type": "Task", "Resource": "arn:aws:states:::aws-sdk:s3:headObject",
                                  "Arguments": {"ChecksumMode": "ENABLED"}, "Next": f"VerifyAsset{index}"},
            f"VerifyAsset{index}": verified,
            f"VerifiedAsset{index}": {"Type": "Succeed"}, f"InvalidAsset{index}": {"Type": "Fail"},
        }}

    def task(resource, next_state, on_error="TerminateFailed"):
        result = {"Type": "Task", "Resource": resource, "Next": next_state, "Catch": catches(on_error)}
        if resource.startswith("arn:aws:states:::elasticmapreduce:"):
            result["Arguments"] = {"ClusterId": "{% $clusterId %}"}
        return result

    stage = "RunBoundedHadoop" if hadoop else "RunSpark"
    step_resource = "arn:aws:states:::elasticmapreduce:addStep.sync"
    head_resource = "arn:aws:states:::aws-sdk:s3:headObject"
    result = {
        "StartAt": "ValidateRequest", "TimeoutSeconds": 3420,
        "States": {
            "ValidateRequest": choice("UseRequest", "InvalidRequest"),
            "InvalidRequest": {"Type": "Fail"}, "InvalidInput": {"Type": "Fail"},
            "UseRequest": {"Type": "Pass", "Next": "HeadBoundedInput" if hadoop else "CheckReleaseArtifacts"},
            "CheckReleaseArtifacts": {"Type": "Parallel", "Branches": [asset(index) for index in range(3 if hadoop else 2)],
                                      "Next": "CreateCluster", "Catch": catches("InvalidInput")},
            "CreateCluster": {
                "Type": "Task", "Resource": "arn:aws:states:::elasticmapreduce:createCluster",
                "Next": "DescribeCluster", "Catch": catches("CreationUnconfirmed"),
                "Assign": {"clusterId": "{% $states.result.ClusterId %}"}, "Output": "{% $states.result %}",
                "Arguments": {
                    "Applications": [{"Name": "Hadoop" if hadoop else "Spark"}],
                    "ReleaseLabel": "emr-7.14.0" if hadoop else "emr-spark-8.2.0",
                    "AutoTerminationPolicy": {"IdleTimeout": 300},
                    "StepConcurrencyLevel": 1,
                    "Instances": {
                        "TerminationProtected": False,
                        "InstanceGroups": [
                            {"InstanceRole": role, "InstanceCount": 1, "InstanceType": "m5.xlarge",
                             "Name": name, "Market": "ON_DEMAND"}
                            for role, name in (("MASTER", "Primary"), ("CORE", "Core"))
                        ],
                    },
                },
            },
            "CreationUnconfirmed": {"Type": "Fail"},
            "DescribeCluster": (task("arn:aws:states:::aws-sdk:emr:describeCluster", "CheckCluster")
                                | {"Arguments": {"ClusterId": "{% $clusterId %}"}}),
            "CheckCluster": choice(stage),
            **{name: task("arn:aws:states:::elasticmapreduce:terminateCluster.sync", next_state,
                          "CleanupUnconfirmed") | {"Arguments": {"ClusterId": "{% $clusterId %}"}}
               for name, next_state in (("TerminateSucceeded", "ReportSuccess"),
                                        ("TerminateFailed", "PipelineFailed"))},
            "ReportSuccess": {"Type": "Pass", "End": True},
            "PipelineFailed": {"Type": "Fail"}, "CleanupUnconfirmed": {"Type": "Fail"},
        },
    }
    if hadoop:
        result["States"].update({
            "HeadBoundedInput": task(head_resource, "CheckInputSize", "InvalidInput"),
            "CheckInputSize": {"Type": "Choice", "Choices": [{"Condition": (
                "{% $states.input.ContentLength = 12587 and $states.input.ChecksumType = 'FULL_OBJECT' "
                "and $states.input.ChecksumSHA256 = 'YAcNFyv4Hmr8RNjRZ46KLMszChcTdkysHCHco3wGow8=' %}"
            ), "Next": "CheckReleaseArtifacts"}], "Default": "InvalidInput"},
            "RunBoundedHadoop": task(step_resource, "HeadPublicationSeal"),
            "HeadPublicationSeal": task(head_resource, "CheckPublicationSeal"),
            "CheckPublicationSeal": choice("TerminateSucceeded"),
        })
        result["States"]["HeadBoundedInput"]["Arguments"] = {"ChecksumMode": "ENABLED"}
    else:
        result["States"].update({
            "RunSpark": task(step_resource, "ListSparkExports"),
            "ListSparkExports": task("arn:aws:states:::aws-sdk:s3:listObjectsV2", "CheckSparkExport"),
            "CheckSparkExport": choice("RecordSparkExport"),
            "RecordSparkExport": {"Type": "Pass", "Next": "HeadSparkSeal"},
            "HeadSparkSeal": task(head_resource, "CheckSparkSeal"),
            "CheckSparkSeal": choice("TerminateSucceeded"),
        })
    return result


@dataclass
class Protocol:
    approval: dict
    definition: dict
    calls: list

    def target(self, args):
        self.calls.append(("target", args.profile, args.account))
        self.profile, self.account, self.environment = args.profile, args.account, args.environment
        self.env = {}
        return self

    def identify(self):
        self.calls.append(("identify", self.profile, self.account))

    def aws(self, *args):
        self.calls.append(args)
        return {
            "stateMachineArn": VERSION, "type": "STANDARD", "status": "ACTIVE",
            "roleArn": self.approval["roleArn"], "revisionId": "fixture-revision",
            "definition": json.dumps(self.definition),
        }


class CourseExperimentTest(unittest.TestCase):
    def setUp(self):
        local = tempfile.TemporaryDirectory()
        self.addCleanup(local.cleanup)
        self.root = Path(local.name).resolve()
        self.plan = self.root / "prepared-run.tfplan"
        self.deployment = self.root / "deployment.json"
        self.manifest = self.root / "candidate.json"
        self.output = self.root / "scripts/target/experiments" / COMMIT / RUN
        self.plan.write_bytes(PLAN)

    def test_public_offline_entry_point_checks_fields_without_a_profile_or_git(self):
        self.manifest.write_text(json.dumps(manifest()))
        result = subprocess.run(
            ["bash", str(ROOT / "scripts/run-experiment.sh"), "--course", "--manifest",
             str(self.manifest), "--validate-only"], cwd=self.root, text=True,
            capture_output=True, timeout=10, env={"PATH": os.defpath},
        )
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn(digest(self.manifest.read_bytes()), result.stdout)
        self.assertFalse(self.output.exists())

    def run_adapter(self, *, adjust_manifest=None, adjust_definition=None, approval=None, failure=False,
                    dirty=False, run_cost="1.50", pipeline_output=True, hadoop=False,
                    committed=True, moved_cost=None, submission=None, race_service=None,
                    hide_trace=False):
        from scripts.lib import course_experiment as adapter

        workflow = definition(hadoop=hadoop)
        binding = {"mode": "spark-j09", "revision": COMMIT, "snapshotLabel": "sample-pinned",
                   "curatedBucket": "fixture-curated", "logBucket": "fixture-logs",
                   "graphBucket": "fixture-graph", "hadoopRunId": "sample-hadoop",
                   "hadoopJ09RunId": "run:" + "d" * 32, "j09ManifestSha256": "e" * 64,
                   "inputInventorySha256": INVENTORY, "startYear": 2001, "endYear": 2025}
        if hadoop:
            binding = {key: binding[key] for key in ("mode", "revision", "snapshotLabel",
                                                    "curatedBucket", "logBucket")}
            binding["mode"] = "hadoop-j09"
        if adjust_definition:
            adjust_definition(workflow)
        workflow_receipt = {
            "arn": MACHINE, "versionArn": VERSION, "binding": binding,
            "roleArn": f"arn:aws:iam::{ACCOUNT}:role/scholarchain-course-bounded-pipeline",
            "revisionId": "fixture-revision", "definitionSha256": digest(json.dumps(
                workflow, sort_keys=True, separators=(",", ":"),
            ).encode()),
        }
        self.deployment.write_text(json.dumps({
            "account": ACCOUNT, "region": "us-east-2", "environment": "course", "commit": COMMIT,
            "planSha256": digest(PLAN), "operation": "foundation", "status": "WORKFLOW_VERIFIED",
            "workflow": workflow_receipt,
        }))
        candidate = manifest(digest(self.deployment.read_bytes()))
        if hadoop:
            candidate["mode"] = "hadoop-j09"
            candidate["dataset"]["inputSha256"] = SAMPLE_SHA
        if adjust_manifest:
            adjust_manifest(candidate)
        self.manifest.write_text(json.dumps(candidate))
        raw = self.manifest.read_bytes()
        signed_manifest = approval if approval is not None else digest(raw)
        gate_reads = []
        protocol = Protocol(workflow_receipt, workflow, [])

        def git(*args):
            self.assertNotIn("GIT_DIR", os.environ)
            if args == ("rev-parse", "refs/heads/main^{commit}"):
                return MAIN
            if args == ("merge-base", "--is-ancestor", COMMIT, MAIN):
                return ""
            if args == ("ls-tree", MAIN, "--", COMMITTED_MANIFEST):
                stored = raw if committed else raw + b"\n"
                oid = hashlib.sha1(f"blob {len(stored)}\0".encode() + stored).hexdigest()
                return f"100644 blob {oid}\t{COMMITTED_MANIFEST}"
            if args in (("show", f"{MAIN}:{EXPERIMENT_GATE}"), ("show", f"refs/heads/main:{EXPERIMENT_GATE}")):
                return f"APPROVED-EXPERIMENT-MANIFEST-SHA256: {signed_manifest}\n"
            if args in (("show", f"{MAIN}:{RUN_GATE}"), ("show", f"refs/heads/main:{RUN_GATE}")):
                limit = run_cost
                if moved_cost is not None and gate_reads and args[1].startswith("refs/heads/main:"):
                    limit = moved_cost
                gate_reads.append(args[1])
                fields = {
                    "APPROVED-COMMIT": COMMIT, "APPROVED-ENVIRONMENT": "course",
                    "APPROVED-RUN-ID": RUN, "APPROVED-AWS-ACCOUNT": ACCOUNT,
                    "APPROVED-AWS-PROFILE": PROFILE, "APPROVED-STATE-MACHINE-ARN": MACHINE,
                    "APPROVED-STATE-MACHINE-VERSION-ARN": VERSION, "APPROVED-RUN-LIMIT-USD": limit,
                    "COST-ESTIMATE-USD": "1.00", "BUDGET-REMAINING-USD": "3.00",
                    "APPROVED-PLAN-SHA256": digest(PLAN),
                    "APPROVED-DEPLOYMENT-RECEIPT-SHA256": digest(self.deployment.read_bytes()),
                }
                return "\n".join(f"{key}: {value}" for key, value in fields.items())
            self.fail(f"unscoped Git read: {args}")

        def pipeline(args, target, *, gate_commit=None, launch_trace_header=None):
            self.assertIs(target, protocol)
            self.assertEqual("us-east-2", candidate["region"])
            self.assertEqual((RUN, MACHINE, RUN_GATE, candidate["limits"]["pollSeconds"], False),
                             (args.run_id, args.state_machine_arn, args.human_gate,
                              args.wait_seconds, args.resume))
            self.assertEqual(PLAN, args.plan.read_bytes())
            self.assertNotEqual(self.plan, args.plan)
            self.assertEqual(self.deployment.read_bytes(), args.deployment_receipt.read_bytes())
            self.assertNotEqual(self.deployment, args.deployment_receipt)
            protocol.calls.append(("launch", RUN))
            if moved_cost is not None:
                kwargs = {"gate_commit": gate_commit} if gate_commit else {}
                accepted = adapter.ops.approved_run(args, target, COMMIT, **kwargs)
                protocol.calls.append(("cost", accepted[0]["approvedLimitUsd"]))
            now = datetime.now(timezone.utc)
            cloud_start = now - timedelta(hours=2) if submission else now
            cloud_stop = cloud_start + timedelta(minutes=1) if submission else now
            trace = launch_trace_header
            if race_service is not None:
                # Both launchers saw absence and received the same idempotent start result.
                cloud_start = datetime.fromisoformat(REMOTE_START)
                cloud_stop = datetime.fromisoformat(REMOTE_END)
                race_service.setdefault("trace", launch_trace_header)
                trace = race_service["trace"]
                protocol.calls.append(("requested-trace", launch_trace_header))
            report = {
                "account": ACCOUNT, "commit": COMMIT, "environment": "course", "region": "us-east-2",
                "runId": RUN, "stateMachineArn": MACHINE, "stateMachineVersionArn": VERSION,
                "status": "FAILED" if failure else "SUCCEEDED",
                "awsStatus": "FAILED" if failure else "SUCCEEDED",
                "executionArn": MACHINE.replace(":stateMachine:", ":execution:") + ":" + RUN,
                "startedAt": cloud_start.isoformat(), "stoppedAt": cloud_stop.isoformat(),
                "output": {"clusterId": "j-TEST", "logUri": "s3://fixture-logs/emr/j-TEST/",
                           "manifestS3Uri": "s3://fixture-graph/fixture/manifest.json"},
            }
            if submission:
                report["submission"] = submission
            if trace and not hide_trace:
                report["traceHeader"] = trace
            if pipeline_output:
                args.receipt.write_text(json.dumps(report))
            if failure:
                raise adapter.ops.OperationError("fixture failure")

        stdout, stderr = StringIO(), StringIO()
        cmd = ["--manifest", str(self.manifest), "--execute", "--run-gate", RUN_GATE,
               "--plan", str(self.plan), "--deployment-receipt", str(self.deployment)]
        with redirect_stdout(stdout), redirect_stderr(stderr), patch.object(adapter.ops, "git", git), \
                patch.object(adapter.release, "ROOT", self.root), \
                patch.object(adapter.release, "clean_commit", **(
                    {"side_effect": adapter.release.ReleaseError("dirty working tree")} if dirty
                    else {"return_value": COMMIT}
                )), patch.object(adapter.ops, "Target", protocol.target), \
                patch.object(adapter.ops, "pipeline", pipeline), patch.dict(os.environ, {"GIT_DIR": "fixture"}), \
                patch.object(adapter, "utc_stamp", **(
                    {"side_effect": [OBSERVED_START, OBSERVED_END]} if race_service is not None
                    else {"wraps": adapter.utc_stamp}
                )):
            code = adapter.main(cmd)
            self.assertEqual("fixture", os.environ["GIT_DIR"])
        return code, stderr.getvalue(), protocol.calls

    def test_signed_run_records_success_and_cannot_be_dispatched_twice(self):
        code, error, calls = self.run_adapter()
        self.assertEqual(0, code, error)
        self.assertEqual(("launch", RUN), calls[-1])
        attempt = json.loads((self.output / "attempt.json").read_bytes())
        final = self.output / "result.json"
        receipt = final.read_bytes()
        result = json.loads(receipt)
        self.assertEqual("STARTED", attempt["status"])
        self.assertEqual("SUCCEEDED", result["status"])
        self.assertEqual((COMMIT, "us-east-2"), (result["commit"], result["region"]))
        self.assertEqual(3900, result["limits"]["pollSeconds"])
        self.assertLessEqual(datetime.fromisoformat(result["startedAt"]),
                             datetime.fromisoformat(result["endedAt"]))
        self.assertEqual("j-TEST", result["metricLocations"]["emr"]["dimensions"]["JobFlowId"])
        self.assertEqual(digest((self.output / "pipeline.json").read_bytes()),
                         result["pipelineReceiptSha256"])
        self.assertNotEqual(0, self.run_adapter()[0])
        self.assertEqual(receipt, final.read_bytes())

    def test_current_hadoop_sample_is_a_distinct_bound_stage(self):
        code, error, calls = self.run_adapter(hadoop=True)
        self.assertEqual(0, code, error)
        self.assertIn(("launch", RUN), calls)
        result = json.loads((self.output / "result.json").read_bytes())
        self.assertEqual("hadoop-j09", result["mode"])

    def test_failed_pipeline_records_terminal_and_metric_evidence(self):
        code, error, calls = self.run_adapter(failure=True)
        self.assertNotEqual(0, code, error)
        self.assertIn(("launch", RUN), calls)
        result = json.loads((self.output / "result.json").read_bytes())
        self.assertEqual(("FAILED", "FAILED"), (result["status"], result["pipelineStatus"]))
        self.assertEqual("s3://fixture-logs/emr/j-TEST/", result["metricLocations"]["logS3Uri"])

    def test_return_without_a_downstream_receipt_remains_a_failed_attempt(self):
        code, _, calls = self.run_adapter(pipeline_output=False)
        self.assertNotEqual(0, code)
        self.assertIn(("launch", RUN), calls)
        result = json.loads((self.output / "result.json").read_bytes())
        self.assertEqual("FAILED", result["status"])
        self.assertIsNone(result["pipelineReceiptSha256"])

    def test_gate_mismatch_dirty_checkout_and_excess_run_limit_never_dispatch(self):
        for options in ({"approval": "0" * 64}, {"dirty": True}, {"run_cost": "1.51"}):
            with self.subTest(options=options):
                code, _, calls = self.run_adapter(**options)
                self.assertNotEqual(0, code)
                self.assertNotIn(("launch", RUN), calls)
                self.assertNotIn(("identify", PROFILE, ACCOUNT), calls)
                self.assertFalse(self.output.exists())

    def test_main_moving_to_a_higher_run_budget_cannot_raise_this_attempt_limit(self):
        code, error, calls = self.run_adapter(moved_cost="1.75")
        self.assertEqual(0, code, error)
        self.assertIn(("cost", "1.50"), calls)
        self.assertNotIn(("cost", "1.75"), calls)

    def test_even_a_signed_digest_cannot_authorize_bytes_absent_from_the_committed_manifest(self):
        code, _, calls = self.run_adapter(committed=False)
        self.assertNotEqual(0, code)
        self.assertEqual([], calls)
        self.assertFalse(self.output.exists())

    def test_existing_result_uses_earlier_cloud_times_and_is_not_a_fresh_success(self):
        code, _, _ = self.run_adapter(submission="EXISTING")
        self.assertNotEqual(0, code)
        receipt = json.loads((self.output / "pipeline.json").read_bytes())
        result = json.loads((self.output / "result.json").read_bytes())
        self.assertEqual("EXISTING_EXECUTION", result["status"])
        self.assertEqual(datetime.fromisoformat(receipt["startedAt"]),
                         datetime.fromisoformat(result["startedAt"]))
        self.assertEqual(datetime.fromisoformat(receipt["stoppedAt"]),
                         datetime.fromisoformat(result["endedAt"]))
        self.assertLess(datetime.fromisoformat(result["endedAt"]),
                        datetime.fromisoformat(result["attemptStartedAt"]))

    def test_ambiguous_submission_stays_in_reconciliation_after_terminal_readback(self):
        code, _, _ = self.run_adapter(submission="RECONCILE")
        self.assertNotEqual(0, code)
        result = json.loads((self.output / "result.json").read_bytes())
        self.assertEqual("RECONCILE_REQUIRED", result["status"])

    def test_only_first_isolated_launcher_owns_same_idempotent_start(self):
        shared_service = {}
        winning, error, first_calls = self.run_adapter(race_service=shared_service)
        self.assertEqual(0, winning, error)
        first = json.loads((self.output / "result.json").read_bytes())
        self.root = self.root / "second-checkout"
        self.root.mkdir()
        self.output = self.root / "scripts/target/experiments" / COMMIT / RUN
        losing, _, second_calls = self.run_adapter(race_service=shared_service)
        second = json.loads((self.output / "result.json").read_bytes())
        requested = [call[1] for calls in (first_calls, second_calls)
                     for call in calls if call[0] == "requested-trace"]
        self.assertEqual(2, len(set(requested)))
        self.assertNotEqual(0, losing)
        self.assertEqual("SUCCEEDED", first["status"])
        self.assertEqual("UNATTRIBUTED_EXECUTION", second["status"])
        self.assertEqual((first["startedAt"], first["endedAt"]), (second["startedAt"], second["endedAt"]))
        self.assertEqual(first["pipelineTraceHeader"], second["pipelineTraceHeader"])

    def test_missing_describe_trace_preserves_times_without_fresh_success(self):
        code, _, _ = self.run_adapter(hide_trace=True)
        self.assertNotEqual(0, code)
        result = json.loads((self.output / "result.json").read_bytes())
        self.assertEqual("UNATTRIBUTED_EXECUTION", result["status"])
        self.assertTrue(result["startedAt"] and result["endedAt"])
        self.assertIsNone(result["pipelineTraceHeader"])

    def test_pipeline_uses_trace_header_without_changing_the_execution_input(self):
        from scripts.tests import test_phase12_ops as fixture

        run = "trace-experiment"
        execution = fixture.MACHINE.replace(":stateMachine:", ":execution:") + ":" + run
        trace = "Root=1-6553f100-" + "a" * 24 + ";Parent=" + "b" * 16 + ";Sampled=0"
        target = fixture.operator()
        test_case = fixture.Phase12OpsTests()
        test_case.root = self.root
        args = test_case.bounded(run, target)
        test_case.approval_fixture(args, target, [
            {"executionArn": execution, "startDate": REMOTE_START},
            {"status": "SUCCEEDED", "startDate": REMOTE_START, "stopDate": REMOTE_END,
             "traceHeader": trace, "output": json.dumps(fixture.pipeline_output(run))},
        ])
        with (patch.object(fixture.ops, "clean_commit", return_value=fixture.COMMIT),
              patch.object(fixture.ops, "git", return_value=fixture.pipeline_gate(run))):
            fixture.ops.pipeline(args, target, launch_trace_header=trace)
        start = [call.args for call in target.aws.call_args_list if call.args[1] == "start-execution"]
        self.assertEqual([("stepfunctions", "start-execution", "--state-machine-arn", fixture.VERSION,
                           "--name", run, "--input", '{"runId":"trace-experiment"}', "--trace-header", trace)],
                         start)
        self.assertEqual(trace, json.loads(args.receipt.read_bytes())["traceHeader"])

    def test_signed_over_capacity_or_wrong_input_still_never_dispatches(self):
        def stretch(document):
            document["States"]["CreateCluster"]["Arguments"]["Instances"]["InstanceGroups"][1][
                "InstanceCount"
            ] = 2

        code, _, calls = self.run_adapter(adjust_definition=stretch)
        self.assertNotEqual(0, code)
        self.assertNotIn(("launch", RUN), calls)
        result = json.loads((self.output / "result.json").read_bytes())
        self.assertEqual("FAILED", result["status"])

    def test_signed_second_cluster_creation_is_rejected_before_dispatch(self):
        def bypass(document):
            states = document["States"]
            states["CreateMore"] = dict(states["CreateCluster"])

        code, _, calls = self.run_adapter(adjust_definition=bypass)
        self.assertNotEqual(0, code)
        self.assertNotIn(("launch", RUN), calls)

    def test_signed_workflow_timeout_cannot_exceed_manifest(self):
        code, _, calls = self.run_adapter(adjust_definition=lambda value: value.update(TimeoutSeconds=3421))
        self.assertNotEqual(0, code)
        self.assertNotIn(("launch", RUN), calls)

    def test_stage_must_bind_the_deployed_dataset_not_a_manifest_claim(self):
        code, _, calls = self.run_adapter(adjust_manifest=lambda value: value["dataset"].update(
            inputSha256="0" * 64,
        ))
        self.assertNotEqual(0, code)
        self.assertNotIn(("launch", RUN), calls)

    def test_invalid_schema_refuses_dispatch(self):
        for changes in ({"unexpected": "arg"}, {"region": "us-west-2"}, {"state": "DRAFT"},
                        {"runId": "../fixture"}):
            with self.subTest(changes=changes):
                code, _, calls = self.run_adapter(adjust_manifest=lambda value: value.update(changes))
                self.assertNotEqual(0, code)
                self.assertEqual([], calls)

    SCALING = {"UnitType": "Instances", "MinimumCapacityUnits": 1, "MaximumCapacityUnits": 3,
               "MaximumCoreCapacityUnits": 1, "MaximumOnDemandCapacityUnits": 1}

    TASK_GROUP = {"Name": "SpotTask", "InstanceRole": "TASK", "InstanceType": "m5.xlarge",
                  "InstanceCount": 0, "Market": "SPOT"}

    def scaled(self, document):
        document["States"]["CreateCluster"]["Arguments"]["ManagedScalingPolicy"] = {
            "ComputeLimits": dict(self.SCALING),
        }

    def with_task_group(self, document, **changes):
        document["States"]["CreateCluster"]["Arguments"]["Instances"]["InstanceGroups"].append(
            self.TASK_GROUP | changes)

    def test_burst_runs_only_with_the_exact_spot_scaling_policy_and_records_it(self):
        def burst(value):
            value.update(experimentId="B")
            value["limits"].update(workflowSeconds=10800, pollSeconds=11280)

        def window(document):
            document.update(TimeoutSeconds=10800)

        def scaled_window(document):
            self.scaled(document)
            self.with_task_group(document)
            window(document)

        def no_task_group(document):
            self.scaled(document)
            window(document)

        code, _, calls = self.run_adapter(adjust_manifest=burst, adjust_definition=window)
        self.assertNotEqual(0, code)
        self.assertNotIn(("launch", RUN), calls)
        shutil.rmtree(self.output)
        code, _, calls = self.run_adapter(adjust_manifest=burst, adjust_definition=no_task_group)
        self.assertNotEqual(0, code)
        self.assertNotIn(("launch", RUN), calls)
        for changes in ({"Market": "ON_DEMAND"}, {"InstanceCount": 1}, {"InstanceCount": False},
                        {"InstanceType": "m6g.xlarge"}, {"Name": "Other"}):
            with self.subTest(changes=changes):
                shutil.rmtree(self.output)
                code, _, calls = self.run_adapter(
                    adjust_manifest=burst,
                    adjust_definition=lambda document, changes=changes: (
                        self.scaled(document), self.with_task_group(document, **changes), window(document)))
                self.assertNotEqual(0, code)
                self.assertNotIn(("launch", RUN), calls)
        shutil.rmtree(self.output)
        code, error, calls = self.run_adapter(adjust_manifest=burst, adjust_definition=scaled_window)
        self.assertEqual(0, code, error)
        self.assertIn(("launch", RUN), calls)
        result = json.loads((self.output / "result.json").read_bytes())
        self.assertEqual((1, 1, 2), (result["limits"]["primaryOnDemand"], result["limits"]["coreOnDemand"],
                                    result["limits"]["spotTasks"]))

    def test_fixed_experiment_a_refuses_a_scaling_policy_and_b_refuses_hadoop(self):
        code, _, calls = self.run_adapter(adjust_definition=self.scaled)
        self.assertNotEqual(0, code)
        self.assertNotIn(("launch", RUN), calls)
        code, _, calls = self.run_adapter(adjust_definition=self.with_task_group)
        self.assertNotEqual(0, code)
        self.assertNotIn(("launch", RUN), calls)
        code, _, calls = self.run_adapter(hadoop=True, adjust_manifest=lambda value: value.update(
            experimentId="B"), adjust_definition=self.scaled)
        self.assertNotEqual(0, code)
        self.assertNotIn(("launch", RUN), calls)

    def test_integrated_stages_and_the_b_hadoop_stage_run_at_the_fixed_on_demand_pair(self):
        # P15-T1: the integrated run's stages are their own experiment, and B's Hadoop stage
        # (250,000 works) keeps the fixed pair because only burst Spark adds Spot task nodes.
        for experiment, hadoop in (("integrated", False), ("integrated", True), ("B", True)):
            with self.subTest(experiment=experiment, hadoop=hadoop):
                if self.output.exists():
                    shutil.rmtree(self.output)
                code, error, calls = self.run_adapter(
                    hadoop=hadoop, adjust_manifest=lambda value: value.update(experimentId=experiment))
                self.assertEqual(0, code, error)
                self.assertIn(("launch", RUN), calls)
                result = json.loads((self.output / "result.json").read_bytes())
                self.assertEqual((experiment, 1, 1, 0), (result["experimentId"], result["limits"]["primaryOnDemand"],
                                                         result["limits"]["coreOnDemand"],
                                                         result["limits"]["spotTasks"]))
        for experiment in ("integrated", "B"):
            with self.subTest(refused=experiment):
                shutil.rmtree(self.output)
                code, _, calls = self.run_adapter(
                    hadoop=True, adjust_manifest=lambda value: value.update(experimentId=experiment),
                    adjust_definition=lambda document: (self.scaled(document), self.with_task_group(document)))
                self.assertNotEqual(0, code)
                self.assertNotIn(("launch", RUN), calls)
        shutil.rmtree(self.output)
        code, _, calls = self.run_adapter(adjust_manifest=lambda value: value.update(experimentId="integrated"),
                                          adjust_definition=self.scaled)
        self.assertNotEqual(0, code)
        self.assertNotIn(("launch", RUN), calls)

    def rendered(self, size, mode):
        from scripts.tests.test_bounded_workflow_render import BoundedWorkflowRenderTest, TERRAFORM

        if not TERRAFORM:
            self.skipTest("set SC_TERRAFORM to exercise rendered workflow mutations")
        fixture = BoundedWorkflowRenderTest()
        settings = fixture.settings_for(size, mode)
        timeout = fixture.render(settings, timeout=True)
        candidate = manifest()
        candidate.update(mode=settings["mode"], experimentId="B" if size == "burst" and mode == "spark" else "A")
        candidate["stateMachineArn"] = (
            "arn:aws:states:us-east-2:111122223333:stateMachine:fixture-course-bounded-pipeline"
        )
        candidate["limits"].update(instanceType="m6g.xlarge", workflowSeconds=timeout,
                                   pollSeconds=timeout + 480)
        if mode == "hadoop":
            candidate["dataset"]["inputSha256"] = fixture.LARGE_SHA
        states = fixture.render(settings)
        return fixture, {"StartAt": "ValidateRequest", "TimeoutSeconds": timeout, "States": states}, candidate

    def test_rendered_scaled_and_larger_workflows_are_accepted_and_mutations_refused(self):
        from scripts.lib import course_experiment as adapter

        for size in ("baseline", "integrated", "burst"):
            for mode in ("hadoop", "spark"):
                with self.subTest(size=size, mode=mode):
                    fixture, approved, candidate = self.rendered(size, mode)
                    adapter.validate(json.dumps(candidate | {"stateMachineArn": MACHINE}).encode())
                    adapter.check_fixed_capacity(approved, candidate)
                    expected_scaling = size == "burst" and mode == "spark"
                    for change in ("add", "alter"):
                        changed = deepcopy(approved)
                        cluster = changed["States"]["CreateCluster"]["Arguments"]
                        if expected_scaling and change == "alter":
                            cluster["ManagedScalingPolicy"]["ComputeLimits"]["MaximumCapacityUnits"] = 5
                        elif not expected_scaling and change == "add":
                            self.scaled(changed)
                        elif expected_scaling and change == "add":
                            cluster["Instances"]["InstanceGroups"][1]["Market"] = "SPOT"
                        else:
                            cluster["Instances"]["InstanceGroups"][1]["InstanceCount"] = 2
                        with self.assertRaises(adapter.ops.OperationError):
                            adapter.check_fixed_capacity(changed, candidate)
                    # The task group exists exactly for burst Spark: add it elsewhere, drop it there.
                    changed = deepcopy(approved)
                    groups = changed["States"]["CreateCluster"]["Arguments"]["Instances"]["InstanceGroups"]
                    if expected_scaling:
                        del groups[2]
                    else:
                        groups.append(self.TASK_GROUP | {"InstanceType": "m6g.xlarge"})
                    with self.assertRaises(adapter.ops.OperationError):
                        adapter.check_fixed_capacity(changed, candidate)
                    over = deepcopy(approved)
                    over["TimeoutSeconds"] += 1
                    with self.assertRaises(adapter.ops.OperationError):
                        adapter.check_fixed_capacity(over, candidate)
                    if mode == "hadoop":
                        pin = approved["States"]["CheckInputSize"]["Choices"][0]
                        for old, new in (("<= 104857600", "<= 536870913"), ("73400320 and", "104857601 and"),
                                         ("FULL_OBJECT", "COMPOSITE")):
                            changed = deepcopy(approved)
                            changed["States"]["CheckInputSize"]["Choices"][0]["Condition"] = (
                                pin["Condition"].replace(old, new))
                            with self.subTest(change=new), self.assertRaises(adapter.ops.OperationError):
                                adapter.check_fixed_capacity(changed, candidate)

    def test_the_sample_pin_stays_exact_and_a_larger_input_needs_its_own_bound(self):
        from scripts.lib import course_experiment as adapter

        fixture, approved, candidate = self.rendered("integrated", "hadoop")
        # The signed digest of the tracked sample cannot be paired with the larger byte count.
        candidate["dataset"]["inputSha256"] = SAMPLE_SHA
        with self.assertRaises(adapter.ops.OperationError):
            adapter.check_fixed_capacity(approved, candidate)

    def test_stage_binding_takes_the_larger_input_digest_from_the_signed_binding(self):
        from scripts.lib import course_experiment as adapter

        larger = "ab" * 32
        binding = {"mode": "hadoop-j09", "revision": COMMIT, "snapshotLabel": "sample-pinned",
                   "curatedBucket": "fixture-curated", "logBucket": "fixture-logs",
                   "sourceSha256": larger, "minAcceptedWorks": 100000,
                   "maxInputBytes": 1 << 30, "maxInputObjects": 4096, "executionSeconds": 7200}
        candidate = manifest() | {"mode": "hadoop-j09", "dataset": {
            "snapshot": "sample-pinned", "inputSha256": larger}}
        adapter.check_stage_binding(candidate, {"binding": binding})
        candidate["dataset"]["inputSha256"] = SAMPLE_SHA
        with self.assertRaises(adapter.ops.OperationError):
            adapter.check_stage_binding(candidate, {"binding": binding})
        # An unsigned older binding still pins the tracked sample.
        older = {key: binding[key] for key in ("mode", "revision", "snapshotLabel",
                                              "curatedBucket", "logBucket")}
        adapter.check_stage_binding(candidate, {"binding": older})

    def test_manifest_windows_follow_the_run_size_limits(self):
        from scripts.lib import course_experiment as adapter

        for seconds, poll, ok in ((10800, 11280, True), (10801, 11281, False), (3420, 3900, True),
                                  (7200, 7680, True), (7200, 11281, False), (7200, 7000, False)):
            candidate = manifest()
            candidate["limits"].update(workflowSeconds=seconds, pollSeconds=poll)
            with self.subTest(seconds=seconds, poll=poll):
                if ok:
                    adapter.validate(json.dumps(candidate).encode())
                else:
                    with self.assertRaises(adapter.ops.OperationError):
                        adapter.validate(json.dumps(candidate).encode())

    def test_actual_render_blocks_preflight_and_postcreate_cleanup_bypasses(self):
        from scripts.lib import course_experiment as adapter
        from scripts.tests.test_bounded_workflow_render import BoundedWorkflowRenderTest, TERRAFORM

        if not TERRAFORM:
            self.skipTest("set SC_TERRAFORM to exercise rendered workflow mutations")
        fixture = BoundedWorkflowRenderTest()
        window = {"run_id": "baseline-run", "launch_by": "2026-11-25T02:30:00Z"}
        for hadoop, settings in ((True, fixture.graph_settings()), (False, fixture.spark_settings())):
            candidate = manifest()
            candidate["mode"] = settings["mode"]
            candidate["stateMachineArn"] = (
                "arn:aws:states:us-east-2:111122223333:stateMachine:fixture-course-bounded-pipeline"
            )
            candidate["runId"] = window["run_id"]
            if hadoop:
                candidate["dataset"]["inputSha256"] = SAMPLE_SHA
            for admission in (None, window):
                with self.subTest(stage=candidate["mode"], window=admission is not None):
                    states = fixture.render(settings, window=admission)
                    approved = {"StartAt": "ValidateRequest", "TimeoutSeconds": 3420, "States": states}
                    adapter.check_fixed_capacity(approved, candidate)
                    bypass = deepcopy(approved)
                    if hadoop:
                        bypass["States"]["UseRequest"]["Next"] = "CreateCluster"
                    else:
                        bypass["States"]["RunSpark"]["Catch"][0]["Next"] = "PipelineFailed"
                    with self.assertRaises(adapter.ops.OperationError):
                        adapter.check_fixed_capacity(bypass, candidate)
                    wrong_cluster = deepcopy(approved)
                    wrong_cluster["States"]["CreateCluster"]["Assign"]["clusterId"] = "j-OTHER"
                    with self.assertRaises(adapter.ops.OperationError):
                        adapter.check_fixed_capacity(wrong_cluster, candidate)
                    changed_choice = deepcopy(approved)
                    choices = changed_choice["States"]["CheckCluster"]["Choices"]
                    waiting = next(rule for rule in choices if "'WAITING'" in rule["Condition"])
                    waiting["Assign"] = {"clusterId": "j-OTHER"}
                    with self.subTest(mutation="waiting rule"), self.assertRaisesRegex(
                        adapter.ops.OperationError, "replace the created EMR cluster identity",
                    ):
                        adapter.check_fixed_capacity(changed_choice, candidate)
                    changed_catch = deepcopy(approved)
                    step = "RunBoundedHadoop" if hadoop else "RunSpark"
                    changed_catch["States"][step]["Catch"][0]["Assign"] = {"clusterId": "j-OTHER"}
                    with self.subTest(mutation="step error catcher"), self.assertRaisesRegex(
                        adapter.ops.OperationError, "replace the created EMR cluster identity",
                    ):
                        adapter.check_fixed_capacity(changed_catch, candidate)
                    if admission is not None:
                        no_guard = deepcopy(approved)
                        no_guard["States"]["VerifyWindowVersion"]["Choices"][0]["Condition"] = "{% true %}"
                        with self.assertRaises(adapter.ops.OperationError):
                            adapter.check_fixed_capacity(no_guard, candidate)
                        wrong_pointer = deepcopy(approved)
                        wrong_pointer["States"]["ReadWindowVersion"]["Arguments"]["Name"] = "/other/window-version"
                        with self.assertRaises(adapter.ops.OperationError):
                            adapter.check_fixed_capacity(wrong_pointer, candidate)


if __name__ == "__main__":
    unittest.main()
