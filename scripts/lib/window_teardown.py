"""Archive and retire one previously approved terminating course window."""

import argparse
import base64
from dataclasses import asdict, dataclass, replace
from datetime import datetime, timedelta, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
from tempfile import TemporaryDirectory
import time
from urllib.parse import unquote

if __package__:
    from . import retirement_core as core, retirement_io as readback, phase12_ops as ops
    from . import release_tools
else:
    import retirement_core as core
    import retirement_io as readback
    import phase12_ops as ops
    import release_tools


ACTION = "elasticmapreduce:RunJobFlow"
TERMINAL_CLUSTERS = {"TERMINATED", "TERMINATED_WITH_ERRORS"}
ACTIVE_CLUSTERS = {"STARTING", "BOOTSTRAPPING", "RUNNING", "WAITING", "TERMINATING"}
OUTCOMES = ("succeeded", "failed", "not-started")
ABSENCE_INTERVAL_SECONDS = 10
ATTEMPT = "_retirement-attempt.json"
GRAPH = f"{core.COURSE_NAME}-graph"
WORKFLOW = f"{core.COURSE_NAME}-bounded-pipeline"
VERSION_POINTER = f"/{core.COURSE_NAME}/pipeline/window-version"
POINTER_ADDRESS = "aws_ssm_parameter.pipeline_window_version[0]"
NAT = "aws_nat_gateway.private_egress[0]"
EIP = "aws_eip.nat[0]"
NEPTUNE = "aws_neptune_cluster.graph[0]"
WRITER = "aws_neptune_cluster_instance.graph[0]"
REQUIRED_DELETIONS = {NAT, EIP, NEPTUNE, WRITER}
ROUTE = re.compile(r'aws_route\.app_egress\["us-east-2[a-z]"\]')
ECS = re.compile(rf"aws_ecs_service\.runtime{core.RUNTIME_ROLES}")
SCALING = re.compile(rf"aws_appautoscaling_target\.runtime{core.RUNTIME_ROLES}")
SCHEDULE = re.compile(rf"aws_appautoscaling_scheduled_action\.runtime_stop{core.RUNTIME_ROLES}")
ADDITIONAL_DELETIONS = re.compile(rf"{ROUTE.pattern}|{SCHEDULE.pattern}|"
                                  r'aws_vpc_security_group_egress_rule\.private_https\["[a-z0-9_-]+"\]')
DASHBOARD_NAMES = frozenset((core.COURSE_NAME, f"{core.COURSE_NAME}-pipeline", f"{core.COURSE_NAME}-elasticity"))
LOADER_FAMILY = f"{core.COURSE_NAME}-neptune-loader"
LOADER_CLUSTER = f"{core.COURSE_NAME}-runtime"
LOADER_CONTAINER = "neptune-loader"
LOADER_SUCCESS = "LOAD_COMPLETED"
LOADER_RUNNING = frozenset({"LOAD_NOT_STARTED", "LOAD_IN_QUEUE", "LOAD_IN_PROGRESS"})
LOADER_FAILURES = frozenset({
    "LOAD_FAILED", "LOAD_CANCELLED_BY_USER", "LOAD_CANCELLED_DUE_TO_ERRORS", "LOAD_UNEXPECTED_ERROR",
    "LOAD_COMMITTED_W_WRITE_CONFLICTS", "LOAD_DATA_DEADLOCK", "LOAD_S3_READ_ERROR", "LOAD_S3_ACCESS_DENIED_ERROR",
    "LOAD_FAILED_INVALID_REQUEST", "LOAD_DATA_FAILED_DUE_TO_FEED_MODIFIED_OR_DELETED",
    "LOAD_FAILED_BECAUSE_DEPENDENCY_NOT_SATISFIED",
})
# The exit code and document keys of NeptuneLoadCommand; the loader document is stored verbatim in the receipt.
_LOADER_EXIT = {"verified": 0, "pending": 3, "rejected": 4, "held-in-progress": 4, "held-conflict": 4,
                "held-unknown": 4, "failed": 1, "timed-out": 1, "interrupted": 1, "invalid-config": 1}
_DESCRIBED = frozenset({"runId", "exportUri", "clusterResourceId", "publicationIndexHash", "loadManifestsHash"})
_LOADED = _DESCRIBED | {"loadId", "loadStatus"}
_LOADER_SHAPES = {
    "verified": (_LOADED | {"sourceUri", "approvedRows", "counters"},),
    "pending": (_LOADED,), "rejected": (_LOADED, _LOADED | {"counters"}),
    "held-in-progress": (_DESCRIBED,), "held-conflict": (_DESCRIBED,), "held-unknown": (_DESCRIBED,),
    "failed": (frozenset(),), "timed-out": (frozenset(),), "interrupted": (frozenset(),),
    "invalid-config": (frozenset(),),
}
_COUNTERS = frozenset({"totalRecords", "totalDuplicates", "parsingErrors", "datatypeMismatchErrors", "insertErrors"})
# A stopped task that never reached RUNNING never started its container.
_NEVER_RAN_CODES = frozenset({"TaskFailedToStart"})
_NEVER_RAN_REASONS = ("ResourceInitializationError", "CannotPullContainerError", "CannotCreateContainerError",
                      "CannotStartContainerError")
_TASK_KEYS = frozenset({"lastStatus", "stopCode", "stoppedReason", "startedAt", "stoppedAt", "exitCode"})
_LOADER_KEYS = frozenset({"account", "commit", "environment", "region", "runId", "sample", "taskDefinitionArn",
                          "clusterArn", "neptuneClusterResourceId", "attempts"})
_ATTEMPT_KEYS = frozenset({"launch", "task", "loader"})
_ATTEMPT_NUMBER = r"[1-9][0-9]{0,3}"
_STAMP = r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z"
_LOAD_ID = r"[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}"


class WindowHeld(ops.OperationError):
    """Deletion is held: the reason and any receipt digests to keep travel with the error."""

    def __init__(self, message, details=None):
        super().__init__(message)
        self.details = dict(details or {})


@dataclass(frozen=True)
class WindowPlan:
    deletions: tuple[core.ResourceIdentity, ...]
    updates: tuple[core.ResourceIdentity, ...]
    dashboard_names: frozenset[str]
    runtime_roles: frozenset[str]
    neptune_resource_id: str | None = None


def _plan_settings(document, approval):
    ops.require(document.get("format_version") == core.PLAN_FORMAT_VERSION
                and document.get("applyable") is True and document.get("complete") is True
                and document.get("errored") is False
                and not any(document.get(key) for key in ("resource_drift", "deferred_changes",
                                                            "action_invocations", "deferred_action_invocations")),
                "expected a complete applicable window plan without drift or deferred work")
    variables = {key: record["value"] for key, record in document["variables"].items()}
    required = {"aws_account_id": approval.target.account, "region": approval.target.region,
                "environment": approval.target.environment, "ephemeral": True,
                "course_window_retirement_enabled": True, "course_window_neptune_deletion_waiver": True,
                "course_cleanup_enabled": False, "course_retire_nat": True, "course_retire_neptune": True,
                "pipeline_accepts_new_runs": True,
                "course_window_admission": {"run_id": approval.run_id, "launch_by": approval.launch_by}}
    ops.require(all(variables.get(key) == value and type(variables.get(key)) is type(value)
                    for key, value in required.items()),
                "window plan does not retain the exact course target and approved launch waiver")
    bounded = variables.get("bounded_pipeline")
    ops.require(isinstance(bounded, dict) and ops.PIPELINE_RELEASES.get(bounded.get("mode")) == approval.release
                and bounded.get("revision") == approval.target.commit, "window pipeline binding differs")
    desired = variables.get("runtime_desired_counts")
    ops.require(isinstance(desired, dict) and all(type(value) is int and value == 0 for value in desired.values()),
                "window must scale all ECS services to zero")


def _window_deletion(row, approval):
    address, change = row["address"], row["change"]
    ops.require((address in REQUIRED_DELETIONS or ADDITIONAL_DELETIONS.fullmatch(address))
                and change.get("after") is None and isinstance(change.get("before"), dict),
                f"window cannot delete {address}")
    before = change["before"]
    identity = core.managed_identity(address, before)
    if address == NEPTUNE:
        suffix = hashlib.sha256(approval.run_id.encode()).hexdigest()[:12]
        ops.require(identity.physical_id == GRAPH and before.get("deletion_protection") is False
                    and before.get("storage_encrypted") is True and before.get("skip_final_snapshot") is False
                    and type(before.get("backup_retention_period")) is int and before["backup_retention_period"] >= 1
                    and before.get("final_snapshot_identifier") == f"{GRAPH}-final-{suffix}",
                    "window Neptune deletion requires its signed waiver, backup and exact encrypted snapshot")
    else:
        try:
            core.validate_deletion_identity(identity)
        except core.RetirementError as error:
            raise ops.OperationError(str(error)) from None
    return identity


def _runtime_fields(address, values, account):
    service = ECS.fullmatch(address)
    role = (service or SCALING.fullmatch(address))[1]
    cluster = f"{core.COURSE_NAME}-runtime"
    physical_id = (f"arn:aws:ecs:{ops.REGION}:{account}:service/{cluster}/{role}" if service
                   else f"service/{cluster}/{role}")
    fields = {"desired_count"} if service else {"min_capacity", "max_capacity"}
    ops.require(values.get("id") == physical_id and
                all(type(values.get(field)) is int and values[field] == 0 for field in fields),
                f"window must preserve {address} and set its capacity to zero")
    return role, fields


def inspect_plan(document, approval):
    """Accept only direct billable resource departures and exact ECS scale-downs."""
    _plan_settings(document, approval)
    rows = document.get("resource_changes")
    ops.require(isinstance(rows, list), "saved plan lacks managed changes")
    seen, deletions, updates, before, dashboards = set(), [], [], {}, set()
    services, targets = set(), set()
    for item in rows:
        address, change = item["address"], item["change"]
        actions = change["actions"]
        ops.require(isinstance(address, str) and address not in seen and "previous_address" not in item
                    and "deposed" not in item and not change.get("importing") and not change.get("replace_paths"),
                    "window plan contains duplicate, moved, deposed, imported or replacement work")
        seen.add(address)
        if item.get("mode") == "data" and actions in (["no-op"], ["read"]):
            continue
        # The EMR intent record (builtin provider) may only stay as it is: the no-op check below.
        ops.require(item.get("mode") == "managed" and item.get("provider_name") == core.resource_provider(address)
                    and item.get("type") == address.split(".", 1)[0], "unknown window resource identity")
        before[address] = change.get("before")
        if actions == ["delete"]:
            deletions.append(_window_deletion(item, approval))
            continue
        if ECS.fullmatch(address) or SCALING.fullmatch(address):
            left, right = before[address], change.get("after")
            ops.require(isinstance(left, dict) and isinstance(right, dict) and not any(
                change.get("after_unknown", {}).values()), "window runtime after-state must be fully known")
            role, allowed = _runtime_fields(address, right, approval.target.account)
            (services if ECS.fullmatch(address) else targets).add(role)
            if actions == ["update"]:
                ops.require(all(left.get(key) == right.get(key) for key in (left.keys() | right.keys()) - allowed),
                            f"window runtime change is not a pure scale-down: {address}")
                updates.append(core.managed_identity(address, left))
                continue
        ops.require(actions == ["no-op"], f"window has an unsupported change at {address}")
        if address == POINTER_ADDRESS:
            _check_planned_pointer(before[address], change.get("after"), approval)
        if address.startswith("aws_cloudwatch_dashboard."):
            dashboards.add(core.managed_identity(address, before[address]).physical_id)
        ops.require(not ROUTE.fullmatch(address) and not SCHEDULE.fullmatch(address),
                    f"window leaves an active egress route or scale schedule: {address}")

    removed = {entry.address for entry in deletions}
    routes = {address for address in removed if ROUTE.fullmatch(address)}
    ops.require(POINTER_ADDRESS in before and REQUIRED_DELETIONS <= removed
                and routes and services == targets and dashboards == DASHBOARD_NAMES,
                "window must remove NAT, EIP, app routes and Neptune, scale ECS and retain the three dashboards")
    for address in routes:
        route = before[address]
        ops.require(route.get("nat_gateway_id") == before[NAT]["id"]
                    and route.get("destination_cidr_block") == "0.0.0.0/0",
                    "window route does not point to the retired course NAT")
    ops.require(before[NAT].get("allocation_id") == before[EIP]["id"]
                and before[WRITER].get("cluster_identifier") == before[NEPTUNE]["id"],
                "window NAT EIP or Neptune writer does not belong to its approved resource")
    return WindowPlan(tuple(sorted(deletions)), tuple(sorted(updates)), frozenset(dashboards), frozenset(services),
                      before[NEPTUNE].get("cluster_resource_id"))


