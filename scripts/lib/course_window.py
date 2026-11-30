"""Run one approved Phase 15 window experiment, or record a reused trace (P15-T1).

Same discipline as the A and B EMR stages in course_experiment.py: the exact manifest bytes are a
committed file on approved main and the phase-15 human gate signs their SHA-256; the gate also
signs the experiment cost limit, which must fit the remaining budget. A live mode needs the signed
window deployment receipt (a READY release whose runtime stop time leaves the whole bounded run
inside the window). Evidence is create-only under scripts/target/experiments/<commit>/<run>/, so a
second dispatch of the same run is refused; scripts/archive-evidence.sh archives it afterwards.

Modes (fixed handlers with typed settings, nothing else is dispatched):
  trace-reuse         A: records the integrated fixed-capacity Hadoop and Spark results, no cluster
  vector-ingestion    the integrated ingestion: sends each S3_VECTORS line of the pinned Spark
                      _load-manifests.ndjson once to the embedding queue and samples the drain
  backlog-record      C: records the drained ingestion's backlog, scale-out and scale-in, no calls
  query-load          D: runs the committed load generator against the signed origin
  retrieval-modes     E: the same generator contract for the three retrieval modes
  embedding-recovery  F: one poison message to the dead-letter queue, one corrected delivery and
                      one idempotent replay, each counted in S3 Vectors
"""

import argparse
import hashlib
import json
import math
import os
from pathlib import Path
import re
import signal
import subprocess
import sys
from tempfile import TemporaryDirectory
import time
from datetime import datetime, timedelta, timezone

if __package__:
    from . import course_experiment as stage, phase12_ops as ops, release_tools as release
else:
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    import course_experiment as stage
    import phase12_ops as ops
    import release_tools as release


MODES = {
    "trace-reuse": "A", "vector-ingestion": "ingestion", "backlog-record": "C",
    "query-load": "D", "retrieval-modes": "E", "embedding-recovery": "F",
}
RECORD_MODES = {"trace-reuse", "backlog-record"}
COMMON = "schemaVersion state experimentId mode commit region environment account profile runId limits"
SPECIFIC = {
    "trace-reuse": "integrated", "backlog-record": "source",
    "vector-ingestion": "deploymentReceiptSha256 ingestion",
    "query-load": "deploymentReceiptSha256 generator workload",
    "retrieval-modes": "deploymentReceiptSha256 generator workload",
    "embedding-recovery": "deploymentReceiptSha256 ingestion recovery",
}
# The longest window per live mode: integrated embedding 4 h (integrated.json), D 45 min, E and F 30 min.
MAX_SECONDS = {"vector-ingestion": 14400, "query-load": 2700, "retrieval-modes": 1800, "embedding-recovery": 1800}
WINDOW_MARGIN = timedelta(minutes=5)
# The human's 45-minute demo recording follows the last experiment (phase-15/recording-window.md),
# so every live run must end at least that long before the runtime scales to zero.
RECORDING_WINDOW = timedelta(minutes=45)
COST_FIELD = "APPROVED-EXPERIMENT-COST-LIMIT-USD"
INDEXES = ("collaboration-community-v1", "collaboration-path-v1", "paper-abstract-v1",
           "researcher-profile-v1", "topic-institution-summary-v1")
PUBLICATION_PREFIX = (r"pipeline-work/[a-z0-9][a-z0-9-]{0,47}/spark/run_id=[0-9a-f]{32}"
                      r"/window=[0-9]{4}-[0-9]{4}")
LOAD_MANIFESTS_LIMIT = 1024 * 1024
MAX_MESSAGE_BYTES = 8192  # EmbeddingWorker.MaxMessageBytes
MAX_SHARD_RECORDS = 1024  # EmbeddingWorker.MaxShardJobs and the Spark vector shard row cap
MAX_MESSAGES = 512
MAX_VECTORS = 50000
GENERATOR_PATH = r"load-tests/[A-Za-z0-9][A-Za-z0-9._/-]{0,120}\.py"
QUESTIONS_PATH = r"load-tests/[A-Za-z0-9][A-Za-z0-9._/-]{0,120}\.json"
GENERATOR_LIMIT = 256 * 1024
DOCUMENT_LIMIT = 128 * 1024
PLAN_LIMIT = 256 * 1024  # loadgen.py MAX_PLAN_BYTES
# The hard caps compiled into load-tests/phase15-query-load/loadgen.py (HARD).
REQUEST_CAPS = {"query-load": 300, "retrieval-modes": 90}
MAX_CLIENTS = 100
# The generator's deadline ends this long before the runner stops it, so it can seal its files.
SEAL_MARGIN_SECONDS = 120
KILL_GRACE_SECONDS = 30  # at least 25 s for the generator's SIGTERM seal (P15-T2 sweep)
WAIT_SLICE_SECONDS = 30
DERIVE_TIMEOUT_SECONDS = 300
RESULT_LIMIT = 128 * 1024
BENCHMARK = "modules/rag/evaluation/collaboration-v1.json"
RETRIEVAL_MODES = ["graph-only", "vector-only", "fused"]
POISON_KEY = "phase15Fixture"


class Clock:
    def now(self):
        return datetime.now(timezone.utc)

    def monotonic(self):
        return time.monotonic()

    def sleep(self, seconds):
        time.sleep(seconds)


def stamp(moment):
    return moment.astimezone(timezone.utc).isoformat(timespec="seconds").replace("+00:00", "Z")


def sha(value):
    return isinstance(value, str) and re.fullmatch(ops.HEX_SHA, value) is not None


def whole(value, low, high):
    return type(value) is int and low <= value <= high


# ---- manifest shape -------------------------------------------------------------------------

