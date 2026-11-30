"""P14-T2 G1: the one-shot private Neptune loader launcher (corrected R6 contract).

ECS, CloudWatch Logs, Terraform and Git are stand-ins; every receipt the launcher writes is read
back by the real watcher (`window_teardown.verify_loader`)."""

from contextlib import redirect_stderr
from datetime import datetime, timedelta, timezone
import io
import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
from types import SimpleNamespace
import unittest
from unittest.mock import patch

from test_window_teardown import (ACCOUNT, COMMIT, COUNTERS, ECS_CLUSTER, LOADER_FAMILY, LOADER_OUTPUTS,
                                  NEPTUNE_ID, PUBLICATION_RUN, SAMPLE, TASK_DEFINITION)

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "lib"))
import neptune_loader_launch as launcher
import phase12_ops as ops
import retirement_core as core
import window_teardown as window

GATE = "docs/agent-runs/phase-14/human-gate.md"
RUN = "p14-spark-1"
NOW = datetime(2026, 11, 30, 18, 0, tzinfo=timezone.utc)
LAUNCH_BY = "2026-11-30T19:00:00Z"
IMAGE = f"{ACCOUNT}.dkr.ecr.us-east-2.amazonaws.com/scholarchain-course-runtime@sha256:{'2' * 64}"
TASK_ROLE = f"arn:aws:iam::{ACCOUNT}:role/scholarchain-course-neptune-loader"
EXEC_ROLE = TASK_ROLE + "-execution"
LOG_GROUP = "/scholarchain/course/ecs/neptune-loader"
TASKS = [f"arn:aws:ecs:us-east-2:{ACCOUNT}:task/scholarchain-course-runtime/{digit * 32}" for digit in "abcdef"]


def descriptor(**changes):
    value = {
        "schemaVersion": 1, "accountId": ACCOUNT, "region": "us-east-2", "environment": "course",
        "launchBy": LAUNCH_BY, "windowRunId": RUN, "releaseRevision": COMMIT, "image": IMAGE,
        "clusterArn": ECS_CLUSTER, "taskDefinitionArn": TASK_DEFINITION, "taskRoleArn": TASK_ROLE,
        "executionRoleArn": EXEC_ROLE, "launchType": "FARGATE", "taskCount": 1,
        "publication": {"version": 1, "accountId": ACCOUNT, "clusterResourceId": NEPTUNE_ID, "runId": PUBLICATION_RUN},
        "networkConfiguration": {"awsvpcConfiguration": {
            "assignPublicIp": "DISABLED", "subnets": ["subnet-0aaa", "subnet-0bbb"], "securityGroups": ["sg-0ccc"]}},
    }
    value.update(changes)
    return value