def _check_planned_pointer(before, after, approval):
    machine = f"arn:aws:states:{ops.REGION}:{approval.target.account}:stateMachine:{WORKFLOW}"
    pattern = f"^{machine}:[1-9][0-9]*$"
    ops.require(isinstance(before, dict) and before == after and before.get("id") == VERSION_POINTER
                and before.get("name") == VERSION_POINTER and before.get("allowed_pattern") == pattern
                and before.get("type") == "String" and before.get("tier") == "Standard"
                and release_tools.matches(pattern, before.get("insecure_value"))
                and (approval.version is None or before["insecure_value"] == approval.version),
                "window plan must retain the exact published numeric version pointer")


def _execution_arn(approval):
    return approval.machine.replace(":stateMachine:", ":execution:") + ":" + approval.run_id


def _now():
    return datetime.now(timezone.utc)


def _lease_expired(approval, now, *, enforce_apply_age=True):
    end = datetime.fromisoformat(ops.emr_end_time(approval.launch_by, "approved launch cutoff"))
    instant = now()
    ops.require(end + timedelta(seconds=30) <= instant
                and (not enforce_apply_age or instant <= end + timedelta(hours=24)),
                "retirement requires a recently expired approved launch cutoff")
    return instant.isoformat(timespec="seconds").replace("+00:00", "Z")


def _verify_admission(target, approval, instant, *, verify_pointer=True):
    base, version = approval.machine, approval.version
    ops.require(ops.pipeline_machine_arn(target, target.output("pipeline_state_machine_arn")) == base,
                "approved workflow does not match the deployed course workflow")
    versioned, proof = ops.workflow_definition(target, version, base)
    _, active = ops.workflow_definition(target, base, base)
    ops.require(proof["definitionSha256"] == active["definitionSha256"] == approval.definition_sha256,
                "live and immutable workflow definitions differ from the approved launch fence")
    guard = versioned["States"].get("ValidateRequest", {})
    choices = guard.get("Choices")
    expected = (
        "{% $type($states.input) = 'object' and $count($keys($states.input)) = 1 "
        "and $type($states.input.runId) = 'string' "
        "and $contains($string($states.input.runId), /^[a-z0-9][a-z0-9-]{0,47}$/) "
        f"and $states.input.runId = '{approval.run_id}' "
        f"and $states.context.Execution.Name = '{approval.run_id}' "
        f"and $toMillis($states.context.Execution.StartTime) < $toMillis('{approval.launch_by}') %}}"
    )
    ops.require(versioned.get("StartAt") == "ValidateRequest" and guard.get("Type") == "Choice"
                and choices == [{"Condition": expected, "Next": "DescribeWindowExecution"}]
                and guard.get("Default") == "InvalidRequest"
                and versioned["States"].get("InvalidRequest", {}).get("Type") == "Fail",
                "approved workflow does not fence the exact run name and launch time")
    _verify_version_guard(approval, versioned["States"])
    name = base.rsplit(":", 1)[-1]
    response = target.aws("iam", "get-role-policy", "--role-name", name,
                          "--policy-name", "run-and-terminate-course-emr")
    policy = response.get("PolicyDocument")
    if isinstance(policy, str):
        policy = ops.parse_json(unquote(policy), "effective launch policy")
    denial = {"Sid": "DenyExpiredWindowClusterStarts", "Effect": "Deny", "Action": ACTION,
              "Resource": "*", "Condition": {"DateGreaterThanEquals": {"aws:CurrentTime": approval.launch_by}}}
    run_denial = {"Sid": "DenyUnapprovedWindowClusterStarts", "Effect": "Deny", "Action": ACTION, "Resource": "*",
                  "Condition": {"StringNotEquals": {"aws:RequestTag/ScholarChainRun": approval.run_id}}}
    ops.require(isinstance(policy, dict) and isinstance(policy.get("Statement"), list)
                and denial in policy["Statement"] and run_denial in policy["Statement"],
                "live EMR role lacks the approved deadline and run tag denials")
    context = json.dumps([{"ContextKeyName": "aws:CurrentTime", "ContextKeyType": "date",
                           "ContextKeyValues": [instant]}], separators=(",", ":"))
    response = target.aws("iam", "simulate-principal-policy", "--policy-source-arn", proof["roleArn"],
                          "--action-names", ACTION, "--context-entries", context, "--no-paginate")
    results = response.get("EvaluationResults")
    ops.require(response.get("IsTruncated") is False and isinstance(results, list) and len(results) == 1
                and results[0].get("EvalActionName") == ACTION and results[0].get("EvalResourceName") == "*"
                and results[0].get("EvalDecision") == "explicitDeny",
                "EMR launch denial has not been verified")
    if verify_pointer:
        _verify_live_pointer(target, approval)
    return proof["definitionSha256"]


def _verify_version_guard(approval, states):
    describe = states.get("DescribeWindowExecution", {})
    read = states.get("ReadWindowVersion", {})
    verify = states.get("VerifyWindowVersion", {})
    catch = [{"ErrorEquals": ["States.ALL"], "Next": "WindowAdmissionUnavailable"}]
    retry = [{"ErrorEquals": ["Sfn.ExecutionDoesNotExistException"], "IntervalSeconds": 1,
              "MaxAttempts": 2, "BackoffRate": 2}]
    condition = (
        "{% $windowExecution.ExecutionArn = $states.context.Execution.Id "
        "and $windowExecution.Name = $states.context.Execution.Name "
        f"and $windowExecution.StateMachineArn = '{approval.machine}' and $windowExecution.Status = 'RUNNING' "
        "and ($not($exists($windowExecution.StateMachineAliasArn)) "
        "or $type($windowExecution.StateMachineAliasArn) = 'null') "
        "and ($type($windowExecution.StateMachineVersionArn) = 'string' ? "
        f"$contains($windowExecution.StateMachineVersionArn, /^{approval.machine}:[1-9][0-9]*$/) : false) "
        "and $windowExecution.StateMachineVersionArn = $approvedWindowVersion %}"
    )
    ops.require(describe.get("Type") == "Task"
                and describe.get("Resource") == "arn:aws:states:::aws-sdk:sfn:describeExecution"
                and describe.get("Arguments") == {"ExecutionArn": "{% $states.context.Execution.Id %}",
                                                   "IncludedData": "METADATA_ONLY"}
                and describe.get("Next") == "ReadWindowVersion" and describe.get("Catch") == catch
                and describe.get("TimeoutSeconds") == 15 and describe.get("Retry") == retry
                and describe.get("Assign") == {"windowExecution": "{% $states.result %}"}
                and describe.get("Output") == "{% $states.input %}",
                "approved workflow lacks the exact execution identity guard")
    ops.require(read.get("Type") == "Task" and read.get("Resource") == "arn:aws:states:::aws-sdk:ssm:getParameter"
                and read.get("Arguments") == {"Name": VERSION_POINTER, "WithDecryption": False}
                and read.get("Next") == "VerifyWindowVersion" and read.get("Catch") == catch
                and read.get("TimeoutSeconds") == 15 and read.get("Output") == "{% $states.input %}"
                and read.get("Assign") == {"approvedWindowVersion": (
                    "{% $exists($states.result.Parameter.Value) ? $states.result.Parameter.Value : '' %}"
                )},
                "approved workflow lacks the exact window version lookup")
    ops.require(verify.get("Type") == "Choice" and verify.get("Default") == "UnapprovedWindowVersion"
                and verify.get("Choices") == [{"Condition": condition, "Next": "UseRequest"}]
                and states.get("WindowAdmissionUnavailable") == {"Type": "Fail", "Error": "WindowAdmissionUnavailable"}
                and states.get("UnapprovedWindowVersion") == {"Type": "Fail", "Error": "UnapprovedWindowVersion"},
                "approved workflow does not discard unapproved execution qualifiers")


def _verify_live_pointer(target, approval):
    """A wrong or unreadable pointer can still be repaired, so the watcher retries it until its deadline."""
    try:
        response = target.aws("ssm", "get-parameter", "--name", VERSION_POINTER, "--no-with-decryption")
    except ops.AwsCommandError:
        raise ops.NatDrainError("DRAIN_RETRY", "live window pointer is unavailable") from None
    parameter = response.get("Parameter", {})
    arn = f"arn:aws:ssm:{ops.REGION}:{approval.target.account}:parameter{VERSION_POINTER}"
    if not (parameter.get("Name") == VERSION_POINTER and parameter.get("ARN") == arn
            and parameter.get("Type") == "String" and parameter.get("Value") == approval.version):
        raise ops.NatDrainError("DRAIN_RETRY", "live window pointer differs from the signed numeric workflow version")


def _cluster_inventory(target, approval):
    base = approval.machine
    executions = target.aws("stepfunctions", "list-executions", "--state-machine-arn", base,
                            "--status-filter", "RUNNING", "--no-paginate")
    ops.require(isinstance(executions.get("executions"), list) and not executions.get("nextToken"),
                "course workflow execution inventory is incomplete")
    if executions["executions"]:
        raise ops.NatDrainError("DRAIN_RETRY", "course workflow still has an active execution")
    workflow = base.rsplit(":", 1)[-1]
    expected = f"{workflow}-{approval.run_id}"
    states = ACTIVE_CLUSTERS | TERMINAL_CLUSTERS
    response = target.aws("emr", "list-clusters", "--cluster-states", *sorted(states),
                          "--max-items", "512")
    rows = response.get("Clusters")
    ops.require(isinstance(rows, list) and not response.get("Marker") and not response.get("NextToken")
                and all(isinstance(row, dict) and isinstance(row.get("Name"), str)
                        and re.fullmatch(r"j-[A-Za-z0-9]{1,64}", row.get("Id") or "")
                        and row.get("Status", {}).get("State") in states for row in rows),
                "EMR cluster inventory is incomplete")
    if any(row["Name"].startswith(workflow + "-") and row["Status"]["State"] in ACTIVE_CLUSTERS for row in rows):
        raise ops.NatDrainError("DRAIN_RETRY", "a course workflow cluster is still active")
    return [row["Id"] for row in rows if row["Name"] == expected]


def _describe_run(target, approval, payload):
    try:
        return ops.describe_window_execution(target, _execution_arn(approval), approval.machine,
                                             approval.run_id, payload)
    except ops.AwsCommandError as error:
        if error.code != "ExecutionDoesNotExist":
            raise
        return None


def _repeat_terminal_absence(target, approval, execution, payload, clusters, now, sleep):
    ops.require(not clusters, "rejected or unavailable admission has a matching EMR cluster")
    sleep(ABSENCE_INTERVAL_SECONDS)
    _verify_admission(target, approval, _lease_expired(approval, now), verify_pointer=False)
    observed = _describe_run(target, approval, payload)
    identity_fields = ("executionArn", "stateMachineVersionArn", "stateMachineAliasArn", "status", "redriveCount",
                       "startDate", "stopDate")
    ops.require(observed is not None and all(observed.get(field) == execution.get(field) for field in identity_fields)
                and not _cluster_inventory(target, approval),
                "rejected run or matching cluster inventory changed during verification")
    _verify_live_pointer(target, approval)
    return 2


