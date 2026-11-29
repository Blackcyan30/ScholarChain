import base64
from dataclasses import replace
from datetime import datetime, timezone
import hashlib
from io import BytesIO
import json
import os
from pathlib import Path
import shutil
import subprocess
from tempfile import TemporaryDirectory
from types import SimpleNamespace
import unittest
from unittest.mock import patch

try:
    from PIL import Image, __version__ as pillow_version
except ModuleNotFoundError:
    Image = None
else:
    if pillow_version != "12.2.0":
        Image = None

if Image is not None:
    from scripts.lib import dashboard_capture as capture, release_tools as release


REVISION = "a" * 40
ACCOUNT = "123456789012"
START = "2026-11-24T20:00:00Z"
STARTED = "2026-11-24T20:05:00Z"
LAUNCH_BY = "2026-11-24T20:15:00Z"
CREATED = "2026-11-24T20:06:00Z"
READY = "2026-11-24T20:10:00Z"
ENDED = "2026-11-24T20:50:00Z"
STOPPED = "2026-11-24T20:55:00Z"
END = "2026-11-24T21:00:00Z"
NOW = datetime(2026, 11, 24, 22, tzinfo=timezone.utc)
CLUSTER = "j-ABC12345"
BALANCER = "app/example/0123456789abcdef"
NAMES = ("scholarchain-course", "scholarchain-course-pipeline", "scholarchain-course-elasticity")
COLOURS = ("#ab1234", "#1234ab", "#32ad12")
MACHINE = f"arn:aws:states:us-east-2:{ACCOUNT}:stateMachine:scholarchain-course-bounded-pipeline"
VERSION = f"{MACHINE}:5"

# Exact window_teardown.run_evidence output for observe_window(..., "not-started").
WATCHER_NO_START_PROOF = {
    "schemaVersion": 1, "account": ACCOUNT, "commit": REVISION, "environment": "course", "region": "us-east-2",
    "outcome": "not-started", "runId": "phase15-eval", "executionArn":
        f"arn:aws:states:us-east-2:{ACCOUNT}:execution:scholarchain-course-bounded-pipeline:phase15-eval",
    "stateMachineVersionArn": VERSION, "awsStatus": "NEVER_STARTED", "absenceObservations": 2, "launchBy": LAUNCH_BY,
}

FAKE_AWS = '''#!/usr/bin/env python3
import base64
from io import BytesIO
import json
import os
from pathlib import Path
import sys
from PIL import Image

flags = sys.argv[1:]
assert flags[:4] == ["--profile", "scholarchain-readonly", "--region", "us-east-2"]
assert os.environ["AWS_MAX_ATTEMPTS"] == "1" and os.environ.get("AWS_ACCESS_KEY_ID") is None
assert flags[4:11] == ["--cli-connect-timeout", "5", "--cli-read-timeout", "15", "--no-cli-pager",
                       "--output", "json"]
args = flags[11:]
with Path(os.environ["FIXTURE_AWS_LOG"]).open("a") as log:
    log.write(json.dumps(args) + "\\n")
account = "123456789012"
if args == ["sts", "get-caller-identity"]:
    response = {"Account": account}
elif args[:3] == ["stepfunctions", "describe-execution", "--execution-arn"]:
    assert args[3] == f"arn:aws:states:us-east-2:{account}:execution:scholarchain-course-bounded-pipeline:phase15-eval"
    print("An error occurred (ExecutionDoesNotExist) when calling the DescribeExecution operation", file=sys.stderr)
    sys.exit(254)
elif args[:3] == ["cloudwatch", "get-dashboard", "--dashboard-name"]:
    name = args[3]
    body = json.loads(Path(os.environ["FIXTURE_DASHBOARDS"]).read_bytes())[name]
    response = {"DashboardName": name, "DashboardArn": f"arn:aws:cloudwatch::{account}:dashboard/{name}",
                "DashboardBody": json.dumps(body, indent=2)}
else:
    assert args[:3] == ["cloudwatch", "get-metric-widget-image", "--metric-widget"]
    widget = json.loads(args[3])
    bitmap = BytesIO()
    Image.new("RGB", (widget["width"], widget["height"]), "#4678bb").save(bitmap, format="PNG")
    response = {"MetricWidgetImage": base64.b64encode(bitmap.getvalue()).decode()}
print(json.dumps(response))
'''


def metric(title, x, y, rows):
    return {"type": "metric", "x": x, "y": y, "width": 12, "height": 5,
            "properties": {"region": "us-east-2", "view": "timeSeries", "title": title,
                           "metrics": rows}}


