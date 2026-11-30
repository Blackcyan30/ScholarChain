"""Shared identities for reviewed course resource retirement."""

from dataclasses import asdict, dataclass
import hashlib
import json
import re


REGION = "us-east-2"
ENVIRONMENT = "course"
AWS_PROVIDER = "registry.terraform.io/hashicorp/aws"
PLAN_FORMAT_VERSION = "1.2"
COURSE_NAME = "scholarchain-course"
RUNTIME_ROLES = r'\["(query|graph|evidence|worker)"\]'
PURPOSES = r"service-health|pipeline|elasticity"
BUILTIN_PROVIDER = "terraform.io/builtin/terraform"
# P14-T16: emr.tf's intent record for the EMR security configuration, a Terraform-only value
# (no AWS object). It is the one managed resource of the builtin provider; the window keeps it.
INTENT_ADDRESS = "terraform_data.emr_security_configuration_intent[0]"
RESOURCE_ADDRESS = (r'(?:aws_[a-z0-9_]+\.[a-z0-9_]+(?:\[(?:[0-9]+|"[A-Za-z0-9_-]+")\])?|'
                    + re.escape(INTENT_ADDRESS) + ")")
BUCKET = r"[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]"


def resource_provider(address):
    """The only provider a managed resource at this address may belong to."""
    return BUILTIN_PROVIDER if address == INTENT_ADDRESS else AWS_PROVIDER


class RetirementError(ValueError):
    """A retirement precondition or inventory verification failed."""


@dataclass(frozen=True)
class RetirementTarget:
    account: str
    commit: str
    environment: str = ENVIRONMENT
    region: str = REGION


@dataclass(frozen=True, order=True)
class ResourceIdentity:
    address: str
    physical_id: str


@dataclass(frozen=True)
class ProtectedResources:
    archive_bucket: str
    archive_key_arn: str
    backend_bucket: str
    backend_state_key: str
    backend_key_arn: str | None = None


@dataclass(frozen=True)
class Inventory:
    account: str
    protected: ProtectedResources
    resources: tuple[ResourceIdentity, ...]


@dataclass(frozen=True, order=True)
class DashboardEvidence:
    name: str
    definition_sha256: str
    screenshot_sha256: str


@dataclass(frozen=True)
class ArchiveAcceptance:
    target: RetirementTarget
    bucket: str
    key_arn: str
    manifest_sha256: str
    dashboards: tuple[DashboardEvidence, ...] = ()


def _require(condition, message):
    if not condition:
        raise RetirementError(message)


def _matches(pattern, value):
    return isinstance(value, str) and re.fullmatch(pattern, value) is not None


def _sha(value):
    return _matches(r"[0-9a-f]{64}", value)


def _validate_target(target):
    _require(isinstance(target, RetirementTarget) and _matches(r"[0-9]{12}", target.account)
             and _matches(r"[0-9a-f]{40}", target.commit)
             and target.environment == ENVIRONMENT and target.region == REGION,
             "invalid retirement course target")


def _key_arn(account, value):
    key_id = r"(?:[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}|mrk-[a-f0-9]{32})"
    return _matches(rf"arn:aws:kms:{REGION}:{account}:key/{key_id}", value)


def _validate_protected(account, protected):
    _require(isinstance(protected, ProtectedResources)
             and _matches(BUCKET, protected.archive_bucket)
             and _matches(BUCKET, protected.backend_bucket)
             and _key_arn(account, protected.archive_key_arn)
             and (protected.backend_key_arn is None or _key_arn(account, protected.backend_key_arn))
             and _matches(r"[A-Za-z0-9_./-]{1,1024}", protected.backend_state_key)
             and not ({"", ".", ".."} & set(protected.backend_state_key.split("/"))),
             "invalid protected identities")


def _validate_inventory(inventory):
    _require(isinstance(inventory, Inventory)
             and _matches(r"[0-9]{12}", inventory.account), "invalid inventory account")
    _validate_protected(inventory.account, inventory.protected)
    return _resource_list(inventory.resources)


