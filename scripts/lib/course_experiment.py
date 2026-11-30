"""Execute one explicitly approved, fixed-capacity Hadoop or Spark experiment stage.

A manifest whose mode is a Phase 15 window mode (course_window.MODES) is dispatched to
course_window.py under the same committed-manifest and human-gate approval.
"""

import argparse
import base64
from contextlib import contextmanager
from datetime import datetime, timezone
import hashlib
import os
from pathlib import Path
import re
import secrets
import sys
from tempfile import TemporaryDirectory
import time

if __package__:
    from . import phase12_ops as ops, release_tools as release
else:
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    import phase12_ops as ops
    import release_tools as release


EXPERIMENT_GATE = "docs/agent-runs/phase-15/human-gate.md"
APPROVED_MANIFESTS = "docs/agent-runs/phase-15/approved"
GATE_FIELD = "APPROVED-EXPERIMENT-MANIFEST-SHA256"
EMR_CREATE = "arn:aws:states:::elasticmapreduce:createCluster"
EMR_TERMINATE = "arn:aws:states:::elasticmapreduce:terminateCluster.sync"
EMR_STEP = "arn:aws:states:::elasticmapreduce:addStep.sync"
EMR_DESCRIBE = "arn:aws:states:::aws-sdk:emr:describeCluster"
CLUSTER_REFERENCE = "{% $clusterId %}"
STAGE_TASKS = {
    EMR_TERMINATE, EMR_STEP, EMR_DESCRIBE, "arn:aws:states:::aws-sdk:s3:headObject",
    "arn:aws:states:::aws-sdk:s3:listObjectsV2", "arn:aws:states:::aws-sdk:sfn:describeExecution",
    "arn:aws:states:::aws-sdk:ssm:getParameter",
}
SHA = ops.HEX_SHA
MAX_MANIFEST_BYTES = 64 * 1024
MAX_PLAN_BYTES = 64 * 1024 * 1024
MAX_RECEIPT_BYTES = 128 * 1024
STAGE_APPLICATION = {"hadoop-j09": "Hadoop", "spark-j09": "Spark"}
INSTANCE_TYPES = {"m5.xlarge", "m6g.xlarge"}
# A, the integrated run and B's Hadoop stage keep the fixed On-Demand pair. Only B's burst Spark
# stage may add Spot task nodes, under exactly the managed-scaling bounds Terraform renders
# (emr.tf pipeline_scaling), because Hadoop's single reducer cannot use them.
EXPERIMENTS = ("A", "B", "integrated")
FIXED_PAIR = {"primaryOnDemand": 1, "coreOnDemand": 1, "spotTasks": 0}
BURST = {"primaryOnDemand": 1, "coreOnDemand": 1, "spotTasks": 2}
# The explicit, initially empty Spot TASK group that managed scaling grows (workflow.tf SpotTask).
SPOT_TASK_GROUP = {"Name": "SpotTask", "InstanceRole": "TASK", "Market": "SPOT", "InstanceCount": 0}
BURST_SCALING = {"UnitType": "Instances", "MinimumCapacityUnits": 1, "MaximumCapacityUnits": 3,
                 "MaximumCoreCapacityUnits": 1, "MaximumOnDemandCapacityUnits": 1}
# The longest single execution window (the burst Spark stage, emr.tf) and Hadoop's input ceiling.
MAX_WORKFLOW_SECONDS = 10800
MAX_INPUT_BYTES = 512 * 1024 * 1024
SAMPLE_INPUT_BYTES = 12587
TERMINATE_STATES = {"TerminateSucceeded", "TerminateFailed"}
WINDOW_STATES = {"DescribeWindowExecution", "ReadWindowVersion", "VerifyWindowVersion"}
X_RAY_TRACE = r"Root=1-[a-f0-9]{8}-[a-f0-9]{24};Parent=[a-f0-9]{16};Sampled=0"
ASSET_CHECK = (
    r"\{% \$states\.input\.ContentLength > 0 and \$states\.input\.ContentLength <= "
    r"(72|1048576|134217728) and \$states\.input\.ChecksumType = 'FULL_OBJECT' "
    r"and \$states\.input\.ChecksumSHA256 = '[A-Za-z0-9+/]{43}=' %\}"
)


def burst_stage(manifest):
    return manifest["experimentId"] == "B" and manifest["mode"] == "spark-j09"


def capacity(manifest):
    return BURST if burst_stage(manifest) else FIXED_PAIR


def window_module():
    if __package__:
        from . import course_window
    else:
        import course_window
    return course_window


