"""Launch the one-shot private Neptune loader for one signed course window (corrected R6 contract).

Every input is signed: the human gate on local main pins the window, the loader task, cluster,
Neptune resource and publication run; the signed backend selects the Terraform state whose
`neptune_loader_launch` output gives the private network; the live task definition must match.
Per attempt N the launcher creates `loader.intent.json` once, `loader.attempt-N.json` exclusively,
checks the watcher's seal, calls ECS RunTask once with an idempotency token, records the task ARN
durably in `loader.task-N.json`, waits for the task to stop and rewrites `loader.json` (every
attempt, in order) atomically. It re-runs only after a `pending` outcome. An unclear RunTask result
writes no receipt entry and is never resubmitted; a later invocation resumes a recorded task
without a second RunTask; any AWS CLI or response fault after a recorded RunTask is held, never
refused. A recorded task that has aged out of DescribeTasks is an operator stop, never a rerun.
Exit codes: 0 verified load, 3 still pending, 4 held or terminal failure, 1 refused before any launch.
"""

import argparse
from contextlib import contextmanager
from datetime import datetime, timedelta, timezone
import fcntl
import hashlib
import json
import os
from pathlib import Path
import re
import sys
import time

if __package__:
    from . import phase12_ops as ops, release_tools, window_teardown as window
else:
    import phase12_ops as ops
    import release_tools
    import window_teardown as window


CONTAINER = window.LOADER_CONTAINER
LOG_GROUP = "/scholarchain/{environment}/ecs/neptune-loader"
FIRST_LAUNCH_MARGIN = timedelta(minutes=3)  # ECS start plus one 35 s advance inside the IAM lease
POLL_SECONDS = 10
RERUN_SECONDS = 20
LOG_READS = 6
MAX_ATTEMPTS = 20
MAX_WAIT_SECONDS = 3600
# RunTask's eventual consistency lasts seconds and ECS lists a stopped task for about an hour, so a
# recorded task still MISSING this long after its attempt record has aged out of DescribeTasks.
AGED_OUT = timedelta(minutes=15)
# RunTask errors that prove no task was created; anything else is an unclear result.
DEFINITIVE_REFUSALS = frozenset({
    "AccessDeniedException", "InvalidParameterException", "ClientException", "ClusterNotFoundException",
    "PlatformUnknownException", "PlatformTaskDefinitionIncompatibilityException", "UnsupportedFeatureException",
    "BlockedException",
})
EXIT_VERIFIED, EXIT_REFUSED, EXIT_PENDING, EXIT_HELD = 0, 1, 3, 4


class Held(ops.OperationError):
    """Stop without launching again; the watcher reconciles what is on disk."""


def held(condition, message):
    if not condition:
        raise Held(message)


def _now():
    return datetime.now(timezone.utc)


def stamp(value):
    """UTC whole seconds `YYYY-MM-DDTHH:MM:SSZ`, fraction cut off (the watcher's `_STAMP`)."""
    if value is None:
        return None
    if isinstance(value, (int, float)) and not isinstance(value, bool):
        moment = datetime.fromtimestamp(int(value), timezone.utc)
    else:
        ops.require(isinstance(value, str), "ECS returned an invalid timestamp")
        try:
            moment = datetime.fromisoformat(value)
        except ValueError:
            raise ops.OperationError("ECS returned an invalid timestamp") from None
        ops.require(moment.tzinfo is not None, "ECS returned a timestamp without a zone")
    return moment.astimezone(timezone.utc).replace(microsecond=0).strftime("%Y-%m-%dT%H:%M:%SZ")


