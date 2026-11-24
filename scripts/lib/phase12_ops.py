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
from urllib.parse import urlsplit


ROOT = Path(__file__).resolve().parents[2]
COURSE_ROOT = ROOT / "infra/terraform/environments/course"
REGION = "us-east-2"
HEX_COMMIT = r"[0-9a-f]{40}"
HEX_SHA = r"[0-9a-f]{64}"
RUN_ID = r"[a-z0-9][a-z0-9-]{0,47}"
IMAGE_DIGEST = rf"sha256:{HEX_SHA}"
PLAN_OPERATIONS = ("foundation", "release", "rollback")
ECS_TYPES = {"aws_ecs_task_definition", "aws_ecs_service"}
STATEFUL = {
    "aws_s3_bucket", "aws_s3vectors_vector_bucket", "aws_s3vectors_index",
    "aws_dynamodb_table", "aws_neptune_cluster", "aws_neptune_cluster_instance",
    "aws_sqs_queue", "aws_ecr_repository",
}


class OperationError(Exception):
    pass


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


def load_receipt(path):
    require(path.is_file() and path.stat().st_size <= 131072, "missing or oversized plan receipt")
    result = parse_json(path.read_text(encoding="utf-8"), "plan receipt")
    require(isinstance(result, dict), "invalid plan receipt")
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

    def aws(self, *args, json_output=True):
        flags = [
            "aws", "--profile", self.profile, "--region", REGION,
            "--cli-connect-timeout", "5", "--cli-read-timeout", "15", "--no-cli-pager",
        ]
        if json_output:
            flags += ["--output", "json"]
        output = command([*flags, *args], env=self.env)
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


def approvals(gate, commit, environment, digest, cost):
    fields = gate_fields(
        gate,
        "APPROVED-COMMIT", "APPROVED-ENVIRONMENT", "APPROVED-PLAN-SHA256",
        "COST-ESTIMATE-USD", "BUDGET-REMAINING-USD",
    )
    require(fields["APPROVED-COMMIT"] == commit, "human gate commit mismatch")
    require(fields["APPROVED-ENVIRONMENT"] == environment, "human gate environment mismatch")
    require(fields["APPROVED-PLAN-SHA256"] == digest, "human gate plan SHA-256 mismatch")
    require(usd(fields["COST-ESTIMATE-USD"]) == cost, "human gate cost estimate mismatch")
    require(cost <= usd(fields["BUDGET-REMAINING-USD"]), "estimated cost exceeds remaining budget")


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
    )
    for name, value in expected.items():
        require(fields[name] == value, f"human gate {name} mismatch")
    estimate = usd(fields["COST-ESTIMATE-USD"])
    limit = usd(fields["APPROVED-RUN-LIMIT-USD"])
    balance = usd(fields["BUDGET-REMAINING-USD"])
    require(estimate <= limit <= balance, "approved run estimate or limit exceeds the budget")
    return {"estimatedCostUsd": str(estimate), "approvedLimitUsd": str(limit)}


def change_summary(document, operation):
    require(operation in PLAN_OPERATIONS, "unsupported plan operation")
    counts = {name: 0 for name in ("create", "update", "delete")}
    notable = {"stateful": [], "iam": [], "high_cost": []}
    for item in document.get("resource_changes", []):
        actions = item["change"]["actions"]
        kind = item["type"]
        if actions in (["no-op"], ["read"]):
            continue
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
        if "delete" in actions:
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
        require(not active, "foundation plans may not start runtime tasks")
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
    approvals(args.human_gate, commit, target.environment, digest, usd(receipt.get("estimatedCostUsd")))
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
    allowed = {"rollback"} if args.rollback else {"foundation", "release"}
    path, backend, receipt = candidate(args, target, allowed)
    output = new_receipt(args.receipt)
    runtime = receipt["operation"] != "foundation"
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
    require(sha256(path) == receipt["planSha256"], "saved plan changed before application")
    if runtime:
        runtime_stop_time(summary["runtimeStopAt"])
    step(f"apply human-approved saved plan {receipt['planSha256']}")
    evidence = {key: receipt[key] for key in (
        "account", "region", "environment", "commit", "planSha256", "operation",
        "runtimeRevision", "imageDigest",
    )}
    evidence["status"] = "APPLY_UNKNOWN"
    if runtime:
        evidence["runtimeStopAt"] = summary["runtimeStopAt"]
    try:
        target.tf("apply", "-input=false", "-lock-timeout=60s", str(path), timeout=900, live_output=True)
        evidence["status"] = "APPLIED"
        require(target.output("environment") == target.environment and target.output("region") == REGION,
                "applied stack outputs did not identify the approved environment and region")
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
        ) if isinstance(details.get(name), str) and 0 < len(details[name]) <= 2048
    }