def fields(document, keys, label):
    ops.require(isinstance(document, dict) and document.keys() == set(keys.split()),
                f"unexpected {label} fields")
    return document


def local_path(path):
    return Path(os.path.abspath(path))


def utc_stamp():
    return datetime.now(timezone.utc).isoformat(timespec="microseconds").replace("+00:00", "Z")


def new_launch_trace():
    epoch = int(time.time())
    return f"Root=1-{epoch:08x}-{secrets.token_hex(12)};Parent={secrets.token_hex(8)};Sampled=0"


def validate(data):
    document = release.json_object(data, "experiment manifest")
    window = window_module()
    if isinstance(document, dict) and document.get("mode") in window.MODES:
        return window.validate(document)
    manifest = fields(document,
                      "schemaVersion state experimentId mode commit region environment account profile "
                      "runId stateMachineArn dataset limits planSha256 deploymentReceiptSha256", "manifest")
    ops.require(type(manifest["schemaVersion"]) is int and manifest["schemaVersion"] == 1
                and manifest["state"] == "APPROVED", "expected an approved stage manifest version 1")
    ops.require(manifest["experimentId"] in EXPERIMENTS
                and isinstance(manifest["mode"], str) and manifest["mode"] in STAGE_APPLICATION,
                "expected a bounded Hadoop or Spark experiment stage")
    ops.require(manifest["region"] == ops.REGION and manifest["environment"] == "course"
                and release.matches(r"[0-9]{12}", manifest["account"])
                and release.matches(r"[A-Za-z0-9_+=,.@-]{1,128}", manifest["profile"]),
                "invalid experiment account, profile, environment or region")
    arn = (f"arn:aws:states:{ops.REGION}:{manifest['account']}"
           ":stateMachine:scholarchain-course-bounded-pipeline")
    ops.require(manifest["stateMachineArn"] == arn and release.matches(ops.RUN_ID, manifest["runId"])
                and release.matches(ops.HEX_COMMIT, manifest["commit"])
                and all(release.matches(SHA, manifest[key])
                        for key in ("planSha256", "deploymentReceiptSha256")),
                "invalid experiment run, release or approved input identity")
    dataset = fields(manifest["dataset"], "snapshot inputSha256", "dataset")
    ops.require(release.matches(r"[A-Za-z0-9][A-Za-z0-9._-]{0,79}", dataset["snapshot"])
                and release.matches(SHA, dataset["inputSha256"]), "invalid dataset snapshot or digest")
    limits = fields(manifest["limits"], "instanceType workflowSeconds pollSeconds maxCostUsd", "limits")
    ops.require(isinstance(limits["instanceType"], str) and limits["instanceType"] in INSTANCE_TYPES
                and type(limits["workflowSeconds"]) is int and type(limits["pollSeconds"]) is int
                and 60 <= limits["workflowSeconds"] <= min(MAX_WORKFLOW_SECONDS, limits["pollSeconds"])
                and limits["pollSeconds"] <= MAX_WORKFLOW_SECONDS + ops.PIPELINE_READBACK_SECONDS
                and (limits["pollSeconds"] <= limits["workflowSeconds"] + ops.PIPELINE_READBACK_SECONDS
                     or limits["pollSeconds"] <= 3900),
                "experiment capacity or time limit is outside the supported bounds")
    ops.require(release.matches(r"[0-9]{1,2}(\.[0-9]{1,2})?", limits["maxCostUsd"])
                and 0 < ops.usd(limits["maxCostUsd"]), "expected a positive cost limit up to $25 in cents")
    return manifest


@contextmanager
def clean_git_environment():
    inherited = {name: value for name, value in os.environ.items() if name.startswith("GIT_")}
    for name in inherited:
        del os.environ[name]
    try:
        yield
    finally:
        os.environ.update(inherited)


def verified_copy(path, destination, expected, maximum, label):
    item = release.inventory_file(local_path(path), destination, maximum=maximum)
    ops.require(item["sha256"] == expected, f"{label} differs from the signed experiment manifest")
    destination.chmod(0o400)


