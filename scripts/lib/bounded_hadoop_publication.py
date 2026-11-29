"""Publish or independently verify the four-stage DBLP sample outputs.

On the EMR primary, keep this file and phase12_ops.py adjacent under scripts/lib.
After the driver completes with --result-file, invoke:

    python3 -B scripts/lib/bounded_hadoop_publication.py publish \
      --bucket "$curated_bucket" --expected-bucket-owner "$account" \
      --run-id "$run_id" --snapshot-label "$snapshot_label" --code-version "$commit" \
      --result-file "$driver_result"

The driver output base must be hdfs:///tmp/scholarchain/<run-id>/hadoop. The
publisher uses that cluster's default HDFS and the primary's AWS credentials.
Use a recent AWS CLI v2 with PutObject --if-none-match and --checksum-sha256.
Grant GetObject and conditional PutObject under the exact writable course work
prefix, plus prefix-limited ListBucket. Protect published keys from deletes and
unconditional writes. The last key is pipeline-work/<run-id>/hadoop/_PUBLICATION_SUCCESS.

An independent reader invokes verify with the same common arguments and no
--result-file, using read-only credentials. Both commands emit one JSON object
on stdout and return nonzero for any failed check. The verify result contains
manifestS3Uri, j09S3Uri, j09ManifestSha256, inputInventoryS3Uri and
inputInventorySha256 for the Spark bridge. This inventory has no Phase 5 decisions.
"""

import argparse
import base64
from dataclasses import dataclass
import gzip
import json
import os
from pathlib import Path
import re
import shutil
import sys
from tempfile import TemporaryDirectory
from urllib.parse import urlsplit

from phase12_ops import HEX_COMMIT, HEX_SHA, REGION, RUN_ID, OperationError
from phase12_ops import command, parse_json, require, sha256


SAMPLE_SHA = "60070d172bf81e6afc44d8d1678e8a2ccb330a1713764cac1c21dca37c06a30f"
JOBS = (
    "J01-dblp-extract", "J07-publication-team", "J08-coauthor-pair-expansion",
    "J09-graph-candidate-export",
)
STAGE_PARTITIONS = (
    {"works", "mentions", "details", "rejects"}, {"authorship", "teams", "rejects"},
    {"pairs", "oversize-teams", "rejects"},
    {"works", "mentions", "authorship", "teams", "pairs", "topics", "institutions",
     "metadata", "affiliations", "decisions", "rejects"},
)
STAGE_COUNTERS = (
    {"INPUT_RECORDS": 25, "ACCEPTED_RECORDS": 24, "REJECTED_RECORDS": 1,
     "WORKS_WRITTEN": 24, "MENTIONS_WRITTEN": 59, "DETAILS_WRITTEN": 24, "REJECTS_WRITTEN": 1},
    {"INPUT_RECORDS": 24, "ACCEPTED_RECORDS": 24, "REJECTED_RECORDS": 0,
     "AUTHORSHIP_WRITTEN": 59, "TEAMS_WRITTEN": 15},
    {"INPUT_RECORDS": 15, "ACCEPTED_RECORDS": 15, "REJECTED_RECORDS": 0, "EMITTED_PAIRS": 107},
    {"INPUT_RECORDS": 264, "ACCEPTED_RECORDS": 264, "REJECTED_RECORDS": 0, "REJECTS_WRITTEN": 0},
)
J09_TYPES = {
    "works": ("WorkRecord", 1, 24), "mentions": ("AuthorMention", 1, 59),
    "authorship": ("AuthorshipRecord", 1, 59), "teams": ("PublicationTeam", 2, 15),
    "pairs": ("CoauthorPairCandidate", 3, 107),
}
RESULT = "_driver-result.json"
RECEIPT = "_bounded-hadoop-receipt.json"
MANIFEST = "_run-manifest.json"
COUNTERS = "_counters.json"
SUCCESS = "_SUCCESS"
BRIDGE = "j09/_input-inventory.json"
INDEX = "_publication-index.json"
SEAL = "_PUBLICATION_SUCCESS"
STAGE_METADATA = {MANIFEST, COUNTERS, SUCCESS}
# The sample keeps its original bounds. A larger input takes the signed handoff bounds,
# which Spark's staging reader shares (2 GiB and 8192 objects). One S3 listing page holds
# at most 1000 keys, so the publisher's own object count stays within a single page.
SAMPLE_MAX_OBJECTS = 256
SAMPLE_MAX_BYTES = 64 * 1024 * 1024
HANDOFF_MAX_OBJECTS = 8192
HANDOFF_MAX_BYTES = 2 * 1024 * 1024 * 1024
LISTING_MAX_OBJECTS = 1000
METADATA_BYTES = 1024 * 1024
ROW_BYTES = 64 * 1024
PART = re.compile(r"([a-z-]+)/part-[mr]-[0-9]+[.]gz")