def validate(document):
    ops.require(isinstance(document, dict) and document.get("mode") in MODES, "unsupported window mode")
    mode = document["mode"]
    manifest = stage.fields(document, f"{COMMON} {SPECIFIC[mode]}", "window manifest")
    ops.require(type(manifest["schemaVersion"]) is int and manifest["schemaVersion"] == 1
                and manifest["state"] == "APPROVED" and manifest["experimentId"] == MODES[mode],
                "expected an approved window manifest version 1 for its experiment")
    ops.require(manifest["region"] == ops.REGION and manifest["environment"] == "course"
                and release.matches(r"[0-9]{12}", manifest["account"])
                and release.matches(r"[A-Za-z0-9_+=,.@-]{1,128}", manifest["profile"])
                and release.matches(ops.RUN_ID, manifest["runId"])
                and release.matches(ops.HEX_COMMIT, manifest["commit"]),
                "invalid window account, profile, environment, region, run or commit")
    if mode in RECORD_MODES:
        limits = stage.fields(manifest["limits"], "maxCostUsd", "limits")
        ops.require(limits["maxCostUsd"] == "0.00", "a reused trace records no new spend")
    else:
        limits = stage.fields(manifest["limits"], "workflowSeconds pollSeconds maxCostUsd", "limits")
        ops.require(whole(limits["workflowSeconds"], 60, MAX_SECONDS[mode]) and whole(limits["pollSeconds"], 10, 300)
                    and release.matches(r"[0-9]{1,2}\.[0-9]{2}", limits["maxCostUsd"])
                    and 0 < ops.usd(limits["maxCostUsd"]) and sha(manifest["deploymentReceiptSha256"]),
                    "window time, sampling or cost limit is outside the supported bounds")
    {"trace-reuse": check_trace, "backlog-record": check_source, "vector-ingestion": check_ingestion,
     "query-load": check_generator, "retrieval-modes": check_generator,
     "embedding-recovery": check_recovery}[mode](manifest)
    return manifest


def check_reference(value, label):
    reference = stage.fields(value, "commit runId resultSha256", label)
    ops.require(release.matches(ops.HEX_COMMIT, reference["commit"]) and release.matches(ops.RUN_ID, reference["runId"])
                and sha(reference["resultSha256"]), f"invalid {label} reference")
    return reference


def check_trace(manifest):
    integrated = stage.fields(manifest["integrated"], "hadoop spark", "integrated trace")
    references = [check_reference(integrated[name], f"integrated {name}") for name in ("hadoop", "spark")]
    ops.require(references[0]["runId"] != references[1]["runId"], "the two integrated stages need distinct runs")


def check_source(manifest):
    check_reference(manifest["source"], "ingestion source")


def check_ingestion(manifest):
    spec = stage.fields(manifest["ingestion"], "publication priorVectors priorDeadLetters minChunks maxChunks "
                        "maxMessages expectedFirstWrites scaling drainSamples", "ingestion")
    publication = stage.fields(spec["publication"], "prefix loadManifestsSha256", "publication")
    scaling = stage.fields(spec["scaling"], "targetPerTask countsInFlight minCapacity maxCapacity", "scaling")
    ops.require(release.matches(PUBLICATION_PREFIX, publication["prefix"]) and sha(publication["loadManifestsSha256"]),
                "invalid pinned Spark publication")
    # An earlier F run may leave its retained poison in the dead-letter queue and its shard published,
    # so both prior counts and the exact expected first writes are signed.
    ops.require(whole(spec["priorVectors"], 0, MAX_VECTORS) and whole(spec["priorDeadLetters"], 0, 10)
                and whole(spec["minChunks"], 1, MAX_VECTORS)
                and whole(spec["maxChunks"], spec["minChunks"], MAX_VECTORS)
                and whole(spec["expectedFirstWrites"], 0, spec["maxChunks"])
                and whole(spec["maxMessages"], 1, MAX_MESSAGES) and whole(spec["drainSamples"], 1, 10)
                and spec["priorVectors"] + spec["maxChunks"] <= MAX_VECTORS,
                "invalid ingestion chunk, message, vector or drain bounds")
    ops.require(whole(scaling["targetPerTask"], 1, 10000) and type(scaling["countsInFlight"]) is bool
                and whole(scaling["minCapacity"], 0, 4) and whole(scaling["maxCapacity"], max(1, scaling["minCapacity"]), 4),
                "invalid signed worker scaling")


def check_recovery(manifest):
    check_ingestion(manifest)
    recovery = stage.fields(manifest["recovery"], "lineSha256 expectedFirstWrites", "recovery")
    writes = recovery["expectedFirstWrites"]
    ops.require(sha(recovery["lineSha256"]) and manifest["ingestion"]["maxMessages"] == 1
                and isinstance(writes, list) and len(writes) == 2
                and whole(writes[0], 0, MAX_SHARD_RECORDS) and writes[1] == 0
                and manifest["ingestion"]["expectedFirstWrites"] == writes[0],
                "F selects one corrected line and expects n first writes, then zero on replay")


def repository_path(value, pattern):
    return release.matches(pattern, value) and ".." not in value.split("/")


def check_generator(manifest):
    generator = stage.fields(manifest["generator"], "path sha256 derivationPath derivationSha256", "generator")
    ops.require(repository_path(generator["path"], GENERATOR_PATH) and sha(generator["sha256"])
                and repository_path(generator["derivationPath"], GENERATOR_PATH)
                and sha(generator["derivationSha256"]) and generator["path"] != generator["derivationPath"],
                "the generator and its derivation must be committed load-tests Python files")
    ops.require(manifest["limits"]["workflowSeconds"] >= SEAL_MARGIN_SECONDS + 300,
                "the window leaves the generator no time inside its seal margin")
    workload = manifest["workload"]
    if manifest["mode"] == "query-load":
        workload = stage.fields(workload, "levels requestTimeoutMs retrievalMode questionsPath questionsSha256",
                                "query workload")
        levels = workload["levels"]
        ops.require(isinstance(levels, list) and 4 <= len(levels) <= 8 and all(
            isinstance(level, dict) and level.keys() == {"clients", "requests"}
            and whole(level["clients"], 1, MAX_CLIENTS)
            and whole(level["requests"], level["clients"], REQUEST_CAPS["query-load"])
            for level in levels) and len({level["clients"] for level in levels}) == len(levels),
            "D needs at least four distinct concurrency levels of 1 to 100 clients")
        ops.require(workload["retrievalMode"] == "fused" and whole(workload["requestTimeoutMs"], 1000, 20000)
                    and repository_path(workload["questionsPath"], QUESTIONS_PATH)
                    and sha(workload["questionsSha256"]), "invalid D request settings")
    else:
        workload = stage.fields(workload, "benchmarkPath benchmarkSha256 modes caseCount requestTimeoutMs",
                                "retrieval workload")
        ops.require(workload["benchmarkPath"] == BENCHMARK and sha(workload["benchmarkSha256"])
                    and workload["modes"] == RETRIEVAL_MODES and whole(workload["caseCount"], 1, 100)
                    and whole(workload["requestTimeoutMs"], 1000, 20000), "invalid E benchmark settings")
    ops.require(request_bound(manifest) <= REQUEST_CAPS[manifest["mode"]],
                "the request bound exceeds the generator's compiled cap (D 300, E 90)")


