"""Exercise cleanup authorization with saved-plan and inventory fixtures only."""

from copy import deepcopy
from dataclasses import replace
import unittest

from scripts.lib import course_cleanup as cleanup


ACCOUNT = "111122223333"
REGION = "us-east-2"
COMMIT = "c" * 40
PLAN_SHA = "a" * 64
ARCHIVE_SHA = "e" * 64
ARCHIVE_BUCKET = "scholarchain-course-evidence-fixture"
STATE_BUCKET = "scholarchain-course-state-fixture"
KEY_ARN = f"arn:aws:kms:{REGION}:{ACCOUNT}:key/11111111-1111-1111-1111-111111111111"
STATE_KEY_ARN = f"arn:aws:kms:{REGION}:{ACCOUNT}:key/22222222-2222-2222-2222-222222222222"
NAT_ADDR = "aws_nat_gateway.private_egress[0]"
NAT_ID = "nat-0123456789abcdef0"
DASHBOARD_ADDR = 'aws_cloudwatch_dashboard.course["pipeline"]'
DASHBOARD_ID = "scholarchain-course-pipeline"
NEPTUNE_ADDR = "aws_neptune_cluster.graph[0]"
NEPTUNE_ID = "scholarchain-course-graph"


def change(address, identity, actions=None, **fields):
    return {
        "address": address,
        "mode": "managed",
        "type": address.split(".", 1)[0],
        "provider_name": "registry.terraform.io/hashicorp/aws",
        "change": {
            "actions": ["delete"] if actions is None else actions,
            "before": {"id": identity, **fields},
            "after": None,
        },
    }