def matches(pattern, value):
    return isinstance(value, str) and re.fullmatch(pattern, value) is not None


def json_bytes(value):
    return (json.dumps(value, sort_keys=True, separators=(",", ":")) + "\n").encode()


def read_json(content, label, *, fields=None):
    def unique(pairs):
        result = dict(pairs)
        require(len(result) == len(pairs), f"duplicate field in {label}")
        return result

    def invalid_constant(_):
        raise OperationError(f"invalid number in {label}")

    try:
        value = json.loads(content, object_pairs_hook=unique, parse_constant=invalid_constant)
    except (ValueError, RecursionError):
        raise OperationError(f"invalid JSON in {label}") from None
    require(isinstance(value, dict) and (fields is None or value.keys() == fields),
            f"unexpected object shape in {label}")
    return value


@dataclass(frozen=True)
class Scope:
    bucket: str
    owner: str
    run_id: str
    label: str
    revision: str
    source_sha: str = SAMPLE_SHA
    max_objects: int = HANDOFF_MAX_OBJECTS
    max_bytes: int = HANDOFF_MAX_BYTES
    min_works: int = 0

    def __post_init__(self):
        require(matches(r"[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]", self.bucket),
                "invalid output bucket")
        require(matches(r"[0-9]{12}", self.owner), "invalid expected bucket owner")
        require(matches(RUN_ID, self.run_id), "invalid bounded run ID")
        require(matches(r"[A-Za-z0-9][A-Za-z0-9._-]{0,79}", self.label),
                "invalid snapshot label")
        require(matches(HEX_COMMIT, self.revision), "expected a full Git commit SHA")
        require(matches(HEX_SHA, self.source_sha), "invalid source SHA-256")
        require(all(type(value) is int for value in (self.max_objects, self.max_bytes, self.min_works))
                and 1 <= self.max_objects <= HANDOFF_MAX_OBJECTS
                and 1 <= self.max_bytes <= HANDOFF_MAX_BYTES and 0 <= self.min_works <= 10**12,
                "invalid signed handoff bounds")

    @property
    def sample(self):
        return self.source_sha == SAMPLE_SHA

    @property
    def object_limit(self):
        return min(self.max_objects, SAMPLE_MAX_OBJECTS if self.sample else LISTING_MAX_OBJECTS)

    @property
    def byte_limit(self):
        return min(self.max_bytes, SAMPLE_MAX_BYTES) if self.sample else self.max_bytes

    @property
    def prefix(self):
        return f"pipeline-work/{self.run_id}/hadoop/"

    @property
    def snapshot(self):
        return f"snapshot:dblp:{self.label}"

    def uri(self, name=""):
        return f"s3://{self.bucket}/{self.prefix}{name}"


class S3:
    def __init__(self, scope):
        self.scope = scope

    def call(self, action, *args):
        result = command([
            "aws", "--region", REGION, "--cli-connect-timeout", "5",
            "--cli-read-timeout", "15", "--no-cli-pager", "--output", "json",
            "s3api", action, "--bucket", self.scope.bucket,
            "--expected-bucket-owner", self.scope.owner, *args,
        ], env={
            **os.environ, "AWS_MAX_ATTEMPTS": "1", "AWS_IGNORE_CONFIGURED_ENDPOINT_URLS": "true",
        })
        return parse_json(result, f"S3 {action}")

    def keys(self):
        data = self.call(
            "list-objects-v2", "--prefix", self.scope.prefix, "--no-paginate",
        )
        require(data.get("IsTruncated") is False, "truncated Hadoop publication key listing")
        keys = [row.get("Key") for row in data.get("Contents", [])]
        require(len(keys) == len(set(keys)) == data.get("KeyCount") and len(keys) <= self.scope.object_limit
                and all(key and key.startswith(self.scope.prefix) for key in keys),
                "invalid bounded Hadoop publication key listing")
        return {key[len(self.scope.prefix):] for key in keys}

    def download(self, name, target, limit):
        key = self.scope.prefix + name
        head = self.call("head-object", "--key", key)
        size, etag = head.get("ContentLength"), head.get("ETag")
        require(type(size) is int and 0 <= size <= limit, f"oversized S3 artifact {name}")
        require(matches(r'"[a-f0-9]{32}(-[0-9]+)?"', etag), f"invalid S3 ETag for {name}")
        self.call("get-object", "--key", key, "--if-match", etag, str(target))
        require(target.stat().st_size == size, f"size changed reading S3 artifact {name}")

    def check(self, name, local, scratch):
        target = scratch / "readback"
        target.unlink(missing_ok=True)
        self.download(name, target, local.stat().st_size)
        require(sha256(target) == sha256(local), f"S3 SHA-256 mismatch for {name}")

    def put(self, name, local, scratch):
        checksum = base64.b64encode(bytes.fromhex(sha256(local))).decode()
        try:
            result = self.call(
                "put-object", "--key", self.scope.prefix + name, "--body", str(local),
                "--if-none-match", "*", "--server-side-encryption", "AES256",
                "--checksum-sha256", checksum,
            )
        except OperationError as failure:
            # A concurrent create or lost response is safe only if the exact bytes exist.
            try:
                self.check(name, local, scratch)
            except OperationError as readback_failure:
                raise OperationError(f"{failure}; {readback_failure}") from None
        else:
            require(result.get("ChecksumSHA256") == checksum,
                    f"S3 did not confirm the SHA-256 for {name}")
            self.check(name, local, scratch)


