"""P14-T2-R1 finding 2: the human cleanup can retire the Terraform-owned EMR EBS key.

`plan.sh --cleanup --retire-emr-ebs-key` deletes the key (scheduled after the 7-day window), its
alias, the EMR security configuration and the two key grants in the EMR role policies. The
evidence archive, its key and the state backend stay protected. No AWS, no Terraform apply."""

from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch

from scripts.lib import course_cleanup as cleanup
from scripts.lib import course_cleanup_cli as cli
from scripts.lib import course_cleanup_plan as planner
from scripts.tests.test_course_cleanup import (
    ACCOUNT, ARCHIVE_BUCKET, COMMIT, KEY_ARN, NAT_ADDR, NAT_ID, REGION, STATE_BUCKET, change,
)
from scripts.tests import test_course_cleanup_plan as plan_tests

FakeTerraform, plan_document = plan_tests.FakeTerraform, plan_tests.plan_document

KEY_ID = "22222222-2222-2222-2222-222222222222"
EMR_KEY_ARN = f"arn:aws:kms:{REGION}:{ACCOUNT}:key/{KEY_ID}"
ALIAS = "alias/scholarchain-course-emr-ebs"
CONFIGURATION = "scholarchain-course-bounded-v1"


def key_deletions(**key_fields):
    fields = {"arn": EMR_KEY_ARN, "key_id": KEY_ID, "deletion_window_in_days": 7, "multi_region": False,
              **key_fields}
    return (
        change("aws_kms_key.emr_ebs[0]", KEY_ID, **fields),
        change("aws_kms_alias.emr_ebs[0]", ALIAS, name=ALIAS, target_key_id=KEY_ID),
        change("aws_emr_security_configuration.bounded[0]", CONFIGURATION, name=CONFIGURATION),
        change('aws_iam_role_policy.emr_storage_key["service"]',
               "scholarchain-course-emr-service:use-approved-ebs-key"),
        change('aws_iam_role_policy.emr_storage_key["ec2"]', "scholarchain-course-emr-ec2:use-approved-ebs-key"),
    )


def plan(*changes):
    return {**plan_document(*changes), "variables": {key: {"value": value} for key, value in {
        "course_cleanup_enabled": True, "ephemeral": True, "region": REGION, "environment": "course",
        "aws_account_id": ACCOUNT}.items()}}


class KeyRetirementDeletionTest(unittest.TestCase):
    target = cleanup.CleanupTarget(ACCOUNT, COMMIT)

    def test_the_key_its_alias_configuration_and_grants_are_deletable_by_exact_identity(self):
        deletions = cleanup.planned_deletions(plan(change(NAT_ADDR, NAT_ID), *key_deletions()), self.target)
        self.assertEqual({item.address for item in deletions} - {NAT_ADDR}, {
            "aws_kms_key.emr_ebs[0]", "aws_kms_alias.emr_ebs[0]", "aws_emr_security_configuration.bounded[0]",
            'aws_iam_role_policy.emr_storage_key["service"]', 'aws_iam_role_policy.emr_storage_key["ec2"]'})

    def test_other_identities_windows_and_keys_stay_refused(self):
        bad = {
            "window": key_deletions(**{"deletion_window_in_days": 30})[0],
            "multi-Region": change("aws_kms_key.emr_ebs[0]", KEY_ID, deletion_window_in_days=7, multi_region=True),
            "alias name": change("aws_kms_alias.emr_ebs[0]", "alias/other", target_key_id=KEY_ID),
            "configuration": change("aws_emr_security_configuration.bounded[0]", "other-config"),
            "role swap": change('aws_iam_role_policy.emr_storage_key["service"]',
                                "scholarchain-course-emr-ec2:use-approved-ebs-key"),
            "other policy": change('aws_iam_role_policy.emr_storage_key["ec2"]',
                                   "scholarchain-course-emr-ec2:pass-only-course-instance-role"),
            "archive key": change("aws_kms_key.archive", KEY_ARN.rsplit("/", 1)[1]),
            "terraform archive key": change("aws_kms_key.evidence_archive", KEY_ARN.rsplit("/", 1)[1], arn=KEY_ARN,
                                            deletion_window_in_days=7, multi_region=False),
            "terraform archive alias": change("aws_kms_alias.evidence_archive",
                                              "alias/scholarchain-course-evidence-archive"),
            "other role policy": change("aws_iam_role_policy.emr_ec2_pass[0]",
                                        "scholarchain-course-emr-service:pass-only-course-instance-role"),
        }
        for name, item in bad.items():
            with self.subTest(name=name), self.assertRaises(cleanup.CleanupError):
                cleanup.planned_deletions(plan(change(NAT_ADDR, NAT_ID), item), self.target)