def observe_window(target, approval, outcome, *, now=_now, sleep=time.sleep):
    """Reconcile a terminal execution or prove twice that no fenced launch existed."""
    ops.require(outcome in OUTCOMES, "unknown archive outcome")
    cutoff = _verify_admission(target, approval, _lease_expired(approval, now), verify_pointer=False)
    payload = json.dumps({"runId": approval.run_id}, separators=(",", ":"))
    execution = _describe_run(target, approval, payload)
    clusters = _cluster_inventory(target, approval)
    if outcome == "not-started":
        ops.require(execution is None and not clusters, "a launch or cluster already exists for the run")
        _verify_live_pointer(target, approval)
        sleep(ABSENCE_INTERVAL_SECONDS)
        ops.require(_verify_admission(target, approval, _lease_expired(approval, now)) == cutoff,
                    "launch fence changed during absence verification")
        ops.require(_describe_run(target, approval, payload) is None
                    and not _cluster_inventory(target, approval), "a launch or cluster appeared for the run")
        return {"runId": approval.run_id, "executionArn": _execution_arn(approval),
                "stateMachineVersionArn": approval.version, "awsStatus": "NEVER_STARTED",
                "absenceObservations": 2, "launchBy": approval.launch_by}

    status = execution.get("status") if execution else None
    allowed = {"SUCCEEDED"} if outcome == "succeeded" else {"FAILED", "ABORTED", "TIMED_OUT"}
    ops.require(status in allowed and not execution.get("redriveCount", 0),
                "execution is missing or does not have the archived terminal outcome")
    started_at = ops.emr_end_time(execution.get("startDate"), "execution start time")
    stopped_at = ops.emr_end_time(execution.get("stopDate"), "execution stop time")
    ops.require(started_at < ops.emr_end_time(approval.launch_by) and started_at <= stopped_at,
                "execution times are outside the approved launch")
    if not ops.window_qualifier_matches(execution, approval.version):
        proof = ops.prove_window_guard_rejection(target, approval.machine, approval.version, execution,
                                                 payload, approval.definition_sha256)
        absence = _repeat_terminal_absence(target, approval, execution, payload, clusters, now, sleep)
        return {**proof, "runId": approval.run_id, "executionArn": _execution_arn(approval),
                "stateMachineVersionArn": approval.version, "awsStatus": "FAILED", "launchBy": approval.launch_by,
                "startedAt": started_at, "stoppedAt": stopped_at, "absenceObservations": absence}
    workflow = approval.machine.rsplit(":", 1)[-1]
    run = {"stateMachineArn": approval.machine, "stateMachineVersionArn": approval.version,
           "executionArn": _execution_arn(approval), "runId": approval.run_id,
           "definitionSha256": approval.definition_sha256, "stoppedAt": execution.get("stopDate"),
           "awsStatus": status, "clusterReconciliation": {"clusterName": f"{workflow}-{approval.run_id}",
                                                            "releaseLabel": approval.release,
                                                            "workflowTag": workflow}}
    proof = ops.verify_drain_run(target, run, allow_create_authorization_rejection=True,
                                 allow_window_admission_failure=True)
    if proof.get("noClusterState") in ops.WINDOW_GUARD_FAILURES:
        proof["absenceObservations"] = _repeat_terminal_absence(target, approval, execution, payload, clusters, now, sleep)
    else:
        _verify_live_pointer(target, approval)
    cluster = proof.get("clusterId")
    ops.require(clusters == ([cluster] if cluster else []),
                "EMR inventory differs from the verified terminal execution history")
    if cluster:
        observed = target.aws("emr", "describe-cluster", "--cluster-id", cluster).get("Cluster", {})
        ops.require({"Key": "ScholarChainRun", "Value": approval.run_id} in observed.get("Tags", []),
                    "terminal EMR cluster does not have the approved run tag")
    if outcome == "succeeded":
        proof["output"] = ops.pipeline_evidence(execution["output"], approval.run_id)
    return {**proof, "launchBy": approval.launch_by, "startedAt": started_at}


@dataclass(frozen=True)
class Loader:
    """The signed pins of the one-shot private loader and the launcher evidence paths.

    The launcher writes `intent` once and a numbered attempt record before every RunTask, and the receipt at
    `evidence` (every attempt, in order) after each task stops; the watcher writes `seal` and, when it proves no
    launch, a receipt with no attempts (R6 launcher contract).
    """
    sample: str
    task_definition: str
    cluster_arn: str
    neptune_cluster_id: str
    evidence: Path
    # The Spark publication run the loader reads (runtime_graph_views[...].run_id, run:<32 hex>); the
    # loader document names this run, not the window run ID.
    publication_run_id: str

    @property
    def intent(self):
        return self.evidence.with_suffix(".intent.json")

    @property
    def seal(self):
        return self.evidence.with_suffix(".sealed.json")

    def attempt(self, number):
        return self.evidence.with_suffix(f".attempt-{number}.json")


def _loader_tasks(target, loader, status):
    try:
        result = target.aws("ecs", "list-tasks", "--cluster", loader.cluster_arn, "--family", LOADER_FAMILY,
                            "--desired-status", status, "--no-paginate")
    except ops.AwsCommandError:
        raise ops.NatDrainError("DRAIN_RETRY", "loader task state is unavailable") from None
    return readback._listing(result, "taskArns")


def _create_once(path, document):
    """Create the file atomically and complete, or leave an existing one untouched."""
    scratch = path.with_name(f".{path.name}.{os.getpid()}.tmp")
    with open(scratch, "xb") as out:
        out.write(release_tools.encode_json(document))
    try:
        os.link(scratch, path)
    except FileExistsError:
        return False
    finally:
        os.unlink(scratch)
    return True


def _launch_proof(target, approval, loader, now):
    """No receipt exists: after the launch deadline the watcher proves that the launcher never ran."""
    deadline = datetime.fromisoformat(ops.emr_end_time(approval.launch_by, "approved launch cutoff"))
    instant = now()
    if instant < deadline:
        raise ops.NatDrainError("DRAIN_RETRY", "the loader launch deadline has not passed")
    wait = ops.NatDrainError("DRAIN_RETRY", "the loader launch intent exists but its receipt has not been written")
    if os.path.lexists(loader.intent):
        raise wait
    base = {"schemaVersion": 1, **asdict(approval.target), "runId": approval.run_id}
    # Seal first, then look again: a launcher that wrote its intent earlier is seen, a later one sees the seal.
    _create_once(loader.seal, {**base, "sealedAt": instant.isoformat(timespec="seconds").replace("+00:00", "Z")})
    if os.path.lexists(loader.intent):
        raise wait
    if _loader_tasks(target, loader, "RUNNING"):
        raise ops.NatDrainError("DRAIN_RETRY", "the pinned loader task is still running")
    if _loader_tasks(target, loader, "STOPPED"):
        raise WindowHeld("a loader task exists although no launch intent was recorded")
    _create_once(loader.evidence, {**base, "sample": loader.sample, "taskDefinitionArn": loader.task_definition,
                                   "clusterArn": loader.cluster_arn,
                                   "neptuneClusterResourceId": loader.neptune_cluster_id,
                                   "attempts": []})


def _loader_receipt(target, approval, loader, now):
    if not os.path.lexists(loader.evidence):
        _launch_proof(target, approval, loader, now)
    data = release_tools.limited_bytes(loader.evidence, maximum=readback.ARTIFACT_LIMIT)
    details = {"loaderEvidenceSha256": hashlib.sha256(data).hexdigest()}
    try:
        document = readback._document(data, _LOADER_KEYS)
    except (ValueError, ops.OperationError):
        raise WindowHeld("the loader evidence is malformed or has unexpected fields", details) from None
    expected = {**asdict(approval.target), "runId": approval.run_id, "sample": loader.sample,
                "taskDefinitionArn": loader.task_definition, "clusterArn": loader.cluster_arn,
                "neptuneClusterResourceId": loader.neptune_cluster_id}
    if not all(document.get(key) == value for key, value in expected.items()):
        raise WindowHeld("the loader evidence is not tied to the approved release, sample, task definition, "
                         "cluster and Neptune resource", details)
    return document, details


def _count(value):
    return (type(value) is int and value >= 0) or (type(value) is float and value >= 0 and value.is_integer())


def _loader_output(approval, loader, output, exit_code, details):
    """Map one loader outcome document and its exit code (NeptuneLoadCommand) to a verdict.

    A pending load is a verdict here; the caller decides whether a later attempt settled it."""
    def held(message):
        return WindowHeld(message, details)

    name = output.get("outcome") if isinstance(output, dict) else None
    if not isinstance(name, str) or name not in _LOADER_EXIT or type(output.get("schemaVersion")) is not int or output["schemaVersion"] != 1:
        raise held("the loader outcome document is unknown")
    if frozenset(output) - {"schemaVersion", "outcome"} not in _LOADER_SHAPES[name]:
        raise held("the loader outcome document has unexpected fields")
    if exit_code != _LOADER_EXIT[name]:
        raise held("the loader exit code differs from its outcome document")
    if "clusterResourceId" in output and (output["runId"] != loader.publication_run_id
                                          or output["clusterResourceId"] != loader.neptune_cluster_id):
        raise held("the loader outcome document is for another run or Neptune cluster")
    load_id, status, counters = output.get("loadId"), output.get("loadStatus"), output.get("counters")
    if "loadId" in output and not (release_tools.matches(_LOAD_ID, load_id) and isinstance(status, str)):
        raise held("the loader outcome document has an invalid load identifier or status")
    if counters is not None and not (isinstance(counters, dict) and counters.keys() == _COUNTERS
                                     and all(_count(value) for value in counters.values())):
        raise held("the loader outcome document has invalid counters")
    verdict = {"loaderOutcome": name, "loadId": load_id, "loadStatus": status, "counters": counters}
    if name == "verified":
        if status != LOADER_SUCCESS or not _count(output["approvedRows"]) or not isinstance(output["sourceUri"], str):
            raise held("the verified loader outcome has an inconsistent load")
        return {**verdict, "outcome": "succeeded", "reason": "load-verified"}
    if name == "pending":
        if status in LOADER_RUNNING:
            return {**verdict, "outcome": "pending", "reason": "load-in-progress"}
        raise held("the pending loader outcome has an unknown load status")
    if name == "rejected":
        if status in LOADER_FAILURES:
            return {**verdict, "outcome": "failed", "reason": "load-failed"}
        if status == LOADER_SUCCESS and counters is not None:
            return {**verdict, "outcome": "failed", "reason": "load-completed-with-rejected-counters"}
        raise held("the rejected loader outcome has an unknown load status")
    if name == "invalid-config":
        return {**verdict, "outcome": "failed", "loadStatus": "ABSENT", "reason": "configuration-rejected-before-any-load"}
    raise held(f"the native load is not shown to be terminal or absent: {name}")


def _never_ran(task):
    reason = task["stoppedReason"] or ""
    return (task["startedAt"] is None and task["exitCode"] is None
            and (task["stopCode"] in _NEVER_RAN_CODES or reason.startswith(_NEVER_RAN_REASONS)))