def hdfs_download(source, target, limit):
    # Resolve the receipt path against the EMR primary's configured HDFS.
    local_source = f"hdfs://{urlsplit(source).path}"
    size = command(["hadoop", "fs", "-stat", "%b", local_source])
    require(matches(r"[0-9]{1,12}", size) and int(size) <= limit,
            f"oversized Hadoop artifact {target.name}")
    command(["hadoop", "fs", "-get", local_source, str(target)])
    require(target.stat().st_size == int(size), f"size changed reading Hadoop {target.name}")


def driver_stages(result_file, scope):
    result = read_json(result_file.read_bytes(), RESULT, fields={
        "version", "sourceSha256", "codeVersion", "j09ManifestSha256", "stages",
    })
    require(type(result["version"]) is int and result["version"] == 1
            and result["sourceSha256"] == scope.source_sha and result["codeVersion"] == scope.revision,
            "driver result differs from approved sample or code revision")
    stages = result["stages"]
    require(isinstance(stages, list) and len(stages) == len(JOBS), "expected four Hadoop stages")
    ids = []
    for number, (stage, job) in enumerate(zip(stages, JOBS)):
        require(isinstance(stage, dict) and stage.keys() == {
            "jobName", "path", "runId", "inputRunIds", "manifestSha256", "receiptSha256",
        }, "invalid Hadoop driver stage fields")
        run = stage["runId"]
        require(matches(r"run:[0-9a-f]{32}", run) and run not in ids,
                "invalid or repeated Hadoop stage run ID")
        parents = ([], ids[:1], ids[1:2], ids[:3])[number]
        require(stage["jobName"] == job and stage["inputRunIds"] == parents,
                f"unexpected Hadoop stage order or lineage for {job}")
        require(all(matches(HEX_SHA, stage[field]) for field in ("manifestSha256", "receiptSha256")),
                f"invalid SHA-256 in driver stage {job}")
        suffix = f"snapshot=dblp.{scope.label}/run_id={run[4:]}/{job}"
        path = f"/tmp/scholarchain/{scope.run_id}/hadoop/{suffix}"
        require(matches(r"hdfs://(?:[a-zA-Z0-9.-]+(?::[0-9]{1,5})?)?" + re.escape(path),
                        stage["path"]), f"unexpected Hadoop stage path for {job}")
        ids.append(run)
    require(result["j09ManifestSha256"] == stages[-1]["manifestSha256"],
            "J09 manifest SHA-256 differs from the driver result")
    require(len({urlsplit(stage["path"]).netloc for stage in stages}) == 1,
            "driver stages do not share an HDFS namespace")
    return stages


