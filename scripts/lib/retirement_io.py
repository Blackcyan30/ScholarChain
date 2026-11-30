"""File, archive and physical readback shared by reviewed retirement operations."""

import base64
from contextlib import contextmanager
from dataclasses import dataclass
from datetime import datetime, timezone
import hashlib
import io
import json
import os
from pathlib import Path
import re
import stat
from tempfile import TemporaryDirectory
import zipfile

if __package__:
    from . import retirement_core as core, phase12_ops as ops, release_tools
else:
    import retirement_core as core
    import phase12_ops as ops
    import release_tools


ARTIFACT_LIMIT = 128 * 1024
PLAN_LIMIT = 64 * 1024 * 1024
ABSENCE_QUERIES = {
    "aws_eip": ("ec2", "describe-addresses", "--allocation-ids", "Addresses", "AllocationId",
                ("InvalidAllocationID.NotFound",)),
    "aws_nat_gateway": ("ec2", "describe-nat-gateways", "--nat-gateway-ids", "NatGateways",
                        "NatGatewayId", ("NatGatewayNotFound",)),
    "aws_vpc_security_group_egress_rule": (
        "ec2", "describe-security-group-rules", "--security-group-rule-ids", "SecurityGroupRules",
        "SecurityGroupRuleId", ("InvalidSecurityGroupRuleId.NotFound",),
    ),
    "aws_neptune_cluster": ("neptune", "describe-db-clusters", "--db-cluster-identifier", "DBClusters",
                            "DBClusterIdentifier", ("DBClusterNotFound", "DBClusterNotFoundFault")),
    "aws_neptune_cluster_instance": (
        "neptune", "describe-db-instances", "--db-instance-identifier", "DBInstances",
        "DBInstanceIdentifier", ("DBInstanceNotFound", "DBInstanceNotFoundFault"),
    ),
}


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
    ops.require(len(result) == len(entries), "duplicate keys in reviewed retirement file")
    return result


def _document(data, fields):
    value = json.loads(data, object_pairs_hook=_unique_keys)
    _fields(value, fields | {"schemaVersion"})
    ops.require(type(value["schemaVersion"]) is int and value["schemaVersion"] == 1,
                "unsupported retirement receipt version")
    return value


def _fields(value, fields):
    ops.require(isinstance(value, dict) and value.keys() == fields,
                "unexpected fields in reviewed retirement file")


def _rows(value):
    ops.require(isinstance(value, list), "expected an array in reviewed retirement file")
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
    return core.Inventory(document["account"], core.ProtectedResources(**protected),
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
    target = core.RetirementTarget(**document["target"])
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


def _backend_identity(data, account, protected):
    """Recognize the approved course backend template and optional explicit KMS key."""
    values = {}
    for line in data.decode("utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        field = re.fullmatch(r"(bucket|key|allowed_account_ids|kms_key_id)\s*=\s*(.+)", line)
        ops.require(field is not None and field[1] not in values, "invalid protected backend config")
        values[field[1]] = json.loads(field[2])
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
                    "reserved retirement evidence path changed")
        with os.fdopen(os.dup(self.file_fd), "w", encoding="utf-8") as output:
            output.write(ops.receipt_text(record))
            output.flush()
            os.fsync(output.fileno())
        ops.require(self.is_reserved(), "reserved retirement evidence path changed")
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
            raise ops.OperationError("could not reserve retirement evidence output paths") from None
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


class AwsRetirementReadback:
    """Read the selected account without authorizing or applying a deletion."""

    target: ops.Target

    def show_saved_plan(self, plan):
        # The cached Terraform provider only decodes the local saved plan here.
        return ops.parse_json(self.target.tf("show", "-json", str(plan)), "saved retirement plan")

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
        inventory = core.Inventory(self.target.account, protected, tuple(sorted(identities)))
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

    def _services(self, *arns):
        response = self.target.aws("ecs", "describe-services", "--cluster", f"{core.COURSE_NAME}-runtime",
                                   "--services", *arns)
        return _records(response, "services"), _records(response, "failures")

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

    def _verify_schedule_absent(self, identity, before):
        name, resource = before.get("name"), before.get("resource_id")
        ops.require(identity == f"{name}-ecs-{resource}", "saved scaling schedule identity differs")
        rows = _records(self.target.aws(
            "application-autoscaling", "describe-scheduled-actions", "--service-namespace", "ecs",
            "--scalable-dimension", "ecs:service:DesiredCount", "--scheduled-action-names", name,
            "--resource-id", resource, "--no-paginate",
        ), "ScheduledActions")
        ops.require(not rows, f"ECS scaling schedule {identity} is still present")

    def _verify_snapshot(self, cluster, snapshot):
        rows = _records(self.target.aws(
            "neptune", "describe-db-cluster-snapshots", "--db-cluster-snapshot-identifier", snapshot,
        ), "DBClusterSnapshots")
        ops.require(len(rows) == 1 and rows[0].get("DBClusterIdentifier") == cluster
                    and rows[0].get("DBClusterSnapshotIdentifier") == snapshot
                    and rows[0].get("Status") == "available" and rows[0].get("StorageEncrypted") is True,
                    "the required encrypted Neptune final snapshot has not been verified")

    def _verify_special_absence(self, kind, identity, before):
        readers = {
            "aws_route": self._verify_route_absent,
            "aws_appautoscaling_scheduled_action": self._verify_schedule_absent,
        }
        reader = readers.get(kind)
        ops.require(reader is not None, f"no provider readback for {kind}")
        reader(identity, before)
