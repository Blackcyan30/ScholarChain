"""Produce the delete-only saved plan that `cleanup.sh` consumes (`plan.sh --cleanup`).

Run the same reviewed tfvars file and backend config the deploy used.
The operation sets `course_cleanup_enabled=true` and `pipeline_accepts_new_runs=false`,
leaves out the runtime image variables (so the ECS services, task definitions, scaling
and load balancer parts are planned for deletion) and adds the retirements you name.
It saves the `.tfplan` outside the repository and prints the full Terraform plan, the
add/change/destroy counts, every deletion and the SHA-256 values for the human gate.
It refuses, and removes the saved plan, when the plan has any non-delete change, deletes
anything outside the cleanup allowlist, or touches the evidence archive, its KMS key or
the state backend. It never applies, and the tests run it with a fake Terraform only.
"""

import argparse
import hashlib
import json
from pathlib import Path
import re
import sys

if __package__:
    from . import course_cleanup as core, course_cleanup_cli as cli, phase12_ops as ops
else:
    import course_cleanup as core
    import course_cleanup_cli as cli
    import phase12_ops as ops


QUIET_ACTIONS = (["no-op"], ["read"])
PROTECTED_TYPES = ("aws_s3_bucket", "aws_kms_", "aws_dynamodb_", "aws_ecr_", "aws_s3vectors_")
VAR_FILE_LIMIT = 256 * 1024
REQUIRED_VARIABLES = ("owner", "expiration_date")
# Booleans go through a generated var-file, never `-var=`: the saved plan records a
# `-var` value as the string "true", which the cleanup dispatcher rightly rejects.
RETIREMENTS = {
    "retire_nat": ("course_retire_nat",),
    "retire_neptune": ("course_unlock_neptune_deletion", "course_retire_neptune"),
    "delete_dashboards": ("delete_course_dashboards",),
    "retire_emr_ebs_key": ("course_retire_emr_ebs_key",),
}
# The only KMS resources a cleanup may delete: the Terraform-owned EMR EBS key and its alias.
# Every other aws_kms_* change, and any change naming a protected identity, is still refused.
RETIRABLE_KMS = frozenset({"aws_kms_key.emr_ebs[0]", "aws_kms_alias.emr_ebs[0]"})


def _var_file(path):
    ops.require(path.is_file() and 0 < path.stat().st_size <= VAR_FILE_LIMIT,
                "expected a bounded regular --var-file")
    text = path.read_text(encoding="utf-8")
    for name in REQUIRED_VARIABLES:
        ops.require(re.search(rf"^\s*{name}\s*=", text, re.MULTILINE),
                    f"--var-file must set {name} (the reviewed tfvars the deploy used)")


def _tfvars_retirements(variables):
    """Retirements the reviewed tfvars file itself switches on (the plan honours them)."""
    text = variables.read_text(encoding="utf-8")
    return [name for name, names in RETIREMENTS.items()
            if any(re.search(rf"^\s*{variable}\s*=\s*true\s*(#.*)?$", text, re.MULTILINE)
                   for variable in names)]


def _protected(args, target):
    """Name the evidence archive, its key and the state backend from the signed inputs."""
    archive_data = cli._verified_file(args.archive, ops.sha256(args.archive), "archive acceptance")
    document, _ = cli._archive_acceptance(archive_data)
    ops.require(core.CleanupTarget(**document["target"]) == target,
                "archive acceptance belongs to another account or commit")
    values = cli._backend_values(args.backend_config.read_bytes())
    protected = core.ProtectedResources(
        document["bucket"], document["keyArn"], values.get("bucket"), values.get("key"),
        values.get("kms_key_id"),
    )
    cli._backend_identity(args.backend_config.read_bytes(), target.account, protected)
    return protected, hashlib.sha256(archive_data).hexdigest()


def _counts(document):
    counts = {"create": 0, "update": 0, "delete": 0}
    offending = []
    for item in document.get("resource_changes", []):
        actions = item["change"]["actions"]
        if actions in QUIET_ACTIONS:
            continue
        for action in actions:
            if action in counts:  # an unknown action (for example "forget") is refused below
                counts[action] += 1
        if actions != ["delete"]:
            offending.append(f"{item['address']} {'+'.join(actions)}")
    return counts, offending


