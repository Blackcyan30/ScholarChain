"""Course operations invoked by the checked-in Bash entry points."""

import argparse
import base64
from contextlib import contextmanager
import csv
from datetime import datetime, timedelta, timezone
from decimal import Decimal, InvalidOperation
import fcntl
import hashlib
from io import StringIO
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory
import time
from urllib.parse import unquote, urlsplit
from zipfile import BadZipFile, ZipFile


ROOT = Path(__file__).resolve().parents[2]
COURSE_ROOT = ROOT / "infra/terraform/environments/course"
REGION = "us-east-2"
HEX_COMMIT = r"[0-9a-f]{40}"
HEX_SHA = r"[0-9a-f]{64}"
RUN_ID = r"[a-z0-9][a-z0-9-]{0,47}"
IMAGE_DIGEST = rf"sha256:{HEX_SHA}"
PLAN_OPERATIONS = ("foundation", "release", "rollback", "nat-off")
NAT_DELETIONS = {"aws_nat_gateway.private_egress[0]", "aws_eip.nat[0]"}
# P14-T16: emr.tf's Terraform-only intent record for the EMR security configuration. Creating it
# never replaces the configuration (an instance trigger fires only on an update or replace), so
# a NAT-off plan may create it; any other action on it, or on the configuration, stays refused.
EMR_INTENT_ADDRESS = "terraform_data.emr_security_configuration_intent[0]"
HADOOP_SOURCE = "datasets/samples/dblp/dblp-sample.xml"
HADOOP_SOURCE_KEY = "bounded/dblp/sample/dblp-sample.xml"
HADOOP_SOURCE_SHA = "60070d172bf81e6afc44d8d1678e8a2ccb330a1713764cac1c21dca37c06a30f"
# Defaults for a binding that signs no handoff bounds; the Spark staging reader's ceilings.
HANDOFF_MAX_BYTES = 2 * 1024 * 1024 * 1024
HANDOFF_MAX_OBJECTS = 8192
# Without a signed bound the Spark readback keeps the sample's 64 MiB budget.
SPARK_READ_BYTES = 64 * 1024 * 1024
# P15-T45: the sealed Spark publication index lists every published object. The P15-T24 export of
# the 100k integrated run indexes 220,290 objects in 34,365,456 bytes (p15-spark-100k-2), so the
# operator readback bounds it at 64 MiB and 400,000 rows (the old 4 MiB cap refused it).
SPARK_INDEX_MAX_BYTES = 64 * 1024 * 1024
SPARK_INDEX_MAX_ROWS = 400_000
# A pipeline execution may run for at most five hours; the operator wait adds readback time.
PIPELINE_MAX_EXECUTION = 18000
PIPELINE_READBACK_SECONDS = 480
HADOOP_STAGE = "hadoop-j09-stage"
HADOOP_STAGE_JAR = "hadoop-0.1.0-SNAPSHOT.jar"
# G3 (P14-T2): the Spark assembly is staged in the same signed, create-only release manifest at
# releases/<commit>/jobs/<jar>, the key the spark-j09 workflow reads with this checksum.
SPARK_STAGE_JAR = "sparkAnalytics-0.1.0-SNAPSHOT.jar"
HADOOP_STAGE_OBJECTS = ("sample", "hadoopJar", "publisher", "ops", "sparkJar")
STAGE_JAR_LIMIT = 134217728
TERMINAL_EXECUTION_EVENTS = {
    "SUCCEEDED": "ExecutionSucceeded", "FAILED": "ExecutionFailed",
    "ABORTED": "ExecutionAborted", "TIMED_OUT": "ExecutionTimedOut",
}
PIPELINE_RELEASES = {"hadoop-j09": "emr-7.14.0", "spark-j09": "emr-spark-8.2.0"}
ECS_TYPES = {"aws_ecs_task_definition", "aws_ecs_service"}
STATEFUL = {
    "aws_s3_bucket", "aws_s3vectors_vector_bucket", "aws_s3vectors_index",
    "aws_dynamodb_table", "aws_neptune_cluster", "aws_neptune_cluster_instance",
    "aws_sqs_queue", "aws_ecr_repository", "aws_kms_key",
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


def command(args, *, timeout=30, live_output=False, env=None, stdin=None, pass_fds=()):
    try:
        result = subprocess.run(
            args, cwd=ROOT, timeout=timeout, env=env, input=stdin, text=True,
            capture_output=not live_output, check=False, pass_fds=pass_fds,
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


def receipt_text(record):
    return json.dumps(record, indent=2, sort_keys=True, allow_nan=False) + "\n"


def write_receipt(path, record):
    with path.open("x", encoding="utf-8") as output:
        output.write(receipt_text(record))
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
        self._aws_pass_fds = ()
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
        output = command([*flags, *args], env=self.env, timeout=timeout, pass_fds=self._aws_pass_fds)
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


def gate_fields(gate, *names, gate_commit=None):
    require(
        re.fullmatch(r"docs/agent-runs/phase-[0-9]{2}/human-gate\.md", gate),
        "human gate must be a phase human-gate.md on main",
    )
    require(gate_commit is None or isinstance(gate_commit, str) and re.fullmatch(HEX_COMMIT, gate_commit),
            "human gate snapshot must be a full Git commit SHA")
    content = git("show", f"{gate_commit or 'refs/heads/main'}:{gate}")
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
    reconciliation = recorded.get("clusterReconciliation")
    release_label = reconciliation.get("releaseLabel") if isinstance(reconciliation, dict) else None
    require(release_label in PIPELINE_RELEASES.values(), "invalid drain cluster release")
    expected = {
        "account": target.account, "environment": target.environment, "region": REGION,
        "commit": commit, "runId": run, "executionArn": execution, "stateMachineVersionArn": version,
        "clusterReconciliation": {"clusterName": f"{workflow}-{run}", "workflowTag": workflow,
                                  "releaseLabel": release_label},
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


def approved_run(args, target, commit, *, gate_commit=None):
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
        gate_commit=gate_commit,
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
            intent_record = address == EMR_INTENT_ADDRESS and actions == ["create"]
            require((actions == ["delete"] and allowed) or intent_record,
                    f"NAT-off plan includes a non-egress change: {address}")
            if not intent_record:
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


def runtime_stop_at(value):
    require(
        isinstance(value, str) and re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z", value),
        "active runtime requires a known UTC runtime_stop_at",
    )
    try:
        return datetime.strptime(value, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc)
    except ValueError:
        raise OperationError("invalid runtime_stop_at calendar timestamp") from None


def runtime_stop_time(value):
    remaining = runtime_stop_at(value) - datetime.now(timezone.utc)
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
    changes = {item["address"]: item["change"] for item in document.get("resource_changes", [])}
    shared_data = changes.get("aws_iam_policy.data_emr", {})
    prior_pipeline_role = changes.get("aws_iam_role_policy.pipeline_emr[0]", {})
    variables = document.get("variables", {})
    if shared_data.get("actions") == ["update"] and prior_pipeline_role.get("before") is not None:
        require(variables.get("pipeline_accepts_new_runs", {}).get("value") is False,
                "keep pipeline starts disabled while updating shared EMR data grants")
        summary["emrDataFence"] = True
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
    if operation == "nat-off":
        def setting(name):
            return variables.get(name, {}).get("value")

        pipeline_config = setting("bounded_pipeline")
        require(isinstance(pipeline_config, dict) and pipeline_config.get("mode") in PIPELINE_RELEASES
                and setting("pipeline_accepts_new_runs") is False
                and setting("enable_private_egress") is False
                and setting("course_cleanup_enabled") is False,
                "NAT-off requires retained inert bounded configuration and cleanup disabled")
    if (variables.get("bounded_pipeline", {}).get("value") is not None
            and variables.get("pipeline_accepts_new_runs", {}).get("value", True)
            and not variables.get("course_cleanup_enabled", {}).get("value", False)):
        summary["pipelineVersioned"] = planned_pipeline_workflow(document, target)
        if operation == "release":
            carried = carried_pipeline_revision(document, changes, git("rev-parse", "HEAD"))
            if carried is not None:
                summary["pipelineCarriedRevision"] = carried
    return summary, active


# P15-T66: a release at a later commit keeps the pipeline revision that was signed and deployed
# before it (bounded_pipeline.revision stays X while the runtime moves on). The deploy may verify
# that binding against X instead of the release commit only when the saved plan leaves every
# pipeline resource unchanged, so no workflow, EMR grant or role is rewritten at the new commit,
# and X is an ancestor of the release commit. Anything else keeps the strict revision check.
PIPELINE_FENCE_ADDRESSES = (
    "aws_sfn_state_machine.bounded", "aws_iam_policy.data_emr", "aws_iam_role_policy.pipeline_emr[0]",
)


def carried_pipeline_revision(document, changes, commit):
    try:
        binding = json.loads(document["output_changes"]["pipeline_run_binding"]["after"])
        revision = binding["revision"]
    except (KeyError, TypeError, ValueError):
        return None
    if not isinstance(revision, str) or not re.fullmatch(HEX_COMMIT, revision) or revision == commit:
        return None
    if not all(changes.get(address, {}).get("actions") == ["no-op"] for address in PIPELINE_FENCE_ADDRESSES):
        return None
    try:
        git("merge-base", "--is-ancestor", revision, commit)
    except OperationError:
        return None
    return revision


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
        # G5: the ALB name exists only after this apply, so the origin is derived from the
        # applied state below and no human signs it in advance. The CA bundle check is real.
        cacert = ca_bundle()
        if args.rollback:
            require(args.question, "rollback requires a smoke question")
            question, token = query_preflight(args.question)
        else:
            require(not args.question, "the release smoke checks health only; run the evidence query "
                    "after the Neptune load with smoke-test.sh --query")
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
        if summary.get("emrDataFence"):
            try:
                base = pipeline_machine_arn(target, target.output("pipeline_state_machine_arn"))
                evidence["emrDataFence"] = nat_drain_observation(target, base)
            except OperationError as error:
                evidence["status"] = getattr(error, "status", "DRAIN_UNKNOWN")
                evidence["emrDataFenceError"] = str(error)
                raise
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
                carried=summary.get("pipelineCarriedRevision"),
            )
            evidence["status"] = "WORKFLOW_VERIFIED"
        if runtime:
            evidence["taskDefinitions"] = verify_services(target, active, image, receipt["imageDigest"])
            evidence["status"] = "REVISION_VERIFIED"
            origin = applied_origin(target, args.base_url)
            evidence["origin"] = origin
            wait_healthy(origin, cacert)
            evidence["smoke"] = {"origin": origin, "liveness": "ok", "readiness": "ready"}
            if args.rollback:
                identity = f"{receipt['commit']}:{receipt['planSha256']}:{origin}"
                evidence["smoke"] = query_checks(origin, token, question, identity, cacert)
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


# The imported course certificate covers exactly one label under this name, which is the
# shape of every internet-facing ALB DNS name in the Region.
ALB_HOST = r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.us-east-2\.elb\.amazonaws\.com"
# P15-T53: after ECS reports the tasks running, the query service still replays the full Spark
# export (about 2.5 GB, several minutes) before /readyz answers, so the deploy waits up to 900 s
# (the 1/3 headroom rule over a replay of up to about 11 min).
HEALTH_WAIT_SECONDS = 900


CA_BUNDLE_LIMIT = 64 * 1024


def ca_bundle():
    """Before apply this proves only a bounded PEM certificate file with no private key in it.

    curl then verifies the ALB chain and host name against it on every request (`--cacert`, no
    skip); a wrong certificate fails closed at the first smoke request."""
    value = os.environ.get("CURL_CA_BUNDLE", "")
    require(value and Path(value).is_file(),
            "set CURL_CA_BUNDLE to the PEM certificate file of the course ALB certificate; "
            "TLS verification is never skipped")
    path = Path(value).resolve()
    with path.open("rb") as source:
        data = source.read(CA_BUNDLE_LIMIT + 1)
    require(len(data) <= CA_BUNDLE_LIMIT and b"-----BEGIN CERTIFICATE-----" in data
            and b"-----END CERTIFICATE-----" in data and b"PRIVATE KEY" not in data,
            "CURL_CA_BUNDLE must be a PEM certificate file of at most 64 KiB with no private key")
    return str(path)


def applied_origin(target, requested=None):
    host = target.output("runtime_ingress_dns_name").strip().rstrip(".").lower()
    require(re.fullmatch(ALB_HOST, host),
            "the applied load balancer name is not covered by the signed *.us-east-2.elb.amazonaws.com certificate")
    origin = f"https://{host}"
    require(requested is None or https_origin(requested) == origin,
            "smoke origin differs from the applied load balancer")
    step(f"smoke origin from applied state {origin}")
    return origin


def query_preflight(question):
    require(isinstance(question, str) and question.strip() and len(question) <= 320,
            "expected a bounded smoke question")
    token = os.environ.get("SCHOLARCHAIN_SMOKE_BEARER_TOKEN", "")
    require(re.fullmatch(r"[A-Za-z0-9._~+/=-]{1,8192}", token),
            "inject SCHOLARCHAIN_SMOKE_BEARER_TOKEN from the approved Secrets Manager secret")
    return question, token


def smoke_request(base, path, status, *, token=None, body=None, key=None, cacert=None):
    flags = [
        "curl", "--disable", "--silent", "--show-error", "--proto", "=https",
        "--connect-timeout", "5", "--max-time", "25", "--max-filesize", "131072",
        "--write-out", "\n%{http_code}",
    ]
    if cacert:
        flags += ["--cacert", cacert]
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


def smoke_health(base, cacert=None):
    step("smoke liveness and readiness")
    require(smoke_request(base, "/healthz", 200, cacert=cacert).get("status") == "ok",
            "liveness status mismatch")
    require(smoke_request(base, "/readyz", 200, cacert=cacert).get("status") == "ready",
            "readiness status mismatch")


def wait_healthy(base, cacert, seconds=HEALTH_WAIT_SECONDS):
    """ALB targets turn healthy some time after ECS reports the tasks running; wait a bounded time."""
    deadline = time.monotonic() + seconds
    while True:
        try:
            return smoke_health(base, cacert)
        except OperationError as error:
            require(time.monotonic() < deadline, f"runtime not healthy within {seconds}s: {error}")
            step(f"runtime not healthy yet ({error}); retry in 10s")
            time.sleep(10)


def smoke(args):
    base = smoke_origin(args)
    smoke_health(base)
    return {"origin": base, "liveness": "ok", "readiness": "ready"}


def query_checks(base, token, question, identity, cacert=None):
    """The release smoke's evidence checks: verified citation, its evidence, replay, typed error."""
    body = json.dumps({
        "schemaVersion": 1, "question": question, "mode": "synchronous",
        "retrieval": {"mode": "graph-only", "graphLimit": 8, "vectorLimit": 2, "maxPathDepth": 2},
    })
    key = "smoke-" + hashlib.sha256(identity.encode("utf-8")).hexdigest()[:32]
    step("smoke bounded query, citation and idempotency")
    result = smoke_request(base, "/v1/query", 200, token=token, body=body, key=key, cacert=cacert)
    evidence = next((
        citation for claim in result.get("claims", []) if claim.get("verificationStatus") == "VERIFIED"
        for citation in claim.get("evidenceIds", []) if re.fullmatch(r"evidence:[0-9a-f]{32}", citation)
    ), None)
    require(evidence and result.get("queryId"), "query did not return a verified citation")
    record = smoke_request(base, f"/v1/evidence/{evidence}", 200, token=token, cacert=cacert)
    require(record.get("evidenceId") == evidence and record.get("sourceUri") and record.get("sourceRecordId"),
            "evidence does not match the returned citation and provenance")
    repeated = smoke_request(base, "/v1/query", 200, token=token, body=body, key=key, cacert=cacert)
    require(result["queryId"] == repeated.get("queryId") and result["claims"] == repeated.get("claims"),
            "idempotent replay changed the result")
    failure = smoke_request(base, "/v1/query", 400, token=token, body="{", cacert=cacert)
    require(failure.get("error") and failure.get("traceId"), "expected a typed, correlated error")
    return {
        "origin": base, "queryId": result["queryId"], "evidenceId": evidence,
        "expectedErrorTrace": failure["traceId"],
    }


LOADER_PINS = ("RUN-ID", "LOADER-SAMPLE", "LOADER-TASK-DEFINITION-ARN", "LOADER-CLUSTER-ARN",
               "LOADER-NEPTUNE-RESOURCE-ID", "LOADER-PUBLICATION-RUN-ID")
LOAD_ID = r"[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}"


def verified_load(loader, deployed, pins):
    """The launcher receipt (G1) must be the signed window's and end in the loader's own verified load."""
    require(all(loader.get(key) == deployed.get(key) for key in ("account", "commit", "environment", "region")),
            "loader receipt belongs to another account, commit or environment")
    signed = {"runId": pins["RUN-ID"], "sample": pins["LOADER-SAMPLE"],
              "taskDefinitionArn": pins["LOADER-TASK-DEFINITION-ARN"], "clusterArn": pins["LOADER-CLUSTER-ARN"],
              "neptuneClusterResourceId": pins["LOADER-NEPTUNE-RESOURCE-ID"]}
    require(all(loader.get(key) == value for key, value in signed.items()),
            "loader receipt differs from the signed window run, sample, task, cluster or Neptune resource")
    attempts = loader.get("attempts")
    last = attempts[-1] if isinstance(attempts, list) and attempts else {}
    task = last.get("task") if isinstance(last, dict) else None
    output = last.get("loader") if isinstance(last, dict) else None
    launch = last.get("launch") if isinstance(last, dict) else None
    require(isinstance(task, dict) and task.get("exitCode") == 0 and isinstance(output, dict) and
            output.get("outcome") == "verified" and output.get("loadStatus") == "LOAD_COMPLETED",
            "the evidence query smoke needs a verified Neptune load; run launch-neptune-loader.sh first")
    cluster = pins["LOADER-CLUSTER-ARN"].rsplit("/", 1)[1]
    task_arn = launch.get("taskArn") if isinstance(launch, dict) else None
    require(output.get("runId") == pins["LOADER-PUBLICATION-RUN-ID"]
            and output.get("clusterResourceId") == pins["LOADER-NEPTUNE-RESOURCE-ID"]
            and isinstance(output.get("loadId"), str) and re.fullmatch(LOAD_ID, output["loadId"])
            and isinstance(task_arn, str) and re.fullmatch(
                rf"arn:aws:ecs:{REGION}:{deployed.get('account')}:task/{re.escape(cluster)}/[0-9a-f]{{32}}", task_arn),
            "loader receipt does not name the signed publication run, Neptune resource, a load and a task")
    return {"windowRunId": pins["RUN-ID"], "publicationRunId": output["runId"],
            "neptuneClusterResourceId": output["clusterResourceId"], "taskArn": task_arn, "loadId": output["loadId"]}


def alarm_states(target):
    """Every course alarm and its state; a critical one is any alarm that is not a scaling trigger."""
    reply = target.aws("cloudwatch", "describe-alarms", "--alarm-name-prefix", f"scholarchain-{target.environment}-",
                       "--alarm-types", "MetricAlarm", "CompositeAlarm", "--max-items", "100")
    metric, composite = reply.get("MetricAlarms"), reply.get("CompositeAlarms", [])
    require(isinstance(metric, list) and isinstance(composite, list) and not reply.get("NextToken"),
            "course alarm listing is incomplete")
    rows = []
    for item in [*metric, *composite]:
        actions = item.get("AlarmActions") or []
        scaling = bool(actions) and all(isinstance(a, str) and a.startswith("arn:aws:autoscaling:") for a in actions)
        rows.append({"name": item.get("AlarmName"), "state": item.get("StateValue"), "critical": not scaling})
    require(any(row["critical"] for row in rows),
            "no course alarm is deployed; the release plan needs enable_course_alarms = true")
    return sorted(rows, key=lambda row: str(row["name"]))


def query_smoke(args, target):
    """G4: after the Neptune load, query the deployed release once through its applied origin, then
    record every course alarm; an active critical alarm fails the smoke (P14-T2-R1)."""
    commit = clean_commit()
    output = new_receipt(args.receipt)
    fields = gate_fields(args.human_gate, "APPROVED-COMMIT", "APPROVED-ENVIRONMENT", "APPROVED-PLAN-SHA256",
                         *(f"APPROVED-WINDOW-{name}" for name in LOADER_PINS))
    require(fields["APPROVED-COMMIT"] == commit and fields["APPROVED-ENVIRONMENT"] == args.environment,
            "query smoke gate commit or environment mismatch")
    plan_sha = fields["APPROVED-PLAN-SHA256"]
    deployed = load_receipt(args.deployment_receipt, label="release deployment receipt")
    expected = {"account": target.account, "environment": args.environment, "region": REGION, "commit": commit,
                "operation": "release",
                "status": "READY", "planSha256": plan_sha, "runtimeRevision": commit}
    require(all(deployed.get(key) == value for key, value in expected.items()),
            "release deployment receipt does not identify the signed, ready release")
    origin = deployed.get("origin")
    require(isinstance(origin, str) and re.fullmatch("https://" + ALB_HOST, origin),
            "release deployment receipt has no applied origin covered by the signed certificate")
    stop_at = runtime_stop_at(deployed.get("runtimeStopAt"))
    require(datetime.now(timezone.utc) + timedelta(minutes=2) < stop_at,
            "the runtime stops within two minutes; the query smoke would race the scale-in")
    pins = {name: fields[f"APPROVED-WINDOW-{name}"] for name in LOADER_PINS}
    load = verified_load(load_receipt(args.loader_evidence, label="loader receipt"), deployed, pins)
    question, token = query_preflight(args.question)
    cacert = ca_bundle()
    loader_sha = sha256(args.loader_evidence)
    evidence = {"schemaVersion": 1, "operation": "query-smoke", "account": target.account,
                "environment": args.environment, "region": REGION, "commit": commit, "planSha256": plan_sha,
                "imageDigest": deployed.get("imageDigest"), "deploymentReceiptSha256": sha256(args.deployment_receipt),
                "loaderEvidenceSha256": loader_sha, "load": load, "origin": origin, "status": "FAILED"}
    try:
        smoke_health(origin, cacert)
        # A fresh key: a deploy-time answer from the empty graph is never replayed.
        evidence["smoke"] = query_checks(origin, token, question, f"{commit}:{plan_sha}:{origin}:{loader_sha}",
                                         cacert)
        evidence["alarms"] = alarm_states(target)
        active = [row["name"] for row in evidence["alarms"] if row["critical"] and row["state"] == "ALARM"]
        require(not active, f"critical alarm active: {', '.join(map(str, active))}")
        evidence["status"] = "VERIFIED"
    except OperationError as error:
        evidence["error"] = str(error)
        raise
    finally:
        write_receipt(output, evidence)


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
    base_fields = {"mode", "revision", "snapshotLabel", "curatedBucket", "logBucket"}
    spark_fields = {"graphBucket", "hadoopRunId", "hadoopJ09RunId", "j09ManifestSha256", "inputInventorySha256",
                    "startYear", "endYear"}
    require(isinstance(binding, dict) and isinstance(binding.get("mode"), str),
            "invalid Terraform pipeline run binding")
    spark = binding["mode"] == "spark-j09"
    required = base_fields | spark_fields if spark else base_fields
    # Signed bounds are optional here so older receipts keep their sample defaults.
    optional = {"maxInputBytes", "maxInputObjects"} | (set() if spark else {"sourceSha256", "minAcceptedWorks"})
    # The signed Spark vector cap is independent of the all-or-none handoff bounds.
    independent = {"executionSeconds"} | ({"maxVectorDocuments"} if spark else set())
    require(required <= binding.keys() <= required | optional | independent
            and (binding.keys() & optional in (set(), optional)),
            "invalid Terraform pipeline run binding")
    require(binding["mode"] in PIPELINE_RELEASES and binding["revision"] == commit,
            "pipeline run binding does not match the approved mode and revision")
    fields = (
        ("snapshotLabel", r"[A-Za-z0-9][A-Za-z0-9._-]{0,79}"),
        ("curatedBucket", r"[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]"),
        ("logBucket", r"[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]"),
    )
    require(all(isinstance(binding[key], str) and re.fullmatch(pattern, binding[key])
                for key, pattern in fields), "invalid Terraform pipeline binding fields")
    if "maxInputBytes" in binding:
        require(type(binding["maxInputBytes"]) is int and 1 <= binding["maxInputBytes"] <= HANDOFF_MAX_BYTES
                and type(binding["maxInputObjects"]) is int
                and 1 <= binding["maxInputObjects"] <= HANDOFF_MAX_OBJECTS,
                "invalid signed handoff bounds in Terraform pipeline binding")
    if "executionSeconds" in binding:
        require(type(binding["executionSeconds"]) is int
                and 60 <= binding["executionSeconds"] <= PIPELINE_MAX_EXECUTION,
                "invalid signed run window in Terraform pipeline binding")
    if "maxVectorDocuments" in binding:
        require(type(binding["maxVectorDocuments"]) is int and 1 <= binding["maxVectorDocuments"] <= 50000,
                "invalid signed vector document cap in Terraform pipeline binding")
    if "sourceSha256" in binding:
        require(isinstance(binding["sourceSha256"], str) and re.fullmatch(HEX_SHA, binding["sourceSha256"])
                and type(binding["minAcceptedWorks"]) is int and 0 <= binding["minAcceptedWorks"] <= 10**12,
                "invalid signed Hadoop input in Terraform pipeline binding")
    if spark:
        require(all(isinstance(binding[key], str) and re.fullmatch(pattern, binding[key])
                    for key, pattern in (("graphBucket", fields[1][1]),
                                         ("hadoopRunId", RUN_ID),
                                         ("hadoopJ09RunId", r"run:[0-9a-f]{32}"),
                                         ("j09ManifestSha256", HEX_SHA),
                                         ("inputInventorySha256", HEX_SHA))) and
                binding["graphBucket"] != binding["curatedBucket"] and
                type(binding["startYear"]) is int and type(binding["endYear"]) is int and
                1000 <= binding["startYear"] <= binding["endYear"] <= 3000,
                "invalid pinned Spark handoff in Terraform pipeline binding")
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


def capture_workflow(target, commit, planned, carried=None):
    base = pipeline_machine_arn(target, target.output("pipeline_state_machine_arn"))
    version = target.output("pipeline_state_machine_version_arn")
    # A carried revision comes only from the re-verified plan summary (carried_pipeline_revision):
    # an earlier, already deployed pipeline revision that this plan leaves untouched.
    require(carried is None or (re.fullmatch(HEX_COMMIT, carried) and carried != commit),
            "invalid carried pipeline revision")
    binding = pipeline_binding(parse_json(target.output("pipeline_run_binding"),
                                          "Terraform pipeline run binding"), carried or commit)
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


EMR_CREATE_AUTHORIZATION_ERRORS = frozenset({
    "AccessDenied", "AccessDeniedException", "Emr.AccessDeniedException", "ElasticMapReduce.AccessDeniedException",
})


def explicit_create_rejection(events, entries, exits):
    """Prove one failed EMR create call and its exact unconfirmed-creation catch."""
    if len(entries) != 1 or len(exits) > 1:
        return None
    stage = entries[0]["id"]
    caught = events[-2]
    terminal = events[-1]
    if (caught.get("type") != "FailStateEntered" or
            caught.get("stateEnteredEventDetails", {}).get("name") != "CreationUnconfirmed" or
            terminal.get("previousEventId") != caught["id"] or
            terminal.get("executionFailedEventDetails", {}).get("error") != "ClusterCreationUnconfirmed"):
        return None
    sequence = events[stage:caught["id"] - 1]
    kinds = [event.get("type") for event in sequence]
    if kinds[-1:] == ["TaskStateExited"]:
        if exits != [sequence[-1]]:
            return None
        kinds.pop()
    elif exits:
        return None
    if kinds not in (["TaskScheduled", "TaskFailed"], ["TaskScheduled", "TaskStarted", "TaskFailed"]):
        return None
    if any(item.get("previousEventId") != item["id"] - 1 for item in [*sequence, caught]):
        return None
    scheduled, failed = sequence[0], sequence[len(kinds) - 1]
    for item, field in ((scheduled, "taskScheduledEventDetails"), (failed, "taskFailedEventDetails")):
        details = item.get(field, {})
        if details.get("resource") != "createCluster" or details.get("resourceType") != "elasticmapreduce":
            return None
    error = failed["taskFailedEventDetails"].get("error")
    if not isinstance(error, str) or error not in EMR_CREATE_AUTHORIZATION_ERRORS:
        return None
    if exits:
        output = parse_json(exits[0]["stateExitedEventDetails"].get("output"), "CreateCluster rejection output")
        if not isinstance(output, dict) or set(output) - {"Error", "Cause"} or output.get("Error") != error:
            return None
    return {"noClusterState": "CreationUnconfirmed", "historyEventId": failed["id"],
            "createAuthorizationError": error}


def window_input_matches(actual, expected):
    """Compare a bounded one-field JSON input without accepting duplicate or extra keys."""
    def run_id(raw):
        if not isinstance(raw, str) or len(raw) > 512:
            return None

        def single_field(pairs):
            if len(pairs) != 1:
                raise ValueError("window input must use one field")
            return dict(pairs)

        try:
            value = json.loads(raw, object_pairs_hook=single_field)
        except (ValueError, RecursionError):
            return None
        run = value.get("runId") if isinstance(value, dict) else None
        return run if isinstance(run, str) and re.fullmatch(RUN_ID, run) else None

    observed = run_id(actual)
    return observed is not None and observed == run_id(expected)


def bounded_execution_history(target, execution_arn, status, payload, *, window_input=False):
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
            or not (window_input_matches(events[0].get("executionStartedEventDetails", {}).get("input"), payload)
                    if window_input else events[0].get("executionStartedEventDetails", {}).get("input") == payload)
            or events[-1].get("type") != TERMINAL_EXECUTION_EVENTS[status]
            or any(event.get("type") == "ExecutionRedriven" for event in events)):
        raise NatDrainError("DRAIN_UNKNOWN", "history is incomplete, redriven or differs from the approved run")
    return events


def drain_create_evidence(target, execution_arn, status, payload, *, allow_create_authorization_rejection=False,
                          window_definition=None, window_input=False):
    events = bounded_execution_history(target, execution_arn, status, payload,
                                       window_input=window_input or window_definition is not None)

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
        if window_definition is not None and name in WINDOW_GUARD_FAILURES:
            return _prove_window_guard_failure(target, events, *window_definition)

    if allow_create_authorization_rejection and status == "FAILED":
        rejected = explicit_create_rejection(events, entries, exits)
        if rejected is not None:
            return rejected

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


def verify_drain_run(target, run, *, allow_create_authorization_rejection=False, allow_window_admission_failure=False):
    base, version = run["stateMachineArn"], run["stateMachineVersionArn"]
    execution_arn, name = run["executionArn"], run["runId"]
    version_proof = check_workflow_version(target, base, version)
    if version_proof["definitionSha256"] != run["definitionSha256"]:
        raise NatDrainError("DRAIN_UNKNOWN", "approved immutable workflow definition differs from receipt")
    payload = json.dumps({"runId": name}, separators=(",", ":"))
    try:
        if allow_window_admission_failure:
            execution = describe_window_execution(target, execution_arn, base, name, payload)
            require(window_qualifier_matches(execution, version), "execution does not use the signed numeric window version")
        else:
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
    proof = drain_create_evidence(target, execution_arn, status, payload,
                                  allow_create_authorization_rejection=allow_create_authorization_rejection,
                                  window_definition=(base, version, execution, run["definitionSha256"])
                                  if allow_window_admission_failure else None)
    cluster_id = proof.get("clusterId")
    if any(run.get(key, {}).get("clusterId") not in (None, cluster_id)
           for key in ("output", "clusterTermination")):
        raise NatDrainError("DRAIN_UNKNOWN", "matching cluster ID differs from the signed receipt")
    if status == "SUCCEEDED":
        output = pipeline_evidence(execution.get("output"), name)
        if (output["clusterId"] != cluster_id or
                PIPELINE_RELEASES.get(output.get("mode")) != run["clusterReconciliation"]["releaseLabel"]):
            raise NatDrainError("DRAIN_UNKNOWN", "successful execution lacks matching cluster lineage")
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


def describe_window_execution(target, execution_arn, base, name, payload, *, timeout=30):
    """Identify the exact run even if AWS reports it was submitted with a wrong qualifier."""
    result = target.aws("stepfunctions", "describe-execution", "--execution-arn", execution_arn,
                        timeout=timeout)
    version, alias = result.get("stateMachineVersionArn"), result.get("stateMachineAliasArn")
    qualified = re.escape(base) + ":"
    require(result.get("executionArn") == execution_arn and result.get("name") == name and
            result.get("stateMachineArn") == base and window_input_matches(result.get("input"), payload) and
            (version is None or (isinstance(version, str) and re.fullmatch(qualified + r"[1-9][0-9]*", version))) and
            (alias is None or (isinstance(alias, str) and re.fullmatch(qualified + r"[A-Za-z0-9_-]{1,80}", alias))),
            "execution identity, input or qualifier is outside the approved window")
    return result


def window_qualifier_matches(execution, version):
    return execution.get("stateMachineVersionArn") == version and execution.get("stateMachineAliasArn") is None


def _window_guard_chain(events, state, paths):
    caught, terminal = events[-2:]
    if (caught.get("type") != "FailStateEntered" or
            caught.get("stateEnteredEventDetails", {}).get("name") != state or
            terminal.get("previousEventId") != caught["id"] or
            terminal.get("executionFailedEventDetails", {}).get("error") != state):
        raise NatDrainError("DRAIN_UNKNOWN", f"execution did not reach the exact {state} failure")

    def visit(event):
        if isinstance(event.get("type"), str) and event["type"].endswith("StateEntered"):
            return event.get("stateEnteredEventDetails", {}).get("name")
        return None

    visited = [name for event in events if (name := visit(event)) is not None]
    require(visited in paths, "execution history did not stay inside the pre-cluster version guard")
    event = caught
    ancestry = [event]
    while event["id"] > 1:
        previous = event.get("previousEventId")
        require(type(previous) is int and 0 < previous < event["id"], "version guard history chain is incomplete")
        event = events[previous - 1]
        ancestry.append(event)
    ancestry.reverse()
    require([name for step in ancestry if (name := visit(step)) is not None] == visited,
            "failure was not linked to the complete version guard")
    return visited, ancestry


WINDOW_ADMISSION_LOOKUPS = {"DescribeWindowExecution": ("describeExecution", "sfn"),
                            "ReadWindowVersion": ("getParameter", "ssm")}
WINDOW_GUARD_FAILURES = frozenset({"UnapprovedWindowVersion", "WindowAdmissionUnavailable"})
WINDOW_ADMISSION_EVENTS = {"TaskFailed": "taskFailedEventDetails", "TaskTimedOut": "taskTimedOutEventDetails",
                           "TaskStartFailed": "taskStartFailedEventDetails"}


def _admission_failure_event(events):
    terminal = "WindowAdmissionUnavailable"
    base = ["ValidateRequest", "DescribeWindowExecution"]
    visited, chain = _window_guard_chain(events, terminal, (base + [terminal], base + ["ReadWindowVersion", terminal]))
    stage = visited[-2]
    action, service = WINDOW_ADMISSION_LOOKUPS[stage]
    entered = next((i for i, event in enumerate(chain) if event.get("type") == "TaskStateEntered"
                    and event.get("stateEnteredEventDetails", {}).get("name") == stage), None)
    require(entered is not None, "admission lookup task was not entered")
    attempts = chain[entered + 1:-1]
    if attempts and attempts[-1].get("type") == "TaskStateExited":
        require(attempts[-1].get("stateExitedEventDetails", {}).get("name") == stage,
                "admission lookup failure exited a different state")
        attempts.pop()
    failure = attempts[-1] if attempts else {}
    kind = failure.get("type")
    details = failure.get(WINDOW_ADMISSION_EVENTS.get(kind), {})
    error = details.get("error", "States.Timeout" if kind == "TaskTimedOut" else None)
    scheduled = [event.get("taskScheduledEventDetails", {}) for event in attempts[:-1]
                 if event.get("type") == "TaskScheduled"]
    require(kind in WINDOW_ADMISSION_EVENTS and details.get("resource") == action
            and details.get("resourceType") in {service, f"aws-sdk:{service}"}
            and scheduled and all(item.get("resource") == action and
                                  item.get("resourceType") in {service, f"aws-sdk:{service}"} for item in scheduled)
            and isinstance(error, str) and re.fullmatch(r"[A-Za-z0-9_.:-]{1,256}", error),
            "admission failure is not linked to the exact read-only lookup")
    return {"state": stage, "eventId": failure["id"], "error": error}


def _verify_execution_definition(target, base, execution, definition_sha256):
    execution_arn = execution["executionArn"]
    associated = target.aws("stepfunctions", "describe-state-machine-for-execution", "--execution-arn",
                            execution_arn, "--included-data", "ALL_DATA")
    name = base.rsplit(":", 1)[-1]
    actual_machine = associated.get("stateMachineArn")
    observed_arns = (base, execution.get("stateMachineVersionArn"), execution.get("stateMachineAliasArn"))
    require(isinstance(actual_machine, str) and actual_machine in observed_arns
            and associated.get("name") == name and associated.get("mapRunArn") is None
            and associated.get("roleArn") == f"arn:aws:iam::{target.account}:role/{name}",
            "rejected execution is not associated with the approved course workflow")
    _, observed_hash = workflow_definition_digest(associated.get("definition"), "rejected execution definition")
    require(observed_hash == definition_sha256, "rejected execution did not run the approved guarded definition")
    return observed_hash


def _prove_window_guard_failure(target, events, base, version, execution, definition_sha256):
    state = events[-2].get("stateEnteredEventDetails", {}).get("name")
    require(state in WINDOW_GUARD_FAILURES, "execution did not reach a dedicated window guard failure")
    if state == "WindowAdmissionUnavailable":
        failure = _admission_failure_event(events)
    else:
        expected = ["ValidateRequest", "DescribeWindowExecution", "ReadWindowVersion", "VerifyWindowVersion", state]
        _window_guard_chain(events, state, (expected,))
        failure = None
    observed_hash = _verify_execution_definition(target, base, execution, definition_sha256)
    proof = {"noClusterState": state, "historyEventId": events[-2]["id"]}
    if failure is not None:
        proof["admissionFailure"] = {**failure, "definitionSha256": observed_hash}
    elif window_qualifier_matches(execution, version):
        proof["versionGuardFailure"] = {"definitionSha256": observed_hash}
    if not window_qualifier_matches(execution, version):
        proof["rejectedExecution"] = {"stateMachineVersionArn": execution.get("stateMachineVersionArn"),
                                      "stateMachineAliasArn": execution.get("stateMachineAliasArn"),
                                      "definitionSha256": observed_hash}
    return proof


def prove_window_guard_rejection(target, base, version, execution, payload, definition_sha256):
    """Verify the applicable pre-create guard failure for a rejected qualifier."""
    require(not window_qualifier_matches(execution, version) and execution.get("status") == "FAILED"
            and not execution.get("redriveCount", 0), "execution is not a terminal rejected qualifier")
    events = bounded_execution_history(target, execution["executionArn"], "FAILED", payload, window_input=True)
    return _prove_window_guard_failure(target, events, base, version, execution, definition_sha256)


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

    verify_pipeline_cluster(target, evidence, "Hadoop", expected["releaseLabel"])

    remaining = int(deadline - time.monotonic())
    require(remaining > 0, "pipeline deadline reached before Hadoop readback")
    result = command([
        sys.executable, "-E", "-B", str(ROOT / "scripts/lib/bounded_hadoop_publication.py"),
        "verify", "--run-id", run_id, "--bucket", binding["curatedBucket"],
        "--expected-bucket-owner", target.account, "--snapshot-label", binding["snapshotLabel"],
        "--code-version", binding["revision"],
        "--source-sha256", binding.get("sourceSha256", HADOOP_SOURCE_SHA),
        "--min-accepted-works", str(binding.get("minAcceptedWorks", 0)),
        "--max-bytes", str(binding.get("maxInputBytes", HANDOFF_MAX_BYTES)),
        "--max-objects", str(binding.get("maxInputObjects", HANDOFF_MAX_OBJECTS)),
    ], env=target.env, timeout=min(remaining, 420))
    readback = parse_json(result, "bounded Hadoop publication verification")
    counts = (readback.get("acceptedRecords"), readback.get("rejectedRecords"),
              readback.get("pairRecords")) if isinstance(readback, dict) else ()
    sample = binding.get("sourceSha256", HADOOP_SOURCE_SHA) == HADOOP_SOURCE_SHA
    fields = ("runId", "mode", "evidencePrefix", "manifestS3Uri", "publicationSealS3Uri",
              "datasetSnapshot", "codeVersion")
    require(isinstance(readback, dict) and all(readback.get(key) == report[key] for key in fields)
            and readback.get("sourceSha256", binding.get("sourceSha256", HADOOP_SOURCE_SHA))
            == binding.get("sourceSha256", HADOOP_SOURCE_SHA)
            and (counts == (264, 0, 107) if sample else
                 len(counts) == 3 and all(type(value) is int and value >= 0 for value in counts)
                 and counts[0] > 0 and type(readback.get("hadoopAcceptedRecords")) is int
                 and type(readback.get("hadoopInputRecords")) is int
                 and readback["hadoopAcceptedRecords"] >= binding.get("minAcceptedWorks", 0)
                 and readback["hadoopAcceptedRecords"] <= readback["hadoopInputRecords"]),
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


def verify_pipeline_cluster(target, evidence, application, release):
    report = evidence["output"]
    run_id, cluster_id = report["runId"], report["clusterId"]
    workflow = evidence["stateMachineArn"].rsplit(":", 1)[-1]
    cluster = target.aws("emr", "describe-cluster", "--cluster-id", cluster_id).get("Cluster", {})
    status = cluster.get("Status", {})
    require(cluster.get("Id") == cluster_id and cluster.get("Name") == f"{workflow}-{run_id}"
            and cluster.get("ReleaseLabel") == release
            and [app.get("Name") for app in cluster.get("Applications", [])] == [application]
            and {"Key": "ScholarChainWorkflow", "Value": workflow} in cluster.get("Tags", [])
            and status.get("State") == "TERMINATED",
            f"approved {application} cluster termination was not confirmed")
    ended_at = emr_end_time(status.get("Timeline", {}).get("EndDateTime"))
    evidence["clusterTermination"] = {"clusterId": cluster_id, "state": "TERMINATED",
                                      "endedAt": ended_at, "releaseLabel": release}


def spark_rows(content, label):
    for line in content.splitlines():
        row = parse_json(line.decode("utf-8"), label)
        require(isinstance(row, dict), f"invalid {label} row")
        yield row


SPARK_GRAPH_NODE_KINDS = {
    "Researcher": "researcher", "AuthorMention": "mention", "Work": "work",
    "Venue": "venue", "Institution": "institution", "Topic": "topic",
    "TextChunk": "chunk", "DatasetSnapshot": "snapshot",
}
SPARK_GRAPH_ENDPOINTS = {
    "AUTHORED": ({"Researcher"}, {"Work"}),
    "RESOLVES_TO": ({"AuthorMention"}, {"Researcher"}),
    "COAUTHORED_WITH": ({"Researcher"}, {"Researcher"}),
    "PUBLISHED_IN": ({"Work"}, {"Venue"}),
    "AFFILIATED_WITH": ({"Researcher", "AuthorMention"}, {"Institution"}),
    "HAS_TOPIC": ({"Work", "Researcher"}, {"Topic"}),
    "DERIVED_FROM": (SPARK_GRAPH_NODE_KINDS, SPARK_GRAPH_NODE_KINDS),
    "SUPPORTED_BY": (SPARK_GRAPH_NODE_KINDS, SPARK_GRAPH_NODE_KINDS),
}
SPARK_SOURCE_TYPES = {"DBLP", "OPENALEX", "ORCID", "CROSSREF", "SEMANTIC_SCHOLAR",
                      "ARXIV", "SCHOLARCHAIN"}
MAX_SIGNED_LONG = 2**63 - 1


def spark_text(value):
    return isinstance(value, str) and bool(value.strip())


def spark_sources(value):
    return isinstance(value, list) and bool(value) and all(map(spark_text, value))


def spark_nonnegative(value):
    return type(value) in (int, float) and value >= 0 and Decimal(str(value)).is_finite()


def spark_long_count(value):
    return type(value) is int and 0 <= value <= MAX_SIGNED_LONG


def verify_spark_csv(content, name, run_id, window, vertices, edges):
    vertex = name.startswith("replay/neptune/vertices-part-")
    provenance = ("policyVersion", "promptVersion", "runId", "snapshotId",
                  "sourceRecordIds", "sourceType")
    edge_fields = {"coauthorEdgeId": "String", "firstCollaborationYear": "Int",
                   "influenceWeight": "String", "jointPublicationCount": "Long",
                   "lastCollaborationYear": "Int", "matchConfidence": "String",
                   "mentionId": "String", "position": "String", "windowEndYear": "Int",
                   "windowStartYear": "Int"}
    fields = {"~id", "~label"}
    if vertex:
        fields.update(f"{key}:String(single)" for key in (*provenance, "displayName",
                                                          "identityStatus", "year", "graphRunId"))
    else:
        fields.update(("~from", "~to"))
        fields.update(f"{key}:String" for key in provenance)
        fields.update(f"{key}:{kind}" for key, kind in edge_fields.items())
    reader = csv.DictReader(StringIO(content.decode("utf-8")), strict=True)
    header = reader.fieldnames or []
    require(len(header) == len(fields) and set(header) == fields,
            f"Spark graph CSV lacks its required header: {name}")
    target = vertices if vertex else edges
    suffix = ":String(single)" if vertex else ":String"
    run_column = "graphRunId:String(single)" if vertex else "runId:String"
    for row in reader:
        require(None not in row and all(value is not None for value in row.values()),
                f"invalid Spark graph CSV row: {name}")
        identifier, label = row["~id"], row["~label"]
        sources = parse_json(row["sourceRecordIds" + suffix], "Spark graph CSV provenance")
        require(identifier and identifier not in target and row[run_column] == run_id
                and re.fullmatch(r"run:[0-9a-f]{32}", row["runId" + suffix])
                and row["sourceType" + suffix] in SPARK_SOURCE_TYPES and spark_sources(sources),
                f"invalid or duplicate Spark graph identity: {name}")
        if vertex:
            require(label in SPARK_GRAPH_NODE_KINDS
                    and identifier.startswith(SPARK_GRAPH_NODE_KINDS[label] + ":")
                    and spark_text(row["displayName:String(single)"]),
                    f"invalid Spark graph vertex: {name}")
            target[identifier] = label
        else:
            require(re.fullmatch(r"edge:[0-9a-f]{32}", identifier) and label in SPARK_GRAPH_ENDPOINTS,
                    f"invalid Spark graph edge: {name}")
            endpoints = row["~from"], row["~to"]
            if label == "COAUTHORED_WITH":
                first = row["firstCollaborationYear:Int"]
                last = row["lastCollaborationYear:Int"]
                coauthor = row["coauthorEdgeId:String"]
                count = row["jointPublicationCount:Long"]
                require(endpoints[0] < endpoints[1] and re.fullmatch(r"coauthor:[0-9a-f]{32}", coauthor)
                        and coauthor in sources and re.fullmatch(r"[1-9][0-9]{0,18}", count)
                        and spark_long_count(int(count))
                        and row["windowStartYear:Int"] == str(window[0])
                        and row["windowEndYear:Int"] == str(window[1])
                        and re.fullmatch(r"[0-9]{4}", first) and re.fullmatch(r"[0-9]{4}", last)
                        and window[0] <= int(first) <= int(last) <= window[1]
                        and re.fullmatch(r"[0-9]+(?:[.][0-9]+)?", row["influenceWeight:String"])
                        and Decimal(row["influenceWeight:String"]) > 0,
                        f"invalid Spark graph collaboration: {name}")
            elif label == "AUTHORED":
                require(row["mentionId:String"].startswith("mention:")
                        and re.fullmatch(r"[0-9]+", row["position:String"])
                        and re.fullmatch(r"[0-9]+(?:[.][0-9]+)?(?:[Ee][-+]?[0-9]+)?",
                                         row["matchConfidence:String"])
                        and Decimal(row["matchConfidence:String"]) <= 1,
                        f"invalid Spark graph authorship: {name}")
            target[identifier] = (label, endpoints)


def verify_spark_metric(row, run_id, window, vertices, degree):
    integers = ("publicationCount", "distinctCoauthorCount", "totalCoauthorOccurrences",
                "maximumCoauthorsOnOnePaper", "componentSize")
    numbers = ("averageCoauthorsPerPaper", "weightedDegree")
    fields = {"recordType", "schemaVersion", "researcherId", "maximumTeamWorkIds",
              "componentId", "communityId", "bridgeScore", "coreness",
              "windowStartYear", "windowEndYear", "provenance", *integers, *numbers}
    sources = row.get("provenance")
    work_ids = row.get("maximumTeamWorkIds")
    require(row.keys() == fields and row["recordType"] == "ResearcherMetrics"
            and type(row["schemaVersion"]) is int and row["schemaVersion"] == 1
            and all(spark_long_count(row[field]) for field in integers)
            and all(spark_nonnegative(row[field]) for field in numbers)
            and type(row["windowStartYear"]) is int and type(row["windowEndYear"]) is int
            and (row["windowStartYear"], row["windowEndYear"]) == window
            and row["publicationCount"] > 0 and row["componentSize"] > 0
            and row["distinctCoauthorCount"] == degree
            and row["totalCoauthorOccurrences"] >= max(degree, row["maximumCoauthorsOnOnePaper"])
            and spark_text(row["componentId"])
            and (row["communityId"] is None or spark_text(row["communityId"]))
            and (row["bridgeScore"] is None or spark_nonnegative(row["bridgeScore"]))
            and (row["coreness"] is None or type(row["coreness"]) is int and row["coreness"] >= 0)
            and isinstance(work_ids, list) and work_ids
            and all(isinstance(work, str) and vertices.get(work) == "Work" for work in work_ids)
            and len(work_ids) == len(set(work_ids))
            and isinstance(sources, dict)
            and sources.keys() == {"sourceType", "sourceRecordIds", "snapshotId", "runId",
                                   "policyVersion", "promptVersion"}
            and sources["sourceType"] == "SCHOLARCHAIN" and sources["runId"] == run_id
            and sources["policyVersion"] == "researcher-graph-analytics-v1"
            and sources["snapshotId"] is None and sources["promptVersion"] is None
            and spark_sources(sources["sourceRecordIds"])
            and set(work_ids).issubset(sources["sourceRecordIds"])
            and row["researcherId"] in sources["sourceRecordIds"],
            "invalid or out-of-scope Spark runtime metric")


def verify_spark_publication(read, prefix, binding):
    index_bytes = read("_publication-index.ndjson", SPARK_INDEX_MAX_BYTES)
    index_hash = hashlib.sha256(index_bytes).hexdigest()
    require(read("_SUCCESS", 72) == f"sha256:{index_hash}\n".encode(),
            "Spark publication seal does not bind the output index")
    entries = {}
    for row in spark_rows(index_bytes, "Spark publication index"):
        require(len(entries) < SPARK_INDEX_MAX_ROWS,
                f"Spark publication index exceeds {SPARK_INDEX_MAX_ROWS} objects")
        require(row.keys() == {"path", "sha256"}
                and isinstance(row["path"], str)
                and re.fullmatch(r"[A-Za-z0-9._=+-]+(?:/[A-Za-z0-9._=+-]+)*", row["path"])
                and not {".", ".."}.intersection(row["path"].split("/"))
                and row["path"] not in entries
                and isinstance(row["sha256"], str) and re.fullmatch(HEX_SHA, row["sha256"]),
                "invalid or duplicate Spark publication object")
        entries[row["path"]] = row["sha256"]

    def verified(name, limit):
        require(name in entries, f"Spark publication does not index {name}")
        content = read(name, limit)
        require(hashlib.sha256(content).hexdigest() == entries[name],
                f"Spark publication checksum mismatch for {name}")
        return content

    manifest = parse_json(verified("_run-manifest.json", 1024 * 1024).decode("utf-8"),
                          "Spark run manifest")
    counters = parse_json(verified("_counters.json", 1024 * 1024).decode("utf-8"),
                          "Spark counters")
    run_id = "run:" + prefix.split("/")[-3].removeprefix("run_id=")
    publish_root = prefix.rsplit("/", 3)[0]
    inventory = (f"s3://{binding['curatedBucket']}/pipeline-work/"
                 f"{binding['hadoopRunId']}/hadoop/j09/_input-inventory.json")
    params = {
        "publishRoot": publish_root, "j09ManifestSha256": binding["j09ManifestSha256"],
        "inputInventory": inventory, "inputInventorySha256": binding["inputInventorySha256"],
        "windowStartYear": str(binding["startYear"]),
        "windowEndYear": str(binding["endYear"]), "exportFormatVersion": "4",
        "bucket": binding["graphBucket"],
    }
    if "maxInputBytes" in binding:
        params |= {"maxInputBytes": str(binding["maxInputBytes"]),
                   "maxInputObjects": str(binding["maxInputObjects"])}
    if "maxVectorDocuments" in binding:
        # Spark records the cap it applied as a decimal string (VectorSelection.parameters).
        params["maxVectorDocuments"] = str(binding["maxVectorDocuments"])
    require(isinstance(manifest, dict) and isinstance(manifest.get("parameters"), dict)
            and manifest.get("recordType") == "RunManifest" and manifest.get("schemaVersion") == 1
            and manifest.get("runId") == run_id and manifest.get("codeVersion") == binding["revision"]
            and isinstance(manifest.get("inputSnapshotIds"), list)
            and f"snapshot:dblp:{binding['snapshotLabel']}" in manifest["inputSnapshotIds"]
            and manifest.get("inputRunIds") == [binding["hadoopJ09RunId"]]
            and all(manifest["parameters"].get(key) == value for key, value in params.items())
            and re.fullmatch(r"4[.]1[.]3(?:-amzn-[0-9]+)?",
                             str(manifest["parameters"].get("sparkVersion")))
            and re.fullmatch(r"2[.]13[.][0-9]+", str(manifest["parameters"].get("scalaVersion"))),
            "Spark manifest does not match approved input, release or output identity")
    csv_files = {name for name in entries if name.startswith("replay/neptune/")}
    metrics = [name for name in entries if re.fullmatch(r"replay/runtime-metrics/part-[^/]+", name)]
    require(csv_files and metrics and isinstance(counters, dict)
            and counters.get("integrity-violations") == 0
            and counters.get("runtime-metrics") == counters.get("researcher-metrics")
            and all(spark_long_count(value) for value in counters.values())
            and all(spark_long_count(counters.get(key)) and counters[key] > 0
                    for key in ("coauthor-edges", "runtime-metrics", "load-manifests", "nodes",
                                "edges"))
            and all(re.fullmatch(r"replay/neptune/(vertices|edges)-part-[0-9]+[.]csv", name)
                    for name in csv_files),
            "Spark publication lacks verified graph output and counters")
    remaining = binding.get("maxInputBytes", SPARK_READ_BYTES)

    def artifact(name):
        nonlocal remaining
        content = verified(name, remaining)
        remaining -= len(content)
        return content

    loads = {}
    neptune_uri = prefix + "replay/neptune/"
    for row in spark_rows(artifact("_load-manifests.ndjson"), "Spark load manifest"):
        uri, destination = row.get("artifactUri"), row.get("destination")
        require(row.get("recordType") == "LoadManifest" and row.get("schemaVersion") == 1
                and row.get("runId") == run_id and isinstance(row.get("provenance"), dict)
                and row["provenance"].get("runId") == run_id
                and isinstance(uri, str) and uri.startswith(prefix) and uri not in loads
                and destination in ("S3", "S3_VECTORS", "DYNAMODB", "NEPTUNE")
                and ((destination == "NEPTUNE") == (uri == neptune_uri))
                and isinstance(row.get("contentHash"), str)
                and re.fullmatch(IMAGE_DIGEST, row["contentHash"])
                and spark_long_count(row.get("recordCount"))
                and isinstance(row.get("sourcePointers"), list)
                and binding["hadoopJ09RunId"] in row["sourcePointers"],
                "invalid Spark load manifest identity")
        if destination != "NEPTUNE":
            digest = entries.get(uri.removeprefix(prefix))
            require(digest and row["contentHash"] == "sha256:" + digest
                    and (destination != "S3_VECTORS" or row["recordCount"] <= 1024),
                    "Spark load manifest does not match a verified publication object or row bound")
        loads[uri] = row
    require(len(loads) == counters["load-manifests"] and neptune_uri in loads,
            "Spark load manifest count or Neptune destination differs")
    neptune_index = "replay/neptune-files.ndjson"
    csv_index = {}
    for row in spark_rows(artifact(neptune_index), "Spark Neptune CSV index"):
        uri = row.get("artifactUri")
        require(row.keys() == {"artifactUri", "contentHash"}
                and isinstance(uri, str) and uri.startswith(neptune_uri)
                and (name := uri.removeprefix(prefix)) in csv_files and name not in csv_index
                and row.get("contentHash") == "sha256:" + entries[name],
                "Spark Neptune CSV index differs from the verified publication")
        csv_index[name] = row
    neptune = loads[neptune_uri]
    require(csv_index.keys() == csv_files
            and neptune["contentHash"] == "sha256:" + entries[neptune_index]
            and prefix + neptune_index in neptune["sourcePointers"]
            and neptune["recordCount"] == counters["nodes"] + counters["edges"],
            "Spark graph files or Neptune row count differ from the load manifest")

    vertices, edges = {}, {}
    window = binding["startYear"], binding["endYear"]
    for name in sorted(csv_files):
        try:
            verify_spark_csv(artifact(name), name, run_id, window, vertices, edges)
        except csv.Error:
            raise OperationError(f"invalid Spark graph CSV encoding: {name}") from None
    neighbors = {}
    pairs = set()
    for label, (left, right) in edges.values():
        left_types, right_types = SPARK_GRAPH_ENDPOINTS[label]
        require(vertices.get(left) in left_types and vertices.get(right) in right_types,
                "Spark graph endpoints do not match their declared vertex types")
        if label == "COAUTHORED_WITH":
            pairs.add((left, right))
            neighbors.setdefault(left, set()).add(right)
            neighbors.setdefault(right, set()).add(left)
    require(len(vertices) == counters["nodes"] and len(edges) == counters["edges"]
            and len(pairs) == sum(label == "COAUTHORED_WITH" for label, _ in edges.values())
            == counters["coauthor-edges"],
            "Spark graph topology or row counts differ from the sealed counters")

    researchers = set()
    require({uri for uri in loads if uri.startswith(prefix + "replay/runtime-metrics/")}
            == {prefix + name for name in metrics},
            "Spark runtime metric manifest and publication shards differ")
    for name in metrics:
        load = loads[prefix + name]
        require(load["destination"] == "S3" and load["contentHash"] == "sha256:" + entries[name],
                "Spark runtime metric shard hash differs from the load manifest")
        count = 0
        for row in spark_rows(artifact(name), "Spark runtime metric"):
            researcher = row.get("researcherId")
            require(isinstance(researcher, str) and researcher not in researchers
                    and vertices.get(researcher) == "Researcher",
                    "invalid or duplicate Spark runtime metric researcher")
            verify_spark_metric(row, run_id, window, vertices, len(neighbors.get(researcher, ())))
            researchers.add(researcher)
            count += 1
        require(count == load["recordCount"], "Spark runtime metric shard count differs")
    require(len(researchers) == counters["runtime-metrics"] and neighbors.keys() <= researchers,
            "Spark runtime metric count differs from the sealed counter")
    return {"runId": run_id, "hadoopRunId": binding["hadoopRunId"],
            "exportFormatVersion": 4,
            "publicationIndexSha256": index_hash,
            "loadManifestSha256": entries["_load-manifests.ndjson"],
            "neptuneCsvFiles": len(csv_files), "runtimeMetricShards": len(metrics),
            "coauthorEdges": counters["coauthor-edges"], "runtimeMetrics": counters["runtime-metrics"],
            "loadManifests": counters["load-manifests"],
            "runtimeVersions": {name: manifest["parameters"].get(name)
                                for name in ("sparkVersion", "scalaVersion", "javaVersion", "hadoopVersion")}}


def verify_spark_execution(target, binding, evidence, deadline):
    report = evidence["output"]
    run_id, cluster_id = report["runId"], report["clusterId"]
    release = PIPELINE_RELEASES["spark-j09"]
    root = f"s3://{binding['graphBucket']}/pipeline-work/{run_id}/spark/"
    window = f"window={binding['startYear']}-{binding['endYear']}/"
    prefix = report["evidencePrefix"]
    require(re.fullmatch(re.escape(root) + "run_id=[a-f0-9]{32}/" + re.escape(window), prefix)
            and report.get("mode") == "spark-j09" and report.get("releaseLabel") == release
            and report.get("codeVersion") == binding["revision"]
            and report.get("datasetSnapshot") == binding["snapshotLabel"]
            and report["manifestS3Uri"] == prefix + "_run-manifest.json"
            and report.get("publicationSealS3Uri") == prefix + "_SUCCESS"
            and report["logUri"] == f"s3://{binding['logBucket']}/emr/{cluster_id}/",
            "Spark workflow result differs from the approved publication scope")
    verify_pipeline_cluster(target, evidence, "Spark", release)

    def read(name, limit):
        remaining = deadline - time.monotonic()
        require(remaining > 0 and limit >= 0, "bounded Spark readback budget exhausted")
        key = urlsplit(prefix).path.removeprefix("/") + name
        scope = ("--bucket", binding["graphBucket"], "--key", key,
                 "--expected-bucket-owner", target.account)
        head = target.aws("s3api", "head-object", *scope, timeout=min(30, remaining))
        size, etag = head.get("ContentLength"), head.get("ETag")
        require(type(size) is int and 0 <= size <= limit and isinstance(etag, str)
                and re.fullmatch(r'"[a-f0-9]{32}(?:-[1-9][0-9]*)?"', etag),
                f"oversized or incomplete Spark object {name}")
        remaining = deadline - time.monotonic()
        require(remaining > 0, "bounded Spark readback budget exhausted")
        with TemporaryDirectory() as temp:
            obj = Path(temp) / "object"
            response = target.aws(
                "s3api", "get-object", *scope, "--if-match", etag,
                str(obj), timeout=min(30, remaining),
            )
            require(obj.stat().st_size == size == response.get("ContentLength"),
                    f"oversized or incomplete Spark object {name}")
            return obj.read_bytes()

    evidence["sparkReadback"] = verify_spark_publication(read, prefix, binding)


def pipeline_wait_limit(binding):
    """Longest operator wait: the signed run window plus readback, else the sample's 3900 s."""
    if binding is None:
        return 1800
    window = binding.get("executionSeconds")
    return 3900 if window is None else window + PIPELINE_READBACK_SECONDS


def pipeline(args, target, *, gate_commit=None, launch_trace_header=None):
    commit = clean_commit()
    require(re.fullmatch(RUN_ID, args.run_id), "invalid bounded run ID")
    require(args.wait_seconds is None or 60 <= args.wait_seconds <= PIPELINE_MAX_EXECUTION + PIPELINE_READBACK_SECONDS,
            "pipeline poll bound must be at least 60 seconds and within the longest run window")
    trace_pattern = r"Root=1-[a-f0-9]{8}-[a-f0-9]{24};Parent=[a-f0-9]{16};Sampled=0"
    require(launch_trace_header is None or not args.resume and isinstance(launch_trace_header, str)
            and re.fullmatch(trace_pattern, launch_trace_header), "invalid bounded launch trace header")
    trace_flags = ("--trace-header", launch_trace_header) if launch_trace_header else ()
    output = new_receipt(args.receipt)
    machine = pipeline_machine_arn(target, args.state_machine_arn)
    approval, approved_workflow = approved_run(args, target, commit, gate_commit=gate_commit)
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
    maximum_wait = pipeline_wait_limit(binding)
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
            "releaseLabel": PIPELINE_RELEASES[binding["mode"]],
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
                        "--name", args.run_id, "--input", payload, *trace_flags,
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
            if launch_trace_header is not None:
                observed = result.get("traceHeader")
                evidence["traceHeader"] = observed if isinstance(observed, str) and re.fullmatch(
                    trace_pattern, observed,
                ) else None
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
                if binding is not None and binding["mode"] == "spark-j09":
                    verify_spark_execution(target, binding, evidence, deadline)
                elif binding is not None:
                    verify_hadoop_execution(target, binding, evidence, deadline)
                else:
                    require(evidence["output"].get("mode") not in PIPELINE_RELEASES,
                            "sealed pipeline mode lacks a Terraform binding")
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


def snapshot_stage_file(source, snapshot, limit):
    require(source.is_file() and not source.is_symlink(), f"expected a regular staging file: {source}")
    digest, size = hashlib.sha256(), 0
    with source.open("rb") as content, snapshot.open("xb") as output:
        for block in iter(lambda: content.read(1024 * 1024), b""):
            size += len(block)
            require(size <= limit, f"staging file exceeds its byte limit: {source}")
            digest.update(block)
            output.write(block)
    require(size > 0, f"empty staging file: {source}")
    return {"bytes": size, "sha256": digest.hexdigest(),
            "checksumSHA256": base64.b64encode(digest.digest()).decode("ascii")}


def jar_entries(path):
    try:
        with ZipFile(path) as jar:
            return set(jar.namelist())
    except BadZipFile:
        return set()


def require_hadoop_assembly(path):
    require({"scholarchain/hadoop/graphoutput/BoundedDblpGraphPipeline.class",
             "scala/Predef.class"} <= jar_entries(path), "expected the bounded Hadoop assembly JAR")


def require_spark_assembly(path):
    require({"scholarchain/spark/SparkExportMain.class", "scala/Predef.class"} <= jar_entries(path),
            "expected the Spark assembly JAR with scholarchain.spark.SparkExportMain")


def staging_state(create):
    common = Path(git("rev-parse", "--path-format=absolute", "--git-common-dir"))
    state = common / "scholarchain-hadoop-staging"
    token = state / "checkout-id"
    if create:
        state.mkdir(mode=0o700, exist_ok=True)
        if not token.exists():
            with TemporaryDirectory(dir=state) as tmp:
                candidate = Path(tmp) / token.name
                candidate.write_text(secrets.token_hex(32), encoding="ascii")
                try:
                    os.link(candidate, token)
                except FileExistsError:
                    pass
    require(token.is_file(), "missing local Hadoop staging state for this checkout")
    checkout = token.read_text(encoding="ascii")
    require(re.fullmatch(HEX_SHA, checkout), "invalid local Hadoop staging checkout ID")
    return state, checkout


def build_staging_jars(commit, scratch):
    # A tracked-file export excludes any ignored stale class, source override or assembly.
    release = scratch / "release"
    release.mkdir()
    archive = scratch / "release.tar"
    git("archive", "--format=tar", f"--output={archive}", commit)
    command(["tar", "-xf", str(archive), "-C", str(release)])
    stage_build = ["bash", str(release / "scripts/locked-check.sh"), "hadoop/clean", "hadoop/assembly",
                   "sparkAnalytics/clean", "sparkAnalytics/assembly"]
    step(f"assemble Hadoop and Spark from reviewed revision {commit}")
    with subprocess.Popen(stage_build, cwd=release, stdin=subprocess.DEVNULL) as build:
        try:
            status = build.wait(timeout=1800)
        except (KeyboardInterrupt, subprocess.TimeoutExpired):
            build.terminate()  # The lock wrapper forwards SIGTERM to sbt.
            try:
                build.wait(timeout=20)
            except subprocess.TimeoutExpired:
                build.kill()
                build.wait()
            raise OperationError("queued Hadoop staging assembly was interrupted or timed out") from None
    require(status == 0, f"queued Hadoop staging assembly failed with exit {status}")
    return release / "target/jobs" / HADOOP_STAGE_JAR, release / "target/jobs" / SPARK_STAGE_JAR


def staging_jar_cache(state, commit, digest, name=HADOOP_STAGE_JAR):
    require(isinstance(digest, str) and re.fullmatch(HEX_SHA, digest), "invalid staged JAR digest")
    return state / "builds" / commit / digest / name


def cache_staging_jar(cache, snapshot, digest):
    cache.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    with TemporaryDirectory(dir=cache.parent) as tmp:
        candidate = Path(tmp) / cache.name
        shutil.copyfile(snapshot, candidate)
        try:
            os.link(candidate, cache)
        except FileExistsError:
            require(sha256(cache) == digest, "local Hadoop staging assembly cache is corrupt")


def staging_manifest(target, commit, checkout, jars, scratch):
    jar, spark_jar = jars
    bucket_prefix = f"scholarchain-{target.environment}-{target.account}-{REGION}-"
    artifact_prefix = f"releases/{commit}/jobs/"
    sources = (
        (ROOT / HADOOP_SOURCE, bucket_prefix + "raw", HADOOP_SOURCE_KEY, 12587, HADOOP_SOURCE),
        (jar, bucket_prefix + "artifact", artifact_prefix + jar.name, STAGE_JAR_LIMIT, None),
        *((ROOT / f"scripts/lib/{name}", bucket_prefix + "artifact", artifact_prefix + name,
           1048576, f"scripts/lib/{name}")
          for name in ("bounded_hadoop_publication.py", "phase12_ops.py")),
        (spark_jar, bucket_prefix + "artifact", artifact_prefix + spark_jar.name, STAGE_JAR_LIMIT, None),
    )
    objects, snapshots = [], []
    for object_id, (source, bucket, key, limit, tracked) in zip(HADOOP_STAGE_OBJECTS, sources):
        snapshot = scratch / source.name
        entry = {"objectId": object_id, "bucket": bucket, "key": key,
                 **snapshot_stage_file(source, snapshot, limit)}
        if tracked is not None:
            require(git("hash-object", "--no-filters", "--", str(snapshot)) ==
                    git("rev-parse", f"{commit}:{tracked}"), f"staging file differs from {commit}: {tracked}")
        if key == HADOOP_SOURCE_KEY:
            require(entry["bytes"] == 12587 and entry["sha256"] == HADOOP_SOURCE_SHA,
                    "staging requires the trusted DBLP sample")
            # A single-part SSE-S3 upload of this sample has a content MD5 ETag.
            entry["expectedETag"] = hashlib.md5(snapshot.read_bytes(), usedforsecurity=False).hexdigest()
        if object_id == "hadoopJar":
            require_hadoop_assembly(snapshot)
        elif object_id == "sparkJar":
            require_spark_assembly(snapshot)
        objects.append(entry)
        snapshots.append(snapshot)
    require(clean_commit() == commit, "reviewed Git revision changed during staging preflight")
    return {"schemaVersion": 3, "operation": HADOOP_STAGE, "commit": commit, "checkoutId": checkout,
            "environment": target.environment, "account": target.account, "region": REGION,
            "profile": target.profile, "bucketPrefix": bucket_prefix, "artifactPrefix": artifact_prefix,
            "objects": objects}, snapshots


def approved_staging(gate, manifest_path, target, commit, checkout):
    expected = {
        "APPROVED-STAGING-OPERATION": HADOOP_STAGE,
        "APPROVED-STAGING-COMMIT": commit,
        "APPROVED-STAGING-ENVIRONMENT": target.environment,
        "APPROVED-STAGING-AWS-ACCOUNT": target.account,
        "APPROVED-STAGING-AWS-PROFILE": target.profile,
    }
    fields = gate_fields(gate, *expected, "APPROVED-STAGING-MANIFEST-SHA256",
                         "APPROVED-STAGING-ATTEMPT-ID", "APPROVED-STAGING-PUT-OBJECTS",
                         "STAGING-COST-ESTIMATE-USD", "APPROVED-STAGING-LIMIT-USD",
                         "STAGING-BUDGET-REMAINING-USD")
    for name, value in expected.items():
        require(fields[name] == value, f"human gate {name} mismatch")
    estimate = usd(fields["STAGING-COST-ESTIMATE-USD"])
    limit = usd(fields["APPROVED-STAGING-LIMIT-USD"])
    balance = usd(fields["STAGING-BUDGET-REMAINING-USD"])
    require(0 < estimate <= limit <= balance,
            "approved staging estimate or limit exceeds the budget")
    attempt = fields["APPROVED-STAGING-ATTEMPT-ID"]
    require(re.fullmatch(RUN_ID, attempt), "invalid approved staging attempt ID")
    scope = fields["APPROVED-STAGING-PUT-OBJECTS"]
    objects = [] if scope == "none" else scope.split(",")
    require(objects == [name for name in HADOOP_STAGE_OBJECTS if name in objects],
            "approved staging PUT object IDs must use manifest order")
    digest = fields["APPROVED-STAGING-MANIFEST-SHA256"]
    approved = load_receipt(manifest_path, expected_sha256=digest, label="Hadoop staging manifest")
    require(approved.get("checkoutId") == checkout, "human gate staging checkout mismatch")
    return {"manifestSha256": digest, "gate": gate, "estimatedCostUsd": str(estimate),
            "approvedLimitUsd": str(limit), "budgetRemainingUsd": str(balance),
            "attemptId": attempt, "approvedPutObjects": objects}, approved


def claim_staging_attempt(marker, approval, consumed):
    try:
        with marker.open("x", encoding="utf-8") as claimed:
            claimed.write(receipt_text(approval))
            claimed.flush()
            os.fsync(claimed.fileno())
    except FileExistsError:
        raise OperationError(consumed) from None
    parent = os.open(marker.parent, os.O_RDONLY)
    try:
        os.fsync(parent)
    finally:
        os.close(parent)


@contextmanager
def staging_activity(path, target):
    # Open the same inode across linked worktrees. Close it instead of unlocking
    # explicitly so a running AWS CLI child keeps the lock if its parent exits.
    with path.open("a", encoding="utf-8") as lease:
        try:
            fcntl.flock(lease, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise OperationError("staging attempt is still running; wait for it to exit") from None
        previous = target._aws_pass_fds
        target._aws_pass_fds = (*previous, lease.fileno())
        try:
            yield
        finally:
            target._aws_pass_fds = previous


def staging_object_args(target, entry):
    return ("--bucket", entry["bucket"], "--key", entry["key"],
            "--expected-bucket-owner", target.account)


def staging_head(target, entry, *, allow_missing=False):
    try:
        response = target.aws("s3api", "head-object", *staging_object_args(target, entry),
                              "--checksum-mode", "ENABLED")
    except AwsCommandError as error:
        if allow_missing and error.code in {"404", "NotFound", "NoSuchKey"}:
            return None
        raise
    etag = re.fullmatch(r'"([a-f0-9]{32})"', response.get("ETag", ""))
    require(etag is not None and etag[1] == entry.get("expectedETag", etag[1]) and
            response.get("ChecksumType") == "FULL_OBJECT" and
            response.get("ChecksumSHA256") == entry["checksumSHA256"] and
            response.get("ContentLength") == entry["bytes"], f"staging readback mismatch: {entry['key']}")
    return etag[1]


def upload_staging_object(target, entry, snapshot):
    try:
        target.aws("s3api", "put-object", *staging_object_args(target, entry), "--body", str(snapshot),
                   "--if-none-match", "*", "--checksum-algorithm", "SHA256",
                   "--checksum-sha256", entry["checksumSHA256"], "--server-side-encryption", "AES256",
                   timeout=180)  # the two 11 MB assemblies need more than the 30 s default on a home uplink
    except AwsCommandError as error:
        if error.code not in {"412", "PreconditionFailed", "409", "ConditionalRequestConflict"}:
            raise
        return "EXISTING", staging_head(target, entry)
    return "CREATED", staging_head(target, entry)


def stage_hadoop(args, target):
    commit = clean_commit()
    if args.dry_run:
        require(args.human_gate is None and args.receipt is None, "dry run accepts only a new manifest path")
        output = new_receipt(args.manifest)
    else:
        require(args.human_gate is not None and args.receipt is not None,
                "staging requires --human-gate and a new --receipt")
        output = new_receipt(args.receipt)
    state, checkout = staging_state(args.dry_run)
    with TemporaryDirectory(prefix="scholarchain-hadoop-stage-") as scratch:
        scratch = Path(scratch)
        if args.dry_run:
            jars = build_staging_jars(commit, scratch)
            manifest, snapshots = staging_manifest(target, commit, checkout, jars, scratch)
            for index, name in ((1, HADOOP_STAGE_JAR), (4, SPARK_STAGE_JAR)):
                digest = manifest["objects"][index]["sha256"]
                cache_staging_jar(staging_jar_cache(state, commit, digest, name), snapshots[index], digest)
            write_receipt(output, manifest)
            step(f"staging manifest SHA-256 {sha256(output)}")
            return
        approval, approved = approved_staging(args.human_gate, args.manifest, target, commit, checkout)
        attempt_id = approval["attemptId"]
        upload_claim = state / f"attempt-{attempt_id}.json"
        resume_claim = state / f"resume-{attempt_id}.json"
        puts_allowed = approval["approvedPutObjects"]
        if args.resume:
            marker = resume_claim
            consumed = "staging resume approval already consumed; obtain fresh approval"
            if puts_allowed:
                started = load_receipt(upload_claim, label="staging upload claim")
                require(started == approval, "staging resume does not match the started upload approval")
        else:
            require(puts_allowed, "read-only staging approval permits only --resume")
            marker = upload_claim
            consumed = "staging upload approval already consumed; use --resume"
        require(not marker.exists(), consumed)
        objects = approved.get("objects")
        require(isinstance(objects, list) and len(objects) == len(HADOOP_STAGE_OBJECTS),
                "approved staging manifest does not list the five release objects")
        jars = (staging_jar_cache(state, commit, objects[1].get("sha256")),
                staging_jar_cache(state, commit, objects[4].get("sha256"), SPARK_STAGE_JAR))
        manifest, snapshots = staging_manifest(target, commit, checkout, jars, scratch)
        require(hashlib.sha256(receipt_text(manifest).encode("utf-8")).hexdigest() ==
                approval["manifestSha256"], "local staging inputs differ from the approved manifest")
        entries = manifest["objects"]
        evidence = {**manifest, **approval, "status": "INCOMPLETE", "objects": [],
                    "mode": "RESUME" if args.resume else "UPLOAD", "putAttempts": 0}
        target.env.update(AWS_IGNORE_CONFIGURED_ENDPOINT_URLS="true", AWS_CLI_AUTO_PROMPT="off")
        activity = state / f"active-{attempt_id}.lock"
        with staging_activity(activity, target), output.open("x", encoding="utf-8") as receipt:
            try:
                claim_staging_attempt(marker, approval, consumed)
                target.identify()
                for bucket in dict.fromkeys(entry["bucket"] for entry in entries):
                    head = target.aws("s3api", "head-bucket", "--bucket", bucket,
                                      "--expected-bucket-owner", target.account)
                    require(head.get("BucketRegion") == REGION, f"unexpected bucket region for {bucket}")
                prior = [staging_head(target, entry, allow_missing=True) for entry in entries]
                missing = [entry["objectId"] for entry, etag in zip(entries, prior) if etag is None]
                if not args.resume:
                    require(set(missing) <= set(puts_allowed),
                            "missing staging objects exceed the approved PUT scope")
                step("reconcile Hadoop staging read-only" if args.resume else "stage approved Hadoop inputs")
                for entry, snapshot, etag in zip(entries, snapshots, prior):
                    disposition = "EXISTING"
                    if etag is None and not args.resume:
                        evidence["pendingObject"] = {"bucket": entry["bucket"], "key": entry["key"]}
                        evidence["putAttempts"] += 1
                        disposition, etag = upload_staging_object(target, entry, snapshot)
                        del evidence["pendingObject"]
                    if etag is None:
                        evidence["objects"].append({**entry, "disposition": "MISSING"})
                        continue
                    evidence["objects"].append({**entry, "eTag": etag, "disposition": disposition})
                    if entry["key"] == HADOOP_SOURCE_KEY:
                        evidence["sourceETag"] = etag
                require(not args.resume or not missing,
                        "staging incomplete; missing PUTs require fresh approval")
                evidence["status"] = "VERIFIED"
            finally:
                receipt.write(receipt_text(evidence))
                step(f"evidence {output}")


def parser(action):
    descriptions = {
        "plan": "Save a visible Terraform plan and immutable review receipt.",
        "deploy": "Apply the approved saved plan and verify the landed release.",
        "smoke": "Check liveness and readiness at the approved origin.",
        "query-smoke": "After the verified Neptune load, run the evidence query smoke at the applied origin.",
        "pipeline": "Submit one run to the approved bounded Step Functions workflow.",
        "stage": "Preview or stage the five pinned release objects (DBLP sample, Hadoop JAR, two "
                 "workflow scripts, Spark JAR) for one reviewed release.",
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
    if action in {"deploy", "smoke", "pipeline", "query-smoke"}:
        result.add_argument("--human-gate", required=True, help="phase human-gate.md path on local main")
    if action == "deploy":
        operations = result.add_mutually_exclusive_group()
        operations.add_argument("--rollback", action="store_true", help=argparse.SUPPRESS)
        operations.add_argument("--nat-off", action="store_true",
                                help="apply an approved NAT-only plan after workflow drain")
        result.add_argument("--drain-receipt", type=Path,
                            help="signed terminal one-run receipt for NAT-off")
    if action in {"deploy", "pipeline", "query-smoke"}:
        result.add_argument("--receipt", type=Path, required=True)
    if action in {"deploy", "smoke"}:
        result.add_argument("--base-url", required=action == "smoke",
                            help="optional for deploy: must equal the applied load balancer origin")
    if action == "deploy":
        result.add_argument("--question", help="rollback only; a release runs the query smoke after the load")
    if action == "query-smoke":
        result.prog = "bash scripts/smoke-test.sh --query"
        result.add_argument("--deployment-receipt", type=Path, required=True,
                            help="READY receipt of the signed release deploy")
        result.add_argument("--loader-evidence", type=Path, required=True,
                            help="launcher receipt ending in the verified load")
        result.add_argument("--question", required=True)
    if action == "pipeline":
        result.epilog = "Use bash scripts/run-bounded-pipeline.sh --stage --help to prepare Hadoop inputs."
        result.add_argument("--state-machine-arn", required=True)
        result.add_argument("--run-id", required=True)
        result.add_argument("--plan", type=Path, required=True)
        result.add_argument("--deployment-receipt", type=Path, required=True)
        result.add_argument("--resume", action="store_true", help="read an existing run without starting it")
        result.add_argument("--wait-seconds", type=int,
                            help="poll and verify budget in seconds (legacy 1800, sample 3900, signed window plus 480)")
    if action == "stage":
        result.prog = "bash scripts/run-bounded-pipeline.sh --stage"
        mode = result.add_mutually_exclusive_group(required=True)
        mode.add_argument("--dry-run", action="store_true",
                          help="assemble from reviewed Git revision and write a local manifest")
        mode.add_argument("--upload", action="store_true", help="stage the approved manifest once")
        mode.add_argument("--resume", action="store_true", help="reconcile the approved objects without uploads")
        result.add_argument("--manifest", type=Path, required=True, help="new for dry run, approved for upload")
        result.add_argument("--human-gate", help="phase human-gate.md on local main for upload or resume")
        result.add_argument("--receipt", type=Path, help="new receipt path for upload or resume")
    return result


def main(action, argv):
    try:
        args = parser(action).parse_args(argv)
        if action == "smoke":
            step("smoke passed " + json.dumps(smoke(args), sort_keys=True))
        elif action == "query-smoke":
            query_smoke(args, Target(args))
            step("query smoke passed")
        else:
            operations = {"plan": plan, "deploy": deploy, "pipeline": pipeline, "stage": stage_hadoop}
            operations[action](args, Target(args))
    except (OperationError, OSError, KeyError, TypeError, ValueError) as error:
        reason = str(error) if isinstance(error, OperationError) else "invalid response or artifact"
        print(f"==> {action} failed: {reason}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1], sys.argv[2:]))
