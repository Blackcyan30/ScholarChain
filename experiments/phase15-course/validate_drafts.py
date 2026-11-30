"""Check the seven offline Plan A planning manifests without contacting services."""

import hashlib
import json
import math
import re
import sys
from decimal import Decimal
from pathlib import Path
from sys import exit


HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
sys.path.insert(0, str(REPO / "load-tests/phase15-query-load"))
import loadgen  # noqa: E402  (the D and E plans must be ones the generator accepts)

REGISTRY = "datasets/dataset-manifest.yaml"
BENCHMARK = "modules/rag/evaluation/collaboration-v1.json"
SPEC = "docs/spec/assignment.md"
GENERATOR = "load-tests/phase15-query-load/loadgen.py"
DERIVATION = "load-tests/phase15-query-load/derive.py"
COHORT = "load-tests/phase15-query-load/d-query-cohort.json"
STARTER_DBLP = "snapshot:dblp:2026-11-01"
COST_BASIS = ("docs/agent-runs/inbox/20261130T022224Z-experiment-engineer-P15-T0-CUTS-list.md"
              "#3-three-plans")
# name: (operation, expected USD, cost limit USD, timeout seconds, spec lines served)
EXPECTED = {
    "integrated": ("integrated_pipeline", "2.40", "4.59", 21600, [461, 463]),
    "a-baseline": ("baseline_from_integrated_trace", "0.00", "0.00", 14400, [2016, 2017]),
    "b-burst": ("hadoop_spark_burst", "1.80", "3.75", 18000, [2020, 2021, 2022, 462]),
    "c-embedding-backlog": ("embedding_backlog_from_integrated_ingestion", "0.00", "0.00",
                            14400, [2025, 2026, 2056, 2065]),
    "d-query-load": ("query_load", "0.40", "0.75", 1800, [2029, 2030, 2779]),
    "e-retrieval-modes": ("retrieval_modes", "0.30", "0.30", 1800, [2033]),
    "f-recovery": ("embedding_recovery", "0.30", "0.30", 1800, [2037, 2038]),
}
PLAN_A_EXPECTED = Decimal("5.20")
PLAN_A_LIMIT = Decimal("9.69")
# A limit above the cut list's worst case states why (the integrated 6 h timeout), and the
# validator recomputes it from the cut-list prices so it cannot drift.
INTEGRATED_PRICES = {
    "cut_list_worst_usd": "3.69", "cut_list_nat_seconds": 14400,
    "cut_list_neptune_alb_ecs_seconds": 10800, "nat_usd_per_hour": "0.050",
    "neptune_2ncu_usd_per_hour": "0.3216", "alb_usd_per_hour": "0.0405",
    "ecs_usd_per_hour": "0.0379",
}
COST_LIMIT_BASIS = {"integrated": dict(INTEGRATED_PRICES, sources=str, arithmetic=str)}


def integrated_cost_limit(draft):
    """Cut-list worst case plus the extra NAT and Neptune, ALB and ECS hours, in cents up."""
    basis, limits = draft["cost_limit_basis"], draft["limits"]
    hour = Decimal(3600)
    window_rate = sum(Decimal(basis[key]) for key in (
        "neptune_2ncu_usd_per_hour", "alb_usd_per_hour", "ecs_usd_per_hour"))
    extra_nat = (Decimal(limits["nat_seconds"]) - basis["cut_list_nat_seconds"]) / hour
    extra_window = (Decimal(limits["priced_neptune_alb_seconds"])
                    - basis["cut_list_neptune_alb_ecs_seconds"]) / hour
    total = Decimal(basis["cut_list_worst_usd"]) + extra_nat * Decimal(
        basis["nat_usd_per_hour"]) + extra_window * window_rate
    return total.quantize(Decimal("0.01"), rounding="ROUND_CEILING")