class Cloud:
    """ECS, Logs and Terraform stand-in for one window. `kinds` is the loader outcome per attempt."""

    def __init__(self, *kinds, run_task="ok", stops_after=1):
        self.kinds = list(kinds or ("verified",))
        self.run_task_mode = run_task
        self.stops_after = stops_after
        self.calls = []
        self.tasks = {}
        self.polls = {}
        self.running_other = []
        self.descriptor = descriptor()
        self.definition = {
            "taskDefinitionArn": TASK_DEFINITION, "status": "ACTIVE", "family": LOADER_FAMILY,
            "taskRoleArn": TASK_ROLE, "executionRoleArn": EXEC_ROLE, "networkMode": "awsvpc",
            "requiresCompatibilities": ["FARGATE"],
            "containerDefinitions": [{"name": "neptune-loader", "image": IMAGE, "logConfiguration": {
                "logDriver": "awslogs", "options": {"awslogs-group": LOG_GROUP, "awslogs-region": "us-east-2",
                                                    "awslogs-stream-prefix": "loader"}}}],
        }
        self.messages = None
        self.transient, self.log_faults, self.list_faults = [], [], []
        self.account = ACCOUNT
        self.profile = "scholarchain-project"
        self.environment = "course"
        self.identified = False

    # ops.Target surface
    def identify(self):
        self.identified = True

    def init(self, backend):
        self.calls.append(("terraform", "init"))

    def tf(self, *args, **_):
        self.calls.append(("terraform", args[0]))
        if args[:3] == ("output", "-json", "neptune_loader_launch"):
            return json.dumps(self.descriptor)
        raise AssertionError(args)

    def aws(self, service, command, *args, **_):
        self.calls.append((service, command))

        def flag(name):
            return args[args.index(name) + 1]

        if (service, command) == ("ecs", "list-tasks") and self.list_faults:
            raise ops.AwsCommandError(self.list_faults.pop(0))
        if (service, command) == ("ecs", "describe-task-definition"):
            assert flag("--task-definition") == TASK_DEFINITION
            return {"taskDefinition": self.definition}
        if (service, command) == ("ecs", "list-tasks"):
            assert (flag("--cluster"), flag("--family")) == (ECS_CLUSTER, LOADER_FAMILY)
            if flag("--desired-status") == "RUNNING":
                return {"taskArns": self.running_other + [arn for arn, task in self.tasks.items()
                                                          if task["lastStatus"] != "STOPPED"]}
            return {"taskArns": [arn for arn, task in self.tasks.items() if task["lastStatus"] == "STOPPED"]}
        if (service, command) == ("ecs", "run-task"):
            return self.run_task(args, flag)
        if (service, command) == ("ecs", "describe-tasks"):
            arn = flag("--tasks")
            if self.transient:
                fault = self.transient.pop(0)
                if fault == "missing":
                    return {"tasks": [], "failures": [{"arn": arn, "reason": "MISSING"}]}
                if fault == "unreachable":  # connect error or read timeout: CLI exit 255, no AWS code
                    raise ops.OperationError("aws failed with exit 255")
                raise ops.AwsCommandError(fault)
            assert flag("--cluster") == ECS_CLUSTER
            task = self.tasks[arn]
            self.polls[arn] = self.polls.get(arn, 0) + 1
            if self.polls[arn] >= self.stops_after and task["lastStatus"] != "STOPPED":
                task.update(task.pop("_final"))
            return {"tasks": [{key: value for key, value in task.items() if not key.startswith("_")}],
                    "failures": []}
        if (service, command) == ("logs", "get-log-events") and self.log_faults:
            fault = self.log_faults.pop(0)
            if fault == "unreachable":
                raise ops.OperationError("aws timed out after 30s")
            raise ops.AwsCommandError(fault)
        if (service, command) == ("logs", "get-log-events"):
            assert flag("--log-group-name") == LOG_GROUP
            stream = flag("--log-stream-name")
            arn = next(arn for arn in self.tasks if stream == f"loader/neptune-loader/{arn.rsplit('/', 1)[1]}")
            messages = self.messages if self.messages is not None else self.tasks[arn]["_messages"]
            return {"events": [{"timestamp": 1, "message": message} for message in messages]}
        raise AssertionError((service, command, args))

    def run_task(self, args, flag):
        assert (flag("--cluster"), flag("--task-definition"), flag("--launch-type"), flag("--count")) == (
            ECS_CLUSTER, TASK_DEFINITION, "FARGATE", "1")
        network = json.loads(flag("--network-configuration"))
        assert network == self.descriptor["networkConfiguration"], network
        if self.run_task_mode == "timeout":
            raise ops.OperationError("aws timed out after 30s")
        if self.run_task_mode == "throttled":
            raise ops.AwsCommandError("ThrottlingException")
        if self.run_task_mode == "refused":
            return {"tasks": [], "failures": [{"reason": "RESOURCE:ENI", "detail": "no capacity"}]}
        if self.run_task_mode == "denied":
            raise ops.AwsCommandError("AccessDeniedException")
        index = len(self.tasks)
        arn = TASKS[index]
        kind = self.kinds[min(index, len(self.kinds) - 1)]
        final = {"lastStatus": "STOPPED", "stoppedAt": "2026-11-30T12:03:07.918000-06:00",
                 "stopCode": "EssentialContainerExited", "stoppedReason": "Essential container in task exited"}
        if kind == "never-ran":
            final.update(stopCode="TaskFailedToStart", stoppedReason="CannotPullContainerError: pull denied",
                         containers=[{"name": "neptune-loader"}])
            messages = []
        else:
            code, output = LOADER_OUTPUTS[kind]
            final.update(startedAt=1796061780.5, containers=[{"name": "neptune-loader", "exitCode": code}])
            messages = ["OpenJDK 64-Bit Server VM warning: fixture", json.dumps(output)]
        self.tasks[arn] = {"taskArn": arn, "clusterArn": ECS_CLUSTER, "taskDefinitionArn": TASK_DEFINITION,
                           "lastStatus": "PROVISIONING", "containers": [{"name": "neptune-loader"}],
                           "_final": final, "_messages": messages, "_token": flag("--client-token"),
                           "_startedBy": flag("--started-by")}
        return {"tasks": [{"taskArn": arn}], "failures": []}

    def count(self, command):
        return sum(1 for call in self.calls if call[1] == command)


