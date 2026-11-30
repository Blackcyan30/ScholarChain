"""Start the signed bounded corpus fetch job once and verify what it wrote (P15-T1, gap 3).

The job is the opt-in CodeBuild project of phase15_operations.tf: it runs the dataset-engineer's
datasets/scripts/fetch-dblp-subset.sh --run with SCHOLARCHAIN_CLOUD_JOB=1 outside the VPC, so the
subset streams from the public release straight into the raw bucket and never reaches this machine.

The phase-15 human gate on main signs the commit, run ID, bound, account, profile and cost limit.
This runner refuses a dirty tree, checks the live project against the reviewed definition, uploads
the exact `git archive` of the three dataset files at that commit (create-only, SHA-256 checked),
refuses a destination that already exists, starts one build with an idempotency token, waits a
bounded time (stopping the build at the deadline) and reads back the subset checksum and the small
producer manifest. Evidence is create-only under scripts/target/corpus-fetch/<commit>/<run-id>/.
Exit 0 only for a verified subset.
"""

import argparse
import base64
import hashlib
from pathlib import Path
import re
import sys
from tempfile import TemporaryDirectory
import time

if __package__:
    from . import phase12_ops as ops, release_tools as release
else:
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    import phase12_ops as ops
    import release_tools as release


GATE = "docs/agent-runs/phase-15/human-gate.md"
BOUNDS = ("integrated-100k", "burst-250k")
SNAPSHOT = "2026-11-01"
BUNDLE_FILES = ("datasets/scripts/common.sh", "datasets/scripts/fetch-dblp-subset.sh",
                "datasets/scripts/dblp_subset.py")
BUILD_MINUTES, QUEUED_MINUTES = 75, 15
# Worst case: a full 75-minute build priced at the Linux small rate ($0.005 per minute, above the
# ARM small rate). Builds inside the CodeBuild monthly free tier cost $0.
WORST_CASE_USD = "0.38"
MAX_WAIT_SECONDS = (BUILD_MINUTES + QUEUED_MINUTES) * 60 + 600
POLL_SECONDS = 20
MANIFEST_LIMIT = 64 * 1024
TERMINAL = {"SUCCEEDED", "FAILED", "FAULT", "TIMED_OUT", "STOPPED"}
IMAGE = "aws/codebuild/amazonlinux-aarch64-standard:3.0"
# SHA-256 of the reviewed buildspec heredoc in phase15_operations.tf; a test and the Terraform test
# both pin the same value, so the live project can only run the reviewed commands.
BUILDSPEC_SHA256 = "66ca0b995db35fc1c1c45ddb1f9e9243d21b2329589c593004d858734a99f1a1"


def monotonic():
    return time.monotonic()


def pause(seconds):
    time.sleep(seconds)


def names(account, environment, commit, bound):
    prefix = f"scholarchain-{environment}"
    base = f"dblp-subset/snapshot_date={SNAPSHOT}/{bound}/dblp-{SNAPSHOT}.{bound}"
    return {"project": f"{prefix}-corpus-fetch", "raw": f"{prefix}-{account}-{ops.REGION}-raw",
            "artifact": f"{prefix}-{account}-{ops.REGION}-artifact",
            "bundleKey": f"corpus-fetch/{commit}/dataset-scripts.tar",
            "xmlKey": f"{base}.xml", "manifestKey": f"{base}.manifest.json"}