# Expected serial integrated path before ingestion (cut list): EMR 1.5 h plus loader 0.4 h.
PRE_INGESTION_SECONDS = 6840
# Neptune and the ALB are up from the loader (0.4 h) through ingestion, with 30 min margin.
LOADER_SECONDS = 1440
NEPTUNE_WINDOW_MARGIN_SECONDS = 1800
EMPTY_BINDINGS = {
    "commit_sha", "run_id", "input_manifest_sha256", "configuration_sha256",
    "started_at_utc", "ended_at_utc", "account", "deployed_revision",
    "approved_cost_usd", "approval_reference",
}
PIN = {"path": str, "sha256": str}
EMR_PAIR = {
    "preferred_instance_type": "m6g.xlarge", "fallback_instance_type": "m5.xlarge",
    "on_demand_primary_nodes": 1, "on_demand_core_nodes": 1,
    "simultaneous_clusters": 1,
}
LIMITS = {
    "integrated": dict(EMR_PAIR, emr_seconds=14400, nat_seconds=21600,
                       priced_neptune_alb_seconds=18000, embedding_seconds=14400,
                       spot_task_nodes=0, spot_task_node_hours=0),
    "a-baseline": dict(added_emr_seconds=0, added_cost_usd="0.00",
                       on_demand_primary_nodes=1, on_demand_core_nodes=1,
                       spot_task_nodes=0, spot_task_node_hours=0),
    "b-burst": dict(EMR_PAIR, emr_seconds=18000,
                    spot_task_nodes=2, spot_task_node_hours=4),
    "c-embedding-backlog": dict(max_embedding_workers=2, max_injections=1,
                                max_messages=16, max_receive_count_before_dlq=3,
                                added_cost_usd="0.00", total_window_runtime_tasks=4),
    "d-query-load": dict(max_request_elapsed_ms=20000, max_post_requests=300,
                         max_query_tasks=2, total_window_runtime_tasks=4),
    "e-retrieval-modes": dict(max_request_elapsed_ms=20000, max_post_requests=90,
                              max_evidence_get_requests=900, total_window_runtime_tasks=4),
    "f-recovery": dict(max_failed_message_injections=1, max_receive_count_before_dlq=3,
                       max_corrected_publishes=2, total_window_runtime_tasks=4),
}


FLOORS = {"integrated-100k": 100000, "burst-250k": 250000}
BOUNDS = {"integrated-100k": 102000, "burst-250k": 255000}


def registry_counts(key):
    """Read the `key:` block of `label: count` lines, ignoring trailing comments."""
    lines = (REPO / REGISTRY).read_text(encoding="utf-8").splitlines()
    for index, line in enumerate(lines):
        if re.fullmatch(rf"\s*{key}:\s*(#.*)?", line):
            indent = len(line) - len(line.lstrip())
            counts = {}
            for entry in lines[index + 1:]:
                found = re.fullmatch(r"(\s+)([\w-]+-\d+k):\s*(\d+)\s*(#.*)?", entry)
                if not found or len(found.group(1)) <= indent:
                    break
                counts[found.group(2)] = int(found.group(3))
            require(counts, f"dataset registry has no {key} counts")
            return counts
    raise ValueError(f"dataset registry has no {key}")


def manifest_bounds():
    """Read the bounded_producer bounds from the dataset registry text."""
    return registry_counts("bounds")


def manifest_floors():
    """Read the per-bound accepted_floors from the dataset registry text."""
    return registry_counts("accepted_floors")


def dblp_subset(label, floor, **requirements):
    return dict(source_snapshot=STARTER_DBLP, dblp_bound_label=label,
                accepted_works_floor=FLOORS[label], minimum_dblp_works=floor,
                maximum_dblp_works=BOUNDS[label], **requirements)