def _protected_touch(document, protected):
    names = {value for value in (protected.archive_bucket, protected.archive_key_arn,
                                 protected.backend_bucket, protected.backend_state_key,
                                 protected.backend_key_arn) if value}
    names |= {value.rsplit("/", 1)[1] for value in names if "/key/" in value}
    for item in document.get("resource_changes", []):
        if item["change"]["actions"] in QUIET_ACTIONS:
            continue
        before = item["change"].get("before") or {}
        values = {value for value in before.values() if isinstance(value, str)}
        typed = item["type"].startswith(PROTECTED_TYPES) and item["address"] not in RETIRABLE_KMS
        if typed or values & names:
            return item["address"]
    return None


def _reject(plan, overrides, message):
    plan.unlink(missing_ok=True)
    overrides.unlink(missing_ok=True)
    ops.step(f"saved plan removed: {plan}")
    raise ops.OperationError(message)


def plan_cleanup(args, target):
    commit = ops.clean_commit()
    cost = ops.usd(args.cost_usd)
    path = cli._outside_repository(args.plan, "saved plan path")
    backend, variables, archive = (item.resolve() for item in
                                   (args.backend_config, args.var_file, args.archive))
    args.backend_config, args.archive = backend, archive
    overrides = path.with_name(path.name + ".overrides.tfvars")
    ops.require(path.suffix == ".tfplan" and not path.exists() and not ops.sidecar(path).exists()
                and not overrides.exists() and path.parent.is_dir(),
                "expected a new .tfplan output path")
    _var_file(variables)
    cleanup_target = core.CleanupTarget(target.account, commit)
    protected, archive_hash = _protected(args, cleanup_target)
    backend_hash, variable_hash = ops.sha256(backend), ops.sha256(variables)
    flagged = [name for name in sorted(RETIREMENTS) if getattr(args, name)]
    # The overrides carry only the flags; the receipt also names what the tfvars file retires.
    chosen = sorted({*flagged, *_tfvars_retirements(variables)})
    names = ["course_cleanup_enabled", *(v for name in flagged for v in RETIREMENTS[name])]
    override_text = "".join(f"{name} = true\n" for name in names) + \
        "pipeline_accepts_new_runs = false\n"
    with overrides.open("x", encoding="utf-8") as output:
        output.write(override_text)
    override_hash = ops.sha256(overrides)
    ops.step(f"cleanup overrides {overrides}: {' '.join(override_text.split())}")
    # The overrides file comes last, so its values win over the reviewed tfvars file.
    flags = [f"-var-file={variables}", f"-var=aws_account_id={target.account}",
             f"-var=environment={target.environment}", f"-var-file={overrides}"]
    try:
        target.identify()
        target.init(backend)
        ops.step(f"terraform plan operation=cleanup commit={commit} retirements={','.join(chosen) or 'none'}")
        target.tf("plan", "-input=false", "-lock-timeout=60s", f"-out={path}", *flags,
                  timeout=600, live_output=True)
        document = ops.parse_json(target.tf("show", "-json", str(path)), "saved cleanup plan")
        counts, offending = _counts(document)
        ops.step(f"cleanup plan add={counts['create']} change={counts['update']} "
                 f"destroy={counts['delete']}")
        if offending:
            _reject(path, overrides, f"cleanup plan includes a non-delete change: {', '.join(offending)}")
        touched = _protected_touch(document, protected)
        if touched:
            _reject(path, overrides, f"cleanup plan would delete a protected resource: {touched}")
        try:
            deletions = core.planned_deletions(document, cleanup_target)
            ops.require(not {item.physical_id for item in deletions}
                        & {value for value in vars(protected).values() if value},
                        "cleanup plan would delete a protected identity")
        except (core.CleanupError, ops.OperationError) as error:
            _reject(path, overrides, str(error))
        for item in deletions:
            ops.step(f"delete {item.address} {item.physical_id}")
        digest = ops.sha256(path)
        ops.write_receipt(ops.sidecar(path), {
            "account": target.account, "region": ops.REGION, "environment": target.environment,
            "commit": commit, "operation": "cleanup", "planSha256": digest,
            "backendSha256": backend_hash, "variablesSha256": variable_hash,
            "archiveSha256": archive_hash, "overridesSha256": override_hash, "estimatedCostUsd": str(cost), "retirements": chosen,
            "summary": {"actions": counts},
            "deletions": [{"address": item.address, "physical_id": item.physical_id}
                          for item in deletions],
        })
        for name, value in (("APPROVED-PLAN-SHA256", digest),
                            ("APPROVED-CLEANUP-BACKEND-SHA256", backend_hash),
                            ("APPROVED-CLEANUP-ARCHIVE-SHA256", archive_hash),
                            ("COST-ESTIMATE-USD", str(cost))):
            ops.step(f"{name}: {value}")
        ops.step("next: cleanup.sh --inventory writes the delete list and before inventory; "
                 "nothing was applied")
    except BaseException:
        # A failed or interrupted plan leaves nothing behind, so a rerun on the same
        # path is not refused as "expected a new .tfplan output path".
        for leftover in (path, ops.sidecar(path), overrides):
            leftover.unlink(missing_ok=True)
        raise


