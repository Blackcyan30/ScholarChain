"""Capture the three course dashboards for a separately approved release window.

AWS contracts: API_GetDashboard and API_GetMetricWidgetImage in the CloudWatch API
reference, plus CloudWatch-Metric-Widget-Structure in the monitoring user guide.
"""

import argparse
import ast
import base64
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from io import BytesIO
import hashlib
import json
import math
from pathlib import Path
import re
import sys
from tempfile import TemporaryDirectory
import time
from types import SimpleNamespace

from PIL import Image, ImageDraw, ImageFont

if __package__:
    from . import phase12_ops as ops, release_tools as release
else:
    import phase12_ops as ops
    import release_tools as release


NAMES = ("scholarchain-course", "scholarchain-course-pipeline", "scholarchain-course-elasticity")
COURSE_WORKFLOW = "scholarchain-course-bounded-pipeline"
MAX_COST = "0.003"
APPROVAL_FIELD = "APPROVED-DASHBOARD-CAPTURE-SHA256"
PROFILE = r"[A-Za-z0-9_+=,.@-]{1,128}"
ENDPOINT_ACCOUNT = r"[0-9]{12}"
CLUSTER = r"j-[A-Za-z0-9]{1,64}"
BALANCER = r"app/[A-Za-z0-9-]{1,32}/[a-f0-9]{16}"
UTC = r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z"
GRID_COLUMNS, GRID_ROWS = 24, 44
CELL_WIDTH, CELL_HEIGHT = 60, 64
HEADER_HEIGHT = 76
IMAGE_LIMIT = 4 * 1024 * 1024
METRIC_LIMIT = 50
WIDGET_LIMIT = 100_000
CAPTURE_SECONDS = 240
ATTEMPT = ".dashboard-capture-attempt.json"
METADATA = "capture-metadata.json"
IMAGE_SOURCE = "Dashboard composed from CloudWatch API widget PNGs and the returned dashboard layout."
METRIC_PROPERTIES = {"annotations", "legend", "liveData", "metrics", "period", "region", "stacked",
                     "stat", "theme", "title", "timezone", "view", "yAxis"}
ROW_OPTIONS = {"color", "expression", "id", "label", "period", "stat", "visible", "yAxis"}
ARITHMETIC = (ast.Expression, ast.BinOp, ast.UnaryOp, ast.Name, ast.Load, ast.Constant,
              ast.Add, ast.Sub, ast.Mult, ast.Div, ast.Pow, ast.UAdd, ast.USub, ast.Mod)
SELECTORS = {"LoadBalancer": "AWS/ApplicationELB", "JobFlowId": "AWS/ElasticMapReduce"}


@dataclass(frozen=True)
class CaptureRequest:
    commit: str
    account: str
    profile: str
    region: str
    run_id: str
    start: str
    end: str
    launch_by: str
    workflow_version: str
    dashboard_hashes: dict[str, str]
    balancer: str | None = None

    @property
    def machine(self):
        return f"arn:aws:states:{self.region}:{self.account}:stateMachine:{COURSE_WORKFLOW}"

    @property
    def execution(self):
        return f"arn:aws:states:{self.region}:{self.account}:execution:{COURSE_WORKFLOW}:{self.run_id}"

    def document(self):
        checkout = hashlib.sha256(str(release.ROOT).encode("utf-8")).hexdigest()
        return {"schemaVersion": 1, "operation": "capture-course-dashboards", "commit": self.commit,
                "checkoutSha256": checkout, "environment": "course", "account": self.account,
                "profile": self.profile,
                "region": self.region, "runId": self.run_id, "start": self.start, "end": self.end,
                "launchBy": self.launch_by, "workflowVersionArn": self.workflow_version,
                "dashboardBodySha256": self.dashboard_hashes, "loadBalancer": self.balancer,
                "emrFromTerminal": True, "maximumCostUsd": MAX_COST}

    def digest(self):
        return hashlib.sha256(release.encode_json(self.document())).hexdigest()


@dataclass(frozen=True)
class Widget:
    x: int
    y: int
    width: int
    height: int
    content: str | dict


def utc_now():
    return datetime.now(timezone.utc)


