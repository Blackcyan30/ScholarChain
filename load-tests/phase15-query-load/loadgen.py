"""Bounded query load generator (experiment D) and retrieval-mode driver (experiment E).

Standard library only, one self-contained file (the runner executes a scratch copy).
Every POST and GET it sends becomes one raw row; failed, timed-out and unsent work stays in
the raw data.
Raw files are created exclusively, sealed read-only and hashed in `generator.json`.
The bearer token is read at runtime and is never printed, logged or written.
"""

import argparse
import hashlib
import http.client
import ipaddress
import json
import math
import os
import re
import signal
import socket
import ssl
import stat
import subprocess
import sys
import threading
import time
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import urlsplit

GENERATOR = Path(__file__).resolve()
REPO = GENERATOR.parents[2]
GENERATOR_PATH = "load-tests/phase15-query-load/loadgen.py"
REGION = "us-east-2"
SCHEMA = "scholarchain.loadtest.v1"
MAX_MANIFEST_BYTES = 64 * 1024
MAX_PLAN_BYTES = 256 * 1024
MAX_PIN_BYTES = 1024 * 1024
MAX_RESPONSE_BYTES = 300 * 1024
MAX_STORED_BODY_BYTES = 300 * 1024
TOKEN_PATTERN = r"[A-Za-z0-9._~+/=-]{1,8192}"
SECRET_ARN = r"arn:aws:secretsmanager:us-east-2:[0-9]{12}:secret:[A-Za-z0-9/_+=.@-]{1,512}"
EVIDENCE_ID = r"evidence:[0-9a-f]{32}"
# The applied ALB host shape (scripts/lib/phase12_ops.py ALB_HOST); a live token goes nowhere else.
ALB_HOST = r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.us-east-2\.elb\.amazonaws\.com"
DERIVATION_PATH = "load-tests/phase15-query-load/derive.py"
# Slack for the whole-request watchdog beyond max_request_elapsed_ms, counted in the bounds.
REQUEST_GRACE_SECONDS = 5
MODES = ("graph-only", "vector-only", "fused")
# Hard caps compiled into the generator: no manifest or plan can raise them (Plan A, ranks 3, 4).
HARD = {
    "d_posts": 300, "d_clients": 100, "d_level_seconds": 600, "d_pause_seconds": 120,
    "e_posts": 90, "e_gets": 900, "e_gets_per_response": 10, "e_seconds": 1800,
    "request_ms": 20000,
}
DEFAULT_TOKEN_ENV = "SCHOLARCHAIN_SMOKE_BEARER_TOKEN"
# Runner mode: the values the D and E manifests sign (until plan.json carries them).
DEFAULT_RETRIEVAL = {"graphLimit": 8, "vectorLimit": 5, "maxPathDepth": 2}
DEFAULT_PAUSE_SECONDS = 30
# Runner mode ends this long before deadlineUtc so the files are sealed before any SIGTERM.
SEAL_MARGIN_SECONDS = 10
# A reply nested deeper than this is not a query answer; it is recorded as invalid.
MAX_JSON_DEPTH = 64
class StopFlag:
    """A lock-free flag a signal handler may set; waiters poll it with short sleeps.

    threading.Event is unsafe here: its set() takes a lock that Event.wait() in the main
    thread may hold when the handler runs, so one SIGTERM could hang the generator.
    """

    POLL_SECONDS = 0.05

    def __init__(self):
        self.flag = False

    def set(self):
        self.flag = True

    def clear(self):
        self.flag = False

    def is_set(self):
        return self.flag

    def wait(self, seconds):
        end = time.monotonic() + seconds
        while not self.flag and time.monotonic() < end:
            time.sleep(min(self.POLL_SECONDS, max(0.0, end - time.monotonic())))
        return self.flag


# Set by SIGTERM (the runner's deadline): no new request starts; the files are sealed.
STOP = StopFlag()


def on_sigterm(signum, frame):
    """Only sets a plain attribute: never blocks, whatever the main thread holds."""
    STOP.set()


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def utc_now():
    return datetime.now(timezone.utc).isoformat(timespec="microseconds").replace("+00:00", "Z")


def sha256_bytes(data):
    return hashlib.sha256(data).hexdigest()


def strict_json(data, label):
    def unique(pairs):
        result = {}
        for key, value in pairs:
            require(key not in result, f"{label}: duplicate field {key}")
            result[key] = value
        return result

    def constant(value):
        raise ValueError(f"{label}: nonfinite value {value}")

    try:
        return json.loads(data, object_pairs_hook=unique, parse_constant=constant)
    except (ValueError, UnicodeDecodeError, RecursionError) as error:
        if isinstance(error, ValueError) and not isinstance(error, json.JSONDecodeError) \
                and str(error).startswith(label):
            raise
        raise ValueError(f"{label}: invalid JSON") from None


def read_bounded(path, limit, label):
    with Path(path).open("rb") as stream:
        data = stream.read(limit + 1)
    require(len(data) <= limit, f"{label} exceeds {limit} bytes")
    return data


def read_manifest(path):
    data = read_bounded(path, MAX_MANIFEST_BYTES, "manifest")
    manifest = strict_json(data, "manifest")
    require(isinstance(manifest, dict), "manifest must be an object")
    return manifest, data


def pinned(pin, root, label):
    """Return the bytes of a {path, sha256} pin below root, refusing a stale digest."""
    require(isinstance(pin, dict) and set(pin) == {"path", "sha256"}
            and isinstance(pin["path"], str) and isinstance(pin["sha256"], str),
            f"{label} pin must be exactly path and sha256")
    relative = Path(pin["path"])
    require(not relative.is_absolute() and ".." not in relative.parts,
            f"{label} pin path must stay inside the repository")
    data = read_bounded(Path(root) / relative, MAX_PIN_BYTES, label)
    require(sha256_bytes(data) == pin["sha256"], f"stale {label} pin for {pin['path']}")
    return data