def _loader_launched(target, approval, loader, attempt, details):
    launch, task, output = attempt["launch"], attempt["task"], attempt["loader"]
    task_pattern = rf"arn:aws:ecs:{ops.REGION}:{approval.target.account}:task/{LOADER_CLUSTER}/[0-9a-f]{{32}}"
    shaped = (isinstance(launch, dict) and launch.keys() == {"taskArn"} and release_tools.matches(
                  task_pattern, launch["taskArn"])
              and isinstance(task, dict) and task.keys() == _TASK_KEYS)
    if not shaped:
        raise WindowHeld("the launched loader evidence is incomplete", details)
    if task["lastStatus"] != "STOPPED":
        raise WindowHeld("the loader evidence does not show a stopped task", details)
    exit_code = task["exitCode"]
    texts = all(task[key] is None or (isinstance(task[key], str) and len(task[key]) <= 1024)
                for key in ("stopCode", "stoppedReason"))
    stamps = (release_tools.matches(_STAMP, task["stoppedAt"])
              and (task["startedAt"] is None or release_tools.matches(_STAMP, task["startedAt"])))
    if not (texts and stamps and (exit_code is None or (type(exit_code) is int and 0 <= exit_code <= 255
                                                         and task["startedAt"] is not None))):
        raise WindowHeld("the loader evidence has an invalid task state", details)
    if exit_code is None:
        if output is not None or not _never_ran(task):
            raise WindowHeld("the stopped task has no exit code and no proof that its container never ran", details)
        verdict = {"outcome": "failed", "reason": "task-never-ran", "loaderOutcome": None, "loadId": None,
                   "loadStatus": "ABSENT", "counters": None}
    elif output is None:
        raise WindowHeld("the loader evidence lacks the loader outcome document", details)
    else:
        verdict = _loader_output(approval, loader, output, exit_code, details)
    try:
        result = target.aws("ecs", "describe-tasks", "--cluster", loader.cluster_arn, "--tasks", launch["taskArn"])
    except ops.AwsCommandError:
        raise ops.NatDrainError("DRAIN_RETRY", "loader task state is unavailable") from None
    tasks, failures = result.get("tasks"), result.get("failures")
    if not (isinstance(tasks, list) and isinstance(failures, list)):
        raise WindowHeld("the loader task description is incomplete", details)
    if tasks:
        live = tasks[0]
        if len(tasks) != 1 or failures or live.get("taskArn") != launch["taskArn"]:
            raise WindowHeld("the loader task description is incomplete", details)
        if live.get("lastStatus") != "STOPPED":
            raise ops.NatDrainError("DRAIN_RETRY", "the pinned loader task has not stopped")
        codes = [item.get("exitCode") for item in live.get("containers", []) if item.get("name") == LOADER_CONTAINER]
        proven = (codes in ([], [None]) and live.get("startedAt") is None if exit_code is None
                  else codes == [exit_code])
        if not (live.get("clusterArn") == loader.cluster_arn and live.get("taskDefinitionArn") == loader.task_definition
                and proven):
            raise WindowHeld("the live loader task differs from the pinned definition, cluster or recorded exit", details)
    elif failures != [{"arn": launch["taskArn"], "reason": "MISSING"}]:
        raise WindowHeld("the loader task state is unknown", details)
    return {**verdict, "taskArn": launch["taskArn"], "exitCode": exit_code}


def _recorded_attempts(loader):
    """The number of numbered attempt records the launcher wrote before its RunTask calls."""
    prefix = f"{loader.evidence.stem}.attempt-"
    numbers = []
    for entry in os.listdir(loader.evidence.parent):
        if entry.startswith(prefix) and entry.endswith(".json"):
            number = entry[len(prefix):-len(".json")]
            if not release_tools.matches(_ATTEMPT_NUMBER, number):
                raise WindowHeld("a loader attempt record has a malformed number")
            numbers.append(int(number))
    if sorted(numbers) != list(range(1, len(numbers) + 1)):
        raise WindowHeld("the loader attempt records are not numbered one to n without gaps")
    return len(numbers)


def _attempt_verdict(target, approval, loader, attempt, details):
    if not (isinstance(attempt, dict) and attempt.keys() == _ATTEMPT_KEYS):
        raise WindowHeld("a loader attempt has unexpected fields", details)
    if attempt["launch"] is None:
        if attempt["task"] is not None or attempt["loader"] is not None:
            raise WindowHeld("a refused loader attempt names a task or load", details)
        return {"outcome": "refused", "reason": "launch-refused", "loaderOutcome": None, "loadId": None,
                "loadStatus": "ABSENT", "counters": None, "taskArn": None, "exitCode": None}
    return _loader_launched(target, approval, loader, attempt, details)


def _settled(verdicts, details):
    """One verdict for the window from every attempt: a recorded load must itself be terminal."""
    ran = [verdict for verdict in verdicts if verdict["outcome"] != "refused"]
    if not ran:
        return verdicts[-1]
    loads = {verdict["loadId"] for verdict in ran if verdict["loadId"] is not None}
    if not loads:
        return ran[-1]
    if len(loads) > 1:
        raise WindowHeld("the loader attempts recorded more than one native load", details)
    carrying = [verdict for verdict in ran if verdict["loadId"] is not None]
    terminal = [verdict for verdict in carrying if verdict["outcome"] != "pending"]
    if len({verdict["outcome"] for verdict in terminal}) > 1:
        raise WindowHeld("the loader attempts disagree about the terminal state of one native load", details)
    if terminal:
        if any(verdict["outcome"] == "pending" for verdict in carrying[carrying.index(terminal[0]):]):
            raise WindowHeld("a native load is pending after an attempt showed it terminal", details)
        return terminal[-1]
    if ran[-1]["loadId"] is not None:
        raise ops.NatDrainError("DRAIN_RETRY", "the native Neptune load is still pending")
    raise WindowHeld("a native load was recorded and no later attempt shows it terminal", details)


def _verify_loader(target, approval, loader, now):
    if loader is None:
        raise WindowHeld("no approved loader pins were supplied")
    if _loader_tasks(target, loader, "RUNNING"):
        raise ops.NatDrainError("DRAIN_RETRY", "the pinned loader task is still running")
    document, details = _loader_receipt(target, approval, loader, now)
    attempts = document["attempts"]
    if not isinstance(attempts, list):
        raise WindowHeld("the loader evidence attempts are malformed", details)
    recorded = _recorded_attempts(loader)
    if not attempts and recorded and not os.path.lexists(loader.seal):
        raise WindowHeld("the loader evidence has no attempts although the launcher recorded some", details)
    if attempts and recorded < len(attempts):
        raise WindowHeld("the loader evidence names an attempt that has no recorded launch intent", details)
    if recorded > len(attempts) > 0:
        raise ops.NatDrainError("DRAIN_RETRY", "a loader attempt was recorded but its receipt entry is not written")
    named = [attempt["launch"]["taskArn"] for attempt in attempts if isinstance(attempt, dict)
             and isinstance(attempt.get("launch"), dict) and isinstance(attempt["launch"].get("taskArn"), str)]
    if len(set(named)) != len(named):
        raise WindowHeld("the loader evidence names one task twice", details)
    verdicts = [_attempt_verdict(target, approval, loader, attempt, details) for attempt in attempts]
    accounted = set(named)
    if set(_loader_tasks(target, loader, "STOPPED")) - accounted:
        raise WindowHeld("the loader evidence contradicts the live state: a stopped loader task is not accounted for",
                         details)
    verdict = ({"outcome": "not-launched", "reason": "no-launch-proven", "loaderOutcome": None, "loadId": None,
                "loadStatus": "ABSENT", "counters": None, "taskArn": None, "exitCode": None}
               if not verdicts else _settled(verdicts, details))
    if verdict["outcome"] == "refused":
        verdict = {**verdict, "outcome": "not-launched"}
    return {"outcome": verdict["outcome"], "sample": loader.sample, "taskDefinitionArn": loader.task_definition,
            "clusterArn": loader.cluster_arn, "neptuneClusterResourceId": loader.neptune_cluster_id,
            "taskArn": verdict["taskArn"], "exitCode": verdict["exitCode"], "loadId": verdict["loadId"],
            "loadStatus": verdict["loadStatus"], "loaderOutcome": verdict["loaderOutcome"],
            "reason": verdict["reason"], "counters": verdict["counters"],
            "evidenceSha256": details["loaderEvidenceSha256"]}


def verify_loader(target, approval, loader, *, now=_now):
    """Allow retirement only when the pinned loader task has stopped or never ran and its load is terminal or absent."""
    try:
        return _verify_loader(target, approval, loader, now)
    except (WindowHeld, ops.NatDrainError):
        raise
    except (ops.OperationError, release_tools.ReleaseError, OSError) as error:
        raise WindowHeld(str(error)) from None


@dataclass(frozen=True)
class Approval:
    target: core.RetirementTarget
    run_id: str
    launch_by: str
    release: str
    machine: str | None = None
    version: str | None = None
    definition_sha256: str | None = None
    caller_arn: str | None = None


@dataclass(frozen=True)
class Request:
    approval: Approval
    plan: Path
    backend: Path
    plan_sha256: str
    protected: core.ProtectedResources
    archive_prefix: str
    archive_dir: Path
    watch_seconds: int
    allowed_outcomes: frozenset
    capture_start: str | None = None
    capture_end: str | None = None
    human_gate: str | None = None
    load_balancer: str | None = None
    reconcile: bool = False
    capture_digest: str | None = None
    extra_evidence: tuple = ()
    dashboard_hashes: Path | None = None
    loader: Loader | None = None


@dataclass(frozen=True)
class PreparedArchive:
    reviewed: readback.ReviewedArchive
    acceptance: dict
    files: tuple
    dashboard_bodies: dict


def run_evidence(approval, outcome, proof):
    return {"schemaVersion": 1, **asdict(approval.target), "outcome": outcome, **proof}


def _extra_spec(data):
    spec = readback._document(data, {"artifacts"})
    entries = spec["artifacts"]
    ops.require(isinstance(entries, list) and 0 < len(entries) <= 16, "expected a bounded success evidence selection")
    paths = set()
    for row in entries:
        ops.require(isinstance(row, dict) and row.get("kind") == "release-smoke",
                    "success evidence requires the approved deployed smoke producer")
        readback._fields(row, {"kind", "path", "deploymentPlanSha256", "imageDigest"})
        path = release_tools.artifact_path(row["path"])
        ops.require(path.suffix == ".json" and path.parts[0] == "grading" and row["path"] not in paths
                    and row["path"] != "grading/companion-status.json"
                    and release_tools.matches(ops.HEX_SHA, row["deploymentPlanSha256"])
                    and release_tools.matches(ops.IMAGE_DIGEST, row["imageDigest"]),
                    "invalid or duplicate companion receipt selection")
        paths.add(row["path"])
    return tuple(entries)


_EVIDENCE_ID = r"evidence:[0-9a-f]{32}"
COMPANION_STATUS = "grading/companion-status.json"


def _origin(value):
    return isinstance(value, str) and ops.https_origin(value) == value


def _companion_problem(request, entry, report):
    """Why a companion receipt cannot be archived, or None for an accepted one (P14-T2-R1).

    Accepted: the query smoke (`smoke-test.sh --query`, VERIFIED), the health-only release deploy
    (READY), or an older release deploy that carried the query smoke itself."""
    target = asdict(request.approval.target)
    bound = {**target, "planSha256": entry["deploymentPlanSha256"], "imageDigest": entry["imageDigest"]}
    if not all(report.get(key) == value for key, value in bound.items()):
        return "receipt does not attest the approved account, commit, plan and image"
    smoke = report.get("smoke")
    if not isinstance(smoke, dict) or not _origin(smoke.get("origin")):
        return "receipt has no smoke at an HTTPS origin"
    queried = (release_tools.matches(_EVIDENCE_ID, smoke.get("evidenceId"))
               and all(isinstance(smoke.get(key), str) and 0 < len(smoke[key]) <= 128
                       for key in ("queryId", "expectedErrorTrace")))
    if report.get("operation") == "query-smoke":
        return None if report.get("status") == "VERIFIED" and queried else "query smoke is not VERIFIED"
    if report.get("operation") == "release" and report.get("status") == "READY" \
            and report.get("runtimeRevision") == target["commit"]:
        healthy = smoke.get("liveness") == "ok" and smoke.get("readiness") == "ready"
        return None if queried or healthy else "release receipt has no healthy or verified smoke"
    return "receipt is neither a VERIFIED query smoke nor a READY release deploy"