class Approval:
    def __init__(self, args, target):
        commit = ops.clean_commit()
        names = ("APPROVED-COMMIT", "APPROVED-ENVIRONMENT", "BUDGET-REMAINING-USD",
                 *(f"APPROVED-WINDOW-{key}" for key in ("ACCOUNT", "PROFILE", "RUN-ID", "LAUNCH-BY", "BACKEND-SHA256",
                                                       "LOADER-SAMPLE", "LOADER-TASK-DEFINITION-ARN",
                                                       "LOADER-CLUSTER-ARN", "LOADER-NEPTUNE-RESOURCE-ID",
                                                       "LOADER-PUBLICATION-RUN-ID")),
                 "APPROVED-LOADER-MAX-ATTEMPTS", "LOADER-COST-ESTIMATE-USD")
        raw = ops.gate_fields(args.human_gate, *names)
        values = {name.removeprefix("APPROVED-WINDOW-"): value for name, value in raw.items()}
        ops.require(raw["APPROVED-COMMIT"] == commit and raw["APPROVED-ENVIRONMENT"] == target.environment
                    and values["ACCOUNT"] == target.account and values["PROFILE"] == target.profile
                    and values["RUN-ID"] == args.run_id and re.fullmatch(ops.RUN_ID, args.run_id),
                    "human gate does not approve this release, account, profile or window run")
        attempts = values["APPROVED-LOADER-MAX-ATTEMPTS"]
        ops.require(re.fullmatch(r"[1-9][0-9]?", attempts) and int(attempts) <= MAX_ATTEMPTS,
                    f"approved loader attempts must be 1 to {MAX_ATTEMPTS}")
        cost, balance = ops.usd(values["LOADER-COST-ESTIMATE-USD"]), ops.usd(values["BUDGET-REMAINING-USD"])
        ops.require(0 < cost <= balance, "loader cost estimate must be positive and fit the remaining budget")
        ops.require(0 < args.wait_seconds <= MAX_WAIT_SECONDS, f"--wait-seconds must be 1 to {MAX_WAIT_SECONDS}")
        backend = args.backend_config.resolve()
        ops.require(ops.sha256(backend) == values["BACKEND-SHA256"], "backend file differs from the signed backend")
        self.commit, self.run_id, self.backend = commit, args.run_id, backend
        self.launch_by_text = values["LAUNCH-BY"]
        self.launch_by = window._stamp(self.launch_by_text, "launch cutoff")
        self.max_attempts, self.cost, self.wait_seconds = int(attempts), str(cost), args.wait_seconds
        self.loader = window._loader_pins(target.account, values, args.loader_evidence.resolve())
        self.target = {"account": target.account, "commit": commit, "environment": target.environment,
                       "region": ops.REGION}

    def keys(self):
        """The signed window keys every launcher file carries."""
        loader = self.loader
        return {"schemaVersion": 1, **self.target, "runId": self.run_id, "sample": loader.sample,
                "taskDefinitionArn": loader.task_definition, "clusterArn": loader.cluster_arn,
                "neptuneClusterResourceId": loader.neptune_cluster_id}


def verify_launch(target, approval):
    """The Terraform launch descriptor and the live task definition must match the signed pins."""
    target.identify()
    target.init(approval.backend)
    descriptor = ops.parse_json(target.tf("output", "-json", "neptune_loader_launch"), "loader launch output")
    ops.require(isinstance(descriptor, dict),
                "Terraform withholds the loader launch: the window is retiring or the loader is not eligible")
    loader = approval.loader
    network = descriptor.get("networkConfiguration")
    vpc = network.get("awsvpcConfiguration") if isinstance(network, dict) else None
    publication = descriptor.get("publication")
    expected = {
        "schemaVersion": 1, "accountId": target.account, "region": ops.REGION, "environment": target.environment,
        "launchBy": approval.launch_by_text, "windowRunId": approval.run_id, "releaseRevision": approval.commit,
        "clusterArn": loader.cluster_arn, "taskDefinitionArn": loader.task_definition, "launchType": "FARGATE",
        "taskCount": 1,
    }
    ops.require(all(descriptor.get(key) == value for key, value in expected.items()),
                "Terraform loader launch output differs from the signed window, release or task")
    ops.require(isinstance(publication, dict) and publication.get("accountId") == target.account
                and publication.get("clusterResourceId") == loader.neptune_cluster_id
                and publication.get("runId") == loader.publication_run_id,
                "Terraform loader publication differs from the signed Neptune resource or publication run")
    ops.require(isinstance(network, dict) and network.keys() == {"awsvpcConfiguration"} and isinstance(vpc, dict)
                and vpc.keys() == {"assignPublicIp", "subnets", "securityGroups"}
                and vpc["assignPublicIp"] == "DISABLED"
                and isinstance(vpc["subnets"], list) and 0 < len(vpc["subnets"]) <= 6
                and all(release_tools.matches(r"subnet-[0-9a-f]{4,32}", item) for item in vpc["subnets"])
                and isinstance(vpc["securityGroups"], list) and len(vpc["securityGroups"]) == 1
                and release_tools.matches(r"sg-[0-9a-f]{4,32}", vpc["securityGroups"][0]),
                "loader network must be private subnets with one security group and no public IP")
    definition = target.aws("ecs", "describe-task-definition", "--task-definition", loader.task_definition)
    definition = definition.get("taskDefinition") if isinstance(definition, dict) else None
    containers = definition.get("containerDefinitions") if isinstance(definition, dict) else None
    ops.require(isinstance(containers, list) and len(containers) == 1 and isinstance(containers[0], dict),
                "live loader task definition is not the single-container pinned revision")
    container = containers[0]
    logging = container.get("logConfiguration") or {}
    options = logging.get("options") if isinstance(logging, dict) else None
    ops.require(definition.get("taskDefinitionArn") == loader.task_definition and definition.get("status") == "ACTIVE"
                and definition.get("family") == window.LOADER_FAMILY
                and definition.get("taskRoleArn") == descriptor.get("taskRoleArn")
                and definition.get("executionRoleArn") == descriptor.get("executionRoleArn")
                and container.get("name") == CONTAINER and container.get("image") == descriptor.get("image")
                and isinstance(options, dict) and logging.get("logDriver") == "awslogs"
                and options.get("awslogs-group") == LOG_GROUP.format(environment=target.environment)
                and release_tools.matches(r"[a-z]{1,32}", options.get("awslogs-stream-prefix")),
                "live loader task definition differs from the signed task, roles, image or log group")
    ops.step(f"loader launch verified task={loader.task_definition} subnets={len(vpc['subnets'])} public-ip=DISABLED")
    return {"network": {"awsvpcConfiguration": vpc}, "logGroup": options["awslogs-group"],
            "logPrefix": options["awslogs-stream-prefix"]}


