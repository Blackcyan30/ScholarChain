"""P14-T16-R0: every gated plan path either accepts emr.tf's intent record or never plans it.

`terraform_data.emr_security_configuration_intent[0]` is a Terraform-only record (builtin
provider, no AWS object) whose update replaces the EMR security configuration. Deploy plans may
create it but never delete or replace it; NAT-off may create it (so the NAT can always be
turned off, even before plan B is applied) and nothing else; rollback and the S7 window never
plan it; the window state inventory takes it by its exact address. No AWS, no Terraform apply."""

import json
from pathlib import Path
import re
import sys
import unittest
from unittest.mock import Mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "lib"))
import course_cleanup as cleanup
import phase12_ops as ops
import retirement_core as core
import retirement_io as readback
import window_teardown as window
from test_window_teardown import ACCOUNT, approval, plan_document as window_plan, row as window_row


EMR_TF = Path(__file__).resolve().parents[2] / "infra/terraform/environments/course/emr.tf"
INTENT = "terraform_data.emr_security_configuration_intent[0]"
INTENT_ID = "0b7c2f4e-9d1a-4c3b-8e5f-6a7b8c9d0e1f"
BUILTIN = "terraform.io/builtin/terraform"
CONFIGURATION = "aws_emr_security_configuration.bounded[0]"
INTENT_STATE = {"id": INTENT_ID, "input": "a" * 64, "output": "a" * 64, "triggers_replace": None}


def planned(address, actions, provider=None, before=None, after=None):
    builtin = address.startswith("terraform_data.")
    return {"address": address, "mode": "managed", "type": address.split(".", 1)[0],
            "provider_name": provider or (BUILTIN if builtin else core.AWS_PROVIDER),
            "change": {"actions": actions, "before": before, "after": after, "after_unknown": {}}}


NAT_REMOVALS = [planned("aws_nat_gateway.private_egress[0]", ["delete"], before={"id": "nat-aaaaaaaa"}),
                planned("aws_eip.nat[0]", ["delete"], before={"id": "eipalloc-aaaaaaaa"})]


class TheAddressMatchesTheTerraformTest(unittest.TestCase):
    def test_every_gate_names_the_record_emr_tf_declares(self):
        text = EMR_TF.read_text(encoding="utf-8")
        block = re.search(r'resource "terraform_data" "emr_security_configuration_intent" \{\n'
                          r'  count = local\.pipeline_ebs_key_live \? 1 : 0\n', text)
        self.assertIsNotNone(block, "emr.tf no longer declares the single-instance intent record")
        self.assertEqual({ops.EMR_INTENT_ADDRESS, core.INTENT_ADDRESS, cleanup.INTENT_ADDRESS}, {INTENT})
        self.assertEqual({core.BUILTIN_PROVIDER, cleanup.BUILTIN_PROVIDER}, {BUILTIN})


class DeployPlanGateTest(unittest.TestCase):
    def test_nat_off_may_create_the_record_and_nothing_else(self):
        summary = ops.change_summary({"resource_changes": NAT_REMOVALS + [planned(INTENT, ["create"])]},
                                     "nat-off")
        self.assertEqual(summary["actions"], {"create": 1, "update": 0, "delete": 2})
        self.assertEqual(summary["high_cost"][0]["address"], "aws_nat_gateway.private_egress[0]")
        for extra in (planned(INTENT, ["update"]), planned(INTENT, ["delete"]),
                      planned(INTENT, ["delete", "create"]), planned("terraform_data.other[0]", ["create"]),
                      planned("terraform_data.emr_security_configuration_intent[1]", ["create"]),
                      planned(CONFIGURATION, ["create"]), planned(CONFIGURATION, ["delete", "create"])):
            with self.subTest(extra=extra["address"], actions=extra["change"]["actions"]):
                with self.assertRaisesRegex(ops.OperationError, "NAT-off"):
                    ops.change_summary({"resource_changes": NAT_REMOVALS + [extra]}, "nat-off")

    def test_deploy_plans_create_the_record_but_never_delete_or_replace(self):
        for operation in ("foundation", "release"):
            with self.subTest(operation=operation):
                summary = ops.change_summary({"resource_changes": [planned(INTENT, ["create"])]}, operation)
                self.assertEqual(summary["actions"]["create"], 1)
                for changes in ([planned(INTENT, ["delete"])], [planned(INTENT, ["delete", "create"])],
                                [planned(INTENT, ["update"]), planned(CONFIGURATION, ["delete", "create"])]):
                    with self.assertRaisesRegex(ops.OperationError, "replacement/deletion"):
                        ops.change_summary({"resource_changes": changes}, operation)

    def test_rollback_never_plans_the_record(self):
        for actions in (["create"], ["update"], ["delete"]):
            with self.subTest(actions=actions), self.assertRaises(ops.OperationError):
                ops.change_summary({"resource_changes": [planned(INTENT, actions)]}, "rollback")


