"""Push the packaged runtime image to the course ECR repository, tagged with the release Git SHA.

Run `bash scripts/package.sh` first (it builds and loads `scholarchain-services:<SHA>`). The human
gate on local main signs the image configuration digest from `package.json` and the push cost. The
push logs in with a throwaway Docker config, pushes `<repository>:<SHA>` to the IMMUTABLE repository,
then reads the registry manifest back: its SHA-256 is the image digest and its configuration digest
must equal the signed one. The receipt carries the digest for `plan.sh --image-digest` and for
`deploy.sh`'s `verify_ecr`. An existing tag is verified read-only and never pushed again.
"""

import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory

if __package__:
    from . import phase12_ops as ops, release_tools
else:
    import phase12_ops as ops
    import release_tools


ROOT = release_tools.ROOT
ROOT_REAL = release_tools.ROOT
REPOSITORY_NAME = "scholarchain-{environment}-runtime"
SINGLE_MANIFESTS = frozenset({"application/vnd.oci.image.manifest.v1+json",
                              "application/vnd.docker.distribution.manifest.v2+json"})
PUSH_TIMEOUT = 1200


def run_docker(args, *, env, stdin=None, timeout=120):
    """Run the docker CLI without a shell; captured output (which can echo registry text) is dropped."""
    try:
        result = subprocess.run(args, cwd=ROOT, env=env, input=stdin, text=True, capture_output=True,
                                timeout=timeout, check=False)
    except subprocess.TimeoutExpired:
        raise ops.OperationError(f"{' '.join(args[:2])} timed out after {timeout}s") from None
    except OSError:
        raise ops.OperationError("could not start docker") from None
    ops.require(result.returncode == 0, f"{' '.join(args[:2])} failed with exit {result.returncode}")
    return result.stdout.strip()


def packaged_image(revision):
    path = ROOT / "scripts/target/release" / revision / "package.json"
    document = release_tools.json_object(release_tools.limited_bytes(path), "release package")
    image = document.get("image")
    ops.require(document.get("commit") == revision and isinstance(image, dict)
                and image.get("tag") == f"scholarchain-services:{revision}"
                and image.get("platform") == release_tools.DOCKER_PLATFORM
                and release_tools.matches(release_tools.IMAGE_DIGEST, image.get("configDigest")),
                "run bash scripts/package.sh at this commit first: no verified Linux ARM64 image package")
    return path, image


def docker_endpoint(docker, env):
    try:
        current = json.loads(docker(["docker", "context", "inspect"], env=env))[0]
        endpoint = current["Endpoints"]["docker"]["Host"]
    except (ValueError, TypeError, KeyError, IndexError):
        raise ops.OperationError("could not identify the local Docker context") from None
    ops.require(isinstance(endpoint, str) and endpoint.startswith("unix:///"), "push needs the local Docker daemon")
    return endpoint


def verify_local(docker, env, image):
    try:
        local = json.loads(docker(["docker", "image", "inspect", image["tag"]], env=env))[0]
        same = (local["Id"] == image["configDigest"] and local["Os"] == "linux" and local["Architecture"] == "arm64")
    except (ValueError, TypeError, KeyError, IndexError):
        raise ops.OperationError("could not inspect the packaged local image") from None
    ops.require(same, "the local image differs from the packaged Linux ARM64 configuration digest")


def repository(target):
    name = REPOSITORY_NAME.format(environment=target.environment)
    reply = target.aws("ecr", "describe-repositories", "--repository-names", name)
    repositories = reply.get("repositories") if isinstance(reply, dict) else None
    expected = f"{target.account}.dkr.ecr.{ops.REGION}.amazonaws.com/{name}"
    ops.require(isinstance(repositories, list) and len(repositories) == 1
                and repositories[0].get("repositoryUri") == expected
                and repositories[0].get("registryId") == target.account,
                "ECR repository is outside the approved account and region")
    ops.require(repositories[0].get("imageTagMutability") == "IMMUTABLE",
                "the course repository must keep IMMUTABLE tags so the Git SHA tag names one image")
    return name, expected