@contextmanager
def exclusive(loader):
    path = loader.evidence.parent / f".{loader.evidence.name}.launcher.lock"
    with open(path, "a", encoding="utf-8") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise Held("another launcher holds this window's evidence directory") from None
        yield


def task_record(loader, number):
    return loader.evidence.with_suffix(f".task-{number}.json")


def recorded_run_task(loader):
    """True once any attempt of this window recorded a RunTask result (a task ARN)."""
    prefix = f"{loader.evidence.stem}.task-"
    return any(entry.startswith(prefix) and entry.endswith(".json") for entry in os.listdir(loader.evidence.parent))


def aged_after(loader, number):
    """The moment after which a MISSING answer for attempt `number` means the task aged out."""
    record = release_tools.json_object(release_tools.limited_bytes(loader.attempt(number)), "loader attempt record")
    return window._stamp(record.get("createdAt"), "loader attempt createdAt") + AGED_OUT


def read_receipt(approval):
    loader = approval.loader
    if not os.path.lexists(loader.evidence):
        return {**approval.keys(), "attempts": []}
    document = release_tools.json_object(release_tools.limited_bytes(loader.evidence, maximum=1024 * 1024),
                                         "loader receipt")
    held(isinstance(document.get("attempts"), list)
                and {key: document.get(key) for key in approval.keys()} == approval.keys()
                and document.keys() == approval.keys().keys() | {"attempts"},
                "the loader receipt is not this signed window's receipt")
    return document


def write_receipt(approval, document):
    """Rewrite the receipt atomically: a temporary file, then a rename."""
    path = approval.loader.evidence
    scratch = path.with_name(f".{path.name}.{os.getpid()}.tmp")
    with open(scratch, "xb") as out:
        out.write(release_tools.encode_json(document))
        out.flush()
        os.fsync(out.fileno())
    os.replace(scratch, path)
    ops.step(f"loader receipt {path} attempts={len(document['attempts'])} sha256={ops.sha256(path)}")


def outcome(entry):
    if entry["launch"] is None:
        return "refused"
    task, output = entry["task"] or {}, entry["loader"]
    name = output.get("outcome") if isinstance(output, dict) else None
    if name == "pending" and task.get("exitCode") == 3:
        return "pending"
    if name == "verified" and task.get("exitCode") == 0:
        return "verified"
    return "terminal"


def log_stream(launch, task_arn):
    return f"{launch['logPrefix']}/{CONTAINER}/{task_arn.rsplit('/', 1)[1]}"