def pipeline(args, target):
    commit = clean_commit()
    require(re.fullmatch(RUN_ID, args.run_id), "invalid bounded run ID")
    require(60 <= args.wait_seconds <= 1800, "pipeline poll bound must be 60 to 1800 seconds")
    output = new_receipt(args.receipt)
    arn_pattern = rf"arn:aws:states:{REGION}:{target.account}:stateMachine:[A-Za-z0-9_-]{{1,80}}"
    require(re.fullmatch(arn_pattern, args.state_machine_arn), "pipeline ARN is outside the approved target")
    approval = approved_run(args, target, commit)
    target.identify()
    require(target.output("pipeline_state_machine_arn") == args.state_machine_arn, "pipeline ARN mismatch")
    machine = args.state_machine_arn
    expected_execution = machine.replace(":stateMachine:", ":execution:") + ":" + args.run_id
    evidence = {
        "commit": commit, "account": target.account, "region": REGION,
        "environment": target.environment, "runId": args.run_id, "stateMachineArn": machine,
        "executionArn": expected_execution, "status": "SUBMISSION_UNKNOWN",
        "approval": {"gate": args.human_gate, "profile": target.profile, **approval},
    }
    try:
        step(f"submit approved bounded pipeline runId={args.run_id}")
        start = target.aws(
            "stepfunctions", "start-execution", "--state-machine-arn", machine,
            "--name", args.run_id, "--input", json.dumps({"runId": args.run_id}, separators=(",", ":")),
        )
        require(start.get("executionArn") == expected_execution, "execution ARN mismatch")
        evidence["startedAt"] = start.get("startDate")
        evidence["status"] = "RUNNING"
        evidence["awsStatus"] = "RUNNING"
        deadline = time.monotonic() + args.wait_seconds
        while time.monotonic() < deadline:
            result = target.aws("stepfunctions", "describe-execution", "--execution-arn", expected_execution)
            status = result["status"]
            evidence["awsStatus"] = status
            if status != "RUNNING":
                evidence["status"] = status
                evidence["stoppedAt"] = result.get("stopDate")
                require(status == "SUCCEEDED", f"pipeline failed: {status}; see evidence for its execution ARN")
                evidence["status"] = "VALIDATION_FAILED"
                evidence["output"] = pipeline_evidence(result.get("output", "{}"), args.run_id)
                evidence["missingPointers"] = [] if "datasetSnapshot" in evidence["output"] else [
                    "datasetSnapshot",
                ]
                evidence["status"] = "SUCCEEDED"
                return
            time.sleep(min(10, max(0, deadline - time.monotonic())))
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
        result.add_argument("--rollback", action="store_true", help=argparse.SUPPRESS)
    if action in {"deploy", "pipeline"}:
        result.add_argument("--receipt", type=Path, required=True)
    if action in {"deploy", "smoke"}:
        result.add_argument("--base-url", required=action == "smoke")
    if action == "deploy":
        result.add_argument("--question")
    if action == "pipeline":
        result.add_argument("--state-machine-arn", required=True)
        result.add_argument("--run-id", required=True)
        result.add_argument("--wait-seconds", type=int, default=1800)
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