def timestamp(value):
    ops.require(release.matches(UTC, value), "expected a UTC timestamp YYYY-MM-DDTHH:MM:SSZ")
    try:
        return datetime.fromisoformat(value)
    except ValueError:
        raise ops.OperationError("invalid dashboard capture timestamp") from None


def definition_hash(body):
    return hashlib.sha256(release.encode_json(body)).hexdigest()


def read_dashboard_hashes(path):
    return release.json_object(release.limited_bytes(path.absolute()), "reviewed dashboard hashes")


def hash_definitions(directory):
    return {name: definition_hash(release.json_object(
        release.limited_bytes(directory.absolute() / f"{name}.json"), "reviewed dashboard definition",
    )) for name in NAMES}


def validate_request(request, now=None):
    ops.require(release.matches(ops.HEX_COMMIT, request.commit) and
                release.matches(ops.RUN_ID, request.run_id), "invalid capture commit or run identity")
    ops.require(release.matches(ENDPOINT_ACCOUNT, request.account) and
                release.matches(PROFILE, request.profile) and request.region == ops.REGION,
                "dashboard capture needs an explicit account, profile and us-east-2 region")
    ops.require(request.balancer is None or release.matches(BALANCER, request.balancer),
                "invalid load balancer dimension")
    ops.require(release.matches(re.escape(request.machine) + r":[1-9][0-9]*", request.workflow_version),
                "expected the numeric immutable course workflow version ARN")
    ops.require(isinstance(request.dashboard_hashes, dict) and set(request.dashboard_hashes) == set(NAMES)
                and all(release.matches(ops.HEX_SHA, digest) for digest in request.dashboard_hashes.values()),
                "reviewed dashboard hashes must cover the exact three course dashboard names")
    start, end = timestamp(request.start), timestamp(request.end)
    ops.require(timedelta(0) < end - start <= timedelta(days=1), "capture window must be within 24 hours")
    ops.require(start < timestamp(request.launch_by) <= end, "launch cutoff is outside the capture interval")
    ops.require(now is None or end <= now, "capture window has not ended")


def approved_capture(request, human_gate):
    fields = ops.gate_fields(human_gate, "APPROVED-COMMIT", "APPROVED-ENVIRONMENT",
                             APPROVAL_FIELD, "BUDGET-REMAINING-USD")
    ops.require(fields["APPROVED-COMMIT"] == request.commit and
                fields["APPROVED-ENVIRONMENT"] == "course" and
                fields[APPROVAL_FIELD] == request.digest() and
                ops.usd(fields["BUDGET-REMAINING-USD"]) >= ops.usd(MAX_COST),
                "human gate does not approve this dashboard capture and its maximum cost")


def validate_expression(expression, identifiers):
    try:
        ops.require(isinstance(expression, str) and 0 < len(expression) <= 300,
                    "invalid metric math expression")
        tree = ast.parse(expression, mode="eval")
    except (SyntaxError, ValueError):
        raise ops.OperationError("unsupported or unbounded metric math expression") from None
    ops.require(all(isinstance(node, ARITHMETIC) and
                    (not isinstance(node, ast.Name) or node.id in identifiers) and
                    (not isinstance(node, ast.Constant) or (type(node.value) in (int, float) and
                                                           math.isfinite(node.value)))
                    for node in ast.walk(tree)), "unsupported or unbounded metric math expression")