def loader_document(target, launch, task_arn):
    """The one outcome document the container printed, copied verbatim, or None when unclear."""
    stream = log_stream(launch, task_arn)
    try:
        reply = target.aws("logs", "get-log-events", "--log-group-name", launch["logGroup"],
                           "--log-stream-name", stream, "--start-from-head", "--limit", "1000")
    except ops.AwsCommandError as error:
        if error.code == "ResourceNotFoundException":
            return None, False
        raise
    found = []
    for event in reply.get("events", []) if isinstance(reply, dict) else []:
        message = event.get("message") if isinstance(event, dict) else None
        try:
            value = json.loads(message) if isinstance(message, str) else None
        except ValueError:
            continue
        if isinstance(value, dict) and "schemaVersion" in value and "outcome" in value:
            found.append(value)
    return (found[0] if len(found) == 1 else None), len(found) > 1


def aged_out(target, launch, task_arn):
    """The operator stop for a recorded task ECS no longer lists, with the durable log evidence."""
    try:
        document, ambiguous = loader_document(target, launch, task_arn)
    except ops.OperationError:
        document, ambiguous = None, False
    seen = ("more than one outcome document" if ambiguous else "no outcome document" if document is None
            else f"outcome={document.get('outcome')} loadId={document.get('loadId')}")
    return Held(f"loader task {task_arn} aged out of DescribeTasks, so its stop facts are gone; the launcher "
                "never relaunches it and every invocation gives this same answer. Operator stop: settle the "
                f"window by hand from the loader log {launch['logGroup']} {log_stream(launch, task_arn)} "
                f"({seen}) and the Neptune load status")


def finish(target, approval, launch, task_arn, deadline, sleep, monotonic, now, aged_at):
    """Wait for the task to stop and build its receipt entry; an expired wait leaves the attempt open."""
    loader = approval.loader
    while True:
        # DescribeTasks is eventually consistent right after RunTask, and the CLI makes one attempt
        # (AWS_MAX_ATTEMPTS=1): a MISSING answer, an AWS error or an unreachable CLI (connect
        # error, read timeout, exit 255) is waited out, never resubmitted.
        task, transient = None, None
        try:
            reply = target.aws("ecs", "describe-tasks", "--cluster", loader.cluster_arn, "--tasks", task_arn)
        except ops.AwsCommandError as error:
            transient = error.code
        except ops.OperationError:
            transient = "unreachable"
        else:
            tasks = reply.get("tasks") if isinstance(reply, dict) else None
            failures = reply.get("failures") if isinstance(reply, dict) else None
            if tasks == [] and failures == [{"arn": task_arn, "reason": "MISSING"}]:
                if now() >= aged_at:
                    raise aged_out(target, launch, task_arn)
                transient = "MISSING"
            else:
                held(isinstance(tasks, list) and len(tasks) == 1 and tasks[0].get("taskArn") == task_arn,
                     "the launched loader task description is inconsistent; it is never resubmitted")
                task = tasks[0]
        if task is not None and task.get("lastStatus") == "STOPPED":
            break
        if monotonic() >= deadline:
            state = f"is not readable ({transient})" if transient else "has not stopped"
            raise Held(f"loader task {task_arn} {state} within --wait-seconds; rerun the launcher, which "
                       "resumes this recorded task and never sends a second RunTask for it")
        if transient:
            ops.step(f"loader task {task_arn} not readable yet ({transient}); retry in {POLL_SECONDS}s")
        sleep(POLL_SECONDS)
    containers = [item for item in task.get("containers", []) if item.get("name") == CONTAINER]
    held(len(containers) == 1, "the stopped loader task has no single loader container")
    exit_code = containers[0].get("exitCode")
    facts = {"lastStatus": "STOPPED", "stopCode": task.get("stopCode"), "stoppedReason": task.get("stoppedReason"),
             "startedAt": stamp(task.get("startedAt")), "stoppedAt": stamp(task.get("stoppedAt")),
             "exitCode": exit_code if type(exit_code) is int else None}
    document = None
    if facts["exitCode"] is not None:
        for read in range(LOG_READS):
            try:
                document, ambiguous = loader_document(target, launch, task_arn)
            except ops.OperationError as error:
                ops.step(f"loader log not readable yet ({getattr(error, 'code', 'unreachable')})")
                document, ambiguous = None, False
            if document is not None or ambiguous:
                break
            if read + 1 < LOG_READS:
                sleep(POLL_SECONDS)
    ops.step(f"loader task {task_arn} stopped exit={facts['exitCode']} "
             f"outcome={document.get('outcome') if document else None}")
    return {"launch": {"taskArn": task_arn}, "task": facts, "loader": document}


