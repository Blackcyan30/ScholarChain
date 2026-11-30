"""P14-T19: run the real plan guards on the change sets that the mocked Terraform test
`infra/terraform/environments/course/tests/loader_window_sequence.tftest.hcl` proves.

Terraform test cannot export a saved plan, so each document here carries exactly the
addresses and actions that the matching run asserts; the guard functions are the real ones.
These are evidence for finding F2 and fix nothing.
"""

from pathlib import Path
import sys
import unittest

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


if __name__ == "__main__":
    unittest.main()
