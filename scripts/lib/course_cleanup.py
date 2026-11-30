"""Pure gates for a human-operated, scoped course cleanup.

The dispatcher supplies authenticated identities, independently observed inventories,
the decoded saved plan and its file digest, and verified archive evidence. This
module validates their binding and never executes commands or gathers state itself.
"""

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
# A quoted for_each key may hold any printable ASCII except the quote and backslash
# (for example a CIDR such as "203.0.113.4/32"). This only names retained state; the
# deletion allowlist below stays an exact list.
BUILTIN_PROVIDER = "terraform.io/builtin/terraform"
# P14-T16: emr.tf's intent record for the EMR security configuration, a Terraform-only value
# (no AWS object) whose change replaces the configuration. It is the one managed resource of
# the builtin provider, and it is deleted only together with the configuration.
INTENT_ADDRESS = "terraform_data.emr_security_configuration_intent[0]"
CONFIGURATION_ADDRESS = "aws_emr_security_configuration.bounded[0]"
UUID = r"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
RESOURCE_ADDRESS = (r'(?:aws_[a-z0-9_]+\.[a-z0-9_]+(?:\[(?:[0-9]+|"[ !#-\[\]-~]{1,256}")\])?|'
                    + re.escape(INTENT_ADDRESS) + ")")
BUCKET = r"[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]"
# Name of each scaling policy after its role, exactly as runtime.tf names it.
POLICY_SUFFIXES = {"runtime_cpu": "cpu-target", "runtime_backlog": "backlog-target",
                   "runtime_wake": "wake-from-zero"}


# These root addresses are the short-lived parts of the course stack. All storage,
# its controls, the archive and backend keys, workflow/IAM roles and foundation resources
# are retained. The Terraform-owned EMR EBS key encrypts only terminated EMR volumes; with
# course_retire_emr_ebs_key its key, alias, security configuration and the two role
# policies that grant it are deleted (P14-T2-R1), with the configuration's intent record
# (P14-T16); the Spot grant is not allowlisted.
DELETABLE_ADDRESSES = re.compile("|".join((
    r"aws_eip\.nat\[0\]",
    r"aws_nat_gateway\.private_egress\[0\]",
    r'aws_route\.app_egress\["us-east-2[a-z]"\]',
    r'aws_vpc_security_group_egress_rule\.private_https\["[a-z0-9_-]+"\]',
    rf"aws_ecs_(?:service|task_definition)\.runtime{RUNTIME_ROLES}",
    rf"aws_appautoscaling_target\.runtime{RUNTIME_ROLES}",
    rf"aws_appautoscaling_scheduled_action\.runtime_stop{RUNTIME_ROLES}",
    r'aws_appautoscaling_policy\.runtime_cpu\["(?:query|graph)"\]',
    r'aws_appautoscaling_policy\.runtime_(?:backlog|wake)\["worker"\]',
    r'aws_cloudwatch_metric_alarm\.runtime_wake\["worker"\]',
    r"aws_lb\.runtime\[0\]",
    r"aws_lb_listener\.https\[0\]",
    rf"aws_lb_(?:target_group|listener_rule)\.runtime{RUNTIME_ROLES}",
    r"aws_neptune_(?:cluster|cluster_instance|subnet_group|cluster_parameter_group)\.graph\[0\]",
    rf'aws_cloudwatch_dashboard\.course(?:\["(?:{PURPOSES})"\])?',
    r"aws_cloudwatch_dashboard\.(?:service_health|pipeline|elasticity)",
    r"aws_kms_key\.emr_ebs\[0\]",
    r"aws_kms_alias\.emr_ebs\[0\]",
    r"aws_emr_security_configuration\.bounded\[0\]",
    r'aws_iam_role_policy\.emr_storage_key\["(?:service|ec2)"\]',
    re.escape(INTENT_ADDRESS),
)))
EMR_KEY_WINDOW_DAYS = 7


def resource_provider(address):
    """The only provider a managed resource at this address may belong to."""
    return BUILTIN_PROVIDER if address == INTENT_ADDRESS else AWS_PROVIDER


class CleanupError(ValueError):
    """A cleanup precondition or inventory verification failed."""


@dataclass(frozen=True)
class CleanupTarget:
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
class CleanupInventory:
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
    target: CleanupTarget
    bucket: str
    key_arn: str
    manifest_sha256: str
    dashboards: tuple[DashboardEvidence, ...] = ()


@dataclass(frozen=True)
class CleanupApproval:
    target: CleanupTarget
    plan_sha256: str
    deletion_sha256: str
    before_sha256: str
    archive_sha256: str
    operation: str = "cleanup"


@dataclass(frozen=True)
class AuthorizedCleanup:
    deletions: tuple[ResourceIdentity, ...]
    before: CleanupInventory


def _require(condition, message):
    if not condition:
        raise CleanupError(message)


def _matches(pattern, value):
    return isinstance(value, str) and re.fullmatch(pattern, value) is not None


