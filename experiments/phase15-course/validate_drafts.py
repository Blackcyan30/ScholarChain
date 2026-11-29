"""Check the seven offline planning manifests without contacting services."""

import hashlib
import json
import re
from decimal import Decimal
from pathlib import Path
from sys import exit


HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
REGISTRY = "datasets/dataset-manifest.yaml"
BENCHMARK = "modules/rag/evaluation/collaboration-v1.json"
STARTER_DBLP = "snapshot:dblp:2026-11-01"
EXPECTED = {
    "integrated": ("integrated_pipeline", "3.69", 18000),
    "a-baseline": ("hadoop_spark_baseline", "1.50", 10800),
    "b-burst": ("hadoop_spark_burst", "3.34", 18000),
    "c-embedding-backlog": ("embedding_backlog", "0.45", 3600),
    "d-query-load": ("query_load", "0.75", 2700),
    "e-retrieval-modes": ("retrieval_modes", "0.30", 1800),
    "f-recovery": ("embedding_recovery", "0.30", 1800),
}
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
    "integrated": dict(EMR_PAIR, emr_seconds=14400, nat_seconds=18000,
                       priced_neptune_alb_seconds=10800, embedding_seconds=14400,
                       spot_task_nodes=0, spot_task_node_hours=0),
    "a-baseline": dict(EMR_PAIR, emr_seconds=10800,
                       spot_task_nodes=0, spot_task_node_hours=0),
    "b-burst": dict(EMR_PAIR, emr_seconds=18000,
                    spot_task_nodes=2, spot_task_node_hours=4),
    "c-embedding-backlog": dict(max_embedding_workers=2, max_injections=1,
                                max_messages=20, total_window_runtime_tasks=4),
    "d-query-load": dict(max_request_elapsed_ms=20000, max_post_requests=600,
                         max_query_tasks=2, total_window_runtime_tasks=4),
    "e-retrieval-modes": dict(max_post_requests=90, max_evidence_get_requests=900,
                              total_window_runtime_tasks=4),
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
    "integrated": dblp_subset("integrated-100k", 100000, minimum_distinct_text_chunks=10000,
                              maximum_distinct_text_chunks=10000, enrichment=list),
    "a-baseline": dblp_subset("integrated-100k", 100000, same_immutable_subset_as="integrated"),
    "b-burst": dblp_subset("burst-250k", 250000, target_graph_edges=1000000),
    "c-embedding-backlog": dict(
        from_integrated_text_corpus=True, exact_distinct_chunks=1000,
        same_input_on_replay={
            "source_publication_run_id": None, "input_cohort_manifest_sha256": None,
            "embedding_model_id": "amazon.titan-embed-text-v2:0",
            "embedding_model_version": None,
            "required_pins": ["ordered_chunk_ids", "per_chunk_text_sha256",
                              "embedding_model_id", "embedding_model_version"],
        },
    ),
    "d-query-load": dict(serving_graph_run_id=None, query_cohort_manifest_sha256=None,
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
CONFIGURATIONS = {
    "integrated": dict(pipeline_stages=["Hadoop", "entity resolution", "Spark",
                                        "verified Neptune bulk-loader CSV load",
                                        "bounded vector ingestion"],
                       emr_release=EMR_RELEASE, max_embedding_workers=2,
                       ephemeral_services=["Neptune", "NAT", "ECS", "public ALB"]),
    "a-baseline": dict(emr_release=EMR_RELEASE, fixed_minimum_capacity=True,
                       stages=["Hadoop", "Spark"],
                       identical_partitions_per_replayed_configuration=True),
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
        scale_on="SQS backlog per running task", starting_workers=1, shard_count=20,
        chunks_per_shard=50, count_idempotent_replays_separately=True,
        run_scoped_queue_required=True, expected_first_writes=1000,
        publication=PUBLICATION,
    ),
    "d-query-load": dict(
        protocol="synchronous query POST", retrieval_mode="fused",
        load_levels=[dict(concurrent_clients=clients, max_post_requests=count)
                     for clients, count in [(1, 100), (10, 100), (50, 200), (100, 200)]],
        distinct_idempotency_key_per_intent=True, retry_requests=False,
    ),
    "e-retrieval-modes": dict(modes=MODES, exact_case_mode_matrix=True,
                              same_window_and_labels_per_case=True,
                              unique_key_per_case_and_mode=True,
                              optional_opensearch_is_outside_this_bound=True),
    "f-recovery": dict(
        failure="one deterministic malformed embedding job in an isolated run",
        recovery="bounded approved replay after correcting the fixture",
        same_idempotency_identity_on_valid_replay=True,
        retain_dlq_receipt_before_diagnosis=True, expected_new_writes=[1, 0],
        publication=PUBLICATION,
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
    },
    "e-retrieval-modes": {
        "responses.jsonl": ["case ID", "mode", "retrieval ranks", "answer claims",
                            "abstention", "latency", "errors", "unscorable reason"],
        "evidence.jsonl": ["case and mode", "claim and evidence IDs", "read status",
                           "source, window and run provenance"],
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


def validate_draft(name, draft, expected):
    operation, cost, duration = expected
    evidence = {
        "raw_path_template": "experiments/phase15-course/raw/<run-id>/",
        "grading_archive_receipt": None,
        "required": COMMON_EVIDENCE | EXPERIMENT_EVIDENCE[name],
    }
    if name in DERIVED_EVIDENCE:
        evidence["derived_metrics"] = DERIVED_EVIDENCE[name]
    match(draft, {
        "schema_version": 1, "state": "DRAFT", "region": "us-east-2",
        "experiment_id": name, "operation": operation, "estimated_cost_usd": cost,
        "execution": dict.fromkeys(EMPTY_BINDINGS), "input_registry": PIN,
        "dataset_requirements": DATASETS[name], "configuration": CONFIGURATIONS[name],
        "limits": dict(LIMITS[name], elapsed_seconds=duration), "prerequisites": list,
        "evidence": evidence, "results": None,
    }, name)


def validate_suite(drafts):
    backlog = drafts["c-embedding-backlog"]
    cohort_count = backlog["dataset_requirements"]["exact_distinct_chunks"]
    shards = backlog["configuration"]["shard_count"]
    require(shards == backlog["limits"]["max_messages"]
            and cohort_count == shards * backlog["configuration"]["chunks_per_shard"]
            == backlog["configuration"]["expected_first_writes"],
            "backlog shard arithmetic mismatch")
    load = drafts["d-query-load"]
    levels = load["configuration"]["load_levels"]
    require(sum(level["max_post_requests"] for level in levels)
            == load["limits"]["max_post_requests"], "query load matrix mismatch")
    retrieval = drafts["e-retrieval-modes"]
    modes = retrieval["configuration"]["modes"]
    cases = read_json(REPO / BENCHMARK)["cases"]
    expected_ids = {f"SCB-{index:02d}" for index in range(1, 31)}
    require({case["id"] for case in cases} == expected_ids
            and len(cases) == retrieval["dataset_requirements"]["exact_case_count"]
            and len(modes) * len(cases) == retrieval["limits"]["max_post_requests"],
            "retrieval experiment must preserve all 30 cases in each of three modes")


def main():
    require(manifest_bounds() == BOUNDS, "work bounds differ from the dataset registry")
    require(manifest_floors() == FLOORS, "accepted floors differ from the dataset registry")
    drafts = {name: read_json(HERE / f"{name}.json") for name in EXPECTED}
    for name, draft in drafts.items():
        validate_draft(name, draft, EXPECTED[name])
        verify_pin(draft["input_registry"], REGISTRY)
    benchmark = drafts["e-retrieval-modes"]["dataset_requirements"]["benchmark"]
    verify_pin(benchmark, BENCHMARK)
    validate_suite(drafts)
    total = sum(Decimal(draft["estimated_cost_usd"]) for draft in drafts.values())
    require(total == Decimal("10.33"), "plan line items must sum to $10.33")
    print("Validated 7 DRAFT manifests, dataset and benchmark pins, and workload bounds.")
    print(f"Planning subtotal ${total:.2f}. Zero live bindings, runs, or results.")


if __name__ == "__main__":
    try:
        main()
    except (KeyError, OSError, TypeError, ValueError, RecursionError) as error:
        exit(f"Invalid draft: {error}")