def run_task(target, approval, launch, number):
    """Returns the task ARN, None for a definitive refusal; raises Held when the result is unclear."""
    loader = approval.loader
    token = hashlib.sha256(f"{approval.commit}:{approval.run_id}:{loader.task_definition}:{number}".encode()).hexdigest()
    ops.step(f"loader attempt {number} RunTask {loader.task_definition}")
    try:
        reply = target.aws(
            "ecs", "run-task", "--cluster", loader.cluster_arn, "--task-definition", loader.task_definition,
            "--launch-type", "FARGATE", "--count", "1",
            "--network-configuration", json.dumps(launch["network"], separators=(",", ":"), sort_keys=True),
            "--started-by", f"scholarchain-loader-{approval.run_id}", "--client-token", token, timeout=45,
        )
    except ops.AwsCommandError as error:
        if error.code in DEFINITIVE_REFUSALS:
            ops.step(f"loader attempt {number} refused by ECS: {error.code}")
            return None
        raise Held(f"RunTask result is unclear ({error.code}); attempt {number} is never resubmitted") from None
    except ops.OperationError as error:
        raise Held(f"RunTask result is unclear ({error}); attempt {number} is never resubmitted") from None
    tasks = reply.get("tasks") if isinstance(reply, dict) else None
    failures = reply.get("failures") if isinstance(reply, dict) else None
    pattern = rf"arn:aws:ecs:{ops.REGION}:{approval.target['account']}:task/{window.LOADER_CLUSTER}/[0-9a-f]{{32}}"
    if isinstance(tasks, list) and len(tasks) == 1 and release_tools.matches(pattern, tasks[0].get("taskArn")):
        return tasks[0]["taskArn"]
    if tasks == [] and isinstance(failures, list) and failures:
        ops.step(f"loader attempt {number} refused by ECS: {json.dumps(failures, sort_keys=True)[:300]}")
        return None
    raise Held(f"RunTask returned an unclear result; attempt {number} is never resubmitted")


def start_attempt(target, approval, launch, number, now):
    loader = approval.loader
    try:
        running = window._loader_tasks(target, loader, "RUNNING")
    except ops.NatDrainError as error:
        raise Held(f"{error}; nothing was recorded for attempt {number}, rerun the launcher") from None
    held(not running, "a loader task of this family is already running; wait for it to stop")
    first = not os.path.lexists(loader.intent)
    if first:
        ops.require(now() + FIRST_LAUNCH_MARGIN <= approval.launch_by,
                    "too close to the signed launch cutoff: the loader's IAM lease would end mid-run")
    created = now().strftime("%Y-%m-%dT%H:%M:%SZ")
    # Contract step 1: the window's intent, once.
    if not window._create_once(loader.intent, {**approval.keys(), "createdAt": created}):
        existing = release_tools.json_object(release_tools.limited_bytes(loader.intent), "loader intent")
        ops.require({key: existing.get(key) for key in approval.keys()} == approval.keys(),
                    "the existing loader intent belongs to another window")
    # Step 2: this attempt's record, exclusively, one above the highest existing number.
    held(window._create_once(loader.attempt(number), {**approval.keys(), "attempt": number, "createdAt": created}),
         f"loader attempt record {number} already exists (another launcher)")
    # Step 3: the watcher's seal proves nothing launched; never launch after it. The watcher never
    # proves absence while an intent exists, so settle the window with the attempts so far (none).
    if os.path.lexists(loader.seal):
        if not os.path.lexists(loader.evidence):
            window._create_once(loader.evidence, {**approval.keys(), "attempts": []})
        raise Held("the watcher sealed this window; the launcher stops without RunTask")
    task_arn = run_task(target, approval, launch, number)  # Step 4
    if task_arn is not None:
        held(window._create_once(task_record(loader, number), {**approval.keys(), "attempt": number,
                                                                "taskArn": task_arn}),
             f"loader task record {number} already exists")
    return task_arn