def metric_rows(rows, balancer, cluster):
    ops.require(isinstance(rows, list) and 0 < len(rows) <= METRIC_LIMIT,
                "metric widget must include explicit rows and no more than 50 rows")
    identifiers, expressions, rendered = set(), [], []
    for row in rows:
        ops.require(isinstance(row, list) and row, "invalid metric row")
        options = row[-1] if isinstance(row[-1], dict) else {}
        values = list(row[:-1] if isinstance(row[-1], dict) else row)
        ops.require(set(options) <= ROW_OPTIONS, "unsupported metric rendering option")
        if "id" in options:
            identifier = options["id"]
            ops.require(release.matches(r"[a-z][A-Za-z0-9_]*", identifier) and
                        identifier not in identifiers, "invalid or duplicate metric ID")
            identifiers.add(identifier)
        if "expression" in options:
            ops.require(not values, "a metric math row must contain only its options object")
            expressions.append((options["expression"], options.get("id")))
        else:
            ops.require(2 <= len(values) <= 62 and len(values) % 2 == 0 and
                        all(isinstance(value, str) and value not in ("", ".") for value in values),
                        "metric row needs a namespace, a metric and explicit dimension name/value pairs")
            keys = values[2::2]
            ops.require(len(set(keys)) == len(keys), "duplicate metric dimension")
            ops.require(values[0] != SELECTORS["JobFlowId"] or "JobFlowId" in keys,
                        "EMR metric must identify the verified run cluster dimension")
            for index, key in enumerate(keys, 1):
                if key not in SELECTORS:
                    continue
                ops.require(values[0] == SELECTORS[key], "metric dimension belongs to another namespace")
                selected = balancer if key == "LoadBalancer" else cluster
                dimension = values[2 * index + 1]
                pattern = BALANCER if key == "LoadBalancer" else CLUSTER
                ops.require(dimension == "unselected" or (release.matches(pattern, dimension) and
                            (selected == dimension or (key == "LoadBalancer" and selected is None))),
                            "metric dimension differs from the capture selector")
                if selected:
                    values[2 * index + 1] = selected
        rendered.append([*values, options] if options else values)
    for expression, identifier in expressions:
        validate_expression(expression, identifiers - {identifier})
    return rendered


def widget_json(chart):
    payload = json.dumps(chart, ensure_ascii=True, separators=(",", ":"))
    ops.require(len(payload) <= WIDGET_LIMIT, "CloudWatch widget request exceeds 100 KB")
    return payload


def plan_dashboard(body, request, terminal_cluster=None):
    widgets = body.get("widgets")
    ops.require(isinstance(widgets, list) and 0 < len(widgets) <= 100, "invalid dashboard widgets")
    occupied, planned, row_count = set(), [], 0
    for widget in widgets:
        ops.require(isinstance(widget, dict) and widget.get("type") in ("metric", "text"),
                    "unsupported dashboard widget type")
        x, y, w, h = (widget.get(key) for key in ("x", "y", "width", "height"))
        ops.require(all(type(value) is int for value in (x, y, w, h)) and
                    0 <= x < x + w <= GRID_COLUMNS and 0 <= y < y + h <= GRID_ROWS and
                    0 < w * CELL_WIDTH <= 2000 and 0 < h * CELL_HEIGHT <= 2000, "invalid widget grid")
        cells = {(column, row) for column in range(x, x + w) for row in range(y, y + h)}
        ops.require(not occupied.intersection(cells), "overlapping widget grid")
        occupied.update(cells)
        properties = widget.get("properties")
        ops.require(isinstance(properties, dict), "invalid widget properties")
        if widget["type"] == "text":
            note = properties.get("markdown")
            ops.require(set(properties) == {"markdown"} and isinstance(note, str) and
                        0 < len(note) <= 250 and not re.search(r"[`#*_<>\[\]\\]", note),
                        "unsupported dashboard text formatting")
            planned.append(Widget(x, y, w, h, note))
            continue
        ops.require(properties.get("region", ops.REGION) == ops.REGION, "incorrect metric widget region")
        ops.require(set(properties) <= METRIC_PROPERTIES and
                    properties.get("view", "timeSeries") in ("timeSeries", "bar", "pie") and
                    properties.get("liveData", False) is False, "unsupported metric widget view or properties")
        ops.require(isinstance(properties.get("title"), str) and properties["title"].strip(),
                    "metric widget needs its original title")
        rows = metric_rows(properties.get("metrics"), request.balancer, terminal_cluster)
        row_count += len(rows)
        ops.require(row_count <= METRIC_LIMIT, "dashboard requests more than 50 metric rows")
        chart = {**properties, "metrics": rows, "region": ops.REGION, "start": request.start, "end": request.end,
                 "width": w * CELL_WIDTH, "height": h * CELL_HEIGHT}
        widget_json(chart)
        planned.append(Widget(x, y, w, h, chart))
    ops.require(row_count > 0, "dashboard has no metric widgets to render")
    return planned, row_count