HELP = """\
Save the delete-only course cleanup plan that the human-run cleanup later applies.
Nothing is applied here.

Use the same reviewed tfvars file (it must set owner and expiration_date) and the same
backend config the deploy used. The plan sets course_cleanup_enabled=true and
pipeline_accepts_new_runs=false, omits the runtime image variables so the ECS services
and load balancer are planned for deletion, and adds the retirements you name below.
It prints the full Terraform plan, the add/change/destroy counts, every deletion and
these values for the human gate: APPROVED-PLAN-SHA256,
APPROVED-CLEANUP-BACKEND-SHA256, APPROVED-CLEANUP-ARCHIVE-SHA256, COST-ESTIMATE-USD.

It refuses, and removes the saved plan, on any non-delete change, any deletion outside
the cleanup allowlist, or any change to the evidence archive, its KMS key or the state
backend. The saved plan must be a new .tfplan path outside the repository.
--retire-emr-ebs-key is the only KMS deletion allowed: the Terraform-owned EMR EBS key.

--retire-neptune needs a separate Neptune preparation step first (known limitation: no
script makes it; Neptune is opt-in through enable_neptune). From your own terminal, in
the repository root, with <prep.tfvars> holding the three lines
course_cleanup_enabled = true, course_unlock_neptune_deletion = true and
pipeline_accepts_new_runs = false:
  terraform -chdir=infra/terraform/environments/course init -input=false -reconfigure \\
    -backend-config=<backend.hcl>
  terraform -chdir=infra/terraform/environments/course plan -input=false \\
    -out=<prep.tfplan> -var-file=<reviewed.tfvars> -var=aws_account_id=<acct> \\
    -var=environment=course -var-file=<prep.tfvars>
Review that plan, then run its saved file by hand with the apply subcommand and the same
-chdir, and only then run this script with --retire-neptune.
"""


def _parser():
    parser = argparse.ArgumentParser(
        prog="plan.sh --cleanup", description=HELP,
        formatter_class=lambda prog: argparse.RawDescriptionHelpFormatter(prog, width=88),
    )
    parser.add_argument("--environment", choices=["course"], required=True)
    parser.add_argument("--profile", required=True)
    parser.add_argument("--account", required=True)
    parser.add_argument("--plan", type=Path, required=True, help="new .tfplan outside the repo")
    parser.add_argument("--backend-config", type=Path, required=True,
                        help="the backend config the deploy used")
    parser.add_argument("--var-file", type=Path, required=True,
                        help="the reviewed tfvars the deploy used")
    parser.add_argument("--archive", type=Path, required=True,
                        help="archive acceptance JSON (names the protected evidence archive)")
    parser.add_argument("--cost-usd", required=True, help="cleanup cost estimate for the gate")
    parser.add_argument("--retire-nat", action="store_true",
                        help="delete the NAT, its EIP and private routes (course_retire_nat)")
    parser.add_argument("--retire-neptune", action="store_true",
                        help="delete the Neptune writer and cluster; needs the separate "
                        "preparation apply first")
    parser.add_argument("--delete-dashboards", action="store_true",
                        help="delete the dashboards after their evidence is archived")
    parser.add_argument("--retire-emr-ebs-key", action="store_true",
                        help="schedule deletion of the Terraform-owned EMR EBS key (7-day window) with its "
                        "alias, EMR security configuration and key grants (course_retire_emr_ebs_key)")
    return parser


def main(argv=None):
    args = _parser().parse_args(argv)
    try:
        plan_cleanup(args, ops.Target(args))
    except (ops.OperationError, core.CleanupError, OSError, KeyError, TypeError,
            ValueError) as error:
        reason = str(error) if isinstance(error, (ops.OperationError, core.CleanupError)) \
            else "invalid response or artifact"
        print(f"==> plan failed: {reason}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
