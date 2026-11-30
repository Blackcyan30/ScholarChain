"""P14-T19: run the real plan guards on the change sets that the mocked Terraform test
`infra/terraform/environments/course/tests/loader_window_sequence.tftest.hcl` proves.

Terraform test cannot export a saved plan, so each document here carries exactly the
addresses and actions that the matching run asserts; the guard functions are the real ones.
These are evidence for finding F2; the P14-T21 classes pin its fixes (F2 a and F3).
"""

from pathlib import Path
import re
import sys
from tempfile import TemporaryDirectory
from types import SimpleNamespace
import unittest
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "lib"))
import course_cleanup as cleanup
import course_cleanup_plan as cleanup_plan
import phase12_ops as ops
import test_window_teardown as teardown_fixture
import window_teardown as window


ACCOUNT = "111122223333"
COMMIT = "c" * 40
LOADER = "scholarchain-course-neptune-loader"
ROLE_ARN = f"arn:aws:iam::{ACCOUNT}:role/{LOADER}"
TASK_ARN = f"arn:aws:ecs:us-east-2:{ACCOUNT}:task-definition/{LOADER}:1"
LOG_GROUP = "/scholarchain/course/ecs/neptune-loader"
GRAPH_POLICY = 'aws_s3_bucket_policy.lake_tls["graph"]'
GRAPH_LOADER_POLICY = "aws_iam_policy.data_graph_loader[0]"
PRIVATE_HTTPS = 'aws_vpc_security_group_egress_rule.private_https["neptune_loader"]'
ALB = "aws_lb.runtime[0]"
ALB_ARN = (f"arn:aws:elasticloadbalancing:us-east-2:{ACCOUNT}:loadbalancer/app/"
           "scholarchain-course-runtime/0123456789abcdef")

# The seven loader resources and four of its rules, by address, with their physical IDs.
# Run a2 asserts each leaves the plan when runtime_neptune_loader is null (b3 a subset).
LOADER_RESOURCES = {
    "aws_cloudwatch_log_group.neptune_loader[0]": {"id": LOG_GROUP},
    "aws_ecs_task_definition.neptune_loader[0]": {"id": LOADER, "arn": TASK_ARN},
    "aws_iam_role.neptune_loader[0]": {"id": LOADER, "arn": ROLE_ARN},
    "aws_iam_role.neptune_loader_execution[0]": {"id": f"{LOADER}-execution"},
    "aws_iam_role_policy.neptune_loader[0]": {"id": f"{LOADER}:verify-and-load-pinned-publication"},
    "aws_iam_role_policy.neptune_loader_execution[0]": {
        "id": f"{LOADER}-execution:pull-image-and-send-loader-logs"},
    "aws_security_group.neptune_loader[0]": {"id": "sg-0123456789abcdef0"},
    'aws_vpc_security_group_egress_rule.graph_client["neptune_loader"]': {"id": "sgr-0123456789abcdef1"},
    'aws_vpc_security_group_ingress_rule.neptune_client["neptune_loader"]': {"id": "sgr-0123456789abcdef2"},
    'aws_vpc_security_group_egress_rule.aws_gateway["neptune_loader-s3"]': {"id": "sgr-0123456789abcdef3"},
    'aws_vpc_security_group_egress_rule.aws_gateway["neptune_loader-dynamodb"]': {"id": "sgr-0123456789abcdef4"},
}


def row(address, actions, before, after=None):
    return {"address": address, "mode": "managed", "type": address.split(".", 1)[0],
            "provider_name": cleanup.AWS_PROVIDER,
            "change": {"actions": actions, "before": before, "after": after, "after_unknown": {}}}


def loader_rows(actions):
    after = None if actions == ["delete"] else "same"
    return [row(address, actions, dict(before), dict(before) if after else None)
            for address, before in sorted(LOADER_RESOURCES.items())]


def policy_update():
    return row(GRAPH_POLICY, ["update"], {"id": "scholarchain-course-graph", "policy": "{with freeze}"},
               {"id": "scholarchain-course-graph", "policy": "{without freeze}"})


def cleanup_document(rows):
    variables = {"course_cleanup_enabled": True, "ephemeral": True, "environment": "course",
                 "region": "us-east-2", "aws_account_id": ACCOUNT}
    return {"format_version": cleanup.PLAN_FORMAT_VERSION, "applyable": True, "complete": True,
            "errored": False, "variables": {key: {"value": value} for key, value in variables.items()},
            "resource_changes": sorted(rows, key=lambda item: item["address"])}