def approval_snapshot(manifest, data, digest):
    commit = ops.git("rev-parse", "refs/heads/main^{commit}")
    ops.require(release.matches(ops.HEX_COMMIT, commit), "local main has no full Git commit SHA")
    ops.git("merge-base", "--is-ancestor", manifest["commit"], commit)
    path = f"{APPROVED_MANIFESTS}/{manifest['runId']}.json"
    entry = ops.git("ls-tree", commit, "--", path)
    blob = re.fullmatch(r"100644 blob ([a-f0-9]{40}|[a-f0-9]{64})\t" + re.escape(path), entry)
    ops.require(blob is not None, "experiment manifest is not a committed regular file on approved main")
    oid = blob[1]
    algorithm = "sha1" if len(oid) == 40 else "sha256"
    header = f"blob {len(data)}\0".encode("ascii")
    local_oid = hashlib.new(algorithm, header + data, usedforsecurity=False).hexdigest()
    ops.require(oid == local_oid, "exact experiment manifest bytes differ from approved main")
    gate = ops.gate_fields(EXPERIMENT_GATE, GATE_FIELD, gate_commit=commit)
    ops.require(gate[GATE_FIELD] == digest, "human gate does not approve this exact experiment manifest")
    return commit


def check_stage_binding(manifest, approved):
    binding = ops.pipeline_binding(approved.get("binding"), manifest["commit"])
    dataset, mode = manifest["dataset"], manifest["mode"]
    ops.require(binding is not None and binding["mode"] == mode
                and binding["snapshotLabel"] == dataset["snapshot"],
                "experiment stage or snapshot differs from the approved deployment")
    # A larger Hadoop input signs its own digest in the binding; an older binding pins the sample.
    expected = (binding.get("sourceSha256", ops.HADOOP_SOURCE_SHA) if mode == "hadoop-j09"
                else binding["inputInventorySha256"])
    ops.require(dataset["inputSha256"] == expected, "experiment input digest differs from the approved stage")


def check_single_cluster(states):
    scopes = [states]
    for scope in scopes:
        for name, state in scope.items():
            kind = state.get("Type")
            allow_create = scope is states and name == "CreateCluster"
            assignment_sites = [] if allow_create else [state]
            assignment_sites.extend(rule for field in ("Choices", "Catch") for rule in state.get(field, ()))
            ops.require(all("clusterId" not in site.get("Assign", {}) for site in assignment_sites),
                        "approved workflow can replace the created EMR cluster identity")
            if kind == "Task" and not allow_create:
                ops.require(state.get("Resource") in STAGE_TASKS,
                            "approved stage contains an additional or unsupported task")
                if state["Resource"] in {EMR_STEP, EMR_DESCRIBE, EMR_TERMINATE}:
                    ops.require(state.get("Arguments", {}).get("ClusterId") == CLUSTER_REFERENCE,
                                "approved EMR task does not use the created cluster")
            elif kind == "Parallel":
                scopes.extend(branch["States"] for branch in state["Branches"])
            else:
                ops.require(kind in {"Task", "Choice", "Pass", "Wait", "Fail", "Succeed"},
                            "approved stage contains an unsupported state type")

        for state in scope.values():
            routes = state_routes(state)
            ops.require(routes <= scope.keys(), "approved workflow has an unresolved transition")
            if state.get("End") is True or state.get("Type") in {"Fail", "Succeed"}:
                ops.require(not routes, "approved workflow declares both a terminal and a transition")


def state_routes(state):
    direct = {state[key] for key in ("Next", "Default") if key in state}
    return direct.union(row["Next"] for field in ("Choices", "Catch") for row in state.get(field, ()))


def reachable(states, start, excluded=()):
    pending, visited = [start], set()
    while pending:
        name = pending.pop()
        if name in visited or name in excluded:
            continue
        visited.add(name)
        pending.extend(state_routes(states[name]))
    return visited


def rejects_to(state, destination):
    return state.get("Catch") == [{"ErrorEquals": ["States.ALL"], "Next": destination}]


def check_assets(states, hadoop):
    parallel = states["CheckReleaseArtifacts"]
    ops.require(parallel.get("Type") == "Parallel" and parallel.get("Next") == "CreateCluster"
                and rejects_to(parallel, "InvalidInput") and len(parallel["Branches"]) == (3 if hadoop else 2),
                "approved workflow can bypass release artifact checks")
    # State names are unique machine-wide, so branch i names its four states with suffix i.
    for index, branch in enumerate(parallel["Branches"]):
        scope = branch.get("States", {})
        names = [f"{stem}{index}" for stem in ("HeadAsset", "VerifyAsset", "VerifiedAsset", "InvalidAsset")]
        head, check, verified, invalid = (scope.get(name, {}) for name in names)
        choices = check.get("Choices", [])
        ops.require(branch.get("StartAt") == names[0] and head.get("Type") == "Task"
                    and head.get("Resource") == "arn:aws:states:::aws-sdk:s3:headObject"
                    and head.get("Arguments", {}).get("ChecksumMode") == "ENABLED"
                    and state_routes(head) == {names[1]} and check.get("Type") == "Choice"
                    and len(choices) == 1 and release.matches(ASSET_CHECK, choices[0].get("Condition"))
                    and choices[0].get("Next") == names[2] and check.get("Default") == names[3]
                    and verified.get("Type") == "Succeed" and invalid.get("Type") == "Fail"
                    and not state_routes(verified) and not state_routes(invalid),
                    "approved workflow lacks bounded artifact checksum enforcement")


