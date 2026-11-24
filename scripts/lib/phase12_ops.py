"""Course operations invoked by the checked-in Bash entry points."""

import argparse
from datetime import datetime, timedelta, timezone
from decimal import Decimal, InvalidOperation
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time
from urllib.parse import unquote, urlsplit


ROOT = Path(__file__).resolve().parents[2]
COURSE_ROOT = ROOT / "infra/terraform/environments/course"
REGION = "us-east-2"
HEX_COMMIT = r"[0-9a-f]{40}"
HEX_SHA = r"[0-9a-f]{64}"
RUN_ID = r"[a-z0-9][a-z0-9-]{0,47}"
IMAGE_DIGEST = rf"sha256:{HEX_SHA}"
PLAN_OPERATIONS = ("foundation", "release", "rollback", "nat-off")
NAT_DELETIONS = {"aws_nat_gateway.private_egress[0]", "aws_eip.nat[0]"}
TERMINAL_EXECUTION_EVENTS = {
    "SUCCEEDED": "ExecutionSucceeded", "FAILED": "ExecutionFailed",
    "ABORTED": "ExecutionAborted", "TIMED_OUT": "ExecutionTimedOut",
}
ECS_TYPES = {"aws_ecs_task_definition", "aws_ecs_service"}
STATEFUL = {
    "aws_s3_bucket", "aws_s3vectors_vector_bucket", "aws_s3vectors_index",
    "aws_dynamodb_table", "aws_neptune_cluster", "aws_neptune_cluster_instance",
    "aws_sqs_queue", "aws_ecr_repository",
}


class OperationError(Exception):
    pass


class AwsCommandError(OperationError):
    def __init__(self, code):
        self.code = code
        super().__init__(f"AWS CLI returned {code}")


class NatDrainError(OperationError):
    def __init__(self, status, message):
        self.status = status
        super().__init__(f"NAT-off drain {status}: {message}")


def require(condition, message):
    if not condition:
        raise OperationError(message)


def step(message):
    print(f"==> {message}", flush=True)


def command(args, *, timeout=30, live_output=False, env=None, stdin=None):
    try:
        result = subprocess.run(
            args, cwd=ROOT, timeout=timeout, env=env, input=stdin, text=True,
            capture_output=not live_output, check=False,
        )
    except subprocess.TimeoutExpired:
        raise OperationError(f"{args[0]} timed out after {timeout}s") from None
    except OSError:
        raise OperationError(f"could not start {args[0]}") from None
    if result.returncode and args[0] == "aws" and result.stderr:
        aws_error = re.search(
            r"An error occurred \(([A-Za-z0-9_.:-]{1,80})\) when calling the \w+ operation",
            result.stderr,
        )
        if aws_error is not None:
            raise AwsCommandError(aws_error[1])
    require(result.returncode == 0, f"{args[0]} failed with exit {result.returncode}")
    return "" if live_output else result.stdout.strip()


def parse_json(value, label):
    try:
        return json.loads(value)
    except (TypeError, ValueError, RecursionError):
        raise OperationError(f"{label} did not return valid JSON") from None


def git(*args):
    return command(["git", *args])


def clean_commit():
    require(not git("status", "--porcelain", "--untracked-files=all"), "dirty working tree")
    commit = git("rev-parse", "HEAD")
    require(re.fullmatch(HEX_COMMIT, commit), "expected a full Git commit SHA")
    return commit