def widget_image(reply, size):
    value = reply.get("MetricWidgetImage") if isinstance(reply, dict) else None
    ops.require(isinstance(value, str) and 0 < len(value) <= 2 * IMAGE_LIMIT,
                "CloudWatch did not return a bounded widget bitmap")
    try:
        data = base64.b64decode(value, validate=True)
        ops.require(len(data) <= IMAGE_LIMIT, "CloudWatch widget bitmap exceeds the bound")
        with Image.open(BytesIO(data), formats=["PNG"]) as image:
            ops.require(image.size == size, "CloudWatch widget bitmap has wrong dimensions")
            image.verify()
        with Image.open(BytesIO(data), formats=["PNG"]) as image:
            return image.convert("RGBA")
    except (OSError, SyntaxError, ValueError, Image.DecompressionBombError):
        raise ops.OperationError("CloudWatch did not return a valid PNG widget bitmap") from None


def draw_note(canvas, widget):
    x, y = widget.x * CELL_WIDTH, HEADER_HEIGHT + widget.y * CELL_HEIGHT
    w, h = widget.width * CELL_WIDTH, widget.height * CELL_HEIGHT
    draw = ImageDraw.Draw(canvas)
    font = ImageFont.load_default(size=18)
    draw.rectangle((x, y, x + w - 1, y + h - 1), fill="#f2f5fa", outline="#d5dbea")
    lines, line = [], ""
    for word in widget.content.split():
        appended = f"{line} {word}".strip()
        if draw.textlength(appended, font=font) <= w - 28:
            line = appended
            continue
        ops.require(line and draw.textlength(word, font=font) <= w - 28,
                    "dashboard note does not fit its grid width")
        lines.append(line)
        line = word
    lines.append(line)
    ops.require(len(lines) * 23 + 24 <= h, "dashboard note does not fit its grid height")
    draw.multiline_text((x + 14, y + 12), "\n".join(lines), fill="#212b3e", font=font, spacing=6)


def dashboard_canvas(name, request, widgets):
    size = (GRID_COLUMNS * CELL_WIDTH, HEADER_HEIGHT + max(w.y + w.height for w in widgets) * CELL_HEIGHT)
    canvas = Image.new("RGB", size, "#e9edf4")
    draw = ImageDraw.Draw(canvas)
    draw.rectangle((0, 0, size[0], HEADER_HEIGHT - 1), fill="#17243b")
    draw.text((16, 9), name, fill="white", font=ImageFont.load_default(size=23))
    draw.text((16, 40), f"{request.start} to {request.end}   |   {IMAGE_SOURCE}",
              fill="#e1e7f2", font=ImageFont.load_default(size=16))
    for widget in widgets:
        if isinstance(widget.content, str):
            draw_note(canvas, widget)
    return canvas


def capture_source(request):
    path = release.ROOT / release.DURABLE_TARGET / "staging" / request.commit / request.run_id
    return release.path_below_target(path, durable=True)


def cloud_call(target, deadline, *args):
    timeout = min(25, int(deadline - time.monotonic()))
    ops.require(timeout > 0, "dashboard capture time limit expired")
    reply = target.aws(*args, timeout=timeout)
    ops.require(isinstance(reply, dict), "invalid AWS dashboard capture response")
    return reply


def capture_period_time(request, value, label):
    stamp = datetime.fromisoformat(ops.emr_end_time(value, label))
    ops.require(timestamp(request.start) <= stamp <= timestamp(request.end),
                f"{label} falls outside the signed capture interval")
    return stamp


