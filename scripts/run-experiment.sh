#!/usr/bin/env bash
set -euo pipefail

if [[ "${1:-}" == "--course" ]]; then
  shift
  script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
  exec python3 -I -B "$script_dir/lib/course_experiment.py" "$@"
fi

# P08-B1/P08-B2: offline preflight for the deferred Phase 15 vector ingestion.
exec python3 -I -B - "$@" <<'PY'
import argparse
from decimal import Decimal, InvalidOperation
from hashlib import sha256
import json
from pathlib import Path
import re


MAX_BYTES = 64 * 1024
EXPERIMENT = "phase15-vector-ingestion"
INDEXES = {
    "researcher-profile-v1",
    "collaboration-community-v1",
    "paper-abstract-v1",
    "collaboration-path-v1",
    "topic-institution-summary-v1",
}
EVIDENCE = {
    "input_snapshot_and_distinct_unit_count",
    "start_and_end_timestamps",
    "ingestion_throughput",
    "rejected_records_and_reasons",
    "duplicate_and_unchanged_handling",
    "query_latency_samples",
    "per_index_counts",
    "metadata_schema_and_model_version",
    "object_counts",
    "estimated_and_observed_cost",
    "failed_attempts_and_errors",
}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, "duplicate JSON key")
        result[key] = value
    return result


def nonfinite_number(_):
    raise ValueError("nonfinite JSON number")


def load_candidate(path):
    require(path.is_file(), "manifest must be a regular file")
    with path.open("rb") as stream:
        content = stream.read(MAX_BYTES + 1)
    require(len(content) <= MAX_BYTES, "manifest exceeds 64 KiB")
    try:
        manifest = json.loads(
            content.decode("utf-8", errors="strict"),
            object_pairs_hook=unique_object,
            parse_float=Decimal,
            parse_constant=nonfinite_number,
        )
    except (json.JSONDecodeError, UnicodeDecodeError, InvalidOperation, RecursionError):
        raise ValueError("invalid JSON manifest") from None
    return manifest, sha256(content).hexdigest()


def section(record, field):
    value = record.get(field)
    require(isinstance(value, dict), f"{field} must be an object")
    return value


def required_text(record, field, pattern=None):
    value = record.get(field)
    require(
        isinstance(value, str) and bool(value) and value == value.strip() and value.isprintable(),
        f"{field} must be a nonblank printable string",
    )
    if pattern is not None:
        require(re.fullmatch(pattern, value) is not None, f"{field} has an invalid format")
    return value


def positive_integer(record, field):
    value = record.get(field)
    require(type(value) is int and value > 0, f"{field} must be a positive integer")
    return value


def cost(record, field):
    value = record.get(field)
    require(
        type(value) in (int, Decimal) and Decimal(value).is_finite() and 0 <= value <= 25,
        f"{field} must be a finite USD amount between 0 and 25",
    )
    return value


def string_set(record, field, required, allow_extra=False):
    values = record.get(field)
    require(
        isinstance(values, list) and all(isinstance(value, str) for value in values),
        f"{field} must be an array of strings",
    )
    unique = set(values)
    require(len(unique) == len(values), f"{field} contains duplicates")
    actual = unique & required if allow_extra else unique
    require(actual == required, f"{field} must include the required entries")


def preflight(manifest):
    require(isinstance(manifest, dict), "manifest must be an object")
    require(
        type(manifest.get("schema_version")) is int and manifest["schema_version"] == 1,
        "schema_version must be 1",
    )
    require(manifest.get("state") == "APPROVED", "state must be APPROVED")
    require(manifest.get("experiment_id") == EXPERIMENT, "experiment_id is unsupported")
    require(manifest.get("park_id") == "P08-B1", "park_id must be P08-B1")

    execution = section(manifest, "execution")
    require(execution.get("region") == "us-east-2", "region must be us-east-2")
    require(
        execution.get("live_embedding_adapter") == "aws-bedrock",
        "live_embedding_adapter must explicitly select aws-bedrock",
    )
    required_text(execution, "aws_profile")
    required_text(execution, "embedding_model_version")
    required_text(execution, "commit_sha", r"[a-f0-9]{40}")
    required_text(execution, "dataset_snapshot")
    required_text(execution, "dataset_manifest_sha256", r"[a-f0-9]{64}")
    run_id = required_text(execution, "run_id", r"[A-Za-z0-9][A-Za-z0-9._-]*")
    # The ASCII run ID becomes one directory component under raw/.
    require(len(run_id) <= 128, "run_id must be at most 128 ASCII bytes")
    require(section(execution, "configuration"), "configuration must be nonempty")
    for field in ("started_at_utc", "ended_at_utc"):
        require(field in execution and execution[field] is None, f"{field} must be explicit null")

    bounds = section(manifest, "bounds")
    target = positive_integer(bounds, "target_meaningful_units")
    minimum = positive_integer(bounds, "minimum_meaningful_units")
    maximum = positive_integer(bounds, "maximum_units")
    require(minimum <= target <= maximum, "require minimum <= target <= maximum_units")
    if minimum < 10_000:
        required_text(bounds, "smaller_corpus_instructor_approval")
    positive_integer(bounds, "maximum_attempts_per_unit")
    positive_integer(bounds, "maximum_elapsed_seconds")
    estimated = cost(bounds, "estimated_cost_usd")
    approved = cost(bounds, "approved_cost_usd")
    remaining = cost(bounds, "remaining_project_budget_usd")
    require(
        estimated <= approved <= remaining,
        "require estimated_cost_usd <= approved_cost_usd <= remaining_project_budget_usd",
    )
    required_text(
        bounds, "cost_signoff_reference",
        r"docs/agent-runs/phase-15/human-gate\.md(?:#[A-Za-z0-9_-]+)?",
    )

    string_set(manifest, "indexes", INDEXES)
    evidence = section(manifest, "evidence")
    require(
        evidence.get("raw_directory") == f"experiments/{EXPERIMENT}/raw/{run_id}/",
        "raw_directory must be scoped to this run ID",
    )
    string_set(evidence, "required", EVIDENCE, allow_extra=True)


parser = argparse.ArgumentParser(
    prog="scripts/run-experiment.sh",
    description="Offline preflight for the deferred Phase 15 vector ingestion.",
    allow_abbrev=False,
)
parser.add_argument("--manifest", type=Path, required=True)
mode = parser.add_mutually_exclusive_group(required=True)
mode.add_argument("--validate-only", action="store_true", help="check local manifest fields")
mode.add_argument("--execute", action="store_true", help="reserved for Phase 15 live execution")
args = parser.parse_args()

try:
    manifest, checksum = load_candidate(args.manifest)
    preflight(manifest)
except OSError:
    parser.exit(1, "==> unable to read the experiment manifest\n")
except ValueError as error:
    parser.exit(1, f"==> experiment manifest rejected: {error}\n")

if args.execute:
    parser.exit(
        1,
        "==> P08-B1/P08-B2: live execution requires a reviewed live runner and Bedrock "
        "adapter, "
        "Phase 15 cost approval, and verified AWS limits\n",
    )

print(f"==> offline manifest preflight passed (SHA-256 {checksum})")
print("==> deployment, profile access, dataset and human approval remain to be verified")
PY