class LauncherTest(unittest.TestCase):
    def setUp(self):
        temporary = TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        self.backend = self.root / "backend.hcl"
        self.backend.write_text('bucket = "fixture"\n')
        self.evidence = self.root / "loader.json"
        self.fields = {
            "APPROVED-COMMIT": COMMIT, "APPROVED-ENVIRONMENT": "course", "BUDGET-REMAINING-USD": "1.00",
            "APPROVED-WINDOW-ACCOUNT": ACCOUNT, "APPROVED-WINDOW-PROFILE": "scholarchain-project",
            "APPROVED-WINDOW-RUN-ID": RUN, "APPROVED-WINDOW-LAUNCH-BY": LAUNCH_BY,
            "APPROVED-WINDOW-BACKEND-SHA256": ops.sha256(self.backend),
            "APPROVED-WINDOW-LOADER-SAMPLE": SAMPLE, "APPROVED-WINDOW-LOADER-TASK-DEFINITION-ARN": TASK_DEFINITION,
            "APPROVED-WINDOW-LOADER-CLUSTER-ARN": ECS_CLUSTER,
            "APPROVED-WINDOW-LOADER-NEPTUNE-RESOURCE-ID": NEPTUNE_ID,
            "APPROVED-WINDOW-LOADER-PUBLICATION-RUN-ID": PUBLICATION_RUN,
            "APPROVED-LOADER-MAX-ATTEMPTS": "4", "LOADER-COST-ESTIMATE-USD": "0.01",
        }
        self.clock = NOW
        self.sleeps = []
        for name, kwargs in (("clean_commit", {"return_value": COMMIT}),
                             ("git", {"side_effect": self.git})):
            mocked = patch.object(ops, name, **kwargs)
            mocked.start()
            self.addCleanup(mocked.stop)

    def git(self, *args):
        assert args == ("show", f"refs/heads/main:{GATE}"), args
        return "\n".join(f"{name}: {value}" for name, value in self.fields.items())

    def args(self, **changes):
        values = dict(environment="course", account=ACCOUNT, profile="scholarchain-project", run_id=RUN,
                      human_gate=GATE, backend_config=self.backend, loader_evidence=self.evidence,
                      wait_seconds=900)
        values.update(changes)
        return SimpleNamespace(**values)

    def now(self):
        return self.clock

    def sleep(self, seconds):
        self.sleeps.append(seconds)
        self.clock += timedelta(seconds=seconds)

    def monotonic(self):
        return (self.clock - NOW).total_seconds()

    def launch(self, cloud, **changes):
        return launcher.launch(self.args(**changes), cloud, now=self.now, sleep=self.sleep, monotonic=self.monotonic)

    def pins(self):
        return window.Loader(SAMPLE, TASK_DEFINITION, ECS_CLUSTER, NEPTUNE_ID, self.evidence, PUBLICATION_RUN)

    def watch(self, cloud):
        approval = SimpleNamespace(target=core.RetirementTarget(ACCOUNT, COMMIT), run_id=RUN, launch_by=LAUNCH_BY)
        return window.verify_loader(cloud, approval, self.pins(), now=lambda: self.clock)

    def receipt(self):
        return json.loads(self.evidence.read_text())

    def test_one_verified_attempt_leaves_intent_record_task_and_a_receipt_the_watcher_accepts(self):
        cloud = Cloud("verified")
        self.assertEqual(self.launch(cloud), 0)
        pins = self.pins()
        self.assertTrue(pins.intent.is_file() and pins.attempt(1).is_file() and not pins.attempt(2).exists())
        self.assertFalse(pins.seal.exists())
        receipt = self.receipt()
        self.assertEqual({key: receipt[key] for key in ("account", "commit", "environment", "region", "runId",
                                                        "sample", "taskDefinitionArn", "clusterArn",
                                                        "neptuneClusterResourceId", "schemaVersion")},
                         {"account": ACCOUNT, "commit": COMMIT, "environment": "course", "region": "us-east-2",
                          "runId": RUN, "sample": SAMPLE, "taskDefinitionArn": TASK_DEFINITION,
                          "clusterArn": ECS_CLUSTER, "neptuneClusterResourceId": NEPTUNE_ID, "schemaVersion": 1})
        (attempt,) = receipt["attempts"]
        self.assertEqual(attempt["launch"], {"taskArn": TASKS[0]})
        # ECS times are cut, never rounded, to whole UTC seconds.
        self.assertEqual(attempt["task"], {"lastStatus": "STOPPED", "stopCode": "EssentialContainerExited",
                                           "stoppedReason": "Essential container in task exited",
                                           "startedAt": "2026-11-30T18:03:00Z", "stoppedAt": "2026-11-30T18:03:07Z",
                                           "exitCode": 0})
        self.assertEqual(attempt["loader"], LOADER_OUTPUTS["verified"][1])
        verdict = self.watch(cloud)
        self.assertEqual((verdict["outcome"], verdict["loadStatus"], verdict["counters"]),
                         ("succeeded", "LOAD_COMPLETED", COUNTERS))
        self.assertEqual(cloud.count("run-task"), 1)
        task = cloud.tasks[TASKS[0]]
        self.assertTrue(len(task["_token"]) == 64 and task["_startedBy"] == "scholarchain-loader-" + RUN)
        self.assertTrue(cloud.identified)

    def test_pending_reruns_the_same_pins_and_keeps_every_attempt_in_order(self):
        cloud = Cloud("pending", "pending", "verified")
        self.assertEqual(self.launch(cloud), 0)
        attempts = self.receipt()["attempts"]
        self.assertEqual([attempt["loader"]["outcome"] for attempt in attempts], ["pending", "pending", "verified"])
        self.assertEqual([attempt["launch"]["taskArn"] for attempt in attempts], TASKS[:3])
        self.assertEqual(len({task["_token"] for task in cloud.tasks.values()}), 3)
        self.assertTrue(self.pins().attempt(3).is_file())
        self.assertEqual(self.watch(cloud)["outcome"], "succeeded")
        # A second invocation after the terminal attempt never launches again.
        self.assertEqual(self.launch(cloud), 0)
        self.assertEqual(cloud.count("run-task"), 3)

    def test_a_terminal_failure_is_recorded_once_and_never_rerun(self):
        for kind, outcome in (("rejected", "failed"), ("invalid-config", "failed"), ("never-ran", "failed")):
            with self.subTest(kind=kind):
                self.setUp()
                cloud = Cloud(kind)
                self.assertEqual(self.launch(cloud), 4)
                self.assertEqual(cloud.count("run-task"), 1)
                self.assertEqual(self.watch(cloud)["outcome"], outcome)
                if kind == "never-ran":
                    task = self.receipt()["attempts"][0]["task"]
                    self.assertEqual((task["startedAt"], task["exitCode"]), (None, None))
                    self.assertIsNone(self.receipt()["attempts"][0]["loader"])

    def test_pending_after_the_signed_attempt_limit_stops_with_exit_3(self):
        self.fields["APPROVED-LOADER-MAX-ATTEMPTS"] = "2"
        cloud = Cloud("pending")
        self.assertEqual(self.launch(cloud), 3)
        self.assertEqual(cloud.count("run-task"), 2)
        with self.assertRaises(ops.NatDrainError):  # the watcher keeps retrying, then holds
            self.watch(cloud)

    def test_an_unclear_run_task_writes_no_entry_and_is_never_resubmitted(self):
        for mode in ("timeout", "throttled"):
            with self.subTest(mode=mode):
                self.setUp()
                cloud = Cloud(run_task=mode)
                self.assertEqual(self.launch(cloud), 4)
                self.assertTrue(self.pins().attempt(1).is_file())
                self.assertFalse(self.evidence.exists())
                cloud.run_task_mode = "ok"
                self.assertEqual(self.launch(cloud), 4)
                self.assertEqual(cloud.count("run-task"), 1)
                self.assertFalse(self.pins().attempt(2).exists())
                with self.assertRaisesRegex(ops.NatDrainError, "intent exists"):
                    self.clock = datetime(2026, 11, 30, 19, 30, tzinfo=timezone.utc)
                    self.watch(cloud)

    def test_a_definitive_refusal_is_an_all_null_entry_and_the_watcher_proves_no_launch(self):
        for mode in ("refused", "denied"):
            with self.subTest(mode=mode):
                self.setUp()
                cloud = Cloud(run_task=mode)
                self.assertEqual(self.launch(cloud), 4)
                self.assertEqual(self.receipt()["attempts"], [{"launch": None, "task": None, "loader": None}])
                self.assertEqual(self.watch(cloud)["outcome"], "not-launched")
                self.assertEqual(self.launch(cloud), 4)
                self.assertEqual(cloud.count("run-task"), 1)

    def test_a_recorded_task_is_resumed_after_an_expired_wait_without_a_second_run_task(self):
        cloud = Cloud("verified", stops_after=10_000)
        self.assertEqual(self.launch(cloud, wait_seconds=60), 4)
        self.assertFalse(self.evidence.exists())
        self.assertTrue(self.evidence.with_suffix(".task-1.json").is_file())
        with self.assertRaises(ops.NatDrainError):
            self.watch(cloud)
        cloud.stops_after = 0
        self.assertEqual(self.launch(cloud), 0)
        self.assertEqual(cloud.count("run-task"), 1)
        self.assertEqual(self.watch(cloud)["outcome"], "succeeded")

    def test_a_transient_missing_or_throttled_read_after_run_task_is_waited_out_with_one_run_task(self):
        # P14-T2-R1 finding 4: describe-tasks is eventually consistent, and AWS_MAX_ATTEMPTS=1.
        cloud = Cloud("verified")
        cloud.transient = ["missing", "ThrottlingException", "missing"]
        cloud.log_faults = ["ThrottlingException"]
        self.assertEqual(self.launch(cloud), 0)
        self.assertEqual(cloud.count("run-task"), 1)
        self.assertEqual(self.watch(cloud)["outcome"], "succeeded")

    def test_a_read_fault_that_outlasts_the_wait_is_held_and_a_rerun_resumes_without_run_task(self):
        cloud = Cloud("verified")
        cloud.transient = ["missing"] * 20
        self.assertEqual(self.launch(cloud, wait_seconds=60), 4)
        self.assertTrue(self.evidence.with_suffix(".task-1.json").is_file())
        cloud.transient = []
        self.assertEqual(self.launch(cloud), 0)
        self.assertEqual(cloud.count("run-task"), 1)

    def test_an_unreachable_aws_cli_after_a_recorded_run_task_is_transient_never_refused(self):
        # P14-SWEEP-INFRA item 1: exit 255 or a timeout raises OperationError, not AwsCommandError.
        cloud = Cloud("verified")
        cloud.transient = ["unreachable", "missing", "unreachable"]
        cloud.log_faults = ["unreachable"]
        self.assertEqual(self.launch(cloud), 0)
        self.assertEqual(cloud.count("run-task"), 1)
        self.assertEqual(self.watch(cloud)["outcome"], "succeeded")
        self.setUp()
        cloud = Cloud("verified")
        cloud.transient = ["unreachable"] * 20
        self.assertEqual(self.launch(cloud, wait_seconds=60), 4)
        self.assertTrue(self.evidence.with_suffix(".task-1.json").is_file())
        cloud.transient = []
        self.assertEqual(self.launch(cloud), 0)
        self.assertEqual(cloud.count("run-task"), 1)

    def test_a_malformed_reply_after_a_recorded_run_task_is_held_and_resumable(self):
        cloud = Cloud("verified")
        original = cloud.aws

        def garbled(service, command, *args, **kwargs):
            reply = original(service, command, *args, **kwargs)
            if command == "describe-tasks" and reply["tasks"] and reply["tasks"][0]["lastStatus"] == "STOPPED":
                reply = json.loads(json.dumps(reply))
                reply["tasks"][0]["stoppedAt"] = "not-a-time"
            return reply

        cloud.aws = garbled
        self.assertEqual(self.launch(cloud), 4)
        self.assertTrue(self.evidence.with_suffix(".task-1.json").is_file())
        self.assertFalse(self.evidence.exists())
        cloud.aws = original
        self.assertEqual(self.launch(cloud), 0)
        self.assertEqual(cloud.count("run-task"), 1)

    def test_a_task_aged_out_of_describe_tasks_is_a_clear_operator_stop_never_a_rerun(self):
        # P14-SWEEP-INFRA item 2: ECS keeps a stopped task visible for about an hour only.
        cloud = Cloud("verified", stops_after=10_000)
        self.assertEqual(self.launch(cloud, wait_seconds=60), 4)
        self.clock += timedelta(hours=3)
        cloud.transient = ["missing"] * 1000
        for _ in range(2):
            stderr = io.StringIO()
            with redirect_stderr(stderr):
                self.assertEqual(self.launch(cloud), 4)
            message = stderr.getvalue()
            self.assertIn("aged out of DescribeTasks", message)
            self.assertNotIn("rerun the launcher", message)
            self.assertIn("loader/neptune-loader/" + TASKS[0].rsplit("/", 1)[1], message)
            self.assertIn("outcome=verified", message)
        self.assertEqual(cloud.count("run-task"), 1)
        self.assertFalse(self.evidence.exists())

    def test_an_unavailable_task_listing_between_attempts_is_held_not_refused(self):
        cloud = Cloud("pending", "verified")
        self.fields["APPROVED-LOADER-MAX-ATTEMPTS"] = "1"
        self.assertEqual(self.launch(cloud), 3)
        self.fields["APPROVED-LOADER-MAX-ATTEMPTS"] = "2"
        cloud.list_faults = ["ThrottlingException"]
        self.assertEqual(self.launch(cloud), 4)
        self.assertFalse(self.pins().attempt(2).exists())
        self.assertEqual(self.launch(cloud), 0)
        self.assertEqual(cloud.count("run-task"), 2)

    def test_the_watchers_seal_stops_the_launcher_before_run_task_and_settles_the_window(self):
        cloud = Cloud()
        self.pins().seal.write_text("{}")
        self.assertEqual(self.launch(cloud), 4)
        self.assertEqual(cloud.count("run-task"), 0)
        self.assertTrue(self.pins().attempt(1).is_file())
        # The watcher never proves absence while an intent exists, so the launcher writes the
        # receipt with no attempts; with the seal and one record that is the contract's valid case.
        self.assertEqual(self.receipt()["attempts"], [])
        self.clock = datetime(2026, 11, 30, 19, 30, tzinfo=timezone.utc)
        self.assertEqual(self.watch(cloud)["outcome"], "not-launched")
        self.assertEqual(self.launch(cloud), 4)
        self.assertEqual(cloud.count("run-task"), 0)

    def test_a_running_loader_task_blocks_a_new_attempt_before_any_record(self):
        cloud = Cloud()
        cloud.running_other = [TASKS[5]]
        self.assertEqual(self.launch(cloud), 4)
        self.assertEqual(cloud.count("run-task"), 0)
        self.assertFalse(self.pins().intent.exists())

    def test_an_ambiguous_log_records_no_loader_document_and_the_watcher_holds(self):
        cloud = Cloud("verified")
        cloud.messages = [json.dumps(LOADER_OUTPUTS["verified"][1]), json.dumps(LOADER_OUTPUTS["failed"][1])]
        self.assertEqual(self.launch(cloud), 4)
        self.assertIsNone(self.receipt()["attempts"][0]["loader"])
        with self.assertRaisesRegex(window.WindowHeld, "lacks the loader outcome document"):
            self.watch(cloud)

    def test_signed_inputs_state_and_live_definition_must_agree_before_any_write(self):
        cases = {
            "gate commit": ("fields", "APPROVED-COMMIT", "2" * 40),
            "gate account": ("fields", "APPROVED-WINDOW-ACCOUNT", "4" * 12),
            "gate run": ("fields", "APPROVED-WINDOW-RUN-ID", "other-run"),
            "attempt limit": ("fields", "APPROVED-LOADER-MAX-ATTEMPTS", "21"),
            "cost over budget": ("fields", "LOADER-COST-ESTIMATE-USD", "2.00"),
            "backend": ("fields", "APPROVED-WINDOW-BACKEND-SHA256", "5" * 64),
            "public IP": ("descriptor", "networkConfiguration", {"awsvpcConfiguration": {
                "assignPublicIp": "ENABLED", "subnets": ["subnet-0aaa"], "securityGroups": ["sg-0ccc"]}}),
            "task definition": ("descriptor", "taskDefinitionArn", TASK_DEFINITION[:-1] + "9"),
            "revision": ("descriptor", "releaseRevision", "3" * 40),
            "lease": ("descriptor", "launchBy", "2026-11-30T20:00:00Z"),
            "publication": ("descriptor", "publication", {"version": 1, "accountId": ACCOUNT,
                                                          "clusterResourceId": NEPTUNE_ID, "runId": "run:" + "8" * 32}),
            "image": ("definition", "containerDefinitions", [{"name": "neptune-loader", "image": IMAGE[:-1] + "3",
                                                              "logConfiguration": {"logDriver": "awslogs"}}]),
            "inactive": ("definition", "status", "INACTIVE"),
        }
        for name, (where, key, value) in cases.items():
            with self.subTest(name=name):
                self.setUp()
                cloud = Cloud()
                if where == "fields":
                    self.fields[key] = value
                elif where == "descriptor":
                    cloud.descriptor[key] = value
                else:
                    cloud.definition[key] = value
                with self.assertRaises(ops.OperationError):
                    self.launch(cloud)
                self.assertEqual(cloud.count("run-task"), 0)
                self.assertEqual(list(self.root.glob("loader*")), [])
        cloud = Cloud()
        cloud.descriptor = None
        with self.assertRaisesRegex(ops.OperationError, "withholds"):
            self.launch(cloud)

    def test_a_first_launch_too_close_to_the_lease_end_is_refused_but_a_rerun_is_not(self):
        self.clock = datetime(2026, 11, 30, 18, 58, tzinfo=timezone.utc)
        cloud = Cloud("pending", "verified")
        with self.assertRaisesRegex(ops.OperationError, "lease"):
            self.launch(cloud)
        self.assertEqual(list(self.root.glob("loader*")), [])
        self.clock = NOW
        self.fields["APPROVED-LOADER-MAX-ATTEMPTS"] = "1"
        self.assertEqual(self.launch(cloud), 3)
        self.clock = datetime(2026, 11, 30, 19, 5, tzinfo=timezone.utc)
        self.fields["APPROVED-LOADER-MAX-ATTEMPTS"] = "2"
        self.assertEqual(self.launch(cloud), 0)
        self.assertEqual(cloud.count("run-task"), 2)

    def test_a_foreign_intent_or_a_gap_in_the_attempt_records_stops_the_launcher(self):
        pins = self.pins()
        pins.intent.write_text(json.dumps({"schemaVersion": 1, "runId": "another"}))
        with self.assertRaisesRegex(ops.OperationError, "intent"):
            self.launch(Cloud())
        pins.intent.unlink()
        pins.attempt(2).write_text("{}")
        cloud = Cloud()
        with self.assertRaises(ops.OperationError):
            self.launch(cloud)
        self.assertEqual(cloud.count("run-task"), 0)

    def test_shell_wrapper_is_strict_and_dispatches_the_launcher(self):
        wrapper = launcher.ops.ROOT / "scripts/launch-neptune-loader.sh"
        text = wrapper.read_text()
        self.assertIn("set -euo pipefail", text)
        self.assertIn("from neptune_loader_launch import main", text)
        subprocess.run(["bash", "-n", str(wrapper)], check=True)
        result = subprocess.run(["bash", str(wrapper), "--help"], capture_output=True, text=True, timeout=30,
                                env={**os.environ, "AWS_PROFILE": "none"})
        self.assertEqual(result.returncode, 0)
        self.assertIn("--loader-evidence", result.stdout)


if __name__ == "__main__":
    unittest.main()
