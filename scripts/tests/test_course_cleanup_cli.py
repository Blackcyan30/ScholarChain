"""Exercise the operator dispatcher with local plans and a provider stand-in."""

import base64
import hashlib
import io
import json
import os
from pathlib import Path
import signal
import subprocess
from types import SimpleNamespace
import tempfile
import unittest
from unittest.mock import Mock, patch
import zipfile
import zlib

from scripts.lib import course_cleanup_cli as cli
from scripts.tests.test_course_cleanup import (
    ACCOUNT, ARCHIVE_BUCKET, COMMIT, KEY_ARN, NAT_ADDR, NAT_ID, REGION, STATE_BUCKET, change,
)
from scripts.tests.test_release_tools import screenshot


def archive_fixture(image=None):
    files = {
        "grading/integration.xml": b"<testsuite tests='1'/>\n",
        "dashboards/service.json": b'{"widgets":[{}]}\n',
        "dashboards/service.png": screenshot(zlib.compress(b"\x00\xff\xff\xff")) if image is None else image,
    }
    kinds = ("test-report", "dashboard-definition", "dashboard-screenshot")
    artifacts = []
    for (path, body), kind in zip(files.items(), kinds, strict=True):
        record = {"path": path, "kind": kind, "bytes": len(body),
                  "sha256": hashlib.sha256(body).hexdigest()}
        if kind.startswith("dashboard-"):
            record["dashboard"] = "scholarchain-course"
        artifacts.append(record)
    manifest = json.dumps({"schemaVersion": 1, "commit": COMMIT, "runId": "p13-smoke",
                           "outcome": "succeeded", "artifacts": artifacts}).encode()
    receipt = json.dumps({
        "schemaVersion": 1, "target": cli.asdict(cli.core.CleanupTarget(ACCOUNT, COMMIT)),
        "bucket": ARCHIVE_BUCKET, "keyArn": KEY_ARN,
        "manifest": {"key": "runs/approved/archive-manifest.json", "bytes": len(manifest),
                     "sha256": hashlib.sha256(manifest).hexdigest()},
    }).encode()
    return receipt, manifest, {"archive-manifest.json": manifest, **files}