def terminal_selection(request, source, proof_path):
    ops.require(proof_path is not None, "dashboard capture requires terminal proof of the approved run")
    path = release.path_below_target(proof_path, durable=True)
    ops.require(path == source / "run-window.json", "terminal proof must be staged with the approved run")
    data = release.limited_bytes(path)
    proof = release.json_object(data, "terminal run proof")
    expected = {"schemaVersion": 1, "account": request.account, "commit": request.commit, "environment": "course",
                "region": request.region, "runId": request.run_id, "executionArn": request.execution,
                "launchBy": request.launch_by}
    status, cluster = proof.get("awsStatus"), proof.get("clusterId")
    outcome = {"NEVER_STARTED": "not-started", "SUCCEEDED": "succeeded",
               "FAILED": "failed", "ABORTED": "failed", "TIMED_OUT": "failed"}
    ops.require(all(proof.get(key) == value for key, value in expected.items()) and
                type(proof.get("schemaVersion")) is int and isinstance(status, str) and
                status in outcome and proof.get("outcome") == outcome[status],
                "terminal proof does not match the approved release and run")
    ops.require(proof.get("stateMachineVersionArn") == request.workflow_version,
                "terminal proof does not match the approved version")
    selection = {"proofSha256": hashlib.sha256(data).hexdigest(), "awsStatus": status, "clusterId": cluster}
    if status == "NEVER_STARTED":
        ops.require(type(proof.get("absenceObservations")) is int and proof["absenceObservations"] == 2 and
                    not set(proof).intersection({"historyEventId", "startedAt", "stoppedAt", "clusterId",
                                                 "clusterState", "clusterEndedAt", "noClusterState",
                                                 "createAuthorizationError", "rejectedExecution", "admissionFailure",
                                                 "versionGuardFailure"}),
                    "never-started proof does not establish the absence of a run and cluster")
        return selection

    ops.require(type(proof.get("historyEventId")) is int and proof["historyEventId"] > 0,
                "terminal execution proof lacks the exact history event")
    started = capture_period_time(request, proof.get("startedAt"), "execution start time")
    stopped = capture_period_time(request, proof.get("stoppedAt"), "execution stop time")
    ops.require(started <= stopped and started < timestamp(request.launch_by), "execution time order is invalid")
    selection.update(startedAt=started.isoformat(), stoppedAt=stopped.isoformat(), historyEventId=proof["historyEventId"])
    if cluster is None:
        no_cluster = proof.get("noClusterState")
        authorization_error = proof.get("createAuthorizationError")
        definitive_rejection = (no_cluster == "CreationUnconfirmed" and
                                isinstance(authorization_error, str) and
                                authorization_error in ops.EMR_CREATE_AUTHORIZATION_ERRORS)
        early_failure = no_cluster in ("InvalidRequest", "InvalidInput") and authorization_error is None
        rejected = proof.get("rejectedExecution")
        admission = proof.get("admissionFailure")
        version_failure = proof.get("versionGuardFailure")
        twice_empty = type(proof.get("absenceObservations")) is int and proof["absenceObservations"] == 2
        rejected_qualifier = (isinstance(rejected, dict) and set(rejected) == {
            "stateMachineVersionArn", "stateMachineAliasArn", "definitionSha256",
        } and not ops.window_qualifier_matches(rejected, request.workflow_version)
            and release.matches(ops.HEX_SHA, rejected["definitionSha256"]))
        matching_rejection = (isinstance(version_failure, dict) and set(version_failure) == {"definitionSha256"}
                              and release.matches(ops.HEX_SHA, version_failure.get("definitionSha256")))
        admission_failure = (no_cluster == "WindowAdmissionUnavailable" and authorization_error is None
                             and isinstance(admission, dict) and set(admission) == {
                                 "state", "error", "eventId", "definitionSha256",
                             } and admission.get("state") in ops.WINDOW_ADMISSION_LOOKUPS
                             and release.matches(r"[A-Za-z0-9_.:-]{1,256}", admission.get("error"))
                             and type(admission.get("eventId")) is int and 0 < admission["eventId"] < proof["historyEventId"]
                             and release.matches(ops.HEX_SHA, admission.get("definitionSha256")) and twice_empty
                             and (rejected is None or (rejected_qualifier and
                                  rejected["definitionSha256"] == admission["definitionSha256"])))
        version_rejection = (no_cluster == "UnapprovedWindowVersion" and authorization_error is None and twice_empty
                             and ((rejected_qualifier and version_failure is None)
                                  or (matching_rejection and rejected is None)))
        ops.require(status == "FAILED" and
                    (early_failure or definitive_rejection or version_rejection or admission_failure) and
                    (rejected is None or version_rejection or admission_failure) and
                    (admission is None or admission_failure) and (version_failure is None or version_rejection) and
                    proof.get("clusterState") is None and proof.get("clusterEndedAt") is None,
                    "terminal proof does not establish the absence of a cluster")
        selection["noClusterState"] = no_cluster
        if definitive_rejection:
            selection["createAuthorizationError"] = authorization_error
        if rejected_qualifier:
            selection["rejectedExecution"] = rejected
        if admission_failure:
            selection["admissionFailure"] = admission
        if matching_rejection:
            selection["versionGuardFailure"] = version_failure
    else:
        ops.require(release.matches(CLUSTER, cluster) and proof.get("noClusterState") is None and
                    proof.get("rejectedExecution") is None and proof.get("createAuthorizationError") is None and
                    proof.get("admissionFailure") is None and proof.get("versionGuardFailure") is None and
                    proof.get("clusterState") in ("TERMINATED", "TERMINATED_WITH_ERRORS"),
                    "terminal proof lacks a verified cluster identity")
        ended = capture_period_time(request, proof.get("clusterEndedAt"), "EMR termination time")
        ops.require(started <= ended, "EMR termination precedes the execution")
        selection.update(clusterState=proof["clusterState"], clusterEndedAt=ended.isoformat())
    return selection


