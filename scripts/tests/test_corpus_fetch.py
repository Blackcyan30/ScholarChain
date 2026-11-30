"""Offline tests for the signed bounded corpus fetch job (P15-T1, gap 3)."""

import base64
from contextlib import redirect_stderr, redirect_stdout
import hashlib
from io import StringIO
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch


ROOT = Path(__file__).resolve().parents[2]
COMMIT = "a" * 40
MAIN = "e" * 40
ACCOUNT = "123456789012"
PROFILE = "local-test-course"
RUN = "fetch-integrated-1"
BOUND = "integrated-100k"
GATE = "docs/agent-runs/phase-15/human-gate.md"
PROJECT = "scholarchain-course-corpus-fetch"
RAW = f"scholarchain-course-{ACCOUNT}-us-east-2-raw"
ARTIFACT = f"scholarchain-course-{ACCOUNT}-us-east-2-artifact"
BUNDLE_KEY = f"corpus-fetch/{COMMIT}/dataset-scripts.tar"
XML_KEY = f"dblp-subset/snapshot_date=2026-11-01/{BOUND}/dblp-2026-11-01.{BOUND}.xml"
MANIFEST_KEY = f"dblp-subset/snapshot_date=2026-11-01/{BOUND}/dblp-2026-11-01.{BOUND}.manifest.json"
BUNDLE = b"fixture tar bytes"
SUBSET_SHA = "4" * 64
SUBSET_B64 = base64.b64encode(bytes.fromhex(SUBSET_SHA)).decode()
PRODUCER = json.dumps({"bound": BOUND, "works": 102000, "records": 102000, "bytes": 73400320,
                       "sha256": SUBSET_SHA, "s3_key": XML_KEY}).encode()


def gate(**changes):
    fields = {"APPROVED-CORPUS-FETCH-COMMIT": COMMIT, "APPROVED-CORPUS-FETCH-RUN-ID": RUN,
              "APPROVED-CORPUS-FETCH-BOUND": BOUND, "APPROVED-CORPUS-FETCH-ACCOUNT": ACCOUNT,
              "APPROVED-CORPUS-FETCH-PROFILE": PROFILE, "CORPUS-FETCH-COST-LIMIT-USD": "0.40",
              "BUDGET-REMAINING-USD": "20.00"}
    fields.update(changes)
    return "\n".join(f"{key}: {value}" for key, value in fields.items()) + "\n"


def reviewed_buildspec():
    """The buildspec heredoc of phase15_operations.tf, as Terraform's <<- form renders it."""
    import textwrap
    source = (ROOT / "infra/terraform/environments/course/phase15_operations.tf").read_text()
    body = source.split("corpus_fetch_buildspec = <<-YAML\n", 1)[1].split("\n  YAML\n", 1)[0] + "\n"
    return textwrap.dedent(body)


def project(**changes):
    variables = {"SCHOLARCHAIN_CLOUD_JOB": "1", "RAW_BUCKET": RAW, "SCHOLARCHAIN_BUNDLE_BUCKET": ARTIFACT,
                 "SCHOLARCHAIN_BUNDLE_KEY": BUNDLE_KEY, "SCHOLARCHAIN_REVISION": COMMIT,
                 "SCHOLARCHAIN_ALLOWED_BOUNDS": "burst-250k integrated-100k"}
    document = {"name": PROJECT, "timeoutInMinutes": 75, "queuedTimeoutInMinutes": 15,
                "concurrentBuildLimit": 1, "source": {"type": "NO_SOURCE", "buildspec": reviewed_buildspec()},
                "serviceRole": f"arn:aws:iam::{ACCOUNT}:role/{PROJECT}",
                "environment": {"type": "ARM_CONTAINER", "computeType": "BUILD_GENERAL1_SMALL",
                                "image": "aws/codebuild/amazonlinux-aarch64-standard:3.0",
                                "imagePullCredentialsType": "CODEBUILD", "privilegedMode": False,
                                "environmentVariables": [{"name": k, "value": v, "type": "PLAINTEXT"}
                                                         for k, v in variables.items()]}}
    document.update(changes)
    return document