def check_window_guard(states, manifest):
    machine, run_id = manifest["stateMachineArn"], manifest["runId"]
    prefix = machine.rsplit(":", 1)[-1].removesuffix("-bounded-pipeline")
    create = states["CreateCluster"]
    tags = [tag for tag in create["Arguments"].get("Tags", []) if tag.get("Key") == "ScholarChainRun"]
    validate = states["ValidateRequest"]
    if not tags and not WINDOW_STATES.intersection(states):
        ops.require(state_routes(validate) == {"UseRequest", "InvalidRequest"},
                    "approved ordinary workflow has unexpected admission routes")
        return False

    expected_start = (
        "{% $type($states.input) = 'object' and $count($keys($states.input)) = 1 "
        "and $type($states.input.runId) = 'string' "
        "and $contains($string($states.input.runId), /^[a-z0-9][a-z0-9-]{0,47}$/) "
        f"and $states.input.runId = '{run_id}' and $states.context.Execution.Name = '{run_id}' "
        "and $toMillis($states.context.Execution.StartTime) < $toMillis('"
    )
    deadline = r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z"
    choices = validate.get("Choices", [])
    condition = choices[0].get("Condition") if len(choices) == 1 else None
    cutoff = re.fullmatch(re.escape(expected_start) + f"({deadline})" + re.escape("') %}"),
                          condition) if isinstance(condition, str) else None
    ops.require(cutoff is not None and validate.get("Default") == "InvalidRequest"
                and state_routes(validate) == {"DescribeWindowExecution", "InvalidRequest"}
                and tags == [{"Key": "ScholarChainRun", "Value": run_id}],
                "approved window does not enforce the signed run and launch cutoff")
    ops.emr_end_time(cutoff[1], "window launch cutoff")
    expected_verify = (
        "{% $windowExecution.ExecutionArn = $states.context.Execution.Id "
        "and $windowExecution.Name = $states.context.Execution.Name "
        f"and $windowExecution.StateMachineArn = '{machine}' and $windowExecution.Status = 'RUNNING' "
        "and ($not($exists($windowExecution.StateMachineAliasArn)) "
        "or $type($windowExecution.StateMachineAliasArn) = 'null') "
        "and ($type($windowExecution.StateMachineVersionArn) = 'string' ? "
        f"$contains($windowExecution.StateMachineVersionArn, /^{machine}:[1-9][0-9]*$/) : false) "
        "and $windowExecution.StateMachineVersionArn = $approvedWindowVersion %}"
    )
    describe = states["DescribeWindowExecution"]
    pointer = states["ReadWindowVersion"]
    verify = states["VerifyWindowVersion"]
    ops.require(describe.get("Type") == "Task"
                and describe.get("Resource") == "arn:aws:states:::aws-sdk:sfn:describeExecution"
                and describe.get("Arguments") == {"ExecutionArn": "{% $states.context.Execution.Id %}",
                                                   "IncludedData": "METADATA_ONLY"}
                and describe.get("Assign") == {"windowExecution": "{% $states.result %}"}
                and describe.get("Output") == "{% $states.input %}"
                and describe.get("Next") == "ReadWindowVersion" and rejects_to(describe, "WindowAdmissionUnavailable"),
                "approved window lacks the exact execution identity guard")
    ops.require(pointer.get("Type") == "Task" and pointer.get("Resource") == "arn:aws:states:::aws-sdk:ssm:getParameter"
                and pointer.get("Arguments") == {"Name": f"/{prefix}/pipeline/window-version",
                                                 "WithDecryption": False}
                and pointer.get("Assign") == {"approvedWindowVersion": (
                    "{% $exists($states.result.Parameter.Value) ? $states.result.Parameter.Value : '' %}"
                )}
                and pointer.get("Output") == "{% $states.input %}"
                and pointer.get("Next") == "VerifyWindowVersion" and rejects_to(pointer, "WindowAdmissionUnavailable"),
                "approved window does not read the exact version pointer")
    ops.require(verify == {"Type": "Choice", "Choices": [{"Condition": expected_verify, "Next": "UseRequest"}],
                           "Default": "UnapprovedWindowVersion"}
                and all(states[name] == {"Type": "Fail", "Error": name}
                        for name in ("WindowAdmissionUnavailable", "UnapprovedWindowVersion")),
                "approved window does not reject a nonmatching workflow version")
    return True