def registry_digest(target, name, revision, config):
    """Read the tag back: returns the manifest digest, or None when the tag does not exist."""
    try:
        reply = target.aws("ecr", "describe-images", "--repository-name", name, "--image-ids",
                           f"imageTag={revision}")
    except ops.AwsCommandError as error:
        if error.code == "ImageNotFoundException":
            return None
        raise
    details = reply.get("imageDetails") if isinstance(reply, dict) else None
    ops.require(isinstance(details, list) and len(details) == 1
                and release_tools.matches(release_tools.IMAGE_DIGEST, details[0].get("imageDigest")),
                "ECR did not return one image for the Git SHA tag")
    digest = details[0]["imageDigest"]
    images = target.aws("ecr", "batch-get-image", "--repository-name", name, "--image-ids",
                        f"imageDigest={digest}", "--accepted-media-types", *sorted(SINGLE_MANIFESTS))
    found = images.get("images") if isinstance(images, dict) else None
    ops.require(isinstance(found, list) and len(found) == 1 and isinstance(found[0].get("imageManifest"), str),
                "ECR did not return the tagged image manifest")
    body = found[0]["imageManifest"]
    ops.require("sha256:" + hashlib.sha256(body.encode("utf-8")).hexdigest() == digest,
                "the ECR manifest does not hash to its reported digest")
    try:
        manifest = json.loads(body)
        media, actual = manifest.get("mediaType"), manifest["config"]["digest"]
    except (ValueError, TypeError, KeyError, AttributeError):
        raise ops.OperationError("the ECR image is not a single-platform image manifest") from None
    ops.require(media in SINGLE_MANIFESTS, "the ECR image is not a single-platform image manifest")
    ops.require(actual == config, "the ECR image configuration digest differs from the signed package")
    return digest


def push_image(args, target, *, docker=run_docker):
    revision = release_tools.clean_commit()
    package, image = packaged_image(revision)
    fields = ops.gate_fields(args.human_gate, "APPROVED-COMMIT", "APPROVED-ENVIRONMENT",
                             "APPROVED-IMAGE-CONFIG-DIGEST", "IMAGE-PUSH-COST-ESTIMATE-USD", "BUDGET-REMAINING-USD")
    ops.require(fields["APPROVED-COMMIT"] == revision and fields["APPROVED-ENVIRONMENT"] == target.environment,
                "human gate does not approve this release commit and environment")
    ops.require(fields["APPROVED-IMAGE-CONFIG-DIGEST"] == image["configDigest"],
                "human gate image configuration digest differs from the package")
    cost, balance = ops.usd(fields["IMAGE-PUSH-COST-ESTIMATE-USD"]), ops.usd(fields["BUDGET-REMAINING-USD"])
    ops.require(0 < cost <= balance, "image push estimate must be positive and fit the remaining budget")
    output = ops.new_receipt(args.receipt)
    base_env = {key: value for key, value in os.environ.items() if not key.startswith("DOCKER_")}
    endpoint = docker_endpoint(docker, base_env)
    verify_local(docker, {**base_env, "DOCKER_HOST": endpoint}, image)
    target.identify()
    name, uri = repository(target)
    remote = f"{uri}:{revision}"
    digest = registry_digest(target, name, revision, image["configDigest"])
    disposition = "EXISTING"
    if digest is None:
        disposition = "CREATED"
        password = target.aws("ecr", "get-login-password", json_output=False)
        with TemporaryDirectory(prefix="scholarchain-docker-") as config:
            env = {**base_env, "DOCKER_HOST": endpoint, "DOCKER_CONFIG": config}
            registry = uri.split("/", 1)[0]
            try:
                docker(["docker", "login", "--username", "AWS", "--password-stdin", registry], env=env,
                       stdin=password)
                del password
                docker(["docker", "tag", image["tag"], remote], env=env)
                ops.step(f"push {remote}")
                docker(["docker", "push", remote], env=env, timeout=PUSH_TIMEOUT)
            finally:
                try:
                    docker(["docker", "logout", registry], env=env)
                except ops.OperationError:
                    pass
        digest = registry_digest(target, name, revision, image["configDigest"])
        ops.require(digest is not None, "the pushed Git SHA tag is not visible in ECR")
    record = {"schemaVersion": 1, "operation": "image-push", "account": target.account, "region": ops.REGION,
              "environment": target.environment, "commit": revision, "repository": uri, "tag": revision,
              "image": f"{uri}@{digest}", "imageDigest": digest, "configDigest": image["configDigest"],
              "packageSha256": ops.sha256(package), "disposition": disposition, "status": "VERIFIED"}
    ops.write_receipt(output, record)
    ops.step(f"image digest {digest} (use plan.sh --runtime-revision {revision} --image-digest {digest})")
    return record


def parser():
    result = argparse.ArgumentParser(prog="bash scripts/push-image.sh", description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    result.add_argument("--environment", choices=("course",), required=True)
    result.add_argument("--account", required=True)
    result.add_argument("--profile", required=True)
    result.add_argument("--human-gate", required=True, help="phase human-gate.md on local main")
    result.add_argument("--receipt", type=Path, required=True, help="new image receipt path")
    return result


def main(argv=None):
    args = parser().parse_args(argv)
    try:
        push_image(args, ops.Target(args))
    except (ops.OperationError, release_tools.ReleaseError) as error:
        print(f"==> image push failed: {error}", file=sys.stderr)
        return 1
    except (OSError, KeyError, TypeError, ValueError):
        print("==> image push failed: invalid or unavailable response or artifact", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