def integer(value, label, low, high):
    require(type(value) is int and low <= value <= high,
            f"{label} must be an integer from {low} to {high} (hard cap)")
    return value


def retrieval_settings(configuration):
    retrieval = configuration.get("retrieval")
    require(isinstance(retrieval, dict)
            and set(retrieval) == {"graphLimit", "vectorLimit", "maxPathDepth"},
            "retrieval must set graphLimit, vectorLimit and maxPathDepth")
    return {"graphLimit": integer(retrieval["graphLimit"], "graphLimit", 1, 1000),
            "vectorLimit": integer(retrieval["vectorLimit"], "vectorLimit", 1, 200),
            "maxPathDepth": integer(retrieval["maxPathDepth"], "maxPathDepth", 0, 6)}


def checked_questions(cohort):
    questions = cohort.get("questions") if isinstance(cohort, dict) else None
    require(isinstance(questions, list) and questions
            and all(isinstance(q, dict) and isinstance(q.get("id"), str)
                    and isinstance(q.get("question"), str) and 0 < len(q["question"]) <= 320
                    for q in questions), "query cohort needs bounded questions with IDs")
    return questions


def checked_cases(benchmark, count):
    cases = benchmark.get("cases") if isinstance(benchmark, dict) else None
    require(isinstance(cases, list) and cases
            and all(isinstance(c, dict) and isinstance(c.get("id"), str)
                    and isinstance(c.get("question"), str) for c in cases),
            "benchmark needs cases with IDs and questions")
    require(len({c["id"] for c in cases}) == len(cases) == count,
            "benchmark case count mismatch")
    return cases


def case_mode_cells(cases):
    cells = []
    for index, case in enumerate(cases):
        rotation = index % len(MODES)
        for mode in MODES[rotation:] + MODES[:rotation]:
            cells.append({"case_id": case["id"], "question": case["question"], "mode": mode})
    return cells


def start_budget(seconds, request_ms):
    """New requests stop early enough that the last one ends inside the time limit."""
    budget = seconds - math.ceil(request_ms / 1000 + REQUEST_GRACE_SECONDS)
    require(budget > 0, "the time limit leaves no time after the request timeout")
    return budget


def common_plan(manifest, root, experiment):
    root = REPO if root is None else root
    require(manifest.get("experiment_id") == experiment, f"manifest is not {experiment}")
    require(manifest.get("region") == REGION, "manifest region must be us-east-2")
    configuration = manifest.get("configuration")
    limits = manifest.get("limits")
    require(isinstance(configuration, dict) and isinstance(limits, dict),
            "manifest needs configuration and limits")
    require(configuration.get("retry_requests") is False, "retries must be disabled")
    pinned(configuration.get("load_generator"), root, "load generator")
    derivation = configuration.get("derivation")
    require(isinstance(derivation, dict) and derivation.get("path") == DERIVATION_PATH,
            f"manifest must pin the derivation script {DERIVATION_PATH}")
    pinned(derivation, root, "derivation")
    request_ms = integer(limits.get("max_request_elapsed_ms"), "max_request_elapsed_ms",
                         100, HARD["request_ms"])
    return configuration, limits, request_ms


def provenance(manifest):
    return {"manifest_experiment_id": manifest.get("experiment_id"),
            "manifest_state": manifest.get("state"),
            "derivation_sha256": manifest["configuration"]["derivation"]["sha256"]}


def d_plan(manifest, root=None):
    """Resolve and bound experiment D: fused synchronous POSTs at fixed client levels."""
    root = REPO if root is None else root
    configuration, limits, request_ms = common_plan(manifest, root, "d-query-load")
    require(configuration.get("retrieval_mode") == "fused", "D runs fused retrieval only")
    cohort = strict_json(pinned(manifest.get("dataset_requirements", {}).get("query_cohort"),
                                root, "query cohort"), "query cohort")
    questions = checked_questions(cohort)
    levels = configuration.get("load_levels")
    require(isinstance(levels, list) and 1 <= len(levels) <= 8, "D needs 1 to 8 load levels")
    resolved = []
    for index, level in enumerate(levels):
        require(isinstance(level, dict) and set(level) == {
            "concurrent_clients", "max_post_requests", "max_level_seconds"},
            f"load level {index} has missing or unexpected fields")
        resolved.append({
            "clients": integer(level["concurrent_clients"], "concurrent_clients", 1,
                               HARD["d_clients"]),
            "posts": integer(level["max_post_requests"], "max_post_requests", 1,
                             HARD["d_posts"]),
            "seconds": integer(level["max_level_seconds"], "max_level_seconds", 1,
                               HARD["d_level_seconds"]),
        })
    total = integer(limits.get("max_post_requests"), "max_post_requests", 1, HARD["d_posts"])
    require(sum(level["posts"] for level in resolved) == total,
            "load level POSTs must sum to max_post_requests")
    pause = integer(configuration.get("inter_level_pause_seconds"),
                    "inter_level_pause_seconds", 0, HARD["d_pause_seconds"])
    elapsed = integer(limits.get("elapsed_seconds"), "elapsed_seconds", 1, 7200)
    # Each level stops starting work at its cap; the last request then ends within its
    # whole-request deadline plus the watchdog grace.
    worst = sum(level["seconds"] for level in resolved) + pause * (len(resolved) - 1) \
        + len(resolved) * math.ceil(request_ms / 1000 + REQUEST_GRACE_SECONDS)
    require(worst <= elapsed, "level caps, pauses and request timeouts exceed elapsed_seconds")
    return {"experiment": "d-query-load", "levels": resolved, "questions": questions,
            "cohort_id": cohort.get("cohortId"), "request_ms": request_ms, "pause": pause,
            "deadline_monotonic": None,
            "retrieval": dict(retrieval_settings(configuration), mode="fused"),
            **provenance(manifest)}


