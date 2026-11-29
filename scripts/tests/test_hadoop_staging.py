"""Bounded Hadoop staging through the real operator, with fixtures for Git and S3."""

import base64
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
from tempfile import TemporaryDirectory
from types import SimpleNamespace
import unittest
from unittest.mock import patch
from zipfile import ZipFile

from test_phase12_ops import ACCOUNT, COMMIT, GATE, ops


ROOT = ops.ROOT
BUILD_STAGING_JAR = ops.build_staging_jars
JAR_NAME = "hadoop-0.1.0-SNAPSHOT.jar"
# G3 (P14-T2): the Spark assembly the spark-j09 workflow reads is staged in the same signed manifest.
SPARK_JAR_NAME = "sparkAnalytics-0.1.0-SNAPSHOT.jar"
RAW_KEY = "bounded/dblp/sample/dblp-sample.xml"
SAMPLE = "datasets/samples/dblp/dblp-sample.xml"
SAMPLE_SHA = "60070d172bf81e6afc44d8d1678e8a2ccb330a1713764cac1c21dca37c06a30f"
SCRIPT_PATHS = ("scripts/lib/bounded_hadoop_publication.py", "scripts/lib/phase12_ops.py")
ETAG = '"' + "b" * 32 + '"'


class S3Fixture(ops.Target):
    def __init__(self, args):
        super().__init__(args)
        self.requests = []
        self.objects = {}
        self.region = "us-east-2"
        self.identity = ACCOUNT
        self.before_put = lambda key, record: None
        self.before_head = lambda key, record: None

    def aws(self, *args, **kwargs):
        self.requests.append(args)
        if args[:2] == ("sts", "get-caller-identity"):
            return {"Account": self.identity}
        params = dict(zip(args[2::2], args[3::2]))
        if params["--expected-bucket-owner"] != ACCOUNT:
            raise AssertionError("expected bucket owner was omitted or changed")
        if args[1] == "head-bucket":
            return {"BucketRegion": self.region}
        key = params["--key"]
        if args[1] == "head-object":
            if params["--checksum-mode"] != "ENABLED":
                raise AssertionError("HeadObject did not request the native checksum")
            self.before_head(key, self.objects.get(key))
            if key not in self.objects:
                raise ops.AwsCommandError("404")
            return self.objects[key]
        if args[1] != "put-object" or params["--if-none-match"] != "*":
            raise AssertionError(f"unexpected or unbounded AWS call: {args}")
        data = Path(params["--body"]).read_bytes()
        checksum = base64.b64encode(hashlib.sha256(data).digest()).decode("ascii")
        if params["--checksum-sha256"] != checksum or params["--checksum-algorithm"] != "SHA256":
            raise AssertionError("the staged bytes differ from the native SHA-256")
        if params["--server-side-encryption"] != "AES256":
            raise AssertionError("expected SSE-S3 for single-part ETag")
        record = {"ChecksumSHA256": checksum, "ChecksumType": "FULL_OBJECT",
                  "ETag": f'"{hashlib.md5(data, usedforsecurity=False).hexdigest()}"',
                  "ContentLength": len(data)}
        self.before_put(key, record)
        if key in self.objects:
            raise ops.AwsCommandError("PreconditionFailed")
        self.objects[key] = record
        return {}