def stage_inventory(receipt_file, stage, stage_number, scope):
    receipt = read_json(receipt_file.read_bytes(), RECEIPT, fields={"version", "stage", "artifacts"})
    expected_stage = "/".join(stage["path"].split("/")[-3:])
    require(type(receipt["version"]) is int and receipt["version"] == 1
            and receipt["stage"] == expected_stage, "stage receipt belongs to a different stage")
    artifacts = receipt["artifacts"]
    require(isinstance(artifacts, dict) and len(artifacts) <= scope.object_limit
            and STAGE_METADATA <= artifacts.keys(), "invalid stage receipt artifact count or metadata")
    parts = {}
    partitions = STAGE_PARTITIONS[stage_number]
    directories = {f"{partition}/" for partition in partitions}
    for name, digest in artifacts.items():
        if name in directories:
            require(digest == "directory", "invalid stage receipt directory entry")
            continue
        part = PART.fullmatch(name)
        require(name in STAGE_METADATA or (part is not None and part[1] in partitions
                and artifacts.get(part[1] + "/") == "directory"),
                "unexpected stage receipt artifact path")
        require(matches(rf"sha256:{HEX_SHA}", digest), "invalid stage receipt SHA-256")
        parts[name] = digest[7:]
    return parts


def stage_counters(number, counters, history, scope):
    """Check one stage's counters; the sample is pinned exactly, other inputs by lineage."""
    require(all(type(value) is int and value >= 0 for value in counters.values()),
            f"invalid counters for {JOBS[number]}")
    if scope.sample:
        require(all(counters.get(key) == value for key, value in STAGE_COUNTERS[number].items()),
                f"unexpected sample counters for {JOBS[number]}")
        return
    names = tuple(STAGE_COUNTERS[number])
    require(all(name in counters for name in names), f"missing counters for {JOBS[number]}")
    require(counters["ACCEPTED_RECORDS"] + counters["REJECTED_RECORDS"] == counters["INPUT_RECORDS"],
            f"inconsistent record counters for {JOBS[number]}")
    if number == 0:
        # Hadoop's own invariant (JobSupport.reconcile): every rejected record and every
        # dropped field writes one reject row. A missing FIELD_DROPS means none were dropped.
        require(counters["WORKS_WRITTEN"] == counters["ACCEPTED_RECORDS"]
                and counters["DETAILS_WRITTEN"] == counters["WORKS_WRITTEN"]
                and counters["REJECTS_WRITTEN"] == counters["REJECTED_RECORDS"]
                + counters.get("FIELD_DROPS", 0),
                "J01 counters differ from the signed input")
        # The floor is on accepted works; INPUT_RECORDS also counts every other record type.
        require(counters["ACCEPTED_RECORDS"] >= scope.min_works,
                "J01 accepted works are below the signed input floor")
    elif number == 1:
        require(counters["INPUT_RECORDS"] == history[0]["ACCEPTED_RECORDS"],
                "J07 input differs from J01 accepted records")
    elif number == 2:
        require(counters["INPUT_RECORDS"] == history[1]["TEAMS_WRITTEN"],
                "J08 input differs from J07 teams")


def expected_j09_rows(history):
    j01, j07, j08 = history[:3]
    counts = {"works": j01["WORKS_WRITTEN"], "mentions": j01["MENTIONS_WRITTEN"],
              "authorship": j07["AUTHORSHIP_WRITTEN"], "teams": j07["TEAMS_WRITTEN"],
              "pairs": j08["EMITTED_PAIRS"]}
    return {name: (J09_TYPES[name][0], J09_TYPES[name][1], counts[name]) for name in J09_TYPES}


def verify_stage(files, number, stage, scope, history):
    manifest = read_json(files[MANIFEST].read_bytes(), MANIFEST)
    expected = {
        "recordType": "RunManifest", "schemaVersion": 1, "runId": stage["runId"],
        "jobName": stage["jobName"], "codeVersion": scope.revision,
        "inputRunIds": stage["inputRunIds"], "inputSnapshotIds": [scope.snapshot],
    }
    require(type(manifest.get("schemaVersion")) is int
            and all(manifest.get(key) == value for key, value in expected.items()),
            f"unexpected manifest identity or lineage for {stage['jobName']}")
    counters = read_json(files[COUNTERS].read_bytes(), COUNTERS)
    stage_counters(number, counters, history, scope)
    history.append(counters)
    require(files[SUCCESS].stat().st_size == 0, "expected an empty Hadoop completion marker")
    if number == 0:
        verify_typed_rows(
            {name: path for name, path in files.items() if name.startswith("rejects/")},
            {"rejects": ("RejectRecord", 1, 1 if scope.sample else counters["REJECTS_WRITTEN"])},
            "J01 rejects",
        )
    if number == len(JOBS) - 1:
        params = manifest.get("parameters")
        require(isinstance(params, dict) and params.get("policyVersion") == "graph-export-v2"
                and params.get("sourceInputSha256") == scope.source_sha
                and params.get("outputSnapshotId") == scope.snapshot,
                "J09 v2 manifest does not bind the signed input and snapshot")
        verify_typed_rows(files, J09_TYPES if scope.sample else expected_j09_rows(history), "J09")