DATASETS = {
    "integrated": dblp_subset("integrated-100k", 100000, minChunks=10000,
                              maxChunks=10500, enrichment=list),
    "a-baseline": dblp_subset("integrated-100k", 100000, same_immutable_subset_as="integrated"),
    "b-burst": dblp_subset("burst-250k", 250000, target_graph_edges=1000000),
    "c-embedding-backlog": dict(
        bound_to="integrated", minChunks=10000, maxChunks=10500,
        same_input_on_replay={
            "source_publication_run_id": None, "ordered_chunk_ids_sha256": None,
            "input_cohort_manifest_sha256": None,
            "embedding_model_id": "amazon.titan-embed-text-v2:0",
            "embedding_model_version": None,
            "required_pins": ["ordered_chunk_ids", "per_chunk_text_sha256",
                              "embedding_model_id", "embedding_model_version"],
        },
    ),
    "d-query-load": dict(serving_graph_run_id=None, query_cohort=PIN,
                         reuse_fixed_case_mix_across_levels=True),
    "e-retrieval-modes": dict(
        benchmark=PIN, exact_case_count=30,
        serving_views=["knownGraph", "runtimeFixture", "linkedSample"],
    ),
    "f-recovery": dict(from_integrated_text_corpus=True, exact_controlled_messages=1,
                       require_same_chunk_and_model_identity_on_recovery=True),
}
EMR_RELEASE = "emr-spark-8.2.0"
PUBLICATION = {
    "identity": "new_experiment_publication", "run_id": None,
    "require_distinct_from_source_run": True, "require_empty_initial_output": True,
}
MODES = ["graph-only", "vector-only", "fused"]
RETRIEVAL = {"graphLimit": 8, "vectorLimit": 5, "maxPathDepth": 2}
WINDOW = {"id": "phase15-def-window",
          "order": ["d-query-load", "e-retrieval-modes", "f-recovery"],
          "starts_after": str, "seconds": 5400, "estimated_cost_usd": "0.55",
          "cost_limit_usd": "1.36"}
