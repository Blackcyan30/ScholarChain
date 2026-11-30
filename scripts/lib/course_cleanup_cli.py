"""Human-only saved-plan dispatch for scoped course cleanup.

Operator guide (the same text is in `cleanup.sh --help`)
--------------------------------------------------------
Run from a human terminal only. The dispatcher refuses inside an agent session
(CLAUDECODE, SCHOLARCHAIN_ROLE or a Codex marker) before it contacts any provider.

--confirm takes exactly `cleanup:course:<12-digit account>`, for example
`cleanup:course:111122223333`, and must match --account and --environment course.

The human gate (`docs/agent-runs/phase-NN/human-gate.md` on main) needs these fields,
one `NAME: value` line each, and every file is pinned by its SHA-256:
  APPROVED-ACCOUNT, APPROVED-REGION (us-east-2), APPROVED-ENVIRONMENT (course),
  APPROVED-COMMIT (the clean checked-out HEAD), APPROVED-OPERATION (cleanup),
  APPROVED-PLAN-SHA256 (--plan), APPROVED-CLEANUP-BACKEND-SHA256 (--backend-config),
  APPROVED-CLEANUP-DELETE-LIST-SHA256 (--reviewed-deletions),
  APPROVED-CLEANUP-BEFORE-SHA256 (--reviewed-before),
  APPROVED-CLEANUP-ARCHIVE-SHA256 (--archive), COST-ESTIMATE-USD,
  BUDGET-REMAINING-USD (the estimate must not exceed it).

Step 1, the delete-only plan: `plan.sh --cleanup` saves it from the same reviewed tfvars
(--var-file) and backend config the deploy used. It sets course_cleanup_enabled=true,
prints the full plan, the counts and the plan SHA-256, and refuses any non-delete change.
Run `plan.sh --cleanup --help` for its options (--retire-nat, --retire-neptune,
--delete-dashboards).

`--inventory --out <dir>` is read-only: it writes `before-inventory.json` and a draft
`reviewed-deletions.json` for human review and prints the five SHA-256 values for the
gate. It never applies and never deletes. Receipts and the output directory must be
outside the repository, because a receipt inside the checkout would dirty the tree.
"""

import argparse
import base64
from contextlib import contextmanager
from dataclasses import asdict, dataclass
from datetime import datetime, timezone
import hashlib
import io
import json
import os
from pathlib import Path
import re
import signal
import stat
import subprocess
import sys
from tempfile import TemporaryDirectory
import zipfile

if __package__:
    from . import course_cleanup as core, phase12_ops as ops, release_tools
else:
    import course_cleanup as core
    import phase12_ops as ops
    import release_tools


GATE_FIELDS = (
    "APPROVED-ACCOUNT", "APPROVED-REGION", "APPROVED-ENVIRONMENT", "APPROVED-COMMIT",
    "APPROVED-OPERATION", "APPROVED-PLAN-SHA256", "APPROVED-CLEANUP-BACKEND-SHA256",
    "APPROVED-CLEANUP-DELETE-LIST-SHA256", "APPROVED-CLEANUP-BEFORE-SHA256",
    "APPROVED-CLEANUP-ARCHIVE-SHA256", "COST-ESTIMATE-USD", "BUDGET-REMAINING-USD",
)
ARTIFACT_LIMIT = 128 * 1024
PLAN_LIMIT = 64 * 1024 * 1024
# Neptune instance plus cluster deletion with a final snapshot can run for tens of
# minutes, so the default deadline is an hour. Terraform is interrupted, never killed.
APPLY_DEADLINE_SECONDS = 3600
APPLY_DEADLINE_RANGE = (600, 14400)
APPLY_GRACE_SECONDS = 900
AGENT_SESSION_MARKERS = (
    "CLAUDECODE", "SCHOLARCHAIN_ROLE", "CODEX_SANDBOX", "CODEX_SANDBOX_NETWORK_DISABLED",
    "CODEX_THREAD_ID", "CODEX_CI",
)
INVENTORY_FILES = ("before-inventory.json", "reviewed-deletions.json")


def refuse_agent_session(environ=None):
    """Cleanup is human-only: stop before any provider call inside an agent session."""
    environ = os.environ if environ is None else environ
    marker = next((name for name in AGENT_SESSION_MARKERS if environ.get(name)), None)
    ops.require(marker is None,
                f"cleanup is human-only: refusing inside an agent session ({marker} is set)")


def apply_deadline(value):
    """Validate the --apply-deadline-seconds flag."""
    if value is None:
        return APPLY_DEADLINE_SECONDS
    low, high = APPLY_DEADLINE_RANGE
    ops.require(type(value) is int and low <= value <= high,
                f"apply deadline must be {low} to {high} seconds")
    return value


def _outside_repository(path, label):
    resolved = path.resolve()
    root = ops.ROOT.resolve()
    ops.require(resolved != root and root not in resolved.parents,
                f"{label} is inside the repository and would dirty the tree; "
                "use a path outside the checkout")
    return resolved


@dataclass(frozen=True)
class ArchiveObject:
    key: str
    sha256: str
    bytes: int
    screenshot: bool = False


@dataclass(frozen=True)
class ReviewedArchive:
    acceptance: core.ArchiveAcceptance
    objects: tuple[ArchiveObject, ...]
    run_id: str
    outcome: str


@dataclass(frozen=True)
class CleanupRequest:
    target: core.CleanupTarget
    approval: core.CleanupApproval
    plan: Path
    backend: Path
    deletions: tuple[core.ResourceIdentity, ...]
    reviewed_before: core.CleanupInventory
    archive: ReviewedArchive
    receipt: Path


def _verified_file(path, digest, label, *, max_bytes=ARTIFACT_LIMIT, copy_to=None):
    ops.require(re.fullmatch(ops.HEX_SHA, digest or ""), f"missing approved {label} digest")
    descriptor = os.open(path, os.O_RDONLY | os.O_NONBLOCK)
    with os.fdopen(descriptor, "rb") as source:
        info = os.fstat(source.fileno())
        ops.require(stat.S_ISREG(info.st_mode) and 0 < info.st_size <= max_bytes,
                    f"expected a bounded regular {label} file")
        data = source.read(max_bytes + 1)
    ops.require(0 < len(data) <= max_bytes and hashlib.sha256(data).hexdigest() == digest,
                f"{label} differs from the approved file")
    if copy_to is not None:
        with copy_to.open("xb") as output:
            output.write(data)
        copy_to.chmod(0o400)
    return data


def _unique_keys(entries):
    result = dict(entries)
    ops.require(len(result) == len(entries), "duplicate keys in reviewed cleanup file")
    return result


def _document(data, fields):
    value = json.loads(data, object_pairs_hook=_unique_keys)
    _fields(value, fields | {"schemaVersion"})
    ops.require(type(value["schemaVersion"]) is int and value["schemaVersion"] == 1,
                "unsupported cleanup receipt version")
    return value