def request_bound(manifest):
    workload = manifest["workload"]
    if manifest["mode"] == "query-load":
        return sum(level["requests"] for level in workload["levels"])
    return workload["caseCount"] * len(workload["modes"])


# ---- approval, window and evidence ---------------------------------------------------------

def cost_approval(manifest, gate_commit):
    fields = ops.gate_fields(stage.EXPERIMENT_GATE, COST_FIELD, "BUDGET-REMAINING-USD", gate_commit=gate_commit)
    limit, balance = ops.usd(fields[COST_FIELD]), ops.usd(fields["BUDGET-REMAINING-USD"])
    ops.require(limit == ops.usd(manifest["limits"]["maxCostUsd"]) and limit <= balance,
                "human gate cost limit differs from the manifest or exceeds the remaining budget")
    return {"approvedLimitUsd": str(limit), "budgetRemainingUsd": str(balance)}


def window_receipt(args, manifest, clock):
    ops.require(args.deployment_receipt is not None, "a live window mode requires --deployment-receipt")
    deployed = ops.load_receipt(stage.local_path(args.deployment_receipt),
                                expected_sha256=manifest["deploymentReceiptSha256"], label="window deployment receipt")
    expected = {"account": manifest["account"], "region": ops.REGION, "environment": manifest["environment"],
                "commit": manifest["commit"], "operation": "release", "status": "READY"}
    ops.require(all(deployed.get(key) == value for key, value in expected.items()),
                "window deployment receipt is not this READY release")
    stop_at = ops.runtime_stop_at(deployed.get("runtimeStopAt"))
    ends = clock.now() + timedelta(seconds=manifest["limits"]["workflowSeconds"]) + WINDOW_MARGIN
    ops.require(ends + RECORDING_WINDOW <= stop_at,
                "the bounded run plus the 45-minute recording window would outlast the signed runtime window")
    return deployed, stop_at


def names(manifest):
    account, environment = manifest["account"], manifest["environment"]
    prefix = f"scholarchain-{environment}"
    queue = f"https://sqs.{ops.REGION}.amazonaws.com/{account}/{prefix}-embedding"
    return {"cluster": f"{prefix}-runtime", "queue": queue, "deadLetter": f"{queue}-dlq",
            "deadLetterArn": f"arn:aws:sqs:{ops.REGION}:{account}:{prefix}-embedding-dlq",
            "graphBucket": f"{prefix}-{account}-{ops.REGION}-graph", "vectorBucket": f"{prefix}-{account}-vectors"}


class Series:
    """A create-only JSON Lines evidence file that is flushed after every row."""

    def __init__(self, path):
        self.handle = path.open("x", encoding="utf-8")

    def write(self, row):
        self.handle.write(json.dumps(row, sort_keys=True, separators=(",", ":")) + "\n")
        self.handle.flush()

    def close(self):
        self.handle.close()


def committed_blob(commit, path, maximum):
    """The exact committed bytes of one file, never the working copy."""
    try:
        result = subprocess.run(["git", "cat-file", "blob", f"{commit}:{path}"], cwd=release.ROOT,
                                capture_output=True, timeout=30, check=False)
    except (OSError, subprocess.TimeoutExpired):
        raise ops.OperationError("could not read the committed generator") from None
    ops.require(result.returncode == 0 and len(result.stdout) <= maximum, "the generator is not a bounded committed file")
    return result.stdout


# ---- AWS reads and the sampler -------------------------------------------------------------

def depth(target, url):
    attributes = target.aws("sqs", "get-queue-attributes", "--queue-url", url, "--attribute-names",
                            "ApproximateNumberOfMessages", "ApproximateNumberOfMessagesNotVisible",
                            "ApproximateNumberOfMessagesDelayed", "RedrivePolicy").get("Attributes", {})
    values = {}
    for key, label in (("ApproximateNumberOfMessages", "visible"), ("ApproximateNumberOfMessagesNotVisible", "inFlight"),
                       ("ApproximateNumberOfMessagesDelayed", "delayed")):
        value = attributes.get(key)
        ops.require(release.matches(r"[0-9]{1,9}", value), "SQS returned an invalid queue depth")
        values[label] = int(value)
    return values, attributes


def worker_counts(target, cluster):
    response = target.aws("ecs", "describe-services", "--cluster", cluster, "--services", "worker")
    services = response.get("services")
    ops.require(isinstance(services, list) and len(services) == 1, "ECS did not describe the worker service")
    service = services[0]
    counts = {key: service.get(key) for key in ("desiredCount", "runningCount", "pendingCount")}
    ops.require(all(whole(value, 0, 16) for value in counts.values()), "ECS returned invalid worker counts")
    return {"desired": counts["desiredCount"], "running": counts["runningCount"], "pending": counts["pendingCount"]}


