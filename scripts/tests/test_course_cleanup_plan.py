"""The delete-only cleanup plan operation, with a fake terraform and no AWS call."""

from contextlib import redirect_stderr, redirect_stdout
from copy import deepcopy
import hashlib
import io
import json
import os
from pathlib import Path
import subprocess
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch

from scripts.lib import course_cleanup_plan as planner
from scripts.tests.test_course_cleanup import (
    ACCOUNT, ARCHIVE_BUCKET, COMMIT, DASHBOARD_ADDR, DASHBOARD_ID, KEY_ARN, NAT_ADDR, NAT_ID,
    NEPTUNE_ADDR, NEPTUNE_ID, REGION, STATE_BUCKET, change,
)
from scripts.tests.test_course_cleanup_cli import archive_fixture

ROOT = Path(__file__).resolve().parents[2]
TFVARS = 'owner = "course-owner"\nexpiration_date = "2026-12-20"\nenable_private_egress = true\n'
BACKEND = (f'bucket = "{STATE_BUCKET}"\nkey = "scholarchain/course/terraform.tfstate"\n'
           f'allowed_account_ids = ["{ACCOUNT}"]\n')


def plan_document(*changes, cleanup=True):
    return {
        "format_version": "1.2", "complete": True, "applyable": True, "errored": False,
        "variables": {key: {"value": value} for key, value in {
            "course_cleanup_enabled": cleanup, "ephemeral": True, "region": REGION,
            "environment": "course", "aws_account_id": ACCOUNT,
        }.items()},
        "resource_changes": list(changes),
    }


class FakeTerraform:
    """Stands in for the Target: records every call and never reaches a network."""

    def __init__(self, document, plan_bytes=b"fake saved cleanup plan"):
        self.document = document
        self.plan_bytes = plan_bytes
        self.calls = []
        self.account, self.environment, self.profile = ACCOUNT, "course", "scholarchain-project"
        self.aws = Mock(name="aws")

    def identify(self):
        self.calls.append(("identify",))

    def init(self, backend):
        self.calls.append(("init", Path(backend)))

    def tf(self, *args, **kwargs):
        self.calls.append(("tf", args, kwargs))
        if args[0] == "plan":
            out = next(item[len("-out="):] for item in args if item.startswith("-out="))
            Path(out).write_bytes(self.plan_bytes)
            print("Plan: 0 to add, 0 to change, 3 to destroy.")
            return ""
        if args[0] == "show":
            return json.dumps(self.document)
        raise AssertionError(f"unexpected terraform command {args}")

    def commands(self):
        return [item[1][0] for item in self.calls if item[0] == "tf"]

    def plan_flags(self):
        return next(item[1] for item in self.calls if item[0] == "tf" and item[1][0] == "plan")