def check_stage_routes(states, manifest):
    hadoop = manifest["mode"] == "hadoop-j09"
    start = "ValidateRequest"
    create = states["CreateCluster"]
    ops.require(start in states and states[start].get("Type") == "Choice"
                and "CreateCluster" in reachable(states, start), "cluster creation is unreachable from approval")
    preflight_start = "HeadBoundedInput" if hadoop else "CheckReleaseArtifacts"
    ops.require(states["UseRequest"].get("Type") == "Pass"
                and state_routes(states["UseRequest"]) == {preflight_start}
                and "ReportSuccess" not in reachable(states, start, {"CreateCluster"}),
                "approved workflow can report success without completing the stage")
    required = ["UseRequest", "CheckReleaseArtifacts"]
    if hadoop:
        required += ["HeadBoundedInput", "CheckInputSize"]
        head = states["HeadBoundedInput"]
        ops.require(head.get("Resource") == "arn:aws:states:::aws-sdk:s3:headObject"
                    and head.get("Arguments", {}).get("ChecksumMode") == "ENABLED"
                    and head.get("Next") == "CheckInputSize" and rejects_to(head, "InvalidInput"),
                    "approved Hadoop input checksum check is disconnected")
    if check_window_guard(states, manifest):
        required += sorted(WINDOW_STATES)
    ops.require(all("CreateCluster" not in reachable(states, start, {name}) for name in required),
                "cluster creation can bypass prerequisites")
    check_assets(states, hadoop)

    ops.require(create.get("Next") == "DescribeCluster" and rejects_to(create, "CreationUnconfirmed")
                and states["CreationUnconfirmed"].get("Type") == "Fail"
                and not state_routes(states["CreationUnconfirmed"]), "cluster creation has an unsafe exit")
    after = "DescribeCluster"
    active = reachable(states, after)
    terminals = {name for name in active if not state_routes(states[name])}
    ops.require("CreateCluster" not in active
                and terminals == {"ReportSuccess", "PipelineFailed", "CleanupUnconfirmed"}
                and not terminals.intersection(reachable(states, after, TERMINATE_STATES)),
                "a post-creation terminal route bypasses EMR termination")
    for name in active - TERMINATE_STATES:
        state = states[name]
        if state.get("Type") == "Task":
            ops.require(rejects_to(state, "TerminateFailed"), "a post-creation task can fail outside cleanup")
        elif state.get("Type") == "Choice":
            ops.require(state.get("Default") == "TerminateFailed", "a post-creation choice can bypass cleanup")
        else:
            ops.require(state.get("Type") in {"Pass", "Wait", "Fail"}, "unexpected state after cluster creation")
    proof_states = ("RunBoundedHadoop", "HeadPublicationSeal", "CheckPublicationSeal") if hadoop else (
        "RunSpark", "ListSparkExports", "CheckSparkExport", "RecordSparkExport", "HeadSparkSeal", "CheckSparkSeal",
    )
    ops.require(all("ReportSuccess" not in reachable(states, after, {name}) for name in proof_states),
                "successful result can bypass stage work or its publication proof")
    ops.require(states["ReportSuccess"].get("End") is True
                and all(states[name].get("Type") == "Fail" for name in ("PipelineFailed", "CleanupUnconfirmed")),
                "approved workflow has invalid terminal outcome states")


def scaling_matches(cluster, manifest):
    """Only B's burst Spark stage has a scaling policy, with exactly the approved Spot bounds."""
    if not burst_stage(manifest):
        return "ManagedScalingPolicy" not in cluster
    return cluster.get("ManagedScalingPolicy") == {"ComputeLimits": BURST_SCALING}


def input_pin_matches(choice, manifest):
    """The size check must pin the signed digest, an exact byte count and (larger input) its bound."""
    pin = base64.b64encode(bytes.fromhex(manifest["dataset"]["inputSha256"])).decode("ascii")
    suffix = f"and $states.input.ChecksumType = 'FULL_OBJECT' and $states.input.ChecksumSHA256 = '{pin}' %}}"
    if len(choice.get("Choices", ())) != 1 or choice.get("Default") != "InvalidInput":
        return False
    condition, route = choice["Choices"][0].get("Condition"), choice["Choices"][0].get("Next")
    if route != "CheckReleaseArtifacts" or not isinstance(condition, str):
        return False
    if manifest["dataset"]["inputSha256"] == ops.HADOOP_SOURCE_SHA:
        return condition == f"{{% $states.input.ContentLength = {SAMPLE_INPUT_BYTES} {suffix}"
    found = re.fullmatch(r"\{% \$states\.input\.ContentLength = ([1-9][0-9]{0,9}) "
                         r"and \$states\.input\.ContentLength <= ([1-9][0-9]{0,9}) (.*)", condition)
    return (found is not None and found[3] == suffix and int(found[1]) <= int(found[2]) <= MAX_INPUT_BYTES)


