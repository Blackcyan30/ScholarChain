import hashlib
import json
import os
from pathlib import Path
import shutil
import struct
import subprocess
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch
from zipfile import ZipFile
import zlib

from scripts.lib import release_tools as release


REVISION = "a" * 40
CONFIG_DIGEST = "sha256:" + "b" * 64
IMAGE_DIGEST = "sha256:" + "c" * 64
SOURCE_ROOT = Path(__file__).resolve().parents[2]


def png_chunk(kind, data):
    return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))


def screenshot(compressed):
    header = png_chunk(b"IHDR", struct.pack(">IIBBBBB", 1, 1, 8, 2, 0, 0, 0))
    return b"\x89PNG\r\n\x1a\n" + header + png_chunk(b"IDAT", compressed) + png_chunk(b"IEND", b"")


class ReleaseToolsTest(unittest.TestCase):
    def setUp(self):
        temporary = TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        self.target = self.root / "target"
        self.durable = self.root / "scripts/target"
        self.target.mkdir()
        root = patch.object(release, "ROOT", self.root)
        root.start()
        self.addCleanup(root.stop)

    def write(self, path, data):
        path = self.root / path
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
        return path

    def json(self, path, data):
        return self.write(path, json.dumps(data).encode())

    def check_fixture(self):
        self.write("infra/terraform/environments/course/versions.tf",
                   b'terraform {\n required_version = "= 1.17.2"\n}\n')
        self.json(".agents/models.json", {"codex": {}})
        self.json(".claude/settings.json", {})
        self.json(".codex/hooks.json", {})
        self.json(".mcp.json", {})
        self.json("prompts/schemas/example.json", {
            "$schema": "https://json-schema.org/draft/2020-12/schema",
            "type": "object", "properties": {},
        })
        self.write("scripts/fixture.sh", b"#!/usr/bin/env bash\n")
        self.write("toolchain/install.sh", b"#!/usr/bin/env bash\n")

    def test_check_uses_the_shared_queue_and_isolates_terraform_from_the_backend(self):
        self.check_fixture()
        calls = []

        def run(args, **kwargs):
            calls.append((args, kwargs))
            if args == ["terraform", "version", "-json"]:
                return '{"terraform_version":"1.17.2"}'
            if args[:2] == ["git", "ls-files"]:
                return "scripts/fixture.sh\0toolchain/install.sh\0"
            return ""

        with patch.object(release, "run", side_effect=run), patch.dict(
            "os.environ", {"TF_CLI_ARGS_init": "-backend=true", "TF_DATA_DIR": "other"}
        ):
            release.check("terraform", clean=True)

        commands = [args for args, _ in calls]
        self.assertIn(["bash", ".claude/hooks/validate-agent-files.sh"], commands)
        self.assertIn(["bash", ".agents/render.sh", "--check"], commands)
        self.assertIn(["bash", "-n", "--", "scripts/fixture.sh"], commands)
        self.assertIn(["bash", "-n", "--", "toolchain/install.sh"], commands)
        self.assertEqual(commands[-1], ["bash", "scripts/locked-check.sh", "clean", "check"])
        init = next((args, kw) for args, kw in calls if "init" in args)
        self.assertIn("-backend=false", init[0])
        self.assertIn("-lockfile=readonly", init[0])
        self.assertNotIn("TF_CLI_ARGS_init", init[1]["env"])
        self.assertNotEqual(init[1]["env"]["TF_DATA_DIR"], "other")

    def test_clean_checkout_initializes_scratch_space_before_operations_tests(self):
        self.check_fixture()
        self.target.rmdir()

        def run(args, **kwargs):
            if args[:3] == ["python3", "-B", "-m"]:
                with TemporaryDirectory(dir=self.target):
                    pass
            return ""

        with patch.object(release, "terraform_check"), patch.object(release, "run", run):
            release.check("terraform", clean=True)

    def test_clean_check_rejects_a_symbolic_link_used_as_scratch_space(self):
        self.check_fixture()
        self.target.rmdir()
        referent = self.root / "another-directory"
        referent.mkdir()
        self.target.symlink_to(referent, target_is_directory=True)

        with patch.object(release, "terraform_check"), patch.object(release, "run") as run:
            run.return_value = ""
            with self.assertRaisesRegex(release.ReleaseError, "scratch directory"):
                release.check("terraform", clean=True)
        self.assertFalse(any(call.args[0][0] == "python3" for call in run.call_args_list))

    def test_check_rejects_a_well_formed_json_object_that_is_not_a_schema(self):
        self.check_fixture()
        self.json("prompts/schemas/malformed.json", {
            "$schema": "https://json-schema.org/draft/2020-12/schema", "type": "object",
            "properties": {"nested": {"required": 42}},
        })
        messages = []

        def validate(args, **kwargs):
            if args[0] != "uv":
                return ""
            result = subprocess.run(args, cwd=self.root, env=kwargs["env"], capture_output=True,
                                    text=True, timeout=180)
            messages.append(result.stderr)
            if result.returncode:
                raise release.ReleaseError("uv failed")
            return ""

        with patch.object(release, "run", side_effect=validate) as run:
            with self.assertRaisesRegex(release.ReleaseError, "uv failed"):
                release.check("terraform", clean=False)
        self.assertRegex("\n".join(messages), r"malformed.json at /properties/nested/required")
        self.assertFalse(any("init" in call.args[0] for call in run.call_args_list))

    def test_wrong_terraform_version_fails_before_init_or_scala(self):
        self.check_fixture()
        with patch.object(release, "run", return_value='{"terraform_version":"1.16.0"}') as run:
            with self.assertRaisesRegex(release.ReleaseError, "Terraform 1.17.2"):
                release.check("terraform", clean=False)
        self.assertFalse(any("init" in call.args[0] for call in run.call_args_list))
        self.assertFalse(any("scripts/locked-check.sh" in call.args[0] for call in run.call_args_list))

    def package_fixture(self):
        for folder, prefix in [("jobs", "hadoop"), ("jobs", "entityResolution"),
                               ("jobs", "sparkAnalytics"), ("services", "services")]:
            path = self.target / folder / f"{prefix}-test.jar"
            path.parent.mkdir(parents=True, exist_ok=True)
            with ZipFile(path, "w") as jar:
                jar.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n")
                jar.writestr("example/Main.class", "fixture")
        self.write("docker/services/Dockerfile", b"FROM fixture\n")

    def commit_fixture(self, directory, value):
        directory.mkdir(exist_ok=True)
        (directory / "tracked.txt").write_text(value)
        env = {key: value for key, value in os.environ.items() if not key.startswith("GIT_")}

        def git(*args):
            return subprocess.check_output(["git", *args], cwd=directory, env=env, text=True).strip()

        git("init", "--quiet")
        git("add", "tracked.txt")
        revision = git("-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid",
                       "commit-tree", git("write-tree"), "-m", value)
        git("update-ref", "HEAD", revision)
        return revision

    def test_git_environment_cannot_attest_clean_sibling_revision(self):
        revision = self.commit_fixture(self.root, "requested checkout")
        with TemporaryDirectory() as other:
            sibling = Path(other).resolve()
            other_revision = self.commit_fixture(sibling, "wrong revision")
            self.assertNotEqual(revision, other_revision)
            with patch.dict(os.environ, {"GIT_DIR": str(sibling / ".git"),
                                         "GIT_WORK_TREE": str(sibling)}):
                self.assertEqual(release.clean_commit(), revision)
                self.write("tracked.txt", b"changed")
                with self.assertRaisesRegex(release.ReleaseError, "dirty"):
                    release.clean_commit()

    def test_git_top_level_must_match_release_script_checkout(self):
        self.commit_fixture(self.root, "parent checkout")
        with patch.object(release, "ROOT", self.target):
            with self.assertRaisesRegex(release.ReleaseError, "Git top-level"):
                release.clean_commit()

    def package_runner(self, args, **kwargs):
        if args == ["git", "rev-parse", "--show-toplevel"]:
            return str(self.root)
        if args == ["git", "status", "--porcelain", "--untracked-files=all"]:
            return ""
        if args == ["git", "rev-parse", "HEAD"]:
            return REVISION
        if args == ["git", "show", "-s", "--format=%ct", REVISION]:
            return "1730000000"
        if args[:3] == ["docker", "context", "inspect"]:
            return '[{"Name":"local","Endpoints":{"docker":{"Host":"unix:///tmp/docker.sock"}}}]'
        if args[:3] == ["docker", "buildx", "inspect"]:
            return "Driver: docker\nEndpoint: local\n"
        if args[:3] == ["docker", "buildx", "build"]:
            metadata = Path(args[args.index("--metadata-file") + 1])
            metadata.write_text(json.dumps({"containerimage.config.digest": CONFIG_DIGEST,
                                            "containerimage.digest": IMAGE_DIGEST}))
        if args[:3] == ["docker", "image", "inspect"]:
            return json.dumps([{"Id": CONFIG_DIGEST, "Os": "linux", "Architecture": "arm64",
                                "RepoDigests": [f"scholarchain-services@{IMAGE_DIGEST}"]}])
        return ""

    def test_full_package_binds_linux_arm64_tag_artifacts_and_digest_to_git_sha(self):
        self.package_fixture()
        with patch.object(release, "run", side_effect=self.package_runner) as run:
            path = release.package(jars_only=False)

        record = json.loads((path / "package.json").read_text())
        self.assertEqual(record["commit"], REVISION)
        self.assertEqual(record["image"], {"tag": f"scholarchain-services:{REVISION}",
                         "platform": "linux/arm64", "configDigest": CONFIG_DIGEST,
                         "manifestDigest": IMAGE_DIGEST})
        self.assertEqual(len(record["jars"]), 4)
        for jar in record["jars"]:
            data = (path / jar["path"]).read_bytes()
            self.assertEqual(hashlib.sha256(data).hexdigest(), jar["sha256"])
        commands = [call.args[0] for call in run.call_args_list]
        self.assertIn(["bash", "scripts/locked-check.sh", "packageJobs", "services/assembly"],
                      commands)
        docker = next(command for command in commands if command[:3] == ["docker", "buildx", "build"])
        self.assertIn("linux/arm64", docker)
        self.assertIn("--load", docker)
        self.assertEqual(docker[docker.index("--builder") + 1], "local")
        self.assertIn("SOURCE_DATE_EPOCH=1730000000", docker)

    def test_dirty_tree_is_rejected_before_build_or_any_docker_call(self):
        with patch.object(release, "run", side_effect=(str(self.root), "?? untracked")) as run:
            with self.assertRaisesRegex(release.ReleaseError, "dirty"):
                release.package(jars_only=False)
        self.assertTrue(all(call.args[0][0] == "git" for call in run.call_args_list))
        self.assertFalse((self.durable / "release").exists())

    def test_jars_only_uses_a_separate_destination_and_no_docker(self):
        self.package_fixture()
        with patch.object(release, "run", side_effect=self.package_runner) as run:
            path = release.package(jars_only=True)
        self.assertTrue(path.name.endswith("-jars-only"))
        self.assertIsNone(json.loads((path / "package.json").read_text())["image"])
        self.assertFalse(any(call.args[0][0] == "docker" for call in run.call_args_list))

    def test_wrong_image_platform_leaves_no_published_package(self):
        self.package_fixture()

        def wrong_platform(args, **kwargs):
            if args[:3] == ["docker", "image", "inspect"]:
                return json.dumps([{"Id": CONFIG_DIGEST, "Os": "linux", "Architecture": "amd64"}])
            return self.package_runner(args, **kwargs)

        with patch.object(release, "run", side_effect=wrong_platform):
            with self.assertRaisesRegex(release.ReleaseError, "Linux ARM64"):
                release.package(jars_only=False)
        self.assertFalse((self.durable / "release" / REVISION).exists())

    def test_buildx_configuration_digest_is_never_a_manifest_digest(self):
        self.package_fixture()

        def config_only(args, **kwargs):
            if args[:3] == ["docker", "buildx", "build"]:
                metadata = Path(args[args.index("--metadata-file") + 1])
                metadata.write_text(json.dumps({"containerimage.config.digest": CONFIG_DIGEST,
                                                "containerimage.digest": CONFIG_DIGEST}))
                return ""
            if args[:3] == ["docker", "image", "inspect"]:
                return json.dumps([{"Id": CONFIG_DIGEST, "Os": "linux", "Architecture": "arm64",
                                    "RepoDigests": []}])
            return self.package_runner(args, **kwargs)

        with patch.object(release, "run", side_effect=config_only):
            path = release.package(jars_only=False)
        image = json.loads((path / "package.json").read_text())["image"]
        self.assertEqual(image["configDigest"], CONFIG_DIGEST)
        self.assertIsNone(image["manifestDigest"])

    def test_buildx_unconfirmed_manifest_is_unavailable(self):
        self.package_fixture()

        def config_only(args, **kwargs):
            if args[:3] == ["docker", "image", "inspect"]:
                return json.dumps([{"Id": CONFIG_DIGEST, "Os": "linux", "Architecture": "arm64"}])
            return self.package_runner(args, **kwargs)

        with patch.object(release, "run", side_effect=config_only):
            path = release.package(jars_only=False)
        image = json.loads((path / "package.json").read_text())["image"]
        self.assertEqual(image["configDigest"], CONFIG_DIGEST)
        self.assertIsNone(image["manifestDigest"])

    def archive_fixture(self):
        root = self.target / "staging"
        self.json("target/staging/run.json", {"works": 24})
        dashboard = "scholarchain-course-pipeline"
        self.json("target/staging/pipeline.json", {"widgets": [
            {"type": "metric", "properties": {"metrics": [["AWS/EMR", "IsIdle"]]}},
        ]})

        self.write("target/staging/pipeline.png", screenshot(zlib.compress(b"\x00\xff\xff\xff")))
        specification = {"schemaVersion": 1, "commit": REVISION, "runId": "sample",
                         "outcome": "succeeded", "artifacts": [
                             {"kind": "run-manifest", "path": "run.json"},
                             {"kind": "dashboard-definition", "path": "pipeline.json",
                              "dashboard": dashboard},
                             {"kind": "dashboard-screenshot", "path": "pipeline.png",
                              "dashboard": dashboard},
                         ]}
        return root, specification, self.durable / "evidence" / REVISION / "sample"

    def test_clean_repeatedly_removes_build_outputs_without_destroying_package_or_evidence(self):
        self.package_fixture()
        source, spec, output = self.archive_fixture()
        archive = self.durable / "evidence" / REVISION / output.name
        self.assertEqual(archive, output)
        receipt = release.archive(source, spec, archive)
        with patch.object(release, "run", side_effect=self.package_runner):
            package = release.package(jars_only=True)
        for repeat in range(2):
            with self.subTest(clean=repeat):
                shutil.rmtree(self.target)
                self.assertTrue((package / "package.json").is_file())
                self.assertEqual(receipt, release.verify_archive(archive, receipt["manifestSha256"]))
                self.target.mkdir()

    @unittest.skipUnless(os.getenv("SC_RUN_RELEASE_CLEAN") == "1", "explicit queued sbt clean rehearsal")
    def test_queued_sbt_clean_preserves_verified_package_and_evidence(self):
        for name in ("project/build.properties", "scripts/locked-check.sh", "scripts/lib/locked_check.py",
                     "toolchain/env.sh", "toolchain/versions.env"):
            self.write(name, (SOURCE_ROOT / name).read_bytes())
        self.write("build.sbt", b"""
lazy val transientOutput = target.map(_ / "jobs" / "hadoop-test.jar")
lazy val recreateOutput = taskKey[Unit]("Create output in sbt's target")
lazy val verifyClean = taskKey[Unit]("Verify sbt removed the transient output")
recreateOutput := IO.touch(transientOutput.value)
verifyClean := require(!transientOutput.value.exists(), "sbt clean left transient output")
""")
        self.package_fixture()
        source, spec, archive = self.archive_fixture()
        receipt = release.archive(source, spec, archive)
        with patch.object(release, "run", side_effect=self.package_runner):
            package = release.package(jars_only=True)
        before = (package / "package.json").read_bytes()
        result = subprocess.run(["bash", "scripts/locked-check.sh", "clean", "verifyClean",
                                 "recreateOutput", "clean", "verifyClean"], cwd=self.root,
                                text=True, capture_output=True, timeout=360)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertEqual(before, (package / "package.json").read_bytes())
        self.assertEqual(receipt, release.verify_archive(archive, receipt["manifestSha256"]))

    def test_archive_copies_only_selected_files_and_verifies_manifest(self):
        source, spec, output = self.archive_fixture()
        self.write("target/staging/unselected.txt", b"not selected")
        receipt = release.archive(source, spec, output)
        self.assertEqual(receipt, release.verify_archive(output, receipt["manifestSha256"]))
        self.assertEqual(receipt["runId"], "sample")
        self.assertEqual(len(receipt["dashboards"]), 1)
        self.assertFalse((output / "unselected.txt").exists())
        (output / "run.json").write_text("{}")
        with self.assertRaisesRegex(release.ReleaseError, "binding"):
            release.verify_archive(output, receipt["manifestSha256"])

    def test_archive_requires_complete_dashboard_pair_and_refuses_state_files(self):
        source, spec, output = self.archive_fixture()
        spec["artifacts"].pop()
        with self.assertRaisesRegex(release.ReleaseError, "dashboard pair"):
            release.archive(source, spec, output)
        spec["artifacts"] = [{"kind": "release-metadata", "path": "terraform.tfstate.json"}]
        with self.assertRaisesRegex(release.ReleaseError, "unsafe artifact path"):
            release.archive(source, spec, output)
        self.assertFalse(output.exists())

    def test_archive_refuses_a_symlink_and_a_mismatched_approved_sha(self):
        source, spec, output = self.archive_fixture()
        (source / "alias.json").symlink_to(source / "run.json")
        spec["artifacts"][0]["path"] = "alias.json"
        with self.assertRaisesRegex(release.ReleaseError, "regular file"):
            release.archive(source, spec, output)
        spec["artifacts"][0]["path"] = "run.json"
        release.archive(source, spec, output)
        with self.assertRaisesRegex(release.ReleaseError, "manifest SHA-256"):
            release.verify_archive(output, "0" * 64)

    def test_verification_refuses_unlisted_archive_files(self):
        source, spec, output = self.archive_fixture()
        release.archive(source, spec, output)
        (output / "extra.json").write_text("{}")
        with self.assertRaisesRegex(release.ReleaseError, "file set"):
            release.verify_archive(output, None)

    def test_archive_refuses_truncated_dashboard_and_raw_plan_disguised_as_checksum(self):
        source, spec, output = self.archive_fixture()
        self.write("target/staging/pipeline.png", (source / "pipeline.png").read_bytes()[:-1])
        with self.assertRaisesRegex(release.ReleaseError, "PNG dashboard"):
            release.archive(source, spec, output)
        self.json("target/staging/plan.json", {"planSha256": "d" * 64, "planned_values": {}})
        spec["artifacts"] = [{"kind": "plan-checksum", "path": "plan.json"}]
        with self.assertRaisesRegex(release.ReleaseError, "plan checksum"):
            release.archive(source, spec, output)
        self.assertFalse(output.exists())

    def test_archive_refuses_crc_valid_screenshots_without_valid_scanlines(self):
        source, spec, output = self.archive_fixture()
        for malformed in (b"", b"x", zlib.compress(b""), zlib.compress(b"\x05\xff\xff\xff"),
                          zlib.compress(b"\x00\xff\xff\xff\x00")):
            with self.subTest(malformed=malformed):
                self.write("target/staging/pipeline.png", screenshot(malformed))
                with self.assertRaisesRegex(release.ReleaseError, "PNG dashboard image data"):
                    release.archive(source, spec, output)


if __name__ == "__main__":
    unittest.main()