def _companion_evidence(request, outcome, directory, statuses=None):
    """The signed companion receipts that verify; a missing or wrong one is reported, never raised.

    A signed EXTRA-EVIDENCE entry must not hold retirement while NAT and Neptune keep billing."""
    if outcome != "succeeded":
        return []
    result = []
    for entry in request.extra_evidence:
        path = directory / entry["path"]
        if not os.path.lexists(path):
            status = {"path": entry["path"], "status": "missing"}
        else:
            try:
                report = release_tools.json_object(release_tools.limited_bytes(path), "companion receipt")
                problem = _companion_problem(request, entry, report)
            except (release_tools.ReleaseError, ops.OperationError, OSError) as error:
                problem = str(error) or "unreadable receipt"
            status = ({"path": entry["path"], "status": "accepted"} if problem is None
                      else {"path": entry["path"], "status": "rejected", "reason": problem})
        if status["status"] == "accepted":
            result.append({"kind": "release-metadata", "path": entry["path"]})
        else:
            ops.step(f"companion receipt {status['status']}: {entry['path']} {status.get('reason', '')}".rstrip())
        if statuses is not None:
            statuses.append(status)
    return result


def _staging_directory(request):
    return ops.ROOT / "scripts/target/staging" / request.approval.target.commit / request.approval.run_id


def _capture_interval(request, run):
    if request.capture_end is None:
        return
    start = _stamp(request.capture_start, "capture start")
    end = _stamp(request.capture_end, "capture end")
    if run.get("startedAt"):
        ops.require(start <= datetime.fromisoformat(run["startedAt"]), "capture starts after the observed execution")
    for field in ("stoppedAt", "clusterEndedAt"):
        if run.get(field):
            ops.require(datetime.fromisoformat(run[field]) <= end, "capture ends before the observed terminal work")


def _verify_camera_binding(request, directory, entries):
    if request.capture_digest is None:
        return
    name = "dashboards/capture-metadata.json"
    ops.require(any(entry["path"] == name and entry["kind"] == "release-metadata" for entry in entries),
                "archive lacks its signed dashboard capture provenance")
    meta = release_tools.json_object(release_tools.limited_bytes(directory / name), "dashboard capture provenance")
    proof = release_tools.limited_bytes(directory / "run-window.json")
    bindings = {entry["path"]: {"bytes": entry["bytes"], "sha256": entry["sha256"]}
                for entry in entries if entry["kind"] in release_tools.DASHBOARDS}
    terminal = meta.get("terminalSelection")
    camera_request = meta.get("request")
    canonical = release_tools.encode_json(camera_request)
    ops.require(isinstance(camera_request, dict)
                and hashlib.sha256(canonical).hexdigest() == request.capture_digest
                and meta.get("approvalSha256") == request.capture_digest and meta.get("fileBindings") == bindings
                and isinstance(terminal, dict) and terminal.get("proofSha256") == hashlib.sha256(proof).hexdigest(),
                "dashboard capture provenance differs from the approved camera and observed run")
    approved = release_tools.json_object(release_tools.limited_bytes(request.dashboard_hashes), "approved dashboard map")
    ops.require(camera_request.get("dashboardBodySha256") == approved, "camera provenance names another dashboard map")
    for entry in entries:
        if entry["kind"] != "dashboard-definition":
            continue
        definition = release_tools.json_object(release_tools.limited_bytes(directory / entry["path"]),
                                                 "archived dashboard definition")
        ops.require(hashlib.sha256(release_tools.encode_json(definition)).hexdigest() == approved.get(entry["dashboard"]),
                    f"archived dashboard differs from its signed definition: {entry['dashboard']}")


def prepare_archive(request, directory, outcome, proof, dashboard_names):
    """Seal the dynamic archive identity under the pre-approved run prefix."""
    path = request.archive_dir
    summary = release_tools.verify_archive(path, None)
    approval = request.approval
    ops.require((summary["commit"], summary["runId"], summary["outcome"]) == (
        approval.target.commit, approval.run_id, outcome,
    ), "sealed archive release, run or outcome differs from the observed window")
    manifest = path / release_tools.MANIFEST
    content = release_tools.limited_bytes(manifest)
    checksum = hashlib.sha256(content).hexdigest()
    ops.require(checksum == summary["manifestSha256"], "sealed archive changed during verification")
    index = release_tools.json_object(content, "sealed window archive")
    entries, pairs = release_tools.artifact_list(index, sealed=True)
    run_manifest = [entry for entry in entries if entry["kind"] == "run-manifest"
                    and entry["path"] == "run-window.json"]
    ops.require(set(pairs) == dashboard_names and len(run_manifest) == 1,
                "sealed archive lacks run evidence or one of the three dashboard exports")
    prefix = f"{request.archive_prefix}/{approval.target.commit}/{approval.run_id}"
    acceptance = {"schemaVersion": 1, "target": asdict(approval.target),
                  "bucket": request.protected.archive_bucket, "keyArn": request.protected.archive_key_arn,
                  "manifest": {"key": f"{prefix}/{release_tools.MANIFEST}",
                               "sha256": checksum, "bytes": len(content)}}
    reviewed = readback.read_reviewed_archive(release_tools.encode_json(acceptance), content)
    files = []
    for record in reviewed.objects[1:]:
        relative = record.key.removeprefix(prefix + "/")
        destination = directory / relative
        snapshot = release_tools.inventory_file(path / relative, destination, maximum=record.bytes)
        ops.require(snapshot == {"bytes": record.bytes, "sha256": record.sha256},
                    "archive artifact changed during verification")
        files.append((record, destination))
    companions = _companion_evidence(request, outcome, directory)
    selected = {(entry["kind"], entry["path"]) for entry in entries}
    ops.require(all((entry["kind"], entry["path"]) in selected for entry in companions),
                "sealed archive omits required grading receipts")
    approved_manifest = directory / release_tools.MANIFEST
    approved_manifest.write_bytes(content)
    files.append((reviewed.objects[0], approved_manifest))
    archived_run = release_tools.json_object(release_tools.limited_bytes(directory / "run-window.json"),
                                             "archived verified run")
    ops.require(archived_run == run_evidence(approval, outcome, proof),
                "archived run evidence differs from the observed execution")
    _verify_camera_binding(request, directory, entries)
    dashboards = {name: release_tools.json_object(release_tools.limited_bytes(
        directory / pair["dashboard-definition"]["path"],
    ), "archived dashboard definition") for name, pair in pairs.items()}
    return PreparedArchive(reviewed, acceptance, tuple(files), dashboards)


def _await_archive(request, provider, *, monotonic, sleep):
    deadline = monotonic() + request.watch_seconds
    ops.step(f"watch the approved window {request.approval.run_id}")
    while True:
        waiting = None
        outcome = provider.discover_outcome(request.approval)
        staged = request.archive_dir.is_dir()
        # Companion receipts present by the capture end are archived; missing ones are recorded in
        # the archive and never extend the watch (P14-T2-R1).
        capture_ready = request.capture_end is not None and _now() > datetime.fromisoformat(request.capture_end)
        if outcome is not None and (staged or capture_ready):
            ops.require(outcome in request.allowed_outcomes, "observed outcome is outside the approved window")
            try:
                proof = provider.observe_run(request.approval, outcome)
                loader = provider.verify_loader(request.approval, request.loader)
            except ops.NatDrainError as error:
                if error.status != "DRAIN_RETRY":
                    raise
                waiting = str(error)
            else:
                _capture_interval(request, proof)
                if not staged:
                    provider.capture_archive(request, outcome, proof)
                return outcome, proof, staged, loader
        remaining = deadline - monotonic()
        if remaining <= 0:
            raise WindowHeld("bounded watch ended before the run and archive could be verified"
                             + (f": {waiting}" if waiting else ""))
        sleep(min(10, remaining))


def _archived_outcome(request):
    """Read an archived run identity, then authenticate its object and attempt before readback."""
    directory = release_tools.path_below_target(request.archive_dir, durable=True)
    path = directory / "run-window.json"
    document = release_tools.json_object(release_tools.limited_bytes(path), "archived run receipt")
    outcome = document.pop("outcome", None)
    approval = request.approval
    expected = {"schemaVersion": 1, **asdict(approval.target)}
    ops.require(all(document.pop(key, None) == value for key, value in expected.items())
                and outcome in request.allowed_outcomes and document.get("runId") == approval.run_id
                and document.get("executionArn") == _execution_arn(approval)
                and document.get("stateMachineVersionArn") == approval.version
                and document.get("launchBy") == approval.launch_by,
                "sealed archive does not identify the approved release, version and run")
    return outcome, document


def _quiet_target(args):
    target = ops.Target(args)
    target.env = {key: value for key, value in target.env.items() if not key.startswith(
        ("TF_LOG", "TF_ACC_LOG", "TF_REATTACH_PROVIDERS", "AWS_DEBUG", "AWS_SDK_GO_LOG_LEVEL", "GIT_"),
    )}
    return target


def _init_backend(target, backend):
    ops.step("initialize the approved course backend")
    target.tf("init", "-input=false", "-reconfigure", f"-backend-config={backend}")
    ops.require(target.tf("workspace", "show") == "default", "expected the default course workspace")


def _preserve_hold(request, provider, outputs, held):
    """Keep the reason, receipt digests and current inventory when deletion is held."""
    receipt, before_receipt, _ = outputs
    record = {"schemaVersion": 1, **asdict(request.approval.target), "operation": "window-retirement",
              "runId": request.approval.run_id, "planSha256": request.plan_sha256, "status": "HELD",
              "reason": str(held), **held.details}
    try:
        observed = provider.observe(request.protected)
        before_receipt.write({"schemaVersion": 1, **asdict(observed)})
        record.update(inventory="recorded", inventorySha256=core.inventory_digest(observed))
    except (ops.OperationError, core.RetirementError, OSError):
        record["inventory"] = "unavailable"
    receipt.write(record)


def _settle(request, provider, *, monotonic, sleep):
    if not request.reconcile:
        return _await_archive(request, provider, monotonic=monotonic, sleep=sleep)
    try:
        loader = provider.verify_loader(request.approval, request.loader)
    except ops.NatDrainError as error:
        raise WindowHeld(str(error)) from None
    return (*_archived_outcome(request), True, loader)