CONFIGURATIONS = {
    "integrated": dict(pipeline_stages=["Hadoop", "entity resolution", "Spark",
                                        "verified Neptune bulk-loader CSV load",
                                        "bounded vector ingestion"],
                       emr_release=EMR_RELEASE, max_embedding_workers=2,
                       ephemeral_services=["Neptune", "NAT", "ECS", "public ALB"],
                       folded_experiments=["a-baseline", "c-embedding-backlog"]),
    "a-baseline": dict(
        reuse_trace_of="integrated",
        source_run_ids=dict.fromkeys(["integrated_run_id", "hadoop_stage_run_id",
                                      "spark_stage_run_id", "emr_cluster_id"]),
        emr_release=EMR_RELEASE, fixed_minimum_capacity=True, stages=["Hadoop", "Spark"],
        identical_partitions_per_replayed_configuration=True, baseline_controls=list,
        fallback={"when": str, "action": "separate fixed-capacity A run",
                  "estimated_cost_usd": "1.50", "requires": str},
    ),
    "b-burst": dict(
        emr_release=EMR_RELEASE, stages=["Hadoop", "Spark"],
        scaling_policy={
            "allowed_modes": ["emr_managed_scaling"],
            "selected_mode": None, "proof_file": "capacity.jsonl",
            "required_events": ["scale_out", "scale_in"],
        },
        permit_automatic_corpus_expansion=False,
    ),
    "c-embedding-backlog": dict(
        scale_on="SQS backlog per running task", backlog_target_messages_per_task=1,
        backlog_counts_in_flight=True, starting_workers=0, spark_partitions=16,
        max_chunks_per_message=1024, message_count=16, enqueue=str,
        expected_capacity_path=[0, 1, 2, 1, 0], required_events=["scale_out", "scale_in"],
        count_idempotent_replays_separately=True, same_queue_as_integrated_ingestion=True,
        expected_first_writes=str, titan_requests_per_minute=54,
        publication={"identity": "integrated_publication", "run_id": None,
                     "require_distinct_from_source_run": False,
                     "require_empty_initial_output": True},
    ),
    "d-query-load": dict(
        protocol="synchronous query POST", retrieval_mode="fused", retrieval=RETRIEVAL,
        load_levels=[dict(concurrent_clients=clients, max_post_requests=count,
                          max_level_seconds=seconds)
                     for clients, count, seconds in [(1, 40, 600), (10, 60, 300),
                                                     (50, 100, 300), (100, 100, 300)]],
        inter_level_pause_seconds=30,
        distinct_idempotency_key_per_intent=True, retry_requests=False,
        load_generator=PIN, derivation=PIN, shared_window=WINDOW,
    ),
    "e-retrieval-modes": dict(modes=MODES, retrieval=RETRIEVAL,
                              max_evidence_gets_per_response=10,
                              exact_case_mode_matrix=True,
                              same_window_and_labels_per_case=True,
                              unique_key_per_case_and_mode=True, retry_requests=False,
                              optional_opensearch_is_outside_this_bound=True,
                              load_generator=PIN, derivation=PIN, shared_window=WINDOW),
    "f-recovery": dict(
        failure="one deterministic malformed embedding job in an isolated run",
        recovery="bounded approved replay after correcting the fixture",
        same_idempotency_identity_on_valid_replay=True,
        retain_dlq_receipt_before_diagnosis=True, expected_new_writes=[1, 0],
        publication=PUBLICATION, shared_window=WINDOW,
    ),
}
COMMON_EVIDENCE = {
    "run.json": [
        "release and deployed revision", "run ID", "region", "dataset pins",
        "resolved configuration and limits", "UTC start and end", "terminal outcome",
    ],
    "cost.json": ["estimate", "metered usage", "observed charges when available",
                  "shared and retained allocation", "outstanding resources"],
}
EXPERIMENT_EVIDENCE = {
    "integrated": {
        "pipeline.json": ["stage identifiers", "per-source input and output counts",
                          "rejects", "output digests", "exact verified load object set"],
        "vector-ingestion.json": ["distinct accepted units", "index counts", "attempts",
                                  "cost drivers"],
        "query-evidence.json": ["deployed query ID", "evidence IDs",
                                "scope and provenance"],
        "retirement.json": ["before and after inventory",
                            "EMR and ECS termination receipts", "NAT and Neptune removal",
                            "graded archive reference"],
    },
    "a-baseline": {
        "stage-counters.jsonl": ["input records", "output records", "task counts",
                                 "duration", "failures"],
        "spark-events.jsonl": ["shuffle read and write bytes", "task attempts",
                               "stage duration", "failed attempts"],
        "capacity.jsonl": ["observed and expected fixed capacity", "pending work",
                           "UTC timestamps"],
        "reuse.json": ["integrated run ID", "baseline control checks and outcomes",
                       "digests of the reused integrated raw files"],
    },
    "b-burst": {
        "capacity.jsonl": ["requested task capacity", "provisioned task capacity",
                           "released task capacity", "scale-out and scale-in events",
                           "pending work", "UTC timestamps"],
        "stage-counters.jsonl": ["input and output counts", "coauthor edge count",
                                 "task counts", "wall time", "shuffle", "failures"],
    },
    "c-embedding-backlog": {
        "queue.jsonl": ["visible and in-flight depth", "depth per running task",
                        "oldest-message age", "dead-letter depth"],
        "workers.jsonl": ["desired and running tasks", "scale-out and scale-in UTC time"],
        "embeddings.jsonl": ["source cohort and fresh publication provenance",
                             "first-write throughput", "confirmed first vector writes",
                             "idempotent skips", "retries", "rejects", "drain time"],
    },
    "d-query-load": {
        "requests.jsonl": ["client concurrency", "actual overlap", "monotonic duration",
                           "HTTP status", "completed and pending responses", "timeouts",
                           "typed errors", "UTC start and end"],
        "service-metrics.jsonl": ["ECS desired and running tasks", "CPU", "memory",
                                  "Neptune latency", "DynamoDB throttles",
                                  "vector-query latency", "LLM latency"],
        "generator.json": ["generator and manifest digests", "levels and caps",
                           "raw file digests", "terminal outcome"],
        "levels.jsonl": ["planned and sent POSTs", "not started", "maximum overlap",
                         "stop reason", "UTC start and end"],
        "summary.json": ["requests sent", "COMPLETE or INCOMPLETE status"],
    },
    "e-retrieval-modes": {
        "requests.jsonl": ["case ID", "mode", "retrieval ranks", "answer claims",
                            "abstention", "latency", "errors", "unscorable reason"],
        "evidence.jsonl": ["case and mode", "claim and evidence IDs", "read status",
                           "source, window and run provenance"],
        "generator.json": ["generator and manifest digests", "evidence read count",
                           "raw file digests", "terminal outcome"],
        "summary.json": ["requests sent", "COMPLETE or INCOMPLETE status"],
    },
    "f-recovery": {
        "failure.jsonl": ["message and chunk identity", "receive count", "retry reason",
                          "DLQ receipt", "UTC timeline", "failed attempts"],
        "recovery.jsonl": [
            "bounded corrected input", "source chunk and fresh publication provenance",
            "exactly one confirmed recovered vector write",
            "duplicate delivery of the same identity with zero additional writes",
            "queue drain", "recovery duration",
        ],
    },
}
DERIVED_PATH = "experiments/phase15-course/derived/<run-id>/"
EXTRA_EVIDENCE = {
    "a-baseline": {"source_raw_path_template":
                   "experiments/phase15-course/raw/<integrated-run-id>/"},
    "c-embedding-backlog": {"window": str},
    "d-query-load": {"derived_path_template": DERIVED_PATH},
    "e-retrieval-modes": {"derived_path_template": DERIVED_PATH},
}
DERIVED_EVIDENCE = {
    "d-query-load": ["p50", "p95", "p99", "throughput", "error rate", "sample counts",
                     "pending rate"],
    "e-retrieval-modes": ["case coverage", "Recall at K", "judged precision", "MRR",
                          "claim support", "abstention quality", "latency by mode"],
}


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, f"duplicate JSON field {key}")
        result[key] = value
    return result