def check_fixed_capacity(definition, manifest):
    states = definition["States"]
    create = states.get("CreateCluster", {})
    cluster = create.get("Arguments", {})
    instances = cluster.get("Instances", {})
    dimensions = manifest["limits"]
    size = definition.get("TimeoutSeconds")
    ops.require(definition.get("StartAt") == "ValidateRequest" and type(size) is int
                and 0 < size <= dimensions["workflowSeconds"], "approved workflow exceeds the signed time limit")
    ops.require(create.get("Resource") == EMR_CREATE and create.get("Type") == "Task" and "Retry" not in create
                and create.get("Assign") == {"clusterId": "{% $states.result.ClusterId %}"}
                and create.get("Output") == "{% $states.result %}"
                and cluster.get("Applications") == [{"Name": STAGE_APPLICATION[manifest["mode"]]}]
                and cluster.get("ReleaseLabel") == ops.PIPELINE_RELEASES[manifest["mode"]]
                and cluster.get("AutoTerminationPolicy") == {"IdleTimeout": 300}
                and cluster.get("StepConcurrencyLevel") == 1 and scaling_matches(cluster, manifest)
                and "BootstrapActions" not in cluster and "InstanceFleets" not in instances
                and instances.get("TerminationProtected") is False,
                "approved workflow does not enforce the baseline EMR and termination bounds")
    groups = instances.get("InstanceGroups")
    burst = burst_stage(manifest)
    ops.require(isinstance(groups, list) and len(groups) == (3 if burst else 2),
                "expected exactly the approved EMR instance groups")
    roles = []
    for group in groups:
        fields(group, "Name InstanceRole InstanceType InstanceCount Market", "instance group")
        ops.require(group["InstanceType"] == dimensions["instanceType"]
                    and group["InstanceRole"] in ("MASTER", "CORE", "TASK"),
                    "approved workflow exceeds the signed fixed instance limits")
        if group["InstanceRole"] == "TASK":
            # Only B's burst Spark stage has a task group, Spot and starting empty so scaling alone grows it.
            ops.require(burst and type(group["InstanceCount"]) is int
                        and group == {**SPOT_TASK_GROUP, "InstanceType": dimensions["instanceType"]},
                        "approved workflow exceeds the signed fixed instance limits")
        else:
            ops.require(type(group["InstanceCount"]) is int and group["InstanceCount"] == 1
                        and group["Market"] == "ON_DEMAND", "approved workflow exceeds the signed fixed instance limits")
        roles.append(group["InstanceRole"])
    ops.require(sorted(roles) == sorted(["MASTER", "CORE"] + (["TASK"] if burst else [])),
                "expected one primary and one core instance" + (" and one Spot task group" if burst else ""))
    check_single_cluster(states)
    for state, destination in (("TerminateSucceeded", "ReportSuccess"), ("TerminateFailed", "PipelineFailed")):
        terminal = states.get(state, {})
        ops.require(terminal.get("Type") == "Task" and terminal.get("Resource") == EMR_TERMINATE
                    and terminal.get("Arguments") == {"ClusterId": CLUSTER_REFERENCE}
                    and terminal.get("Next") == destination and rejects_to(terminal, "CleanupUnconfirmed"),
                    "approved workflow is missing a bounded termination path")
    check_stage_routes(states, manifest)
    if manifest["mode"] == "hadoop-j09":
        ops.require(input_pin_matches(states.get("CheckInputSize", {}), manifest),
                    "approved Hadoop workflow does not pin the signed input bytes, bound and digest")


def evidence_path(path, payload):
    with path.open("xb") as output:
        output.write(payload)


def cloud_times(downstream):
    def stamp(key):
        value = downstream.get(key)
        return ops.emr_end_time(value, "pipeline execution time") if value is not None else None

    started, stopped = stamp("startedAt"), stamp("stoppedAt")
    ops.require(stopped is None or started is not None
                and datetime.fromisoformat(started) <= datetime.fromisoformat(stopped),
                "pipeline execution times are inconsistent")
    return started, stopped