class CourseCleanupTest(unittest.TestCase):
    def setUp(self):
        self.target = cleanup.CleanupTarget(ACCOUNT, COMMIT)
        self.protected = cleanup.ProtectedResources(
            ARCHIVE_BUCKET, KEY_ARN, STATE_BUCKET, "course/terraform.tfstate", STATE_KEY_ARN
        )
        self.nat = cleanup.ResourceIdentity(NAT_ADDR, NAT_ID)
        self.dashboard = cleanup.ResourceIdentity(DASHBOARD_ADDR, DASHBOARD_ID)
        self.neptune = cleanup.ResourceIdentity(NEPTUNE_ADDR, NEPTUNE_ID)
        self.retained = (
            cleanup.ResourceIdentity('aws_s3_bucket.lake["report"]', ARCHIVE_BUCKET),
            cleanup.ResourceIdentity('aws_dynamodb_table.data["RunLedger"]', "course-run-ledger"),
        )
        self.before = cleanup.CleanupInventory(
            ACCOUNT, self.protected, (self.dashboard, self.neptune, self.nat, *self.retained)
        )
        self.archive = cleanup.ArchiveAcceptance(
            self.target, ARCHIVE_BUCKET, KEY_ARN, ARCHIVE_SHA,
            (cleanup.DashboardEvidence(DASHBOARD_ID, "b" * 64, "d" * 64),),
        )
        self.reviewed = (self.nat, self.dashboard, self.neptune)
        self.plan = {
            "format_version": "1.2",
            "complete": True,
            "applyable": True,
            "errored": False,
            "variables": {
                "course_cleanup_enabled": {"value": True},
                "ephemeral": {"value": True},
                "region": {"value": REGION},
                "environment": {"value": "course"},
                "aws_account_id": {"value": ACCOUNT},
            },
            "resource_changes": [
                change(DASHBOARD_ADDR, DASHBOARD_ID),
                change(NAT_ADDR, NAT_ID),
                change(NEPTUNE_ADDR, NEPTUNE_ID, skip_final_snapshot=False,
                       deletion_protection=False,
                       final_snapshot_identifier="scholarchain-course-graph-final"),
                change('aws_s3_bucket.lake["report"]', ARCHIVE_BUCKET, ["no-op"]),
            ],
        }

    def approval(self, before=None, archive=None, reviewed=None):
        return cleanup.CleanupApproval(
            self.target, PLAN_SHA, cleanup.deletion_digest(reviewed or self.reviewed),
            cleanup.inventory_digest(before or self.before),
            cleanup.archive_digest(archive or self.archive),
        )

    def authorize(self, **overrides):
        arguments = {
            "target": self.target,
            "plan_sha256": PLAN_SHA,
            "approval": self.approval(),
            "reviewed_deletions": self.reviewed,
            "before": self.before,
            "protected": self.protected,
            "archive": self.archive,
        }
        return cleanup.authorize_cleanup(overrides.pop("plan", self.plan), **(arguments | overrides))

    def test_authorized_plan_requires_and_preserves_exact_inventory(self):
        result = self.authorize(reviewed_deletions=tuple(reversed(self.reviewed)))
        self.assertEqual(result.deletions, tuple(sorted(self.reviewed)))
        after = cleanup.CleanupInventory(ACCOUNT, self.protected, tuple(reversed(self.retained)))
        self.assertEqual(cleanup.verify_after(result, after), tuple(sorted(self.retained)))

    def test_state_addresses_accept_quoted_keys_with_dots_and_slashes(self):
        retained = ('aws_vpc_security_group_ingress_rule.ingress_https["203.0.113.4/32"]',
                    'aws_s3_bucket.lake["a.b/c:d"]')
        resources = tuple(cleanup.ResourceIdentity(address, "sgr-0123456789abcdef0")
                          for address in retained)
        inventory = replace(self.before, resources=(*self.before.resources, *resources))
        self.assertEqual(len(cleanup.inventory_digest(inventory)), 64)
        identity = cleanup.managed_identity(retained[0], {"id": "sgr-0123456789abcdef0"})
        self.assertEqual(identity.address, retained[0])
        for hostile in ('aws_s3_bucket.lake["a"b"]', 'aws_s3_bucket.lake["a\\"]',
                        'aws_s3_bucket.lake["a\nb"]', 'aws_s3_bucket.lake[""]'):
            with self.subTest(address=hostile):
                with self.assertRaises(cleanup.CleanupError):
                    cleanup.managed_identity(hostile, {"id": "x"})
        # Widening the identity syntax never widens what a plan may delete.
        plan = deepcopy(self.plan)
        plan["resource_changes"].append(change(
            'aws_vpc_security_group_ingress_rule.ingress_https["203.0.113.4/32"]',
            "sgr-0123456789abcdef0"))
        with self.assertRaisesRegex(cleanup.CleanupError, "protected or unsupported"):
            self.authorize(plan=plan)

    def test_cleanup_default_and_missing_explicit_approval_fail_closed(self):
        for value in (False, None, "true", 1):
            with self.subTest(value=value):
                plan = deepcopy(self.plan)
                plan["variables"]["course_cleanup_enabled"] = {"value": value}
                with self.assertRaisesRegex(cleanup.CleanupError, "disabled"):
                    self.authorize(plan=plan)
        with self.assertRaisesRegex(cleanup.CleanupError, "human approval"):
            self.authorize(approval=None)

    def test_human_approval_binds_each_digest_and_target(self):
        approval = self.approval()
        for field, value in (
            ("plan_sha256", "f" * 64), ("deletion_sha256", "f" * 64),
            ("before_sha256", "f" * 64), ("archive_sha256", "f" * 64),
            ("target", replace(self.target, commit="d" * 40)),
            ("operation", "deploy"),
        ):
            with self.subTest(field=field):
                with self.assertRaisesRegex(cleanup.CleanupError, "human approval"):
                    self.authorize(approval=replace(approval, **{field: value}))
        with self.assertRaisesRegex(cleanup.CleanupError, "human approval"):
            self.authorize(plan_sha256="1" * 64)

    def test_plan_must_be_complete_and_match_course_target(self):
        for variable, value in (("environment", "prod"), ("region", "us-east-1"),
                                ("aws_account_id", "333344445555"), ("ephemeral", False)):
            with self.subTest(variable=variable):
                plan = deepcopy(self.plan)
                plan["variables"][variable] = {"value": value}
                with self.assertRaisesRegex(cleanup.CleanupError, "course target"):
                    self.authorize(plan=plan)
        for unsafe in (dict(complete=False), dict(resource_drift=[{}]),
                       dict(deferred_changes=[{}]), dict(action_invocations=[{}]),
                       dict(deferred_action_invocations=[{}])):
            with self.subTest(unsafe=unsafe):
                with self.assertRaisesRegex(cleanup.CleanupError, "saved plan"):
                    self.authorize(plan=self.plan | unsafe)

    def test_protected_and_unknown_types_cannot_be_approved_for_deletion(self):
        for address, identity in (
            ('aws_s3_bucket.lake["report"]', ARCHIVE_BUCKET),
            ('aws_s3_bucket_policy.lake_tls["report"]', ARCHIVE_BUCKET),
            ('aws_s3_bucket.backup', STATE_BUCKET),
            ('aws_s3_object.state', "course/terraform.tfstate"),
            ('aws_kms_key.archive', KEY_ARN),
            ('aws_kms_key.backend', STATE_KEY_ARN),
            ('aws_kms_key_policy.archive', KEY_ARN),
            ('aws_dynamodb_table.data["RunLedger"]', "course-run-ledger"),
            ('aws_nat_gateway.other[0]', NAT_ID),
            ('aws_unknown.course', "target-1"),
        ):
            with self.subTest(address=address):
                target = cleanup.ResourceIdentity(address, identity)
                reviewed = (target,)
                before = replace(self.before, resources=(target,))
                plan = self.plan | {"resource_changes": [change(address, identity)]}
                with self.assertRaisesRegex(cleanup.CleanupError, "protected or unsupported"):
                    self.authorize(plan=plan, reviewed_deletions=reviewed, before=before,
                                   approval=self.approval(before=before, reviewed=reviewed))

    def test_a_kms_deletion_by_uuid_of_a_protected_key_arn_is_refused(self):
        # P14-SWEEP-INFRA item 3: a KMS key's physical ID is its UUID, the protected identity an ARN.
        for key_arn in (KEY_ARN, STATE_KEY_ARN):
            with self.subTest(key_arn=key_arn):
                address = "aws_kms_key.emr_ebs[0]"
                target = cleanup.ResourceIdentity(address, key_arn.rsplit("/", 1)[1])
                reviewed = (target,)
                before = replace(self.before, resources=(target,))
                plan = self.plan | {"resource_changes": [
                    change(address, target.physical_id, deletion_window_in_days=7, multi_region=False)]}
                with self.assertRaisesRegex(cleanup.CleanupError, "protected identity"):
                    self.authorize(plan=plan, reviewed_deletions=reviewed, before=before,
                                   approval=self.approval(before=before, reviewed=reviewed))

    def test_unlisted_or_wrong_physical_identity_refused(self):
        for reviewed in ((self.nat,), (replace(self.nat, physical_id="nat-0aaaaaaaaaaaaaaaa"),
                                       self.dashboard, self.neptune)):
            with self.subTest(reviewed=reviewed):
                with self.assertRaisesRegex(cleanup.CleanupError, "reviewed deletion list"):
                    self.authorize(reviewed_deletions=reviewed,
                                   approval=self.approval(reviewed=reviewed))
        before = replace(self.before, resources=(self.dashboard, self.neptune, *self.retained))
        with self.assertRaisesRegex(cleanup.CleanupError, "before inventory"):
            self.authorize(before=before, approval=self.approval(before=before))

    def test_replacements_forget_import_moves_and_non_delete_updates_refused(self):
        for actions in (["delete", "create"], ["create", "delete"], ["forget"], ["update"], []):
            with self.subTest(actions=actions):
                plan = self.plan | {"resource_changes": [change(NAT_ADDR, NAT_ID, actions)]}
                with self.assertRaisesRegex(cleanup.CleanupError, "only direct deletions"):
                    self.authorize(plan=plan)
        for fields, change_fields in (({"previous_address": "aws_nat_gateway.other"}, {}),
                                      ({}, {"importing": {"id": NAT_ID}})):
            with self.subTest(fields=fields, change_fields=change_fields):
                item = change(NAT_ADDR, NAT_ID) | fields
                item["change"].update(change_fields)
                with self.assertRaisesRegex(cleanup.CleanupError, "only direct deletions"):
                    self.authorize(plan=self.plan | {"resource_changes": [item]})

    def test_archive_and_both_dashboard_artifacts_are_required(self):
        with self.assertRaisesRegex(cleanup.CleanupError, "archive acceptance"):
            self.authorize(archive=None)
        with self.assertRaisesRegex(cleanup.CleanupError, "dashboard"):
            archive = replace(self.archive, dashboards=())
            self.authorize(archive=archive, approval=self.approval(archive=archive))
        with self.assertRaisesRegex(cleanup.CleanupError, "dashboard"):
            cleanup.archive_digest(replace(self.archive, dashboards=(
                cleanup.DashboardEvidence(DASHBOARD_ID, "b" * 64, ""),
            )))
        archive = replace(self.archive, bucket="different-archive-bucket")
        with self.assertRaisesRegex(cleanup.CleanupError, "protected archive"):
            self.authorize(archive=archive, approval=self.approval(archive=archive))

    def test_neptune_final_snapshot_must_stay_enabled(self):
        plan = deepcopy(self.plan)
        plan["resource_changes"][2]["change"]["before"]["skip_final_snapshot"] = True
        with self.assertRaisesRegex(cleanup.CleanupError, "final snapshot"):
            self.authorize(plan=plan)

    def test_protected_neptune_cannot_be_deleted_until_separately_unlocked(self):
        plan = deepcopy(self.plan)
        plan["resource_changes"][2]["change"]["before"]["deletion_protection"] = True
        with self.assertRaisesRegex(cleanup.CleanupError, "deletion protection"):
            self.authorize(plan=plan)

    def test_matches_provider_physical_ids_to_exact_runtime_roles(self):
        ids = (
            ('aws_ecs_service.runtime["query"]',
             f"arn:aws:ecs:{REGION}:{ACCOUNT}:service/scholarchain-course-runtime/query"),
            ('aws_appautoscaling_scheduled_action.runtime_stop["query"]',
             "query-course-stop-ecs-service/scholarchain-course-runtime/query"),
            ('aws_lb_target_group.runtime["query"]',
             f"arn:aws:elasticloadbalancing:{REGION}:{ACCOUNT}:targetgroup/"
             "scholarchain-cours-query/0123456789abcdef"),
            ('aws_route.app_egress["us-east-2a"]', "r-rtb-0123456789abcdef03330222748"),
        )
        plan = self.plan | {"resource_changes": [change(address, identity)
                                                  for address, identity in ids]}
        self.assertEqual(cleanup.planned_deletions(plan, self.target),
                         tuple(sorted(cleanup.ResourceIdentity(*pair) for pair in ids)))
        address, identity = ids[0]
        plan = self.plan | {"resource_changes": [change(address, identity.replace("query", "worker"))]}
        with self.assertRaisesRegex(cleanup.CleanupError, "non-course physical"):
            cleanup.planned_deletions(plan, self.target)

    def test_scaling_policies_and_wake_alarm_are_deletable_with_exact_names(self):
        ids = (
            ('aws_appautoscaling_policy.runtime_cpu["query"]', "query-cpu-target"),
            ('aws_appautoscaling_policy.runtime_cpu["graph"]', "graph-cpu-target"),
            ('aws_appautoscaling_policy.runtime_backlog["worker"]', "worker-backlog-target"),
            ('aws_appautoscaling_policy.runtime_wake["worker"]', "worker-wake-from-zero"),
            ('aws_cloudwatch_metric_alarm.runtime_wake["worker"]',
             "scholarchain-course-worker-wake-from-zero"),
        )
        plan = self.plan | {"resource_changes": [change(address, identity) for address, identity in ids]}
        self.assertEqual(cleanup.planned_deletions(plan, self.target),
                         tuple(sorted(cleanup.ResourceIdentity(*pair) for pair in ids)))
        wrong = (
            ('aws_appautoscaling_policy.runtime_cpu["query"]', "graph-cpu-target"),
            ('aws_appautoscaling_policy.runtime_backlog["worker"]', "worker-wake-from-zero"),
            ('aws_appautoscaling_policy.runtime_wake["worker"]', "query-cpu-target"),
            ('aws_cloudwatch_metric_alarm.runtime_wake["worker"]', "worker-wake-from-zero"),
            ('aws_cloudwatch_metric_alarm.runtime_wake["worker"]', "other-course-worker-wake-from-zero"),
        )
        for address, identity in wrong:
            with self.subTest(address=address, identity=identity):
                with self.assertRaisesRegex(cleanup.CleanupError, "non-course physical"):
                    cleanup.planned_deletions(self.plan | {"resource_changes": [change(address, identity)]},
                                              self.target)

    def test_other_scaling_and_alarm_addresses_stay_protected(self):
        for address in ('aws_appautoscaling_policy.runtime_cpu["worker"]',
                        'aws_appautoscaling_policy.runtime_cpu["evidence"]',
                        'aws_appautoscaling_policy.runtime_backlog["query"]',
                        'aws_appautoscaling_policy.runtime_wake["query"]',
                        'aws_appautoscaling_policy.other["worker"]',
                        'aws_cloudwatch_metric_alarm.course["worker-dlq"]',
                        'aws_cloudwatch_metric_alarm.runtime_wake["query"]',
                        "aws_kms_grant.emr_spot[0]", "aws_kms_key.evidence", "aws_kms_alias.evidence",
                        # G10 (P14-T4): the Terraform addresses of the evidence archive key.
                        "aws_kms_key.evidence_archive", "aws_kms_alias.evidence_archive"):
            with self.subTest(address=address):
                plan = self.plan | {"resource_changes": [change(address, "scholarchain-course-worker-wake-from-zero")]}
                with self.assertRaisesRegex(cleanup.CleanupError, "protected or unsupported"):
                    cleanup.planned_deletions(plan, self.target)

    def test_a_retained_kms_grant_does_not_block_the_deletions(self):
        plan = self.plan | {"resource_changes": [
            *self.plan["resource_changes"],
            change("aws_kms_grant.emr_spot[0]", "key:grant", ["no-op"]),
            change('aws_cloudwatch_metric_alarm.course["worker-dlq"]', "scholarchain-course-worker-dlq", ["no-op"]),
        ]}
        self.assertEqual(cleanup.planned_deletions(plan, self.target), cleanup.planned_deletions(self.plan, self.target))

    def test_approved_before_inventory_cannot_change_after_authorization(self):
        resources = list(self.before.resources)
        before = replace(self.before, resources=resources)
        authorized = self.authorize(before=before, approval=self.approval(before=before))
        resources.clear()
        after = cleanup.CleanupInventory(ACCOUNT, self.protected, self.retained)
        self.assertEqual(cleanup.verify_after(authorized, after), tuple(sorted(self.retained)))

    def test_task_definition_bound_to_revision_not_only_family(self):
        address = 'aws_ecs_task_definition.runtime["query"]'
        family = "scholarchain-course-query"
        task = f"arn:aws:ecs:{REGION}:{ACCOUNT}:task-definition/{family}"
        four, five = (cleanup.ResourceIdentity(address, f"{task}:{n}") for n in (4, 5))
        reviewed = (four,)
        before = replace(self.before, resources=reviewed)
        plan = self.plan | {"resource_changes": [change(address, family, arn=five.physical_id)]}
        self.assertEqual(cleanup.planned_deletions(plan, self.target), (five,))
        with self.assertRaisesRegex(cleanup.CleanupError, "reviewed deletion list"):
            self.authorize(plan=plan, reviewed_deletions=reviewed, before=before,
                           approval=self.approval(reviewed=reviewed, before=before))

    def test_post_inventory_requires_all_retained_and_no_deleted_or_added_resources(self):
        authorized = self.authorize()
        for resources in ((), self.retained + (self.nat,),
                          self.retained + (replace(self.nat, address="aws_nat_gateway.other[0]"),),
                          (replace(self.retained[0], physical_id="different-bucket"), self.retained[1])):
            with self.subTest(resources=resources):
                with self.assertRaisesRegex(cleanup.CleanupError, "after inventory"):
                    cleanup.verify_after(
                        authorized, cleanup.CleanupInventory(ACCOUNT, self.protected, resources)
                    )
        retained = cleanup.CleanupInventory(ACCOUNT, self.protected, self.retained)
        with self.assertRaisesRegex(cleanup.CleanupError, "after inventory"):
            cleanup.verify_after(authorized, replace(retained, account="333344445555"))
        for field, value in (("archive_bucket", "other-evidence"), ("archive_key_arn", STATE_KEY_ARN),
                             ("backend_bucket", "different-state"), ("backend_state_key", "other.tfstate"),
                             ("backend_key_arn", KEY_ARN)):
            with self.subTest(field=field):
                with self.assertRaisesRegex(cleanup.CleanupError, "protected identities"):
                    cleanup.verify_after(authorized, replace(
                        retained, protected=replace(self.protected, **{field: value})
                    ))


if __name__ == "__main__":
    unittest.main()