def e_plan(manifest, root=None):
    """Resolve and bound experiment E: each benchmark case once in each retrieval mode."""
    root = REPO if root is None else root
    configuration, limits, request_ms = common_plan(manifest, root, "e-retrieval-modes")
    requirements = manifest.get("dataset_requirements", {})
    benchmark = strict_json(pinned(requirements.get("benchmark"), root, "benchmark"),
                            "benchmark")
    cases = checked_cases(benchmark, requirements.get("exact_case_count"))
    require(configuration.get("modes") == list(MODES), "E compares exactly the three modes")
    posts = integer(limits.get("max_post_requests"), "max_post_requests", 1, HARD["e_posts"])
    require(posts == len(cases) * len(MODES), "max_post_requests must equal the case-mode matrix")
    gets = integer(limits.get("max_evidence_get_requests"), "max_evidence_get_requests", 0,
                   HARD["e_gets"])
    per_response = integer(configuration.get("max_evidence_gets_per_response"),
                           "max_evidence_gets_per_response", 0, HARD["e_gets_per_response"])
    seconds = integer(limits.get("elapsed_seconds"), "elapsed_seconds", 1, HARD["e_seconds"])
    return {"experiment": "e-retrieval-modes", "cells": case_mode_cells(cases),
            "request_ms": request_ms, "gets": gets, "gets_per_response": per_response,
            "seconds": seconds, "start_budget_seconds": start_budget(seconds, request_ms),
            "retrieval": retrieval_settings(configuration), **provenance(manifest)}


def signed_document(workload, document_key, sha_key, label):
    text = workload.get(document_key)
    require(isinstance(text, str), f"plan workload needs {document_key}: the text of the "
            f"signed {label} file, read by the runner from the release commit")
    data = text.encode("utf-8")
    require(sha256_bytes(data) == workload.get(sha_key), f"stale {label} pin in the plan")
    return strict_json(data, label)


def runner_plan(document, now=None):
    """Turn the runner's plan.json into the same bounded plan the manifest mode builds."""
    require(isinstance(document, dict) and document.get("schemaVersion") == 1,
            "plan.json must be schema version 1")
    mode, workload = document.get("mode"), document.get("workload")
    require(mode in ("query-load", "retrieval-modes") and isinstance(workload, dict),
            "plan.json mode must be query-load or retrieval-modes")
    deadline_text = document.get("deadlineUtc")
    require(isinstance(deadline_text, str), "plan.json needs deadlineUtc")
    try:
        deadline = datetime.fromisoformat(deadline_text.replace("Z", "+00:00"))
    except ValueError:
        raise ValueError("plan.json deadlineUtc is not an ISO UTC time") from None
    require(deadline.tzinfo is not None, "plan.json deadlineUtc needs a time zone")
    seconds = (deadline - (now or datetime.now(timezone.utc))).total_seconds()
    require(seconds > 0, "plan.json deadline has passed")
    seconds -= SEAL_MARGIN_SECONDS
    require(seconds > 0, "plan.json deadline leaves no time to seal the raw files")
    request_ms = integer(workload.get("requestTimeoutMs"), "requestTimeoutMs", 100,
                         HARD["request_ms"])
    derivation = workload.get("derivationSha256")
    require(isinstance(derivation, str) and re.fullmatch(r"[0-9a-f]{64}", derivation),
            "plan workload needs derivationSha256, the derive.py digest the manifest signs")
    bound = document.get("maxRequests")
    run_id = document.get("runId")
    common = {"request_ms": request_ms, "manifest_experiment_id": document.get("experimentId"),
              "manifest_state": "RUNNER_PLAN", "derivation_sha256": derivation,
              "run_id": run_id}
    if mode == "query-load":
        require(workload.get("retrievalMode") == "fused", "D runs fused retrieval only")
        cohort = signed_document(workload, "questionsDocument", "questionsSha256",
                                 "query cohort")
        questions = checked_questions(cohort)
        levels = workload.get("levels")
        require(isinstance(levels, list) and 1 <= len(levels) <= 8,
                "D needs 1 to 8 load levels")
        resolved = []
        for level in levels:
            require(isinstance(level, dict) and set(level) == {"clients", "requests"},
                    "plan levels need exactly clients and requests")
            resolved.append({
                "clients": integer(level["clients"], "clients", 1, HARD["d_clients"]),
                "posts": integer(level["requests"], "requests", 1, HARD["d_posts"]),
                "seconds": None})
        total = sum(level["posts"] for level in resolved)
        require(total <= HARD["d_posts"], "plan POSTs exceed the hard cap of 300")
        require(bound == total, "plan maxRequests must equal the level requests")
        return dict(common, experiment="d-query-load", levels=resolved, questions=questions,
                    cohort_id=cohort.get("cohortId"), pause=DEFAULT_PAUSE_SECONDS,
                    deadline_monotonic=time.monotonic() + seconds,
                    retrieval=dict(DEFAULT_RETRIEVAL, mode="fused"))
    benchmark = signed_document(workload, "benchmarkDocument", "benchmarkSha256", "benchmark")
    cases = checked_cases(benchmark, workload.get("caseCount"))
    require(workload.get("modes") == list(MODES), "E compares exactly the three modes")
    require(bound == len(cases) * len(MODES) <= HARD["e_posts"],
            "plan maxRequests must equal the case-mode matrix within the hard cap of 90")
    seconds = min(seconds, HARD["e_seconds"])
    return dict(common, experiment="e-retrieval-modes", cells=case_mode_cells(cases),
                gets=HARD["e_gets"], gets_per_response=HARD["e_gets_per_response"],
                seconds=seconds, start_budget_seconds=start_budget(seconds, request_ms),
                retrieval=dict(DEFAULT_RETRIEVAL))