def _fields(value, fields):
    ops.require(isinstance(value, dict) and value.keys() == fields,
                "unexpected fields in reviewed cleanup file")


def _rows(value):
    ops.require(isinstance(value, list), "expected an array in reviewed cleanup file")
    return value


def _resources(rows):
    identities = []
    for row in _rows(rows):
        _fields(row, {"address", "physical_id"})
        identities.append(core.ResourceIdentity(**row))
    return tuple(identities)


def _inventory(data):
    document = _document(data, {"account", "protected", "resources"})
    protected = document["protected"]
    _fields(protected, {"archive_bucket", "archive_key_arn", "backend_bucket",
                        "backend_state_key", "backend_key_arn"})
    return core.CleanupInventory(document["account"], core.ProtectedResources(**protected),
                                 _resources(document["resources"]))


def _archive_object(record, *, screenshot=False):
    _fields(record, {"key", "sha256", "bytes"})
    key = record["key"]
    ops.require(isinstance(key, str) and len(key) <= 1024
                and re.fullmatch(r"[A-Za-z0-9._=/\-]+", key)
                and not ({"", ".", ".."} & set(key.split("/")))
                and isinstance(record["sha256"], str)
                and re.fullmatch(ops.HEX_SHA, record["sha256"])
                and type(record["bytes"]) is int and 0 < record["bytes"] <= release_tools.FILE_LIMIT,
                "invalid archive object identity")
    return ArchiveObject(**record, screenshot=screenshot)


def _archive_acceptance(data):
    document = _document(data, {"target", "bucket", "keyArn", "manifest"})
    _fields(document["target"], {"account", "commit", "environment", "region"})
    return document, _archive_object(document["manifest"])


def read_reviewed_archive(acceptance_bytes, manifest_bytes):
    """Bind the sealed release manifest and derive all accepted archive objects."""
    document, manifest = _archive_acceptance(acceptance_bytes)
    target = core.CleanupTarget(**document["target"])
    prefix, separator, name = manifest.key.rpartition("/")
    ops.require(separator and name == release_tools.MANIFEST
                and len(manifest_bytes) == manifest.bytes <= release_tools.INDEX_LIMIT
                and hashlib.sha256(manifest_bytes).hexdigest() == manifest.sha256,
                "approved archive manifest identity differs")
    try:
        index = release_tools.json_object(manifest_bytes, "approved archive manifest")
        entries, pairs = release_tools.artifact_list(index, sealed=True)
    except release_tools.ReleaseError as error:
        raise ops.OperationError(f"invalid approved archive manifest: {error}") from None
    ops.require(index["commit"] == target.commit and sum(entry["bytes"] for entry in entries)
                <= release_tools.ARCHIVE_LIMIT, "approved archive manifest target or size differs")
    objects = tuple(_archive_object(
        {"key": f"{prefix}/{entry['path']}", "sha256": entry["sha256"], "bytes": entry["bytes"]},
        screenshot=entry["kind"] == "dashboard-screenshot",
    ) for entry in entries)
    dashboards = tuple(core.DashboardEvidence(
        name, pair["dashboard-definition"]["sha256"], pair["dashboard-screenshot"]["sha256"],
    ) for name, pair in sorted(pairs.items()))
    acceptance = core.ArchiveAcceptance(target, document["bucket"], document["keyArn"],
                                        manifest.sha256, dashboards)
    core.archive_digest(acceptance)
    return ReviewedArchive(acceptance, (manifest, *objects), index["runId"], index["outcome"])