def check_scaling(target, cluster, signed):
    resource = f"service/{cluster}/worker"
    scalable = target.aws("application-autoscaling", "describe-scalable-targets", "--service-namespace", "ecs",
                          "--resource-ids", resource).get("ScalableTargets")
    ops.require(isinstance(scalable, list) and len(scalable) == 1
                and scalable[0].get("MinCapacity") == signed["minCapacity"]
                and scalable[0].get("MaxCapacity") == signed["maxCapacity"],
                "live worker capacity differs from the signed bounds")
    policies = target.aws("application-autoscaling", "describe-scaling-policies", "--service-namespace", "ecs",
                          "--resource-id", resource).get("ScalingPolicies")
    backlog = [item for item in policies or () if item.get("PolicyName") == "worker-backlog-target"]
    config = backlog[0].get("TargetTrackingScalingPolicyConfiguration", {}) if len(backlog) == 1 else {}
    metrics = (config.get("CustomizedMetricSpecification") or {}).get("Metrics") or []
    ids = {metric.get("Id") for metric in metrics}
    expression = [metric.get("Expression") for metric in metrics if metric.get("Id") == "e1"]
    wanted = (({"m1", "m2", "m3", "e1"}, ["(m1 + m3) / m2"]) if signed["countsInFlight"]
              else ({"m1", "m2", "e1"}, ["m1 / m2"]))
    ops.require(len(backlog) == 1 and backlog[0].get("PolicyType") == "TargetTrackingScaling"
                and config.get("TargetValue") == signed["targetPerTask"] and (ids, expression) == wanted,
                "live worker backlog policy differs from the signed target or metric")


def check_queues(target, where, prior_dead_letters):
    main, attributes = depth(target, where["queue"])
    dead, _ = depth(target, where["deadLetter"])
    try:
        redrive = json.loads(attributes.get("RedrivePolicy") or "{}")
    except ValueError:
        redrive = {}
    ops.require(redrive.get("deadLetterTargetArn") == where["deadLetterArn"] and redrive.get("maxReceiveCount") == 3,
                "embedding queue does not redrive to the course dead-letter queue")
    ops.require(not any(main.values()) and dead == {"visible": prior_dead_letters, "inFlight": 0, "delayed": 0},
                "the embedding queue must be empty and the dead-letter queue hold only the signed prior count")


def vector_counts(target, bucket, bound):
    counts = {}
    for index in INDEXES:
        response = target.aws("s3vectors", "list-vectors", "--vector-bucket-name", bucket, "--index-name", index,
                              "--max-items", str(bound + 1), timeout=120)
        vectors = response.get("vectors")
        ops.require(isinstance(vectors, list) and "NextToken" not in response and len(vectors) <= bound,
                    "S3 Vectors returned more keys than the signed bound")
        counts[index] = len(vectors)
    return counts


def publication_lines(target, where, spec, scratch):
    publication = spec["publication"]
    path = Path(scratch) / "load-manifests.ndjson"
    target.aws("s3api", "get-object", "--bucket", where["graphBucket"], "--key",
               f"{publication['prefix']}/_load-manifests.ndjson", str(path), timeout=60)
    content = release.limited_bytes(path, LOAD_MANIFESTS_LIMIT)
    ops.require(hashlib.sha256(content).hexdigest() == publication["loadManifestsSha256"],
                "Spark load manifests differ from the signed publication")
    shard = f"s3://{where['graphBucket']}/{publication['prefix']}/replay/vector-jobs/part-"
    selected, seen = [], set()
    for line in content.decode("utf-8").splitlines():
        row = ops.parse_json(line, "Spark load manifest")
        ops.require(isinstance(row, dict), "invalid Spark load manifest row")
        if row.get("destination") != "S3_VECTORS":
            continue
        uri = row.get("artifactUri")
        ops.require(row.get("recordType") == "LoadManifest" and row.get("schemaVersion") == 1
                    and isinstance(uri, str) and uri.startswith(shard) and uri not in seen
                    and whole(row.get("recordCount"), 1, MAX_SHARD_RECORDS)
                    and len(line.encode("utf-8")) <= MAX_MESSAGE_BYTES,
                    "a vector load manifest is outside the worker message contract")
        seen.add(uri)
        selected.append((line, row))
    return selected


def send(target, where, body, series, label):
    reply = target.aws("sqs", "send-message", "--queue-url", where["queue"], "--message-body", body)
    expected = hashlib.md5(body.encode("utf-8"), usedforsecurity=False).hexdigest()
    ops.require(reply.get("MD5OfMessageBody") == expected and release.matches(r"[A-Za-z0-9-]{1,100}",
                                                                               reply.get("MessageId")),
                "SQS did not confirm the exact message body")
    row = {"label": label, "messageId": reply["MessageId"], "bodySha256": hashlib.sha256(body.encode()).hexdigest()}
    series.write(row)
    return row


class Sampler:
    def __init__(self, target, where, output, clock, poll):
        self.target, self.where, self.clock, self.poll = target, where, clock, poll
        self.queue, self.workers = Series(output / "queue.jsonl"), Series(output / "workers.jsonl")
        self.rows = []

    def sample(self):
        moment = stamp(self.clock.now())
        main, _ = depth(self.target, self.where["queue"])
        dead, _ = depth(self.target, self.where["deadLetter"])
        workers = worker_counts(self.target, self.where["cluster"])
        row = {"at": moment, "queue": main, "deadLetter": dead, "workers": workers}
        self.queue.write({"at": moment, **main, "deadLetterVisible": dead["visible"]})
        self.workers.write({"at": moment, **workers})
        self.rows.append(row)
        return row

    def until(self, done, deadline):
        """Sample every poll interval until done(rows) or the monotonic deadline."""
        while True:
            self.sample()
            if done(self.rows):
                return True
            if self.clock.monotonic() + self.poll > deadline:
                return False
            self.clock.sleep(self.poll)

    def close(self):
        self.queue.close()
        self.workers.close()


def empty(row):
    return not any(row["queue"].values())


def drained(samples, *, idle_workers, since=0):
    """Drained once the sent work was seen (SQS depths are approximate and can lag a send) and
    then the queue stayed empty for `samples` consecutive samples."""
    def done(rows):
        recent = rows[since:]
        seen = next((position for position, row in enumerate(recent) if not empty(row)), None)
        tail = recent[seen + 1:][-samples:] if seen is not None else []
        return (len(tail) == samples and all(empty(row) for row in tail)
                and (not idle_workers or tail[-1]["workers"]["running"] == 0))
    return done


