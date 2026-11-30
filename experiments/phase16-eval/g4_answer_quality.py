"""Group 4, answer quality: claim support, validity, accuracy, contradiction, abstention.

Inputs (all sealed):
  --raw      the E raw directory: requests.jsonl (case_id, mode, outcome, response).
  --reviewed a directory with claim-judgments.jsonl, written by an independent reviewer or
             checker and not by the prompt that produced the answers.  One row per claim:
             case_id, mode, claim_id and these fields, each true, false or null (not
             applicable): supported, edge_valid, path_valid, publication_valid,
             identifier_correct, number_correct, contradicted.
             Optional ratings.jsonl: case_id, mode, rater, usefulness, clarity (1 to 5).
  --benchmark the versioned question file.
Rates: Wilson 95% interval.  Abstention is judged against the benchmark disposition: a
case with disposition ABSTAIN or BOUNDED_NO_MATCH expects response.abstained true.
"""

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import common  # noqa: E402

FLAGS = (("Claim support rate", "supported"), ("Edge validity", "edge_valid"),
         ("Path validity", "path_valid"), ("Supporting-publication validity",
                                           "publication_valid"),
         ("Identifier accuracy", "identifier_correct"), ("Number accuracy", "number_correct"),
         ("Contradiction rate", "contradicted"))
MODES = ("graph-only", "vector-only", "fused")


def rate_cell(k, n):
    return [k, n, common.ratio(k, n), common.interval(common.wilson(k, n))]


def build(args):
    cases, version, sha = common.load_benchmark(args.benchmark)
    l1, _ = common.verify(args.raw, ("requests.jsonl",))
    ratings_file = Path(args.reviewed) / "ratings.jsonl"
    names = ["claim-judgments.jsonl"] + (["ratings.jsonl"] if ratings_file.is_file() else [])
    l2, _ = common.verify(args.reviewed, names)
    label = common.REPLAY if common.REPLAY in (l1, l2) else common.LIVE
    requests = common.read_jsonl(Path(args.raw) / "requests.jsonl")
    judgments = common.read_jsonl(Path(args.reviewed) / "claim-judgments.jsonl")
    modes = sorted({r["mode"] for r in requests},
                   key=lambda m: MODES.index(m) if m in MODES else 9)
    quality = []
    for mode in modes + ["all"]:
        rows = [j for j in judgments if mode == "all" or j["mode"] == mode]
        line = [mode, len(rows)]
        for _, flag in FLAGS:
            known = [j[flag] for j in rows if j.get(flag) is not None]
            line += [sum(1 for v in known if v), len(known),
                     common.ratio(sum(1 for v in known if v), len(known)),
                     common.interval(common.wilson(sum(1 for v in known if v), len(known)))]
        quality.append(line)
    headers = ["Mode", "Claims judged"]
    for name, _ in FLAGS:
        headers += [f"{name}: true", "n", "rate", "95% CI"]
    abstain = []
    for mode in modes:
        ok = [r for r in requests if r["mode"] == mode and r["outcome"] == "ok"]
        expect, answer = [], []
        for r in ok:
            case = cases.get(r["case_id"])
            common.require(case is not None, f"case {r['case_id']} not in the benchmark")
            (answer if case["disposition"] == "ANSWER" else expect).append(r)
        abstained = lambda r: (r.get("response") or {}).get("abstained") is True  # noqa: E731
        correct = sum(abstained(r) for r in expect)
        false = sum(abstained(r) for r in answer)
        abstain.append([mode, sum(1 for r in requests if r["mode"] == mode),
                        len(ok), len(expect)] + rate_cell(correct, len(expect))
                       + rate_cell(false, len(answer)))
    ratings = []
    if ratings_file.is_file():
        rows = common.read_jsonl(ratings_file)
        for mode in modes:
            for field in ("usefulness", "clarity"):
                values = [r[field] for r in rows if r["mode"] == mode and field in r]
                mean, ci = common.bootstrap(values)
                ratings.append([mode, field, len(values), mean, common.interval(ci)])
    tables = [
        common.table("g4-answer-quality", "Group 4: claim-level answer quality by mode",
                     headers, quality,
                     [f"Benchmark {version}, sha256 {sha}.",
                      "Null judgments (not applicable) are left out of each rate's n.",
                      "Contradiction rate is contradicted claims over judged claims; "
                      "lower is better."]),
        common.table("g4-abstention", "Group 4: abstention quality by mode",
                     ["Mode", "POSTs", "OK", "Expected non-answer cases", "Abstained",
                      "n", "Correct abstention rate", "95% CI", "False abstentions",
                      "n answerable", "False abstention rate", "95% CI "], abstain,
                     ["Failed POSTs are excluded here and counted in the POSTs column."])]
    if ratings:
        tables.append(common.table(
            "g4-human-ratings", "Group 4: human usefulness and clarity ratings (1-5)",
            ["Mode", "Dimension", "Ratings", "Mean", "95% bootstrap CI"], ratings,
            ["Ratings come from the supplied rubric file; no rating is invented."]))
    return label, [args.raw, args.reviewed, args.benchmark or common.BENCHMARK], tables


def add_args(cli):
    cli.add_argument("--raw", type=Path, required=True)
    cli.add_argument("--reviewed", type=Path, required=True)
    cli.add_argument("--benchmark", type=Path, default=None)


def main(argv=None):
    return common.run_cli("g4_answer_quality.py", __doc__, add_args, build, argv)


if __name__ == "__main__":
    sys.exit(main())