class Target:
    """An HTTPS origin on the applied ALB host (or a loopback HTTP origin for rehearsal only)."""

    def __init__(self, origin, cafile=None, rehearsal=False):
        parts = urlsplit(origin)
        require(parts.scheme in ("http", "https") and parts.hostname
                and parts.path in ("", "/") and not parts.query and not parts.fragment
                and not parts.username and not parts.password,
                "origin must be scheme://host[:port] with no path")
        loopback = parts.hostname == "localhost" or self.is_loopback_ip(parts.hostname)
        if rehearsal:
            require(loopback, "rehearsal mode only targets a loopback origin")
        else:
            require(parts.scheme == "https" and not loopback, "a live run needs an https origin")
            require(re.fullmatch(ALB_HOST, parts.hostname) is not None,
                    "a live run targets only the applied ALB host *.us-east-2.elb.amazonaws.com")
        self.scheme, self.host, self.port = parts.scheme, parts.hostname, parts.port
        self.rehearsal = rehearsal
        self.origin = f"{parts.scheme}://{parts.netloc}"
        self.context = None
        if not rehearsal:
            # The ALB certificate is self-signed: a live run must be given its CA bundle path.
            require(cafile is not None and str(cafile) != "",
                    "a live run needs the CA bundle path the operator gives (--cacert, or "
                    "CURL_CA_BUNDLE in runner mode); the system trust store applies only to "
                    "rehearsal")
            path = Path(cafile).expanduser()
            require(path.is_file() and os.access(path, os.R_OK),
                    "the --cacert path is missing or unreadable; no request was sent")
            cafile = path
        if parts.scheme == "https":
            try:
                self.context = ssl.create_default_context(
                    cafile=str(cafile) if cafile else None)
            except (ssl.SSLError, OSError):
                raise ValueError("the CA bundle could not be loaded; no request was sent") \
                    from None

    @staticmethod
    def is_loopback_ip(host):
        try:
            return ipaddress.ip_address(host).is_loopback
        except ValueError:
            return False

    def connection(self, timeout):
        if self.scheme == "https":
            return http.client.HTTPSConnection(self.host, self.port, timeout=timeout,
                                               context=self.context)
        return http.client.HTTPConnection(self.host, self.port, timeout=timeout)


def check_binding(manifest, target, run_id):
    """A live target needs an APPROVED manifest bound to this run ID; drafts only rehearse."""
    require(re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,127}", run_id or ""), "invalid run ID")
    if target.rehearsal:
        return
    require(manifest.get("state") == "APPROVED", "a live run needs an APPROVED manifest")
    execution = manifest.get("execution") or {}
    require(execution.get("run_id") == run_id, "manifest execution run ID differs from --run-id")
    require(isinstance(execution.get("commit_sha"), str)
            and re.fullmatch(r"[0-9a-f]{40}", execution["commit_sha"]),
            "approved manifest needs its commit SHA")


def valid_token(value):
    require(isinstance(value, str) and re.fullmatch(TOKEN_PATTERN, value),
            "the bearer token is missing or malformed (value not shown)")
    return value


def resolve_token(token_file=None, secret_arn=None, profile=None, env=None,
                  env_name=DEFAULT_TOKEN_ENV, runner=subprocess.run):
    """Read the smoke token from a private file, Secrets Manager, or the environment."""
    env = os.environ if env is None else env
    require(not (token_file and secret_arn), "give at most one token source")
    if token_file:
        path = Path(token_file).expanduser()
        info = path.lstat()
        require(stat.S_ISREG(info.st_mode) and info.st_mode & 0o077 == 0
                and info.st_uid == os.getuid(),
                "the token file must be a private regular file owned by you (mode 600)")
        data = read_bounded(path, 8193, "token file").decode("utf-8", errors="replace")
        return valid_token(data.rstrip("\r\n"))
    if secret_arn:
        require(isinstance(secret_arn, str) and re.fullmatch(SECRET_ARN, secret_arn),
                "expected a us-east-2 Secrets Manager secret ARN")
        argv = ["aws", "secretsmanager", "get-secret-value", "--region", REGION,
                "--secret-id", secret_arn, "--query", "SecretString", "--output", "text"]
        if profile:
            argv += ["--profile", profile]
        done = runner(argv, capture_output=True, text=True, timeout=30, check=False)
        require(done.returncode == 0,
                f"reading the token secret failed with exit code {done.returncode}")
        return valid_token(done.stdout.rstrip("\r\n"))
    return valid_token(env.get(env_name, ""))