def launch(args, target, *, now=_now, sleep=time.sleep, monotonic=time.monotonic):
    approval = Approval(args, target)
    loader = approval.loader
    ops.require(loader.evidence.suffix == ".json" and loader.evidence.parent.is_dir(),
                "--loader-evidence must be a .json path in an existing directory")
    launch_spec = verify_launch(target, approval)
    deadline = monotonic() + approval.wait_seconds
    try:
        with exclusive(loader):
            return attempts(target, approval, launch_spec, deadline, now, sleep, monotonic)
    except Held as error:
        print(f"==> loader launch held: {error}", file=sys.stderr, flush=True)
        return EXIT_HELD
    except (ops.OperationError, release_tools.ReleaseError) as error:
        if not recorded_run_task(loader):
            raise  # refused before any launch
        print(f"==> loader launch held: {error}; a RunTask is recorded, so rerun the launcher, which resumes "
              "it and never sends a second RunTask", file=sys.stderr, flush=True)
        return EXIT_HELD


def attempts(target, approval, launch_spec, deadline, now, sleep, monotonic):
    """Advance the window's attempts until a verified load, a terminal outcome or the signed bounds."""
    loader = approval.loader
    while True:
        document = read_receipt(approval)
        entries = document["attempts"]
        records = window._recorded_attempts(loader)
        if records == len(entries) + 1:
            # An attempt record without an entry: resume its recorded task, never resubmit.
            path = task_record(loader, records)
            if not os.path.lexists(path) and os.path.lexists(loader.seal):
                raise Held("the watcher sealed this window before attempt "
                           f"{records} launched; nothing more runs")
            held(os.path.lexists(path), f"attempt {records} has no recorded RunTask result; "
                 "it is never resubmitted (the watcher holds deletion)")
            recorded = release_tools.json_object(release_tools.limited_bytes(path), "loader task record")
            held(recorded.get("attempt") == records and isinstance(recorded.get("taskArn"), str)
                 and {key: recorded.get(key) for key in approval.keys()} == approval.keys(),
                 f"loader task record {records} belongs to another window")
            entry = finish(target, approval, launch_spec, recorded["taskArn"], deadline, sleep, monotonic, now,
                           aged_after(loader, records))
            write_receipt(approval, {**document, "attempts": [*entries, entry]})
            continue
        held(records == len(entries), "loader attempt records and receipt entries disagree")
        if entries:
            verdict = outcome(entries[-1])
            if verdict == "verified":
                ops.step(f"loader verified load {entries[-1]['loader'].get('loadId')}")
                return EXIT_VERIFIED
            if verdict != "pending":
                ops.step(f"loader stopped on a {verdict} attempt; the watcher records it")
                return EXIT_HELD
            if len(entries) >= approval.max_attempts or monotonic() >= deadline:
                ops.step("loader load still pending at the signed attempt limit or wait; the watcher retries")
                return EXIT_PENDING
            sleep(RERUN_SECONDS)
        number = records + 1
        task_arn = start_attempt(target, approval, launch_spec, number, now)
        if task_arn is None:
            write_receipt(approval, {**document, "attempts": [
                *entries, {"launch": None, "task": None, "loader": None}]})
            return EXIT_HELD
        entry = finish(target, approval, launch_spec, task_arn, deadline, sleep, monotonic, now,
                       aged_after(loader, number))
        write_receipt(approval, {**document, "attempts": [*entries, entry]})


def parser():
    result = argparse.ArgumentParser(prog="bash scripts/launch-neptune-loader.sh", description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    result.add_argument("--environment", choices=("course",), required=True)
    for option in ("account", "profile", "run-id", "human-gate"):
        result.add_argument(f"--{option}", required=True)
    result.add_argument("--backend-config", type=Path, required=True, help="the signed backend file")
    result.add_argument("--loader-evidence", type=Path, required=True,
                        help="receipt path the watcher signs as --loader-evidence, for example OUT/loader.json")
    result.add_argument("--wait-seconds", type=int, default=1200,
                        help=f"bounded wait across attempts, 1 to {MAX_WAIT_SECONDS} (default 1200)")
    return result


def main(argv=None):
    args = parser().parse_args(argv)
    try:
        return launch(args, ops.Target(args))
    except (Held, window.WindowHeld) as error:
        print(f"==> loader launch held: {error}", file=sys.stderr)
        return EXIT_HELD
    except (ops.OperationError, release_tools.ReleaseError) as error:
        print(f"==> loader launch refused: {error}", file=sys.stderr)
        return EXIT_REFUSED
    except (AttributeError, KeyError, OSError, TypeError, ValueError):
        print("==> loader launch held: invalid or unavailable response or artifact", file=sys.stderr)
        return EXIT_HELD


if __name__ == "__main__":
    sys.exit(main())