class SecondAdmissionTest(unittest.TestCase):
    """Case (a2): a new admission with the loader dropped, saved by plan.sh."""

    def test_deploy_guard_refuses_the_dropped_loader(self):
        document = {"resource_changes": loader_rows(["delete"]) + [policy_update()]}
        for operation in ("foundation", "release"):
            with self.subTest(operation=operation), self.assertRaisesRegex(
                    ops.OperationError,
                    r"replacement/deletion requires human handling: aws_cloudwatch_log_group\.neptune_loader\[0\]"):
                ops.change_summary(document, operation)

    def test_every_loader_deletion_but_a_task_replacement_is_refused_alone(self):
        for address, before in LOADER_RESOURCES.items():
            with self.subTest(address=address), self.assertRaisesRegex(ops.OperationError, "human handling"):
                ops.change_summary({"resource_changes": [row(address, ["delete"], dict(before))]}, "release")
        replaced = row("aws_ecs_task_definition.neptune_loader[0]", ["delete", "create"],
                       dict(LOADER_RESOURCES["aws_ecs_task_definition.neptune_loader[0]"]), {})
        self.assertEqual(ops.change_summary({"resource_changes": [replaced]}, "release")["actions"],
                         {"create": 1, "update": 0, "delete": 1})


class NewLoaderViewTest(unittest.TestCase):
    """Case (a1d), P14-T21: a new loader view for a later window plans on the same twelve
    addresses, a task replacement and two policy updates, which the deploy guard allows."""

    def document(self):
        task = "aws_ecs_task_definition.neptune_loader[0]"
        policy = "aws_iam_role_policy.neptune_loader[0]"
        changed = {
            task: (["delete", "create"], dict(LOADER_RESOURCES[task]), {}),
            policy: (["update"], dict(LOADER_RESOURCES[policy]), dict(LOADER_RESOURCES[policy])),
        }
        rows = [row(address, *changed[address]) if address in changed
                else row(address, ["no-op"], dict(before), dict(before))
                for address, before in sorted(LOADER_RESOURCES.items())]
        rows.append(row(PRIVATE_HTTPS, ["no-op"], {"id": "sgr-0123456789abcdef5"}, {"id": "sgr-0123456789abcdef5"}))
        return {"resource_changes": rows + [policy_update()]}

    def test_deploy_guard_allows_the_new_view_on_the_same_addresses(self):
        document = self.document()
        self.assertEqual(len(document["resource_changes"]), len(LOADER_RESOURCES) + 2)
        self.assertFalse([item for item in document["resource_changes"] if item["change"]["actions"] == ["delete"]])
        for operation in ("foundation", "release"):
            with self.subTest(operation=operation):
                self.assertEqual(ops.change_summary(document, operation)["actions"],
                                 {"create": 1, "update": 2, "delete": 1})


class HumanCleanupTest(unittest.TestCase):
    """Case (b3): the cleanup plan with the window variables and the loader dropped."""

    target = cleanup.CleanupTarget(ACCOUNT, COMMIT)

    def test_cleanup_plan_refuses_the_two_policy_updates_first(self):
        loader_policy = row(GRAPH_LOADER_POLICY, ["update"], {"id": "graph-loader", "policy": "{grant}"},
                            {"id": "graph-loader", "policy": "{no grant}"})
        document = cleanup_document(loader_rows(["delete"]) + [policy_update(), loader_policy])
        _, offending = cleanup_plan._counts(document)
        self.assertEqual(offending, [f"{GRAPH_LOADER_POLICY} update", f"{GRAPH_POLICY} update"])
        self.assertEqual(cleanup_plan._protected_touch(document, cleanup.ProtectedResources(
            "archive-bucket", f"arn:aws:kms:us-east-2:{ACCOUNT}:key/11111111-1111-1111-1111-111111111111",
            "backend-bucket", "course/terraform.tfstate")), GRAPH_POLICY)

    def test_allowlist_refuses_every_loader_deletion(self):
        for address, before in LOADER_RESOURCES.items():
            document = cleanup_document([row(address, ["delete"], dict(before))])
            with self.subTest(address=address), self.assertRaisesRegex(
                    cleanup.CleanupError, "cleanup would delete a protected or unsupported resource"):
                cleanup.planned_deletions(document, self.target)

    def test_control_the_alb_alone_is_an_allowed_cleanup_deletion(self):
        document = cleanup_document([row(ALB, ["delete"], {"id": ALB_ARN})])
        self.assertEqual(cleanup.planned_deletions(document, self.target),
                         (cleanup.ResourceIdentity(ALB, ALB_ARN),))