def terminal_status(result, downstream, success):
    started, stopped = cloud_times(downstream)
    result.update(startedAt=started, endedAt=stopped)
    submission, status = downstream.get("submission"), downstream.get("status")
    if submission == "EXISTING":
        return "EXISTING_EXECUTION"
    if submission is not None or status in ("SUBMISSION_UNKNOWN", "AWAITING_VISIBILITY",
                                             "VISIBILITY_TIMEOUT", "POLL_TIMEOUT"):
        return "RECONCILE_REQUIRED"
    if success and status == downstream.get("awsStatus") == "SUCCEEDED":
        if started is None or stopped is None:
            return "RECONCILE_REQUIRED"
        observed_start = datetime.fromisoformat(result["attemptStartedAt"])
        observed_end = datetime.fromisoformat(result["attemptEndedAt"])
        if observed_start <= datetime.fromisoformat(started) <= datetime.fromisoformat(stopped) <= observed_end:
            return ("SUCCEEDED" if result["pipelineTraceHeader"] == result["attemptTraceHeader"]
                    else "UNATTRIBUTED_EXECUTION")
        return "RECONCILE_REQUIRED"
    return "FAILED"


def attempt_result(initial, directory, success, version):
    result = dict(initial, status="FAILED", attemptEndedAt=utc_stamp(), startedAt=None, endedAt=None,
                  pipelineStatus=None, pipelineSubmission=None, pipelineReceiptSha256=None, pipelineTraceHeader=None,
                  metricLocations=dict(initial["metricLocations"]))
    receipt = directory / "pipeline.json"
    if receipt.exists():
        try:
            data = release.limited_bytes(receipt, MAX_RECEIPT_BYTES)
            downstream = release.json_object(data, "pipeline result receipt")
            expected = {key: initial[key] for key in ("account", "commit", "environment", "region", "runId")}
            arn = initial["stateMachineArn"].replace(":stateMachine:", ":execution:") + ":" + initial["runId"]
            expected.update(stateMachineArn=initial["stateMachineArn"], stateMachineVersionArn=version,
                            executionArn=arn)
            ops.require(all(downstream.get(key) == value for key, value in expected.items()),
                        "pipeline receipt does not match the approved experiment")
            result["pipelineReceiptSha256"] = hashlib.sha256(data).hexdigest()
            status = downstream.get("status")
            if release.matches(r"[A-Z_]{1,40}", status):
                result["pipelineStatus"] = status
            if release.matches(r"[A-Z_]{1,40}", downstream.get("submission")):
                result["pipelineSubmission"] = downstream["submission"]
            if release.matches(X_RAY_TRACE, downstream.get("traceHeader")):
                result["pipelineTraceHeader"] = downstream["traceHeader"]
            report = downstream.get("output", {})
            if isinstance(report, dict):
                cluster = report.get("clusterId")
                if release.matches(r"j-[A-Za-z0-9]{1,64}", cluster):
                    result["metricLocations"]["emr"] = {
                        "namespace": "AWS/ElasticMapReduce", "dimensions": {"JobFlowId": cluster},
                    }
                for key, label in (("logUri", "logS3Uri"), ("manifestS3Uri", "runManifestS3Uri")):
                    if release.matches(r"s3://[a-z0-9.-]+/[^\s?#]{1,2000}", report.get(key)):
                        result["metricLocations"][label] = report[key]
            result["status"] = terminal_status(result, downstream, success)
        except (OSError, release.ReleaseError, ops.OperationError):
            # Preserve the independent pipeline file even if its contents cannot be verified here.
            pass
    evidence_path(directory / "result.json", release.encode_json(result))
    return result["status"]