def approve(args, commit):
    main = ops.git("rev-parse", "refs/heads/main^{commit}")
    ops.require(re.fullmatch(ops.HEX_COMMIT, main), "local main has no full Git commit SHA")
    ops.git("merge-base", "--is-ancestor", commit, main)
    fields = ops.gate_fields(GATE, "APPROVED-CORPUS-FETCH-COMMIT", "APPROVED-CORPUS-FETCH-RUN-ID",
                             "APPROVED-CORPUS-FETCH-BOUND", "APPROVED-CORPUS-FETCH-ACCOUNT",
                             "APPROVED-CORPUS-FETCH-PROFILE", "CORPUS-FETCH-COST-LIMIT-USD", "BUDGET-REMAINING-USD",
                             gate_commit=main)
    expected = {"APPROVED-CORPUS-FETCH-COMMIT": commit, "APPROVED-CORPUS-FETCH-RUN-ID": args.run_id,
                "APPROVED-CORPUS-FETCH-BOUND": args.bound, "APPROVED-CORPUS-FETCH-ACCOUNT": args.account,
                "APPROVED-CORPUS-FETCH-PROFILE": args.profile}
    for name, value in expected.items():
        ops.require(fields[name] == value, f"human gate {name} mismatch")
    limit, balance = ops.usd(fields["CORPUS-FETCH-COST-LIMIT-USD"]), ops.usd(fields["BUDGET-REMAINING-USD"])
    ops.require(ops.usd(WORST_CASE_USD) <= limit <= balance,
                f"the signed fetch limit must cover the ${WORST_CASE_USD} worst case and fit the remaining budget")
    return {"gateCommit": main, "costLimitUsd": str(limit), "budgetRemainingUsd": str(balance)}


def check_project(target, where, commit, bound):
    response = target.aws("codebuild", "batch-get-projects", "--names", where["project"])
    projects = response.get("projects")
    ops.require(isinstance(projects, list) and len(projects) == 1, "the corpus fetch project is not deployed")
    project = projects[0]
    environment = project.get("environment") or {}
    listed = environment.get("environmentVariables") or []
    ops.require(isinstance(listed, list) and all(isinstance(item, dict) and item.get("type") == "PLAINTEXT"
                                                 for item in listed),
                "the live corpus fetch project has a variable that is not a reviewed plain value")
    variables = {item.get("name"): item.get("value") for item in listed}
    ops.require(len(variables) == len(listed), "the live corpus fetch project repeats a variable")
    source = project.get("source") or {}
    buildspec = source.get("buildspec")
    ops.require(isinstance(buildspec, str)
                and hashlib.sha256(buildspec.encode("utf-8")).hexdigest() == BUILDSPEC_SHA256
                and project.get("serviceRole") == f"arn:aws:iam::{target.account}:role/{where['project']}"
                and environment.get("image") == IMAGE and environment.get("imagePullCredentialsType") == "CODEBUILD",
                "the live corpus fetch project runs another buildspec, role or image than the reviewed one")
    allowed = (variables.pop("SCHOLARCHAIN_ALLOWED_BOUNDS", "") or "").split(" ")
    ops.require(project.get("name") == where["project"] and project.get("timeoutInMinutes") == BUILD_MINUTES
                and project.get("queuedTimeoutInMinutes") == QUEUED_MINUTES
                and project.get("concurrentBuildLimit") == 1 and not project.get("vpcConfig")
                and source.get("type") == "NO_SOURCE"
                and environment.get("type") == "ARM_CONTAINER"
                and environment.get("computeType") == "BUILD_GENERAL1_SMALL"
                and environment.get("privilegedMode") is False
                and variables == {"SCHOLARCHAIN_CLOUD_JOB": "1", "RAW_BUCKET": where["raw"],
                                  "SCHOLARCHAIN_BUNDLE_BUCKET": where["artifact"],
                                  "SCHOLARCHAIN_BUNDLE_KEY": where["bundleKey"], "SCHOLARCHAIN_REVISION": commit}
                and bound in allowed and set(allowed) <= set(BOUNDS),
                "the live corpus fetch project differs from the reviewed bounded definition")


def absent(target, bucket, key):
    try:
        target.aws("s3api", "head-object", "--bucket", bucket, "--key", key)
    except ops.AwsCommandError as error:
        if error.code in {"404", "NotFound", "NoSuchKey"}:
            return True
        raise
    return False


def write_bundle(commit, path):
    """The exact committed bytes of the three dataset files, never the working copy."""
    ops.command(["git", "archive", "--format=tar", "-o", str(path), commit, "--", *BUNDLE_FILES], timeout=60)