def verify_terminal_execution(target, deadline, request, terminal):
    status = terminal["awsStatus"]
    if status == "NEVER_STARTED":
        try:
            cloud_call(target, deadline, "stepfunctions", "describe-execution", "--execution-arn", request.execution)
        except ops.AwsCommandError as error:
            if error.code == "ExecutionDoesNotExist":
                return
            raise
        raise ops.OperationError("approved workflow execution exists despite the never-started proof")

    bounded_target = SimpleNamespace(account=request.account, aws=lambda *args, **_: cloud_call(target, deadline, *args))
    payload = json.dumps({"runId": request.run_id}, separators=(",", ":"))
    rejection = terminal.get("rejectedExecution")
    observed = ops.describe_window_execution(bounded_target, request.execution, request.machine,
                                             request.run_id, payload)
    ops.require(rejection is not None or ops.window_qualifier_matches(observed, request.workflow_version),
                "actual execution immutable version differs from the approved window")
    ops.require(not observed.get("redriveCount", 0) and observed.get("status") == status and
                ops.emr_end_time(observed.get("startDate"), "execution start time") == terminal["startedAt"] and
                ops.emr_end_time(observed.get("stopDate"), "execution stop time") == terminal["stoppedAt"],
                "actual workflow execution differs from terminal proof")
    if rejection is None:
        checked_definition = None
        if terminal.get("noClusterState") in ops.WINDOW_GUARD_FAILURES:
            _, expected = ops.workflow_definition(bounded_target, request.workflow_version, request.machine)
            checked_definition = (request.machine, request.workflow_version, observed, expected["definitionSha256"])
        lineage = ops.drain_create_evidence(bounded_target, request.execution, status, payload,
                                           allow_create_authorization_rejection=True, window_input=True,
                                           window_definition=checked_definition)
    else:
        _, expected = ops.workflow_definition(bounded_target, request.workflow_version, request.machine)
        lineage = ops.prove_window_guard_rejection(bounded_target, request.machine, request.workflow_version,
                                                   observed, payload, expected["definitionSha256"])
    ops.require(all(lineage.get(field) == terminal.get(field) for field in (
        "historyEventId", "clusterId", "noClusterState", "createAuthorizationError", "rejectedExecution", "admissionFailure",
        "versionGuardFailure",
    )), "actual CreateCluster execution history differs from terminal proof")


def verify_terminal_cluster(target, deadline, request, terminal):
    cluster = terminal["clusterId"]
    if not cluster:
        return None
    observed = cloud_call(target, deadline, "emr", "describe-cluster", "--cluster-id", cluster).get("Cluster", {})
    ops.require(isinstance(observed, dict), "invalid terminal EMR cluster response")
    status = observed.get("Status", {})
    tags = observed.get("Tags", [])
    ops.require(isinstance(status, dict) and isinstance(status.get("Timeline"), dict) and
                isinstance(tags, list) and observed.get("Id") == cluster and
                observed.get("Name") == f"{COURSE_WORKFLOW}-{request.run_id}" and
                {"Key": "ScholarChainWorkflow", "Value": COURSE_WORKFLOW} in tags and
                {"Key": "ScholarChainRun", "Value": request.run_id} in tags and
                status.get("State") == terminal["clusterState"] and
                ops.emr_end_time(status.get("Timeline", {}).get("EndDateTime")) ==
                ops.emr_end_time(terminal["clusterEndedAt"]), "EMR cluster differs from terminal proof")
    timeline = status["Timeline"]
    created = capture_period_time(request, timeline.get("CreationDateTime"), "EMR creation time")
    ended = datetime.fromisoformat(terminal["clusterEndedAt"])
    ready = capture_period_time(request, timeline["ReadyDateTime"], "EMR ready time") if "ReadyDateTime" in timeline else None
    ops.require(datetime.fromisoformat(terminal["startedAt"]) <= created <= ended and
                (ready is None or created <= ready <= ended), "EMR timeline order differs from the execution")
    return {"createdAt": created.isoformat(), "readyAt": ready.isoformat() if ready else None,
            "endedAt": ended.isoformat()}


