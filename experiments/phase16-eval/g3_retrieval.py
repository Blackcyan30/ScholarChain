"""Group 3, retrieval: Recall@K, Precision@K, MRR and nDCG@K per retrieval mode.

Inputs (all sealed):
  --raw      the E raw directory: requests.jsonl (case_id, mode, outcome, response) and
             evidence.jsonl, sealed by its generator.json.
  --reviewed a directory with selectors.jsonl ({evidence_id, selector}), the reviewed
             map from runtime evidence IDs to the benchmark's selector labels.
  --benchmark the versioned question file (default modules/rag/evaluation/collaboration-v1.json).
The ranked list of a response is its cited evidence IDs in claim order, de-duplicated.
Relevance: required evidence gain 2, oracle evidence gain 1, everything else 0.
Recall@K uses required evidence; Precision@K and nDCG@K use required plus oracle.
Only ANSWER cases with required evidence are scored; others are counted as excluded.
Intervals: 95% percentile bootstrap over cases (seed 16).
"""

import math
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import common  # noqa: E402

KS = (1, 3, 5, 10)
MODES = ("graph-only", "vector-only", "fused")


def ranked(response):
    seen = []
    for claim in (response or {}).get("claims") or []:
        for evidence in claim.get("evidenceIds") or []:
            if evidence not in seen:
                seen.append(evidence)
    return seen


def gains(case):
    gain = {s: 1 for s in case.get("oracleEvidence", [])}
    gain.update({s: 2 for s in case.get("requiredEvidence", [])})
    return gain


def case_metrics(case, selectors, ks=KS):
    gain, required = gains(case), set(case["requiredEvidence"])
    relevant = {s for s, g in gain.items() if g > 0}
    ideal = sorted(gain.values(), reverse=True)
    rr = next((1 / (i + 1) for i, s in enumerate(selectors) if s in required), 0.0)
    out = {"mrr": rr}
    for k in ks:
        top = selectors[:k]
        dcg = sum(gain.get(s, 0) / math.log2(i + 2) for i, s in enumerate(top))
        idcg = sum(g / math.log2(i + 2) for i, g in enumerate(ideal[:k]))
        out[f"recall@{k}"] = len(required & set(top)) / len(required)
        out[f"precision@{k}"] = len(relevant & set(top)) / k
        out[f"ndcg@{k}"] = dcg / idcg if idcg else 0.0
    return out


def build(args):
    cases, version, sha = common.load_benchmark(args.benchmark)
    label, _ = common.verify(args.raw, ("requests.jsonl",))
    reviewed_label, _ = common.verify(args.reviewed, ("selectors.jsonl",))
    label = common.REPLAY if common.REPLAY in (label, reviewed_label) else common.LIVE
    resolve = {r["evidence_id"]: r["selector"]
               for r in common.read_jsonl(Path(args.reviewed) / "selectors.jsonl")}
    rows = common.read_jsonl(Path(args.raw) / "requests.jsonl")
    ks = [k for k in KS]
    per_mode, excluded, unresolved, forbidden = {}, {}, {}, {}
    for row in rows:
        mode, case = row["mode"], cases.get(row["case_id"])
        common.require(case is not None, f"case {row['case_id']} not in the benchmark")
        if row["outcome"] != "ok":
            excluded.setdefault(mode, {}).setdefault("unscorable (not ok)", 0)
            excluded[mode]["unscorable (not ok)"] += 1
            continue
        if case["disposition"] != "ANSWER" or not case["requiredEvidence"]:
            excluded.setdefault(mode, {}).setdefault("no positive labels", 0)
            excluded[mode]["no positive labels"] += 1
            continue
        ids = ranked(row.get("response"))
        unresolved[mode] = unresolved.get(mode, 0) + sum(i not in resolve for i in ids)
        picked = [resolve.get(i, f"unresolved:{i}") for i in ids]
        forbidden[mode] = forbidden.get(mode, 0) + int(
            bool(set(case.get("forbiddenEvidence", [])) & set(picked)))
        per_mode.setdefault(mode, []).append(case_metrics(case, picked, ks))
    metrics = ["mrr"] + [f"{m}@{k}" for k in ks for m in ("recall", "precision", "ndcg")]
    headers = ["Mode", "Cases scored"] + [h for m in metrics for h in (m, f"{m} 95% CI")]
    body = []
    for mode in sorted(per_mode, key=lambda m: MODES.index(m) if m in MODES else 9):
        values = per_mode[mode]
        row = [mode, len(values)]
        for m in metrics:
            mean, ci = common.bootstrap([v[m] for v in values])
            row += [mean, common.interval(ci)]
        body.append(row)
    side = [[m, per_mode.get(m) and len(per_mode[m]) or 0, sum(excluded.get(m, {}).values()),
             "; ".join(f"{k}={v}" for k, v in sorted(excluded.get(m, {}).items())) or "-",
             unresolved.get(m, 0), forbidden.get(m, 0)]
            for m in sorted(set(per_mode) | set(excluded))]
    notes = [f"Benchmark {version}, sha256 {sha}.", "K values: " + ", ".join(map(str, ks)),
             "Bootstrap over scored cases; one run per case and mode, so the interval shows "
             "case-sampling variability only, not run-to-run variability."]
    return label, [args.raw, args.reviewed, args.benchmark or common.BENCHMARK], [
        common.table("g3-retrieval", "Group 3: retrieval quality by mode", headers, body,
                     notes),
        common.table("g3-retrieval-coverage", "Group 3: scored and excluded cases by mode",
                     ["Mode", "Scored", "Excluded", "Exclusion reasons",
                      "Cited evidence IDs without a selector", "Cases citing forbidden evidence"],
                     side)]


def add_args(cli):
    cli.add_argument("--raw", type=Path, required=True)
    cli.add_argument("--reviewed", type=Path, required=True)
    cli.add_argument("--benchmark", type=Path, default=None)


def main(argv=None):
    return common.run_cli("g3_retrieval.py", __doc__, add_args, build, argv)


if __name__ == "__main__":
    sys.exit(main())