def retire(request, provider, directory, outputs, *, monotonic=time.monotonic, sleep=time.sleep):
    """Perform the exact plan once under live verification and preserve reconciliation state."""
    receipt, before_receipt, after_receipt = outputs
    approval = request.approval
    document = provider.show_saved_plan(request.plan)
    plan = inspect_plan(document, approval)
    ops.require(request.loader is not None and plan.neptune_resource_id == request.loader.neptune_cluster_id,
                "the signed loader Neptune resource ID differs from the cluster the saved plan deletes")
    if not request.reconcile and not request.archive_dir.is_dir():
        provider.preflight_capture(request)
    provider.connect(request.backend)
    try:
        outcome, run, sealed, loader = _settle(request, provider, monotonic=monotonic, sleep=sleep)
    except WindowHeld as held:
        _preserve_hold(request, provider, outputs, held)
        raise
    bundle = prepare_archive(request, directory, outcome, run, plan.dashboard_names)
    provider.verify_dashboards(bundle.dashboard_bodies)
    if sealed:
        provider.verify_published_archive(bundle.reviewed)
    else:
        provider.publish_archive(bundle)
        provider.verify_archive(bundle.reviewed)
    if request.reconcile:
        attempt, observed = provider.read_attempt(bundle, directory)
    else:
        observed = provider.observe(request.protected)
    checked = set(plan.deletions) | set(plan.updates)
    ops.require(observed.account == approval.target.account and observed.protected == request.protected
                and checked <= set(observed.resources), "before state differs from planned physical identities")
    before_receipt.write({"schemaVersion": 1, **asdict(observed)})
    ops.require(release_tools.clean_commit() == approval.target.commit and ops.sha256(request.plan) == request.plan_sha256
                and all(slot.is_reserved() for slot in outputs), "release, saved plan or inventory path changed")
    if not request.reconcile:
        provider.verify_fence(approval, run)
    evidence = {"schemaVersion": 1, **asdict(approval.target), "operation": "window-retirement",
                "planSha256": request.plan_sha256, "run": run, "status": "APPLY_UNKNOWN",
                "beforeSha256": core.inventory_digest(observed), "archiveAcceptance": bundle.acceptance,
                "deletions": [asdict(entry) for entry in plan.deletions],
                "capacityUpdates": [asdict(entry) for entry in plan.updates], "loader": loader}
    if request.reconcile:
        ops.require(attempt == evidence, "remote attempt does not match the exact reviewed release, plan and archive")
        evidence["status"] = "RECONCILIATION_UNVERIFIED"
    else:
        provider.claim_attempt(bundle, directory, evidence, observed)
    after = None
    try:
        if not request.reconcile:
            ops.step(f"apply human-approved window retirement plan {request.plan_sha256}")
            provider.apply_saved_plan(request.plan)
            evidence["status"] = "APPLIED_UNVERIFIED"
    finally:
        try:
            actual = provider.observe(request.protected)
            after_receipt.write({"schemaVersion": 1, **asdict(actual)})
            evidence["afterSha256"] = core.inventory_digest(actual)
            after = actual
        except (ops.OperationError, core.RetirementError, OSError):
            if evidence["status"] != "APPLY_UNKNOWN":
                raise
        finally:
            if after is None or evidence["status"] == "APPLY_UNKNOWN":
                receipt.write(evidence)
    try:
        core.verify_retained(observed, after, plan.deletions)
        provider.verify_removed(document, plan.deletions)
        provider.verify_capacity(plan.runtime_roles)
        provider.verify_archive(bundle.reviewed)
        provider.verify_dashboards(bundle.dashboard_bodies)
        provider.verify_fence(approval, run, enforce_apply_age=not request.reconcile)
        ops.require(all(slot.is_reserved() for slot in outputs), "reserved window evidence path changed")
        evidence["status"] = "VERIFIED"
    finally:
        receipt.write(evidence)
    return evidence


class AwsWindowProvider(readback.AwsRetirementReadback):
    """Use the signed target and the existing saved plan deploy and readback operations."""

    def __init__(self, args, approval):
        self.target = _quiet_target(args)
        self.approval = approval

    def connect(self, backend):
        identity = self.target.aws("sts", "get-caller-identity")
        ops.require(identity.get("Account") == self.approval.target.account
                    and identity.get("Arn") == self.approval.caller_arn, "selected archive writer differs from approval")
        _init_backend(self.target, backend)

    def apply_saved_plan(self, plan):
        self.target.tf("apply", "-input=false", "-lock-timeout=60s", str(plan), timeout=900)

    def discover_outcome(self, approval):
        cutoff = datetime.fromisoformat(ops.emr_end_time(approval.launch_by, "approved launch cutoff"))
        if _now() < cutoff + timedelta(seconds=30):
            return None
        _lease_expired(approval, _now)
        payload = json.dumps({"runId": approval.run_id}, separators=(",", ":"))
        result = _describe_run(self.target, approval, payload)
        if result is None:
            return "not-started"
        status = result.get("status")
        if status in {"RUNNING", "PENDING_REDRIVE"}:
            return None
        ops.require(status in ops.TERMINAL_EXECUTION_EVENTS, "unknown run status")
        return "succeeded" if status == "SUCCEEDED" else "failed"

    def observe_run(self, approval, outcome):
        return observe_window(self.target, approval, outcome)

    def verify_loader(self, approval, loader):
        return verify_loader(self.target, approval, loader)

    def verify_fence(self, approval, verified_run, *, enforce_apply_age=True):
        _verify_admission(self.target, approval, _lease_expired(approval, _now, enforce_apply_age=enforce_apply_age))
        actual_clusters = _cluster_inventory(self.target, approval)
        expected_cluster = verified_run.get("clusterId")
        ops.require(actual_clusters == ([expected_cluster] if expected_cluster else []),
                    "EMR run inventory changed after archive verification")
        payload = json.dumps({"runId": approval.run_id}, separators=(",", ":"))
        result = _describe_run(self.target, approval, payload)
        if verified_run["awsStatus"] == "NEVER_STARTED":
            ops.require(result is None, "a workflow execution appeared after archive verification")
        else:
            ops.require(result and not result.get("redriveCount", 0)
                        and result.get("status") == verified_run["awsStatus"]
                        and ops.emr_end_time(result.get("stopDate")) == verified_run["stoppedAt"],
                        "the terminal run changed after archive verification")
            qualifier = verified_run.get("rejectedExecution")
            if qualifier is None:
                ops.require(ops.window_qualifier_matches(result, approval.version),
                            "the terminal execution qualifier changed after archive verification")
            else:
                ops.require(result.get("stateMachineVersionArn") == qualifier["stateMachineVersionArn"]
                            and result.get("stateMachineAliasArn") == qualifier["stateMachineAliasArn"],
                            "the rejected execution qualifier changed after archive verification")

    def _camera(self, request, *flags):
        args = ["bash", "scripts/capture-dashboards.sh", "--profile", self.target.profile,
                "--account", self.target.account, "--region", ops.REGION, "--run-id", request.approval.run_id,
                "--start", request.capture_start, "--end", request.capture_end, "--emr-from-terminal",
                "--dashboard-hashes", str(request.dashboard_hashes), "--state-machine-version-arn",
                request.approval.version, "--launch-by", request.approval.launch_by, *flags]
        if request.load_balancer is not None:
            args.extend(("--load-balancer", request.load_balancer))
        camera_environment = {key: value for key, value in self.target.env.items() if not key.startswith("GIT_")}
        try:
            captured = subprocess.run(args, cwd=ops.ROOT, env=camera_environment, timeout=300,
                                      check=False, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE)
        except (OSError, subprocess.TimeoutExpired):
            raise ops.OperationError("dashboard evidence collection did not finish") from None
        ops.require(captured.returncode == 0 and len(captured.stdout) <= release_tools.INDEX_LIMIT,
                    "dashboard evidence collection failed")
        return release_tools.json_object(captured.stdout, "dashboard capture receipt")

    def preflight_capture(self, request):
        reply = self._camera(request, "--approval-digest")
        ops.require(reply.get("approvalSha256") == request.capture_digest, "signed camera configuration differs")

    def capture_archive(self, request, outcome, run):
        source = release_tools.path_below_target(_staging_directory(request), durable=True)
        source.mkdir(parents=True, exist_ok=True)
        ops.require(not (source / "dashboards").exists(),
                    "unpublished capture staging already exists; review before authorizing a new capture")
        statuses = []
        companions = _companion_evidence(request, outcome, source, statuses)
        if statuses:
            status_path = source / COMPANION_STATUS
            ops.require(not status_path.parent.is_symlink() and not status_path.is_symlink(),
                        "companion status staging must not be a symbolic link")
            status_path.parent.mkdir(exist_ok=True)
            ops.require(not status_path.parent.is_symlink(), "companion status staging must not be a symbolic link")
            try:
                descriptor = os.open(status_path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC | os.O_NOFOLLOW, 0o644)
            except OSError:
                raise ops.OperationError("companion status staging is unwritable or a symbolic link") from None
            with os.fdopen(descriptor, "wb") as handle:
                handle.write(release_tools.encode_json({"schemaVersion": 1, "companions": statuses}))
            companions.append({"kind": "release-metadata", "path": COMPANION_STATUS})
        run_path = source / "run-window.json"
        contents = release_tools.encode_json(run_evidence(request.approval, outcome, run))
        if run_path.exists():
            ops.require(release_tools.limited_bytes(run_path) == contents, "staged run proof changed")
        else:
            with run_path.open("xb") as handle:
                handle.write(contents)
        reply = self._camera(request, "--human-gate", request.human_gate, "--terminal-proof", str(run_path))
        readback._fields(reply, {"source", "artifacts"})
        ops.require(Path(reply["source"]) == source and isinstance(reply["artifacts"], list),
                    "dashboard capture does not identify the approved staging directory")
        artifacts = [*reply["artifacts"], {"kind": "run-manifest", "path": run_path.name}, *companions]
        spec = {"schemaVersion": 1, "commit": request.approval.target.commit, "runId": request.approval.run_id,
                "outcome": outcome, "artifacts": artifacts}
        release_tools.archive(source, spec, request.archive_dir)

    def verify_dashboards(self, dashboard_bodies):
        for name, body in sorted(dashboard_bodies.items()):
            result = self.target.aws("cloudwatch", "get-dashboard", "--dashboard-name", name)
            arn = f"arn:aws:cloudwatch::{self.target.account}:dashboard/{name}"
            ops.require(result.get("DashboardArn") == arn and result.get("DashboardName") == name
                        and ops.parse_json(result.get("DashboardBody"), "effective dashboard") == body,
                        f"effective dashboard does not match the archived definition: {name}")

    def publish_archive(self, bundle):
        acceptance = bundle.reviewed.acceptance
        self._verify_archive_policy(acceptance)
        ops.step(f"publish the checked grading archive for {bundle.reviewed.run_id}")
        artifacts, manifest = bundle.files[:-1], bundle.files[-1]
        for record, path in artifacts:
            self._put(acceptance, record, path)
        self.verify_archive(replace(bundle.reviewed, objects=tuple(record for record, _ in artifacts)))
        self._put(acceptance, *manifest)

    def verify_published_archive(self, archive):
        self._verify_archive_policy(archive.acceptance)
        self.verify_archive(archive)

    def _verify_archive_policy(self, acceptance):
        versioning = self.target.aws("s3api", "get-bucket-versioning", "--bucket", acceptance.bucket,
                                     "--expected-bucket-owner", self.target.account)
        ops.require(versioning.get("Status") == "Enabled", "protected evidence bucket is not versioned")
        response = self.target.aws("s3api", "get-bucket-policy", "--bucket", acceptance.bucket,
                                   "--expected-bucket-owner", self.target.account)
        policy = ops.parse_json(response.get("Policy"), "effective archive protection policy")
        scope = [f"arn:aws:s3:::{acceptance.bucket}/windows/*"]
        deny = {"Effect": "Deny", "Principal": "*", "Resource": scope}
        writes = {**deny, "Sid": "RequireCreateOnlyPipelineWrites", "Action": "s3:PutObject",
                  "Condition": {"Null": {"s3:if-none-match": "true"}, "Bool": {"s3:ObjectCreationOperation": "true"}}}
        deletions = {**deny, "Sid": "ProtectApprovedPipelineObjects", "Action": ["s3:DeleteObject", "s3:DeleteObjectVersion"]}
        statements = policy.get("Statement") if isinstance(policy, dict) else None
        ops.require(isinstance(statements, list) and writes in statements and deletions in statements,
                    "live evidence bucket lacks create-only and deletion-deny protection for the window prefix")
        self._verify_key(acceptance.key_arn)

    def _put(self, acceptance, record, path):
        digest = base64.b64encode(bytes.fromhex(record.sha256)).decode("ascii")
        try:
            self.target.aws(
                "s3api", "put-object", "--bucket", acceptance.bucket, "--expected-bucket-owner", self.target.account,
                "--key", record.key, "--body", str(path), "--if-none-match", "*",
                "--server-side-encryption", "aws:kms", "--ssekms-key-id", acceptance.key_arn,
                "--checksum-algorithm", "SHA256", "--checksum-sha256", digest, timeout=120,
            )
        except ops.AwsCommandError as error:
            if error.code not in {"PreconditionFailed", "412"}:
                raise
            return False
        return True

    def claim_attempt(self, bundle, directory, evidence, observed):
        identity = bundle.reviewed.acceptance
        key = bundle.reviewed.objects[0].key.rsplit("/", 1)[0] + f"/{ATTEMPT}"
        value = {"schemaVersion": 1, "attempt": evidence, "before": {"schemaVersion": 1, **asdict(observed)}}
        content = release_tools.encode_json(value)
        ops.require(len(content) <= readback.ARTIFACT_LIMIT, "window before inventory is too large to preserve")
        path = directory / ATTEMPT
        with path.open("xb") as out:
            out.write(content)
        record = readback.ArchiveObject(key, hashlib.sha256(content).hexdigest(), len(content))
        ops.require(self._put(identity, record, path),
                    "plan attempt already exists; use a new receipt with --reconcile for read-only verification")
        self.verify_archive(replace(bundle.reviewed, objects=(record,)))

    def read_attempt(self, bundle, directory):
        identity = bundle.reviewed.acceptance
        self._verify_archive_policy(identity)
        key = bundle.reviewed.objects[0].key.rsplit("/", 1)[0] + f"/{ATTEMPT}"
        metadata = self._head_object(identity.bucket, key, checksum=True)
        size = metadata.get("ContentLength")
        ops.require(type(size) is int and 0 < size <= readback.ARTIFACT_LIMIT, "invalid remote retirement attempt size")
        version = metadata.get("VersionId")
        ops.require(isinstance(version, str) and version not in {"", "null"}, "remote retirement attempt is not versioned")
        path = directory / ATTEMPT
        self.target.aws("s3api", "get-object", "--bucket", identity.bucket, "--key", key,
                        "--version-id", version, "--expected-bucket-owner", self.target.account, str(path))
        content = release_tools.limited_bytes(path, maximum=size)
        record = readback.ArchiveObject(key, hashlib.sha256(content).hexdigest(), len(content))
        self.verify_archive(replace(bundle.reviewed, objects=(record,)))
        value = readback._document(content, {"attempt", "before"})
        return value["attempt"], readback._inventory(release_tools.encode_json(value["before"]))

    def verify_capacity(self, roles):
        cluster = f"{core.COURSE_NAME}-runtime"
        identities = {f"arn:aws:ecs:{ops.REGION}:{self.target.account}:service/{cluster}/{role}" for role in roles}
        deadline = time.monotonic() + 300
        while True:
            result = self.target.aws("ecs", "describe-clusters", "--clusters", cluster)
            clusters = readback._records(result, "clusters")
            ops.require(result.get("failures") == [] and len(clusters) == 1
                        and clusters[0].get("clusterName") == cluster and clusters[0].get("status") == "ACTIVE",
                        "verified ECS cluster identity is missing")
            listing = self.target.aws("ecs", "list-services", "--cluster", cluster, "--no-paginate")
            listed = readback._listing(listing, "serviceArns")
            ops.require(len(listed) == len(identities) and set(listed) == identities, "ECS service inventory differs")
            if not roles:
                services = []
            else:
                services, failures = self._services(*sorted(identities))
                ops.require(not failures and len(services) == len(identities)
                            and {item.get("serviceArn") for item in services} == identities,
                            "ECS service descriptions differ from the signed plan")
            if all(type(item.get(field)) is int and item[field] == 0 for item, fields in [
                (clusters[0], ("runningTasksCount", "pendingTasksCount")),
                *((service, ("desiredCount", "runningCount", "pendingCount")) for service in services),
            ] for field in fields):
                break
            remaining = deadline - time.monotonic()
            ops.require(remaining > 0, "ECS desired, running and pending counts did not reach zero")
            time.sleep(min(10, remaining))
        if roles:
            ids = {f"service/{cluster}/{role}" for role in roles}
            result = self.target.aws("application-autoscaling", "describe-scalable-targets",
                                     "--service-namespace", "ecs", "--scalable-dimension", "ecs:service:DesiredCount",
                                     "--resource-ids", *sorted(ids), "--no-paginate")
            targets = readback._listing(result, "ScalableTargets")
            ops.require(len(targets) == len(ids) and {item.get("ResourceId") for item in targets} == ids
                        and all(type(item.get(field)) is int and item[field] == 0
                                for item in targets for field in ("MinCapacity", "MaxCapacity")),
                        "ECS autoscaling limits are not both zero")