def fleet_summary(rows):
    running = [row["workers"]["running"] for row in rows]
    out, back = [], []
    for before, row in zip(rows, rows[1:]):
        if row["workers"]["running"] > before["workers"]["running"]:
            out.append({"at": row["at"], "running": row["workers"]["running"]})
        elif row["workers"]["running"] < before["workers"]["running"]:
            back.append({"at": row["at"], "running": row["workers"]["running"]})
    drained_at = next((row["at"] for position, row in enumerate(rows)
                       if all(empty(later) for later in rows[position:])), None)
    return {"samples": len(rows), "initialRunning": running[0] if running else None,
            "maxRunning": max(running, default=0), "finalRunning": running[-1] if running else None,
            "scaleOut": out, "scaleIn": back, "drainedAt": drained_at,
            "maxDeadLetter": max((row["deadLetter"]["visible"] for row in rows), default=0)}


# ---- handlers --------------------------------------------------------------------------------

def stage_result(reference, label, maximum=RESULT_LIMIT):
    path = release.path_below_target(release.ROOT / "scripts/target/experiments" / reference["commit"]
                                     / reference["runId"] / "result.json", durable=True)
    data = release.limited_bytes(path, maximum)
    ops.require(hashlib.sha256(data).hexdigest() == reference["resultSha256"],
                f"{label} result differs from the signed digest")
    return release.json_object(data, f"{label} result")


def run_trace(manifest):
    reused, capacity = {}, None
    snapshots = set()
    for name, mode in (("hadoop", "hadoop-j09"), ("spark", "spark-j09")):
        reference = manifest["integrated"][name]
        result = stage_result(reference, f"integrated {name}")
        limits = result.get("limits") or {}
        observed = {key: limits.get(key) for key in ("instanceType", "primaryOnDemand", "coreOnDemand", "spotTasks")}
        ops.require(result.get("experimentId") == "integrated" and result.get("mode") == mode
                    and result.get("status") == "SUCCEEDED" and result.get("runId") == reference["runId"]
                    and all(result.get(key) == manifest[key] for key in ("account", "region", "environment"))
                    and observed["primaryOnDemand"] == 1 and observed["coreOnDemand"] == 1
                    and observed["spotTasks"] == 0 and observed["instanceType"] in stage.INSTANCE_TYPES,
                    f"the integrated {name} stage is not a successful fixed-capacity baseline")
        ops.require(capacity in (None, observed), "the integrated stages ran at different capacities")
        capacity = observed
        snapshots.add((result.get("dataset") or {}).get("snapshot"))
        reused[name] = {**reference, "startedAt": result.get("startedAt"), "endedAt": result.get("endedAt"),
                        "metricLocations": result.get("metricLocations")}
    ops.require(len(snapshots) == 1 and None not in snapshots, "the integrated stages used different snapshots")
    return "REUSED_INTEGRATED_TRACE", {"reused": reused, "capacity": capacity, "snapshot": snapshots.pop()}


def run_record(manifest):
    source = stage_result(manifest["source"], "ingestion")
    ingestion = source.get("ingestion") or {}
    workers = source.get("workers") or {}
    enqueue = source.get("enqueue") or {}
    scaling = ingestion.get("scaling") or {}
    ops.require(source.get("experimentId") == "ingestion" and source.get("mode") == "vector-ingestion"
                and source.get("status") == "DRAINED" and source.get("runId") == manifest["source"]["runId"]
                and all(source.get(key) == manifest[key] for key in ("account", "region", "environment")),
                "C needs a drained integrated ingestion")
    target, maximum = scaling.get("targetPerTask"), scaling.get("maxCapacity")
    ops.require(whole(target, 1, 10000) and whole(maximum, 2, 4) and whole(enqueue.get("messages"), 1, MAX_MESSAGES)
                and enqueue["messages"] > target * maximum
                and workers.get("initialRunning") == 0 and workers.get("maxRunning") == maximum
                and workers.get("finalRunning") == 0 and workers.get("scaleIn"),
                "C needs a backlog above the signed target that scaled the worker out to its bound and back")
    return "REUSED_INGESTION_TRACE", {"source": manifest["source"], "enqueue": enqueue, "workers": workers,
                                      "vectors": source.get("vectors"), "scaling": scaling}




# ---- live modes: prepare runs every check before the evidence folder exists -----------------

def idle_workers(target, cluster):
    workers = worker_counts(target, cluster)
    ops.require(workers == {"desired": 0, "running": 0, "pending": 0},
                "the worker must be at 0 desired and running tasks before the run, so a scale-out is observable")


def prepare_queue_mode(manifest, target, scratch):
    """Read-only checks shared by the ingestion and F, all before any evidence or send."""
    spec, where = manifest["ingestion"], names(manifest)
    bound = spec["priorVectors"] + spec["maxChunks"]
    target.identify()
    check_scaling(target, where["cluster"], spec["scaling"])
    check_queues(target, where, spec["priorDeadLetters"])
    idle_workers(target, where["cluster"])
    before = vector_counts(target, where["vectorBucket"], bound)
    ops.require(sum(before.values()) == spec["priorVectors"], "S3 Vectors does not hold the signed prior count")
    lines = publication_lines(target, where, spec, scratch)
    return {"target": target, "where": where, "bound": bound, "before": before, "lines": lines}


def prepare_ingestion(manifest, target, scratch, deployed, clock):
    spec = manifest["ingestion"]
    prepared = prepare_queue_mode(manifest, target, scratch)
    lines = prepared["lines"]
    chunks = sum(row["recordCount"] for _, row in lines)
    target_value, maximum = spec["scaling"]["targetPerTask"], spec["scaling"]["maxCapacity"]
    ops.require(lines and len(lines) <= spec["maxMessages"] and spec["minChunks"] <= chunks <= spec["maxChunks"],
                "the publication's vector shards are outside the signed chunk and message bounds")
    ops.require(len(lines) > target_value * maximum,
                "the backlog cannot hold the worker at its bound: messages must exceed target x maxCapacity")
    prepared["chunks"] = chunks
    return prepared