class KeyRetirementPlanTest(unittest.TestCase):
    # Borrow the cleanup plan fixture without re-running its own tests here.
    setUp = plan_tests.CleanupPlanTest.setUp
    argv = plan_tests.CleanupPlanTest.argv
    run_plan = plan_tests.CleanupPlanTest.run_plan
    receipt = plan_tests.CleanupPlanTest.receipt

    def test_the_retirement_flag_plans_the_key_and_stays_delete_only(self):
        self.terraform = FakeTerraform(plan_document(*self.deletions, *key_deletions()))
        code, out, err = self.run_plan("--retire-emr-ebs-key")
        self.assertEqual((code, err), (0, ""))
        overrides = self.plan.with_name(self.plan.name + ".overrides.tfvars").read_text()
        self.assertIn("course_retire_emr_ebs_key = true", overrides)
        self.assertIn("retire_emr_ebs_key", self.receipt()["retirements"])
        self.assertIn("==> delete aws_kms_key.emr_ebs[0]", out)

    def test_an_emr_key_resource_naming_the_archive_key_is_still_protected(self):
        smuggled = change("aws_kms_key.emr_ebs[0]", KEY_ARN.rsplit("/", 1)[1], arn=KEY_ARN,
                          deletion_window_in_days=7, multi_region=False)
        code, _, err = self.run_plan(terraform=FakeTerraform(plan_document(*self.deletions, smuggled)))
        self.assertEqual(code, 1)
        self.assertIn("protected", err)
        self.assertFalse(self.plan.exists())


    def test_the_retirement_flag_never_lets_the_archive_key_or_its_alias_go(self):
        # G10 (P14-T4): the foundation's archive key and alias, by their own ARN or another one.
        other_id = "33333333-3333-3333-3333-333333333333"
        archive = {
            "archive key by its ARN": change("aws_kms_key.evidence_archive", KEY_ARN.rsplit("/", 1)[1], arn=KEY_ARN,
                                             deletion_window_in_days=30, multi_region=False),
            "archive key by another ARN": change(
                "aws_kms_key.evidence_archive", other_id, arn=f"arn:aws:kms:{REGION}:{ACCOUNT}:key/{other_id}",
                deletion_window_in_days=7, multi_region=False),
            "archive alias": change("aws_kms_alias.evidence_archive", "alias/scholarchain-course-evidence-archive",
                                    name="alias/scholarchain-course-evidence-archive", target_key_id=other_id),
        }
        for name, item in archive.items():
            with self.subTest(name=name):
                terraform = FakeTerraform(plan_document(*self.deletions, *key_deletions(), item))
                code, _, err = self.run_plan("--retire-emr-ebs-key", terraform=terraform)
                self.assertEqual(code, 1)
                self.assertIn("protected", err)
                self.assertFalse(self.plan.exists())
                self.assertFalse(planner.ops.sidecar(self.plan).exists())
                self.assertFalse(list(self.directory.glob("*.overrides.tfvars")))


class KeyRetirementReadbackTest(unittest.TestCase):
    def setUp(self):
        self.target = Mock(account=ACCOUNT, environment="course")
        with patch.object(cli.ops, "Target", return_value=self.target):
            self.provider = cli.AwsCleanupProvider(SimpleNamespace())

    def verify(self, item):
        identity = cli.core.ResourceIdentity(item["address"], item["change"]["before"]["id"])
        self.provider.verify_removed({"resource_changes": [item]}, (identity,))

    def replies(self, mapping):
        def aws(service, operation, *args):
            reply = mapping[operation]
            if isinstance(reply, Exception):
                raise reply
            return reply
        self.target.aws.side_effect = aws

    def test_the_key_must_be_pending_deletion_or_gone(self):
        key = key_deletions()[0]
        for state in ("PendingDeletion",):
            self.replies({"describe-key": {"KeyMetadata": {"Arn": EMR_KEY_ARN, "KeyState": state}}})
            self.verify(key)
        self.replies({"describe-key": cli.ops.AwsCommandError("NotFoundException")})
        self.verify(key)
        for state in ("Enabled", "Disabled"):
            with self.subTest(state=state):
                self.replies({"describe-key": {"KeyMetadata": {"Arn": EMR_KEY_ARN, "KeyState": state}}})
                with self.assertRaisesRegex(cli.ops.OperationError, "still present"):
                    self.verify(key)

    def test_alias_configuration_and_policies_must_be_absent(self):
        alias, configuration, service, ec2 = key_deletions()[1:]
        self.replies({"list-aliases": {"Aliases": [{"AliasName": "alias/other"}]}})
        self.verify(alias)
        self.replies({"list-aliases": {"Aliases": [{"AliasName": ALIAS}]}})
        with self.assertRaisesRegex(cli.ops.OperationError, "still present"):
            self.verify(alias)
        self.replies({"describe-security-configuration": cli.ops.AwsCommandError("InvalidRequestException")})
        self.verify(configuration)
        self.replies({"describe-security-configuration": {"Name": CONFIGURATION}})
        with self.assertRaisesRegex(cli.ops.OperationError, "still present"):
            self.verify(configuration)
        for policy in (service, ec2):
            self.replies({"get-role-policy": cli.ops.AwsCommandError("NoSuchEntity")})
            self.verify(policy)
            self.replies({"get-role-policy": {"PolicyName": "use-approved-ebs-key"}})
            with self.assertRaisesRegex(cli.ops.OperationError, "still present"):
                self.verify(policy)
        self.replies({"get-role-policy": cli.ops.AwsCommandError("AccessDenied")})
        with self.assertRaisesRegex(cli.ops.OperationError, "AccessDenied"):
            self.verify(service)


if __name__ == "__main__":
    unittest.main()