def verify_typed_rows(files, partitions, label):
    counts = dict.fromkeys(partitions, 0)
    for name, path in files.items():
        part = PART.fullmatch(name)
        if part is None:
            continue
        partition = part[1]
        require(partition in partitions, f"unexpected {label} sample partition {partition}")
        record_type, version, limit = partitions[partition]
        with gzip.open(path, "rb") as file:
            while line := file.readline(ROW_BYTES + 1):
                require(len(line) <= ROW_BYTES, f"oversized typed {label} row in {name}")
                record = read_json(line, name)
                require(record.get("recordType") == record_type
                        and type(record.get("schemaVersion")) is int
                        and record["schemaVersion"] == version,
                        f"incorrect typed {label} row in {name}")
                counts[partition] += 1
                require(counts[partition] <= limit, f"too many typed {label} rows in {partition}")
    require(all(counts[name] == spec[2] for name, spec in partitions.items()),
            f"{label} typed row counts differ from the pinned sample")


def materialize(scope, directory, fetch, *, remote):
    """Reconstruct the expected publication from the receipt and its stage bytes."""
    objects = {}
    history = []
    remaining = scope.byte_limit

    def save(name, *, source=None, expected=None, limit=METADATA_BYTES):
        nonlocal remaining
        require(len(objects) < scope.object_limit - 2, "too many Hadoop publication objects")
        local = directory / name
        local.parent.mkdir(parents=True, exist_ok=True)
        permitted = min(limit, remaining)
        fetch(name, local, permitted, source)
        size = local.stat().st_size
        require(size <= permitted, f"oversized publication artifact {name}")
        digest = sha256(local)
        require(expected is None or digest == expected, f"SHA-256 mismatch for {name}")
        remaining -= size
        objects[name] = {"path": name, "size": size, "sha256": digest}
        return local

    stages = driver_stages(save(RESULT), scope)
    j09_inventory = None
    for number, stage in enumerate(stages):
        job = stage["jobName"]
        prefix = "j09/" if number == len(JOBS) - 1 else f"stages/{job}/"
        source = stage["path"]
        receipt = save(prefix + RECEIPT, source=f"{source}/{RECEIPT}",
                       expected=stage["receiptSha256"])
        inventory = stage_inventory(receipt, stage, number, scope)
        require(inventory[MANIFEST] == stage["manifestSha256"],
                "stage manifest SHA-256 differs from driver result")
        parts = {
            name: save(prefix + name, source=f"{source}/{name}", expected=digest,
                       limit=scope.byte_limit if PART.fullmatch(name) else METADATA_BYTES)
            for name, digest in sorted(inventory.items())
        }
        verify_stage(parts, number, stage, scope, history)
        if number == len(JOBS) - 1:
            j09_inventory = inventory

    bridge = json_bytes({
        "schemaVersion": 1, "decisions": [],
        "j09": [
            {"path": name, "sha256": objects["j09/" + name]["sha256"]}
            for name in sorted(j09_inventory)
            if name in {MANIFEST, SUCCESS} or PART.fullmatch(name)
        ],
    })
    if remote:
        require(save(BRIDGE).read_bytes() == bridge, "Spark input inventory differs from J09 bytes")
    else:
        require(len(objects) < scope.object_limit - 2 and len(bridge) <= remaining,
                "Spark input inventory exceeds publication bounds")
        artifact = directory / BRIDGE
        artifact.write_bytes(bridge)
        objects[BRIDGE] = {"path": BRIDGE, "size": len(bridge), "sha256": sha256(artifact)}
    return stages, objects, history


def index_bytes(scope, objects):
    return json_bytes({
        "schemaVersion": 1, "runId": scope.run_id, "codeVersion": scope.revision,
        "datasetSnapshot": scope.label, "sourceSha256": scope.source_sha,
        "artifacts": sorted(objects.values(), key=lambda row: row["path"]),
    })