def sha256(path):
    require(path.is_file(), f"expected a regular file: {path}")
    digest = hashlib.sha256()
    with path.open("rb") as content:
        for block in iter(lambda: content.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def usd(value):
    try:
        amount = Decimal(value)
    except (InvalidOperation, TypeError, ValueError):
        raise OperationError("expected a decimal USD amount") from None
    require(amount.is_finite() and 0 <= amount <= 25, "cost must be between $0 and $25")
    return amount


def write_receipt(path, record):
    with path.open("x", encoding="utf-8") as output:
        output.write(json.dumps(record, indent=2, sort_keys=True, allow_nan=False) + "\n")
    step(f"evidence {path}")


def new_receipt(path):
    output = path.resolve()
    require(not output.exists() and output.parent.is_dir() and os.access(output.parent, os.W_OK),
            "expected a new receipt path in an existing writable directory")
    return output


def load_receipt(path, *, expected_sha256=None, label="plan receipt"):
    require(path.is_file(), f"missing {label}")
    with path.open("rb") as source:
        data = source.read(131073)
    require(len(data) <= 131072, f"oversized {label}")
    if expected_sha256 is not None:
        require(hashlib.sha256(data).hexdigest() == expected_sha256,
                f"approved {label} SHA-256 mismatch")
    result = parse_json(data, label)
    require(isinstance(result, dict), f"invalid {label}")
    return result


def sidecar(plan):
    return plan.with_name(plan.name + ".receipt.json")


class Target:
    def __init__(self, args):
        require(re.fullmatch(r"[0-9]{12}", args.account), "expected a 12-digit AWS account")
        require(re.fullmatch(r"[A-Za-z0-9_+=,.@-]{1,128}", args.profile), "invalid AWS profile")
        self.profile = args.profile
        self.account = args.account
        self.environment = args.environment
        self.env = {
            name: value for name, value in os.environ.items()
            if not name.startswith(("TF_CLI_ARGS", "AWS_ENDPOINT_URL"))
        }
        for name in (
            "AWS_ACCESS_KEY_ID", "AWS_SECRET_ACCESS_KEY", "AWS_SESSION_TOKEN",
            "AWS_WEB_IDENTITY_TOKEN_FILE", "AWS_ROLE_ARN", "TF_WORKSPACE",
        ):
            self.env.pop(name, None)
        self.env.update(
            AWS_PROFILE=self.profile, AWS_DEFAULT_PROFILE=self.profile,
            AWS_REGION=REGION, AWS_DEFAULT_REGION=REGION, AWS_MAX_ATTEMPTS="1",
            AWS_PAGER="", TF_IN_AUTOMATION="1", TF_INPUT="0",
        )

    def aws(self, *args, json_output=True, timeout=30):
        flags = [
            "aws", "--profile", self.profile, "--region", REGION,
            "--cli-connect-timeout", "5", "--cli-read-timeout", "15", "--no-cli-pager",
        ]
        if json_output:
            flags += ["--output", "json"]
        output = command([*flags, *args], env=self.env, timeout=timeout)
        return parse_json(output, "AWS CLI") if json_output else output

    def identify(self):
        result = self.aws("sts", "get-caller-identity")
        require(result.get("Account") == self.account, "AWS profile resolved to an unexpected account")
        step(f"{self.environment} account={self.account} region={REGION}")

    def tf(self, *args, timeout=180, live_output=False):
        return command(
            ["terraform", f"-chdir={COURSE_ROOT}", *args], timeout=timeout,
            live_output=live_output, env=self.env,
        )

    def init(self, backend):
        self.tf("init", "-input=false", "-reconfigure", f"-backend-config={backend}", live_output=True)
        require(self.tf("workspace", "show") == "default", "expected the default course workspace")

    def output(self, name):
        return self.tf("output", "-raw", name)


def gate_fields(gate, *names):
    require(
        re.fullmatch(r"docs/agent-runs/phase-[0-9]{2}/human-gate\.md", gate),
        "human gate must be a phase human-gate.md on main",
    )
    content = git("show", f"refs/heads/main:{gate}")
    fields = {}
    for name in names:
        matches = [line[len(name) + 2:] for line in content.splitlines() if line.startswith(name + ": ")]
        require(len(matches) == 1 and matches[0], f"human gate requires exactly one {name}")
        fields[name] = matches[0]
    return fields


def approvals(gate, commit, environment, digest, cost, *, nat_off=False):
    fields = gate_fields(
        gate,
        "APPROVED-COMMIT", "APPROVED-ENVIRONMENT", "APPROVED-PLAN-SHA256",
        "COST-ESTIMATE-USD", "BUDGET-REMAINING-USD",
        *(("APPROVED-OPERATION", "APPROVED-DRAIN-RECEIPT-SHA256", "APPROVED-RUN-ID",
           "APPROVED-STATE-MACHINE-VERSION-ARN") if nat_off else ()),
    )
    require(fields["APPROVED-COMMIT"] == commit, "human gate commit mismatch")
    require(fields["APPROVED-ENVIRONMENT"] == environment, "human gate environment mismatch")
    require(fields["APPROVED-PLAN-SHA256"] == digest, "human gate plan SHA-256 mismatch")
    require(usd(fields["COST-ESTIMATE-USD"]) == cost, "human gate cost estimate mismatch")
    require(cost <= usd(fields["BUDGET-REMAINING-USD"]), "estimated cost exceeds remaining budget")
    if nat_off:
        require(fields["APPROVED-OPERATION"] == "nat-off",
                "human gate must approve the NAT-off operation")
    return fields


def approved_drain_run(args, target, commit, fields):
    path = getattr(args, "drain_receipt", None)
    require(path is not None, "NAT-off requires --drain-receipt for the approved exact run")
    digest = fields["APPROVED-DRAIN-RECEIPT-SHA256"]
    recorded = load_receipt(path, expected_sha256=digest, label="NAT-off run receipt")
    run = fields["APPROVED-RUN-ID"]
    require(re.fullmatch(RUN_ID, run), "invalid approved drain run ID")
    base = pipeline_machine_arn(target, recorded.get("stateMachineArn"))
    version = fields["APPROVED-STATE-MACHINE-VERSION-ARN"]
    require(re.fullmatch(re.escape(base) + r":[1-9][0-9]*", version),
            "NAT-off gate must identify the approved numeric workflow version")
    execution = base.replace(":stateMachine:", ":execution:") + ":" + run
    workflow = base.rsplit(":", 1)[-1]
    expected = {
        "account": target.account, "environment": target.environment, "region": REGION,
        "commit": commit, "runId": run, "executionArn": execution, "stateMachineVersionArn": version,
        "clusterReconciliation": {"clusterName": f"{workflow}-{run}", "workflowTag": workflow,
                                  "releaseLabel": "emr-7.14.0"},
    }
    require(all(recorded.get(key) == value for key, value in expected.items()),
            "NAT-off receipt differs from the approved course run identity")
    approval = recorded.get("approval")
    require(isinstance(approval, dict) and
            all(isinstance(approval.get(key), str) and re.fullmatch(HEX_SHA, approval[key])
                for key in ("planSha256", "deploymentReceiptSha256")) and
            isinstance(recorded.get("definitionSha256"), str) and
            re.fullmatch(HEX_SHA, recorded["definitionSha256"]),
            "NAT-off run receipt lacks the approved workflow and deployment binding")
    recorded_status = recorded.get("awsStatus")
    require(isinstance(recorded_status, str) and recorded_status in TERMINAL_EXECUTION_EVENTS and
            (recorded.get("status") == recorded_status or
             (recorded_status == "SUCCEEDED" and recorded.get("status") == "VALIDATION_FAILED")),
            "NAT-off requires a terminal run receipt. Reconcile it with the read-only --resume.")
    emr_end_time(recorded.get("stoppedAt"), "run receipt stop timestamp")
    return recorded | {"drainReceiptSha256": digest}


def approved_run(args, target, commit):
    expected = {
        "APPROVED-RUN-ID": args.run_id,
        "APPROVED-COMMIT": commit,
        "APPROVED-ENVIRONMENT": target.environment,
        "APPROVED-AWS-ACCOUNT": target.account,
        "APPROVED-AWS-PROFILE": target.profile,
        "APPROVED-STATE-MACHINE-ARN": args.state_machine_arn,
    }
    fields = gate_fields(
        args.human_gate, *expected,
        "APPROVED-RUN-LIMIT-USD", "COST-ESTIMATE-USD", "BUDGET-REMAINING-USD",
        "APPROVED-PLAN-SHA256", "APPROVED-DEPLOYMENT-RECEIPT-SHA256",
        "APPROVED-STATE-MACHINE-VERSION-ARN",
    )
    for name, value in expected.items():
        require(fields[name] == value, f"human gate {name} mismatch")
    estimate = usd(fields["COST-ESTIMATE-USD"])
    limit = usd(fields["APPROVED-RUN-LIMIT-USD"])
    balance = usd(fields["BUDGET-REMAINING-USD"])
    require(estimate <= limit <= balance, "approved run estimate or limit exceeds the budget")
    plan_hash = sha256(args.plan)
    require(plan_hash == fields["APPROVED-PLAN-SHA256"], "approved pipeline plan SHA-256 mismatch")
    deployed = load_receipt(
        args.deployment_receipt, expected_sha256=fields["APPROVED-DEPLOYMENT-RECEIPT-SHA256"],
        label="pipeline deployment receipt",
    )
    expected_deployment = {
        "account": target.account, "environment": target.environment,
        "region": REGION, "commit": commit, "planSha256": plan_hash,
    }
    require(all(deployed.get(key) == value for key, value in expected_deployment.items())
            and deployed.get("operation") in {"foundation", "release"}
            and deployed.get("status") in {"WORKFLOW_VERIFIED", "READY"},
            "pipeline deployment receipt does not identify the approved landed plan")
    workflow = deployed.get("workflow")
    require(isinstance(workflow, dict) and workflow.get("arn") == args.state_machine_arn and
            workflow.get("versionArn") == fields["APPROVED-STATE-MACHINE-VERSION-ARN"],
            "pipeline deployment receipt does not identify the approved workflow version")
    return {
        "estimatedCostUsd": str(estimate), "approvedLimitUsd": str(limit), "planSha256": plan_hash,
        "deploymentReceiptSha256": fields["APPROVED-DEPLOYMENT-RECEIPT-SHA256"],
    }, workflow


def change_summary(document, operation):
    require(operation in PLAN_OPERATIONS, "unsupported plan operation")
    counts = {name: 0 for name in ("create", "update", "delete")}
    notable = {"stateful": [], "iam": [], "high_cost": []}
    nat_deleted = set()
    for item in document.get("resource_changes", []):
        actions = item["change"]["actions"]
        kind = item["type"]
        if actions in (["no-op"], ["read"]):
            continue
        if operation == "nat-off":
            address = item["address"]
            allowed = address in NAT_DELETIONS or re.fullmatch(
                r'aws_route\.app_egress\["us-east-2[a-z]"\]|'
                r'aws_vpc_security_group_egress_rule\.private_https\["[a-z0-9_-]+"\]',
                address,
            )
            require(actions == ["delete"] and allowed,
                    f"NAT-off plan includes a non-egress change: {address}")
            nat_deleted.add(address)
        require(set(actions) <= counts.keys(), "unrecognized planned resource action")
        for action in actions:
            counts[action] += 1
        detail = {"address": item["address"], "actions": actions}
        if kind in STATEFUL:
            notable["stateful"].append(detail)
        if kind.startswith("aws_iam_"):
            notable["iam"].append(detail)
        if kind.startswith(("aws_ecs_", "aws_emr_", "aws_neptune_", "aws_nat_", "aws_lb")):
            notable["high_cost"].append(detail)
        if "delete" in actions and operation != "nat-off":
            require(kind == "aws_ecs_task_definition" and "create" in actions,
                    f"replacement/deletion requires human handling: {item['address']}")
        if operation == "rollback":
            require(kind in ECS_TYPES, f"rollback includes a non-runtime change: {item['address']}")
            if kind == "aws_ecs_service":
                before = item["change"]["before"] or {}
                after = item["change"]["after"] or {}
                require(actions == ["update"] and before.get("desired_count") == after.get("desired_count"),
                        "rollback may not create services or change desired count")
                other_fields = (before.keys() | after.keys()) - {"task_definition"}
                require(all(before.get(name) == after.get(name) for name in other_fields),
                        "rollback may change only the service task definition")
    if operation == "nat-off":
        require(NAT_DELETIONS <= nat_deleted, "NAT-off plan must delete the course NAT and EIP")
    return {"actions": counts, **notable}


def planned_services(document):
    return {
        item["change"]["after"]["name"]: item["change"]["after"]["desired_count"]
        for item in document.get("resource_changes", [])
        if item["type"] == "aws_ecs_service" and item["change"].get("after") is not None
        and item["change"]["after"]["desired_count"] > 0
    }


def runtime_repository(target):
    repository = target.output("runtime_repository_url")
    prefix = f"{target.account}.dkr.ecr.{REGION}.amazonaws.com/"
    require(
        repository.startswith(prefix) and
        re.fullmatch(r"[a-z0-9]+(?:[._/-][a-z0-9]+)*", repository[len(prefix):]),
        "ECR repository is outside the approved account and region",
    )
    return repository, repository[len(prefix):]


def images_match(containers, image):
    return isinstance(containers, list) and bool(containers) and all(
        isinstance(container, dict) and container.get("image") == image for container in containers
    )


def runtime_stop_time(value):
    require(
        isinstance(value, str) and re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z", value),
        "active runtime requires a known UTC runtime_stop_at",
    )
    try:
        stop_at = datetime.strptime(value, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc)
    except ValueError:
        raise OperationError("invalid runtime_stop_at calendar timestamp") from None
    remaining = stop_at - datetime.now(timezone.utc)
    require(
        timedelta(minutes=10) <= remaining <= timedelta(hours=8),
        "runtime_stop_at must be at least 10 minutes and no more than 8 hours in the future",
    )
    return value


def verify_planned_images(document, image):
    entries = document.get("resource_changes", [])
    definitions = {
        item["address"]: item["change"]["after"]
        for item in entries if item["type"] == "aws_ecs_task_definition" and item["change"].get("after")
    }
    require(definitions, "saved plan has no verifiable task definitions")
    for address, definition in definitions.items():
        containers = parse_json(definition.get("container_definitions", ""), "planned ECS task definition")
        require(images_match(containers, image), f"{address} does not pin the reviewed image")

    config = document.get("configuration", {}).get("root_module", {}).get("resources", [])
    course_service = next((item for item in config if item.get("address") == "aws_ecs_service.runtime"), {})
    references = set(course_service.get("expressions", {}).get("task_definition", {}).get("references", []))
    task_reference = "aws_ecs_task_definition.runtime"
    for item in entries:
        change = item["change"]
        after = change.get("after")
        if item["type"] != "aws_ecs_service" or after is None:
            continue
        if not after["desired_count"] and change["actions"] == ["no-op"]:
            continue
        revision = after.get("task_definition")
        if revision:
            matches = [definition for definition in definitions.values() if definition.get("arn") == revision]
            require(len(matches) == 1, f"{item['address']} lacks a bound planned task definition")
        else:
            # A new Terraform ARN is computed at apply. Check the reviewed course
            # for_each wiring and require every candidate definition to pin the image.
            index = json.dumps(after["name"])
            require(
                change.get("after_unknown", {}).get("task_definition") is True and
                item["address"] == f"aws_ecs_service.runtime[{index}]" and
                f"{task_reference}[{index}]" in definitions and
                references in (
                    {task_reference, "each.value"},
                    {task_reference, f"{task_reference}.arn", "each.value"},
                ),
                f"{item['address']} has an unknown or unbound planned task definition",
            )


def planned_pipeline_workflow(document, target):
    entries = [item for item in document.get("resource_changes", [])
               if item.get("address") == "aws_sfn_state_machine.bounded"
               and item.get("type") == "aws_sfn_state_machine"]
    bootstrap = ("Land an inert foundation with bounded_pipeline = null, stage the pinned "
                 "assets, then save a new enable plan against the deployed foundation.")
    require(len(entries) == 1,
            f"saved plan must contain the exact planned workflow definition. {bootstrap}")
    change = entries[0]["change"]
    after, unknown = change.get("after"), change.get("after_unknown", {})
    require(isinstance(after, dict) and isinstance(unknown, dict) and
            not any(unknown.get(key) for key in ("definition", "name", "role_arn", "type", "publish"))
            and isinstance(after.get("definition"), str) and after.get("type") == "STANDARD"
            and after.get("publish") is True and isinstance(after.get("name"), str),
            f"planned workflow definition or publication settings are unknown. {bootstrap}")
    name = after["name"]
    base = pipeline_machine_arn(
        target, f"arn:aws:states:{REGION}:{target.account}:stateMachine:{name}",
    )
    role = f"arn:aws:iam::{target.account}:role/{name}"
    require(after.get("role_arn") == role, "planned workflow role is outside the approved scope")
    definition, digest = workflow_definition_digest(after["definition"], "planned workflow definition")
    require(definition.get("StartAt") == "ValidateRequest",
            "planned workflow definition does not enable bounded starts")
    return {"arn": base, "roleArn": role, "definitionSha256": digest}


def inspect_plan(target, path, operation, digest):
    document = parse_json(target.tf("show", "-json", str(path)), "saved Terraform plan")
    summary = change_summary(document, operation)
    active = planned_services(document)
    if operation in {"release", "rollback"}:
        require(active and sum(active.values()) <= 4, "release requires one to four planned tasks")
        repository_url, _ = runtime_repository(target)
        verify_planned_images(document, f"{repository_url}@{digest}")
        summary["runtimeStopAt"] = runtime_stop_time(
            document.get("variables", {}).get("runtime_stop_at", {}).get("value")
        )
    else:
        require(not active, f"{operation} plans require zero active runtime tasks")
    variables = document.get("variables", {})
    if operation == "nat-off":
        def setting(name):
            return variables.get(name, {}).get("value")

        pipeline_config = setting("bounded_pipeline")
        require(isinstance(pipeline_config, dict) and pipeline_config.get("mode") == "hadoop-j09"
                and setting("pipeline_accepts_new_runs") is False
                and setting("enable_private_egress") is False
                and setting("course_cleanup_enabled") is False,
                "NAT-off requires retained inert Hadoop configuration and cleanup disabled")
    if (variables.get("bounded_pipeline", {}).get("value") is not None
            and variables.get("pipeline_accepts_new_runs", {}).get("value", True)
            and not variables.get("course_cleanup_enabled", {}).get("value", False)):
        summary["pipelineVersioned"] = planned_pipeline_workflow(document, target)
    return summary, active


def plan(args, target):
    operation = args.operation
    require(operation in PLAN_OPERATIONS, "unsupported plan operation")
    commit = clean_commit()
    cost = usd(args.cost_usd)
    path, backend, variables = map(Path.resolve, (args.plan, args.backend_config, args.var_file))
    require(path.suffix == ".tfplan" and not path.exists() and not sidecar(path).exists(),
            "expected a new .tfplan output path")
    backend_hash, variable_hash = sha256(backend), sha256(variables)
    flags = [f"-var-file={variables}", f"-var=aws_account_id={target.account}",
             f"-var=environment={target.environment}"]
    if operation in {"release", "rollback"}:
        require(re.fullmatch(HEX_COMMIT, args.runtime_revision or ""), "invalid runtime Git SHA")
        require(re.fullmatch(IMAGE_DIGEST, args.image_digest or ""), "invalid runtime image digest")
        require((args.runtime_revision == commit) == (operation == "release"),
                "release must deploy HEAD and rollback must select an older runtime revision")
        flags.extend([
            f"-var=runtime_image_git_sha={args.runtime_revision}",
            f"-var=runtime_image_digest={args.image_digest}",
        ])
    else:
        require(not args.runtime_revision and not args.image_digest, "image arguments require release or rollback")
    target.identify()
    target.init(backend)
    step(f"terraform plan operation={operation} commit={commit}")
    target.tf("plan", "-input=false", "-lock-timeout=60s", f"-out={path}", *flags,
              timeout=600, live_output=True)
    summary, active = inspect_plan(target, path, operation, args.image_digest)
    step(f"plan summary {json.dumps(summary, sort_keys=True)}")
    write_receipt(sidecar(path), {
        "account": target.account, "region": REGION, "environment": target.environment,
        "commit": commit, "operation": operation, "planSha256": sha256(path),
        "backendSha256": backend_hash, "variablesSha256": variable_hash,
        "estimatedCostUsd": str(cost), "runtimeRevision": args.runtime_revision,
        "imageDigest": args.image_digest, "activeServices": active, "summary": summary,
    })


def candidate(args, target, allowed):
    commit = clean_commit()
    path, backend = args.plan.resolve(), args.backend_config.resolve()
    receipt = load_receipt(sidecar(path))
    digest = sha256(path)
    expected = {
        "account": target.account, "region": REGION, "environment": target.environment,
        "commit": commit, "planSha256": digest, "backendSha256": sha256(backend),
    }
    require(all(receipt.get(key) == value for key, value in expected.items()),
            "saved plan or target does not match the plan receipt")
    require(receipt.get("operation") in allowed, "saved plan has the wrong operation")
    nat_off = receipt["operation"] == "nat-off"
    fields = approvals(args.human_gate, commit, target.environment, digest,
                       usd(receipt.get("estimatedCostUsd")), nat_off=nat_off)
    if nat_off:
        receipt["drainRun"] = approved_drain_run(args, target, commit, fields)
    else:
        require(getattr(args, "drain_receipt", None) is None,
                "--drain-receipt requires the NAT-off operation")
    return path, backend, receipt


def verify_ecr(target, receipt):
    repository_url, repository = runtime_repository(target)
    image = target.aws(
        "ecr", "describe-images", "--repository-name", repository,
        "--image-ids", f"imageTag={receipt['runtimeRevision']}",
    )
    require(len(image.get("imageDetails", [])) == 1 and
            image["imageDetails"][0]["imageDigest"] == receipt["imageDigest"],
            "ECR Git SHA tag does not resolve to the reviewed digest")
    return f"{repository_url}@{receipt['imageDigest']}"


def verify_services(target, active, image, digest):
    cluster = target.output("ecs_cluster_name")
    deadline = time.monotonic() + 600
    while True:
        response = target.aws("ecs", "describe-services", "--cluster", cluster, "--services", *active)
        services = {service["serviceName"]: service for service in response.get("services", [])}
        require(set(services) == set(active), "ECS response is missing a planned runtime service")
        if all(len(service["deployments"]) == 1 and service["runningCount"] == active[name] and
               service["desiredCount"] == active[name] and not service["pendingCount"]
               for name, service in services.items()):
            break
        require(time.monotonic() < deadline, "ECS services did not stabilize within 600s")
        time.sleep(min(10, max(0, deadline - time.monotonic())))
    result = {}
    for name, service in sorted(services.items()):
        revision = service["taskDefinition"]
        definition = target.aws("ecs", "describe-task-definition", "--task-definition", revision)
        require(images_match(definition["taskDefinition"]["containerDefinitions"], image),
                f"task definition did not land the reviewed image for {name}")
        listing = target.aws("ecs", "list-tasks", "--cluster", cluster, "--service-name", name,
                             "--desired-status", "RUNNING", "--max-items", "4")
        task_arns = listing["taskArns"]
        require(len(task_arns) == active[name] and not listing.get("NextToken"),
                f"unexpected running task count for {name}")
        tasks = target.aws("ecs", "describe-tasks", "--cluster", cluster, "--tasks", *task_arns)
        require(len(tasks["tasks"]) == len(task_arns) and all(
            task.get("taskDefinitionArn") == revision and task.get("lastStatus") == "RUNNING" and
            images_match(task["containers"], image) and
            all(c.get("imageDigest") == digest for c in task["containers"])
            for task in tasks["tasks"]
        ), f"running task did not report the reviewed revision and image digest for {name}")
        result[name] = revision
    return result


def deploy(args, target):
    nat_off = getattr(args, "nat_off", False)
    allowed = {"nat-off"} if nat_off else ({"rollback"} if args.rollback else {"foundation", "release"})
    path, backend, receipt = candidate(args, target, allowed)
    output = new_receipt(args.receipt)
    runtime = receipt["operation"] in {"release", "rollback"}
    if runtime:
        require(args.base_url and args.question, "release and rollback require a smoke URL and question")
        smoke_preflight(args, receipt["commit"], receipt["planSha256"])
        require(re.fullmatch(HEX_COMMIT, receipt.get("runtimeRevision") or "") and
                re.fullmatch(IMAGE_DIGEST, receipt.get("imageDigest") or ""), "invalid image receipt")
        require((receipt["runtimeRevision"] == receipt["commit"]) == (not args.rollback),
                "receipt runtime revision does not match the deployment operation")
    target.identify()
    target.init(backend)
    summary, active = inspect_plan(target, path, receipt["operation"], receipt.get("imageDigest"))
    require(active == receipt["activeServices"] and summary == receipt["summary"],
            "saved plan contents changed since review")
    image = verify_ecr(target, receipt) if runtime else None
    if runtime:
        runtime_stop_time(summary["runtimeStopAt"])
    evidence = {key: receipt[key] for key in (
        "account", "region", "environment", "commit", "planSha256", "operation",
        "runtimeRevision", "imageDigest",
    )}
    evidence["status"] = "APPLY_UNKNOWN"
    if runtime:
        evidence["runtimeStopAt"] = summary["runtimeStopAt"]
    try:
        if nat_off:
            try:
                evidence["natDrain"] = verify_nat_drain(target, receipt["drainRun"])
            except NatDrainError as error:
                evidence["status"] = error.status
                evidence["natDrainError"] = str(error)
                raise
        require(sha256(path) == receipt["planSha256"], "saved plan changed before application")
        step(f"apply human-approved saved plan {receipt['planSha256']}")
        target.tf("apply", "-input=false", "-lock-timeout=60s", str(path), timeout=900, live_output=True)
        evidence["status"] = "APPLIED"
        require(target.output("environment") == target.environment and target.output("region") == REGION,
                "applied stack outputs did not identify the approved environment and region")
        if summary.get("pipelineVersioned"):
            evidence["workflow"] = capture_workflow(
                target, receipt["commit"], summary["pipelineVersioned"],
            )
            evidence["status"] = "WORKFLOW_VERIFIED"
        if runtime:
            evidence["taskDefinitions"] = verify_services(target, active, image, receipt["imageDigest"])
            evidence["status"] = "REVISION_VERIFIED"
            evidence["smoke"] = release_smoke(args, receipt["commit"], receipt["planSha256"])
            evidence["status"] = "READY"
    finally:
        write_receipt(output, evidence)


def https_origin(value):
    require(value == value.strip() and not any(c.isspace() for c in value), "expected an HTTPS origin")
    try:
        url = urlsplit(value)
        host = (url.hostname or "").rstrip(".").lower()
        require(
            url.scheme == "https" and re.fullmatch(r"[a-z0-9]+(?:[.-][a-z0-9]+)*", host) and
            url.username is None and url.password is None and url.path in {"", "/"} and
            not url.query and not url.fragment and (url.port is None or url.port > 0),
            "expected an HTTPS origin",
        )
        return f"https://{host}" if url.port in (None, 443) else f"https://{host}:{url.port}"
    except ValueError:
        raise OperationError("expected an HTTPS origin") from None


def smoke_origin(args, commit=None, digest=None):
    base = https_origin(args.base_url)
    fields = gate_fields(
        args.human_gate, "APPROVED-COMMIT", "APPROVED-ENVIRONMENT", "APPROVED-PLAN-SHA256",
        "APPROVED-SMOKE-ORIGIN",
    )
    require(fields["APPROVED-COMMIT"] == (commit or clean_commit()), "smoke gate commit mismatch")
    require(fields["APPROVED-ENVIRONMENT"] == args.environment, "smoke gate environment mismatch")
    plan_sha = fields["APPROVED-PLAN-SHA256"]
    require(re.fullmatch(HEX_SHA, plan_sha) and (digest is None or plan_sha == digest),
            "smoke gate plan SHA-256 mismatch")
    require(base == https_origin(fields["APPROVED-SMOKE-ORIGIN"]), "smoke origin is outside the approved target")
    return base


def smoke_preflight(args, commit, digest):
    require(re.fullmatch(HEX_COMMIT, commit or "") and re.fullmatch(HEX_SHA, digest or ""),
            "release smoke requires a bound commit and saved plan SHA-256")
    base = smoke_origin(args, commit, digest)
    require(args.question.strip() and len(args.question) <= 320, "expected a bounded smoke question")
    token = os.environ.get("SCHOLARCHAIN_SMOKE_BEARER_TOKEN", "")
    require(re.fullmatch(r"[A-Za-z0-9._~+/=-]{1,8192}", token),
            "inject SCHOLARCHAIN_SMOKE_BEARER_TOKEN from the approved Secrets Manager secret")
    return base, token


def smoke_request(base, path, status, *, token=None, body=None, key=None):
    flags = [
        "curl", "--disable", "--silent", "--show-error", "--proto", "=https",
        "--connect-timeout", "5", "--max-time", "25", "--max-filesize", "131072",
        "--write-out", "\n%{http_code}",
    ]
    header = f"Authorization: Bearer {token}\n" if token else None
    if header:
        flags += ["--header", "@-"]
    if body is not None:
        flags += ["--request", "POST", "--header", "Content-Type: application/json",
                  "--data-binary", body]
    if key:
        flags += ["--header", f"Idempotency-Key: {key}"]
    reply = command([*flags, base + path], stdin=header)
    payload, _, observed = reply.rpartition("\n")
    require(observed == str(status), f"{path} expected HTTP {status}, received {observed}")
    result = parse_json(payload, path)
    require(isinstance(result, dict), f"{path} did not return a JSON object")
    return result


def smoke_health(base):
    step("smoke liveness and readiness")
    require(smoke_request(base, "/healthz", 200).get("status") == "ok", "liveness status mismatch")
    require(smoke_request(base, "/readyz", 200).get("status") == "ready", "readiness status mismatch")


def smoke(args):
    base = smoke_origin(args)
    smoke_health(base)
    return {"origin": base, "liveness": "ok", "readiness": "ready"}


def release_smoke(args, commit, digest):
    base, token = smoke_preflight(args, commit, digest)
    smoke_health(base)
    body = json.dumps({
        "schemaVersion": 1, "question": args.question, "mode": "synchronous",
        "retrieval": {"mode": "graph-only", "graphLimit": 8, "vectorLimit": 2, "maxPathDepth": 2},
    })
    identity = f"{commit}:{digest}:{base}".encode("utf-8")
    key = "smoke-" + hashlib.sha256(identity).hexdigest()[:32]
    step("smoke bounded query, citation and idempotency")
    result = smoke_request(base, "/v1/query", 200, token=token, body=body, key=key)
    evidence = next((
        citation for claim in result.get("claims", []) if claim.get("verificationStatus") == "VERIFIED"
        for citation in claim.get("evidenceIds", []) if re.fullmatch(r"evidence:[0-9a-f]{32}", citation)
    ), None)
    require(evidence and result.get("queryId"), "query did not return a verified citation")
    record = smoke_request(base, f"/v1/evidence/{evidence}", 200, token=token)
    require(record.get("evidenceId") == evidence and record.get("sourceUri") and record.get("sourceRecordId"),
            "evidence does not match the returned citation and provenance")
    repeated = smoke_request(base, "/v1/query", 200, token=token, body=body, key=key)
    require(result["queryId"] == repeated.get("queryId") and result["claims"] == repeated.get("claims"),
            "idempotent replay changed the result")
    failure = smoke_request(base, "/v1/query", 400, token=token, body="{")
    require(failure.get("error") and failure.get("traceId"), "expected a typed, correlated error")
    return {
        "origin": base, "queryId": result["queryId"], "evidenceId": evidence,
        "expectedErrorTrace": failure["traceId"],
    }


def pipeline_evidence(raw, run_id):
    details = parse_json(raw, "bounded pipeline output")
    require(isinstance(details, dict) and details.get("runId") == run_id,
            "pipeline result does not identify the submitted run")
    cluster = details.get("clusterId")
    require(isinstance(cluster, str) and re.fullmatch(r"j-[A-Za-z0-9]{1,64}", cluster),
            "pipeline result lacks a valid cluster ID")
    for name in ("logUri", "evidencePrefix", "manifestS3Uri"):
        value = details.get(name)
        require(isinstance(value, str) and re.fullmatch(r"s3://[a-z0-9.-]+/[^\s?#]{1,2000}", value),
                f"pipeline result lacks a valid {name}")
    return {
        name: details[name] for name in (
            "runId", "clusterId", "logUri", "evidencePrefix", "datasetSnapshot", "manifestS3Uri",
            "mode", "codeVersion", "releaseLabel", "publicationSealS3Uri",
        ) if isinstance(details.get(name), str) and 0 < len(details[name]) <= 2048
    }


def pipeline_binding(binding, commit):
    if binding is None:
        return binding
    require(isinstance(binding, dict) and binding.keys() == {
        "mode", "revision", "snapshotLabel", "curatedBucket", "logBucket",
    }, "invalid Terraform pipeline run binding")
    require(binding["mode"] == "hadoop-j09" and binding["revision"] == commit,
            "pipeline run binding does not match the approved mode and revision")
    fields = (
        ("snapshotLabel", r"[A-Za-z0-9][A-Za-z0-9._-]{0,79}"),
        ("curatedBucket", r"[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]"),
        ("logBucket", r"[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]"),
    )
    require(all(isinstance(binding[key], str) and re.fullmatch(pattern, binding[key])
                for key, pattern in fields), "invalid Terraform pipeline binding fields")
    return binding


def pipeline_machine_arn(target, arn):
    pattern = rf"arn:aws:states:{REGION}:{target.account}:stateMachine:[A-Za-z0-9_-]{{1,80}}"
    require(isinstance(arn, str) and re.fullmatch(pattern, arn),
            "pipeline ARN is outside the approved target")
    return arn


def workflow_definition_digest(raw, label):
    definition = parse_json(raw, label)
    require(isinstance(definition, dict) and isinstance(definition.get("States"), dict),
            f"missing {label}")
    try:
        encoded = json.dumps(
            definition, sort_keys=True, separators=(",", ":"), allow_nan=False,
        ).encode()
    except (ValueError, RecursionError):
        raise OperationError(f"invalid {label}") from None
    return definition, hashlib.sha256(encoded).hexdigest()


def workflow_definition(target, arn, base):
    description = target.aws("stepfunctions", "describe-state-machine", "--state-machine-arn", arn)
    workflow = base.rsplit(":", 1)[-1]
    role = f"arn:aws:iam::{target.account}:role/{workflow}"
    require(description.get("stateMachineArn") == arn and description.get("type") == "STANDARD" and
            description.get("status") == "ACTIVE" and description.get("roleArn") == role,
            "effective workflow identity is outside the approved scope")
    definition, digest = workflow_definition_digest(
        description.get("definition"), "effective workflow definition",
    )
    return definition, {"roleArn": role, "definitionSha256": digest,
                        "revisionId": description.get("revisionId")}


def check_workflow_version(target, base, version):
    require(isinstance(version, str) and re.fullmatch(re.escape(base) + r":[1-9][0-9]*", version),
            "expected a numeric immutable Step Functions version ARN")
    definition, proof = workflow_definition(target, version, base)
    require(definition.get("StartAt") == "ValidateRequest",
            "approved workflow definition does not enable bounded starts")
    return {"arn": base, "versionArn": version, **proof}


def capture_workflow(target, commit, planned):
    base = pipeline_machine_arn(target, target.output("pipeline_state_machine_arn"))
    version = target.output("pipeline_state_machine_version_arn")
    binding = pipeline_binding(parse_json(target.output("pipeline_run_binding"),
                                          "Terraform pipeline run binding"), commit)
    proof = check_workflow_version(target, base, version)
    _, current = workflow_definition(target, base, base)
    require(all(proof.get(key) == value and (key == "arn" or current.get(key) == value)
                for key, value in planned.items()) and
            all(proof[key] == value for key, value in current.items()),
            "effective workflow definition or role differs from the approved saved plan")
    return proof | {"binding": binding}


def nat_drain_observation(target, base):
    name = base.rsplit(":", 1)[-1]
    definition, proof = workflow_definition(target, base, base)
    if (definition.get("StartAt") != "PipelineDisabled" or
            set(definition["States"]) != {"PipelineDisabled"} or
            definition["States"]["PipelineDisabled"].get("Type") != "Fail"):
        raise NatDrainError("DRAIN_RETRY", "the current workflow still permits starts")
    if not isinstance(proof["revisionId"], str) or not proof["revisionId"]:
        raise NatDrainError("DRAIN_UNKNOWN", "the disabled workflow revision is missing")
    response = target.aws("iam", "get-role-policy", "--role-name", name,
                          "--policy-name", "run-and-terminate-course-emr")
    policy = response.get("PolicyDocument")
    if isinstance(policy, str):
        policy = parse_json(unquote(policy), "deployed workflow IAM policy")
    denial = {"Sid": "DenyHistoricalWorkflowClusterStarts", "Effect": "Deny",
              "Action": "elasticmapreduce:RunJobFlow", "Resource": "*"}
    if not isinstance(policy, dict) or not isinstance(policy.get("Statement"), list):
        raise NatDrainError("DRAIN_UNKNOWN", "the workflow launch policy is unreadable")
    if denial not in policy["Statement"]:
        raise NatDrainError("DRAIN_RETRY", "historical workflow versions lack a launch deny")
    simulation = target.aws(
        "iam", "simulate-principal-policy", "--policy-source-arn", proof["roleArn"],
        "--action-names", "elasticmapreduce:RunJobFlow", "--no-paginate",
    )
    results = simulation.get("EvaluationResults")
    if (simulation.get("IsTruncated") is not False or not isinstance(results, list)
            or len(results) != 1 or results[0].get("EvalActionName") != denial["Action"]
            or results[0].get("EvalResourceName") != "*"
            or results[0].get("EvalDecision") not in {"explicitDeny", "implicitDeny", "allowed"}):
        raise NatDrainError("DRAIN_UNKNOWN", "the IAM launch evaluation is incomplete")
    if results[0]["EvalDecision"] != "explicitDeny":
        raise NatDrainError("DRAIN_RETRY", "IAM evaluation has not reported an explicit launch deny")

    # The base ARN enumerates executions across versions, including old published revisions.
    executions = target.aws(
        "stepfunctions", "list-executions", "--state-machine-arn", base,
        "--status-filter", "RUNNING", "--no-paginate",
    )
    if not isinstance(executions.get("executions"), list) or executions.get("nextToken"):
        raise NatDrainError("DRAIN_UNKNOWN", "the workflow execution inventory is incomplete")
    if executions["executions"]:
        raise NatDrainError("DRAIN_RETRY", "a workflow execution is still running")
    clusters = target.aws(
        "emr", "list-clusters", "--cluster-states", "STARTING", "BOOTSTRAPPING",
        "RUNNING", "WAITING", "TERMINATING", "--no-paginate",
    )
    entries = clusters.get("Clusters")
    if (not isinstance(entries, list) or clusters.get("Marker") or
            any(not isinstance(cluster.get("Name"), str) for cluster in entries)):
        raise NatDrainError("DRAIN_UNKNOWN", "the EMR cluster inventory is incomplete")
    if any(cluster["Name"].startswith(name + "-") for cluster in entries):
        raise NatDrainError("DRAIN_RETRY", "a course workflow cluster is still active")
    return proof


def drain_create_evidence(target, execution_arn, status, payload):
    history = target.aws(
        "stepfunctions", "get-execution-history", "--execution-arn", execution_arn,
        "--include-execution-data", "--page-size", "100", "--max-items", "512",
    )
    events = history.get("events")
    if (not isinstance(events, list) or len(events) < 2 or len(events) > 512
            or history.get("NextToken") or history.get("nextToken")
            or any(not isinstance(event, dict) or type(event.get("id")) is not int
                   or event["id"] != number for number, event in enumerate(events, 1))
            or events[0].get("type") != "ExecutionStarted"
            or events[0].get("executionStartedEventDetails", {}).get("input") != payload
            or events[-1].get("type") != TERMINAL_EXECUTION_EVENTS[status]
            or any(event.get("type") == "ExecutionRedriven" for event in events)):
        raise NatDrainError("DRAIN_UNKNOWN", "history is incomplete, redriven or differs from the approved run")

    entries = [event for event in events if event.get("type") == "TaskStateEntered" and
               event.get("stateEnteredEventDetails", {}).get("name") == "CreateCluster"]
    exits = [event for event in events if event.get("type") == "TaskStateExited" and
             event.get("stateExitedEventDetails", {}).get("name") == "CreateCluster"]
    if not entries and not exits and status == "FAILED":
        stopped = events[-2]
        name = stopped.get("stateEnteredEventDetails", {}).get("name")
        if (stopped.get("type") == "FailStateEntered" and name in {"InvalidRequest", "InvalidInput"}
                and events[-1].get("previousEventId") == stopped["id"]):
            return {"noClusterState": name, "historyEventId": stopped["id"]}

    if len(entries) != 1 or len(exits) != 1 or exits[0]["id"] <= entries[0]["id"]:
        raise NatDrainError("DRAIN_UNKNOWN",
                            "cluster creation is ambiguous. Reconcile the CreateCluster history.")
    event = exits[0]
    while event["id"] > entries[0]["id"]:
        previous = event.get("previousEventId")
        if type(previous) is not int or not 0 < previous < event["id"]:
            raise NatDrainError("DRAIN_UNKNOWN", "cluster creation history is incomplete")
        event = events[previous - 1]
    if event["id"] != entries[0]["id"]:
        raise NatDrainError("DRAIN_UNKNOWN", "cluster response is unrelated to the recorded CreateCluster state")
    details = parse_json(exits[0]["stateExitedEventDetails"].get("output"), "CreateCluster history output")
    cluster = details.get("ClusterId") if isinstance(details, dict) else None
    if not isinstance(cluster, str) or not re.fullmatch(r"j-[A-Za-z0-9]{1,64}", cluster):
        raise NatDrainError("DRAIN_UNKNOWN", "CreateCluster history lacks the exact EMR cluster ID")
    return {"clusterId": cluster, "historyEventId": exits[0]["id"]}


def verify_drain_run(target, run):
    base, version = run["stateMachineArn"], run["stateMachineVersionArn"]
    execution_arn, name = run["executionArn"], run["runId"]
    version_proof = check_workflow_version(target, base, version)
    if version_proof["definitionSha256"] != run["definitionSha256"]:
        raise NatDrainError("DRAIN_UNKNOWN", "approved immutable workflow definition differs from receipt")
    payload = json.dumps({"runId": name}, separators=(",", ":"))
    try:
        execution = describe_approved_execution(target, execution_arn, base, version, name, payload)
    except AwsCommandError as error:
        if error.code == "ExecutionDoesNotExist":
            raise NatDrainError(
                "DRAIN_UNKNOWN", "approved execution is missing or expired. Reconcile its exact history.",
            ) from None
        raise
    status = execution.get("status")
    if status in {"RUNNING", "PENDING_REDRIVE"}:
        raise NatDrainError("DRAIN_RETRY",
                            f"approved execution is {status}. Reconcile with --resume.")
    if status not in TERMINAL_EXECUTION_EVENTS or status != run["awsStatus"] or execution.get("redriveCount", 0):
        raise NatDrainError("DRAIN_UNKNOWN",
                            "terminal execution differs from the signed receipt. Reconcile with --resume.")
    stopped_at = emr_end_time(execution.get("stopDate"), "Step Functions stop timestamp")
    if stopped_at != emr_end_time(run.get("stoppedAt"), "run receipt stop timestamp"):
        raise NatDrainError("DRAIN_UNKNOWN", "execution stop time differs from the signed receipt")
    proof = drain_create_evidence(target, execution_arn, status, payload)
    cluster_id = proof.get("clusterId")
    if any(run.get(key, {}).get("clusterId") not in (None, cluster_id)
           for key in ("output", "clusterTermination")):
        raise NatDrainError("DRAIN_UNKNOWN", "matching cluster ID differs from the signed receipt")
    if status == "SUCCEEDED":
        output = pipeline_evidence(execution.get("output"), name)
        if output["clusterId"] != cluster_id or output.get("mode") != "hadoop-j09":
            raise NatDrainError("DRAIN_UNKNOWN", "successful execution lacks matching Hadoop cluster lineage")
    if cluster_id is not None:
        cluster = target.aws("emr", "describe-cluster", "--cluster-id", cluster_id).get("Cluster", {})
        scope = run["clusterReconciliation"]
        if (cluster.get("Id") != cluster_id or cluster.get("Name") != scope["clusterName"]
                or cluster.get("ReleaseLabel") != scope["releaseLabel"] or
                {"Key": "ScholarChainWorkflow", "Value": scope["workflowTag"]} not in cluster.get("Tags", [])):
            raise NatDrainError("DRAIN_UNKNOWN", "matching EMR cluster identity was not confirmed")
        terminal = cluster.get("Status", {})
        state = terminal.get("State")
        if state in {"STARTING", "BOOTSTRAPPING", "RUNNING", "WAITING", "TERMINATING"}:
            raise NatDrainError("DRAIN_RETRY",
                                f"approved EMR cluster is {state}. Wait for termination.")
        if state not in {"TERMINATED", "TERMINATED_WITH_ERRORS"}:
            raise NatDrainError("DRAIN_UNKNOWN", "matching EMR cluster status is unknown")
        proof.update(clusterState=state, clusterEndedAt=emr_end_time(terminal.get("Timeline", {}).get("EndDateTime")))
    return {"runId": name, "executionArn": execution_arn, "stateMachineVersionArn": version,
            "awsStatus": status, "stoppedAt": stopped_at,
            "drainReceiptSha256": run.get("drainReceiptSha256"), **proof}


def verify_nat_drain(target, run):
    try:
        base = pipeline_machine_arn(target, target.output("pipeline_state_machine_arn"))
        if base != run["stateMachineArn"]:
            raise NatDrainError("DRAIN_UNKNOWN", "approved run is outside the current course workflow")
        exact = verify_drain_run(target, run)
        fence = nat_drain_observation(target, base)
        return {
            "stateMachineArn": base, "disabledDefinitionSha256": fence["definitionSha256"],
            "disabledRevisionId": fence["revisionId"], "run": exact,
            "runningExecutions": 0, "activeWorkflowClusters": 0,
        }
    except NatDrainError:
        raise
    except (OperationError, AttributeError, KeyError, TypeError) as error:
        message = str(error) if isinstance(error, OperationError) else "unreadable inventory response"
        raise NatDrainError("DRAIN_UNKNOWN", message) from None


def describe_approved_execution(target, execution_arn, base, version, name, payload, *, timeout=30):
    result = target.aws("stepfunctions", "describe-execution", "--execution-arn", execution_arn,
                        timeout=timeout)
    require(result.get("executionArn") == execution_arn and result.get("name") == name and
            result.get("stateMachineArn") == base and result.get("stateMachineVersionArn") == version
            and result.get("stateMachineAliasArn") is None and result.get("input") == payload,
            "execution identity, input or immutable version differs from approval")
    return result


def emr_end_time(value, label="EMR termination timestamp"):
    try:
        if type(value) in (int, float):
            stamp = datetime.fromtimestamp(value, timezone.utc)
        else:
            require(isinstance(value, str), f"invalid {label}")
            stamp = datetime.fromisoformat(value.removesuffix("Z") + (
                "+00:00" if value.endswith("Z") else ""
            ))
        require(stamp.utcoffset() is not None and 2009 <= stamp.year < 2100, f"invalid {label}")
        return stamp.astimezone(timezone.utc).isoformat()
    except (ValueError, OverflowError, OSError):
        raise OperationError(f"invalid {label}") from None


def verify_hadoop_execution(target, binding, evidence, deadline):
    report = evidence["output"]
    run_id, cluster_id = report["runId"], report["clusterId"]
    prefix = f"s3://{binding['curatedBucket']}/pipeline-work/{run_id}/hadoop/"
    expected = {
        "mode": "hadoop-j09", "releaseLabel": "emr-7.14.0", "codeVersion": binding["revision"],
        "datasetSnapshot": binding["snapshotLabel"], "evidencePrefix": prefix,
        "manifestS3Uri": prefix + "j09/_run-manifest.json",
        "publicationSealS3Uri": prefix + "_PUBLICATION_SUCCESS",
        "logUri": f"s3://{binding['logBucket']}/emr/{cluster_id}/",
    }
    require(all(report.get(key) == value for key, value in expected.items()),
            "workflow result differs from approved mode, revision or publication scope")

    workflow = evidence["stateMachineArn"].rsplit(":", 1)[-1]
    cluster = target.aws("emr", "describe-cluster", "--cluster-id", cluster_id).get("Cluster", {})
    status = cluster.get("Status", {})
    ended_at = status.get("Timeline", {}).get("EndDateTime")
    require(cluster.get("Id") == cluster_id and cluster.get("Name") == f"{workflow}-{run_id}"
            and cluster.get("ReleaseLabel") == expected["releaseLabel"]
            and [app.get("Name") for app in cluster.get("Applications", [])] == ["Hadoop"]
            and {"Key": "ScholarChainWorkflow", "Value": workflow} in cluster.get("Tags", [])
            and status.get("State") == "TERMINATED",
            "approved Hadoop cluster termination was not confirmed")
    evidence["clusterTermination"] = {"clusterId": cluster_id, "state": "TERMINATED",
                                      "endedAt": emr_end_time(ended_at),
                                      "releaseLabel": expected["releaseLabel"]}

    remaining = int(deadline - time.monotonic())
    require(remaining > 0, "pipeline deadline reached before Hadoop readback")
    result = command([
        sys.executable, "-E", "-B", str(ROOT / "scripts/lib/bounded_hadoop_publication.py"),
        "verify", "--run-id", run_id, "--bucket", binding["curatedBucket"],
        "--expected-bucket-owner", target.account, "--snapshot-label", binding["snapshotLabel"],
        "--code-version", binding["revision"],
    ], env=target.env, timeout=min(remaining, 420))
    readback = parse_json(result, "bounded Hadoop publication verification")
    fields = ("runId", "mode", "evidencePrefix", "manifestS3Uri", "publicationSealS3Uri",
              "datasetSnapshot", "codeVersion")
    require(isinstance(readback, dict) and all(readback.get(key) == report[key] for key in fields)
            and (readback.get("acceptedRecords"), readback.get("rejectedRecords"),
                 readback.get("pairRecords")) == (264, 0, 107),
            "independent Hadoop readback differs from the approved result")
    pointers = {
        "j09S3Uri": prefix + "j09/",
        "inputInventoryS3Uri": prefix + "j09/_input-inventory.json",
        "publicationIndexS3Uri": prefix + "_publication-index.json",
    }
    stages = readback.get("stageRunIds")
    require(type(readback.get("schemaVersion")) is int and readback["schemaVersion"] == 1 and
            all(readback.get(key) == uri for key, uri in pointers.items()) and
            all(isinstance(readback.get(key), str) and re.fullmatch(HEX_SHA, readback[key])
                for key in ("j09ManifestSha256", "inputInventorySha256", "publicationIndexSha256")) and
            isinstance(stages, list) and len(stages) == 4 and
            all(isinstance(run, str) and re.fullmatch(r"run:[0-9a-f]{32}", run) for run in stages) and
            len(set(stages)) == 4, "missing or invalid Hadoop v1 handoff proof")
    evidence["hadoopReadback"] = readback


def pipeline(args, target):
    commit = clean_commit()
    require(re.fullmatch(RUN_ID, args.run_id), "invalid bounded run ID")
    require(args.wait_seconds is None or 60 <= args.wait_seconds <= 3900,
            "pipeline poll bound must be 60 to 3900 seconds")
    output = new_receipt(args.receipt)
    machine = pipeline_machine_arn(target, args.state_machine_arn)
    approval, approved_workflow = approved_run(args, target, commit)
    target.identify()
    binding = pipeline_binding(approved_workflow.get("binding"), commit)
    version = approved_workflow["versionArn"]
    if not args.resume:
        require(target.output("pipeline_state_machine_arn") == machine, "pipeline ARN mismatch")
        require(target.output("pipeline_state_machine_version_arn") == version,
                "deployed pipeline version differs from approval")
        require(parse_json(target.output("pipeline_run_binding"), "Terraform pipeline run binding")
                == binding, "deployed pipeline binding differs from approval")
    version_proof = check_workflow_version(target, machine, version)
    require(all(approved_workflow.get(key) == value for key, value in version_proof.items()),
            "effective immutable workflow definition differs from the approved deployment")
    if not args.resume:
        _, current = workflow_definition(target, machine, machine)
        require(all(version_proof[key] == value for key, value in current.items()),
                "active workflow definition differs from approval")
    maximum_wait = 3900 if binding is not None else 1800
    wait_seconds = maximum_wait if args.wait_seconds is None else args.wait_seconds
    require(wait_seconds <= maximum_wait, f"pipeline mode permits at most {maximum_wait} seconds")
    expected_execution = machine.replace(":stateMachine:", ":execution:") + ":" + args.run_id
    payload = json.dumps({"runId": args.run_id}, separators=(",", ":"))
    evidence = {
        "commit": commit, "account": target.account, "region": REGION,
        "environment": target.environment, "runId": args.run_id, "stateMachineArn": machine,
        "executionArn": expected_execution, "status": "SUBMISSION_UNKNOWN",
        "stateMachineVersionArn": version, "definitionSha256": version_proof["definitionSha256"],
        "approval": {"gate": args.human_gate, "profile": target.profile, **approval},
    }
    if binding is not None:
        workflow = machine.rsplit(":", 1)[-1]
        evidence["clusterReconciliation"] = {
            "clusterName": f"{workflow}-{args.run_id}", "workflowTag": workflow,
            "releaseLabel": "emr-7.14.0",
        }
    try:
        execution = None
        if not args.resume:
            try:
                execution = describe_approved_execution(
                    target, expected_execution, machine, version, args.run_id, payload,
                )
            except AwsCommandError as error:
                if error.code != "ExecutionDoesNotExist":
                    raise
            if execution is None:
                step(f"submit approved bounded pipeline runId={args.run_id}")
                try:
                    start = target.aws(
                        "stepfunctions", "start-execution", "--state-machine-arn", version,
                        "--name", args.run_id, "--input", payload,
                    )
                except OperationError:
                    evidence["submission"] = "RECONCILE"
                else:
                    require(start.get("executionArn") == expected_execution, "execution ARN mismatch")
                    evidence["startedAt"] = start.get("startDate")
            else:
                evidence["submission"] = "EXISTING"
        else:
            evidence["submission"] = "RESUME_ONLY"
        deadline = time.monotonic() + wait_seconds
        while (remaining := deadline - time.monotonic()) > 0:
            if execution is None:
                try:
                    execution = describe_approved_execution(
                        target, expected_execution, machine, version, args.run_id, payload,
                        timeout=min(30, remaining),
                    )
                except AwsCommandError as error:
                    if error.code != "ExecutionDoesNotExist":
                        raise
                    evidence["status"] = "AWAITING_VISIBILITY"
                    time.sleep(min(10, max(0, deadline - time.monotonic())))
                    continue
            result, execution = execution, None
            evidence["startedAt"] = result.get("startDate", evidence.get("startedAt"))
            status = result["status"]
            evidence["awsStatus"] = status
            evidence["status"] = status
            if status != "RUNNING":
                evidence["stoppedAt"] = result.get("stopDate")
                workflow_error = result.get("error")
                if isinstance(workflow_error, str) and re.fullmatch(
                    r"[A-Za-z0-9_.:-]{1,128}", workflow_error,
                ):
                    evidence["workflowError"] = workflow_error
                require(status == "SUCCEEDED", f"pipeline failed: {status}; see evidence for its execution ARN")
                evidence["status"] = "VALIDATION_FAILED"
                evidence["output"] = pipeline_evidence(result.get("output", "{}"), args.run_id)
                if binding is not None:
                    verify_hadoop_execution(target, binding, evidence, deadline)
                else:
                    require(evidence["output"].get("mode") != "hadoop-j09",
                            "four-stage Hadoop mode lacks a Terraform binding")
                evidence["missingPointers"] = [] if "datasetSnapshot" in evidence["output"] else [
                    "datasetSnapshot",
                ]
                evidence["status"] = "SUCCEEDED"
                return
            time.sleep(min(10, max(0, deadline - time.monotonic())))
        if evidence["status"] == "AWAITING_VISIBILITY":
            evidence["status"] = "VISIBILITY_TIMEOUT"
            raise OperationError(
                "pipeline visibility deadline reached; use --resume with a new receipt",
            )
        evidence["status"] = "POLL_TIMEOUT"
        raise OperationError("pipeline polling deadline reached; reconcile execution and EMR using the receipt")
    finally:
        write_receipt(output, evidence)


def parser(action):
    descriptions = {
        "plan": "Save a visible Terraform plan and immutable review receipt.",
        "deploy": "Apply the approved saved plan and verify the landed release.",
        "smoke": "Check liveness and readiness at the approved origin.",
        "pipeline": "Submit one run to the approved bounded Step Functions workflow.",
    }
    result = argparse.ArgumentParser(description=descriptions[action])
    result.add_argument("--environment", choices=["course"], required=True, help="explicit course target")
    if action != "smoke":
        result.add_argument("--profile", required=True)
        result.add_argument("--account", required=True)
    if action in {"plan", "deploy"}:
        result.add_argument("--plan", type=Path, required=True, help="saved .tfplan file; new for plan")
        result.add_argument("--backend-config", type=Path, required=True)
    if action == "plan":
        result.add_argument("--operation", choices=PLAN_OPERATIONS, required=True)
        result.add_argument("--var-file", type=Path, required=True)
        result.add_argument("--cost-usd", required=True)
        result.add_argument("--runtime-revision")
        result.add_argument("--image-digest")
    if action in {"deploy", "smoke", "pipeline"}:
        result.add_argument("--human-gate", required=True, help="phase human-gate.md path on local main")
    if action == "deploy":
        operations = result.add_mutually_exclusive_group()
        operations.add_argument("--rollback", action="store_true", help=argparse.SUPPRESS)
        operations.add_argument("--nat-off", action="store_true",
                                help="apply an approved NAT-only plan after workflow drain")
        result.add_argument("--drain-receipt", type=Path,
                            help="signed terminal one-run receipt for NAT-off")
    if action in {"deploy", "pipeline"}:
        result.add_argument("--receipt", type=Path, required=True)
    if action in {"deploy", "smoke"}:
        result.add_argument("--base-url", required=action == "smoke")
    if action == "deploy":
        result.add_argument("--question")
    if action == "pipeline":
        result.add_argument("--state-machine-arn", required=True)
        result.add_argument("--run-id", required=True)
        result.add_argument("--plan", type=Path, required=True)
        result.add_argument("--deployment-receipt", type=Path, required=True)
        result.add_argument("--resume", action="store_true", help="read an existing run without starting it")
        result.add_argument("--wait-seconds", type=int,
                            help="poll and verify budget in seconds (legacy 1800, Hadoop J09 3900)")
    return result


def main(action, argv):
    try:
        args = parser(action).parse_args(argv)
        if action == "smoke":
            step("smoke passed " + json.dumps(smoke(args), sort_keys=True))
        else:
            operations = {"plan": plan, "deploy": deploy, "pipeline": pipeline}
            operations[action](args, Target(args))
    except (OperationError, OSError, KeyError, TypeError, ValueError) as error:
        reason = str(error) if isinstance(error, OperationError) else "invalid response or artifact"
        print(f"==> {action} failed: {reason}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1], sys.argv[2:]))