def full_object(target, bucket, key):
    head = target.aws("s3api", "head-object", "--bucket", bucket, "--key", key, "--checksum-mode", "ENABLED")
    ops.require(head.get("ChecksumType") == "FULL_OBJECT"
                and release.matches(r"[A-Za-z0-9+/]{43}=", head.get("ChecksumSHA256"))
                and type(head.get("ContentLength")) is int, f"s3://{bucket}/{key} has no full-object SHA-256")
    return head


def stage_bundle(target, where, commit, scratch):
    path = scratch / "dataset-scripts.tar"
    write_bundle(commit, path)
    data = release.limited_bytes(path, 4 * 1024 * 1024)
    digest = hashlib.sha256(data).hexdigest()
    encoded = base64.b64encode(bytes.fromhex(digest)).decode("ascii")
    if absent(target, where["artifact"], where["bundleKey"]):
        target.aws("s3api", "put-object", "--bucket", where["artifact"], "--key", where["bundleKey"], "--body", str(path),
                   "--checksum-algorithm", "SHA256", "--checksum-sha256", encoded, "--if-none-match", "*", timeout=60)
    head = full_object(target, where["artifact"], where["bundleKey"])
    ops.require(head["ChecksumSHA256"] == encoded and head["ContentLength"] == len(data),
                "the staged bundle differs from this commit's dataset scripts")
    return digest


def wait_build(target, build_id, deadline):
    while True:
        builds = target.aws("codebuild", "batch-get-builds", "--ids", build_id).get("builds") or []
        ops.require(len(builds) == 1 and builds[0].get("id") == build_id, "CodeBuild did not describe the build")
        build = builds[0]
        if build.get("buildComplete") is True and build.get("buildStatus") in TERMINAL:
            return build, False
        if monotonic() + POLL_SECONDS > deadline:
            target.aws("codebuild", "stop-build", "--id", build_id)
            return build, True
        pause(POLL_SECONDS)


def verify_subset(target, where, output, scratch):
    xml = full_object(target, where["raw"], where["xmlKey"])
    head = full_object(target, where["raw"], where["manifestKey"])
    ops.require(head["ContentLength"] <= MANIFEST_LIMIT, "the producer manifest exceeds 64 KiB")
    local = scratch / "producer-manifest.json"
    target.aws("s3api", "get-object", "--bucket", where["raw"], "--key", where["manifestKey"], str(local))
    data = release.limited_bytes(local, MANIFEST_LIMIT)
    ops.require(base64.b64encode(hashlib.sha256(data).digest()).decode() == head["ChecksumSHA256"],
                "the downloaded producer manifest differs from its S3 checksum")
    producer = release.json_object(data, "producer manifest")
    digest = producer.get("sha256")
    ops.require(isinstance(digest, str) and re.fullmatch(ops.HEX_SHA, digest)
                and base64.b64encode(bytes.fromhex(digest)).decode() == xml["ChecksumSHA256"]
                and producer.get("bytes") == xml["ContentLength"] and producer.get("s3_key") == where["xmlKey"]
                and type(producer.get("works")) is int and producer["works"] > 0,
                "the producer manifest does not describe the stored subset")
    with (output / "producer-manifest.json").open("xb") as copy:
        copy.write(data)
    return {"s3Key": where["xmlKey"], "bytes": xml["ContentLength"], "sha256": digest,
            "checksumSha256": xml["ChecksumSHA256"], "works": producer["works"],
            "records": producer.get("records"), "manifestKey": where["manifestKey"],
            "manifestSha256": hashlib.sha256(data).hexdigest()}


