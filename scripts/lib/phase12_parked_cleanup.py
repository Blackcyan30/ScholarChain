"""P12-B3 draft retained for human review, with no entry point or wrapper integration.

The parked plan selection used the following additional plan arguments.
The human owns any future integration of this draft.
"""

from phase12_ops import (
    STATEFUL, candidate, parse_json, planned_services, require, sha256, step,
)


PARKED_CLEANUP_PLAN_FLAGS = ("-destroy", "-var=course_cleanup_enabled=true")


def cleanup_inventory(document):
    counts = {name: 0 for name in ("create", "update", "delete")}
    notable = {"stateful": [], "iam": [], "high_cost": []}
    for item in document.get("resource_changes", []):
        actions = item["change"]["actions"]
        if actions in (["no-op"], ["read"]):
            continue
        require(actions == ["delete"], "cleanup plan includes a change other than deletion")
        counts["delete"] += 1
        kind = item["type"]
        detail = {"address": item["address"], "actions": actions}
        if kind in STATEFUL:
            notable["stateful"].append(detail)
        if kind.startswith("aws_iam_"):
            notable["iam"].append(detail)
        if kind.startswith(("aws_ecs_", "aws_emr_", "aws_neptune_", "aws_nat_", "aws_lb")):
            notable["high_cost"].append(detail)
    require(counts["delete"] > 0, "cleanup plan has no resource inventory")
    require(not planned_services(document), "cleanup plans may not start runtime tasks")
    return {"actions": counts, **notable}


def cleanup(args, target):
    path, backend, receipt = candidate(args, target, {"cleanup"})
    require(args.confirm == f"scholarchain-course:{target.account}",
            "cleanup requires explicit human confirmation of the course account")
    target.identify()
    target.init(backend)
    document = parse_json(target.tf("show", "-json", str(path)), "saved Terraform plan")
    require(cleanup_inventory(document) == receipt["summary"],
            "cleanup inventory changed since review")
    step("reviewed cleanup inventory")
    target.tf("show", "-no-color", str(path), live_output=True)
    require(sha256(path) == receipt["planSha256"], "cleanup plan changed before application")
    step(f"apply human-approved cleanup plan {receipt['planSha256']}")
    target.tf("apply", "-input=false", "-lock-timeout=60s", str(path), timeout=900, live_output=True)