class RawWriter:
    """Exclusive-create JSONL files; sealed read-only with digests at the end."""

    def __init__(self, raw_dir, names):
        self.dir = Path(raw_dir)
        for name in names + ["generator.json", "summary.json"]:
            if (self.dir / name).exists():
                raise FileExistsError(f"raw file already exists: {self.dir / name}")
        self.dir.mkdir(parents=True, exist_ok=True)
        self.lock = threading.Lock()
        self.streams = {name: (self.dir / name).open("x", encoding="utf-8") for name in names}
        self.lines = dict.fromkeys(names, 0)
        self.sealed = False

    @staticmethod
    def encode(record):
        """One JSON line; a row whose response cannot be encoded keeps every other field."""
        try:
            return json.dumps(record, sort_keys=True, separators=(",", ":")) + "\n"
        except (ValueError, RecursionError, TypeError) as error:
            kept = {key: value for key, value in record.items() if key != "response"}
            kept.update(response=None, row_serialization_error=type(error).__name__)
            try:
                return json.dumps(kept, sort_keys=True, separators=(",", ":"), default=str) + "\n"
            except (ValueError, RecursionError, TypeError):
                return json.dumps({"row_serialization_error": type(error).__name__,
                                   "seq": record.get("seq")}, sort_keys=True) + "\n"

    def append(self, name, record):
        line = self.encode(record)
        with self.lock:
            if self.sealed:
                raise RuntimeError("raw files are sealed; a late row would be lost")
            self.streams[name].write(line)
            self.streams[name].flush()
            self.lines[name] += 1

    def seal(self, header):
        with self.lock:
            self.sealed = True
            return self.seal_locked(header)

    def seal_locked(self, header):
        files = {}
        for name, stream in self.streams.items():
            stream.close()
            data = (self.dir / name).read_bytes()
            files[name] = {"sha256": sha256_bytes(data), "bytes": len(data),
                           "lines": self.lines[name]}
            (self.dir / name).chmod(0o444)
        document = dict(header, files=files)
        path = self.dir / "generator.json"
        with path.open("x", encoding="utf-8") as stream:
            stream.write(json.dumps(document, sort_keys=True, indent=2) + "\n")
        path.chmod(0o444)
        return document


def write_summary(raw_dir, sent, complete):
    """Runner contract summary (scripts/lib/course_window.py run_generator)."""
    path = Path(raw_dir) / "summary.json"
    with path.open("x", encoding="utf-8") as stream:
        stream.write(json.dumps({"requestsSent": sent,
                                 "status": "COMPLETE" if complete else "INCOMPLETE"},
                                sort_keys=True) + "\n")
    path.chmod(0o444)


class Clock:
    def __init__(self):
        self.origin_ns = time.monotonic_ns()

    def offset_ms(self, ns=None):
        return round(((ns if ns is not None else time.monotonic_ns()) - self.origin_ns) / 1e6, 3)


class Watchdog:
    """Cut the whole request (connect, TLS, headers, body) at its deadline."""

    def __init__(self, connection, seconds):
        self.connection = connection
        self.fired = False
        self.timer = threading.Timer(seconds, self.fire)
        self.timer.daemon = True

    def fire(self):
        self.fired = True
        sock = getattr(self.connection, "sock", None)
        if sock is not None:
            try:
                sock.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass

    def __enter__(self):
        self.timer.start()
        return self

    def __exit__(self, *exc):
        self.timer.cancel()


def remaining_seconds(deadline_ns, watchdog):
    remaining = (deadline_ns - time.monotonic_ns()) / 1e9
    if remaining <= 0 or watchdog.fired:
        raise TimeoutError("whole-request deadline reached")
    return remaining


def read_body(connection, response, deadline_ns, watchdog):
    chunks, size = [], 0
    while size <= MAX_RESPONSE_BYTES:
        remaining = remaining_seconds(deadline_ns, watchdog)
        if connection.sock is not None:
            connection.sock.settimeout(remaining)
        chunk = response.read1(65536)
        if not chunk:
            break
        chunks.append(chunk)
        size += len(chunk)
    return b"".join(chunks)


def json_depth(document):
    """Nesting depth without recursion, stopping once it passes MAX_JSON_DEPTH."""
    deepest, stack = 0, [(document, 1)]
    while stack:
        value, depth = stack.pop()
        if isinstance(value, (dict, list)):
            deepest = max(deepest, depth)
            if deepest > MAX_JSON_DEPTH:
                return deepest
            items = value.values() if isinstance(value, dict) else value
            stack.extend((item, depth + 1) for item in items)
    return deepest


def parse_reply(row, status, data):
    """Classify a received reply; never raises. Returns the document or None."""
    document = None
    if len(data) > MAX_RESPONSE_BYTES:
        row["outcome"], row["error_type"] = "oversize", "ResponseTooLarge"
        return None
    try:
        document = json.loads(data.decode("utf-8")) if data else None
    except (ValueError, RecursionError, MemoryError) as error:
        row["error_type"] = "InvalidJson" if isinstance(error, json.JSONDecodeError) \
            else type(error).__name__
        row["error_detail"] = str(error)[:200]
        document = None
    if row["error_type"] is None and json_depth(document) > MAX_JSON_DEPTH:
        row["error_type"] = "TooDeep"
        row["error_detail"] = f"reply nests deeper than {MAX_JSON_DEPTH} levels"
        document = None
    elif row["error_type"] is None and status in (200, 202) and not isinstance(document, dict):
        # An answer or a pending receipt is always a JSON object; anything else is no answer.
        row["error_type"] = "NotAnObject"
        row["error_detail"] = f"a {status} reply body must be a JSON object"
        document = None
    if isinstance(document, dict):
        query_id = document.get("queryId")
        row["query_id"] = query_id if isinstance(query_id, str) else None
        if status >= 400 and isinstance(document.get("error"), str):
            row["error_code"] = document["error"][:200]
        if row["trace_id"] is None and isinstance(document.get("traceId"), str):
            row["trace_id"] = document["traceId"][:200]
    if row["error_type"] is not None and status in (200, 202):
        row["outcome"] = "invalid_response"
    elif status == 200:
        row["outcome"] = "ok"
    elif status == 202:
        row["outcome"] = "pending"
    else:
        row["outcome"] = "http_error"
    return document if row["outcome"] in ("ok", "pending", "http_error") else None