def expected_artifacts():
    for name in NAMES:
        yield {"dashboard": name, "kind": "dashboard-definition", "path": f"dashboards/{name}.json"}
        yield {"dashboard": name, "kind": "dashboard-screenshot", "path": f"dashboards/{name}.png"}
    yield {"kind": "release-metadata", "path": f"dashboards/{METADATA}"}


def capture_result(source):
    return {"source": str(source), "artifacts": list(expected_artifacts())}


def verify_existing(source, request, terminal):
    dashboard_dir = release.path_below_target(source / "dashboards", durable=True)
    index = release.json_object(release.limited_bytes(dashboard_dir / METADATA), "dashboard capture metadata")
    ops.require(index.get("request") == request.document() and index.get("approvalSha256") == request.digest()
                and index.get("terminalSelection") == terminal and index.get("imageSource") == IMAGE_SOURCE,
                "existing capture differs from the approved request")
    inventory = index.get("fileBindings")
    artifacts = list(expected_artifacts())
    ops.require(isinstance(inventory, dict) and set(inventory) == {a["path"] for a in artifacts[:-1]} and
                {path.name for path in dashboard_dir.iterdir()} == {Path(a["path"]).name for a in artifacts},
                "existing dashboard file set differs from the capture")
    for artifact in artifacts[:-1]:
        path = source / artifact["path"]
        ops.require(release.inventory_file(path) == inventory[artifact["path"]],
                    "existing dashboard capture checksum differs")
        release.validate_artifact(path, artifact)
        if artifact["kind"] == "dashboard-definition":
            name = artifact["dashboard"]
            body = release.json_object(release.limited_bytes(path), "archived dashboard definition")
            ops.require(definition_hash(body) == request.dashboard_hashes[name],
                        "existing capture differs from the reviewed dashboard definition")
    return capture_result(source)