def verify(scope, s3, directory):
    seal, index = directory / SEAL, directory / INDEX
    s3.download(SEAL, seal, 72)
    s3.download(INDEX, index, METADATA_BYTES)
    require(seal.read_bytes() == f"sha256:{sha256(index)}\n".encode(),
            "Hadoop publication seal SHA-256 mismatch")

    def download(name, target, limit, _source):
        s3.download(name, target, limit)

    stages, objects, history = materialize(scope, directory, download, remote=True)
    require(index.read_bytes() == index_bytes(scope, objects),
            "Hadoop publication inventory differs from readback bytes")
    require(s3.keys() == objects.keys() | {INDEX, SEAL}, "unexpected Hadoop publication keys")
    return {
        "schemaVersion": 1, "mode": "hadoop-j09", "runId": scope.run_id,
        "datasetSnapshot": scope.label,
        "codeVersion": scope.revision, "evidencePrefix": scope.uri(),
        "publicationIndexS3Uri": scope.uri(INDEX), "publicationIndexSha256": sha256(index),
        "publicationSealS3Uri": scope.uri(SEAL), "j09S3Uri": scope.uri("j09/"),
        "manifestS3Uri": scope.uri(f"j09/{MANIFEST}"),
        "j09ManifestSha256": stages[-1]["manifestSha256"],
        "inputInventoryS3Uri": scope.uri(BRIDGE), "inputInventorySha256": objects[BRIDGE]["sha256"],
        "stageRunIds": [stage["runId"] for stage in stages],
        "sourceSha256": scope.source_sha,
        # J09 totals plus the J01 counters a post-Hadoop gate reads from the receipt.
        "acceptedRecords": history[3]["ACCEPTED_RECORDS"],
        "rejectedRecords": history[3]["REJECTED_RECORDS"],
        "pairRecords": history[2]["EMITTED_PAIRS"],
        "hadoopAcceptedRecords": history[0]["ACCEPTED_RECORDS"],
        "hadoopInputRecords": history[0]["INPUT_RECORDS"],
    }


def publish(scope, s3, directory, result_file):
    def download(name, target, limit, source):
        if source is not None:
            hdfs_download(source, target, limit)
        else:
            require(result_file.is_file() and result_file.stat().st_size <= limit,
                    "missing or oversized local Hadoop driver result")
            shutil.copyfile(result_file, target)

    _, objects, _ = materialize(scope, directory, download, remote=False)
    index, seal = directory / INDEX, directory / SEAL
    index.write_bytes(index_bytes(scope, objects))
    seal.write_bytes(f"sha256:{sha256(index)}\n".encode())
    local = objects.keys() | {INDEX, SEAL}
    existing = s3.keys()
    require(existing <= local, "unexpected objects in the Hadoop run prefix")
    if SEAL in existing:
        require(existing == local, "existing Hadoop seal has an incomplete inventory")
    # Check existing results before creating any missing objects on a retry.
    for name in sorted(existing):
        s3.check(name, directory / name, directory)
    for name in [*sorted(objects), INDEX, SEAL]:
        if name not in existing:
            s3.put(name, directory / name, directory)
    require(s3.keys() == local, "unexpected Hadoop publication keys after seal")
    return {
        "evidencePrefix": scope.uri(), "publicationSealS3Uri": scope.uri(SEAL),
        "publicationIndexSha256": sha256(index),
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    actions = parser.add_subparsers(dest="operation", required=True)
    for action in ("publish", "verify"):
        cli = actions.add_parser(action)
        cli.add_argument("--bucket", required=True)
        cli.add_argument("--expected-bucket-owner", required=True)
        cli.add_argument("--run-id", required=True)
        cli.add_argument("--snapshot-label", required=True)
        cli.add_argument("--code-version", required=True)
        cli.add_argument("--source-sha256", default=SAMPLE_SHA)
        cli.add_argument("--max-objects", type=int, default=HANDOFF_MAX_OBJECTS)
        cli.add_argument("--max-bytes", type=int, default=HANDOFF_MAX_BYTES)
        cli.add_argument("--min-accepted-works", type=int, default=0)
        if action == "publish":
            cli.add_argument("--result-file", required=True, type=Path)
    args = parser.parse_args(argv)
    try:
        scope = Scope(args.bucket, args.expected_bucket_owner, args.run_id,
                      args.snapshot_label, args.code_version, args.source_sha256,
                      args.max_objects, args.max_bytes, args.min_accepted_works)
        with TemporaryDirectory(prefix="scholarchain-hadoop-") as scratch:
            root = Path(scratch)
            s3 = S3(scope)
            result = (publish(scope, s3, root, args.result_file) if args.operation == "publish"
                      else verify(scope, s3, root))
        print(json.dumps(result, sort_keys=True))
        return 0
    except (OperationError, OSError, EOFError, ValueError) as error:
        print(f"==> bounded Hadoop publication failed: {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