class WindowRetirementTest(unittest.TestCase):
    """Case (c2): the S7 retirement with the loader kept unchanged."""

    def document(self, *extra):
        document = teardown_fixture.plan_document()
        document["resource_changes"].extend(extra)
        return document

    def test_retirement_accepts_the_kept_loader_and_its_private_https_rule(self):
        scoped = window.inspect_plan(self.document(
            *loader_rows(["no-op"]), row(PRIVATE_HTTPS, ["delete"], {"id": "sgr-0123456789abcdef5"}),
        ), teardown_fixture.approval())
        self.assertIn(PRIVATE_HTTPS, {item.address for item in scoped.deletions})
        self.assertFalse({item.address for item in scoped.deletions} & LOADER_RESOURCES.keys())

    def test_retirement_without_image_pins_cannot_delete_the_services(self):
        service = 'aws_ecs_service.runtime["graph"]'
        document = self.document()
        document["resource_changes"] = [item for item in document["resource_changes"]
                                        if item["address"] != service]
        document["resource_changes"].append(row(service, ["delete"], {"id": "service"}))
        with self.assertRaisesRegex(ops.OperationError, "window cannot delete aws_ecs_service"):
            window.inspect_plan(document, teardown_fixture.approval())

    def test_retirement_cannot_drop_the_loader(self):
        for address, before in LOADER_RESOURCES.items():
            with self.subTest(address=address), self.assertRaisesRegex(ops.OperationError, "window cannot delete"):
                window.inspect_plan(self.document(row(address, ["delete"], dict(before))),
                                    teardown_fixture.approval())


GIT_SHA_PIN = f'runtime_image_git_sha = "{COMMIT}"\n'
DIGEST_PIN = f'runtime_image_digest  = "sha256:{"d" * 64}"\n'
# The S7 retire file (P14-T21 template) with fixture values: the release file with every
# desired count 0, both retirements, and both image pins that plan.sh passed by -var.
RETIRE_BODY = """owner                                 = "offline-fixture"
expiration_date                       = "2027-01-01"
enable_neptune                        = true # the window keeps its writer pin until retired
course_window_retirement_enabled      = true
course_window_neptune_deletion_waiver = true
course_window_admission = {
  run_id    = "p14-spark-1"
  launch_by = "2026-11-30T09:00:00Z"
}
runtime_desired_counts = { query = 0, graph = 0, evidence = 0 }
runtime_neptune_loader = {
  tenant                   = "course"
  publication_index_sha256 = "7777777777777777777777777777777777777777777777777777777777777777"
  window_run_id            = "p14-spark-1"
  launch_by                = "2026-11-30T09:00:00Z"
  image_digest             = "sha256:dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"
}
/* paid egress and Neptune leave with the window */
course_retire_nat     = true
course_retire_neptune = true
"""


class TerraformReached(Exception):
    """Raised by the stand-in target the moment save_window_plan reaches AWS or Terraform."""


class StandInTarget:
    account, environment = ACCOUNT, "course"

    def __init__(self):
        self.calls = []

    def identify(self):
        self.calls.append("identify")
        raise TerraformReached

    def tf(self, *args, **options):
        self.calls.append("tf")
        raise TerraformReached