def send(target, token, method, path, body, key, request_ms, clock):
    """Send one request; never raise; return a raw row (no token, no request headers).

    The whole request is cut at request_ms by a watchdog; a reply that ends later is a timeout.
    """
    headers = {"Authorization": f"Bearer {token}", "Accept": "application/json"}
    payload = None
    if body is not None:
        payload = json.dumps(body, separators=(",", ":")).encode("utf-8")
        headers["Content-Type"] = "application/json"
    if key:
        headers["Idempotency-Key"] = key
    row = {"method": method, "path": path, "idempotency_key": key,
           "started_at_utc": utc_now(), "http_status": None, "outcome": None,
           "error_type": None, "error_code": None, "error_detail": None, "trace_id": None,
           "request_id": None, "query_id": None, "server_date": None,
           "response_bytes": None, "response_sha256": None}
    start = time.monotonic_ns()
    deadline_ns = start + request_ms * 1_000_000
    document = None
    connection = target.connection(request_ms / 1000)
    watchdog = Watchdog(connection, request_ms / 1000)
    try:
        with watchdog:
            connection.request(method, path, body=payload, headers=headers)
            remaining = remaining_seconds(deadline_ns, watchdog)
            if connection.sock is not None:
                connection.sock.settimeout(remaining)
            response = connection.getresponse()
            row["http_status"] = response.status
            row["trace_id"] = (response.getheader("X-Trace-Id") or "")[:200] or None
            row["request_id"] = (response.getheader("X-Request-Id") or "")[:200] or None
            row["server_date"] = (response.getheader("Date") or "")[:100] or None
            data = read_body(connection, response, deadline_ns, watchdog)
        row["response_bytes"] = len(data)
        row["response_sha256"] = sha256_bytes(data)
        document = parse_reply(row, response.status, data)
    except Exception as error:  # noqa: BLE001 - every sent request must become a raw row
        if isinstance(error, (TimeoutError, socket.timeout)) or watchdog.fired:
            row["outcome"], row["error_type"] = "timeout", "TimeoutError"
        elif isinstance(error, (OSError, http.client.HTTPException)):
            row["outcome"], row["error_type"] = "transport_error", type(error).__name__
        else:
            row["outcome"], row["error_type"] = "client_error", type(error).__name__
        row["error_detail"] = str(error)[:200]
        document = None
    finally:
        try:
            connection.close()
        except Exception:  # noqa: BLE001
            pass
    end = time.monotonic_ns()
    over = (end - start) / 1e6 > request_ms
    if over or watchdog.fired:
        row["outcome"], row["error_type"] = "timeout", "DeadlineExceeded"
        document = None
    row.update(ended_at_utc=utc_now(), latency_ms=round((end - start) / 1e6, 3),
               start_offset_ms=clock.offset_ms(start), end_offset_ms=clock.offset_ms(end),
               over_deadline=over)
    return row, document


def intent_key(run_id, *parts):
    digest = hashlib.sha256(":".join((run_id,) + tuple(map(str, parts))).encode()).hexdigest()
    return f"{run_id[:40]}-{digest[:32]}"


def query_body(question, retrieval):
    return {"schemaVersion": 1, "question": question, "mode": "synchronous",
            "retrieval": dict(retrieval)}


def header(plan, target, run_id, manifest_bytes, started, terminal, clock_start):
    return {"schema": SCHEMA, "run_id": run_id, "experiment": plan["experiment"],
            "manifest_experiment_id": plan["manifest_experiment_id"],
            "manifest_state": plan["manifest_state"],
            "derivation_sha256": plan["derivation_sha256"],
            "generator_path": GENERATOR_PATH,
            "generator_sha256": sha256_bytes(GENERATOR.read_bytes()),
            "manifest_sha256": sha256_bytes(manifest_bytes), "origin": target.origin,
            "rehearsal": target.rehearsal, "request_timeout_ms": plan["request_ms"],
            "hard_caps": HARD, "started_at_utc": started, "ended_at_utc": utc_now(),
            "clock": clock_start, "terminal_outcome": terminal,
            "request_grace_seconds": REQUEST_GRACE_SECONDS,
            "latency_note": "one new connection per request; TLS setup is inside latency_ms; "
                            "the whole request is cut at request_timeout_ms"}


def run_level(plan, level_index, level, target, token, run_id, writer, clock, seconds):
    lock = threading.Lock()
    state = {"next": 0, "inflight": 0, "max_overlap": 0}
    deadline = time.monotonic() + seconds
    barrier = threading.Barrier(level["clients"])
    questions = plan["questions"]
    level_start = time.monotonic_ns()
    started_utc = utc_now()

    def client(number):
        barrier.wait()
        while True:
            with lock:
                if state["next"] >= level["posts"] or time.monotonic() >= deadline \
                        or STOP.is_set():
                    return
                seq = state["next"]
                state["next"] += 1
                state["inflight"] += 1
                overlap = state["inflight"]
                state["max_overlap"] = max(state["max_overlap"], overlap)
            question = questions[seq % len(questions)]
            key = intent_key(run_id, "d", level_index, seq)
            try:
                row, _ = send(target, token, "POST", "/v1/query",
                              query_body(question["question"], plan["retrieval"]), key,
                              plan["request_ms"], clock)
            finally:
                with lock:
                    state["inflight"] -= 1
            row.update(run_id=run_id, experiment="d-query-load", level_index=level_index,
                       concurrent_clients=level["clients"], client=number, seq=seq,
                       question_id=question["id"], retrieval_mode="fused",
                       inflight_at_start=overlap)
            writer.append("requests.jsonl", row)

    threads = [threading.Thread(target=client, args=(n,), daemon=True)
               for n in range(level["clients"])]
    try:
        for thread in threads:
            thread.start()
        for thread in threads:
            thread.join()
    finally:
        # Never seal while a client may still append: join every started thread first.
        for thread in threads:
            if thread.ident is not None and thread.is_alive():
                thread.join()
    sent = state["next"]
    writer.append("levels.jsonl", {
        "run_id": run_id, "level_index": level_index, "concurrent_clients": level["clients"],
        "planned_posts": level["posts"], "sent_posts": sent,
        "not_started": level["posts"] - sent, "max_overlap": state["max_overlap"],
        "level_seconds_cap": round(seconds, 3), "started_at_utc": started_utc,
        "ended_at_utc": utc_now(), "start_offset_ms": clock.offset_ms(level_start),
        "end_offset_ms": clock.offset_ms(),
        "stopped_reason": "completed" if sent == level["posts"]
        else "sigterm" if STOP.is_set() else "wall_clock_cap"})
    return sent