class WindowRetirementGateTest(unittest.TestCase):
    def plan_with(self, item):
        document = window_plan()
        document["resource_changes"].append(item)
        return document

    def test_the_window_keeps_the_record_and_its_configuration(self):
        record = window_row(INTENT, ["no-op"], INTENT_STATE, INTENT_STATE) | {"provider_name": BUILTIN}
        scope = window.inspect_plan(self.plan_with(record), approval())
        self.assertNotIn(INTENT, {item.address for item in scope.deletions + scope.updates})

    def test_the_window_never_plans_the_record_or_another_builtin_resource(self):
        bad = [
            window_row(INTENT, ["no-op"], INTENT_STATE, INTENT_STATE),  # AWS provider on the record
            window_row("terraform_data.other[0]", ["no-op"], INTENT_STATE, INTENT_STATE) | {"provider_name": BUILTIN},
            window_row(INTENT, ["create"], None, INTENT_STATE) | {"provider_name": BUILTIN},
            window_row(INTENT, ["update"], INTENT_STATE, INTENT_STATE) | {"provider_name": BUILTIN},
            window_row(INTENT, ["delete"], INTENT_STATE) | {"provider_name": BUILTIN},
            window_row(CONFIGURATION, ["delete"], {"id": "scholarchain-course-bounded-v1"}),
        ]
        for item in bad:
            with self.subTest(address=item["address"], actions=item["change"]["actions"]):
                with self.assertRaises(ops.OperationError):
                    window.inspect_plan(self.plan_with(item), approval())


class WindowStateInventoryTest(unittest.TestCase):
    ARCHIVE_KEY = f"arn:aws:kms:us-east-2:{ACCOUNT}:key/44444444-4444-4444-4444-444444444444"

    def setUp(self):
        self.reader = readback.AwsRetirementReadback()
        self.reader.target = Mock(account=ACCOUNT, environment="course")

        def aws(service, *_):
            if service == "kms":
                return {"KeyMetadata": {"Arn": self.ARCHIVE_KEY, "KeyState": "Enabled"}}
            return {"ServerSideEncryption": "AES256", "ContentLength": 1}
        self.reader.target.aws.side_effect = aws
        self.protected = core.ProtectedResources("scholarchain-course-archive", self.ARCHIVE_KEY,
                                                 "scholarchain-tfstate", "state")

    def state(self, *rows):
        self.reader.target.tf.return_value = json.dumps({"format_version": "1.0", "values": {"root_module": {
            "resources": [{"mode": "managed", "provider_name": provider, "address": address,
                           "values": {"id": identity}} for address, provider, identity in rows]}}})

    def test_the_inventory_takes_the_record_by_its_exact_address_only(self):
        self.state((INTENT, BUILTIN, INTENT_ID), ("aws_eip.nat[0]", core.AWS_PROVIDER, "eipalloc-aaaaaaaa"))
        inventory = self.reader.observe(self.protected)
        self.assertIn(core.ResourceIdentity(INTENT, INTENT_ID), inventory.resources)
        for item in (("terraform_data.other[0]", BUILTIN, INTENT_ID), (INTENT, core.AWS_PROVIDER, INTENT_ID),
                     ("aws_eip.nat[0]", BUILTIN, "eipalloc-aaaaaaaa")):
            with self.subTest(row=item):
                self.state(item)
                with self.assertRaisesRegex(ops.OperationError, "unsupported resource"):
                    self.reader.observe(self.protected)


if __name__ == "__main__":
    unittest.main()
