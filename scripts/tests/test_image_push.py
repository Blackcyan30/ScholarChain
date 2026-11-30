"""P14-T2 G2: push the packaged runtime image to ECR tagged with the release Git SHA and record its
digest. Docker, ECR and Git are stand-ins; no registry is contacted."""

import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
from types import SimpleNamespace
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "lib"))
import image_push as push
import phase12_ops as ops

ACCOUNT = "111122223333"
REVISION = "a" * 40
CONFIG = "sha256:" + "b" * 64
REPOSITORY = f"{ACCOUNT}.dkr.ecr.us-east-2.amazonaws.com/scholarchain-course-runtime"
GATE = "docs/agent-runs/phase-14/human-gate.md"
MANIFEST = json.dumps({"schemaVersion": 2, "mediaType": "application/vnd.oci.image.manifest.v1+json",
                       "config": {"mediaType": "application/vnd.oci.image.config.v1+json", "digest": CONFIG,
                                  "size": 1234},
                       "layers": []}, separators=(",", ":"))
DIGEST = "sha256:" + hashlib.sha256(MANIFEST.encode()).hexdigest()


class Registry:
    """ECR stand-in through the ops.Target surface."""

    def __init__(self, *, existing=False, manifest=MANIFEST, mutability="IMMUTABLE"):
        self.account, self.profile, self.environment = ACCOUNT, "scholarchain-project", "course"
        self.images = {REVISION: manifest} if existing else {}
        self.pushed_manifest = manifest
        self.mutability = mutability
        self.calls = []
        self.identified = False

    def identify(self):
        self.identified = True

    def aws(self, service, command, *args, json_output=True, **_):
        self.calls.append((service, command))

        def flag(name):
            return args[args.index(name) + 1]

        if command == "describe-repositories":
            assert flag("--repository-names") == "scholarchain-course-runtime"
            return {"repositories": [{"repositoryUri": REPOSITORY, "registryId": ACCOUNT,
                                      "imageTagMutability": self.mutability}]}
        if command == "get-login-password":
            assert json_output is False
            return "fixture-registry-password"
        if command == "describe-images":
            tag = flag("--image-ids").removeprefix("imageTag=")
            if tag not in self.images:
                raise ops.AwsCommandError("ImageNotFoundException")
            body = self.images[tag]
            return {"imageDetails": [{"imageDigest": "sha256:" + hashlib.sha256(body.encode()).hexdigest(),
                                      "imageTags": [tag], "imageManifestMediaType": json.loads(body)["mediaType"]}]}
        if command == "batch-get-image":
            digest = flag("--image-ids").removeprefix("imageDigest=")
            body = next(body for body in self.images.values()
                        if "sha256:" + hashlib.sha256(body.encode()).hexdigest() == digest)
            return {"images": [{"imageId": {"imageDigest": digest}, "imageManifest": body,
                                "imageManifestMediaType": json.loads(body)["mediaType"]}], "failures": []}
        raise AssertionError((service, command, args))


class Docker:
    """docker CLI stand-in: records argument vectors, environments and stdin."""

    def __init__(self, registry, *, image_id=CONFIG, arch="arm64"):
        self.registry = registry
        self.image_id, self.arch = image_id, arch
        self.calls = []

    def __call__(self, args, *, env, stdin=None, timeout=120):
        self.calls.append((args, env, stdin))
        if args[:3] == ["docker", "context", "inspect"]:
            return '[{"Name":"desktop-linux","Endpoints":{"docker":{"Host":"unix:///tmp/docker.sock"}}}]'
        if args[:3] == ["docker", "image", "inspect"]:
            return json.dumps([{"Id": self.image_id, "Os": "linux", "Architecture": self.arch}])
        if args[:2] == ["docker", "push"]:
            self.registry.images[args[2].rsplit(":", 1)[1]] = self.registry.pushed_manifest
        return ""