_WINDOW_KEYS = (
    "ACCOUNT", "PROFILE", "WRITER-ARN", "RUN-ID", "LAUNCH-BY", "RELEASE-LABEL", "MACHINE-ARN",
    "MACHINE-VERSION-ARN", "DEFINITION-SHA256", "PLAN-SHA256", "BACKEND-SHA256", "BACKEND-BUCKET",
    "BACKEND-STATE-KEY", "BACKEND-KMS-ARN", "ARCHIVE-BUCKET", "ARCHIVE-PREFIX", "ARCHIVE-KMS-ARN",
    "OUTCOMES", "WATCH-SECONDS", "CAPTURE-START", "CAPTURE-END", "CAPTURE-ALB", "COST-ESTIMATE-USD",
    "EXTRA-EVIDENCE-SHA256", "DASHBOARD-HASHES-SHA256", "LOADER-SAMPLE", "LOADER-TASK-DEFINITION-ARN",
    "LOADER-CLUSTER-ARN", "LOADER-NEPTUNE-RESOURCE-ID", "LOADER-PUBLICATION-RUN-ID",
)
_GATE_FIELDS = ("APPROVED-COMMIT", "APPROVED-ENVIRONMENT", "BUDGET-REMAINING-USD",
                "APPROVED-DASHBOARD-CAPTURE-SHA256",
                *(f"APPROVED-WINDOW-{key}" for key in _WINDOW_KEYS))


def _gate(path):
    ops.require(re.fullmatch(r"docs/agent-runs/phase-[0-9]{2}/human-gate\.md", path),
                "window operation needs the phase human gate on local main")
    content = release_tools.git(["show", f"refs/heads/main:{path}"])
    fields = {}
    for name in _GATE_FIELDS:
        values = [line[len(name) + 2:] for line in content.splitlines() if line.startswith(name + ": ")]
        ops.require(len(values) == 1 and values[0], f"human gate requires exactly one {name}")
        fields[name] = values[0]
    return fields


def require_recording_done(gate, now=None):
    """From Phase 15 on, a teardown starts only after the human's "recording done": the gate on
    main must hold one past RECORDING-DONE-UTC line (docs/agent-runs/phase-15/recording-window.md)."""
    phase = re.fullmatch(r"docs/agent-runs/phase-([0-9]{2})/human-gate\.md", gate)
    ops.require(phase is not None, "window operation needs the phase human gate on local main")
    if int(phase[1]) < 15:
        return None
    content = release_tools.git(["show", f"refs/heads/main:{gate}"])
    values = [line[len("RECORDING-DONE-UTC: "):] for line in content.splitlines()
              if line.startswith("RECORDING-DONE-UTC: ")]
    ops.require(len(values) == 1, "a Phase 15 teardown waits for the human's one RECORDING-DONE-UTC line")
    done = _stamp(values[0], "recording done")
    ops.require(done <= (now or datetime.now(timezone.utc)), "the recording-done time is still in the future")
    return values[0]