def reject_constant(value):
    raise ValueError(f"nonfinite JSON value {value}")


def read_json(path):
    with path.open("rb") as stream:
        content = stream.read(65537)
    require(len(content) <= 65536, f"{path.name} exceeds 64 KiB")
    return json.loads(content, object_pairs_hook=unique_object,
                      parse_constant=reject_constant)


def match(value, expected, label):
    """Match exact object keys and literal values, or declared prose types."""
    if expected is str:
        require(type(value) is str and value.strip(), f"{label} must be nonempty text")
        return
    if expected is list:
        require(type(value) is list and value, f"{label} must be a nonempty text list")
        for item in value:
            match(item, str, label)
        return

    require(type(value) is type(expected),
            f"{label} type differs from the draft contract")
    if type(expected) is dict:
        require(value.keys() == expected.keys(),
                f"{label} has missing or unexpected fields")
        for key, nested in expected.items():
            match(value[key], nested, f"{label}.{key}")
    elif type(expected) is list:
        require(len(value) == len(expected),
                f"{label} size differs from the draft contract")
        for index, (item, nested) in enumerate(zip(value, expected)):
            match(item, nested, f"{label}[{index}]")
    else:
        require(value == expected, f"{label} differs from the draft contract")


def verify_pin(pin, relative_path):
    require(set(pin) == {"path", "sha256"} and pin["path"] == relative_path,
            f"unexpected path for {relative_path}")
    digest = hashlib.sha256((REPO / relative_path).read_bytes()).hexdigest()
    require(pin["sha256"] == digest, f"stale pin for {relative_path}")