def level_seconds(plan, index):
    """The level's wall-clock cap: from the manifest, or shared out of the runner deadline."""
    level = plan["levels"][index]
    if level["seconds"] is not None:
        return level["seconds"]
    left = len(plan["levels"]) - index
    budget = plan["deadline_monotonic"] - time.monotonic() - plan["pause"] * (left - 1) \
        - left * math.ceil(plan["request_ms"] / 1000 + REQUEST_GRACE_SECONDS)
    return max(0.0, min(HARD["d_level_seconds"], budget / left))


def run_d(plan, target, token, run_id, raw_dir, manifest_bytes, progress=None):
    valid_token(token)
    progress = {} if progress is None else progress
    writer = RawWriter(raw_dir, ["requests.jsonl", "levels.jsonl"])
    progress["started"] = True
    clock = Clock()
    clock_start = {"utc": utc_now(), "monotonic_ns": clock.origin_ns}
    started, terminal, short = utc_now(), "interrupted", False
    try:
        for index, level in enumerate(plan["levels"]):
            if index and plan["pause"]:
                STOP.wait(plan["pause"])
            # A stopped run still records every level, with zero or partial sends.
            done = run_level(plan, index, level, target, token, run_id, writer, clock,
                             0 if STOP.is_set() else level_seconds(plan, index))
            short = short or done < level["posts"]
        terminal = "stopped" if STOP.is_set() else "completed"
    finally:
        document = writer.seal(dict(header(plan, target, run_id, manifest_bytes, started,
                                           terminal, clock_start),
                                    cohort_id=plan["cohort_id"], levels=plan["levels"],
                                    retrieval=plan["retrieval"], pause_seconds=plan["pause"]))
        write_summary(raw_dir, writer.lines["requests.jsonl"],
                      terminal == "completed" and not short)
    return document


def stored_body(document):
    if document is None:
        return None
    try:
        data = json.dumps(document, separators=(",", ":"))
    except (ValueError, RecursionError, TypeError):
        return None
    return document if len(data.encode("utf-8")) <= MAX_STORED_BODY_BYTES else None


def cited_evidence(document):
    cited = []
    claims = document.get("claims")
    for claim in claims if isinstance(claims, list) else []:
        ids = claim.get("evidenceIds") if isinstance(claim, dict) else None
        for evidence in ids if isinstance(ids, list) else []:
            if isinstance(evidence, str) and re.fullmatch(EVIDENCE_ID, evidence) \
                    and evidence not in cited:
                cited.append(evidence)
    return cited


def run_e(plan, target, token, run_id, raw_dir, manifest_bytes, progress=None):
    valid_token(token)
    progress = {} if progress is None else progress
    writer = RawWriter(raw_dir, ["requests.jsonl", "evidence.jsonl"])
    progress["started"] = True
    clock = Clock()
    clock_start = {"utc": utc_now(), "monotonic_ns": clock.origin_ns}
    deadline = time.monotonic() + plan["start_budget_seconds"]
    started, terminal, gets, skipped, written = utc_now(), "interrupted", 0, 0, 0
    abort = None

    def unsent(index, cell, reason):
        writer.append("requests.jsonl", dict(
            run_id=run_id, experiment="e-retrieval-modes", seq=index,
            case_id=cell["case_id"], mode=cell["mode"], outcome="not_started",
            http_status=None, latency_ms=None, error_detail=reason, response=None,
            started_at_utc=None, ended_at_utc=None))

    try:
        for index, cell in enumerate(plan["cells"]):
            base = dict(run_id=run_id, experiment="e-retrieval-modes", seq=index,
                        case_id=cell["case_id"], mode=cell["mode"])
            if STOP.is_set() or time.monotonic() >= deadline:
                skipped += 1
                unsent(index, cell, "stopped by SIGTERM" if STOP.is_set()
                       else "wall-clock cap reached")
                written += 1
                continue
            key = intent_key(run_id, "e", cell["case_id"], cell["mode"])
            retrieval = dict(plan["retrieval"], mode=cell["mode"])
            row, document = send(target, token, "POST", "/v1/query",
                                 query_body(cell["question"], retrieval), key,
                                 plan["request_ms"], clock)
            row.update(base, response=stored_body(document))
            writer.append("requests.jsonl", row)
            written += 1
            if row["outcome"] != "ok" or not isinstance(document, dict):
                continue
            for evidence in cited_evidence(document)[:plan["gets_per_response"]]:
                if gets >= plan["gets"] or time.monotonic() >= deadline or STOP.is_set():
                    break
                gets += 1
                read, body = send(target, token, "GET", f"/v1/evidence/{evidence}", None,
                                  None, plan["request_ms"], clock)
                read.update(base, query_id=row["query_id"], evidence_id=evidence,
                            response=stored_body(body))
                writer.append("evidence.jsonl", read)
        terminal = "stopped" if STOP.is_set() else "completed"
    except BaseException as error:
        abort = type(error).__name__
        raise
    finally:
        # Every cell of the matrix keeps a row, even when the run aborts part way.
        for index in range(written, len(plan["cells"])):
            skipped += 1
            unsent(index, plan["cells"][index], f"run aborted ({abort or 'unknown'})")
        document = writer.seal(dict(header(plan, target, run_id, manifest_bytes, started,
                                           terminal, clock_start),
                                    retrieval=plan["retrieval"], cells=len(plan["cells"]),
                                    max_evidence_gets=plan["gets"],
                                    evidence_gets_sent=gets))
        write_summary(raw_dir, writer.lines["requests.jsonl"] - skipped,
                      terminal == "completed" and not skipped)
    return document