class HadoopStagingTests(unittest.TestCase):
    def setUp(self):
        temporary = TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.sample = (ROOT / SAMPLE).read_bytes()
        for path, contents in ((SAMPLE, self.sample), *((name, name.encode()) for name in SCRIPT_PATHS)):
            source = self.root / path
            source.parent.mkdir(exist_ok=True, parents=True)
            source.write_bytes(contents)
        self.blobs = {name: self.blob(self.root / name) for name in (SAMPLE, *SCRIPT_PATHS)}
        self.common_dir = self.root / "git-common"
        self.common_dir.mkdir()
        self.jar = self.root / JAR_NAME
        self.write_jar(self.jar, b"fresh assembly")
        self.spark_jar = self.root / SPARK_JAR_NAME
        self.write_spark_jar(self.spark_jar, b"fresh spark assembly")
        self.args = SimpleNamespace(
            environment="course", account=ACCOUNT, profile="approved-course", resume=False,
            manifest=self.root / "manifest.json", dry_run=True, human_gate=None, receipt=None,
        )
        self.target = S3Fixture(self.args)
        self.gate = ""
        self.dirty = ""
        for name, kwargs in (("ROOT", {"new": self.root}),
                             ("git", {"side_effect": self.git}),
                             ("build_staging_jars", {"side_effect": self.build})):
            mocked = patch.object(ops, name, **kwargs)
            mocked.start()
            self.addCleanup(mocked.stop)

    @staticmethod
    def write_jar(jar, driver):
        with ZipFile(jar, "w") as archive:
            archive.writestr("scholarchain/hadoop/graphoutput/BoundedDblpGraphPipeline.class", driver)
            archive.writestr("scala/Predef.class", b"test")

    @staticmethod
    def write_spark_jar(jar, driver):
        with ZipFile(jar, "w") as archive:
            archive.writestr("scholarchain/spark/SparkExportMain.class", driver)
            archive.writestr("scala/Predef.class", b"test")

    def build(self, commit, scratch):
        self.assertEqual(commit, COMMIT)
        assembly = scratch / "release/target/jobs" / JAR_NAME
        assembly.parent.mkdir(parents=True)
        shutil.copyfile(self.jar, assembly)
        spark = assembly.parent / SPARK_JAR_NAME
        shutil.copyfile(self.spark_jar, spark)
        return assembly, spark

    @staticmethod
    def blob(path):
        data = Path(path).read_bytes()
        return hashlib.sha1(f"blob {len(data)}\0".encode() + data).hexdigest()

    def git(self, *args):
        if args[0] == "status":
            return self.dirty
        if args == ("rev-parse", "HEAD"):
            return COMMIT
        if args == ("rev-parse", "--path-format=absolute", "--git-common-dir"):
            return str(self.common_dir)
        if args[0] == "rev-parse" and args[1].startswith(COMMIT + ":"):
            return self.blobs[args[1][len(COMMIT) + 1:]]
        if args[0] == "archive" and args[-1] == COMMIT:
            return ""
        if args[:2] == ("hash-object", "--no-filters"):
            return self.blob(args[-1])
        if args == ("show", f"refs/heads/main:{GATE}"):
            return self.gate
        self.fail(f"unexpected Git command {args}")

    def approve(self):
        ops.stage_hadoop(self.args, self.target)
        manifest = self.args.manifest.read_bytes()
        self.args.dry_run = False
        self.args.human_gate = GATE
        self.args.receipt = self.root / "stage.json"
        digest = hashlib.sha256(manifest).hexdigest()
        self.gate = f"""APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: {COMMIT}
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: {ACCOUNT}
APPROVED-STAGING-AWS-PROFILE: approved-course
APPROVED-STAGING-MANIFEST-SHA256: {digest}
APPROVED-STAGING-ATTEMPT-ID: staging-1
APPROVED-STAGING-PUT-OBJECTS: sample,hadoopJar,publisher,ops,sparkJar
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.10
STAGING-BUDGET-REMAINING-USD: 25.00
"""
        return json.loads(manifest)

    def receipt(self):
        return json.loads(self.args.receipt.read_text())

    def actions(self):
        return [request[1] for request in self.target.requests]

    def test_dry_run_is_deterministic_locally_and_binds_the_exact_five_destinations(self):
        ops.stage_hadoop(self.args, self.target)
        first = self.args.manifest.read_bytes()
        self.args.manifest = self.root / "repeat.json"
        ops.stage_hadoop(self.args, self.target)
        self.assertEqual(first, self.args.manifest.read_bytes())
        document = json.loads(first)
        prefix = f"releases/{COMMIT}/jobs/"
        self.assertEqual(document["account"], ACCOUNT)
        self.assertEqual(document["region"], "us-east-2")
        self.assertEqual(document["profile"], "approved-course")
        self.assertEqual(document["bucketPrefix"], f"scholarchain-course-{ACCOUNT}-us-east-2-")
        self.assertEqual(document["artifactPrefix"], prefix)
        objects = document["objects"]
        self.assertEqual([(item["bucket"].rsplit("-", 1)[-1], item["key"]) for item in objects], [
            ("raw", RAW_KEY), ("artifact", prefix + JAR_NAME),
            ("artifact", prefix + "bounded_hadoop_publication.py"),
            ("artifact", prefix + "phase12_ops.py"), ("artifact", prefix + SPARK_JAR_NAME),
        ])
        self.assertEqual([item["objectId"] for item in objects], ["sample", "hadoopJar", "publisher", "ops", "sparkJar"])
        self.assertEqual(document["schemaVersion"], 3)
        files = [self.root / SAMPLE, self.jar, *(self.root / path for path in SCRIPT_PATHS), self.spark_jar]
        for item, local in zip(objects, files):
            content = local.read_bytes()
            self.assertEqual(item["bucket"], document["bucketPrefix"] + (
                "raw" if item["key"] == RAW_KEY else "artifact"))
            self.assertEqual(item["bytes"], len(content))
            self.assertEqual(item["sha256"], hashlib.sha256(content).hexdigest())
            self.assertEqual(item["checksumSHA256"], base64.b64encode(bytes.fromhex(item["sha256"])).decode())
        self.assertEqual((objects[0]["bytes"], objects[0]["sha256"]), (12587, SAMPLE_SHA))
        self.assertEqual(objects[0]["expectedETag"], hashlib.md5(self.sample, usedforsecurity=False).hexdigest())
        self.assertEqual(self.actions(), [])

    def test_dry_run_rejects_dirty_source_counterfeit_sample_and_incomplete_assembly(self):
        self.dirty = " M anything"
        with self.assertRaisesRegex(ops.OperationError, "dirty working tree"):
            ops.stage_hadoop(self.args, self.target)
        self.dirty = ""
        sample = self.root / SAMPLE
        sample.write_bytes(b"X" + self.sample[1:])
        self.blobs[SAMPLE] = self.blob(sample)
        with self.assertRaisesRegex(ops.OperationError, "trusted DBLP sample"):
            ops.stage_hadoop(self.args, self.target)
        sample.write_bytes(self.sample)
        self.blobs[SAMPLE] = self.blob(sample)
        self.jar.write_bytes(b"not an assembly")
        with self.assertRaisesRegex(ops.OperationError, "Hadoop assembly"):
            ops.stage_hadoop(self.args, self.target)
        self.write_jar(self.jar, b"fresh assembly")
        self.spark_jar.write_bytes(b"not an assembly")
        with self.assertRaisesRegex(ops.OperationError, "Spark assembly"):
            ops.stage_hadoop(self.args, self.target)
        self.assertEqual(self.actions(), [])
        self.assertFalse(self.args.manifest.exists())

    def test_approval_and_local_manifest_failures_issue_no_aws_requests(self):
        self.approve()
        approved = self.gate
        for old, replacement in ((COMMIT, "a" * 40), (ACCOUNT, "4" * 12),
                                 ("approved-course", "wrong-profile"), ("0.10", "0.00")):
            with self.subTest(old=old):
                self.gate = approved.replace(old, replacement)
                with self.assertRaises(ops.OperationError):
                    ops.stage_hadoop(self.args, self.target)
        self.gate = approved
        self.args.manifest.write_bytes(self.args.manifest.read_bytes() + b"\n")
        with self.assertRaisesRegex(ops.OperationError, "SHA-256 mismatch"):
            ops.stage_hadoop(self.args, self.target)
        self.assertEqual(self.actions(), [])

    def test_signed_manifest_cannot_authorize_different_local_bytes(self):
        manifest = self.approve()
        for index, name in ((1, JAR_NAME), (4, SPARK_JAR_NAME)):
            with self.subTest(name=name):
                digest = manifest["objects"][index]["sha256"]
                cached = self.common_dir / "scholarchain-hadoop-staging/builds" / COMMIT / digest / name
                original = cached.read_bytes()
                with ZipFile(cached, "a") as archive:
                    archive.writestr("new-entry", b"different jar bytes")
                with self.assertRaisesRegex(ops.OperationError, "differ from the approved manifest"):
                    ops.stage_hadoop(self.args, self.target)
                self.assertEqual(self.actions(), [])
                cached.write_bytes(original)

    def test_wrong_identity_wrong_region_and_preexisting_mismatch_fail_before_any_put(self):
        manifest = self.approve()
        self.target.identity = "4" * 12
        with self.assertRaisesRegex(ops.OperationError, "unexpected account"):
            ops.stage_hadoop(self.args, self.target)
        self.assertEqual(self.actions(), ["get-caller-identity"])
        self.args.receipt = self.root / "region.json"
        self.gate = self.gate.replace("staging-1", "region-2")
        self.target.identity = ACCOUNT
        self.target.region = "us-east-1"
        with self.assertRaisesRegex(ops.OperationError, "bucket region"):
            ops.stage_hadoop(self.args, self.target)
        self.args.receipt = self.root / "mismatch.json"
        self.gate = self.gate.replace("region-2", "mismatch-3")
        self.target.region = "us-east-2"
        last = manifest["objects"][-1]
        self.target.objects[last["key"]] = {"ChecksumSHA256": "bogus",
                                             "ChecksumType": "FULL_OBJECT",
                                             "ContentLength": last["bytes"], "ETag": ETAG}
        with self.assertRaisesRegex(ops.OperationError, "readback mismatch"):
            ops.stage_hadoop(self.args, self.target)
        self.assertNotIn("put-object", self.actions())

    def test_head_access_denial_is_not_treated_as_an_absent_key(self):
        self.approve()

        def access_denied(key, record):
            raise ops.AwsCommandError("403")

        self.target.before_head = access_denied
        with self.assertRaisesRegex(ops.OperationError, "AWS CLI returned 403"):
            ops.stage_hadoop(self.args, self.target)
        self.assertNotIn("put-object", self.actions())

    def test_five_conditional_uploads_receive_fresh_independent_readback_and_replay_is_read_only(self):
        manifest = self.approve()
        ops.stage_hadoop(self.args, self.target)
        self.assertEqual(self.actions(), ["get-caller-identity", "head-bucket", "head-bucket"] +
                         ["head-object"] * 5 + ["put-object", "head-object"] * 5)
        receipt = self.receipt()
        self.assertEqual(receipt["status"], "VERIFIED")
        self.assertEqual(receipt["sourceETag"], manifest["objects"][0]["expectedETag"])
        self.assertEqual([item["disposition"] for item in receipt["objects"]], ["CREATED"] * 5)
        self.assertEqual(receipt["manifestSha256"], hashlib.sha256(self.args.manifest.read_bytes()).hexdigest())
        self.assertEqual((receipt["attemptId"], receipt["putAttempts"]), ("staging-1", 5))
        self.assertEqual(receipt["budgetRemainingUsd"], "25.00")
        self.target.requests.clear()
        self.args.receipt = self.root / "replay.json"
        self.args.resume = True
        ops.stage_hadoop(self.args, self.target)
        self.assertNotIn("put-object", self.actions())
        self.assertEqual([item["disposition"] for item in self.receipt()["objects"]], ["EXISTING"] * 5)
        self.assertEqual((self.receipt()["mode"], self.receipt()["putAttempts"]), ("RESUME", 0))

    def test_racing_conditional_put_is_accepted_only_after_matching_head(self):
        self.approve()
        self.target.before_put = lambda key, record: self.target.objects.update({key: record})
        ops.stage_hadoop(self.args, self.target)
        self.assertEqual([item["disposition"] for item in self.receipt()["objects"]], ["EXISTING"] * 5)

    def test_repeated_resume_stops_before_sts_or_s3_even_with_new_receipt_paths(self):
        self.approve()
        ops.stage_hadoop(self.args, self.target)
        self.target.requests.clear()
        self.args.resume = True
        self.args.receipt = self.root / "resume-1.json"
        ops.stage_hadoop(self.args, self.target)
        reads = ["get-caller-identity", "head-bucket", "head-bucket"] + ["head-object"] * 5
        self.assertEqual(self.actions(), reads)
        for number in (2, 3):
            self.args.receipt = self.root / f"resume-{number}.json"
            with self.assertRaisesRegex(ops.OperationError, "resume approval already consumed"):
                ops.stage_hadoop(self.args, self.target)
            self.assertEqual(self.actions(), reads)

    def test_failed_upload_preflight_still_consumes_the_cloud_request_allowance(self):
        self.approve()
        self.target.identity = "4" * 12
        with self.assertRaisesRegex(ops.OperationError, "unexpected account"):
            ops.stage_hadoop(self.args, self.target)
        self.assertEqual(self.actions(), ["get-caller-identity"])
        self.args.receipt = self.root / "retry-upload.json"
        self.target.identity = ACCOUNT
        with self.assertRaisesRegex(ops.OperationError, "upload approval already consumed"):
            ops.stage_hadoop(self.args, self.target)
        self.assertEqual(self.actions(), ["get-caller-identity"])

    def test_inflight_upload_claim_blocks_a_second_preflight(self):
        self.approve()
        identify = self.target.identify
        duplicate = SimpleNamespace(**vars(self.args))
        duplicate.receipt = self.root / "concurrent-upload.json"

        def identify_after_duplicate():
            with self.assertRaisesRegex(ops.OperationError, "upload approval already consumed"):
                ops.stage_hadoop(duplicate, self.target)
            self.assertEqual(self.actions(), [])
            identify()

        with patch.object(self.target, "identify", side_effect=identify_after_duplicate):
            ops.stage_hadoop(self.args, self.target)
        self.assertEqual(self.actions().count("get-caller-identity"), 1)
        self.assertEqual(self.actions().count("put-object"), 5)

    def test_inflight_resume_preserves_the_only_readback_after_an_accepted_put_times_out(self):
        last = self.approve()["objects"][-1]["key"]
        resume = SimpleNamespace(**vars(self.args))
        resume.resume = True
        resume.receipt = self.root / "concurrent-resume.json"

        def pause_at_last_put(key, record):
            if key != last:
                return
            before = self.target.requests.copy()
            with self.assertRaisesRegex(ops.OperationError, "staging attempt is still running"):
                ops.stage_hadoop(resume, self.target)
            self.assertEqual(self.target.requests, before)
            self.assertFalse(resume.receipt.exists())
            self.target.objects[key] = record
            raise ops.OperationError("aws timed out after 30s")

        self.target.before_put = pause_at_last_put
        with self.assertRaisesRegex(ops.OperationError, "timed out"):
            ops.stage_hadoop(self.args, self.target)
        self.assertEqual((self.receipt()["status"], self.receipt()["putAttempts"]), ("INCOMPLETE", 5))
        before_resume = len(self.target.requests)
        ops.stage_hadoop(resume, self.target)
        readback = json.loads(resume.receipt.read_text())
        self.assertEqual((readback["status"], readback["putAttempts"]), ("VERIFIED", 0))
        self.assertEqual(self.actions()[before_resume:],
                         ["get-caller-identity", "head-bucket", "head-bucket"] + ["head-object"] * 5)
        self.assertEqual(self.actions().count("put-object"), 5)

    def test_stage_activity_lock_is_visible_to_a_separate_cli_process(self):
        lease = self.root / "shared-activity.lock"
        fake_aws = self.root / "aws"
        fake_aws.write_text(f'''#!{sys.executable}
import fcntl
import json
import os

path = os.environ["STAGE_LOCK_PATH"]
inherited = os.fstat(int(os.environ["STAGE_LOCK_FD"]))
assert inherited.st_ino == os.stat(path).st_ino
with open(path, "a") as competing:
    try:
        fcntl.flock(competing, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except BlockingIOError:
        print(json.dumps({{"lockHeld": True}}))
    else:
        raise AssertionError("separate CLI process acquired the active lock")
''')
        fake_aws.chmod(0o755)
        target = ops.Target(self.args)
        target.env.update(PATH=str(self.root), STAGE_LOCK_PATH=str(lease))
        with ops.staging_activity(lease, target):
            target.env["STAGE_LOCK_FD"] = str(target._aws_pass_fds[0])
            self.assertEqual(target.aws("sts", "get-caller-identity"), {"lockHeld": True})

    def test_resume_requires_started_upload_or_fresh_read_only_gate(self):
        self.approve()
        self.args.resume = True
        with self.assertRaisesRegex(ops.OperationError, "missing staging upload claim"):
            ops.stage_hadoop(self.args, self.target)
        self.gate = self.gate.replace("staging-1", "read-only-2").replace("sample,hadoopJar,publisher,ops,sparkJar", "none")
        self.args.resume = False
        with self.assertRaisesRegex(ops.OperationError, "permits only --resume"):
            ops.stage_hadoop(self.args, self.target)
        self.assertEqual(self.actions(), [])
        self.args.resume = True
        with self.assertRaisesRegex(ops.OperationError, "staging incomplete"):
            ops.stage_hadoop(self.args, self.target)
        self.assertEqual(self.actions(), ["get-caller-identity", "head-bucket", "head-bucket"] +
                         ["head-object"] * 5)
        self.assertEqual((self.receipt()["approvedPutObjects"], self.receipt()["putAttempts"]), ([], 0))

    def test_different_sample_etag_with_exact_checksum_and_length_blocks_writes(self):
        manifest = self.approve()
        sample = manifest["objects"][0]
        self.target.objects[RAW_KEY] = {"ChecksumSHA256": sample["checksumSHA256"],
                                        "ChecksumType": "FULL_OBJECT", "ETag": ETAG,
                                        "ContentLength": sample["bytes"]}
        with self.assertRaisesRegex(ops.OperationError, "readback mismatch"):
            ops.stage_hadoop(self.args, self.target)
        self.assertNotIn("put-object", self.actions())

    def test_readback_mismatch_preserves_incomplete_receipt_and_stops_before_other_puts(self):
        self.approve()

        def inject_wrong_length(key, record):
            if record is not None:
                record["ContentLength"] += 1

        self.target.before_head = inject_wrong_length
        with self.assertRaisesRegex(ops.OperationError, "readback mismatch"):
            ops.stage_hadoop(self.args, self.target)
        self.assertEqual(self.actions().count("put-object"), 1)
        self.assertEqual(self.receipt()["status"], "INCOMPLETE")
        self.assertEqual(self.receipt()["pendingObject"]["key"], RAW_KEY)
        self.assertEqual(self.receipt()["objects"], [])

    def test_stale_snapshot_in_worktree_is_not_the_reviewed_assembly(self):
        stale = self.root / "target/jobs" / JAR_NAME
        stale.parent.mkdir(parents=True)
        self.write_jar(stale, b"stale driver without result-file")
        stale_bytes = stale.read_bytes()
        with patch.object(ops, "build_staging_jars", new=BUILD_STAGING_JAR):
            with patch.object(ops, "command", side_effect=ops.OperationError("exact build unavailable")):
                with self.assertRaisesRegex(ops.OperationError, "exact build unavailable"):
                    ops.stage_hadoop(self.args, self.target)
        self.assertFalse(self.args.manifest.exists())
        self.assertEqual(stale.read_bytes(), stale_bytes)
        self.assertEqual(self.actions(), [])

    def test_last_put_timeout_cannot_send_another_put_under_same_approval(self):
        last = self.approve()["objects"][-1]["key"]

        def timeout(key, record):
            if key == last:
                raise ops.OperationError("aws timed out after 30s")

        self.target.before_put = timeout
        with self.assertRaisesRegex(ops.OperationError, "timed out"):
            ops.stage_hadoop(self.args, self.target)
        self.assertEqual(self.actions().count("put-object"), 5)
        self.assertEqual(self.receipt()["putAttempts"], 5)
        self.assertEqual(self.receipt()["status"], "INCOMPLETE")
        request_count = len(self.target.requests)
        self.args.receipt = self.root / "new-attempt.json"
        self.target.before_put = lambda key, record: None
        with self.assertRaisesRegex(ops.OperationError, "already consumed"):
            ops.stage_hadoop(self.args, self.target)
        self.assertEqual(len(self.target.requests), request_count)
        self.args.resume = True
        with self.assertRaisesRegex(ops.OperationError, "missing PUTs require fresh approval"):
            ops.stage_hadoop(self.args, self.target)
        self.assertEqual(self.actions().count("put-object"), 5)
        self.assertEqual(self.receipt()["status"], "INCOMPLETE")
        self.assertEqual(self.receipt()["objects"][-1]["disposition"], "MISSING")
        self.assertEqual(self.receipt()["putAttempts"], 0)
        self.args.resume = False
        self.args.receipt = self.root / "second-approval.json"
        self.gate = self.gate.replace("staging-1", "staging-2").replace("sample,hadoopJar,publisher,ops,sparkJar",
                                                                        "sparkJar")
        ops.stage_hadoop(self.args, self.target)
        self.assertEqual(self.actions().count("put-object"), 6)
        self.assertEqual(self.receipt()["status"], "VERIFIED")
        self.assertEqual(self.receipt()["approvedPutObjects"], ["sparkJar"])
        self.assertEqual(self.receipt()["putAttempts"], 1)

    def test_fresh_approval_for_one_object_cannot_upload_other_missing_keys(self):
        self.approve()
        self.gate = self.gate.replace("sample,hadoopJar,publisher,ops,sparkJar", "ops")
        with self.assertRaisesRegex(ops.OperationError, "missing staging objects exceed"):
            ops.stage_hadoop(self.args, self.target)
        self.assertNotIn("put-object", self.actions())

    def test_manifest_approval_cannot_be_replayed_in_another_clone(self):
        self.approve()
        self.common_dir = self.root / "other-git-common"
        self.common_dir.mkdir()
        output = self.args.manifest
        self.args.manifest = self.root / "other-manifest.json"
        self.args.dry_run = True
        gate, receipt = self.args.human_gate, self.args.receipt
        self.args.human_gate = self.args.receipt = None
        ops.stage_hadoop(self.args, self.target)
        self.args.dry_run = False
        self.args.manifest, self.args.human_gate, self.args.receipt = output, gate, receipt
        with self.assertRaisesRegex(ops.OperationError, "checkout mismatch"):
            ops.stage_hadoop(self.args, self.target)
        self.assertEqual(self.actions(), [])

    def test_shell_wrapper_dispatches_stage_and_keeps_pipeline_help(self):
        wrapper = ["bash", str(ROOT / "scripts/run-bounded-pipeline.sh")]
        for extra, expected in ((["--stage"], "--dry-run | --upload | --resume"),
                                ([], "--deployment-receipt")):
            with self.subTest(extra=extra):
                help_result = subprocess.run([*wrapper, *extra, "--help"], capture_output=True,
                                             text=True, timeout=10, check=True)
                self.assertIn(expected, " ".join(help_result.stdout.split()))

    def test_real_cli_dry_run_emits_the_digest_and_never_invokes_aws(self):
        wrapper = "scripts/run-bounded-pipeline.sh"
        for path in (wrapper, *SCRIPT_PATHS):
            shutil.copyfile(ROOT / path, self.root / path)
        mock_bin = self.root / "bin"
        mock_bin.mkdir()
        build_script = self.root / "locked-check.sh"
        build_script.write_text('''#!/bin/bash
set -euo pipefail
[[ $# == 4 && $1 == hadoop/clean && $2 == hadoop/assembly && $3 == sparkAnalytics/clean ]]
[[ $4 == sparkAnalytics/assembly ]]
mkdir -p target/jobs
[[ ! -e "target/jobs/$STAGE_FIXTURE_JAR_NAME" ]]
cp "$STAGE_FIXTURE_JAR" "target/jobs/$STAGE_FIXTURE_JAR_NAME"
cp "$STAGE_FIXTURE_SPARK_JAR" "target/jobs/$STAGE_FIXTURE_SPARK_JAR_NAME"
''')
        archive = self.root / "committed-release.tar"
        with tarfile.open(archive, "w") as tar:
            tar.add(build_script, arcname="scripts/locked-check.sh")
        stale = self.root / "target/jobs" / JAR_NAME
        stale.parent.mkdir(parents=True)
        self.write_jar(stale, b"stale driver without result-file")
        (mock_bin / "git").write_text(f'''#!/usr/bin/env python3
import shutil
import subprocess
import sys
args = sys.argv[1:]
if args[0] == "status":
    sys.exit(0)
if args == ["rev-parse", "HEAD"]:
    print({COMMIT!r})
elif args == ["rev-parse", "--path-format=absolute", "--git-common-dir"]:
    print({str(self.common_dir)!r})
elif args[0] == "rev-parse" and args[1].startswith({COMMIT + ':'!r}):
    subprocess.run([{shutil.which('git')!r}, "hash-object", "--no-filters", "--",
                    args[1].split(":", 1)[1]], check=True)
elif args[:2] == ["hash-object", "--no-filters"]:
    subprocess.run([{shutil.which('git')!r}, *args], check=True)
elif args[:2] == ["archive", "--format=tar"] and args[3:] == [{COMMIT!r}]:
    shutil.copyfile({str(archive)!r}, args[2].removeprefix("--output="))
else:
    sys.exit(2)
''')
        (mock_bin / "aws").write_text('#!/bin/sh\ntouch "$AWS_FIXTURE_SENTINEL"\nexit 99\n')
        for path in mock_bin.iterdir():
            path.chmod(0o755)
        sentinel = self.root / "AWS_CALLED"
        run = subprocess.run(
            ["bash", wrapper, "--stage", "--dry-run", "--environment", "course",
             "--account", ACCOUNT, "--profile", "approved-course", "--manifest", str(self.args.manifest)],
            cwd=self.root, env={**os.environ, "PATH": f"{mock_bin}{os.pathsep}{os.environ['PATH']}",
                                "AWS_FIXTURE_SENTINEL": str(sentinel), "STAGE_FIXTURE_JAR": str(self.jar),
                                "STAGE_FIXTURE_JAR_NAME": JAR_NAME, "STAGE_FIXTURE_SPARK_JAR": str(self.spark_jar),
                                "STAGE_FIXTURE_SPARK_JAR_NAME": SPARK_JAR_NAME},
            timeout=10, capture_output=True, text=True, check=True,
        )
        manifest = self.args.manifest.read_bytes()
        self.assertIn(f"staging manifest SHA-256 {hashlib.sha256(manifest).hexdigest()}", run.stdout)
        objects = json.loads(manifest)["objects"]
        self.assertEqual(objects[0]["sha256"], SAMPLE_SHA)
        self.assertEqual(objects[1]["sha256"], hashlib.sha256(self.jar.read_bytes()).hexdigest())
        self.assertNotEqual(objects[1]["sha256"], hashlib.sha256(stale.read_bytes()).hexdigest())
        self.assertEqual(objects[4]["sha256"], hashlib.sha256(self.spark_jar.read_bytes()).hexdigest())
        self.assertFalse(sentinel.exists())


if __name__ == "__main__":
    unittest.main()