def spec_text(number):
    """The spec line as manifests quote it: no list dash; table cells joined by ' | '."""
    lines = (REPO / SPEC).read_text(encoding="utf-8").splitlines()
    require(1 <= number <= len(lines), f"spec line {number} does not exist")
    text = lines[number - 1].strip()
    if text.startswith("|"):
        return " | ".join(cell.strip() for cell in text.strip("|").split("|"))
    return text[2:].strip() if text.startswith("- ") else text


def verify_serves(serves):
    for entry in serves:
        require(type(entry) is dict and set(entry) == {"line", "text"}
                and type(entry["line"]) is int and type(entry["text"]) is str,
                "serves entries need a spec line number and its text")
        require(spec_text(entry["line"]) == entry["text"],
                f"spec line {entry['line']} text differs from the manifest")


def validate_draft(name, draft, expected):
    operation, cost, limit, duration, lines = expected
    evidence = {
        "raw_path_template": "experiments/phase15-course/raw/<run-id>/",
        "grading_archive_receipt": None,
        "required": COMMON_EVIDENCE | EXPERIMENT_EVIDENCE[name],
    }
    if name in DERIVED_EVIDENCE:
        evidence["derived_metrics"] = DERIVED_EVIDENCE[name]
    evidence.update(EXTRA_EVIDENCE.get(name, {}))
    serves = [{"line": number, "text": str} for number in lines]
    contract = {
        "schema_version": 1, "state": "DRAFT", "region": "us-east-2",
        "experiment_id": name, "operation": operation, "plan": "A",
        "estimated_cost_usd": cost, "cost_limit_usd": limit, "cost_basis": COST_BASIS,
        "timeout_seconds": duration, "serves": serves,
        "execution": dict.fromkeys(EMPTY_BINDINGS), "input_registry": PIN,
        "dataset_requirements": DATASETS[name], "configuration": CONFIGURATIONS[name],
        "limits": dict(LIMITS[name], elapsed_seconds=duration), "prerequisites": list,
        "evidence": evidence, "results": None,
    }
    if name in COST_LIMIT_BASIS:
        contract["cost_limit_basis"] = COST_LIMIT_BASIS[name]
    match(draft, contract, name)
    verify_serves(draft["serves"])
    require(Decimal(draft["estimated_cost_usd"]) <= Decimal(draft["cost_limit_usd"]),
            f"{name} estimate exceeds its cost limit")
    if name == "integrated":
        limit_usd = integrated_cost_limit(draft)
        require(Decimal(draft["cost_limit_usd"]) == limit_usd,
                f"integrated cost limit must be the recomputed worst case ${limit_usd}")
        require(draft["cost_limit_basis"]["arithmetic"].endswith(f"= {limit_usd}"),
                "integrated cost_limit_basis arithmetic must end with the recomputed limit")