class RetireVarFileTest(unittest.TestCase):
    """F3 (P14-T21): teardown-window passes only --var-file, so the S7 retire file itself
    must carry both image pins while the release keeps the loader or the ECS services."""

    def save(self, text, name="course-retire.tfvars"):
        with TemporaryDirectory() as temp:
            path = Path(temp)
            (path / name).write_text(text, encoding="utf-8")
            (path / "backend.hcl").write_text('bucket = "fixture"\n', encoding="utf-8")
            args = SimpleNamespace(
                run_id="p14-spark-1", launch_by="2026-11-30T09:00:00Z", release="emr-spark-8.2.0",
                cost_usd="0.07", plan=path / "course-retire.tfplan", backend_config=path / "backend.hcl",
                var_file=path / name)
            target = StandInTarget()
            with mock.patch.object(window.release_tools, "clean_commit", return_value=COMMIT):
                try:
                    window.save_window_plan(args, target)
                except TerraformReached:
                    pass
            return target.calls

    def assert_refused(self, text, name="course-retire.tfvars", message="must carry runtime_image_git_sha"):
        target_calls = []
        with self.assertRaisesRegex(ops.OperationError, message):
            target_calls = self.save(text, name)
        self.assertEqual(target_calls, [])

    def test_the_runbook_retire_file_without_pins_is_refused_before_terraform(self):
        self.assert_refused(RETIRE_BODY)

    def test_each_missing_or_unusable_pin_is_refused(self):
        null_digest = 'runtime_image_digest = null\n'
        nested = RETIRE_BODY.replace("runtime_desired_counts = {",
                                     "runtime_desired_counts = {\n  " + DIGEST_PIN.strip() + ",", 1)
        for label, text in {
            "no git sha": RETIRE_BODY + DIGEST_PIN,
            "no digest": RETIRE_BODY + GIT_SHA_PIN,
            "digest commented out": RETIRE_BODY + GIT_SHA_PIN + "# " + DIGEST_PIN,
            "digest in a block comment": RETIRE_BODY + GIT_SHA_PIN + "/*\n" + DIGEST_PIN + "*/\n",
            "digest null": RETIRE_BODY + GIT_SHA_PIN + null_digest,
            "digest not pinned": RETIRE_BODY + GIT_SHA_PIN + 'runtime_image_digest = "latest"\n',
            "digest only nested": nested + GIT_SHA_PIN,
        }.items():
            with self.subTest(label):
                self.assert_refused(text)

    def test_the_loader_alone_or_the_services_alone_still_need_the_pins(self):
        loader_only = RETIRE_BODY.replace("runtime_desired_counts = { query = 0, graph = 0, evidence = 0 }\n", "")
        services_only = re.sub(r"runtime_neptune_loader = \{.*?\n\}\n", "runtime_neptune_loader = null\n",
                               RETIRE_BODY, count=1, flags=re.DOTALL)
        self.assertIn("runtime_neptune_loader = null\n/*", services_only)
        for label, text in {"loader kept": loader_only, "services kept": services_only}.items():
            with self.subTest(label):
                self.assert_refused(text)

    def test_a_json_retire_file_without_pins_is_refused(self):
        document = ('{"runtime_desired_counts": {"query": 0}, "runtime_image_git_sha": "%s"}' % COMMIT)
        self.assert_refused(document, name="course-retire.tfvars.json")

    def test_unreadable_var_file_shapes_fail_closed(self):
        for label, text in {
            "heredoc": RETIRE_BODY + GIT_SHA_PIN + "runtime_image_digest = <<EOT\nsha256:x\nEOT\n",
            "template": RETIRE_BODY + GIT_SHA_PIN + 'runtime_image_digest = "${var.digest}"\n',
            "unbalanced": RETIRE_BODY + GIT_SHA_PIN + DIGEST_PIN + "runtime_graph_views = {\n",
            "duplicate": RETIRE_BODY + GIT_SHA_PIN + DIGEST_PIN + DIGEST_PIN,
        }.items():
            with self.subTest(label):
                self.assert_refused(text, message="retire --var-file")

    def test_the_complete_retire_file_reaches_terraform(self):
        self.assertEqual(self.save(RETIRE_BODY + GIT_SHA_PIN + DIGEST_PIN), ["identify"])
        document = ('{"runtime_desired_counts": {"query": 0}, "runtime_image_git_sha": "%s",'
                    ' "runtime_image_digest": "sha256:%s"}' % (COMMIT, "d" * 64))
        self.assertEqual(self.save(document, name="course-retire.tfvars.json"), ["identify"])

    def test_a_window_without_a_release_needs_no_pins(self):
        before_release = RETIRE_BODY.split("runtime_desired_counts", 1)[0] + \
            "course_retire_nat     = true\ncourse_retire_neptune = true\n"
        self.assertEqual(self.save(before_release), ["identify"])


if __name__ == "__main__":
    unittest.main()