def execute(args, data, manifest):
    window = window_module()
    if manifest["mode"] in window.MODES:
        return window.execute(args, data, manifest)
    ops.require(args.run_gate and args.plan and args.deployment_receipt,
                "execution requires --run-gate, --plan and --deployment-receipt")
    digest = hashlib.sha256(data).hexdigest()
    ops.require(release.clean_commit() == manifest["commit"], "experiment commit differs from the clean checkout")
    gate_commit = approval_snapshot(manifest, data, digest)
    output = release.path_below_target(
        release.ROOT / "scripts/target/experiments" / manifest["commit"] / manifest["runId"], durable=True,
    )
    with TemporaryDirectory(prefix="scholarchain-approved-stage-") as temporary:
        plan, deployed = Path(temporary) / "plan.tfplan", Path(temporary) / "deployment.json"
        verified_copy(args.plan, plan, manifest["planSha256"], MAX_PLAN_BYTES, "saved plan")
        verified_copy(args.deployment_receipt, deployed, manifest["deploymentReceiptSha256"],
                      MAX_RECEIPT_BYTES, "deployment receipt")
        run_args = argparse.Namespace(
            account=manifest["account"], profile=manifest["profile"], environment=manifest["environment"],
            run_id=manifest["runId"], state_machine_arn=manifest["stateMachineArn"], human_gate=args.run_gate,
            plan=plan, deployment_receipt=deployed, receipt=output / "pipeline.json", resume=False,
            wait_seconds=manifest["limits"]["pollSeconds"],
        )
        target = ops.Target(run_args)
        target.env.update(AWS_IGNORE_CONFIGURED_ENDPOINT_URLS="true", AWS_CLI_AUTO_PROMPT="off")
        approved, workflow = ops.approved_run(run_args, target, manifest["commit"], gate_commit=gate_commit)
        ops.require(ops.usd(approved["approvedLimitUsd"]) <= ops.usd(manifest["limits"]["maxCostUsd"]),
                    "approved pipeline run limit exceeds the signed experiment cost limit")
        check_stage_binding(manifest, workflow)
        version = workflow["versionArn"]
        ops.require(release.matches(re.escape(manifest["stateMachineArn"]) + r":[1-9][0-9]*", version),
                    "experiment deployment does not identify a numeric workflow version")
        output.mkdir(mode=0o700, parents=True, exist_ok=False)
        initial = {key: value for key, value in manifest.items() if key not in {"state", "limits"}}
        trace = new_launch_trace()
        initial.update(status="STARTED", attemptStartedAt=utc_stamp(), manifestSha256=digest, runGate=args.run_gate,
                       approvalGitCommit=gate_commit, attemptTraceHeader=trace,
                       limits={**manifest["limits"], **capacity(manifest), "clusterIdleSeconds": 300},
                       stateMachineVersionArn=version, approvedRun=approved, metricLocations={"workflow": {
                           "namespace": "AWS/States", "dimensions": {"StateMachineArn": manifest["stateMachineArn"]},
                       }})
        evidence_path(output / "manifest.json", data)
        evidence_path(output / "attempt.json", release.encode_json(initial))
        ops.step(f"approved experiment stage {manifest['experimentId']} {manifest['mode']} runId={manifest['runId']}")
        success = False
        try:
            target.identify()
            definition, proof = ops.workflow_definition(target, version, manifest["stateMachineArn"])
            ops.require(all(workflow.get(key) == value for key, value in proof.items()),
                        "effective immutable workflow differs from the approved experiment deployment")
            check_fixed_capacity(definition, manifest)
            ops.pipeline(run_args, target, gate_commit=gate_commit, launch_trace_header=trace)
            success = True
        finally:
            status = attempt_result(initial, output, success, version)
            ops.step(f"experiment stage evidence {output.relative_to(release.ROOT)}")
        ops.require(status == "SUCCEEDED", f"experiment stage did not attest a fresh success ({status})")


def main(argv=None):
    parser = argparse.ArgumentParser(prog="scripts/run-experiment.sh --course",
                                     description="Validate or run one approved experiment stage.", allow_abbrev=False)
    parser.add_argument("--manifest", type=Path, required=True)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--validate-only", action="store_true")
    mode.add_argument("--execute", action="store_true")
    parser.add_argument("--run-gate", help="separate phase human-gate.md on local main (EMR stages only)")
    parser.add_argument("--plan", type=Path)
    parser.add_argument("--deployment-receipt", type=Path,
                        help="the pipeline deployment receipt (EMR) or the window release receipt (live window modes)")
    args = parser.parse_args(argv)
    try:
        data = release.limited_bytes(local_path(args.manifest), MAX_MANIFEST_BYTES)
        manifest = validate(data)
        if args.validate_only:
            ops.require(not any((args.run_gate, args.plan, args.deployment_receipt)),
                        "execution options require --execute")
            ops.step(f"experiment manifest shape verified, human approval unchecked, SHA-256 {hashlib.sha256(data).hexdigest()}")
        else:
            with clean_git_environment():
                execute(args, data, manifest)
    except (ops.OperationError, release.ReleaseError) as error:
        print(f"==> experiment failed: {error}", file=sys.stderr)
        return 1
    except FileExistsError:
        print("==> experiment failed: existing attempt evidence, reconcile without relaunching", file=sys.stderr)
        return 1
    except (OSError, ValueError, KeyError, TypeError):
        print("==> experiment failed: invalid local input, response or evidence path", file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        print("==> experiment interrupted: reconcile the run before any further action", file=sys.stderr)
        return 130
    return 0


if __name__ == "__main__":
    sys.exit(main())