def validate_suite(drafts):
    backlog = drafts["c-embedding-backlog"]
    chunks = backlog["dataset_requirements"]["maxChunks"]
    settings, bounds = backlog["configuration"], backlog["limits"]
    messages = settings["message_count"]
    # One SQS message per Spark S3_VECTORS shard line, at most 1,024 chunks (P15-T1 findings).
    require(messages == bounds["max_messages"] == settings["spark_partitions"]
            and messages * settings["max_chunks_per_message"] >= chunks
            and (chunks, backlog["dataset_requirements"]["minChunks"])
            == (drafts["integrated"]["dataset_requirements"]["maxChunks"],
                drafts["integrated"]["dataset_requirements"]["minChunks"]),
            "backlog message arithmetic mismatch")
    # The P15-T1 send rule: messages > target x maximum workers, so the worker reaches 2.
    require(bounds["max_embedding_workers"] >= 2 and messages
            > settings["backlog_target_messages_per_task"] * bounds["max_embedding_workers"],
            "backlog cannot scale out: messages do not exceed target x maximum workers")
    require(chunks * 60 / settings["titan_requests_per_minute"] <= bounds["elapsed_seconds"]
            <= drafts["integrated"]["limits"]["embedding_seconds"],
            "backlog timeout is below the Titan floor or outside the integrated window")
    integrated = drafts["integrated"]
    require(LOADER_SECONDS + backlog["timeout_seconds"] + NEPTUNE_WINDOW_MARGIN_SECONDS
            <= integrated["limits"]["priced_neptune_alb_seconds"]
            <= integrated["timeout_seconds"],
            "the priced Neptune and ALB window must cover the loader and the backlog timeout "
            "with 30 min margin, inside the integrated timeout")
    require(integrated["timeout_seconds"] >= PRE_INGESTION_SECONDS + backlog["timeout_seconds"]
            and integrated["limits"]["nat_seconds"] >= integrated["timeout_seconds"],
            "the integrated timeout leaves no margin over EMR, loader and ingestion")
    load = drafts["d-query-load"]
    levels = load["configuration"]["load_levels"]
    require(sum(level["max_post_requests"] for level in levels)
            == load["limits"]["max_post_requests"], "query load matrix mismatch")
    loadgen.d_plan(load, REPO)
    window = load["configuration"]["shared_window"]
    require(all(drafts[name]["configuration"]["shared_window"] == window
                for name in window["order"])
            and window["seconds"] == sum(drafts[name]["timeout_seconds"]
                                         for name in window["order"]),
            "the D, E and F timeouts must fill one shared window back to back")
    retrieval = drafts["e-retrieval-modes"]
    modes = retrieval["configuration"]["modes"]
    cases = read_json(REPO / BENCHMARK)["cases"]
    expected_ids = {f"SCB-{index:02d}" for index in range(1, 31)}
    require({case["id"] for case in cases} == expected_ids
            and len(cases) == retrieval["dataset_requirements"]["exact_case_count"]
            and len(modes) * len(cases) == retrieval["limits"]["max_post_requests"],
            "retrieval experiment must preserve all 30 cases in each of three modes")
    require(len(loadgen.e_plan(retrieval, REPO)["cells"]) == len(modes) * len(cases),
            "the E driver plan differs from the case-mode matrix")


def main():
    require(manifest_bounds() == BOUNDS, "work bounds differ from the dataset registry")
    require(manifest_floors() == FLOORS, "accepted floors differ from the dataset registry")
    drafts = {name: read_json(HERE / f"{name}.json") for name in EXPECTED}
    for name, draft in drafts.items():
        validate_draft(name, draft, EXPECTED[name])
        verify_pin(draft["input_registry"], REGISTRY)
    benchmark = drafts["e-retrieval-modes"]["dataset_requirements"]["benchmark"]
    verify_pin(benchmark, BENCHMARK)
    verify_pin(drafts["d-query-load"]["dataset_requirements"]["query_cohort"], COHORT)
    for name in ("d-query-load", "e-retrieval-modes"):
        verify_pin(drafts[name]["configuration"]["load_generator"], GENERATOR)
        verify_pin(drafts[name]["configuration"]["derivation"], DERIVATION)
    validate_suite(drafts)
    total = sum(Decimal(draft["estimated_cost_usd"]) for draft in drafts.values())
    limit = sum(Decimal(draft["cost_limit_usd"]) for draft in drafts.values())
    require(total == PLAN_A_EXPECTED and limit == PLAN_A_LIMIT,
            f"Plan A manifests must total ${PLAN_A_EXPECTED} expected and ${PLAN_A_LIMIT} limit")
    print("Validated 7 DRAFT manifests, dataset, benchmark, cohort and generator pins, "
          "spec lines, and workload bounds.")
    print(f"Plan A manifests: expected ${total:.2f}, limit ${limit:.2f}; the shared window "
          "adds $0.55 expected and $1.36 limit. Zero live bindings, runs, or results.")


if __name__ == "__main__":
    try:
        main()
    except (KeyError, OSError, TypeError, ValueError, RecursionError) as error:
        exit(f"Invalid draft: {error}")