class DashboardCaptureTest(unittest.TestCase):
    def setUp(self):
        self.tmp = TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name).resolve()
        root = patch.object(release, "ROOT", self.root)
        root.start()
        self.addCleanup(root.stop)
        self.documents = {
            NAMES[0]: {"widgets": [
                {"type": "text", "x": 0, "y": 0, "width": 24, "height": 2,
                 "properties": {"markdown": "Service health uses the selected load balancer."}},
                metric("API volume", 0, 2, [
                    ["AWS/ApplicationELB", "RequestCount", "LoadBalancer", "unselected", {"id": "m1"}],
                    [{"id": "e1", "expression": "m1 / 2"}],
                ]),
                metric("API latency", 12, 2, [["AWS/ApplicationELB", "TargetResponseTime",
                                               "LoadBalancer", "unselected"]]),
            ]},
            NAMES[1]: {"widgets": [metric("States", 0, 0, [["AWS/States", "ExecutionsFailed"]]),
                                   metric("Jobs", 12, 0, [["AWS/ElasticMapReduce", "IsIdle",
                                                            "JobFlowId", "unselected"]])]},
            NAMES[2]: {"widgets": [metric("Capacity", 12, 1, [["AWS/ElasticMapReduce", "CoreNodesRunning",
                                                                "JobFlowId", "unselected"]])]},
        }
        self.request = capture.CaptureRequest(
            REVISION, ACCOUNT, "scholarchain-readonly", "us-east-2", "phase15-eval",
            START, END, LAUNCH_BY, VERSION, self.reviewed_hashes(), BALANCER,
        )
        self.calls = []
        self.wrong_name = None
        self.wrong_dimensions = False
        self.corrupt_bytes = False
        self.caller_account = ACCOUNT
        self.run_status = "SUCCEEDED"
        self.provider_version = VERSION
        self.created = CREATED
        self.history_cluster = CLUSTER
        self.history_no_cluster = None
        self.create_error = None
        self.guard_rejection = False
        self.admission_unavailable = False
        self.execution_definition = json.dumps({"StartAt": "ValidateRequest", "States": {}})
        self.run_input = '{"runId":"phase15-eval"}'
        self.history_input = self.run_input
        self.cluster_tags = [{"Key": "ScholarChainWorkflow", "Value": capture.COURSE_WORKFLOW},
                             {"Key": "ScholarChainRun", "Value": "phase15-eval"}]

    def reviewed_hashes(self):
        return {name: capture.definition_hash(body) for name, body in self.documents.items()}

    def aws(self, *args, **kwargs):
        self.calls.append(args)
        if args[:2] == ("sts", "get-caller-identity"):
            return {"Account": self.caller_account}
        if args == ("stepfunctions", "describe-execution", "--execution-arn", self.request.execution):
            if self.run_status == "NEVER_STARTED":
                raise capture.ops.AwsCommandError("ExecutionDoesNotExist")
            return {"executionArn": self.request.execution, "stateMachineArn": MACHINE,
                    "stateMachineVersionArn": self.provider_version, "input": self.run_input,
                    "name": "phase15-eval", "status": self.run_status, "startDate": STARTED, "stopDate": STOPPED}
        if args[:2] in (("stepfunctions", "describe-state-machine"),
                         ("stepfunctions", "describe-state-machine-for-execution")):
            name = capture.COURSE_WORKFLOW
            return {"stateMachineArn": VERSION if args[1] == "describe-state-machine" else MACHINE,
                    "definition": self.execution_definition, "name": name, "status": "ACTIVE",
                    "type": "STANDARD", "roleArn": f"arn:aws:iam::{ACCOUNT}:role/{name}"}
        if args[:4] == ("stepfunctions", "get-execution-history", "--execution-arn", self.request.execution):
            started = {"id": 1, "type": "ExecutionStarted", "executionStartedEventDetails": {
                "input": self.history_input,
            }}
            terminal = capture.ops.TERMINAL_EXECUTION_EVENTS[self.run_status]
            if self.admission_unavailable:
                states = [("ChoiceStateEntered", "ValidateRequest"), ("TaskStateEntered", "DescribeWindowExecution"),
                          ("TaskStateEntered", "ReadWindowVersion")]
                visits = [{"id": i, "type": kind, "previousEventId": i - 1, "stateEnteredEventDetails": {"name": name}}
                          for i, (kind, name) in enumerate(states, 2)]
                action = {"resource": "getParameter", "resourceType": "aws-sdk:ssm"}
                return {"events": [started, *visits,
                        {"id": 5, "type": "TaskScheduled", "previousEventId": 4, "taskScheduledEventDetails": action},
                        {"id": 6, "type": "TaskTimedOut", "previousEventId": 5, "taskTimedOutEventDetails": action},
                        {"id": 7, "type": "FailStateEntered", "previousEventId": 6,
                         "stateEnteredEventDetails": {"name": "WindowAdmissionUnavailable"}},
                        {"id": 8, "type": terminal, "previousEventId": 7,
                         "executionFailedEventDetails": {"error": "WindowAdmissionUnavailable"}}]}
            if self.guard_rejection:
                states = [("ChoiceStateEntered", "ValidateRequest"), ("TaskStateEntered", "DescribeWindowExecution"),
                          ("TaskStateEntered", "ReadWindowVersion"), ("ChoiceStateEntered", "VerifyWindowVersion"),
                          ("FailStateEntered", "UnapprovedWindowVersion")]
                visits = [{"id": i, "type": kind, "previousEventId": i - 1, "stateEnteredEventDetails": {"name": name}}
                          for i, (kind, name) in enumerate(states, 2)]
                return {"events": [started, *visits, {"id": 7, "type": terminal, "previousEventId": 6,
                        "executionFailedEventDetails": {"error": "UnapprovedWindowVersion"}}]}
            if self.create_error:
                resource = {"resource": "createCluster", "resourceType": "elasticmapreduce"}
                return {"events": [started, {"id": 2, "type": "TaskStateEntered", "previousEventId": 1,
                        "stateEnteredEventDetails": {"name": "CreateCluster"}},
                        {"id": 3, "type": "TaskScheduled", "previousEventId": 2,
                         "taskScheduledEventDetails": resource},
                        {"id": 4, "type": "TaskFailed", "previousEventId": 3,
                         "taskFailedEventDetails": {**resource, "error": self.create_error}},
                        {"id": 5, "type": "FailStateEntered", "previousEventId": 4,
                         "stateEnteredEventDetails": {"name": "CreationUnconfirmed"}},
                        {"id": 6, "type": terminal, "previousEventId": 5,
                         "executionFailedEventDetails": {"error": "ClusterCreationUnconfirmed"}}]}
            if self.history_no_cluster:
                return {"events": [started, {"id": 2, "type": "FailStateEntered", "stateEnteredEventDetails": {
                    "name": self.history_no_cluster,
                }}, {"id": 3, "type": terminal, "previousEventId": 2}]}
            return {"events": [started, {"id": 2, "type": "TaskStateEntered", "stateEnteredEventDetails": {
                "name": "CreateCluster",
            }}, {"id": 3, "type": "TaskStateExited", "previousEventId": 2, "stateExitedEventDetails": {
                "name": "CreateCluster", "output": json.dumps({"ClusterId": self.history_cluster}),
            }}, {"id": 4, "type": terminal, "previousEventId": 3}]}
        if args == ("emr", "describe-cluster", "--cluster-id", CLUSTER):
            return {"Cluster": {"Id": CLUSTER, "Name": f"{capture.COURSE_WORKFLOW}-phase15-eval",
                                "Status": {"State": "TERMINATED", "Timeline": {
                                    "CreationDateTime": self.created, "ReadyDateTime": READY, "EndDateTime": ENDED,
                                }},
                                "Tags": self.cluster_tags}}
        if args[:2] == ("cloudwatch", "get-dashboard"):
            name = args[3]
            return {"DashboardName": self.wrong_name or name,
                    "DashboardArn": f"arn:aws:cloudwatch::{ACCOUNT}:dashboard/{name}",
                    "DashboardBody": json.dumps(self.documents[name], indent=2) + "\n"}
        if args[:2] == ("cloudwatch", "get-metric-widget-image"):
            widget = json.loads(args[3])
            width = widget["width"] - self.wrong_dimensions
            rows = widget["metrics"]
            namespace = rows[0][0]
            colour = COLOURS[0 if namespace == "AWS/ApplicationELB" else 1
                             if namespace == "AWS/States" else 2]
            buffer = BytesIO()
            Image.new("RGB", (width, widget["height"]), colour).save(buffer, format="PNG")
            data = buffer.getvalue()
            return {"MetricWidgetImage": base64.b64encode(data[:50] if self.corrupt_bytes else data)
                    .decode("ascii")}
        raise AssertionError(args)

    def execute(self, proof_path=None):
        path = proof_path or self.terminal_proof()
        return capture.capture(self.request, SimpleNamespace(aws=self.aws), now=NOW, proof_path=path)

    def terminal_proof(self, **details):
        source = capture.capture_source(self.request)
        source.mkdir(parents=True, exist_ok=True)
        proof = source / "run-window.json"
        status = details.get("awsStatus", "SUCCEEDED")
        data = {**WATCHER_NO_START_PROOF, "launchBy": self.request.launch_by}
        if status != "NEVER_STARTED":
            data.pop("absenceObservations")
            data.update(awsStatus=status, outcome="succeeded" if status == "SUCCEEDED" else "failed",
                        historyEventId=3, startedAt=STARTED, stoppedAt=STOPPED,
                        clusterId=CLUSTER, clusterState="TERMINATED", clusterEndedAt=ENDED)
        proof.write_text(json.dumps({**data, **details}))
        return proof

    def assert_no_images_billed(self):
        self.assertFalse(any(call[1] == "get-metric-widget-image" for call in self.calls))

    def assert_no_publication(self):
        self.assertFalse((self.root / "scripts/target/staging" / REVISION / "phase15-eval"
                          / "dashboards").exists())

    def test_three_screenshots_preserve_real_layout_and_seal_with_archive_hashes(self):
        observed = self.execute()
        self.assertEqual(set(observed), {"source", "artifacts"})
        source = Path(observed["source"])
        self.assertEqual(source, self.root / "scripts/target/staging" / REVISION / "phase15-eval")
        self.assertEqual([call[3] for call in self.calls if call[1] == "get-dashboard"], list(NAMES))
        widgets = [json.loads(call[3]) for call in self.calls if call[1] == "get-metric-widget-image"]
        self.assertEqual(len(widgets), 5)
        self.assertTrue(all(widget["start"] == START and widget["end"] == END for widget in widgets))
        self.assertEqual(widgets[0]["metrics"][0][3], BALANCER)
        self.assertEqual(widgets[0]["metrics"][1][0]["expression"], "m1 / 2")
        self.assertEqual(widgets[3]["metrics"][0][3], CLUSTER)
        self.assertEqual(widgets[4]["title"], "Capacity")
        for index, name in enumerate(NAMES):
            with self.subTest(name=name):
                definition = source / f"dashboards/{name}.json"
                self.assertEqual(definition.read_text(), json.dumps(self.documents[name], indent=2) + "\n")
                screenshot = source / f"dashboards/{name}.png"
                release.verify_png(screenshot)
                with Image.open(screenshot) as image:
                    self.assertEqual(image.width, 1440)
                    if index == 2:
                        self.assertEqual(image.getpixel((721, capture.HEADER_HEIGHT + 65)), (50, 173, 18))
                        self.assertNotEqual(image.getpixel((1, capture.HEADER_HEIGHT + 65)), (50, 173, 18))
        spec = {"schemaVersion": 1, "commit": REVISION, "runId": "phase15-eval", "outcome": "succeeded",
                "artifacts": observed["artifacts"]}
        _, dashboard_pairs = release.artifact_list(spec)
        self.assertEqual(set(dashboard_pairs), set(NAMES))
        archive = self.root / "scripts/target/evidence" / REVISION / "phase15-eval"
        receipt = release.archive(source, spec, archive)
        verified = release.verify_archive(archive, receipt["manifestSha256"])
        self.assertEqual(verified, receipt)
        for row in receipt["dashboards"]:
            for suffix, key in (("json", "definitionSha256"), ("png", "screenshotSha256")):
                file = source / f"dashboards/{row['name']}.{suffix}"
                self.assertEqual(row[key], hashlib.sha256(file.read_bytes()).hexdigest())
        provenance = json.loads((archive / "dashboards/capture-metadata.json").read_text())
        self.assertEqual(provenance["request"]["runId"], "phase15-eval")
        self.assertEqual(provenance["dashboards"][NAMES[0]]["metricRows"], 3)
        self.assertIn("composed", provenance["imageSource"].lower())

    def test_wrong_account_or_wrong_dashboard_rejected_before_metric_calls(self):
        self.caller_account = "999999999999"
        with self.assertRaisesRegex(capture.ops.OperationError, "unexpected account"):
            self.execute()
        self.assertEqual(len(self.calls), 1)
        self.assert_no_publication()

    def test_wrong_returned_dashboard_name_never_publishes(self):
        self.wrong_name = "unreviewed-dashboard"
        with self.assertRaisesRegex(capture.ops.OperationError, "dashboard identity"):
            self.execute()
        self.assert_no_images_billed()
        self.assert_no_publication()

    def test_invalid_and_excess_dashboard_rows_refused_before_render(self):
        properties = self.documents[NAMES[-1]]["widgets"][0]["properties"]
        bad_rows = [
            ([["AWS/EC2", "CPUUtilization"]] * 51, "more than 50"),
            ([[{"id": "e1", "expression": "SEARCH('AWS/EC2', 'Average', 60)"}]], "unbounded"),
            ([["AWS/SQS", "Metric", "JobFlowId", "unselected"]], "dimension"),
            ([["AWS/ECS", "Metric", {"accountId": "999999999999"}]], "rendering option"),
        ]
        for rows, error in bad_rows:
            with self.subTest(error=error):
                properties["metrics"] = rows
                with self.assertRaisesRegex(capture.ops.OperationError, error):
                    capture.plan_dashboard(self.documents[NAMES[-1]], self.request)
        self.assert_no_images_billed()
        self.assert_no_publication()

    def test_invalid_presentation_is_not_silently_skipped(self):
        widget = self.documents[NAMES[-1]]["widgets"][0]
        for change, error in (({"type": "log"}, "widget type"), ({"width": 25}, "grid"),
                              ({"properties": {**widget["properties"], "view": "singleValue"}}, "view")):
            with self.subTest(change=change):
                with self.assertRaisesRegex(capture.ops.OperationError, error):
                    capture.plan_dashboard({"widgets": [{**widget, **change}]}, self.request)

    def test_bad_widget_bitmap_refuses_partial_output_and_retry(self):
        self.wrong_dimensions = True
        with self.assertRaisesRegex(capture.ops.OperationError, "dimensions"):
            self.execute()
        self.assert_no_publication()
        calls = len(self.calls)
        with self.assertRaisesRegex(capture.ops.OperationError, "attempt already recorded"):
            self.execute()
        self.assertEqual(len(self.calls), calls)

    def test_truncated_bitmap_is_rejected(self):
        self.corrupt_bytes = True
        with self.assertRaisesRegex(capture.ops.OperationError, "valid PNG"):
            self.execute()
        self.assert_no_publication()

    def test_final_widget_rows_are_validated_before_any_paid_queries(self):
        properties = self.documents[NAMES[-1]]["widgets"][0]["properties"]
        properties["region"] = "us-east-1"
        self.request = replace(self.request, dashboard_hashes=self.reviewed_hashes())
        with self.assertRaisesRegex(capture.ops.OperationError, "region"):
            self.execute()
        self.assert_no_images_billed()
        self.assert_no_publication()

    def test_unreviewed_body_on_same_dashboard_arn_does_not_render(self):
        self.documents[NAMES[-1]]["widgets"][0]["properties"]["metrics"] = [["AWS/EC2", "NetworkIn"]]
        with self.assertRaisesRegex(capture.ops.OperationError, "reviewed dashboard definition"):
            self.execute()
        self.assert_no_images_billed()
        self.assert_no_publication()

    def test_missing_run_proof_cannot_select_unobserved_metrics(self):
        with self.assertRaisesRegex(capture.ops.OperationError, "terminal proof"):
            capture.capture(self.request, SimpleNamespace(aws=self.aws), now=NOW)
        self.assertEqual(self.calls, [])

    def test_run_completely_outside_capture_interval_is_refused(self):
        proof = self.terminal_proof(awsStatus="SUCCEEDED", clusterId=CLUSTER, clusterState="TERMINATED",
                                    clusterEndedAt="2026-11-24T19:59:00Z", startedAt="2026-11-24T19:00:00Z",
                                    stoppedAt="2026-11-24T19:59:30Z")
        with self.assertRaisesRegex(capture.ops.OperationError, "capture interval"):
            self.execute(proof)
        self.assertEqual(self.calls, [])

    def test_oversized_widget_request_is_rejected_before_a_widget_call(self):
        self.documents[NAMES[-1]]["widgets"][0]["properties"]["title"] = "x" * 100_001
        self.request = replace(self.request, dashboard_hashes=self.reviewed_hashes())
        with self.assertRaisesRegex(capture.ops.OperationError, "100 KB"):
            self.execute()
        self.assert_no_images_billed()

    def test_gate_is_read_before_the_cli_can_construct_an_aws_target(self):
        hashes = self.root / "reviewed-hashes.json"
        hashes.write_text(json.dumps(self.reviewed_hashes()))
        flags = ["--account", ACCOUNT, "--profile", "scholarchain-readonly", "--region", "us-east-2",
                 "--run-id", "phase15-eval", "--start", START, "--end", END,
                 "--launch-by", LAUNCH_BY, "--state-machine-version-arn", VERSION,
                 "--dashboard-hashes", str(hashes), "--load-balancer", BALANCER, "--emr-from-terminal"]
        stdout = BytesIO()
        with patch.object(capture.ops, "clean_commit", return_value=REVISION), \
             patch.object(capture.ops, "Target") as target, \
             patch.object(capture.ops, "gate_fields", return_value={
                 "APPROVED-ENVIRONMENT": "course", "APPROVED-COMMIT": REVISION,
                 "APPROVED-DASHBOARD-CAPTURE-SHA256": "b" * 64, "BUDGET-REMAINING-USD": "25",
             }), patch.object(capture, "utc_now", return_value=NOW), \
             patch.object(capture.sys, "stdout", SimpleNamespace(buffer=stdout)):
            self.assertEqual(capture.main([*flags, "--approval-digest"]), 0)
            digest = json.loads(stdout.getvalue())["approvalSha256"]
            self.assertEqual(digest, hashlib.sha256(release.encode_json(self.request.document())).hexdigest())
            self.assertNotEqual(capture.main([*flags, "--human-gate", "phase15"]), 0)
            target.assert_not_called()

    def test_terminal_cluster_is_verified_and_replayed_without_aws(self):
        proof = self.terminal_proof()
        first = self.execute(proof)
        self.assertEqual(self.calls[3], ("emr", "describe-cluster", "--cluster-id", CLUSTER))
        widgets = [json.loads(call[3]) for call in self.calls if call[1] == "get-metric-widget-image"]
        self.assertEqual(widgets[-1]["metrics"][0][3], CLUSTER)
        calls = len(self.calls)
        self.assertEqual(self.execute(proof), first)
        self.assertEqual(len(self.calls), calls)
        screenshot = Path(first["source"]) / f"dashboards/{NAMES[0]}.png"
        screenshot.write_bytes(screenshot.read_bytes() + b"corrupt")
        with self.assertRaisesRegex(capture.ops.OperationError, "checksum differs"):
            self.execute(proof)
        self.assertEqual(len(self.calls), calls)

    def test_wrong_tag_on_terminal_cluster_prevents_dashboard_calls(self):
        self.run_status = "FAILED"
        proof = self.terminal_proof(awsStatus="FAILED")
        self.cluster_tags.pop()
        with self.assertRaisesRegex(capture.ops.OperationError, "differs from terminal proof"):
            self.execute(proof)
        self.assertEqual(len(self.calls), 4)
        self.assert_no_publication()

    def test_definitive_create_rejection_is_verified_before_rendering_failure_evidence(self):
        self.run_status = "FAILED"
        self.create_error = "AccessDeniedException"
        proof = self.terminal_proof(awsStatus="FAILED", clusterId=None, clusterState=None, clusterEndedAt=None,
                                    noClusterState="CreationUnconfirmed", historyEventId=4,
                                    createAuthorizationError=self.create_error)
        result = self.execute(proof)
        self.assertFalse(any(call[0] == "emr" for call in self.calls))
        details = json.loads((Path(result["source"]) / "dashboards/capture-metadata.json").read_text())
        self.assertEqual(details["terminalSelection"]["createAuthorizationError"], self.create_error)

    def test_create_timeout_cannot_use_the_access_denied_capture_path(self):
        self.run_status = "FAILED"
        self.create_error = "States.Timeout"
        proof = self.terminal_proof(awsStatus="FAILED", clusterId=None, clusterState=None, clusterEndedAt=None,
                                    noClusterState="CreationUnconfirmed", historyEventId=4,
                                    createAuthorizationError="AccessDeniedException")
        with self.assertRaisesRegex(capture.ops.OperationError, "creation is ambiguous"):
            self.execute(proof)
        self.assert_no_images_billed()

    def test_version_guard_rejection_renders_failure_evidence_without_a_cluster(self):
        self.run_status, self.provider_version, self.guard_rejection = "FAILED", None, True
        self.run_input = '{"runId": "phase15-eval"}'
        self.history_input = '\n{"runId" : "phase15-eval"}\n'
        _, digest = capture.ops.workflow_definition_digest(self.execution_definition, "fixture")
        proof = self.terminal_proof(awsStatus="FAILED", clusterId=None, clusterState=None, clusterEndedAt=None,
                                    noClusterState="UnapprovedWindowVersion", historyEventId=6, absenceObservations=2,
                                    rejectedExecution={"stateMachineVersionArn": None, "stateMachineAliasArn": None,
                                                       "definitionSha256": digest})
        result = self.execute(proof)
        details = json.loads((Path(result["source"]) / "dashboards/capture-metadata.json").read_text())
        self.assertEqual(details["terminalSelection"]["rejectedExecution"]["definitionSha256"], digest)
        self.assertFalse(any(call[0] == "emr" for call in self.calls))

    def test_matching_version_lookup_timeout_renders_failed_admission_evidence(self):
        self.run_status, self.admission_unavailable = "FAILED", True
        _, digest = capture.ops.workflow_definition_digest(self.execution_definition, "fixture")
        failure = {"state": "ReadWindowVersion", "eventId": 6, "error": "States.Timeout", "definitionSha256": digest}
        proof = self.terminal_proof(awsStatus="FAILED", clusterId=None, clusterState=None, clusterEndedAt=None,
                                    noClusterState="WindowAdmissionUnavailable", historyEventId=7, absenceObservations=2,
                                    admissionFailure=failure)
        result = self.execute(proof)
        details = json.loads((Path(result["source"]) / "dashboards/capture-metadata.json").read_text())
        self.assertEqual(details["terminalSelection"]["admissionFailure"], failure)
        self.assertFalse(any(call[0] == "emr" for call in self.calls))

    def test_matching_version_rejected_for_changed_pointer_is_explicit_failed_evidence(self):
        self.run_status, self.guard_rejection = "FAILED", True
        _, digest = capture.ops.workflow_definition_digest(self.execution_definition, "fixture")
        failure = {"definitionSha256": digest}
        proof = self.terminal_proof(awsStatus="FAILED", clusterId=None, clusterState=None, clusterEndedAt=None,
                                    noClusterState="UnapprovedWindowVersion", historyEventId=6,
                                    absenceObservations=2, versionGuardFailure=failure)
        result = self.execute(proof)
        details = json.loads((Path(result["source"]) / "dashboards/capture-metadata.json").read_text())
        self.assertEqual(details["terminalSelection"]["versionGuardFailure"], failure)
        self.assertFalse(any(call[0] == "emr" for call in self.calls))

    def test_unqualified_admission_timeout_renders_verified_rejected_attempt(self):
        self.run_status, self.provider_version, self.admission_unavailable = "FAILED", None, True
        _, digest = capture.ops.workflow_definition_digest(self.execution_definition, "fixture")
        qualifier = {"stateMachineVersionArn": None, "stateMachineAliasArn": None, "definitionSha256": digest}
        failure = {"state": "ReadWindowVersion", "eventId": 6, "error": "States.Timeout", "definitionSha256": digest}
        proof = self.terminal_proof(awsStatus="FAILED", clusterId=None, clusterState=None, clusterEndedAt=None,
                                    noClusterState="WindowAdmissionUnavailable", historyEventId=7, absenceObservations=2,
                                    admissionFailure=failure, rejectedExecution=qualifier)
        result = self.execute(proof)
        details = json.loads((Path(result["source"]) / "dashboards/capture-metadata.json").read_text())
        self.assertEqual(details["terminalSelection"]["rejectedExecution"], qualifier)
        self.assertEqual(details["terminalSelection"]["admissionFailure"], failure)
        self.assertFalse(any(call[0] == "emr" for call in self.calls))

    def test_successful_numeric_execution_uses_semantic_json_in_terminal_history(self):
        self.run_input = '{ "runId" : "phase15-eval" }'
        self.history_input = '\n{"runId" : "phase15-eval"}\n'
        self.execute()
        self.assertTrue(any(call[1] == "get-metric-widget-image" for call in self.calls))

    def test_successful_numeric_execution_never_accepts_duplicate_history_fields(self):
        self.history_input = '{"runId":"phase15-eval","runId":"phase15-eval"}'
        with self.assertRaisesRegex(capture.ops.OperationError, "history is incomplete"):
            self.execute()
        self.assert_no_images_billed()

    def test_wrong_version_cannot_use_approved_lookup_failure_path(self):
        self.run_status, self.provider_version, self.admission_unavailable = "FAILED", None, True
        _, digest = capture.ops.workflow_definition_digest(self.execution_definition, "fixture")
        proof = self.terminal_proof(awsStatus="FAILED", clusterId=None, clusterState=None, clusterEndedAt=None,
                                    noClusterState="WindowAdmissionUnavailable", historyEventId=7, absenceObservations=2,
                                    admissionFailure={"state": "ReadWindowVersion", "eventId": 6,
                                                      "error": "States.Timeout", "definitionSha256": digest})
        with self.assertRaisesRegex(capture.ops.OperationError, "immutable version"):
            self.execute(proof)
        self.assert_no_images_billed()

    def test_rejected_qualifier_history_refuses_duplicate_run_id_keys(self):
        self.run_status, self.provider_version, self.guard_rejection = "FAILED", None, True
        self.history_input = '{"runId":"phase15-eval","runId":"phase15-eval"}'
        _, digest = capture.ops.workflow_definition_digest(self.execution_definition, "fixture")
        proof = self.terminal_proof(awsStatus="FAILED", clusterId=None, clusterState=None, clusterEndedAt=None,
                                    noClusterState="UnapprovedWindowVersion", historyEventId=6, absenceObservations=2,
                                    rejectedExecution={"stateMachineVersionArn": None, "stateMachineAliasArn": None,
                                                       "definitionSha256": digest})
        with self.assertRaisesRegex(capture.ops.OperationError, "history is incomplete"):
            self.execute(proof)
        self.assert_no_images_billed()

    def test_confirmed_never_started_still_exports_available_metrics(self):
        self.run_status = "NEVER_STARTED"
        proof = self.terminal_proof(awsStatus="NEVER_STARTED", absenceObservations=2)
        result = self.execute(proof)
        self.assertFalse(any(call[0] == "emr" for call in self.calls))
        widgets = [json.loads(call[3]) for call in self.calls if call[1] == "get-metric-widget-image"]
        self.assertEqual(widgets[-1]["metrics"][0][3], "unselected")
        details = json.loads((Path(result["source"]) / "dashboards/capture-metadata.json").read_text())
        self.assertIsNone(details["resolvedEmrClusterId"])
        self.assertIn("empty", details["missingSeriesPolicy"])

    def test_forged_absence_cannot_hide_a_live_execution(self):
        proof = self.terminal_proof(awsStatus="NEVER_STARTED", absenceObservations=2)
        with self.assertRaisesRegex(capture.ops.OperationError, "exists despite"):
            self.execute(proof)
        self.assert_no_images_billed()

    def test_never_started_proof_must_bind_the_approved_version(self):
        self.run_status = "NEVER_STARTED"
        proof = self.terminal_proof(awsStatus="NEVER_STARTED", stateMachineVersionArn=f"{MACHINE}:6")
        with self.assertRaisesRegex(capture.ops.OperationError, "approved version"):
            self.execute(proof)
        self.assertEqual(self.calls, [])

    def test_foreign_cluster_does_not_match_approved_execution_history(self):
        proof = self.terminal_proof(clusterId="j-FOREIGN")
        with self.assertRaisesRegex(capture.ops.OperationError, "CreateCluster execution history"):
            self.execute(proof)
        self.assert_no_images_billed()
        self.assertFalse(any(call[0] == "emr" for call in self.calls))

    def test_actual_wrong_workflow_version_prevents_dashboard_fetch(self):
        self.provider_version = f"{MACHINE}:6"
        with self.assertRaisesRegex(capture.ops.OperationError, "immutable version"):
            self.execute()
        self.assertFalse(any(call[0] == "cloudwatch" for call in self.calls))

    def test_failed_execution_can_prove_it_never_created_a_cluster(self):
        self.run_status = "FAILED"
        self.history_no_cluster = "InvalidInput"
        proof = self.terminal_proof(awsStatus="FAILED", clusterId=None, clusterState=None, clusterEndedAt=None,
                                    noClusterState="InvalidInput", historyEventId=2)
        result = self.execute(proof)
        self.assertFalse(any(call[0] == "emr" for call in self.calls))
        details = json.loads((Path(result["source"]) / "dashboards/capture-metadata.json").read_text())
        self.assertIsNone(details["resolvedEmrClusterId"])
        self.assertEqual(details["terminalSelection"]["noClusterState"], "InvalidInput")

    def test_actual_emr_creation_must_be_in_signed_interval(self):
        self.created = "2026-11-24T19:59:00Z"
        with self.assertRaisesRegex(capture.ops.OperationError, "EMR creation time.*capture interval"):
            self.execute()
        self.assert_no_images_billed()

    def test_reviewed_static_foreign_emr_dimension_cannot_bypass_absence(self):
        self.documents[NAMES[-1]]["widgets"][0]["properties"]["metrics"][0][3] = "j-FOREIGN"
        self.request = replace(self.request, dashboard_hashes=self.reviewed_hashes())
        self.run_status = "NEVER_STARTED"
        proof = self.terminal_proof(awsStatus="NEVER_STARTED", absenceObservations=2)
        with self.assertRaisesRegex(capture.ops.OperationError, "dimension differs"):
            self.execute(proof)
        self.assert_no_images_billed()

    def test_packaged_shell_uses_reviewed_gate_and_prints_only_archive_json(self):
        project = Path(__file__).resolve().parents[2]
        # Every command is intercepted in a disposable checkout-shaped fixture.
        for path in ("scripts/capture-dashboards.sh", "scripts/lib/dashboard_capture.py",
                     "scripts/lib/phase12_ops.py", "scripts/lib/release_tools.py"):
            local = self.root / path
            local.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(project / path, local)
        binaries = self.root / "bin"
        binaries.mkdir()
        fake_git = binaries / "git"
        fake_git.write_text(f'''#!/usr/bin/env bash
set -euo pipefail
case "$*" in
  'status --porcelain --untracked-files=all') ;;
  'rev-parse HEAD') printf '%s\\n' '{REVISION}' ;;
  'show refs/heads/main:docs/agent-runs/phase-15/human-gate.md') cat "$FIXTURE_GATE" ;;
  *) exit 42 ;;
esac
''')
        fake_aws = binaries / "aws"
        fake_aws.write_text(FAKE_AWS)
        fake_aws.chmod(0o700)
        fake_git.chmod(0o700)
        data, log, gate = (self.root / name for name in ("dashboard-layouts.json", "aws.jsonl", "gate.md"))
        data.write_text(json.dumps(self.documents))
        reviewed_dir = self.root / "reviewed"
        reviewed_dir.mkdir()
        for name, document in self.documents.items():
            (reviewed_dir / f"{name}.json").write_text(json.dumps(document, sort_keys=True, separators=(",", ":")))
        hashes = self.root / "reviewed-hashes.json"
        env = {**os.environ, "PATH": str(binaries) + os.pathsep + os.environ["PATH"], "UV_OFFLINE": "1",
               "FIXTURE_DASHBOARDS": str(data), "FIXTURE_AWS_LOG": str(log), "FIXTURE_GATE": str(gate),
               "AWS_ACCESS_KEY_ID": "fixture-must-be-discarded"}
        program = str(self.root / "scripts/capture-dashboards.sh")
        launch_by = "2020-01-01T00:30:00Z"
        scope = ["--account", ACCOUNT,
               "--profile", "scholarchain-readonly", "--region", "us-east-2", "--run-id", "phase15-eval",
               "--start", "2020-01-01T00:00:00Z", "--end", "2020-01-01T01:00:00Z", "--launch-by", launch_by,
               "--state-machine-version-arn", VERSION, "--dashboard-hashes", str(hashes), "--emr-from-terminal"]

        def run(*args):
            result = subprocess.run([program, *args], cwd=self.root, env=env, timeout=25,
                                    check=False, capture_output=True, text=True)
            self.assertEqual(result.returncode, 0, result.stderr)
            return json.loads(result.stdout)

        hashes.write_text(json.dumps(run("--hash-definitions", str(reviewed_dir))))
        proposal = run(*scope, "--approval-digest")
        self.assertFalse(log.exists())
        gate.write_text(f"APPROVED-COMMIT: {REVISION}\nAPPROVED-ENVIRONMENT: course\n"
                        f"{capture.APPROVAL_FIELD}: {proposal['approvalSha256']}\nBUDGET-REMAINING-USD: 2\n")
        proof = self.terminal_proof(awsStatus="NEVER_STARTED", launchBy=launch_by, absenceObservations=2)
        flags = (*scope, "--human-gate", "docs/agent-runs/phase-15/human-gate.md", "--terminal-proof", str(proof))
        result = run(*flags)
        self.assertEqual(len(result["artifacts"]), 7)
        self.assertEqual(proposal["request"]["checkoutSha256"], hashlib.sha256(str(self.root).encode()).hexdigest())
        self.assertEqual(len(log.read_text().splitlines()), 10)
        self.assertEqual(run(*flags), result)
        self.assertEqual(len(log.read_text().splitlines()), 10)


def load_tests(loader, tests, pattern):
    if Image is not None:
        return tests

    class DashboardDependencyTest(unittest.TestCase):
        def test_dashboard_capture_with_pinned_pillow(self):
            root = Path(__file__).resolve().parents[2]
            result = subprocess.run(
                ["uv", "run", "--no-project", "--no-python-downloads", "--with", "Pillow==12.2.0", "python3",
                 "-B", "-m", "unittest", "scripts.tests.test_dashboard_capture"],
                cwd=root, capture_output=True, text=True, timeout=90, check=False,
            )
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    return loader.loadTestsFromTestCase(DashboardDependencyTest)


if __name__ == "__main__":
    unittest.main()