def _sha(value):
    return _matches(r"[0-9a-f]{64}", value)


def _validate_target(target):
    _require(isinstance(target, CleanupTarget) and _matches(r"[0-9]{12}", target.account)
             and _matches(r"[0-9a-f]{40}", target.commit)
             and target.environment == ENVIRONMENT and target.region == REGION,
             "invalid cleanup course target")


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
    _require(isinstance(inventory, CleanupInventory)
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


def deletion_digest(resources):
    return _digest("cleanup-delete-list", [asdict(item) for item in _resource_list(resources)])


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


def _plan_variables(plan, target):
    _require(isinstance(plan, dict) and plan.get("format_version") == PLAN_FORMAT_VERSION
             and plan.get("applyable") is True and plan.get("complete") is True
             and plan.get("errored") is False
             and not any(plan.get(field) for field in (
                 "resource_drift", "deferred_changes", "action_invocations",
                 "deferred_action_invocations",
             )), "expected a complete, applicable saved plan without drift or deferred work")
    variables = plan.get("variables")
    _require(isinstance(variables, dict), "missing saved plan variables")

    def value(name):
        variable = variables.get(name)
        return variable.get("value") if isinstance(variable, dict) else None

    _require(value("course_cleanup_enabled") is True, "course cleanup is disabled")
    _require(value("ephemeral") is True and value("environment") == target.environment
             and value("region") == target.region and value("aws_account_id") == target.account,
             "saved plan does not match the ephemeral course target")


def _deletion(item, target):
    _require(isinstance(item, dict) and isinstance(item.get("change"), dict),
             "invalid saved plan resource change")
    action = item["change"]
    actions = action.get("actions")
    _require(not ("previous_address" in item or "deposed" in item or action.get("importing")
                  or action.get("replace_paths")), "cleanup permits only direct deletions")
    if actions == ["no-op"] or (actions == ["read"] and item.get("mode") == "data"):
        return None
    before = action.get("before")
    _require(actions == ["delete"] and isinstance(before, dict) and "after" in action
             and action["after"] is None and item.get("mode") == "managed",
             "cleanup permits only direct deletions")
    address = item.get("address")
    _require(isinstance(address, str) and DELETABLE_ADDRESSES.fullmatch(address)
             and item.get("provider_name") == resource_provider(address)
             and item.get("type") == address.split(".", 1)[0],
             "cleanup would delete a protected or unsupported resource")
    resource = managed_identity(address, before)
    _validate_deletion_identity(resource, before, target)
    return resource


def _validate_deletion_identity(resource, before, target):
    kind = resource.address.split(".", 1)[0]
    match = re.search(RUNTIME_ROLES + "$", resource.address)
    role = match[1] if match else ""
    policy = re.match(r"aws_appautoscaling_policy\.(runtime_[a-z]+)", resource.address)
    policy = policy[1] if policy else "runtime_cpu"
    account_location = f"{target.region}:{target.account}"
    lb_arn = rf"arn:aws:elasticloadbalancing:{account_location}:"
    service = rf"service/{COURSE_NAME}-runtime/{role}"
    lb_name = rf"{COURSE_NAME}-runtime/[a-f0-9]+"
    identity_patterns = {
        "aws_eip": r"eipalloc-[a-f0-9]{8,17}",
        "aws_nat_gateway": r"nat-[a-f0-9]{8,17}",
        "aws_route": r"r-rtb-(?:[a-f0-9]{8}|[a-f0-9]{17})[0-9]{1,10}",
        "aws_vpc_security_group_egress_rule": r"sgr-[a-f0-9]{8,17}",
        "aws_ecs_service": rf"arn:aws:ecs:{account_location}:{service}",
        "aws_ecs_task_definition":
            rf"arn:aws:ecs:{account_location}:task-definition/{COURSE_NAME}-{role}:[1-9][0-9]*",
        "aws_appautoscaling_target": service,
        "aws_appautoscaling_scheduled_action": rf"{role}-course-stop-ecs-{service}",
        # The provider ID of a scaling policy is its name, which runtime.tf derives from the role.
        "aws_appautoscaling_policy": rf"{role}-(?:{POLICY_SUFFIXES[policy]})",
        "aws_cloudwatch_metric_alarm": rf"{COURSE_NAME}-{role}-wake-from-zero",
        "aws_lb": rf"{lb_arn}loadbalancer/app/{lb_name}",
        "aws_lb_listener": rf"{lb_arn}listener/app/{lb_name}/[a-f0-9]+",
        "aws_lb_listener_rule": rf"{lb_arn}listener-rule/app/{lb_name}/[a-f0-9]+/[a-f0-9]+",
        "aws_lb_target_group": rf"{lb_arn}targetgroup/{COURSE_NAME[:18]}-{role}/[a-f0-9]+",
        "aws_neptune_cluster": rf"{COURSE_NAME}-graph",
        "aws_neptune_cluster_instance": rf"{COURSE_NAME}-graph-writer",
        "aws_neptune_subnet_group": rf"{COURSE_NAME}-graph",
        "aws_neptune_cluster_parameter_group": rf"{COURSE_NAME}-graph",
        "aws_kms_key": r"[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}",
        "aws_kms_alias": rf"alias/{COURSE_NAME}-emr-ebs",
        "aws_emr_security_configuration": rf"{COURSE_NAME}-bounded-v1",
        "aws_iam_role_policy": rf"{COURSE_NAME}-emr-(?:service|ec2):use-approved-ebs-key",
        "terraform_data": UUID,
    }
    valid = (_dashboard_name(resource.physical_id) if kind == "aws_cloudwatch_dashboard"
             else _matches(identity_patterns[kind], resource.physical_id))
    _require(valid, "saved plan contains a non-course physical deletion identity")
    if kind == "aws_iam_role_policy":
        role = re.search(r'\["(service|ec2)"\]$', resource.address)[1]
        _require(resource.physical_id == f"{COURSE_NAME}-emr-{role}:use-approved-ebs-key",
                 "saved plan contains a non-course physical deletion identity")
    if kind == "terraform_data":
        _require(_sha(before.get("input")), "the intent record must hold the configuration SHA-256")
    if kind == "aws_kms_key":
        _require(before.get("deletion_window_in_days") == EMR_KEY_WINDOW_DAYS and before.get("multi_region") is False,
                 "the EMR EBS key must keep its reviewed 7-day single-Region deletion")
    if kind == "aws_neptune_cluster":
        _require(before.get("deletion_protection") is False,
                 "Neptune deletion protection remains enabled")
        _require(before.get("skip_final_snapshot") is False
                 and before.get("final_snapshot_identifier") == f"{COURSE_NAME}-graph-final",
                 "Neptune cleanup requires its configured final snapshot")


def planned_deletions(plan, target):
    """Return the sorted list for human review from a decoded saved Terraform plan."""
    _validate_target(target)
    _plan_variables(plan, target)
    changes = plan.get("resource_changes")
    _require(isinstance(changes, list), "missing saved plan resource changes")
    candidates = [_deletion(item, target) for item in changes]
    resources = _resource_list([item for item in candidates if item is not None])
    _require(resources, "saved plan has no cleanup deletions")
    addresses = {item.address for item in resources}
    _require(INTENT_ADDRESS not in addresses or CONFIGURATION_ADDRESS in addresses,
             "the intent record is deleted only with the EMR security configuration")
    return resources


def authorize_cleanup(plan, *, target, plan_sha256, approval, reviewed_deletions, before,
                      protected, archive):
    """Reconcile the saved plan, reviewed deletion list, and authenticated receipts."""
    deletions = planned_deletions(plan, target)
    reviewed = _resource_list(reviewed_deletions)
    _require(deletions == reviewed, "saved plan differs from the reviewed deletion list")
    inventory = _validate_inventory(before)
    _require(before.account == target.account and set(deletions) <= set(inventory),
             "before inventory does not match the cleanup target and deletions")
    _validate_protected(target.account, protected)
    _require(before.protected == protected, "before inventory differs from protected identities")
    protected_ids = set(asdict(protected).values())
    # A KMS key's physical deletion ID is its key ID (UUID), the protected identity its ARN: match both.
    protected_ids |= {value.rsplit("/", 1)[1] for value in protected_ids
                      if isinstance(value, str) and value.startswith("arn:aws:kms:")}
    _require(not any(item.physical_id in protected_ids for item in deletions),
             "cleanup would delete a protected identity")

    archive_sha256 = archive_digest(archive)
    _require(archive.target == target and archive.bucket == protected.archive_bucket
             and archive.key_arn == protected.archive_key_arn,
             "evidence does not match the approved release and protected archive")
    dashboards = {item.physical_id for item in deletions
                  if item.address.startswith("aws_cloudwatch_dashboard.")}
    _require(dashboards <= {item.name for item in archive.dashboards},
             "missing archived dashboard definition or screenshot")
    _require(_sha(plan_sha256) and approval == CleanupApproval(
        target, plan_sha256, deletion_digest(reviewed), inventory_digest(before), archive_sha256,
    ), "missing or mismatched human approval for cleanup")
    return AuthorizedCleanup(deletions, CleanupInventory(before.account, protected, inventory))


def verify_after(authorized, after):
    """Report every retained identity after exact reconciliation with the approved before."""
    before = authorized.before
    _require(isinstance(after, CleanupInventory) and after.account == before.account,
             "after inventory belongs to another account")
    _require(after.protected == before.protected, "after inventory changed protected identities")
    actual = _validate_inventory(after)
    retained = tuple(sorted(set(before.resources) - set(authorized.deletions)))
    _require(actual == retained, "after inventory differs from the reviewed retained set")
    return retained