class ImagePushTest(unittest.TestCase):
    def setUp(self):
        temporary = TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        package = self.root / "scripts/target/release" / REVISION
        package.mkdir(parents=True)
        self.package = package / "package.json"
        self.package.write_text(json.dumps({"schemaVersion": 1, "commit": REVISION, "jars": [], "image": {
            "tag": f"scholarchain-services:{REVISION}", "platform": "linux/arm64", "configDigest": CONFIG,
            "manifestDigest": None}}))
        self.fields = {"APPROVED-COMMIT": REVISION, "APPROVED-ENVIRONMENT": "course",
                       "APPROVED-IMAGE-CONFIG-DIGEST": CONFIG, "IMAGE-PUSH-COST-ESTIMATE-USD": "0.01",
                       "BUDGET-REMAINING-USD": "24.95"}
        for target, name, kwargs in ((push.release_tools, "clean_commit", {"return_value": REVISION}),
                                     (push, "ROOT", {"new": self.root}),
                                     (ops, "git", {"side_effect": self.git})):
            mocked = patch.object(target, name, **kwargs)
            mocked.start()
            self.addCleanup(mocked.stop)

    def git(self, *args):
        assert args == ("show", f"refs/heads/main:{GATE}")
        return "\n".join(f"{key}: {value}" for key, value in self.fields.items())

    def args(self, name="image.json"):
        return SimpleNamespace(environment="course", account=ACCOUNT, profile="scholarchain-project",
                               human_gate=GATE, receipt=self.root / name)

    def push(self, registry, docker, name="image.json"):
        args = self.args(name)
        push.push_image(args, registry, docker=docker)
        return json.loads(args.receipt.read_text())

    def test_push_tags_the_git_sha_and_records_the_verified_registry_digest(self):
        registry = Registry()
        docker = Docker(registry)
        receipt = self.push(registry, docker)
        self.assertEqual(receipt, {
            "schemaVersion": 1, "operation": "image-push", "account": ACCOUNT, "region": "us-east-2",
            "environment": "course", "commit": REVISION, "repository": REPOSITORY, "tag": REVISION,
            "image": f"{REPOSITORY}@{DIGEST}", "imageDigest": DIGEST, "configDigest": CONFIG,
            "packageSha256": ops.sha256(self.package), "disposition": "CREATED", "status": "VERIFIED"})
        commands = [call[0] for call in docker.calls]
        self.assertIn(["docker", "tag", f"scholarchain-services:{REVISION}", f"{REPOSITORY}:{REVISION}"], commands)
        self.assertIn(["docker", "push", f"{REPOSITORY}:{REVISION}"], commands)
        login = next(call for call in docker.calls if call[0][:2] == ["docker", "login"])
        self.assertEqual(login[2], "fixture-registry-password")
        self.assertNotIn("fixture-registry-password", " ".join(login[0]))
        # Credentials land only in a private throwaway Docker config, never the user's.
        configs = {call[1]["DOCKER_CONFIG"] for call in docker.calls if call[0][1] in {"login", "push", "logout"}}
        self.assertEqual(len(configs), 1)
        config = Path(configs.pop())
        self.assertNotEqual(config, Path.home() / ".docker")
        self.assertFalse(config.exists())
        self.assertTrue(all(call[1]["DOCKER_HOST"] == "unix:///tmp/docker.sock" for call in docker.calls[1:]))
        self.assertTrue(registry.identified)

    def test_an_existing_immutable_tag_is_verified_read_only_without_login_or_push(self):
        registry = Registry(existing=True)
        docker = Docker(registry)
        receipt = self.push(registry, docker)
        self.assertEqual((receipt["disposition"], receipt["imageDigest"]), ("EXISTING", DIGEST))
        self.assertFalse([call for call in docker.calls if call[0][1] in {"login", "push", "tag"}])
        self.assertNotIn(("ecr", "get-login-password"), registry.calls)

    def test_a_registry_image_with_another_configuration_is_refused(self):
        other = MANIFEST.replace("b" * 64, "d" * 64)
        for existing in (True, False):
            with self.subTest(existing=existing):
                registry = Registry(existing=existing, manifest=other)
                with self.assertRaisesRegex(ops.OperationError, "configuration digest"):
                    self.push(registry, Docker(registry), name=f"bad-{existing}.json")

    def test_an_index_manifest_or_a_mutable_repository_is_refused(self):
        index = json.dumps({"schemaVersion": 2, "mediaType": "application/vnd.oci.image.index.v1+json",
                            "manifests": []})
        registry = Registry(manifest=index)
        with self.assertRaisesRegex(ops.OperationError, "single"):
            self.push(registry, Docker(registry))
        registry = Registry(mutability="MUTABLE")
        docker = Docker(registry)
        with self.assertRaisesRegex(ops.OperationError, "IMMUTABLE"):
            self.push(registry, docker, name="mutable.json")
        self.assertFalse([call for call in docker.calls if call[0][1] == "push"])

    def test_signed_digest_local_image_and_budget_gate_every_push(self):
        cases = (("fields", "APPROVED-IMAGE-CONFIG-DIGEST", "sha256:" + "e" * 64),
                 ("fields", "APPROVED-COMMIT", "f" * 40),
                 ("fields", "IMAGE-PUSH-COST-ESTIMATE-USD", "30"),
                 ("docker", "image_id", "sha256:" + "e" * 64),
                 ("docker", "arch", "amd64"))
        for where, key, value in cases:
            with self.subTest(key=key):
                saved = dict(self.fields)
                registry = Registry()
                docker = Docker(registry)
                if where == "fields":
                    self.fields[key] = value
                else:
                    setattr(docker, key, value)
                with self.assertRaises(ops.OperationError):
                    self.push(registry, docker, name=f"refused-{key}.json")
                self.assertFalse([call for call in docker.calls if call[0][1] in {"login", "push", "tag"}])
                self.assertNotIn(("ecr", "get-login-password"), registry.calls)
                self.fields = saved

    def test_shell_wrapper_is_strict_and_has_help(self):
        wrapper = push.ROOT_REAL / "scripts/push-image.sh"
        self.assertIn("set -euo pipefail", wrapper.read_text())
        subprocess.run(["bash", "-n", str(wrapper)], check=True)
        result = subprocess.run(["bash", str(wrapper), "--help"], capture_output=True, text=True, timeout=30)
        self.assertEqual(result.returncode, 0)
        self.assertIn("--receipt", result.stdout)


if __name__ == "__main__":
    unittest.main()
