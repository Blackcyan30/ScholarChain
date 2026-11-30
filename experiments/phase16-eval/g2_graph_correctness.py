"""Group 2, graph correctness: integrity, duplicates, orphans, edge support, known checks.

Inputs (sealed): --raw directory with
  researchers.jsonl  id, canonical_key (the identity key two nodes must not share)
  works.jsonl        id, author_ids (researcher ids)
  edges.jsonl        id, src, dst, window, support_work_ids (coauthor edges)
  known-results.jsonl  case_id, actual: what the graph answered for each knownGraph
                     benchmark case (degree, component, path, community, bridge, k-core)
  provenance-audit.jsonl  item_id, kind, supported (true/false): the sampled audit
--benchmark supplies the expected facts of the knownGraph cases.
Rates carry Wilson 95% intervals.  A coauthor edge is supported when at least one of its
support works exists and lists both endpoints as authors.
"""

import sys
from collections import Counter
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import common  # noqa: E402

FILES = ("researchers.jsonl", "works.jsonl", "edges.jsonl", "known-results.jsonl",
         "provenance-audit.jsonl")


def same(expected, actual):
    if isinstance(expected, float) or isinstance(actual, float):
        return isinstance(actual, (int, float)) and abs(expected - actual) <= 1e-9
    if isinstance(expected, list):
        return isinstance(actual, list) and len(expected) == len(actual) and (
            all(same(e, a) for e, a in zip(expected, actual))
            or (all(not isinstance(e, (list, dict)) for e in expected)
                and sorted(map(str, expected)) == sorted(map(str, actual))))
    return expected == actual


def rate_row(name, k, n, note):
    return [name, k, n, common.ratio(k, n), common.interval(common.wilson(k, n)), note]


def build(args):
    label, _ = common.verify(args.raw, FILES)
    raw = Path(args.raw)
    researchers = common.read_jsonl(raw / "researchers.jsonl")
    works = {w["id"]: w for w in common.read_jsonl(raw / "works.jsonl")}
    edges = common.read_jsonl(raw / "edges.jsonl")
    ids = {r["id"] for r in researchers}
    common.require(len(ids) == len(researchers), "duplicate researcher ids in the export")
    dangling_edges = sum(1 for e in edges if e["src"] not in ids or e["dst"] not in ids)
    dangling_support = sum(1 for e in edges for w in e["support_work_ids"] if w not in works)
    dangling_authors = sum(1 for w in works.values() for a in w["author_ids"]
                           if a not in ids)
    broken = sum(1 for e in edges if e["src"] not in ids or e["dst"] not in ids
                 or any(w not in works for w in e["support_work_ids"]))
    key_counts = Counter(r["canonical_key"] for r in researchers)
    dup_nodes = sum(c - 1 for c in key_counts.values())
    pair_counts = Counter((min(e["src"], e["dst"]), max(e["src"], e["dst"]), e["window"])
                          for e in edges)
    dup_edges = sum(c - 1 for c in pair_counts.values())
    touched = {a for w in works.values() for a in w["author_ids"]} | \
        {x for e in edges for x in (e["src"], e["dst"])}
    orphans = sum(1 for r in researchers if r["id"] not in touched)
    empty_works = sum(1 for w in works.values() if not w["author_ids"])

    def supported(edge):
        return any(w in works and {edge["src"], edge["dst"]} <= set(works[w]["author_ids"])
                   for w in edge["support_work_ids"])
    supported_n = sum(1 for e in edges if supported(e))
    rates = [
        rate_row("Edges with a dangling endpoint or support work", broken, len(edges),
                 "referential integrity; lower is better"),
        rate_row("Dangling endpoints", dangling_edges, len(edges), "edges"),
        rate_row("Dangling support works", dangling_support,
                 sum(len(e["support_work_ids"]) for e in edges), "support references"),
        rate_row("Works listing an unknown author", dangling_authors,
                 sum(len(w["author_ids"]) for w in works.values()), "author references"),
        rate_row("Duplicate researcher nodes", dup_nodes, len(researchers),
                 "nodes beyond the first per canonical_key"),
        rate_row("Duplicate coauthor edges", dup_edges, len(edges),
                 "edges beyond the first per unordered pair and window"),
        rate_row("Orphan researchers", orphans, len(researchers),
                 "no authored work and no edge"),
        rate_row("Works without authors", empty_works, len(works), "orphan works"),
        rate_row("Coauthor-edge support rate", supported_n, len(edges),
                 "higher is better"),
    ]
    audit = common.read_jsonl(raw / "provenance-audit.jsonl")
    for kind in sorted({a["kind"] for a in audit}) + ["all"]:
        part = [a for a in audit if kind == "all" or a["kind"] == kind]
        rates.append(rate_row(f"Provenance audit supported ({kind})",
                              sum(1 for a in part if a["supported"] is True), len(part),
                              "sampled audit; higher is better"))
    cases, version, sha = common.load_benchmark(args.benchmark)
    results = {r["case_id"]: r["actual"] for r in common.read_jsonl(raw / "known-results.jsonl")}
    known = []
    for case in sorted((c for c in cases.values() if c["fixture"] == "knownGraph"),
                       key=lambda c: c["id"]):
        actual = results.get(case["id"])
        status = "MISSING" if actual is None else (
            "PASS" if all(k in actual and same(v, actual[k])
                          for k, v in case["expected"].items()) else "FAIL")
        known.append([case["id"], case["category"], case["disposition"], status])
    passed = sum(1 for k in known if k[3] == "PASS")
    notes = [f"Benchmark {version}, sha256 {sha}.",
             f"Known small-graph checks: {passed} of {len(known)} pass; FAIL and MISSING "
             "rows stay in the table."]
    return label, [args.raw, args.benchmark or common.BENCHMARK], [
        common.table("g2-graph-rates", "Group 2: graph integrity, duplicates and support",
                     ["Measure", "Count", "Of", "Rate", "95% CI", "Basis"], rates, notes),
        common.table("g2-known-graph", "Group 2: known small-graph checks",
                     ["Case", "Category", "Disposition", "Result"], known)]


def add_args(cli):
    cli.add_argument("--raw", type=Path, required=True)
    cli.add_argument("--benchmark", type=Path, default=None)


def main(argv=None):
    return common.run_cli("g2_graph_correctness.py", __doc__, add_args, build, argv)


if __name__ == "__main__":
    sys.exit(main())