def parser():
    cli = argparse.ArgumentParser(
        prog="loadgen.py", allow_abbrev=False,
        description="Bounded experiment D load generator and experiment E request driver. "
                    "Use either --plan and --out (the approved runner) or an experiment with "
                    "--manifest.")
    cli.add_argument("experiment", nargs="?", choices=("d", "e"))
    cli.add_argument("--plan", type=Path, help="runner plan.json (scripts/lib/course_window.py)")
    cli.add_argument("--out", type=Path, help="runner output directory for the raw files")
    cli.add_argument("--manifest", type=Path)
    cli.add_argument("--origin", help="https://<approved ALB host>")
    cli.add_argument("--run-id")
    cli.add_argument("--raw-dir", type=Path)
    cli.add_argument("--cacert", type=Path,
                     help="CA bundle path for manifest mode; required for a live run (the ALB "
                          "certificate is self-signed); runner mode reads CURL_CA_BUNDLE; only "
                          "a loopback rehearsal uses the system trust store")
    source = cli.add_mutually_exclusive_group()
    source.add_argument("--token-file", type=Path, help="private token file (mode 600)")
    source.add_argument("--token-secret-arn", help="Secrets Manager ARN of the smoke token")
    source.add_argument("--token-env", default=DEFAULT_TOKEN_ENV,
                        help=f"environment variable holding the token (default {DEFAULT_TOKEN_ENV})")
    cli.add_argument("--aws-profile", help="AWS profile for --token-secret-arn")
    cli.add_argument("--rehearsal", action="store_true",
                     help="allow a DRAFT manifest or a plan against a loopback origin only")
    cli.add_argument("--plan-only", action="store_true",
                     help="validate and print the bounded plan; send nothing")
    return cli


def inside(path, root):
    try:
        Path(os.path.abspath(path)).relative_to(Path(os.path.abspath(root)))
        return True
    except ValueError:
        return False


def prepare(args):
    """Everything before the first request; any failure here is a refusal (exit 2)."""
    if args.plan is not None:
        require(args.out is not None and args.experiment is None and args.manifest is None,
                "runner mode takes exactly --plan and --out")
        plan_bytes = read_bounded(args.plan, MAX_PLAN_BYTES, "plan.json")
        document = strict_json(plan_bytes, "plan.json")
        plan = runner_plan(document)
        run_id = plan["run_id"]
        require(os.environ.get("SCHOLARCHAIN_RUN_ID", run_id) == run_id,
                "SCHOLARCHAIN_RUN_ID differs from the plan run ID")
        cafile = os.environ.get("CURL_CA_BUNDLE") or None
        target = Target(document.get("origin") or "", cafile, rehearsal=args.rehearsal)
        require(re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,127}", run_id or ""),
                "invalid plan run ID")
        return plan, target, run_id, args.out, plan_bytes
    require(args.experiment and args.manifest and args.origin and args.run_id
            and args.raw_dir, "manifest mode needs an experiment, --manifest, --origin, "
            "--run-id and --raw-dir")
    manifest, manifest_bytes = read_manifest(args.manifest)
    plan = (d_plan if args.experiment == "d" else e_plan)(manifest)
    target = Target(args.origin, args.cacert, rehearsal=args.rehearsal)
    check_binding(manifest, target, args.run_id)
    return plan, target, args.run_id, args.raw_dir, manifest_bytes


def main(argv=None):
    args = parser().parse_args(argv)
    progress = {}
    try:
        plan, target, run_id, raw_dir, manifest_bytes = prepare(args)
        if target.rehearsal:
            require(not inside(raw_dir, REPO / "experiments"),
                    "rehearsal raw data never goes under experiments/; use a scratch folder")
        if args.plan_only:
            shown = {key: value for key, value in plan.items() if key not in ("questions", "cells")}
            print(json.dumps(dict(shown, manifest_sha256=sha256_bytes(manifest_bytes)),
                             sort_keys=True, default=str))
            return 0
        if args.plan is not None:
            token = resolve_token(env_name=DEFAULT_TOKEN_ENV)
        else:
            token = resolve_token(token_file=args.token_file, secret_arn=args.token_secret_arn,
                                  profile=args.aws_profile,
                                  env_name=args.token_env or DEFAULT_TOKEN_ENV)
        run = run_d if plan["experiment"] == "d-query-load" else run_e
    except (OSError, ValueError) as error:
        print(f"loadgen: refused before any request: {error}", file=sys.stderr)
        return 2
    # SIGTERM (the runner's deadline) stops new requests; the run then seals and exits 3.
    STOP.clear()
    previous = signal.signal(signal.SIGTERM, on_sigterm)
    try:
        document = run(plan, target, token, run_id, raw_dir, manifest_bytes, progress)
    except Exception as error:  # noqa: BLE001
        if not progress.get("started"):
            print(f"loadgen: refused before any request: {error}", file=sys.stderr)
            return 2
        print(f"loadgen: run failed after sending requests ({type(error).__name__}: "
              f"{str(error)[:200]}); raw files sealed as interrupted", file=sys.stderr)
        return 3
    finally:
        signal.signal(signal.SIGTERM, previous)
        STOP.clear()
    summary = json.loads((Path(raw_dir) / "summary.json").read_text(encoding="utf-8"))
    print(json.dumps({"run_id": document["run_id"], "terminal_outcome":
                      document["terminal_outcome"], "status": summary["status"],
                      "files": document["files"]}, sort_keys=True))
    return 0 if summary["status"] == "COMPLETE" else 3


if __name__ == "__main__":
    sys.exit(main())