def prepare_recovery(manifest, target, scratch, deployed, clock):
    spec, recovery = manifest["ingestion"], manifest["recovery"]
    prepared = prepare_queue_mode(manifest, target, scratch)
    chosen = [line for line, _ in prepared["lines"] if hashlib.sha256(line.encode()).hexdigest() == recovery["lineSha256"]]
    ops.require(len(chosen) == 1, "the signed corrected line is not one vector shard of the publication")
    records = json.loads(chosen[0])["recordCount"]
    ops.require(spec["minChunks"] <= records <= spec["maxChunks"], "the corrected shard is outside the chunk bound")
    prepared["chosen"] = chosen[0]
    return prepared


def signed_text(commit, path, digest, label):
    content = committed_blob(commit, path, DOCUMENT_LIMIT if path.endswith(".json") else GENERATOR_LIMIT)
    ops.require(hashlib.sha256(content).hexdigest() == digest, f"the committed {label} differs from the signed digest")
    return content


def ca_bundle_path():
    """The operator's CA bundle for the self-signed ALB certificate: present and readable.
    It is passed on by path only; the runner never opens it or records its name."""
    value = os.environ.get("CURL_CA_BUNDLE", "")
    ops.require(value != "" and Path(value).is_file() and os.access(value, os.R_OK),
                "set CURL_CA_BUNDLE to the readable CA bundle path the operator gives; no request was sent")
    # The generator runs from the scratch folder, so a relative path must be made absolute here.
    return str(Path(value).resolve())


def api_origin(deployed):
    return ops.https_origin(deployed.get("origin") or "")


def generator_argv(script, plan, raw):
    return [sys.executable, "-I", "-B", str(script), "--plan", str(plan), "--out", str(raw)]


def derive_argv(script, raw, derived, check=False):
    return [sys.executable, "-I", "-B", str(script), "--raw", str(raw), "--out", str(derived),
            *(["--check"] if check else [])]


def serving_services(target, cluster):
    """D and E (and the demo's /v1/graph) need running query and graph services."""
    response = target.aws("ecs", "describe-services", "--cluster", cluster, "--services", "query", "graph")
    running = {item.get("serviceName"): item.get("runningCount") for item in response.get("services") or ()}
    ops.require(all(whole(running.get(name), 1, 16) for name in ("query", "graph")),
                "the query and graph services must each run at least one task before D or E")


def prepare_generator(manifest, target, scratch, deployed, clock):
    commit, generator, workload = manifest["commit"], manifest["generator"], dict(manifest["workload"])
    code = signed_text(commit, generator["path"], generator["sha256"], "generator")
    derivation = signed_text(commit, generator["derivationPath"], generator["derivationSha256"], "derivation")
    if manifest["mode"] == "query-load":
        document = signed_text(commit, workload["questionsPath"], workload["questionsSha256"], "query cohort")
        workload["questionsDocument"] = document.decode("utf-8")
    else:
        document = signed_text(commit, workload["benchmarkPath"], workload["benchmarkSha256"], "benchmark")
        workload["benchmarkDocument"] = document.decode("utf-8")
    workload["derivationSha256"] = generator["derivationSha256"]
    token = os.environ.get("SCHOLARCHAIN_SMOKE_BEARER_TOKEN", "")
    ops.require(re.fullmatch(r"[A-Za-z0-9._~+/=-]{1,8192}", token) is not None,
                "inject SCHOLARCHAIN_SMOKE_BEARER_TOKEN from the approved Secrets Manager secret")
    cacert = ca_bundle_path()
    origin = api_origin(deployed)
    plan = {"schemaVersion": 1, "runId": manifest["runId"], "experimentId": manifest["experimentId"],
            "mode": manifest["mode"], "origin": origin, "maxRequests": request_bound(manifest),
            "workload": workload, "deadlineUtc": "0000-00-00T00:00:00Z"}
    ops.require(len(release.encode_json(plan)) <= PLAN_LIMIT, "plan.json would exceed the generator's 256 KiB bound")
    (scratch / "generator.py").write_bytes(code)
    (scratch / "derive.py").write_bytes(derivation)
    target.identify()
    serving_services(target, names(manifest)["cluster"])
    environment = {"PATH": os.defpath, "LANG": "C.UTF-8", "SCHOLARCHAIN_SMOKE_BEARER_TOKEN": token,
                   "CURL_CA_BUNDLE": cacert, "SCHOLARCHAIN_RUN_ID": manifest["runId"]}
    check_plan(manifest, scratch, plan, environment, clock)
    return {"target": target, "plan": plan, "environment": environment, "scratch": scratch}


def generator_plan(manifest, plan, clock):
    seconds = manifest["limits"]["workflowSeconds"]
    return dict(plan, deadlineUtc=stamp(clock.now() + timedelta(seconds=seconds - SEAL_MARGIN_SECONDS)))


def check_plan(manifest, scratch, plan, environment, clock):
    """The signed generator validates the exact plan (--plan-only, nothing sent) before any evidence
    folder exists, so a plan it would refuse never uses up the run ID."""
    path = scratch / "plan-check.json"
    path.write_bytes(release.encode_json(generator_plan(manifest, plan, clock)))
    out = scratch / "plan-check"
    out.mkdir()
    try:
        result = subprocess.run([*generator_argv(scratch / "generator.py", path, out), "--plan-only"], cwd=scratch,
                                env=environment, capture_output=True, text=True, timeout=60,
                                stdin=subprocess.DEVNULL, check=False)
    except subprocess.TimeoutExpired:
        raise ops.OperationError("the signed generator did not check the plan within 60 s") from None
    reason = (result.stderr.strip().splitlines() or ["no reason given"])[-1][:300]
    ops.require(result.returncode == 0, f"the signed generator refused the plan: {reason}")


def stop_group(process):
    """Stop the generator's whole process group: SIGTERM, then SIGKILL after a grace period."""
    if process.poll() is not None:
        return
    try:
        os.killpg(process.pid, signal.SIGTERM)
        process.wait(timeout=KILL_GRACE_SECONDS)
    except subprocess.TimeoutExpired:
        try:
            os.killpg(process.pid, signal.SIGKILL)
        except ProcessLookupError:
            pass
        process.wait(timeout=30)
    except ProcessLookupError:
        process.wait(timeout=30)