def capture(request, target, *, proof_path=None, now=None):
    validate_request(request, now if now is not None else utc_now())
    source = capture_source(request)
    terminal = terminal_selection(request, source, proof_path)
    destination = release.path_below_target(source / "dashboards", durable=True)
    if destination.exists():
        return verify_existing(source, request, terminal)
    source.mkdir(mode=0o700, parents=True, exist_ok=True)
    try:
        with (source / ATTEMPT).open("xb") as recorded:
            recorded.write(release.encode_json({"approvalSha256": request.digest()}))
    except FileExistsError:
        raise ops.OperationError("dashboard capture attempt already recorded; fresh approval is needed") from None

    deadline = time.monotonic() + CAPTURE_SECONDS
    who = cloud_call(target, deadline, "sts", "get-caller-identity")
    ops.require(who.get("Account") == request.account, "AWS profile resolved to an unexpected account")
    verify_terminal_execution(target, deadline, request, terminal)
    cluster_timeline = verify_terminal_cluster(target, deadline, request, terminal)
    cluster = terminal["clusterId"]
    release.step(f"capture three CloudWatch dashboards in {request.region} for {request.run_id}")
    definitions = {}
    for name in NAMES:
        reply = cloud_call(target, deadline, "cloudwatch", "get-dashboard", "--dashboard-name", name)
        arn = f"arn:aws:cloudwatch::{request.account}:dashboard/{name}"
        ops.require(reply.get("DashboardName") == name and reply.get("DashboardArn") == arn,
                    "returned dashboard identity differs from the approved account or name")
        raw = reply.get("DashboardBody")
        ops.require(isinstance(raw, str) and len(raw.encode("utf-8")) <= release.INDEX_LIMIT,
                    "dashboard body is missing or too large")
        body = release.json_object(raw, "CloudWatch dashboard body")
        ops.require(definition_hash(body) == request.dashboard_hashes[name],
                    f"live dashboard differs from the reviewed dashboard definition: {name}")
        widgets, rows = plan_dashboard(body, request, cluster)
        definitions[name] = (raw, widgets, rows, dashboard_canvas(name, request, widgets))

    with TemporaryDirectory(prefix=".dashboard-capture-", dir=source) as temporary:
        work = Path(temporary)
        metadata = {"schemaVersion": 1, "request": request.document(), "approvalSha256": request.digest(),
                    "terminalSelection": terminal, "imageSource": IMAGE_SOURCE,
                    "dashboardDefinitionSource": "Exact DashboardBody returned by CloudWatch GetDashboard.",
                    "missingSeriesPolicy": "Unselected dimensions and unavailable metric series can render empty.",
                    "resolvedEmrClusterId": cluster, "emrTimes": cluster_timeline, "dashboards": {}, "fileBindings": {}}
        for name, (raw, widgets, rows, canvas) in definitions.items():
            chart_count = 0
            for widget in widgets:
                chart = widget.content
                if isinstance(chart, str):
                    continue
                reply = cloud_call(target, deadline, "cloudwatch", "get-metric-widget-image",
                                   "--metric-widget", widget_json(chart), "--output-format", "png")
                image = widget_image(reply, (chart["width"], chart["height"]))
                canvas.paste(image, (widget.x * CELL_WIDTH, HEADER_HEIGHT + widget.y * CELL_HEIGHT), image)
                chart_count += 1
            (work / f"{name}.json").write_bytes(raw.encode("utf-8"))
            canvas.save(work / f"{name}.png", format="PNG")
            metadata["dashboards"][name] = {"metricRows": rows, "widgetPngs": chart_count}
        for artifact in list(expected_artifacts())[:-1]:
            path = work / Path(artifact["path"]).name
            release.validate_artifact(path, artifact)
            metadata["fileBindings"][artifact["path"]] = release.inventory_file(path)
        (work / METADATA).write_bytes(release.encode_json(metadata))
        # Only the process holding the exclusive attempt can publish this directory.
        work.rename(destination)
    return capture_result(source)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    scope = ("account", "profile", "region", "run-id", "start", "end", "launch-by", "state-machine-version-arn")
    for option in scope:
        parser.add_argument(f"--{option}")
    parser.add_argument("--dashboard-hashes", type=Path, help="canonical SHA-256 map for the reviewed dashboard bodies")
    parser.add_argument("--load-balancer", help="Application Load Balancer ARN suffix, beginning app/")
    parser.add_argument("--emr-from-terminal", action="store_true", help="require the checked run's terminal proof")
    parser.add_argument("--terminal-proof", type=Path, help="trusted window proof in the run staging directory")
    authorization = parser.add_mutually_exclusive_group(required=True)
    authorization.add_argument("--hash-definitions", type=Path, help="print canonical hashes for three reviewed JSON bodies")
    authorization.add_argument("--approval-digest", action="store_true", help="print the proposed digest locally")
    authorization.add_argument("--human-gate", help=f"phase human-gate.md on main with {APPROVAL_FIELD}")
    args = parser.parse_args(argv)
    try:
        if args.hash_definitions:
            sys.stdout.buffer.write(release.encode_json(hash_definitions(args.hash_definitions)))
            return 0
        ops.require(all(getattr(args, key.replace("-", "_")) for key in scope) and
                    args.dashboard_hashes is not None and args.emr_from_terminal,
                    "capture requires account, profile, region, run, time bounds, numeric workflow version, "
                    "reviewed dashboard hashes and --emr-from-terminal")
        args.environment = "course"
        request = CaptureRequest(ops.clean_commit(), args.account, args.profile, args.region, args.run_id,
                                 args.start, args.end, args.launch_by, args.state_machine_version_arn,
                                 read_dashboard_hashes(args.dashboard_hashes), args.load_balancer)
        validate_request(request)
        if args.approval_digest:
            ops.require(args.terminal_proof is None, "approval digest does not accept a terminal proof")
            output = {"approvalSha256": request.digest(), "request": request.document()}
        else:
            approved_capture(request, args.human_gate)
            output = capture(request, ops.Target(args), proof_path=args.terminal_proof)
        sys.stdout.buffer.write(release.encode_json(output))
        return 0
    except (ops.OperationError, release.ReleaseError, OSError) as error:
        print(f"dashboard capture: {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