def _stamp(value, label):
    ops.require(release_tools.matches(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z", value),
                f"{label} must be a UTC timestamp with second precision")
    return datetime.fromisoformat(value)


def _assert_lease_identity(approval):
    ops.require(re.fullmatch(ops.RUN_ID, approval.run_id) and approval.release in ops.PIPELINE_RELEASES.values(),
                "invalid approved run or EMR release")
    return _stamp(approval.launch_by, "launch cutoff")


def _loader_pins(account, values, evidence):
    ok = (release_tools.matches(r"[A-Za-z0-9][A-Za-z0-9._@:-]{0,127}", values["LOADER-SAMPLE"])
          and release_tools.matches(rf"arn:aws:ecs:{ops.REGION}:{account}:task-definition/{LOADER_FAMILY}:[1-9][0-9]{{0,8}}",
                                    values["LOADER-TASK-DEFINITION-ARN"])
          and values["LOADER-CLUSTER-ARN"] == f"arn:aws:ecs:{ops.REGION}:{account}:cluster/{LOADER_CLUSTER}"
          and release_tools.matches(r"cluster-[A-Z0-9]{10,64}", values["LOADER-NEPTUNE-RESOURCE-ID"])
          and release_tools.matches(r"run:[0-9a-f]{32}", values["LOADER-PUBLICATION-RUN-ID"]))
    ops.require(ok, "invalid approved Neptune loader pins")
    return Loader(values["LOADER-SAMPLE"], values["LOADER-TASK-DEFINITION-ARN"], values["LOADER-CLUSTER-ARN"],
                  values["LOADER-NEPTUNE-RESOURCE-ID"], evidence, values["LOADER-PUBLICATION-RUN-ID"])


def read_request(args, target, directory):
    commit = release_tools.clean_commit()
    require_recording_done(args.human_gate)
    raw = _gate(args.human_gate)
    values = {key: raw[f"APPROVED-WINDOW-{key}"] for key in _WINDOW_KEYS}
    ops.require(raw["APPROVED-COMMIT"] == commit and raw["APPROVED-ENVIRONMENT"] == target.environment
                and values["ACCOUNT"] == target.account and values["PROFILE"] == target.profile
                and values["RUN-ID"] == args.run_id, "human gate does not approve this release, account or run")
    account = target.account
    machine = ops.pipeline_machine_arn(target, values["MACHINE-ARN"])
    version, definition = values["MACHINE-VERSION-ARN"], values["DEFINITION-SHA256"]
    caller = values["WRITER-ARN"]
    ops.require(machine == f"arn:aws:states:{ops.REGION}:{account}:stateMachine:{WORKFLOW}"
                and re.fullmatch(re.escape(machine) + r":[1-9][0-9]*", version)
                and re.fullmatch(ops.HEX_SHA, definition)
                and re.fullmatch(rf"arn:aws:(?:sts::{account}:assumed-role|iam::{account}:user)/[\w+=,.@/-]{{1,240}}", caller),
                "invalid approved immutable workflow or archive writer")
    course = core.RetirementTarget(account, commit)
    approval = Approval(course, args.run_id, values["LAUNCH-BY"], values["RELEASE-LABEL"], machine,
                        version, definition, caller)
    cutoff = _assert_lease_identity(approval)
    capture_start = _stamp(values["CAPTURE-START"], "capture start")
    capture_end = _stamp(values["CAPTURE-END"], "capture end")
    ops.require(capture_start < cutoff <= capture_end and capture_end - capture_start <= timedelta(hours=24),
                "approved capture interval must include the launch cutoff")
    alb = values["CAPTURE-ALB"]
    ops.require(alb == "none" or re.fullmatch(r"app/[A-Za-z0-9-]{1,32}/[a-f0-9]{16}", alb),
                "invalid approved CloudWatch load balancer dimension")
    outcomes = values["OUTCOMES"].split(",")
    ops.require(len(outcomes) == len(set(outcomes)) and set(outcomes) <= set(OUTCOMES),
                "approved run outcomes are invalid")
    ops.require(re.fullmatch(r"[1-9][0-9]{0,4}", values["WATCH-SECONDS"]), "invalid approved watch duration")
    max_watch = int(values["WATCH-SECONDS"])
    ops.require(0 <= args.watch_seconds <= max_watch <= 36_000, "watch duration exceeds the approved bound")
    balance = ops.usd(raw["BUDGET-REMAINING-USD"])
    ops.require(ops.usd("0.003") <= ops.usd(values["COST-ESTIMATE-USD"]) <= balance,
                "window retirement estimate must cover capture and fit the remaining budget")
    capture_digest = raw["APPROVED-DASHBOARD-CAPTURE-SHA256"]
    ops.require(re.fullmatch(ops.HEX_SHA, capture_digest), "invalid signed camera configuration")
    extra_sha = values["EXTRA-EVIDENCE-SHA256"]
    ops.require((extra_sha == "none") == (args.extra_evidence_spec is None),
                "success evidence selection must match the human gate")
    extra = () if extra_sha == "none" else _extra_spec(readback._verified_file(
        args.extra_evidence_spec, extra_sha, "success evidence selection",
    ))
    archive_bucket = f"{core.COURSE_NAME}-{account}-{ops.REGION}-report"
    ops.require(values["ARCHIVE-BUCKET"] == archive_bucket and values["ARCHIVE-PREFIX"] == "windows",
                "window archive must use the protected course report prefix")
    backend_key = values["BACKEND-KMS-ARN"]
    protected = core.ProtectedResources(archive_bucket, values["ARCHIVE-KMS-ARN"], values["BACKEND-BUCKET"],
                                        values["BACKEND-STATE-KEY"], None if backend_key == "none" else backend_key)
    core._validate_protected(account, protected)
    ops.require(args.plan.suffix == ".tfplan" and args.receipt.suffix == ".json", "expected plan and receipt paths")
    plan, backend = directory / "approved.tfplan", directory / "backend.hcl"
    plan_sha = values["PLAN-SHA256"]
    readback._verified_file(args.plan, plan_sha, "saved window plan", max_bytes=readback.PLAN_LIMIT, copy_to=plan)
    backend_data = readback._verified_file(args.backend_config, values["BACKEND-SHA256"], "backend file", copy_to=backend)
    signed_backend = readback._backend_identity(backend_data, account, protected)
    readback._verify_embedded_backend(plan, signed_backend)
    dashboard_hashes = directory / "approved-dashboard-hashes.json"
    dashboard_bytes = readback._verified_file(args.dashboard_hashes, values["DASHBOARD-HASHES-SHA256"],
                                               "dashboard hashes", copy_to=dashboard_hashes)
    expected_dashboards = release_tools.json_object(dashboard_bytes, "approved dashboard definition digests")
    ops.require(set(expected_dashboards) == DASHBOARD_NAMES
                and all(release_tools.matches(ops.HEX_SHA, digest) for digest in expected_dashboards.values()),
                "approved dashboard digests must cover exactly the three course dashboards")
    archive = ops.ROOT / "scripts/target/evidence" / commit / args.run_id
    loader = _loader_pins(account, values, args.loader_evidence.resolve())
    return Request(approval, plan, backend, plan_sha, protected, values["ARCHIVE-PREFIX"], archive,
                   args.watch_seconds, frozenset(outcomes), values["CAPTURE-START"], values["CAPTURE-END"],
                   args.human_gate, None if alb == "none" else alb, args.reconcile, capture_digest, extra,
                   dashboard_hashes, loader)


def review_actions(document):
    """Select only address and action names from the validated saved plan."""
    return [{"address": item["address"], "actions": item["change"]["actions"]}
            for item in sorted(document["resource_changes"], key=lambda row: row["address"])]


RETIRE_VAR_FILE_LIMIT = 256 * 1024
IMAGE_PINS = {"runtime_image_git_sha": ops.HEX_COMMIT, "runtime_image_digest": ops.IMAGE_DIGEST}
TFVARS_NAME = re.compile(r"(?m)^[ \t]*([A-Za-z_][A-Za-z0-9_-]*)[ \t]*=(?!=)")


def _tfvars_top_level(text):
    """Map each top-level `name = value` of a plain tfvars file to its value text.

    Comments are dropped and nested object keys are skipped; heredocs, string templates,
    unbalanced brackets and repeated names are refused, so an unreadable file fails closed.
    """
    unreadable = "retire --var-file must be plain tfvars assignments"
    kept, depths, depth, index = [], [], 0, 0
    while index < len(text):
        char = text[index]
        if char == '"':
            end = index + 1
            while end < len(text) and text[end] not in '"\n':
                ops.require(text[end:end + 2] not in ("${", "%{") and text[end:end + 2] != "\\\n", unreadable)
                end += 2 if text[end] == "\\" else 1
            ops.require(end < len(text) and text[end] == '"', unreadable)
            kept.append(text[index:end + 1])
            depths.extend([depth] * (end + 1 - index))
            index = end + 1
            continue
        if char == "#" or text.startswith("//", index):
            index = text.find("\n", index)
            index = len(text) if index < 0 else index
            continue
        if text.startswith("/*", index):
            end = text.find("*/", index + 2)
            ops.require(end >= 0, unreadable)
            kept.append(" ")
            depths.append(depth)
            index = end + 2
            continue
        ops.require(not text.startswith("<<", index), unreadable)
        if char in "}])":
            depth -= 1
            ops.require(depth >= 0, unreadable)
        depths.append(depth)
        kept.append(char)
        if char in "{[(":
            depth += 1
        index += 1
    ops.require(depth == 0, unreadable)
    clean = "".join(kept)
    names = [match for match in TFVARS_NAME.finditer(clean) if depths[match.start(1)] == 0]
    values = {}
    for number, match in enumerate(names):
        end = names[number + 1].start() if number + 1 < len(names) else len(clean)
        ops.require(match.group(1) not in values, unreadable)
        values[match.group(1)] = " ".join(clean[match.end():end].split())
    return values


def _require_retire_image_pins(var_file):
    """Refuse, before Terraform runs, a retire file that would drop the release image.

    `teardown-window.sh` passes only `--var-file`, while `plan.sh` passed both image pins by
    `-var`; without them the kept loader renders no policy and the services leave (P14-T21).
    """
    ops.require(var_file.is_file() and 0 < var_file.stat().st_size <= RETIRE_VAR_FILE_LIMIT,
                "expected a bounded regular retire --var-file")
    text = var_file.read_text(encoding="utf-8")
    if var_file.name.endswith(".json"):
        document = ops.parse_json(text, "retire --var-file")
        ops.require(isinstance(document, dict), "retire --var-file must be a JSON object")
        loader = document.get("runtime_neptune_loader") is not None
        services = document.get("runtime_desired_counts") not in (None, {})
        pins = {name: document.get(name) for name in IMAGE_PINS}
        literal = {name: isinstance(value, str) and re.fullmatch(IMAGE_PINS[name], value)
                   for name, value in pins.items()}
    else:
        values = _tfvars_top_level(text)
        loader = values.get("runtime_neptune_loader", "null") != "null"
        services = values.get("runtime_desired_counts", "null").replace(" ", "") not in ("null", "{}")
        pins = {name: values.get(name) for name in IMAGE_PINS}
        literal = {name: value is not None and re.fullmatch(rf'"{IMAGE_PINS[name]}"', value)
                   for name, value in pins.items()}
    if loader or services or any(value is not None for value in pins.values()):
        ops.require(all(literal.values()),
                    "retire --var-file must carry runtime_image_git_sha and runtime_image_digest of the "
                    "release while it keeps the Neptune loader or the ECS services "
                    "(teardown-window passes only --var-file)")


def save_window_plan(args, target):
    commit = release_tools.clean_commit()
    cost = ops.usd(args.cost_usd)
    approval = Approval(core.RetirementTarget(target.account, commit), args.run_id, args.launch_by, args.release)
    _assert_lease_identity(approval)
    plan, backend, var_file = (item.resolve() for item in (args.plan, args.backend_config, args.var_file))
    ops.require(plan.suffix == ".tfplan" and not plan.exists() and not ops.sidecar(plan).exists(),
                "expected a new window retirement plan path")
    _require_retire_image_pins(var_file)
    backend_sha, vars_sha = ops.sha256(backend), ops.sha256(var_file)
    target.identify()
    _init_backend(target, backend)
    target.tf("plan", "-input=false", "-lock-timeout=60s", f"-out={plan}", f"-var-file={var_file}",
              f"-var=aws_account_id={target.account}", f"-var=environment={target.environment}",
              timeout=600)
    document = ops.parse_json(target.tf("show", "-json", str(plan)), "saved window retirement plan")
    scope = inspect_plan(document, approval)
    expected = {"statefulDeletes": [asdict(item) for item in scope.deletions if item.address in {NEPTUNE, WRITER}],
                "actions": {"create": 0, "update": len(scope.updates), "delete": len(scope.deletions)},
                "deletions": [asdict(item) for item in scope.deletions],
                "capacityUpdates": [asdict(item) for item in scope.updates],
                "retainedDashboards": sorted(scope.dashboard_names), "iamChanges": [],
                "resourceActions": review_actions(document)}
    ops.step(f"window retirement plan {json.dumps(expected)}")
    ops.write_receipt(ops.sidecar(plan), {
        **asdict(approval.target), "schemaVersion": 1, "operation": "window-retirement", "runId": approval.run_id,
        "launchBy": approval.launch_by, "releaseLabel": approval.release, "planSha256": ops.sha256(plan),
        "backendSha256": backend_sha, "variablesSha256": vars_sha, "estimatedCostUsd": str(cost), "summary": expected,
    })


def parser():
    result = argparse.ArgumentParser(prog="teardown-window.sh", description=__doc__)
    commands = result.add_subparsers(dest="action", required=True)
    planning = commands.add_parser("plan", help="save and inspect an exact window retirement plan")
    retiring = commands.add_parser("retire", help="archive, verify and dispatch the signed retirement plan")
    for command in (planning, retiring):
        command.add_argument("--environment", choices=("course",), required=True)
        for option in ("account", "profile", "run-id"):
            command.add_argument(f"--{option}", required=True)
        for option in ("plan", "backend-config"):
            command.add_argument(f"--{option}", required=True, type=Path)
    for option in ("launch-by", "cost-usd"):
        planning.add_argument(f"--{option}", required=True)
    planning.add_argument("--release", choices=tuple(ops.PIPELINE_RELEASES.values()), required=True)
    planning.add_argument("--var-file", required=True, type=Path)
    retiring.add_argument("--human-gate", required=True)
    retiring.add_argument("--receipt", required=True, type=Path)
    retiring.add_argument("--watch-seconds", required=True, type=int)
    retiring.add_argument("--dashboard-hashes", required=True, type=Path)
    retiring.add_argument("--loader-evidence", required=True, type=Path,
                          help="launcher receipt for the pinned one-shot loader, or its no-launch receipt")
    retiring.add_argument("--reconcile", action="store_true", help="verify an existing attempt without cloud writes")
    retiring.add_argument("--extra-evidence-spec", type=Path, help="approved receipt list for successful full windows")
    return result


def main(argv=None):
    args = parser().parse_args(argv)
    try:
        target = _quiet_target(args)
        if args.action == "plan":
            save_window_plan(args, target)
        else:
            with TemporaryDirectory(prefix="scholarchain-window-") as scratch:
                directory = Path(scratch).resolve()
                request = read_request(args, target, directory)
                staged = directory / "archive"
                staged.mkdir()
                with readback._reserve_receipts(args.receipt) as outputs:
                    retire(request, AwsWindowProvider(args, request.approval), staged, outputs)
    except (ops.OperationError, core.RetirementError, release_tools.ReleaseError) as error:
        print(f"==> window retirement held: {error}", file=sys.stderr)
        return 1
    except (AttributeError, KeyError, OSError, TypeError, ValueError):
        print("==> window retirement held: invalid or unavailable response or artifact", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