class CleanupPlanTest(unittest.TestCase):
    def setUp(self):
        scratch = tempfile.TemporaryDirectory()
        self.addCleanup(scratch.cleanup)
        self.directory = Path(scratch.name)
        self.var_file = self.directory / "course.tfvars"
        self.var_file.write_text(TFVARS)
        self.backend = self.directory / "backend.hcl"
        self.backend.write_text(BACKEND)
        self.archive = self.directory / "archive.json"
        self.archive.write_bytes(archive_fixture()[0])
        self.plan = self.directory / "cleanup.tfplan"
        self.deletions = (change(NAT_ADDR, NAT_ID), change(DASHBOARD_ADDR, DASHBOARD_ID),
                          change(NEPTUNE_ADDR, NEPTUNE_ID, skip_final_snapshot=False,
                                 deletion_protection=False,
                                 final_snapshot_identifier="scholarchain-course-graph-final"))
        self.terraform = FakeTerraform(plan_document(
            *self.deletions, change('aws_s3_bucket.lake["report"]', ARCHIVE_BUCKET, ["no-op"]),
        ))

    def argv(self, *extra):
        return ["--environment", "course", "--profile", "scholarchain-project",
                "--account", ACCOUNT, "--plan", str(self.plan),
                "--backend-config", str(self.backend), "--var-file", str(self.var_file),
                "--archive", str(self.archive), "--cost-usd", "0.00", *extra]

    def run_plan(self, *extra, terraform=None):
        terraform = terraform or self.terraform
        out, err = io.StringIO(), io.StringIO()
        with patch.object(planner.ops, "clean_commit", return_value=COMMIT), \
                patch.object(planner.ops, "Target", return_value=terraform), \
                redirect_stdout(out), redirect_stderr(err):
            code = planner.main(self.argv(*extra))
        return code, out.getvalue(), err.getvalue()

    def receipt(self):
        return json.loads(planner.ops.sidecar(self.plan).read_text())

    def test_plan_is_delete_only_visible_hashed_and_never_applied(self):
        code, out, err = self.run_plan()
        self.assertEqual((code, err), (0, ""))
        flags = self.terraform.plan_flags()
        overrides = self.plan.resolve().with_name("cleanup.tfplan.overrides.tfvars")
        for expected in (f"-var-file={self.var_file.resolve()}", f"-var=aws_account_id={ACCOUNT}",
                         "-var=environment=course", f"-out={self.plan.resolve()}"):
            self.assertIn(expected, flags)
        # The generated file comes after the reviewed tfvars, so its values win, and booleans
        # are never passed with -var (a saved plan records those as the string "true").
        self.assertLess(flags.index(f"-var-file={self.var_file.resolve()}"),
                        flags.index(f"-var-file={overrides}"))
        self.assertEqual(overrides.read_text(),
                         "course_cleanup_enabled = true\npipeline_accepts_new_runs = false\n")
        self.assertFalse([f for f in flags if f.startswith("-var=") and "=true" in f])
        self.assertFalse([f for f in flags if f.startswith(("-var=runtime_image", "-destroy"))])
        self.assertFalse([f for f in flags if f.startswith(("-var=course_retire",
                                                              "-var=course_unlock",
                                                              "-var=delete_course"))])
        self.assertTrue(self.terraform.calls[2][2]["live_output"])
        self.assertEqual([call[0] for call in self.terraform.calls[:2]], ["identify", "init"])
        self.assertEqual(self.terraform.commands(), ["plan", "show"])
        self.terraform.aws.assert_not_called()
        digest = hashlib.sha256(self.plan.read_bytes()).hexdigest()
        self.assertIn("Plan: 0 to add, 0 to change, 3 to destroy.", out)
        self.assertIn("==> cleanup plan add=0 change=0 destroy=3", out)
        for address in (NAT_ADDR, DASHBOARD_ADDR, NEPTUNE_ADDR):
            self.assertIn(f"==> delete {address}", out)
        self.assertIn(f"==> APPROVED-PLAN-SHA256: {digest}", out)
        self.assertIn(f"==> APPROVED-CLEANUP-BACKEND-SHA256: "
                      f"{hashlib.sha256(self.backend.read_bytes()).hexdigest()}", out)
        self.assertIn("==> COST-ESTIMATE-USD: 0.00", out)
        record = self.receipt()
        self.assertEqual((record["operation"], record["planSha256"], record["commit"]),
                         ("cleanup", digest, COMMIT))
        self.assertEqual(record["summary"]["actions"], {"create": 0, "update": 0, "delete": 3})
        self.assertEqual([item["address"] for item in record["deletions"]],
                         sorted([NAT_ADDR, DASHBOARD_ADDR, NEPTUNE_ADDR]))

    def test_optional_retirements_add_their_variables_and_unlock_neptune(self):
        code, _, err = self.run_plan("--retire-nat", "--retire-neptune", "--delete-dashboards")
        self.assertEqual((code, err), (0, ""))
        overrides = self.plan.resolve().with_name("cleanup.tfplan.overrides.tfvars")
        self.assertIn(f"-var-file={overrides}", self.terraform.plan_flags())
        self.assertEqual(overrides.read_text().splitlines(), [
            "course_cleanup_enabled = true", "delete_course_dashboards = true",
            "course_retire_nat = true", "course_unlock_neptune_deletion = true",
            "course_retire_neptune = true", "pipeline_accepts_new_runs = false"])
        self.assertEqual(self.receipt()["retirements"],
                         ["delete_dashboards", "retire_nat", "retire_neptune"])

    def test_any_non_delete_change_is_refused_and_the_plan_file_is_removed(self):
        report = 'aws_s3_bucket.lake["report"]'
        for actions in (["update"], ["create"], ["delete", "create"], ["create", "delete"]):
            with self.subTest(actions=actions):
                terraform = FakeTerraform(plan_document(
                    *self.deletions, change(report, ARCHIVE_BUCKET, actions)))
                code, out, err = self.run_plan(terraform=terraform)
                self.assertEqual(code, 1)
                self.assertIn("non-delete change", err)
                self.assertIn(report, err)
                self.assertIn("==> cleanup plan add=", out)
                self.assertFalse(self.plan.exists())
                self.assertFalse(planner.ops.sidecar(self.plan).exists())
                self.assertFalse(list(self.directory.glob("*.overrides.tfvars")))

    def test_a_failing_plan_show_or_unknown_action_leaves_nothing_behind(self):
        # P11-D2: a rerun on the same path must not say "expected a new .tfplan".
        class FailingTerraform(FakeTerraform):
            def __init__(self, document, fail):
                super().__init__(document)
                self.fail = fail

            def tf(self, *args, **kwargs):
                if args[0] == self.fail:
                    if args[0] == "plan":
                        out = next(i[len("-out="):] for i in args if i.startswith("-out="))
                        Path(out).write_bytes(b"partial")
                    raise planner.ops.OperationError(f"terraform {self.fail} failed")
                return super().tf(*args, **kwargs)

        report = 'aws_s3_bucket.lake["report"]'
        cases = {
            "plan fails": FailingTerraform(plan_document(*self.deletions), "plan"),
            "show fails": FailingTerraform(plan_document(*self.deletions), "show"),
            "unknown action": FakeTerraform(plan_document(
                *self.deletions, change(report, ARCHIVE_BUCKET, ["forget"]))),
        }
        for name, terraform in cases.items():
            with self.subTest(case=name):
                code, _, err = self.run_plan(terraform=terraform)
                self.assertEqual(code, 1)
                self.assertNotIn("Traceback", err)
                self.assertFalse(self.plan.exists())
                self.assertFalse(planner.ops.sidecar(self.plan).exists())
                self.assertFalse(list(self.directory.glob("*.overrides.tfvars")))
                code, _, err = self.run_plan()
                self.assertEqual((code, err), (0, ""))
                self.plan.unlink()
                planner.ops.sidecar(self.plan).unlink()
                next(self.directory.glob("*.overrides.tfvars")).unlink()

    def test_receipt_retirements_include_those_set_in_the_tfvars_file(self):
        # P11-D4: the plan honours the tfvars file, so the receipt must name what it retires.
        self.var_file.write_text(TFVARS + "course_retire_nat = true\n"
                                 "  delete_course_dashboards = true # keep\n"
                                 "course_retire_neptune = false\n")
        code, _, err = self.run_plan("--retire-neptune")
        self.assertEqual((code, err), (0, ""))
        self.assertEqual(self.receipt()["retirements"],
                         ["delete_dashboards", "retire_nat", "retire_neptune"])

    def test_help_documents_the_manual_neptune_preparation_commands(self):
        # P11-D3: no script makes the preparation plan, so the help names the exact commands.
        for needle in ("-var-file=<prep.tfvars>", "course_unlock_neptune_deletion = true",
                       "-out=<prep.tfplan>", "-chdir=infra/terraform/environments/course",
                       "known limitation"):
            self.assertIn(needle, planner.HELP)

    def test_protected_resources_are_refused(self):
        backend_bucket = change('aws_s3_bucket.lake["raw"]', STATE_BUCKET)
        archive_bucket = change('aws_s3_bucket.lake["report"]', ARCHIVE_BUCKET)
        key = change("aws_kms_key.evidence", KEY_ARN.rsplit("/", 1)[1], arn=KEY_ARN)
        smuggled = change(NAT_ADDR, ARCHIVE_BUCKET)
        for item in (backend_bucket, archive_bucket, key, smuggled):
            with self.subTest(address=item["address"]):
                terraform = FakeTerraform(plan_document(*self.deletions[1:], item))
                code, _, err = self.run_plan(terraform=terraform)
                self.assertEqual(code, 1)
                self.assertIn("protected", err)
                self.assertFalse(self.plan.exists())
                self.assertFalse(planner.ops.sidecar(self.plan).exists())

    def test_scaling_policies_and_wake_alarm_pass_while_a_retained_kms_grant_stays(self):
        scaling = (
            change('aws_appautoscaling_policy.runtime_cpu["query"]', "query-cpu-target"),
            change('aws_appautoscaling_policy.runtime_backlog["worker"]', "worker-backlog-target"),
            change('aws_appautoscaling_policy.runtime_wake["worker"]', "worker-wake-from-zero"),
            change('aws_cloudwatch_metric_alarm.runtime_wake["worker"]',
                   "scholarchain-course-worker-wake-from-zero"),
        )
        retained = (change("aws_kms_grant.emr_spot[0]", "key-id:grant-id", ["no-op"]),
                    change('aws_cloudwatch_metric_alarm.course["worker-dlq"]',
                           "scholarchain-course-worker-dlq", ["no-op"]))
        terraform = FakeTerraform(plan_document(*self.deletions, *scaling, *retained))
        code, out, err = self.run_plan(terraform=terraform)
        self.assertEqual((code, err), (0, ""))
        self.assertIn("==> cleanup plan add=0 change=0 destroy=7", out)
        for item in scaling:
            self.assertIn(f"==> delete {item['address']}", out)

    def test_deleting_the_spot_kms_grant_is_still_refused(self):
        grant = change("aws_kms_grant.emr_spot[0]", "key-id:grant-id")
        code, _, err = self.run_plan(terraform=FakeTerraform(plan_document(*self.deletions, grant)))
        self.assertEqual(code, 1)
        self.assertIn("protected", err)
        self.assertFalse(self.plan.exists())

    def test_unsupported_or_empty_or_disabled_plans_are_refused(self):
        cases = {
            "unsupported": plan_document(*self.deletions, change(
                "aws_iam_role.runtime", "scholarchain-runtime")),
            "empty": plan_document(),
            "disabled": plan_document(*self.deletions, cleanup=False),
        }
        for name, document in cases.items():
            with self.subTest(case=name):
                code, _, err = self.run_plan(terraform=FakeTerraform(document))
                self.assertEqual(code, 1)
                self.assertIn("==> plan failed", err)
                self.assertFalse(planner.ops.sidecar(self.plan).exists())

    def test_inputs_are_checked_before_any_terraform_or_aws_call(self):
        def refused(message):
            terraform = FakeTerraform(plan_document(*self.deletions))
            code, _, err = self.run_plan(terraform=terraform)
            self.assertEqual(code, 1)
            self.assertIn(message, err)
            self.assertEqual(terraform.calls, [])

        self.var_file.write_text('expiration_date = "2026-12-20"\n')
        refused("owner")
        self.var_file.write_text('owner = "me"\n# expiration_date = "2026-12-20"\n')
        refused("expiration_date")
        self.var_file.write_text(TFVARS)
        self.plan.write_bytes(b"existing")
        refused("new .tfplan")
        self.plan.unlink()
        self.plan = self.directory / "cleanup.bin"
        refused("new .tfplan")
        self.plan = ROOT / "target" / "inside-repo.tfplan"
        refused("inside the repository")
        self.plan = self.directory / "cleanup.tfplan"
        self.archive.write_bytes(archive_fixture()[0].replace(ACCOUNT.encode(), b"333344445555"))
        refused("archive acceptance")

    def test_dirty_checkout_and_bad_cost_fail_before_any_call(self):
        terraform = FakeTerraform(plan_document(*self.deletions))
        err = io.StringIO()
        with patch.object(planner.ops, "git", return_value=" M build.sbt"), \
                patch.object(planner.ops, "Target", return_value=terraform), \
                redirect_stdout(io.StringIO()), redirect_stderr(err):
            self.assertEqual(planner.main(self.argv()), 1)
        self.assertIn("dirty", err.getvalue())
        self.assertEqual(terraform.calls, [])
        argv = self.argv()
        argv[argv.index("--cost-usd") + 1] = "26"
        with patch.object(planner.ops, "clean_commit", return_value=COMMIT), \
                patch.object(planner.ops, "Target", return_value=terraform), \
                redirect_stdout(io.StringIO()), redirect_stderr(err):
            self.assertEqual(planner.main(argv), 1)
        self.assertEqual(terraform.calls, [])

    def test_saved_plan_passes_the_cleanup_dispatcher_gates(self):
        # The plan this operation accepts must be exactly what cleanup.sh would accept.
        self.assertEqual(self.run_plan()[0], 0)
        from scripts.lib import course_cleanup as core
        deletions = core.planned_deletions(self.terraform.document, core.CleanupTarget(ACCOUNT, COMMIT))
        self.assertEqual([item.address for item in deletions],
                         [item["address"] for item in self.receipt()["deletions"]])

    def test_deploy_refuses_a_cleanup_receipt(self):
        self.assertEqual(self.run_plan()[0], 0)
        from scripts.lib import phase12_ops as ops
        args = SimpleNamespace(plan=self.plan, backend_config=self.backend, human_gate="x",
                               drain_receipt=None)
        with patch.object(ops, "clean_commit", return_value=COMMIT):
            with self.assertRaises(ops.OperationError):
                ops.candidate(args, Mock(account=ACCOUNT, environment="course"), {"foundation"})

    def test_plan_sh_routes_cleanup_to_the_new_operation(self):
        environment = {key: value for key, value in os.environ.items()
                       if not key.startswith(("AWS_", "CLAUDE", "SCHOLARCHAIN"))}
        result = subprocess.run(["bash", str(ROOT / "scripts/plan.sh"), "--cleanup", "--help"],
                                capture_output=True, text=True, env=environment, check=False)
        self.assertEqual(result.returncode, 0, result.stderr)
        for text in ("--var-file", "--archive", "--retire-nat", "--retire-neptune",
                     "--delete-dashboards", "APPROVED-PLAN-SHA256"):
            self.assertIn(text, result.stdout)
        self.assertTrue(all(len(line) <= 90 for line in result.stdout.splitlines()))
        unchanged = subprocess.run(["bash", str(ROOT / "scripts/plan.sh"), "--help"],
                                   capture_output=True, text=True, env=environment, check=False)
        self.assertIn("--operation", unchanged.stdout)


if __name__ == "__main__":
    unittest.main()