class FakeClock:
    def __init__(self):
        self.elapsed = 0.0

    def now(self):
        return self.elapsed

    def sleep(self, seconds):
        self.elapsed += seconds


class FakeAccount:
    def __init__(self, test, *, existing_output=False, build_status="SUCCEEDED", never_finishes=False,
                 project_document=None, bundle_present=False):
        self.test, self.calls = test, []
        self.existing_output, self.build_status = existing_output, build_status
        self.never_finishes, self.project_document = never_finishes, project_document or project()
        self.bundle_present, self.built = bundle_present, False
        self.env = {}

    def build(self, args):
        self.test.assertEqual((PROFILE, ACCOUNT, "course"), (args.profile, args.account, args.environment))
        self.account = args.account
        return self

    def identify(self):
        self.calls.append(("identify",))

    def aws(self, *args, json_output=True, timeout=30):
        from scripts.lib import corpus_fetch as fetch

        self.calls.append(args)
        key = args[args.index("--key") + 1] if "--key" in args else None
        if args[:2] == ("codebuild", "batch-get-projects"):
            return {"projects": [self.project_document]}
        if args[:2] == ("s3api", "head-object"):
            if key == BUNDLE_KEY and (self.bundle_present or any(c[:2] == ("s3api", "put-object") for c in self.calls)):
                return {"ChecksumSHA256": base64.b64encode(hashlib.sha256(BUNDLE).digest()).decode(),
                        "ChecksumType": "FULL_OBJECT", "ContentLength": len(BUNDLE)}
            if key in (XML_KEY, MANIFEST_KEY) and (self.existing_output or self.built):
                if key == XML_KEY:
                    return {"ChecksumSHA256": SUBSET_B64, "ChecksumType": "FULL_OBJECT", "ContentLength": 73400320}
                return {"ChecksumSHA256": base64.b64encode(hashlib.sha256(PRODUCER).digest()).decode(),
                        "ChecksumType": "FULL_OBJECT", "ContentLength": len(PRODUCER)}
            raise fetch.ops.AwsCommandError("404")
        if args[:2] == ("s3api", "put-object"):
            self.test.assertEqual(BUNDLE, Path(args[args.index("--body") + 1]).read_bytes())
            self.test.assertEqual("*", args[args.index("--if-none-match") + 1])
            return {"ChecksumSHA256": args[args.index("--checksum-sha256") + 1]}
        if args[:2] == ("codebuild", "start-build"):
            return {"build": {"id": f"{PROJECT}:0f0f", "buildStatus": "IN_PROGRESS"}}
        if args[:2] == ("codebuild", "batch-get-builds"):
            if self.never_finishes:
                return {"builds": [{"id": f"{PROJECT}:0f0f", "buildComplete": False, "buildStatus": "IN_PROGRESS"}]}
            self.built = self.build_status == "SUCCEEDED"
            return {"builds": [{"id": f"{PROJECT}:0f0f", "buildComplete": True, "buildStatus": self.build_status,
                                "startTime": 1, "endTime": 2,
                                "logs": {"groupName": "/scholarchain/course/codebuild/corpus-fetch",
                                         "streamName": "fetch/0f0f"}}]}
        if args[:2] == ("codebuild", "stop-build"):
            return {"build": {"id": f"{PROJECT}:0f0f", "buildStatus": "STOPPED"}}
        if args[:2] == ("s3api", "get-object"):
            self.test.assertEqual(MANIFEST_KEY, key)
            Path(args[-1]).write_bytes(PRODUCER)
            return {"ContentLength": len(PRODUCER)}
        self.test.fail(f"unexpected AWS call {args}")