def _resource_list(resources):
    _require(isinstance(resources, (list, tuple)), "invalid resource inventory or list")
    for resource in resources:
        _require(isinstance(resource, ResourceIdentity)
                 and _matches(RESOURCE_ADDRESS, resource.address)
                 and _matches(r"[!-~]{1,2048}", resource.physical_id),
                 "invalid resource identity")
    _require(len({item.address for item in resources}) == len(resources),
             "duplicate resource address in inventory or list")
    return tuple(sorted(resources))


def managed_identity(address, values):
    """Select the provider deletion identity from a plan or observed state."""
    _require(_matches(RESOURCE_ADDRESS, address) and isinstance(values, dict),
             "invalid managed resource identity")
    # The task definition's Terraform ID is only its family. Deregistration uses
    # the precise ARN, including the revision, in AWS provider 6.73.0.
    field = "arn" if address.startswith("aws_ecs_task_definition.") else "id"
    return ResourceIdentity(address, values.get(field))


def _digest(kind, contents):
    envelope = {"schemaVersion": 1, "kind": kind, "contents": contents}
    text = json.dumps(envelope, sort_keys=True, separators=(",", ":"), allow_nan=False)
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def inventory_digest(inventory):
    resources = _validate_inventory(inventory)
    return _digest("cleanup-inventory", {
        "account": inventory.account,
        "protected": asdict(inventory.protected),
        "resources": [asdict(item) for item in resources],
    })


def archive_digest(archive):
    _require(isinstance(archive, ArchiveAcceptance), "missing archive acceptance")
    _validate_target(archive.target)
    _require(_matches(BUCKET, archive.bucket) and _key_arn(archive.target.account, archive.key_arn)
             and _sha(archive.manifest_sha256), "invalid archive acceptance")
    _require(isinstance(archive.dashboards, tuple), "invalid archived dashboard evidence")
    for evidence in archive.dashboards:
        _require(isinstance(evidence, DashboardEvidence) and _dashboard_name(evidence.name)
                 and _sha(evidence.definition_sha256) and _sha(evidence.screenshot_sha256),
                 "invalid archived dashboard evidence")
    _require(len({evidence.name for evidence in archive.dashboards}) == len(archive.dashboards),
             "duplicate archived dashboard evidence")
    return _digest("cleanup-archive-acceptance", {
        **asdict(archive),
        "dashboards": [asdict(item) for item in sorted(archive.dashboards)],
    })


def _dashboard_name(value):
    return _matches(rf"{COURSE_NAME}(?:-(?:{PURPOSES}))?", value)


def validate_deletion_identity(resource):
    kind = resource.address.split(".", 1)[0]
    match = re.search(RUNTIME_ROLES + "$", resource.address)
    patterns = {
        "aws_eip": r"eipalloc-[a-f0-9]{8,17}",
        "aws_nat_gateway": r"nat-[a-f0-9]{8,17}",
        "aws_route": r"r-rtb-(?:[a-f0-9]{8}|[a-f0-9]{17})[0-9]{1,10}",
        "aws_vpc_security_group_egress_rule": r"sgr-[a-f0-9]{8,17}",
        "aws_neptune_cluster_instance": rf"{COURSE_NAME}-graph-writer",
    }
    if match:
        role = match[1]
        patterns["aws_appautoscaling_scheduled_action"] = (
            rf"{role}-course-stop-ecs-service/{COURSE_NAME}-runtime/{role}"
        )
    _require(kind in patterns and _matches(patterns[kind], resource.physical_id),
             "saved plan contains a non-course physical deletion identity")


def verify_retained(before, after, deletions):
    """Confirm that exactly the reviewed physical identities left managed state."""
    identities = set(_validate_inventory(before))
    _require(isinstance(after, Inventory) and after.account == before.account,
             "after inventory belongs to another account")
    _require(after.protected == before.protected, "after inventory changed protected identities")
    actual = _validate_inventory(after)
    retained = tuple(sorted(identities - set(deletions)))
    _require(actual == retained, "after inventory differs from the reviewed retained set")
    return retained