def checksum(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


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
    config = {"bucket": STATE_BUCKET, "key": "scholarchain/course/terraform.tfstate",
              "region": REGION, "encrypt": True, "use_lockfile": True,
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


class CleanupProvider:
    def __init__(self, test):
        self.test = test
        self.events = []

    def show_saved_plan(self, plan):
        self.events.append("show")
        self.test.assertEqual(plan.read_bytes(), self.test.plan_original)
        return self.test.plan_document

    def connect(self, backend):
        self.events.append("connect")
        self.test.assertEqual(backend.read_bytes(), self.test.backend_original)

    def observe(self, protected):
        self.events.append("observe")
        self.test.assertEqual(protected, self.test.before.protected)
        if "apply" in self.events:
            if self.test.after is None:
                raise cli.ops.OperationError("missing post-operation inventory")
            return self.test.after
        return self.test.observed_before

    def verify_archive(self, archive):
        self.events.append("archive")
        self.test.assertEqual(archive.acceptance.bucket, ARCHIVE_BUCKET)

    def require_drained(self):
        self.events.append("drained")
        if self.test.draining:
            raise cli.ops.OperationError("work is still running")

    def apply_saved_plan(self, plan):
        self.events.append("apply")
        self.test.assertEqual(plan.read_bytes(), self.test.plan_original)
        self.test.assertEqual(self.test.args.plan.read_bytes(), self.test.original_at_apply)
        if self.test.apply_fails:
            raise cli.ops.OperationError("apply response unavailable")

    def verify_removed(self, plan, deletions):
        self.events.append("removed")
        self.test.assertEqual(plan, self.test.plan_document)
        self.test.assertEqual(deletions, (self.test.nat,))
        if self.test.still_active:
            raise cli.ops.OperationError("deleted resource still active")


class CleanupDispatcherTest(unittest.TestCase):
    def setUp(self):
        environment = patch.dict(os.environ)
        environment.start()
        self.addCleanup(environment.stop)
        for name in cli.AGENT_SESSION_MARKERS:
            os.environ.pop(name, None)
        scratch = tempfile.TemporaryDirectory()
        self.addCleanup(scratch.cleanup)
        self.directory = Path(scratch.name)
        self.args = SimpleNamespace(
            plan=self.directory / "cleanup.tfplan",
            backend_config=self.directory / "backend.hcl",
            reviewed_deletions=self.directory / "reviewed-deletions.json",
            reviewed_before=self.directory / "reviewed-before.json",
            archive=self.directory / "archive.json",
            archive_manifest=self.directory / "archive-manifest.json",
            receipt=self.directory / "result.json",
            account=ACCOUNT, profile="scholarchain-project", environment="course",
            human_gate="docs/agent-runs/phase-13/human-gate.md",
            confirm=f"cleanup:course:{ACCOUNT}", inventory=False, out=None,
        )
        self.plan_original = self.original_at_apply = saved_plan()
        self.args.plan.write_bytes(self.plan_original)
        self.backend_original = (
            f'bucket = "{STATE_BUCKET}"\nkey = "scholarchain/course/terraform.tfstate"\n'
            f'allowed_account_ids = ["{ACCOUNT}"]\n'
        ).encode()
        self.args.backend_config.write_bytes(self.backend_original)
        self.draining = self.still_active = self.apply_fails = False
        self.nat = cli.core.ResourceIdentity(NAT_ADDR, NAT_ID)
        protected = cli.core.ProtectedResources(
            ARCHIVE_BUCKET, KEY_ARN, STATE_BUCKET, "scholarchain/course/terraform.tfstate"
        )
        self.before = cli.core.CleanupInventory(ACCOUNT, protected, (self.nat,))
        self.observed_before = self.before
        self.after = cli.core.CleanupInventory(ACCOUNT, protected, ())
        self.plan_document = {
            "format_version": "1.2", "complete": True, "applyable": True, "errored": False,
            "variables": {key: {"value": value} for key, value in {
                "course_cleanup_enabled": True, "ephemeral": True, "region": REGION,
                "environment": "course", "aws_account_id": ACCOUNT,
            }.items()},
            "resource_changes": [change(NAT_ADDR, NAT_ID)],
        }
        self.args.reviewed_deletions.write_text(json.dumps({
            "schemaVersion": 1, "deletions": [cli.asdict(self.nat)],
        }))
        self.args.reviewed_before.write_text(json.dumps({
            "schemaVersion": 1, **cli.asdict(self.before),
        }))
        receipt, manifest, _ = archive_fixture()
        self.args.archive.write_bytes(receipt)
        self.args.archive_manifest.write_bytes(manifest)
        self.gate = {
            "APPROVED-ACCOUNT": ACCOUNT,
            "APPROVED-REGION": REGION,
            "APPROVED-ENVIRONMENT": "course",
            "APPROVED-COMMIT": COMMIT,
            "APPROVED-OPERATION": "cleanup",
            "APPROVED-PLAN-SHA256": checksum(self.args.plan),
            "APPROVED-CLEANUP-BACKEND-SHA256": checksum(self.args.backend_config),
            "APPROVED-CLEANUP-DELETE-LIST-SHA256": checksum(self.args.reviewed_deletions),
            "APPROVED-CLEANUP-BEFORE-SHA256": checksum(self.args.reviewed_before),
            "APPROVED-CLEANUP-ARCHIVE-SHA256": checksum(self.args.archive),
            "COST-ESTIMATE-USD": "0.20",
            "BUDGET-REMAINING-USD": "1.00",
        }
        self.provider = CleanupProvider(self)
        self.factories = []

    def execute(self):
        def factory(args):
            self.factories.append(args)
            return self.provider

        def gate_fields(path, *names):
            self.assertEqual(path, self.args.human_gate)
            self.assertEqual(set(names), set(self.gate))
            return self.gate.copy()

        with patch.object(cli.ops, "clean_commit", return_value=COMMIT), \
                patch.object(cli.ops, "gate_fields", side_effect=gate_fields):
            return cli.dispatch(self.args, provider_factory=factory)

    def result(self):
        return json.loads(self.args.receipt.read_text())

    def test_signed_plan_records_both_observed_inventories(self):
        self.execute()
        self.assertEqual(self.result()["status"], "VERIFIED")
        self.assertEqual(self.provider.events, [
            "show", "connect", "archive", "drained", "observe", "apply",
            "observe", "archive", "removed", "drained",
        ])
        self.assertEqual(json.loads((self.directory / "result.before.json").read_text()),
                         {"schemaVersion": 1, **json.loads(json.dumps(cli.asdict(self.before)))})
        self.assertEqual(json.loads((self.directory / "result.after.json").read_text()),
                         {"schemaVersion": 1, **json.loads(json.dumps(cli.asdict(self.after)))})

    def test_missing_confirmation_or_gate_bindings_never_create_provider(self):
        for confirmation in (None, "yes", "cleanup:course:333344445555"):
            with self.subTest(confirmation=confirmation):
                self.args.confirm = confirmation
                with self.assertRaisesRegex(cli.ops.OperationError, "explicit human"):
                    self.execute()
        self.args.confirm = f"cleanup:course:{ACCOUNT}"
        for name, value in (
            ("APPROVED-ACCOUNT", "333344445555"), ("APPROVED-REGION", "us-east-1"),
            ("APPROVED-COMMIT", "9" * 40), ("APPROVED-OPERATION", "deployment"),
            ("APPROVED-PLAN-SHA256", "9" * 64),
            ("APPROVED-CLEANUP-BACKEND-SHA256", "9" * 64),
            ("APPROVED-CLEANUP-DELETE-LIST-SHA256", "9" * 64),
            ("APPROVED-CLEANUP-BEFORE-SHA256", "9" * 64),
            ("APPROVED-CLEANUP-ARCHIVE-SHA256", "9" * 64),
            ("BUDGET-REMAINING-USD", "0.10"),
        ):
            with self.subTest(name=name):
                original = self.gate[name]
                self.gate[name] = value
                with self.assertRaises(cli.ops.OperationError):
                    self.execute()
                self.gate[name] = original
        self.assertEqual(self.factories, [])

    def test_changed_backend_identity_fails_even_when_file_is_signed(self):
        self.args.backend_config.write_bytes(self.backend_original.replace(
            STATE_BUCKET.encode(), b"some-unprotected-backend"
        ))
        self.gate["APPROVED-CLEANUP-BACKEND-SHA256"] = checksum(self.args.backend_config)
        with self.assertRaisesRegex(cli.ops.OperationError, "protected backend"):
            self.execute()
        self.assertEqual(self.factories, [])

    def test_plan_embedded_backend_must_be_exact_even_when_both_files_are_signed(self):
        for overrides in ({"bucket": "different-state-bucket"}, {"key": "other/state"},
                          {"encrypt": False}, {"use_lockfile": False},
                          {"endpoint": "https://alt.invalid"}, {"profile": "unapproved"},
                          {"workspace": "other"}, {"backend_type": "local"},
                          {"allowed_account_ids": ["333344445555"]}):
            with self.subTest(overrides=overrides):
                self.args.plan.write_bytes(saved_plan(**overrides))
                self.gate["APPROVED-PLAN-SHA256"] = checksum(self.args.plan)
                with self.assertRaisesRegex(cli.ops.OperationError, "embedded saved plan backend"):
                    self.execute()
        self.assertEqual(self.factories, [])

    def test_disabled_or_unreviewed_plan_never_connects(self):
        self.plan_document["variables"]["course_cleanup_enabled"]["value"] = False
        with self.assertRaisesRegex(cli.core.CleanupError, "disabled"):
            self.execute()
        self.assertEqual(self.provider.events, ["show"])
        self.plan_document["variables"]["course_cleanup_enabled"]["value"] = True
        self.plan_document["resource_changes"].append(change('aws_eip.nat[0]', 'eipalloc-1234abcd'))
        with self.assertRaisesRegex(cli.core.CleanupError, "reviewed deletion list"):
            self.execute()
        self.assertEqual(self.provider.events, ["show", "show"])

    def test_saved_bytes_are_pinned_after_preflight(self):
        self.original_at_apply = b"different-plan"
        observe = self.provider.observe

        def replace_original(protected):
            self.args.plan.write_bytes(self.original_at_apply)
            self.args.backend_config.write_bytes(b"different backend")
            return observe(protected)

        self.provider.observe = replace_original
        self.execute()
        self.assertEqual(self.result()["status"], "VERIFIED")

    def test_unapproved_observed_before_and_active_runs_stop_before_apply(self):
        self.draining = True
        with self.assertRaisesRegex(cli.ops.OperationError, "still running"):
            self.execute()
        self.assertNotIn("apply", self.provider.events)
        self.draining = False
        self.observed_before = self.after
        with self.assertRaisesRegex(cli.core.CleanupError, "before inventory"):
            self.execute()
        self.assertNotIn("apply", self.provider.events)

    def test_no_success_if_after_is_missing(self):
        self.after = None
        with self.assertRaisesRegex(cli.ops.OperationError, "missing post-operation inventory"):
            self.execute()
        self.assertEqual(self.result()["status"], "APPLIED_UNVERIFIED")
        self.assertTrue((self.directory / "result.before.json").is_file())
        self.assertFalse((self.directory / "result.after.json").exists())

    def test_no_success_for_provider_resource_still_active_after_state_removes_it(self):
        self.still_active = True
        with self.assertRaisesRegex(cli.ops.OperationError, "still active"):
            self.execute()
        self.assertEqual(self.result()["status"], "APPLIED_UNVERIFIED")
        self.assertTrue((self.directory / "result.after.json").is_file())

    def test_uncertain_apply_persists_evidence_without_retry(self):
        self.apply_fails = True
        with self.assertRaisesRegex(cli.ops.OperationError, "apply response unavailable"):
            self.execute()
        self.assertEqual(self.result()["status"], "APPLY_UNKNOWN")
        self.assertEqual(self.provider.events.count("apply"), 1)
        self.assertTrue((self.directory / "result.after.json").is_file())

    def test_dangling_receipt_alias_is_refused_before_creating_provider(self):
        after = self.directory / "result.after.json"
        after.symlink_to(self.args.receipt)
        with self.assertRaisesRegex(cli.ops.OperationError, "reserve cleanup evidence"):
            self.execute()
        self.assertEqual(self.factories, [])
        self.assertTrue(after.is_symlink())
        self.assertFalse(self.args.receipt.exists())

    def test_manifest_cannot_omit_an_approved_grading_artifact(self):
        manifest = json.loads(self.args.archive_manifest.read_bytes())
        manifest["artifacts"].pop(0)
        self.args.archive_manifest.write_text(json.dumps(manifest))
        with self.assertRaisesRegex(cli.ops.OperationError, "approved archive manifest"):
            self.execute()
        self.assertEqual(self.factories, [])


    def test_agent_session_never_creates_provider(self):
        for name in cli.AGENT_SESSION_MARKERS:
            with self.subTest(marker=name), patch.dict(os.environ, {name: "1"}):
                with self.assertRaisesRegex(cli.ops.OperationError, "human-only"):
                    self.execute()
                self.args.inventory, self.args.out = True, self.directory
                try:
                    with self.assertRaisesRegex(cli.ops.OperationError, "human-only"):
                        self.execute()
                finally:
                    self.args.inventory, self.args.out = False, None
        self.assertEqual({"CLAUDECODE", "SCHOLARCHAIN_ROLE"} <= set(cli.AGENT_SESSION_MARKERS), True)
        self.assertTrue(any(name.startswith("CODEX_") for name in cli.AGENT_SESSION_MARKERS))
        self.assertEqual(self.factories, [])
        self.assertFalse(self.args.receipt.exists())
        with patch.dict(os.environ, {"SCHOLARCHAIN_ROLE": ""}):
            self.execute()
        self.assertEqual(len(self.factories), 1)

    def test_receipt_inside_the_repository_is_refused_before_observing(self):
        self.args.receipt = cli.ops.ROOT / "target" / "never-created" / "result.json"
        with self.assertRaisesRegex(cli.ops.OperationError, "inside the repository"):
            self.execute()
        self.assertEqual(self.factories, [])
        self.assertFalse(self.args.receipt.parent.exists())

    def test_inventory_drift_is_reported_and_the_observed_inventory_is_kept(self):
        self.observed_before = cli.core.CleanupInventory(
            ACCOUNT, self.before.protected,
            (self.nat, cli.core.ResourceIdentity('aws_vpc_security_group_ingress_rule.'
                                                 'ingress_https["203.0.113.4/32"]', "sgr-0123abcd")))
        with self.assertRaisesRegex(cli.core.CleanupError, "inventory drift"):
            self.execute()
        self.assertNotIn("apply", self.provider.events)
        kept = json.loads((self.directory / "result.before.json").read_text())
        self.assertEqual(kept, {"schemaVersion": 1, **json.loads(json.dumps(
            cli.asdict(self.observed_before)))})
        self.assertEqual(self.result()["status"], "REFUSED_INVENTORY_DRIFT")

    def test_failure_line_carries_the_step_marker(self):
        error = cli.ops.OperationError("dirty working tree")
        with patch.object(cli, "dispatch", side_effect=error), \
                patch("sys.stderr", new_callable=io.StringIO) as stderr:
            self.assertEqual(cli.main(self.cli_arguments()), 1)
        self.assertRegex(stderr.getvalue(), r"^==> cleanup refused or unverified: dirty working tree")

    def cli_arguments(self):
        names = {"backend-config": "backend_config", "reviewed-deletions": "reviewed_deletions",
                 "reviewed-before": "reviewed_before", "archive-manifest": "archive_manifest"}
        result = []
        for option in ("account", "profile", "environment", "confirm", "human-gate", "plan",
                       "backend-config", "reviewed-deletions", "reviewed-before", "archive",
                       "archive-manifest", "receipt"):
            result += [f"--{option}", str(getattr(self.args, names.get(option, option.replace("-", "_"))))]
        return result

    def test_help_documents_confirmation_and_every_gate_field(self):
        with patch("sys.stdout", new_callable=io.StringIO) as stdout, self.assertRaises(SystemExit):
            cli.main(["--help"])
        text = stdout.getvalue()
        self.assertIn("cleanup:course:<12-digit account>", text)
        for field in cli.GATE_FIELDS:
            self.assertIn(field, text)
        for flag in ("--inventory", "--out", "--apply-deadline-seconds"):
            self.assertIn(flag, text)
        self.assertTrue(all(len(line) <= 90 for line in text.splitlines()))

    def inventory_arguments(self, out):
        self.args.inventory, self.args.out = True, out
        return self.args

    def run_inventory(self, out):
        self.inventory_arguments(out)

        def factory(args):
            self.factories.append(args)
            return self.provider

        with patch.object(cli.ops, "clean_commit", return_value=COMMIT):
            return cli.dispatch(self.args, provider_factory=factory)

    def test_inventory_mode_writes_both_drafts_and_never_applies(self):
        out = self.directory / "drafts"
        out.mkdir()
        self.run_inventory(out)
        self.assertEqual(self.provider.events, ["show", "connect", "observe"])
        deletions = json.loads((out / "reviewed-deletions.json").read_text())
        self.assertEqual(deletions, {"schemaVersion": 1, "deletions": [cli.asdict(self.nat)]})
        before = (out / "before-inventory.json").read_bytes()
        self.assertEqual(cli._inventory(before), self.before)
        self.assertEqual(before, cli.ops.receipt_text(
            {"schemaVersion": 1, **cli.asdict(self.before)}).encode())

    def test_inventory_drafts_feed_a_full_run_unchanged(self):
        out = self.directory / "drafts"
        out.mkdir()
        self.run_inventory(out)
        self.args.reviewed_deletions = out / "reviewed-deletions.json"
        self.args.reviewed_before = out / "before-inventory.json"
        self.gate["APPROVED-CLEANUP-DELETE-LIST-SHA256"] = checksum(self.args.reviewed_deletions)
        self.gate["APPROVED-CLEANUP-BEFORE-SHA256"] = checksum(self.args.reviewed_before)
        self.args.inventory, self.args.out = False, None
        self.provider.events.clear()
        self.execute()
        self.assertEqual(self.result()["status"], "VERIFIED")

    def test_inventory_mode_refuses_repo_paths_overwrites_and_wrong_confirmation(self):
        out = self.directory / "drafts"
        out.mkdir()
        with self.assertRaisesRegex(cli.ops.OperationError, "inside the repository"):
            self.run_inventory(cli.ops.ROOT / "target")
        (out / "before-inventory.json").write_text("kept")
        with self.assertRaisesRegex(cli.ops.OperationError, "new output"):
            self.run_inventory(out)
        self.assertEqual((out / "before-inventory.json").read_text(), "kept")
        (out / "before-inventory.json").unlink()
        self.args.confirm = "yes"
        with self.assertRaisesRegex(cli.ops.OperationError, "explicit human"):
            self.run_inventory(out)
        self.assertEqual(self.factories, [])
        self.assertEqual(sorted(path.name for path in out.iterdir()), [])

    def test_inventory_mode_requires_a_tfplan_suffix_before_creating_a_provider(self):
        out = self.directory / "drafts"
        out.mkdir()
        renamed = self.directory / "cleanup.bin"
        renamed.write_bytes(self.plan_original)
        self.args.plan = renamed
        with self.assertRaisesRegex(cli.ops.OperationError, r"\.tfplan"):
            self.run_inventory(out)
        self.assertEqual(self.factories, [])
        self.assertEqual(sorted(path.name for path in out.iterdir()), [])

    def test_help_names_the_plan_operation_that_produces_the_delete_only_plan(self):
        with patch("sys.stdout", new_callable=io.StringIO) as stdout, self.assertRaises(SystemExit):
            cli.main(["--help"])
        text = stdout.getvalue()
        self.assertIn("plan.sh --cleanup", text)
        self.assertIn("--var-file", text)
        self.assertIn("plan.sh --cleanup", cli.__doc__)
        self.assertTrue(all(len(line) <= 90 for line in text.splitlines()))

    def test_inventory_mode_refuses_a_plan_that_deletes_something_unobserved(self):
        out = self.directory / "drafts"
        out.mkdir()
        self.observed_before = self.after
        with self.assertRaisesRegex(cli.core.CleanupError, "not in the observed"):
            self.run_inventory(out)
        self.assertEqual(sorted(path.name for path in out.iterdir()), [])


class CleanupReadbackTest(unittest.TestCase):
    def setUp(self):
        self.target = Mock(account=ACCOUNT, environment="course")
        with patch.object(cli.ops, "Target", return_value=self.target):
            self.provider = cli.AwsCleanupProvider(SimpleNamespace())

    def test_archive_requires_verified_content_and_exact_kms_key(self):
        acceptance, manifest, files = archive_fixture()
        receipt = cli.read_reviewed_archive(acceptance, manifest)
        requested = []
        errors = {}

        downloaded = []

        def read_archive(service, operation, bucket_option, bucket, key_option, key, *options):
            self.assertEqual((service, bucket_option, bucket, key_option),
                             ("s3api", "--bucket", ARCHIVE_BUCKET, "--key"))
            self.assertTrue(key.startswith("runs/approved/"))
            path = key.removeprefix("runs/approved/")
            if operation == "get-object":
                downloaded.append(path)
                body = files[path]
                self.assertEqual(options[:-1], ("--expected-bucket-owner", ACCOUNT, "--range",
                                                f"bytes=0-{len(body) - 1}"))
                Path(options[-1]).write_bytes(body)
                return {"ContentLength": len(body), "ContentRange": f"bytes 0-{len(body) - 1}/{len(body)}",
                        "ServerSideEncryption": "aws:kms", "SSEKMSKeyId": KEY_ARN}
            self.assertEqual(operation, "head-object")
            self.assertEqual(options, ("--expected-bucket-owner", ACCOUNT, "--checksum-mode", "ENABLED"))
            requested.append(path)
            if path not in files:
                raise cli.ops.AwsCommandError("404")
            body = files[path]
            return {"ChecksumSHA256": base64.b64encode(hashlib.sha256(body).digest()).decode(),
                    "ContentLength": len(body), "ServerSideEncryption": "aws:kms",
                    "SSEKMSKeyId": KEY_ARN, **errors.get(path, {})}

        self.target.aws.side_effect = read_archive
        self.provider.verify_archive(receipt)
        self.assertEqual(set(requested), set(files))
        self.assertEqual(len(requested), len(files))
        self.assertEqual(downloaded, ["dashboards/service.png"])
        self.assertEqual((receipt.run_id, receipt.outcome), ("p13-smoke", "succeeded"))
        for overrides in ({"SSEKMSKeyId": "wrong-key"}, {"ChecksumSHA256": "incorrect"},
                          {"ChecksumType": "COMPOSITE"}, {"ContentLength": 1}):
            with self.subTest(overrides=overrides):
                errors["grading/integration.xml"] = overrides
                with self.assertRaisesRegex(cli.ops.OperationError, "archive object"):
                    self.provider.verify_archive(receipt)
        files.pop("grading/integration.xml")
        with self.assertRaisesRegex(cli.ops.OperationError, "404"):
            self.provider.verify_archive(receipt)

        acceptance, manifest, files = archive_fixture(b"a valid digest for something other than a PNG")
        with self.assertRaisesRegex(cli.ops.OperationError, "PNG dashboard"):
            self.provider.verify_archive(cli.read_reviewed_archive(acceptance, manifest))

    def test_other_disabled_workflow_is_refused_before_drain_observation(self):
        self.target.output.return_value = (
            f"arn:aws:states:{REGION}:{ACCOUNT}:stateMachine:another-disabled-workflow"
        )
        with patch.object(cli.ops, "nat_drain_observation") as drain:
            with self.assertRaisesRegex(cli.ops.OperationError, "canonical course workflow"):
                self.provider.require_drained()
            drain.assert_not_called()
        self.target.aws.assert_not_called()

    def test_zero_default_evidence_role_is_drained_and_active_role_is_refused(self):
        cluster = "scholarchain-course-runtime"
        arn = f"arn:aws:ecs:{REGION}:{ACCOUNT}:service/{cluster}/evidence"
        workflow = f"arn:aws:states:{REGION}:{ACCOUNT}:stateMachine:scholarchain-course-bounded-pipeline"
        self.target.output.side_effect = {"pipeline_state_machine_arn": workflow,
                                         "ecs_cluster_name": cluster}.__getitem__
        evidence = {"serviceArn": arn, "desiredCount": 0, "runningCount": 0, "pendingCount": 0}
        replies = {"describe-clusters": {"failures": [], "clusters": [{
            "clusterName": cluster, "status": "ACTIVE", "runningTasksCount": 0, "pendingTasksCount": 0,
        }]}, "list-services": {"serviceArns": [arn]},
            "describe-services": {"failures": [], "services": [evidence]}}
        self.target.aws.side_effect = lambda service, operation, *args: replies[operation]
        with patch.object(cli.ops, "nat_drain_observation"):
            self.provider.require_drained()
            for field in ("desiredCount", "runningCount", "pendingCount"):
                with self.subTest(field=field):
                    evidence[field] = 1
                    with self.assertRaisesRegex(cli.ops.OperationError, "not scaled to zero"):
                        self.provider.require_drained()
                    evidence[field] = 0

    def test_nat_requires_exact_deleted_state_or_documented_absence(self):
        plan = {"resource_changes": [change(NAT_ADDR, NAT_ID)]}
        deletions = (cli.core.ResourceIdentity(NAT_ADDR, NAT_ID),)
        for state in ("available", "deleting", None):
            with self.subTest(state=state):
                self.target.aws.return_value = {"NatGateways": [
                    {"NatGatewayId": NAT_ID, "State": state},
                ]}
                with self.assertRaisesRegex(cli.ops.OperationError, "still present"):
                    self.provider.verify_removed(plan, deletions)
        self.target.aws.return_value["NatGateways"][0]["State"] = "deleted"
        self.provider.verify_removed(plan, deletions)
        self.target.aws.side_effect = cli.ops.AwsCommandError("NatGatewayNotFound")
        self.provider.verify_removed(plan, deletions)
        self.target.aws.side_effect = cli.ops.AwsCommandError("AccessDenied")
        with self.assertRaisesRegex(cli.ops.OperationError, "AccessDenied"):
            self.provider.verify_removed(plan, deletions)

    def test_scaling_policy_absence_is_read_back_by_exact_name_and_service(self):
        address = 'aws_appautoscaling_policy.runtime_wake["worker"]'
        name, resource = "worker-wake-from-zero", "service/scholarchain-course-runtime/worker"
        plan = {"resource_changes": [change(
            address, name, name=name, resource_id=resource, service_namespace="ecs",
            scalable_dimension="ecs:service:DesiredCount",
        )]}
        deletions = (cli.core.ResourceIdentity(address, name),)
        self.target.aws.return_value = {"ScalingPolicies": []}
        self.provider.verify_removed(plan, deletions)
        self.target.aws.assert_called_once_with(
            "application-autoscaling", "describe-scaling-policies", "--service-namespace", "ecs",
            "--scalable-dimension", "ecs:service:DesiredCount", "--resource-id", resource,
            "--policy-names", name, "--no-paginate",
        )
        self.target.aws.return_value = {"ScalingPolicies": [{"PolicyName": name}]}
        with self.assertRaisesRegex(cli.ops.OperationError, "still present"):
            self.provider.verify_removed(plan, deletions)
        self.target.aws.return_value = {"ScalingPolicies": [], "NextToken": "more"}
        with self.assertRaisesRegex(cli.ops.OperationError, "incomplete provider inventory"):
            self.provider.verify_removed(plan, deletions)
        self.target.aws.return_value = {"ScalingPolicies": []}
        for field, value in (("name", "query-cpu-target"), ("resource_id", "service/other/worker"),
                             ("resource_id", "service/scholarchain-course-runtime/query")):
            with self.subTest(field=field, value=value):
                before = {"name": name, "resource_id": resource, field: value}
                bad = {"resource_changes": [change(address, name, **before)]}
                with self.assertRaisesRegex(cli.ops.OperationError, "scaling policy identity"):
                    self.provider.verify_removed(bad, deletions)

    def test_wake_alarm_absence_is_read_back_by_exact_name(self):
        address = 'aws_cloudwatch_metric_alarm.runtime_wake["worker"]'
        name = "scholarchain-course-worker-wake-from-zero"
        plan = {"resource_changes": [change(address, name)]}
        deletions = (cli.core.ResourceIdentity(address, name),)
        self.target.aws.return_value = {"MetricAlarms": [], "CompositeAlarms": []}
        self.provider.verify_removed(plan, deletions)
        self.target.aws.assert_called_once_with("cloudwatch", "describe-alarms", "--alarm-names", name)
        self.target.aws.return_value = {"MetricAlarms": [{"AlarmName": name}]}
        with self.assertRaisesRegex(cli.ops.OperationError, "still present"):
            self.provider.verify_removed(plan, deletions)

    def test_missing_post_operation_state_is_not_an_empty_inventory(self):
        protected = cli.core.ProtectedResources(ARCHIVE_BUCKET, KEY_ARN, STATE_BUCKET, "state")
        self.target.aws.side_effect = [
            {"KeyMetadata": {"Arn": KEY_ARN, "KeyState": "Enabled"}},
            {"ServerSideEncryption": "AES256", "ContentLength": 1},
        ]
        self.target.tf.return_value = '{"format_version":"1.0"}'
        with self.assertRaisesRegex(cli.ops.OperationError, "managed state inventory"):
            self.provider.observe(protected)

    def test_stale_terraform_dynamo_inventory_requires_exact_live_table(self):
        protected = cli.core.ProtectedResources(ARCHIVE_BUCKET, KEY_ARN, STATE_BUCKET, "state")
        table = "scholarchain-course-evidence-bundle"
        address = 'aws_dynamodb_table.data["EvidenceBundle"]'
        table_id = "f78384d1-85f0-4d5d-a735-7dd3090020ee"
        result = {"TableName": table, "TableId": table_id, "TableStatus": "ACTIVE",
                  "DeletionProtectionEnabled": True,
                  "TableArn": f"arn:aws:dynamodb:{REGION}:{ACCOUNT}:table/{table}"}
        self.target.tf.return_value = json.dumps({
            "format_version": "1.0", "values": {"root_module": {"resources": [{
                "mode": "managed", "provider_name": cli.core.AWS_PROVIDER, "address": address,
                "values": {"id": table},
            }]}},
        })

        def responses(*args):
            if args[0] == "kms":
                return {"KeyMetadata": {"Arn": KEY_ARN, "KeyState": "Enabled"}}
            if args[0] == "s3api":
                return {"ServerSideEncryption": "AES256", "ContentLength": 1}
            self.assertEqual(args, ("dynamodb", "describe-table", "--table-name", table))
            if not result:
                raise cli.ops.AwsCommandError("ResourceNotFoundException")
            return {"Table": result}

        self.target.aws.side_effect = responses
        observed = self.provider.observe(protected)
        self.assertEqual(observed.resources, (cli.core.ResourceIdentity(address, f"{table}/{table_id}"),))
        result.update(TableId="ea701297-6166-450c-9018-7402e9c54d64")
        self.assertNotEqual(self.provider.observe(protected), observed)
        result.update(DeletionProtectionEnabled=False)
        with self.assertRaisesRegex(cli.ops.OperationError, "protected DynamoDB table"):
            self.provider.observe(protected)
        result.clear()
        with self.assertRaisesRegex(cli.ops.OperationError, "ResourceNotFoundException"):
            self.provider.observe(protected)

    def test_terraform_inventory_and_provider_readback_use_same_ecs_revision(self):
        protected = cli.core.ProtectedResources(ARCHIVE_BUCKET, KEY_ARN, STATE_BUCKET, "state")
        self.target.aws.side_effect = [
            {"KeyMetadata": {"Arn": KEY_ARN, "KeyState": "Enabled"}},
            {"ServerSideEncryption": "AES256", "ContentLength": 1},
        ]
        address = 'aws_ecs_task_definition.runtime["query"]'
        family = f"arn:aws:ecs:{REGION}:{ACCOUNT}:task-definition/scholarchain-course-query"
        expected = cli.core.ResourceIdentity(address, f"{family}:4")
        self.target.tf.return_value = json.dumps({
            "format_version": "1.0", "values": {"root_module": {"resources": [{
                "mode": "managed", "provider_name": cli.core.AWS_PROVIDER, "address": address,
                "values": {"id": "scholarchain-course-query", "arn": expected.physical_id},
            }]}},
        })
        self.assertEqual(self.provider.observe(protected).resources, (expected,))

        plan = {"resource_changes": [change(address, "scholarchain-course-query")]}
        self.target.aws.side_effect = None
        self.target.aws.return_value = {"taskDefinitionArns": [f"{family}:5"]}
        self.provider.verify_removed(plan, (expected,))
        self.target.aws.return_value["taskDefinitionArns"].append(expected.physical_id)
        with self.assertRaisesRegex(cli.ops.OperationError, "still active"):
            self.provider.verify_removed(plan, (expected,))

    def test_vector_inventory_requires_exact_live_arns_and_creation_identity(self):
        protected = cli.core.ProtectedResources(ARCHIVE_BUCKET, KEY_ARN, STATE_BUCKET, "state")
        bucket = f"scholarchain-course-{ACCOUNT}-vectors"
        bucket_arn = f"arn:aws:s3vectors:{REGION}:{ACCOUNT}:bucket/{bucket}"
        index, time = "researcher-profile-v1", "2026-11-24T03:00:00Z"
        index_arn = f"{bucket_arn}/index/{index}"
        addresses = ("aws_s3vectors_vector_bucket.semantic", f'aws_s3vectors_index.semantic["{index}"]')
        common = {"vector_bucket_name": bucket, "creation_time": time}
        values = ({**common, "vector_bucket_arn": bucket_arn},
                  {**common, "index_name": index, "index_arn": index_arn})
        self.target.tf.return_value = json.dumps({
            "format_version": "1.0", "values": {"root_module": {"resources": [
                {"mode": "managed", "provider_name": cli.core.AWS_PROVIDER,
                 "address": address, "values": fields}
                for address, fields in zip(addresses, values, strict=True)
            ]}},
        })
        live_index = {"vectorBucketName": bucket, "indexName": index,
                      "indexArn": index_arn, "creationTime": time}

        def responses(*args):
            if args[0] == "kms":
                return {"KeyMetadata": {"Arn": KEY_ARN, "KeyState": "Enabled"}}
            if args[0] == "s3api":
                return {"ServerSideEncryption": "AES256", "ContentLength": 1}
            if args[1] == "get-vector-bucket":
                self.assertEqual(args, ("s3vectors", "get-vector-bucket", "--vector-bucket-arn", bucket_arn))
                return {"vectorBucket": {"vectorBucketName": bucket, "vectorBucketArn": bucket_arn,
                                         "creationTime": time}}
            self.assertEqual(args, ("s3vectors", "get-index", "--index-arn", index_arn))
            if not live_index:
                raise cli.ops.AwsCommandError("NotFoundException")
            return {"index": live_index}

        self.target.aws.side_effect = responses
        observed = self.provider.observe(protected)
        self.assertEqual({row.address: row.physical_id for row in observed.resources}, {
            addresses[0]: f"{bucket_arn}@{time}", addresses[1]: f"{index_arn}@{time}",
        })
        live_index["creationTime"] = "2026-11-24T05:00:00Z"
        with self.assertRaisesRegex(cli.ops.OperationError, "protected S3 Vectors"):
            self.provider.observe(protected)
        live_index.clear()
        with self.assertRaisesRegex(cli.ops.OperationError, "NotFoundException"):
            self.provider.observe(protected)


class FakeTerraform:
    def __init__(self, *, hangs):
        self.hangs, self.signals, self.killed, self.waits = hangs, [], [], 0
        self.pid = 4242

    def wait(self, timeout=None):
        self.waits += 1
        if self.hangs and not self.signals:
            raise subprocess.TimeoutExpired("terraform", timeout)
        if self.hangs == "stubborn":
            raise subprocess.TimeoutExpired("terraform", timeout)
        return 1 if self.signals else 0

    def send_signal(self, number):
        self.signals.append(number)

    def kill(self):
        self.killed.append("kill")

    def terminate(self):
        self.killed.append("terminate")


class CleanupApplyTest(unittest.TestCase):
    def setUp(self):
        self.target = Mock(account=ACCOUNT, environment="course", env={"AWS_PROFILE": "p"})
        with patch.object(cli.ops, "Target", return_value=self.target):
            self.provider = cli.AwsCleanupProvider(SimpleNamespace(apply_deadline_seconds=None))

    def run_apply(self, process):
        with patch.object(cli.subprocess, "Popen", return_value=process) as popen:
            result = self.provider.apply_saved_plan(Path("/x/approved.tfplan"))
        return popen, result

    def test_default_deadline_covers_neptune_deletion_with_a_final_snapshot(self):
        self.assertEqual(cli.APPLY_DEADLINE_SECONDS, 3600)
        process = FakeTerraform(hangs=False)
        popen, _ = self.run_apply(process)
        command = popen.call_args.args[0]
        self.assertEqual(command[0], "terraform")
        self.assertIn("apply", command)
        self.assertEqual(command[-1], "/x/approved.tfplan")
        self.assertEqual(popen.call_args.kwargs["env"], self.target.env)
        self.assertEqual(process.waits, 1)

    def test_deadline_interrupts_terraform_and_never_kills_it(self):
        process = FakeTerraform(hangs=True)
        with self.assertRaisesRegex(cli.ops.OperationError, "interrupted"):
            self.run_apply(process)
        self.assertEqual(process.signals, [signal.SIGINT])
        self.assertEqual(process.killed, [])

    def test_stubborn_terraform_is_left_running_and_reported(self):
        process = FakeTerraform(hangs="stubborn")
        with self.assertRaisesRegex(cli.ops.OperationError, "pid 4242"):
            self.run_apply(process)
        self.assertEqual(process.signals, [signal.SIGINT])
        self.assertEqual(process.killed, [])

    def test_a_failed_apply_is_reported(self):
        process = FakeTerraform(hangs=False)
        process.wait = lambda timeout=None: 1
        with self.assertRaisesRegex(cli.ops.OperationError, "exit 1"):
            self.run_apply(process)

    def test_deadline_flag_is_bounded(self):
        self.assertEqual(cli.apply_deadline(None), 3600)
        self.assertEqual(cli.apply_deadline(7200), 7200)
        for value in (0, 599, 14401, "3600", True):
            with self.subTest(value=value), self.assertRaises(cli.ops.OperationError):
                cli.apply_deadline(value)


if __name__ == "__main__":
    unittest.main()