def count_rows(path):
    if not path.is_file():
        return 0
    with path.open("rb") as rows:
        return sum(1 for _ in rows)


def run_generator(manifest, output, clock, prepared, deadline):
    target, scratch = prepared["target"], prepared["scratch"]
    plan = generator_plan(manifest, prepared["plan"], clock)
    stage.evidence_path(output / "plan.json", release.encode_json(plan))
    raw = output / "generator"
    raw.mkdir(mode=0o700)
    service = Series(output / "service.jsonl")
    cluster = names(manifest)["cluster"]
    status, overdue, failure = None, False, None
    process = subprocess.Popen(generator_argv(scratch / "generator.py", output / "plan.json", raw), cwd=scratch,
                               env=prepared["environment"], start_new_session=True, stdin=subprocess.DEVNULL)
    try:
        while status is None:
            try:
                response = target.aws("ecs", "describe-services", "--cluster", cluster, "--services", "query",
                                      "graph")
            except (ops.OperationError, release.ReleaseError) as error:
                # The group is stopped below and the rows are still counted before the run fails.
                failure = str(error)
                break
            service.write({"at": stamp(clock.now()), "services": [
                {key: item.get(key) for key in ("serviceName", "desiredCount", "runningCount", "pendingCount")}
                for item in response.get("services") or ()]})
            try:
                status = process.wait(timeout=min(manifest["limits"]["pollSeconds"], WAIT_SLICE_SECONDS))
            except subprocess.TimeoutExpired:
                if clock.monotonic() >= deadline:
                    overdue = True
                    break
    finally:
        # Every exit, including an AWS or evidence error above, stops the generator's group.
        stop_group(process)
        service.close()
    status = process.returncode
    summary_path = raw / "summary.json"
    summary = (release.json_object(release.limited_bytes(summary_path, 64 * 1024), "generator summary")
               if summary_path.is_file() else {})
    # Contract: one requests.jsonl row per POST sent, whatever else the generator records.
    lines, sent, bound = count_rows(raw / "requests.jsonl"), summary.get("requestsSent"), plan["maxRequests"]
    details = {"generator": {"path": manifest["generator"]["path"], "sha256": manifest["generator"]["sha256"],
                             "exit": status, "stoppedAtDeadline": overdue, "requestsSent": sent, "rows": lines,
                             "maxRequests": bound}}
    if lines > bound or (whole(sent, 0, 10**6) and sent > bound):
        return "OVER_REQUEST_BOUND", details
    if failure is not None:
        details["error"] = failure
        return "FAILED", details
    if summary_path.is_file():
        details["derivation"] = derive(scratch / "derive.py", raw, output / "derived")
    if overdue:
        return "DEADLINE", details
    if not whole(sent, 0, bound) or status not in (0, 3):
        return "FAILED", details
    if details["derivation"]["status"] != "DERIVED":
        return "DERIVE_FAILED", details
    return ("COMPLETE" if status == 0 and summary.get("status") == "COMPLETE" else "INCOMPLETE"), details


def derive(script, raw, derived):
    """Run the signed derive.py on the sealed raw files, then its byte-for-byte --check."""
    codes = []
    for check in (False, True):
        try:
            result = subprocess.run(derive_argv(script, raw, derived, check), cwd=script.parent,
                                    env={"PATH": os.defpath, "LANG": "C.UTF-8"}, capture_output=True,
                                    timeout=DERIVE_TIMEOUT_SECONDS, stdin=subprocess.DEVNULL, check=False)
            codes.append(result.returncode)
        except subprocess.TimeoutExpired:
            codes.append(None)
        if codes[-1] != 0:
            break
    files = {item.name: hashlib.sha256(item.read_bytes()).hexdigest()
             for item in sorted(derived.glob("*")) if item.is_file()} if derived.is_dir() else {}
    return {"status": "DERIVED" if codes == [0, 0] else "FAILED", "exitCodes": codes, "files": files}


def run_ingestion(manifest, output, clock, prepared, deadline):
    spec, poll = manifest["ingestion"], manifest["limits"]["pollSeconds"]
    target, where, bound, before = prepared["target"], prepared["where"], prepared["bound"], prepared["before"]
    lines = prepared["lines"]
    details = {"ingestion": spec, "vectorsBefore": before}
    sampler = Sampler(target, where, output, clock, poll)
    enqueued = Series(output / "enqueue.jsonl")
    try:
        sampler.sample()
        sent = []
        try:
            for position, (line, row) in enumerate(lines):
                sent.append(send(target, where, line, enqueued, f"shard-{position}"))
        except ops.OperationError:
            details["enqueue"] = {"messages": len(sent), "planned": len(lines)}
            return "ENQUEUE_INCOMPLETE", details
        details["enqueue"] = {"messages": len(sent), "chunks": prepared["chunks"],
                              "chunksPerMessageMax": max(row["recordCount"] for _, row in lines),
                              "lastSentAt": stamp(clock.now())}
        finished = sampler.until(drained(spec["drainSamples"], idle_workers=True, since=len(sampler.rows)),
                                 deadline)
    finally:
        enqueued.close()
        sampler.close()
    details["workers"] = fleet_summary(sampler.rows)
    after = vector_counts(target, where["vectorBucket"], bound)
    details["vectors"] = {"before": before, "after": after, "firstWrites": sum(after.values()) - sum(before.values())}
    if details["workers"]["maxDeadLetter"] > spec["priorDeadLetters"]:
        return "DEAD_LETTERED", details
    if not finished:
        return "DEADLINE", details
    if details["vectors"]["firstWrites"] != spec["expectedFirstWrites"]:
        return "UNEXPECTED_WRITES", details
    return "DRAINED", details