class CorpusFetchTest(unittest.TestCase):
    def setUp(self):
        local = tempfile.TemporaryDirectory()
        self.addCleanup(local.cleanup)
        self.root = Path(local.name).resolve()
        self.output = self.root / "scripts/target/corpus-fetch" / COMMIT / RUN

    def run_fetch(self, account=None, *, gate_text=None, argv=None):
        from scripts.lib import corpus_fetch as fetch

        account = account or FakeAccount(self)

        def git(*args):
            if args == ("rev-parse", "refs/heads/main^{commit}"):
                return MAIN
            if args == ("merge-base", "--is-ancestor", COMMIT, MAIN):
                return ""
            if args == ("show", f"{MAIN}:{GATE}"):
                return gate_text if gate_text is not None else gate()
            self.fail(f"unscoped Git read: {args}")

        def bundle(commit, path):
            self.assertEqual(COMMIT, commit)
            path.write_bytes(BUNDLE)

        clock = FakeClock()
        stdout, stderr = StringIO(), StringIO()
        command = argv or ["--account", ACCOUNT, "--profile", PROFILE, "--run-id", RUN, "--bound", BOUND,
                           "--wait-seconds", "600"]
        with redirect_stdout(stdout), redirect_stderr(stderr), patch.object(fetch.ops, "git", git), \
                patch.object(fetch.ops, "clean_commit", return_value=COMMIT), \
                patch.object(fetch.release, "ROOT", self.root), patch.object(fetch.ops, "Target", account.build), \
                patch.object(fetch, "write_bundle", bundle), patch.object(fetch, "monotonic", clock.now), \
                patch.object(fetch, "pause", clock.sleep):
            code = fetch.main(command)
        self.stdout = stdout.getvalue()
        return code, stderr.getvalue(), account

    def started(self, account):
        return [call for call in account.calls if call[:2] == ("codebuild", "start-build")]

    def test_signed_fetch_uploads_the_revision_bundle_starts_one_build_and_verifies_the_subset(self):
        code, error, account = self.run_fetch()
        self.assertEqual(0, code, error)
        (start,) = self.started(account)
        overrides = list(start[start.index("--environment-variables-override") + 1:])
        self.assertEqual([f"name=SCHOLARCHAIN_FETCH_BOUND,value={BOUND},type=PLAINTEXT",
                          f"name=SCHOLARCHAIN_BUNDLE_SHA256,value={hashlib.sha256(BUNDLE).hexdigest()},type=PLAINTEXT",
                          f"name=SCHOLARCHAIN_RUN_ID,value={RUN},type=PLAINTEXT"], overrides)
        self.assertEqual(RUN, start[start.index("--idempotency-token") + 1])
        result = json.loads((self.output / "result.json").read_bytes())
        self.assertEqual("VERIFIED", result["status"])
        self.assertEqual({"bytes": 73400320, "sha256": SUBSET_SHA, "s3Key": XML_KEY, "works": 102000},
                         {key: result["subset"][key] for key in ("bytes", "sha256", "s3Key", "works")})
        self.assertEqual(PRODUCER, (self.output / "producer-manifest.json").read_bytes())
        self.assertTrue((self.output / "intent.json").is_file())
        self.assertIn("==> corpus fetch VERIFIED", self.stdout)
        self.assertNotEqual(0, self.run_fetch()[0])

    def test_gate_project_or_destination_drift_refuses_before_any_write(self):
        cases = {
            "bound not signed": dict(gate_text=gate(**{"APPROVED-CORPUS-FETCH-BOUND": "burst-250k"})),
            "commit not signed": dict(gate_text=gate(**{"APPROVED-CORPUS-FETCH-COMMIT": "b" * 40})),
            "cost over budget": dict(gate_text=gate(**{"CORPUS-FETCH-COST-LIMIT-USD": "21.00"})),
            "cost over the job's worst case": dict(gate_text=gate(**{"CORPUS-FETCH-COST-LIMIT-USD": "0.10"})),
            "project in a VPC": dict(account=FakeAccount(self, project_document=project(
                vpcConfig={"vpcId": "vpc-1", "subnets": ["subnet-1"]}))),
            "project bound list drifts": dict(account=FakeAccount(self, project_document=project(environment={
                **project()["environment"], "environmentVariables": [
                    {"name": "SCHOLARCHAIN_ALLOWED_BOUNDS", "value": "burst-250k", "type": "PLAINTEXT"}]}))),
            "subset already exists": dict(account=FakeAccount(self, existing_output=True)),
            "buildspec drifts": dict(account=FakeAccount(self, project_document=project(
                source={"type": "NO_SOURCE", "buildspec": reviewed_buildspec() + "      - echo extra\n"}))),
            "another service role": dict(account=FakeAccount(self, project_document=project(
                serviceRole=f"arn:aws:iam::{ACCOUNT}:role/AdminRole"))),
            "another image": dict(account=FakeAccount(self, project_document=project(environment={
                **project()["environment"], "image": "public.ecr.aws/example/any:latest"}))),
            "a secret-backed variable": dict(account=FakeAccount(self, project_document=project(environment={
                **project()["environment"], "environmentVariables": project()["environment"]["environmentVariables"]
                + [{"name": "EXTRA", "value": "arn:aws:secretsmanager:us-east-2:1:secret:x", "type": "SECRETS_MANAGER"}]}))),
        }
        for name, kwargs in cases.items():
            with self.subTest(name):
                code, _, account = self.run_fetch(**kwargs)
                self.assertNotEqual(0, code)
                self.assertEqual([], self.started(account))
                self.assertNotIn(("s3api", "put-object"), [call[:2] for call in account.calls])
                if self.output.exists():
                    for item in self.output.iterdir():
                        item.unlink()
                    self.output.rmdir()

    def test_failed_or_overdue_build_is_a_terminal_failure_and_never_restarted(self):
        code, _, account = self.run_fetch(FakeAccount(self, build_status="FAILED"))
        self.assertNotEqual(0, code)
        self.assertEqual(1, len(self.started(account)))
        self.assertEqual("BUILD_FAILED", json.loads((self.output / "result.json").read_bytes())["status"])
        for item in self.output.iterdir():
            item.unlink()
        self.output.rmdir()
        code, _, account = self.run_fetch(FakeAccount(self, never_finishes=True))
        self.assertNotEqual(0, code)
        self.assertIn(("codebuild", "stop-build"), [call[:2] for call in account.calls])
        self.assertEqual("STOPPED_AT_DEADLINE", json.loads((self.output / "result.json").read_bytes())["status"])

    def test_the_pinned_buildspec_digest_is_the_reviewed_terraform_heredoc(self):
        from scripts.lib import corpus_fetch as fetch

        self.assertEqual(fetch.BUILDSPEC_SHA256, hashlib.sha256(reviewed_buildspec().encode()).hexdigest())

    def test_an_existing_identical_bundle_is_reused_and_never_rewritten(self):
        code, error, account = self.run_fetch(FakeAccount(self, bundle_present=True))
        self.assertEqual(0, code, error)
        self.assertNotIn(("s3api", "put-object"), [call[:2] for call in account.calls])

    def test_shell_entry_point_is_strict_and_prints_help_without_aws(self):
        script = ROOT / "scripts/run-corpus-fetch.sh"
        self.assertEqual(0, subprocess.run(["bash", "-n", str(script)], timeout=10).returncode)
        self.assertTrue(script.read_text().startswith("#!/usr/bin/env bash\nset -euo pipefail\n"))
        result = subprocess.run(["bash", str(script), "--help"], capture_output=True, text=True, timeout=10,
                                env={"PATH": os.defpath})
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("--bound", result.stdout)


if __name__ == "__main__":
    unittest.main()