def run(args):
    commit = ops.clean_commit()
    ops.require(args.bound in BOUNDS and re.fullmatch(ops.RUN_ID, args.run_id), "invalid bound or run ID")
    ops.require(0 < args.wait_seconds <= MAX_WAIT_SECONDS, f"--wait-seconds must be 1 to {MAX_WAIT_SECONDS}")
    approval = approve(args, commit)
    target = ops.Target(argparse.Namespace(account=args.account, profile=args.profile, environment="course"))
    target.env.update(AWS_IGNORE_CONFIGURED_ENDPOINT_URLS="true", AWS_CLI_AUTO_PROMPT="off")
    where = names(args.account, "course", commit, args.bound)
    output = release.path_below_target(release.ROOT / "scripts/target/corpus-fetch" / commit / args.run_id,
                                       durable=True)
    output.mkdir(mode=0o700, parents=True, exist_ok=False)
    record = {"schemaVersion": 1, "account": args.account, "region": ops.REGION, "environment": "course",
              "commit": commit, "runId": args.run_id, "bound": args.bound, "approval": approval, **where}
    status = "REFUSED"
    try:
        target.identify()
        check_project(target, where, commit, args.bound)
        for key in (where["xmlKey"], where["manifestKey"]):
            ops.require(absent(target, where["raw"], key), f"s3://{where['raw']}/{key} already exists (create-only)")
        with TemporaryDirectory(prefix="scholarchain-corpus-fetch-") as temporary:
            scratch = Path(temporary).resolve()
            record["bundleSha256"] = stage_bundle(target, where, commit, scratch)
            ops.write_receipt(output / "intent.json", record)
            status = "START_UNKNOWN"
            ops.step(f"start corpus fetch run={args.run_id} bound={args.bound} project={where['project']}")
            started = target.aws(
                "codebuild", "start-build", "--project-name", where["project"], "--idempotency-token", args.run_id,
                "--environment-variables-override",
                f"name=SCHOLARCHAIN_FETCH_BOUND,value={args.bound},type=PLAINTEXT",
                f"name=SCHOLARCHAIN_BUNDLE_SHA256,value={record['bundleSha256']},type=PLAINTEXT",
                f"name=SCHOLARCHAIN_RUN_ID,value={args.run_id},type=PLAINTEXT",
            )
            build_id = (started.get("build") or {}).get("id")
            ops.require(isinstance(build_id, str) and build_id.startswith(where["project"] + ":"),
                        "CodeBuild did not return the started build")
            record["buildId"], status = build_id, "RUNNING"
            build, overdue = wait_build(target, build_id, monotonic() + args.wait_seconds)
            record["build"] = {key: build.get(key) for key in ("buildStatus", "startTime", "endTime", "logs")}
            if overdue:
                status = "STOPPED_AT_DEADLINE"
            elif build.get("buildStatus") != "SUCCEEDED":
                status = "BUILD_FAILED"
            else:
                status = "UNVERIFIED"
                record["subset"] = verify_subset(target, where, output, scratch)
                status = "VERIFIED"
    finally:
        record["status"] = status
        ops.write_receipt(output / "result.json", record)
        ops.step(f"corpus fetch {status} evidence {output.relative_to(release.ROOT)}")
    ops.require(status == "VERIFIED", f"corpus fetch did not verify ({status})")


def main(argv=None):
    parser = argparse.ArgumentParser(prog="scripts/run-corpus-fetch.sh", allow_abbrev=False,
                                     description="Start the signed bounded corpus fetch job once and verify it.")
    parser.add_argument("--account", required=True)
    parser.add_argument("--profile", required=True)
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--bound", required=True, choices=BOUNDS)
    parser.add_argument("--wait-seconds", type=int, default=MAX_WAIT_SECONDS)
    args = parser.parse_args(argv)
    try:
        run(args)
    except (ops.OperationError, release.ReleaseError) as error:
        print(f"==> corpus fetch failed: {error}", file=sys.stderr)
        return 1
    except FileExistsError:
        print("==> corpus fetch failed: existing evidence for this run, reconcile without restarting", file=sys.stderr)
        return 1
    except (OSError, ValueError, KeyError, TypeError):
        print("==> corpus fetch failed: invalid local input, response or evidence path", file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        print("==> corpus fetch interrupted: reconcile the build before any further action", file=sys.stderr)
        return 130
    return 0


if __name__ == "__main__":
    sys.exit(main())