def _backend_values(data):
    values = {}
    for line in data.decode("utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        field = re.fullmatch(r"(bucket|key|allowed_account_ids|kms_key_id)\s*=\s*(.+)", line)
        ops.require(field is not None and field[1] not in values, "invalid protected backend config")
        values[field[1]] = json.loads(field[2])
    return values


def _backend_identity(data, account, protected):
    """Recognize the approved course backend template and optional explicit KMS key."""
    values = _backend_values(data)
    expected = {"bucket": protected.backend_bucket, "key": protected.backend_state_key,
                "allowed_account_ids": [account]}
    if protected.backend_key_arn is not None:
        expected["kms_key_id"] = protected.backend_key_arn
    ops.require(values == expected, "saved backend config differs from the protected backend")
    return expected


def _varint(data, offset):
    result = 0
    for shift in range(0, 64, 7):
        if offset == len(data):
            raise ValueError("truncated saved plan")
        byte = data[offset]
        offset += 1
        result |= (byte & 127) << shift
        if byte < 128 and result.bit_length() <= 64:
            return result, offset
    raise ValueError("invalid saved plan integer")


def _protobuf_fields(data, wanted):
    result, offset = {}, 0
    while offset < len(data):
        key, offset = _varint(data, offset)
        field, wire = key >> 3, key & 7
        if field == 0 or wire not in {0, 2}:
            raise ValueError("unsupported saved plan field")
        value, offset = _varint(data, offset)
        if wire == 2:
            end = offset + value
            if end > len(data):
                raise ValueError("truncated saved plan field")
            value, offset = data[offset:end], end
        if field in wanted:
            if field in result or type(value) is not wanted[field]:
                raise ValueError("invalid saved plan field")
            result[field] = value
    return result


def _backend_msgpack(data):
    """Decode only the MessagePack types used by the approved S3 configuration."""
    stream = io.BytesIO(data)

    def read(length):
        value = stream.read(length)
        if len(value) != length:
            raise ValueError("truncated backend config")
        return value

    def byte():
        return read(1)[0]

    def length(width):
        count = int.from_bytes(read(width), "big")
        if count > ARTIFACT_LIMIT:
            raise ValueError("oversized backend config element")
        return count

    def string(tag):
        if 0xA0 <= tag <= 0xBF:
            size = tag - 0xA0
        elif tag in {0xD9, 0xDA, 0xDB}:
            size = length(1 << (tag - 0xD9))
        else:
            raise ValueError("expected a backend config string")
        return read(size).decode("utf-8")

    def value(tag):
        if tag in {0xC0, 0xC2, 0xC3}:
            return {0xC0: None, 0xC2: False, 0xC3: True}[tag]
        if 0x90 <= tag <= 0x9F:
            return [string(byte()) for _ in range(tag - 0x90)]
        return string(tag)

    tag = byte()
    if tag == 0xDE:
        count = length(2)
    elif 0x80 <= tag <= 0x8F:
        count = tag - 0x80
    else:
        raise ValueError("expected a backend config object")
    entries = _unique_keys([(string(byte()), value(byte())) for _ in range(count)])
    if stream.read(1):
        raise ValueError("trailing data in backend config")
    return {key: value for key, value in entries.items() if value is not None}


def _verify_embedded_backend(path, expected):
    """Terraform applies to the embedded backend even after reinitialization."""
    try:
        with zipfile.ZipFile(path) as plan:
            entries = [item for item in plan.infolist() if item.filename == "tfplan"]
            if len(entries) != 1 or not 0 < entries[0].file_size <= PLAN_LIMIT:
                raise ValueError("missing or oversized saved plan data")
            payload = plan.read(entries[0])
        # HashiCorp's planfile.proto carries a Backend with a MessagePack
        # DynamicValue. Pin the known format and reject alternate state stores.
        fields = _protobuf_fields(payload, {1: int, 13: bytes, 17: int, 29: bytes})
        if fields.get(1) != 3 or fields.get(17, 0) != 0 or 29 in fields:
            raise ValueError("expected a normal version 3 saved plan")
        backend = _protobuf_fields(fields[13], {1: bytes, 2: bytes, 3: bytes})
        if backend.get(1) != b"s3" or backend.get(3) != b"default":
            raise ValueError("unexpected backend type or workspace")
        config = _protobuf_fields(backend[2], {1: bytes})[1]
        if len(config) > ARTIFACT_LIMIT:
            raise ValueError("oversized saved backend config")
        reviewed = {**expected, "region": core.REGION, "encrypt": True, "use_lockfile": True}
        if _backend_msgpack(config) != reviewed:
            raise ValueError("unexpected backend settings")
    except (KeyError, ValueError, zipfile.BadZipFile, RuntimeError, ops.OperationError):
        raise ops.OperationError("embedded saved plan backend differs from the protected backend") from None


def _confirmed(args):
    ops.require(re.fullmatch(r"[0-9]{12}", args.account or "")
                and args.environment == core.ENVIRONMENT
                and args.confirm == f"cleanup:{core.ENVIRONMENT}:{args.account}",
                "cleanup requires explicit human confirmation of the course account")


def _preflight(args, directory):
    _confirmed(args)
    _outside_repository(args.receipt, "receipt path")
    commit = ops.clean_commit()
    target = core.CleanupTarget(args.account, commit)
    gate = ops.gate_fields(args.human_gate, *GATE_FIELDS)
    expected = {"APPROVED-ACCOUNT": target.account, "APPROVED-REGION": target.region,
                "APPROVED-ENVIRONMENT": target.environment, "APPROVED-COMMIT": commit,
                "APPROVED-OPERATION": "cleanup"}
    ops.require(all(gate[name] == value for name, value in expected.items()),
                "human gate does not approve this course cleanup target")
    ops.require(ops.usd(gate["COST-ESTIMATE-USD"]) <= ops.usd(gate["BUDGET-REMAINING-USD"]),
                "cleanup estimate exceeds approved remaining budget")
    ops.require(args.plan.suffix == ".tfplan" and args.receipt.suffix == ".json",
                "expected a saved .tfplan and a new .json receipt")

    plan, backend = directory / "approved.tfplan", directory / "backend.hcl"
    plan_sha = gate["APPROVED-PLAN-SHA256"]
    _verified_file(args.plan, plan_sha, "saved plan", max_bytes=PLAN_LIMIT, copy_to=plan)
    backend_data = _verified_file(args.backend_config, gate["APPROVED-CLEANUP-BACKEND-SHA256"],
                                  "backend config", copy_to=backend)
    deletions_data = _verified_file(args.reviewed_deletions,
                                    gate["APPROVED-CLEANUP-DELETE-LIST-SHA256"], "deletion list")
    deletions = _resources(_document(deletions_data, {"deletions"})["deletions"])
    before = _inventory(_verified_file(args.reviewed_before, gate["APPROVED-CLEANUP-BEFORE-SHA256"],
                                       "before inventory"))
    acceptance_bytes = _verified_file(args.archive, gate["APPROVED-CLEANUP-ARCHIVE-SHA256"],
                                      "archive acceptance")
    _, manifest = _archive_acceptance(acceptance_bytes)
    manifest_bytes = _verified_file(args.archive_manifest, manifest.sha256, "approved archive manifest",
                                    max_bytes=release_tools.INDEX_LIMIT)
    archive = read_reviewed_archive(acceptance_bytes, manifest_bytes)
    expected_backend = _backend_identity(backend_data, args.account, before.protected)
    _verify_embedded_backend(plan, expected_backend)
    approval = core.CleanupApproval(target, plan_sha, core.deletion_digest(deletions),
                                    core.inventory_digest(before),
                                    core.archive_digest(archive.acceptance))
    return CleanupRequest(target, approval, plan, backend, deletions, before, archive,
                          args.receipt)


def _authorize(request, document, before):
    return core.authorize_cleanup(
        document, target=request.target, plan_sha256=request.approval.plan_sha256,
        approval=request.approval, reviewed_deletions=request.deletions, before=before,
        protected=request.reviewed_before.protected, archive=request.archive.acceptance,
    )


def _file_identity(info):
    return info.st_dev, info.st_ino


@dataclass(frozen=True)
class ReceiptSlot:
    path: Path
    directory_fd: int
    file_fd: int

    def is_reserved(self):
        try:
            directory = os.stat(self.path.parent, follow_symlinks=False)
            entry = os.stat(self.path.name, dir_fd=self.directory_fd, follow_symlinks=False)
        except FileNotFoundError:
            return False
        return (_file_identity(directory) == _file_identity(os.fstat(self.directory_fd))
                and stat.S_ISREG(entry.st_mode)
                and _file_identity(entry) == _file_identity(os.fstat(self.file_fd)))

    def write(self, record):
        ops.require(self.is_reserved() and os.fstat(self.file_fd).st_size == 0,
                    "reserved cleanup evidence path changed")
        with os.fdopen(os.dup(self.file_fd), "w", encoding="utf-8") as output:
            output.write(ops.receipt_text(record))
            output.flush()
            os.fsync(output.fileno())
        ops.require(self.is_reserved(), "reserved cleanup evidence path changed")
        ops.step(f"evidence {self.path}")


@contextmanager
def _reserve_receipts(receipt):
    """Reserve distinct output inodes before contacting a provider."""
    slots = []
    directory_fd = None
    try:
        try:
            directory = receipt.parent.resolve(strict=True)
            directory_fd = os.open(directory, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
            flags = os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW
            for path in (receipt, receipt.with_suffix(".before.json"), receipt.with_suffix(".after.json")):
                fd = os.open(path.name, flags, 0o600, dir_fd=directory_fd)
                slots.append(ReceiptSlot(directory / path.name, directory_fd, fd))
        except OSError:
            raise ops.OperationError("could not reserve cleanup evidence output paths") from None
        yield tuple(slots)
    finally:
        for slot in slots:
            try:
                if slot.is_reserved() and os.fstat(slot.file_fd).st_size == 0:
                    os.unlink(slot.path.name, dir_fd=slot.directory_fd)
            finally:
                os.close(slot.file_fd)
        if directory_fd is not None:
            os.close(directory_fd)


def dispatch(args, *, provider_factory=None):
    """Bind the human approval before connecting, then reconcile exact inventory."""
    refuse_agent_session()
    provider_factory = provider_factory or AwsCleanupProvider
    if getattr(args, "inventory", False):
        return _inventory_drafts(args, provider_factory)
    with TemporaryDirectory(prefix="scholarchain-cleanup-") as scratch:
        request = _preflight(args, Path(scratch))
        with _reserve_receipts(request.receipt) as outputs:
            provider = provider_factory(args)
            return _execute_reviewed(request, provider, outputs)


def _pinned(path, directory, name, *, max_bytes=ARTIFACT_LIMIT):
    """Copy a file once, hashed, so later reads cannot see different bytes."""
    copy = directory / name
    data = _verified_file(path, ops.sha256(path), name, max_bytes=max_bytes, copy_to=copy)
    return data, copy


def _inventory_drafts(args, provider_factory):
    """Read-only mode: draft the before inventory and deletion list for human review."""
    _confirmed(args)
    ops.require(args.out is not None and args.plan is not None
                and args.backend_config is not None and args.archive is not None,
                "--inventory needs --out, --plan, --backend-config and --archive")
    ops.require(args.plan.suffix == ".tfplan", "expected a saved .tfplan")
    out = _outside_repository(args.out, "inventory output directory")
    ops.require(out.is_dir() and os.access(out, os.W_OK),
                "expected an existing writable inventory output directory")
    ops.require(not any((out / name).exists() or (out / name).is_symlink()
                        for name in INVENTORY_FILES),
                f"expected new output files {' and '.join(INVENTORY_FILES)}")
    with TemporaryDirectory(prefix="scholarchain-cleanup-") as scratch:
        scratch = Path(scratch)
        target = core.CleanupTarget(args.account, ops.clean_commit())
        plan_data, plan = _pinned(args.plan, scratch, "approved.tfplan", max_bytes=PLAN_LIMIT)
        backend_data, backend = _pinned(args.backend_config, scratch, "backend.hcl")
        archive_data = _verified_file(args.archive, ops.sha256(args.archive), "archive acceptance")
        document, _ = _archive_acceptance(archive_data)
        ops.require(core.CleanupTarget(**document["target"]) == target,
                    "archive acceptance belongs to another account or commit")
        values = _backend_values(backend_data)
        protected = core.ProtectedResources(
            document["bucket"], document["keyArn"], values.get("bucket"), values.get("key"),
            values.get("kms_key_id"),
        )
        _verify_embedded_backend(plan, _backend_identity(backend_data, args.account, protected))
        provider = provider_factory(args)
        plan_document = provider.show_saved_plan(plan)
        deletions = core.planned_deletions(plan_document, target)
        provider.connect(backend)
        observed = provider.observe(protected)
        core.inventory_digest(observed)
        missing = sorted(set(deletions) - set(observed.resources))
        if missing:
            raise core.CleanupError(
                f"saved plan deletes {missing[0].address}, which is not in the observed inventory")
        drafts = {
            "before-inventory.json": {"schemaVersion": 1, **asdict(observed)},
            "reviewed-deletions.json": {"schemaVersion": 1,
                                        "deletions": [asdict(item) for item in deletions]},
        }
        written = {}
        for name, record in drafts.items():
            text = ops.receipt_text(record)
            with (out / name).open("x", encoding="utf-8") as output:
                output.write(text)
            written[name] = hashlib.sha256(text.encode("utf-8")).hexdigest()
            ops.step(f"draft {out / name}")
    for name, digest in (
        ("APPROVED-PLAN-SHA256", hashlib.sha256(plan_data).hexdigest()),
        ("APPROVED-CLEANUP-BACKEND-SHA256", hashlib.sha256(backend_data).hexdigest()),
        ("APPROVED-CLEANUP-DELETE-LIST-SHA256", written["reviewed-deletions.json"]),
        ("APPROVED-CLEANUP-BEFORE-SHA256", written["before-inventory.json"]),
        ("APPROVED-CLEANUP-ARCHIVE-SHA256", hashlib.sha256(archive_data).hexdigest()),
    ):
        ops.step(f"{name}: {digest}")
    ops.step(f"inventory drafts ready for review: {len(deletions)} deletions of "
             f"{len(observed.resources)} observed resources; nothing was applied")


def _execute_reviewed(request, provider, outputs):
    receipt, before_receipt, after_receipt = outputs
    document = provider.show_saved_plan(request.plan)
    _authorize(request, document, request.reviewed_before)
    provider.connect(request.backend)
    provider.verify_archive(request.archive)
    provider.require_drained()
    observed = provider.observe(request.reviewed_before.protected)
    observed_sha256 = core.inventory_digest(observed)
    if observed_sha256 != request.approval.before_sha256:
        # Keep what was actually observed so the human can review the drift.
        before_receipt.write({"schemaVersion": 1, **asdict(observed)})
        receipt.write({**asdict(request.target), "schemaVersion": 1, "operation": "cleanup",
                       "planSha256": request.approval.plan_sha256,
                       "status": "REFUSED_INVENTORY_DRIFT", "observedBeforeSha256": observed_sha256,
                       "approvedBeforeSha256": request.approval.before_sha256})
        raise core.CleanupError(
            "inventory drift: the observed before inventory differs from the approved one "
            f"(observed {observed_sha256}, approved {request.approval.before_sha256}); "
            "nothing was applied")
    authorized = _authorize(request, document, observed)
    before_receipt.write({"schemaVersion": 1, **asdict(authorized.before)})
    ops.require(ops.clean_commit() == request.target.commit
                and ops.sha256(request.plan) == request.approval.plan_sha256,
                "release or saved plan changed before cleanup")
    ops.require(all(slot.is_reserved() for slot in outputs), "reserved cleanup evidence path changed")
    evidence = {**asdict(request.target), "schemaVersion": 1, "operation": "cleanup",
                "planSha256": request.approval.plan_sha256, "status": "APPLY_UNKNOWN",
                "beforeSha256": core.inventory_digest(authorized.before),
                "archiveSha256": request.approval.archive_sha256,
                "deletions": [asdict(item) for item in authorized.deletions]}
    try:
        for item in authorized.deletions:
            ops.step(f"reviewed deletion {item.address} id={item.physical_id}")
        provider.apply_saved_plan(request.plan)
        evidence["status"] = "APPLIED_UNVERIFIED"
    finally:
        try:
            after = provider.observe(request.reviewed_before.protected)
            after_receipt.write({"schemaVersion": 1, **asdict(after)})
            evidence["afterSha256"] = core.inventory_digest(after)
        except (ops.OperationError, core.CleanupError, OSError):
            if evidence["status"] != "APPLY_UNKNOWN":
                receipt.write(evidence)
                raise
        if evidence["status"] == "APPLY_UNKNOWN":
            receipt.write(evidence)
    try:
        retained = core.verify_after(authorized, after)
        provider.verify_archive(request.archive)
        provider.verify_removed(document, authorized.deletions)
        provider.require_drained()
        ops.require(all(slot.is_reserved() for slot in outputs), "reserved cleanup evidence path changed")
        evidence["retained"] = [asdict(item) for item in retained]
        evidence["status"] = "VERIFIED"
    finally:
        receipt.write(evidence)
    return evidence


ABSENCE_QUERIES = {
    "aws_eip": ("ec2", "describe-addresses", "--allocation-ids", "Addresses", "AllocationId",
                ("InvalidAllocationID.NotFound",)),
    "aws_nat_gateway": ("ec2", "describe-nat-gateways", "--nat-gateway-ids", "NatGateways",
                        "NatGatewayId", ("NatGatewayNotFound",)),
    "aws_vpc_security_group_egress_rule": (
        "ec2", "describe-security-group-rules", "--security-group-rule-ids", "SecurityGroupRules",
        "SecurityGroupRuleId", ("InvalidSecurityGroupRuleId.NotFound",),
    ),
    "aws_lb": ("elbv2", "describe-load-balancers", "--load-balancer-arns", "LoadBalancers",
               "LoadBalancerArn", ("LoadBalancerNotFound",)),
    "aws_lb_listener": ("elbv2", "describe-listeners", "--listener-arns", "Listeners",
                        "ListenerArn", ("ListenerNotFound",)),
    "aws_lb_listener_rule": ("elbv2", "describe-rules", "--rule-arns", "Rules", "RuleArn",
                             ("RuleNotFound",)),
    "aws_lb_target_group": ("elbv2", "describe-target-groups", "--target-group-arns", "TargetGroups",
                            "TargetGroupArn", ("TargetGroupNotFound",)),
    "aws_cloudwatch_metric_alarm": ("cloudwatch", "describe-alarms", "--alarm-names", "MetricAlarms",
                                    "AlarmName", ()),
    "aws_neptune_cluster": ("neptune", "describe-db-clusters", "--db-cluster-identifier", "DBClusters",
                            "DBClusterIdentifier", ("DBClusterNotFound", "DBClusterNotFoundFault")),
    "aws_neptune_cluster_instance": (
        "neptune", "describe-db-instances", "--db-instance-identifier", "DBInstances",
        "DBInstanceIdentifier", ("DBInstanceNotFound", "DBInstanceNotFoundFault"),
    ),
    "aws_neptune_subnet_group": (
        "neptune", "describe-db-subnet-groups", "--db-subnet-group-name", "DBSubnetGroups",
        "DBSubnetGroupName", ("DBSubnetGroupNotFound", "DBSubnetGroupNotFoundFault"),
    ),
    "aws_neptune_cluster_parameter_group": (
        "neptune", "describe-db-cluster-parameter-groups", "--db-cluster-parameter-group-name",
        "DBClusterParameterGroups", "DBClusterParameterGroupName",
        ("DBParameterGroupNotFound", "DBParameterGroupNotFoundFault"),
    ),
}


def _reply(value):
    ops.require(isinstance(value, dict), "incomplete provider inventory")
    return value


def _listing(value, field):
    document = _reply(value)
    entries = document.get(field)
    ops.require(isinstance(entries, list) and not any(document.get(key) for key in (
        "NextMarker", "NextToken", "Marker", "nextToken",
    )), "incomplete provider inventory")
    return entries


def _records(value, field):
    return [_reply(item) for item in _listing(value, field)]


def _creation_time(value):
    try:
        if type(value) in {int, float}:
            instant = datetime.fromtimestamp(value, tz=timezone.utc)
        elif isinstance(value, str):
            instant = datetime.fromisoformat(value)
        else:
            return None
        if instant.tzinfo is not None:
            return instant.astimezone(timezone.utc).isoformat().replace("+00:00", "Z")
    except (ValueError, OverflowError, OSError):
        pass
    return None


class AwsCleanupProvider:
    """Read and reconcile exact signed identities using the selected course profile."""

    def __init__(self, args):
        self.target = ops.Target(args)
        self.apply_deadline = apply_deadline(getattr(args, "apply_deadline_seconds", None))

    def show_saved_plan(self, plan):
        # The cached Terraform provider only decodes the local saved plan here.
        return ops.parse_json(self.target.tf("show", "-json", str(plan)), "saved cleanup plan")

    def connect(self, backend):
        self.target.identify()
        self.target.init(backend)

    def _head_object(self, bucket, key, *, checksum=False):
        return _reply(self.target.aws(
            "s3api", "head-object", "--bucket", bucket, "--key", key,
            "--expected-bucket-owner", self.target.account,
            *(("--checksum-mode", "ENABLED") if checksum else ()),
        ))

    def verify_archive(self, archive):
        ops.require(archive.acceptance.target.account == self.target.account,
                    "archive belongs to another AWS account")
        for item in archive.objects:
            metadata = self._head_object(archive.acceptance.bucket, item.key, checksum=True)
            encoded_digest = base64.b64encode(bytes.fromhex(item.sha256)).decode("ascii")
            ops.require(type(metadata.get("ContentLength")) is int and metadata["ContentLength"] == item.bytes
                        and metadata.get("ServerSideEncryption") == "aws:kms"
                        and metadata.get("SSEKMSKeyId") == archive.acceptance.key_arn
                        and metadata.get("ChecksumSHA256") == encoded_digest
                        and metadata.get("ChecksumType", "FULL_OBJECT") == "FULL_OBJECT",
                        f"archive object {item.key} differs from its accepted size, checksum or key")
            if item.screenshot:
                self._verify_screenshot(archive.acceptance, item)

    def _verify_screenshot(self, acceptance, item):
        # A range caps bytes even if an object changes between HEAD and GET.
        last = item.bytes - 1
        with TemporaryDirectory(prefix="scholarchain-dashboard-") as directory:
            image = Path(directory).resolve() / "dashboard.png"
            response = _reply(self.target.aws(
                "s3api", "get-object", "--bucket", acceptance.bucket, "--key", item.key,
                "--expected-bucket-owner", self.target.account, "--range", f"bytes=0-{last}", str(image),
            ))
            ops.require(response.get("ContentRange") == f"bytes 0-{last}/{item.bytes}"
                        and type(response.get("ContentLength")) is int and response["ContentLength"] == item.bytes
                        and response.get("ServerSideEncryption") == "aws:kms"
                        and response.get("SSEKMSKeyId") == acceptance.key_arn,
                        "archived dashboard download differs from the accepted object")
            try:
                body = release_tools.limited_bytes(image, item.bytes)
                ops.require(len(body) == item.bytes and hashlib.sha256(body).hexdigest() == item.sha256,
                            "archived dashboard download differs from the accepted checksum")
                release_tools.verify_png(image)
            except release_tools.ReleaseError as error:
                raise ops.OperationError(f"archived dashboard validation failed: {error}") from None

    def _verify_key(self, arn):
        response = _reply(self.target.aws("kms", "describe-key", "--key-id", arn))
        metadata = _reply(response.get("KeyMetadata"))
        ops.require(metadata.get("Arn") == arn and metadata.get("KeyState") == "Enabled",
                    "a protected KMS key is unavailable or differs from the reviewed identity")

    def observe(self, protected):
        self._verify_key(protected.archive_key_arn)
        expected_encryption = "AES256"
        if protected.backend_key_arn is not None:
            self._verify_key(protected.backend_key_arn)
            expected_encryption = "aws:kms"
        metadata = self._head_object(protected.backend_bucket, protected.backend_state_key)
        ops.require(type(metadata.get("ContentLength")) is int and metadata["ContentLength"] > 0
                    and metadata.get("ServerSideEncryption") == expected_encryption
                    and metadata.get("SSEKMSKeyId") == protected.backend_key_arn,
                    "protected backend state is missing or differs from its reviewed encryption")
        document = _reply(ops.parse_json(self.target.tf("show", "-json"), "managed state inventory"))
        values = document.get("values")
        root = values.get("root_module") if isinstance(values, dict) else None
        ops.require(document.get("format_version") == "1.0" and isinstance(root, dict)
                    and not root.get("child_modules") and isinstance(root.get("resources"), list),
                    "managed state inventory is missing or incomplete")
        identities = []
        for row in root["resources"]:
            row = _reply(row)
            if row.get("mode") == "data":
                continue
            address, values = row.get("address"), row.get("values")
            ops.require(row.get("mode") == "managed" and row.get("provider_name") == core.resource_provider(address),
                        "managed state inventory contains an unsupported resource")
            if isinstance(address, str) and address.startswith("aws_s3vectors_"):
                identities.append(self._protected_vector(address, _reply(values)))
            else:
                identity = core.managed_identity(address, values)
                if identity.address.startswith("aws_dynamodb_table."):
                    identity = self._protected_table(identity)
                identities.append(identity)
        inventory = core.CleanupInventory(self.target.account, protected, tuple(sorted(identities)))
        core.inventory_digest(inventory)
        return inventory

    def _protected_table(self, identity):
        logical = re.fullmatch(r'aws_dynamodb_table\.data\["([A-Z][A-Za-z]+)"\]', identity.address)
        ops.require(logical is not None, "unexpected protected DynamoDB table address")
        suffix = re.sub(r"(?<!^)(?=[A-Z])", "-", logical[1]).lower()
        name = f"{core.COURSE_NAME}-{suffix}"
        ops.require(identity.physical_id == name, "unexpected protected DynamoDB table name")
        result = _reply(self.target.aws("dynamodb", "describe-table", "--table-name", name))
        table = _reply(result.get("Table"))
        arn = f"arn:aws:dynamodb:{core.REGION}:{self.target.account}:table/{name}"
        table_id = table.get("TableId")
        uuid = r"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
        ops.require(table.get("TableName") == name and table.get("TableArn") == arn
                    and table.get("TableStatus") == "ACTIVE" and table.get("DeletionProtectionEnabled") is True
                    and isinstance(table_id, str) and re.fullmatch(uuid, table_id),
                    "protected DynamoDB table is unavailable or differs from the reviewed identity")
        return core.ResourceIdentity(identity.address, f"{name}/{table_id}")

    def _protected_vector(self, address, values):
        bucket = f"{core.COURSE_NAME}-{self.target.account}-vectors"
        arn = f"arn:aws:s3vectors:{core.REGION}:{self.target.account}:bucket/{bucket}"
        ops.require(values.get("vector_bucket_name") == bucket, "unexpected protected S3 Vectors bucket")
        if address == "aws_s3vectors_vector_bucket.semantic":
            service = ("get-vector-bucket", "--vector-bucket-arn")
            field, arn_field, stored_arn = "vectorBucket", "vectorBucketArn", "vector_bucket_arn"
            index = None
        else:
            match = re.fullmatch(r'aws_s3vectors_index\.semantic(?:_persistent)?\["([a-z0-9-]+)"\]', address)
            ops.require(match is not None, "unexpected protected S3 Vectors resource address")
            index = match[1]
            ops.require(values.get("index_name") == index, "unexpected protected S3 Vectors index")
            arn = f"{arn}/index/{index}"
            service = ("get-index", "--index-arn")
            field, arn_field, stored_arn = "index", "indexArn", "index_arn"
        created = _creation_time(values.get("creation_time"))
        ops.require(values.get(stored_arn) == arn and created is not None,
                    "missing protected S3 Vectors state identity")
        result = _reply(self.target.aws("s3vectors", *service, arn))
        resource = _reply(result.get(field))
        ops.require(resource.get(arn_field) == arn and resource.get("vectorBucketName") == bucket
                    and (index is None or resource.get("indexName") == index)
                    and _creation_time(resource.get("creationTime")) == created,
                    "protected S3 Vectors resource does not match its reviewed identity")
        return core.ResourceIdentity(address, f"{arn}@{created}")

    def require_drained(self):
        workflow = ops.pipeline_machine_arn(self.target, self.target.output("pipeline_state_machine_arn"))
        canonical = f"arn:aws:states:{core.REGION}:{self.target.account}:stateMachine:{core.COURSE_NAME}-bounded-pipeline"
        ops.require(workflow == canonical, "expected the canonical course workflow before draining")
        ops.nat_drain_observation(self.target, workflow)
        cluster = self.target.output("ecs_cluster_name")
        ops.require(cluster == f"{core.COURSE_NAME}-runtime", "missing course ECS cluster identity")
        cluster_reply = self.target.aws("ecs", "describe-clusters", "--clusters", cluster)
        clusters = _records(cluster_reply, "clusters")
        ops.require(cluster_reply.get("failures") == [] and len(clusters) == 1
                    and clusters[0].get("clusterName") == cluster
                    and clusters[0].get("status") == "ACTIVE"
                    and all(type(clusters[0].get(field)) is int and clusters[0][field] == 0
                            for field in ("runningTasksCount", "pendingTasksCount")),
                    "course ECS cluster still has work or its state is unknown")
        service_arns = _listing(self.target.aws(
            "ecs", "list-services", "--cluster", cluster, "--no-paginate",
        ), "serviceArns")
        roles = ("query", "graph", "evidence", "worker")
        allowed = {f"arn:aws:ecs:{core.REGION}:{self.target.account}:service/{cluster}/{role}" for role in roles}
        ops.require(all(isinstance(item, str) and item in allowed for item in service_arns)
                    and len(service_arns) == len(set(service_arns)),
                    "unrecognized ECS service in the course cluster")
        if service_arns:
            services, failures = self._services(*service_arns)
            ops.require(not failures and len(services) == len(service_arns)
                        and {item.get("serviceArn") for item in services} == set(service_arns)
                        and all(all(type(item.get(field)) is int and item[field] == 0
                                    for field in ("desiredCount", "runningCount", "pendingCount"))
                                for item in services), "course ECS services are not scaled to zero")

    def _services(self, *arns):
        response = self.target.aws("ecs", "describe-services", "--cluster", f"{core.COURSE_NAME}-runtime",
                                   "--services", *arns)
        return _records(response, "services"), _records(response, "failures")

    def apply_saved_plan(self, plan):
        command = ["terraform", f"-chdir={ops.COURSE_ROOT}", "apply", "-input=false",
                   "-lock-timeout=60s", str(plan)]
        try:
            process = subprocess.Popen(command, cwd=ops.ROOT, env=self.target.env,
                                       stdin=subprocess.DEVNULL)
        except OSError:
            raise ops.OperationError("could not start terraform") from None
        try:
            status = process.wait(timeout=self.apply_deadline)
        except (subprocess.TimeoutExpired, KeyboardInterrupt) as stop:
            self._stop_terraform(process, human_interrupt=isinstance(stop, KeyboardInterrupt))
        ops.require(status == 0, f"terraform failed with exit {status}")

    def _stop_terraform(self, process, *, human_interrupt):
        """Ask Terraform to stop cleanly so it releases the state lock; never SIGKILL."""
        if not human_interrupt:  # a terminal Ctrl-C already reached the whole group
            process.send_signal(signal.SIGINT)
        try:
            process.wait(timeout=APPLY_GRACE_SECONDS)
        except subprocess.TimeoutExpired:
            raise ops.OperationError(
                f"terraform (pid {process.pid}) did not stop within {APPLY_GRACE_SECONDS}s "
                "of the interrupt; it was not killed, so check it and the state lock") from None
        raise ops.OperationError(
            "terraform apply was interrupted before it finished; the result is unverified")

    def verify_removed(self, document, deletions):
        changes = {item["address"]: item["change"]["before"] for item in document["resource_changes"]
                   if item["change"]["actions"] == ["delete"]}
        for item in deletions:
            kind = item.address.split(".", 1)[0]
            identity, before = item.physical_id, changes[item.address]
            if kind in ABSENCE_QUERIES:
                self._verify_described_absent(kind, identity)
            else:
                self._verify_special_absence(kind, identity, before)
            if kind == "aws_neptune_cluster":
                self._verify_snapshot(identity, before["final_snapshot_identifier"])

    def _verify_described_absent(self, kind, identity):
        service, operation, option, field, id_field, absent_codes = ABSENCE_QUERIES[kind]
        try:
            rows = _records(self.target.aws(service, operation, option, identity), field)
        except ops.AwsCommandError as error:
            if error.code in absent_codes:
                return
            raise
        deleted_nat = (kind == "aws_nat_gateway" and len(rows) == 1
                       and rows[0].get(id_field) == identity and rows[0].get("State") == "deleted")
        ops.require(not rows or deleted_nat, f"{kind} {identity} is still present or inventory differs")

    def _verify_special_absence(self, kind, identity, before):
        check = {
            "aws_route": self._verify_route_absent,
            "aws_ecs_service": self._verify_service_absent,
            "aws_ecs_task_definition": self._verify_task_absent,
            "aws_appautoscaling_target": self._verify_scaling_target_absent,
            "aws_appautoscaling_scheduled_action": self._verify_schedule_absent,
            "aws_appautoscaling_policy": self._verify_scaling_policy_absent,
            "aws_cloudwatch_dashboard": self._verify_dashboard_absent,
            "aws_kms_key": self._verify_emr_key_absent,
            "aws_kms_alias": self._verify_emr_alias_absent,
            "aws_emr_security_configuration": self._verify_security_configuration_absent,
            "aws_iam_role_policy": self._verify_role_policy_absent,
            "terraform_data": self._verify_intent_record_absent,
        }.get(kind)
        ops.require(check is not None, f"no provider readback for {kind}")
        check(identity, before)

    def _verify_route_absent(self, identity, before):
        table = before.get("route_table_id")
        ops.require(isinstance(table, str) and re.fullmatch(r"rtb-[a-f0-9]{8,17}", table)
                    and identity.startswith(f"r-{table}") and before.get("destination_cidr_block") == "0.0.0.0/0",
                    "saved route lacks the exact reviewable table and destination")
        rows = _records(self.target.aws(
            "ec2", "describe-route-tables", "--route-table-ids", table,
        ), "RouteTables")
        ops.require(len(rows) == 1 and rows[0].get("RouteTableId") == table
                    and all(route.get("DestinationCidrBlock") != "0.0.0.0/0"
                            for route in _records(rows[0], "Routes")), "default app egress route is still present")

    def _verify_service_absent(self, identity, _before):
        services, failures = self._services(identity)
        inactive = (len(services) == 1 and services[0].get("serviceArn") == identity
                    and services[0].get("status") == "INACTIVE" and not failures)
        absent = (not services and len(failures) == 1 and failures[0].get("arn") == identity
                  and failures[0].get("reason") == "MISSING")
        ops.require(inactive or absent, f"ECS service {identity} is still present or inventory differs")

    def _verify_task_absent(self, identity, _before):
        family = identity.split("/", 1)[1].rsplit(":", 1)[0]
        arns = _listing(self.target.aws(
            "ecs", "list-task-definitions", "--family-prefix", family, "--status", "ACTIVE", "--no-paginate",
        ), "taskDefinitionArns")
        ops.require(all(isinstance(arn, str) and arn.startswith(identity.rsplit(":", 1)[0] + ":")
                        for arn in arns) and identity not in arns,
                    f"ECS task definition {identity} is still active or inventory differs")

    def _verify_scaling_target_absent(self, identity, _before):
        rows = _records(self.target.aws(
            "application-autoscaling", "describe-scalable-targets", "--service-namespace", "ecs",
            "--scalable-dimension", "ecs:service:DesiredCount", "--resource-ids", identity, "--no-paginate",
        ), "ScalableTargets")
        ops.require(not rows, f"ECS scaling target {identity} is still present")

    def _verify_scaling_policy_absent(self, identity, before):
        match = re.fullmatch(r"(query|graph|worker)-(?:cpu-target|backlog-target|wake-from-zero)", identity)
        ops.require(match is not None and before.get("name") == identity
                    and before.get("resource_id") == f"service/{core.COURSE_NAME}-runtime/{match[1]}"
                    and before.get("service_namespace") == "ecs"
                    and before.get("scalable_dimension") == "ecs:service:DesiredCount",
                    "saved scaling policy identity differs")
        rows = _records(self.target.aws(
            "application-autoscaling", "describe-scaling-policies", "--service-namespace", "ecs",
            "--scalable-dimension", "ecs:service:DesiredCount", "--resource-id", before["resource_id"],
            "--policy-names", identity, "--no-paginate",
        ), "ScalingPolicies")
        ops.require(not rows, f"ECS scaling policy {identity} is still present")

    def _verify_schedule_absent(self, identity, before):
        name, resource = before.get("name"), before.get("resource_id")
        ops.require(identity == f"{name}-ecs-{resource}", "saved scaling schedule identity differs")
        rows = _records(self.target.aws(
            "application-autoscaling", "describe-scheduled-actions", "--service-namespace", "ecs",
            "--scalable-dimension", "ecs:service:DesiredCount", "--scheduled-action-names", name,
            "--resource-id", resource, "--no-paginate",
        ), "ScheduledActions")
        ops.require(not rows, f"ECS scaling schedule {identity} is still present")

    def _verify_emr_key_absent(self, identity, _before):
        """A deleted key is PendingDeletion for its 7-day window, then not found."""
        try:
            metadata = _reply(_reply(self.target.aws("kms", "describe-key", "--key-id", identity)).get("KeyMetadata"))
        except ops.AwsCommandError as error:
            if error.code == "NotFoundException":
                return
            raise
        ops.require(metadata.get("KeyState") == "PendingDeletion", f"EMR EBS key {identity} is still present")

    def _verify_emr_alias_absent(self, identity, before):
        key = before.get("target_key_id")
        ops.require(isinstance(key, str) and re.fullmatch(r"[a-f0-9-]{36}", key), "saved alias lacks its key")
        try:
            rows = _records(self.target.aws("kms", "list-aliases", "--key-id", key), "Aliases")
        except ops.AwsCommandError as error:
            if error.code == "NotFoundException":
                return
            raise
        ops.require(all(row.get("AliasName") != identity for row in rows), f"KMS alias {identity} is still present")

    def _verify_security_configuration_absent(self, identity, _before):
        try:
            self.target.aws("emr", "describe-security-configuration", "--name", identity)
        except ops.AwsCommandError as error:
            if error.code == "InvalidRequestException":
                return
            raise
        raise ops.OperationError(f"EMR security configuration {identity} is still present")

    @staticmethod
    def _verify_intent_record_absent(_identity, _before):
        # The intent record (P14-T16) is Terraform state only, with no AWS object to read back;
        # verify_after already proved it left state before this readback runs.
        return None

    def _verify_role_policy_absent(self, identity, _before):
        role, name = identity.split(":", 1)
        try:
            self.target.aws("iam", "get-role-policy", "--role-name", role, "--policy-name", name)
        except ops.AwsCommandError as error:
            if error.code == "NoSuchEntity":
                return
            raise
        raise ops.OperationError(f"IAM role policy {identity} is still present")

    def _verify_dashboard_absent(self, identity, _before):
        try:
            self.target.aws("cloudwatch", "get-dashboard", "--dashboard-name", identity)
        except ops.AwsCommandError as error:
            if error.code in {"ResourceNotFound", "ResourceNotFoundException"}:
                return
            raise
        raise ops.OperationError(f"CloudWatch dashboard {identity} is still present")

    def _verify_snapshot(self, cluster, snapshot):
        rows = _records(self.target.aws(
            "neptune", "describe-db-cluster-snapshots", "--db-cluster-snapshot-identifier", snapshot,
        ), "DBClusterSnapshots")
        ops.require(len(rows) == 1 and rows[0].get("DBClusterIdentifier") == cluster
                    and rows[0].get("DBClusterSnapshotIdentifier") == snapshot
                    and rows[0].get("Status") == "available" and rows[0].get("StorageEncrypted") is True,
                    "the required encrypted Neptune final snapshot has not been verified")


HELP = """\
Human-only scoped course cleanup. Run it from your own terminal, never from an agent
session: it refuses before any AWS call when CLAUDECODE, SCHOLARCHAIN_ROLE or a Codex
marker is set.

Apply mode needs every option below except --inventory and --out.

--confirm must be exactly:  cleanup:course:<12-digit account>
  for example cleanup:course:111122223333 (same account as --account).

Human gate (docs/agent-runs/phase-NN/human-gate.md on main), one `NAME: value` line each:
  APPROVED-ACCOUNT                     the course account
  APPROVED-REGION                      us-east-2
  APPROVED-ENVIRONMENT                 course
  APPROVED-COMMIT                      the clean checked-out HEAD
  APPROVED-OPERATION                   cleanup
  APPROVED-PLAN-SHA256                 sha256 of --plan
  APPROVED-CLEANUP-BACKEND-SHA256      sha256 of --backend-config
  APPROVED-CLEANUP-DELETE-LIST-SHA256  sha256 of --reviewed-deletions
  APPROVED-CLEANUP-BEFORE-SHA256       sha256 of --reviewed-before
  APPROVED-CLEANUP-ARCHIVE-SHA256      sha256 of --archive
  COST-ESTIMATE-USD                    must not exceed BUDGET-REMAINING-USD
  BUDGET-REMAINING-USD                 what is left of the $25 course cap

Step 1: make the delete-only plan with plan.sh --cleanup (--var-file is the reviewed
tfvars and --backend-config the backend config the deploy used; --help lists the rest).
It refuses any non-delete change and prints the plan SHA-256 for the gate.
For --retire-neptune, plan.sh --cleanup --help gives the manual Neptune preparation
commands that must be applied first.

Step 2, read-only: --inventory --out <dir outside the repo> with --plan,
--backend-config and --archive writes before-inventory.json and a draft
reviewed-deletions.json, prints the five SHA-256 values, and never applies or deletes.
The receipt and the output directory must be outside the repository.

Terraform is interrupted (SIGINT) and given time to release the state lock when
--apply-deadline-seconds (default 3600, 600 to 14400) runs out. It is never killed.
"""


def _parser():
    parser = argparse.ArgumentParser(
        prog="cleanup.sh", description=HELP,
        formatter_class=lambda prog: argparse.RawDescriptionHelpFormatter(prog, width=88),
    )
    parser.add_argument("--inventory", action="store_true",
                        help="read-only: write the before inventory and a draft deletion list")
    parser.add_argument("--out", type=Path, help="existing directory outside the repository")
    parser.add_argument("--apply-deadline-seconds", type=int, metavar="N",
                        help="stop Terraform with SIGINT after N seconds (default 3600)")
    for option in ("account", "profile", "environment", "confirm"):
        parser.add_argument(f"--{option}")
    parser.add_argument("--human-gate", help="docs/agent-runs/phase-NN/human-gate.md")
    for option in ("plan", "backend-config", "reviewed-deletions", "reviewed-before", "archive",
                   "archive-manifest", "receipt"):
        parser.add_argument(f"--{option}", type=Path)
    return parser


def main(argv=None):
    parser = _parser()
    args = parser.parse_args(argv)
    required = ["account", "profile", "environment", "confirm"]
    required += (["plan", "backend_config", "archive", "out"] if args.inventory else
                 ["human_gate", "plan", "backend_config", "reviewed_deletions", "reviewed_before",
                  "archive", "archive_manifest", "receipt"])
    absent = [name for name in required if getattr(args, name) is None]
    if absent:
        parser.error("missing required options: " + ", ".join(
            "--" + name.replace("_", "-") for name in absent))
    try:
        dispatch(args)
    except (ops.OperationError, core.CleanupError, OSError, ValueError, RecursionError) as error:
        print(f"==> cleanup refused or unverified: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