def run_recovery(manifest, output, clock, prepared, deadline):
    spec, recovery, poll = manifest["ingestion"], manifest["recovery"], manifest["limits"]["pollSeconds"]
    target, where, bound, before = prepared["target"], prepared["where"], prepared["bound"], prepared["before"]
    chosen = prepared["chosen"]
    # A record the worker cannot read as a LoadManifest: it is never deleted, so SQS redrives it.
    poison = json.dumps({POISON_KEY: "poison", "runId": manifest["runId"]}, separators=(",", ":"))
    details = {"ingestion": spec, "vectorsBefore": before}
    sampler = Sampler(target, where, output, clock, poll)
    enqueued = Series(output / "enqueue.jsonl")
    counts = [sum(before.values())]
    try:
        sampler.sample()
        send(target, where, poison, enqueued, "poison")
        dead_letters = spec["priorDeadLetters"] + 1
        if not sampler.until(lambda rows: rows[-1]["deadLetter"]["visible"] >= dead_letters and empty(rows[-1]),
                             deadline):
            details["failure"] = fleet_summary(sampler.rows)
            return "DEADLINE", details
        received = target.aws("sqs", "receive-message", "--queue-url", where["deadLetter"], "--attribute-names", "All",
                              "--max-number-of-messages", "10", "--visibility-timeout", "30",
                              "--wait-time-seconds", "10").get("Messages") or []
        # Read without deleting: the poison stays in the dead-letter queue as retained evidence.
        matches = [message for message in received if message.get("Body") == poison]
        ops.require(len(matches) == 1, "the dead-letter queue does not hold the injected poison message")
        evidence = matches[0]
        details["failure"] = {"deadLetterDepth": sampler.rows[-1]["deadLetter"]["visible"],
                              "deadLetterMessage": {key: evidence.get(key) for key in ("MessageId", "MD5OfBody",
                                                                                         "Attributes")},
                              "poisonSha256": hashlib.sha256(poison.encode()).hexdigest()}
        for label in ("corrected", "replay"):
            send(target, where, chosen, enqueued, label)
            if not sampler.until(drained(spec["drainSamples"], idle_workers=False, since=len(sampler.rows)),
                                 deadline):
                details["recovery"] = {"firstWrites": [b - a for a, b in zip(counts, counts[1:])]}
                return "DEADLINE", details
            counts.append(sum(vector_counts(target, where["vectorBucket"], bound).values()))
    finally:
        enqueued.close()
        sampler.close()
    writes = [after - prior for prior, after in zip(counts, counts[1:])]
    details["recovery"] = {"firstWrites": writes, "expectedFirstWrites": recovery["expectedFirstWrites"],
                           "lineSha256": recovery["lineSha256"]}
    details["workers"] = fleet_summary(sampler.rows)
    return ("RECOVERED" if writes == recovery["expectedFirstWrites"] else "UNEXPECTED_WRITES"), details


# ---- dispatch ---------------------------------------------------------------------------------

SUCCESS = {"trace-reuse": "REUSED_INTEGRATED_TRACE", "backlog-record": "REUSED_INGESTION_TRACE",
           "vector-ingestion": "DRAINED", "query-load": "COMPLETE", "retrieval-modes": "COMPLETE",
           "embedding-recovery": "RECOVERED"}
LIVE = {"vector-ingestion": (prepare_ingestion, run_ingestion),
        "embedding-recovery": (prepare_recovery, run_recovery),
        "query-load": (prepare_generator, run_generator),
        "retrieval-modes": (prepare_generator, run_generator)}


def execute(args, data, manifest):
    mode = manifest["mode"]
    clock = Clock()
    ops.require(not any((args.run_gate, args.plan)), "window modes take no --run-gate or --plan")
    ops.require((args.deployment_receipt is None) == (mode in RECORD_MODES),
                "only a live window mode takes --deployment-receipt")
    digest = hashlib.sha256(data).hexdigest()
    ops.require(release.clean_commit() == manifest["commit"], "experiment commit differs from the clean checkout")
    gate_commit = stage.approval_snapshot(manifest, data, digest)
    approval = cost_approval(manifest, gate_commit)
    with TemporaryDirectory(prefix="scholarchain-window-") as temporary:
        scratch = Path(temporary).resolve()
        recorded, prepared = None, None
        if mode in RECORD_MODES:
            # A record makes no cloud call; it is checked in full before any evidence exists.
            recorded = (run_trace if mode == "trace-reuse" else run_record)(manifest)
        else:
            deployed, stop_at = window_receipt(args, manifest, clock)
            approval.update(runtimeStopAt=stamp(stop_at),
                            deploymentReceiptSha256=manifest["deploymentReceiptSha256"])
            target = ops.Target(argparse.Namespace(account=manifest["account"], profile=manifest["profile"],
                                                   environment=manifest["environment"]))
            target.env.update(AWS_IGNORE_CONFIGURED_ENDPOINT_URLS="true", AWS_CLI_AUTO_PROMPT="off")
            # Every read-only check runs here; a refusal leaves no evidence folder and the run ID unused.
            prepared = LIVE[mode][0](manifest, target, scratch, deployed, clock)
        output = release.path_below_target(
            release.ROOT / "scripts/target/experiments" / manifest["commit"] / manifest["runId"], durable=True,
        )
        output.mkdir(mode=0o700, parents=True, exist_ok=False)
        stage.evidence_path(output / "manifest.json", data)
        result = {key: value for key, value in manifest.items() if key != "state"}
        result.update(manifestSha256=digest, approvalGitCommit=gate_commit, approval=approval,
                      attemptStartedAt=stamp(clock.now()), status="STARTED")
        stage.evidence_path(output / "attempt.json", release.encode_json(result))
        ops.step(f"window experiment {manifest['experimentId']} {mode} runId={manifest['runId']}")
        status, details = "FAILED", {}
        try:
            if mode in RECORD_MODES:
                status, details = recorded
            else:
                deadline = clock.monotonic() + manifest["limits"]["workflowSeconds"]
                status, details = LIVE[mode][1](manifest, output, clock, prepared, deadline)
        except (ops.OperationError, release.ReleaseError) as error:
            details = {"error": str(error)}
            raise
        finally:
            result.update(details, status=status, attemptEndedAt=stamp(clock.now()))
            stage.evidence_path(output / "result.json", release.encode_json(result))
            ops.step(f"window experiment {status} evidence {output.relative_to(release.ROOT)}")
    ops.require(status == SUCCESS[mode], f"window experiment did not succeed ({status})")
