"""Build the offline replay fixtures under fixtures/replay/ deterministically.

Every row is synthetic and built from the benchmark's own labels or from arithmetic on the
case index.  The tables made from these files are labelled "offline replay fixture" and
carry no claim about the deployed system.  Rerunning this writes byte-identical files.
"""

import hashlib
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import common  # noqa: E402

OUT = common.HERE / "fixtures/replay"
MODES = ("graph-only", "vector-only", "fused")


def dump(path, rows):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("".join(json.dumps(r, sort_keys=True) + "\n" for r in rows),
                    encoding="utf-8")


def seal_files(directory, names, extra=None, name="seal.json", rehearsal=True):
    files = {n: {"sha256": common.sha256_file(directory / n),
                 "lines": len((directory / n).read_text().splitlines())} for n in names}
    document = dict(extra or {}, run_id="replay", data_class=common.REPLAY, rehearsal=rehearsal,
                    files=files)
    (directory / name).write_text(json.dumps(document, indent=2, sort_keys=True) + "\n")


def eid(case, selector):
    return "evidence:" + hashlib.md5(f"{case}|{selector}".encode()).hexdigest()


def retrieval_and_answers():
    cases, _, _ = common.load_benchmark()
    requests, selectors, judgments, ratings, evidence = [], {}, [], [], []
    for index, cid in enumerate(sorted(cases)):
        case = cases[cid]
        for m, mode in enumerate(MODES):
            row = {"case_id": cid, "mode": mode, "seq": index * 3 + m, "http_status": 200,
                   "outcome": "ok", "latency_ms": 100 + 50 * m + index,
                   "question": case["question"]}
            required = case["requiredEvidence"]
            if (cid, mode) == ("SCB-30", "fused"):
                row.update(outcome="not_started", http_status=None, latency_ms=None)
                requests.append(row)
                continue
            claims, abstained = [], False
            if case["disposition"] == "ANSWER" and required:
                order = list(required)
                if mode == "vector-only" and index % 2 == 0:
                    order = ["noise:" + cid] + order
                if mode == "graph-only" and index % 5 == 0:
                    order = order[:-1] or order
                if mode == "fused" and case.get("oracleEvidence"):
                    order += case["oracleEvidence"][:1]
                for n, selector in enumerate(order):
                    selectors[eid(cid, selector)] = selector
                    claims.append({"claimId": f"c{n}", "text": "replay claim",
                                   "evidenceIds": [eid(cid, selector)]})
                    ok = not (mode == "vector-only" and n == 0 and index % 4 == 0)
                    judgments.append({
                        "case_id": cid, "mode": mode, "claim_id": f"c{n}", "supported": ok,
                        "edge_valid": True if "edge" in selector or "metric" in selector
                        else None, "path_valid": ok if selector.startswith("path:") else None,
                        "publication_valid": True if selector.startswith("work:") else None,
                        "identifier_correct": True, "number_correct": None
                        if n else (index % 7 != 0), "contradicted": mode == "vector-only"
                        and n == 0 and index % 9 == 0})
                if (cid, mode) == ("SCB-02", "graph-only"):
                    claims, abstained = [], True
            else:
                abstained = not (mode == "vector-only" and cid == "SCB-23")
                if not abstained:
                    claims = [{"claimId": "c0", "text": "replay unsupported claim",
                               "evidenceIds": [eid(cid, "noise")]}]
                    judgments.append({"case_id": cid, "mode": mode, "claim_id": "c0",
                                      "supported": False, "edge_valid": False,
                                      "path_valid": None, "publication_valid": None,
                                      "identifier_correct": None, "number_correct": None,
                                      "contradicted": True})
            row["response"] = {"claims": claims, "abstained": abstained, "links": {}}
            requests.append(row)
            for claim in claims:
                for e in claim["evidenceIds"]:
                    evidence.append({"case_id": cid, "mode": mode, "evidence_id": e,
                                     "http_status": 200, "outcome": "ok", "response": {}})
            ratings.append({"case_id": cid, "mode": mode, "rater": "replay-r1",
                            "usefulness": 3 + (index + m) % 3, "clarity": 3 + (index % 3)})
    e_dir = OUT / "e-run"
    dump(e_dir / "requests.jsonl", requests)
    dump(e_dir / "evidence.jsonl", evidence)
    (e_dir / "generator.json").write_text("{}")
    seal_files(e_dir, ("requests.jsonl", "evidence.jsonl"), name="generator.json")
    r_dir = OUT / "reviewed"
    dump(r_dir / "selectors.jsonl", [{"evidence_id": k, "selector": v}
                                     for k, v in sorted(selectors.items())])
    dump(r_dir / "claim-judgments.jsonl", judgments)
    dump(r_dir / "ratings.jsonl", ratings)
    seal_files(r_dir, ("selectors.jsonl", "claim-judgments.jsonl", "ratings.jsonl"))


def entity_resolution():
    gold, preds = [], []
    plan = [("RESEARCHER", True, "ACCEPTED", "EXACT_ID")] * 4 + [
        ("RESEARCHER", True, "ACCEPTED", "PROBABILISTIC")] * 3 + [
        ("RESEARCHER", True, "UNRESOLVED", "LLM_ADJUDICATED"),
        ("RESEARCHER", True, "REJECTED", "PROBABILISTIC"),
        ("RESEARCHER", False, "ACCEPTED", "PROBABILISTIC"),
        ("RESEARCHER", False, "REJECTED", "PROBABILISTIC"),
        ("RESEARCHER", False, "REJECTED", "PROBABILISTIC"),
        ("RESEARCHER", False, "UNRESOLVED", "LLM_ADJUDICATED"),
        ("WORK", True, "ACCEPTED", "DETERMINISTIC_BIBLIOGRAPHIC"),
        ("WORK", True, "ACCEPTED", "DETERMINISTIC_BIBLIOGRAPHIC"),
        ("WORK", False, "REJECTED", "DETERMINISTIC_BIBLIOGRAPHIC"),
        ("WORK", False, "REJECTED", "DETERMINISTIC_BIBLIOGRAPHIC"),
        ("WORK", False, None, None)]
    for i, (kind, same, outcome, path) in enumerate(plan):
        pair = {"kind": kind, "leftId": f"left:{i}", "rightId": f"right:{i}"}
        gold.append({"schemaVersion": 1, "pair": pair, "label": "SAME" if same else "DIFFERENT"})
        if outcome:
            preds.append({"schemaVersion": 1, "pair": pair, "decision": {"decision": outcome},
                          "path": path, "score": None})
    preds.append({"schemaVersion": 1, "pair": {"kind": "WORK", "leftId": "x", "rightId": "y"},
                  "decision": {"decision": "ACCEPTED"}, "path": "EXACT_ID", "score": None})
    directory = OUT / "er"
    dump(directory / "gold.jsonl", gold)
    dump(directory / "predictions.jsonl", preds)
    seal_files(directory, ("gold.jsonl", "predictions.jsonl"))


def graph():
    cases, _, _ = common.load_benchmark()
    researchers = [{"id": f"r{i}", "canonical_key": f"k{i}"} for i in range(6)]
    researchers.append({"id": "r6", "canonical_key": "k0"})
    works = [{"id": "w1", "author_ids": ["r0", "r1", "r2"]},
             {"id": "w2", "author_ids": ["r2", "r3"]},
             {"id": "w3", "author_ids": []}]
    edges = [{"id": "e1", "src": "r0", "dst": "r1", "window": "baseline",
              "support_work_ids": ["w1"]},
             {"id": "e2", "src": "r2", "dst": "r3", "window": "baseline",
              "support_work_ids": ["w2"]},
             {"id": "e3", "src": "r1", "dst": "r0", "window": "baseline",
              "support_work_ids": ["w1"]},
             {"id": "e4", "src": "r3", "dst": "r4", "window": "baseline",
              "support_work_ids": ["w2"]},
             {"id": "e5", "src": "r2", "dst": "r9", "window": "baseline",
              "support_work_ids": ["w9"]}]
    known = []
    for n, c in enumerate(sorted((c for c in cases.values() if c["fixture"] == "knownGraph"),
                                 key=lambda c: c["id"])):
        if n == 5:
            continue
        actual = dict(c["expected"])
        if n == 7:
            actual = {k: ("wrong" if isinstance(v, str) else v + 1 if isinstance(v, int)
                          and not isinstance(v, bool) else v) for k, v in actual.items()}
        known.append({"case_id": c["id"], "actual": actual})
    audit = [{"item_id": f"a{i}", "kind": "edge" if i % 2 else "work",
              "supported": i != 3} for i in range(10)]
    directory = OUT / "graph"
    dump(directory / "researchers.jsonl", researchers)
    dump(directory / "works.jsonl", works)
    dump(directory / "edges.jsonl", edges)
    dump(directory / "known-results.jsonl", known)
    dump(directory / "provenance-audit.jsonl", audit)
    seal_files(directory, ("researchers.jsonl", "works.jsonl", "edges.jsonl",
                           "known-results.jsonl", "provenance-audit.jsonl"))


def request(level, clients, seq, outcome, latency, start):
    return {"level_index": level, "concurrent_clients": clients, "seq": seq,
            "outcome": outcome, "http_status": {"ok": 200}.get(outcome, 503 if outcome ==
                                                               "http_error" else None),
            "latency_ms": latency, "start_offset_ms": start, "end_offset_ms": start + latency,
            "inflight_at_start": clients, "started_at_utc": "2026-11-30T10:00:00.000000Z",
            "ended_at_utc": "2026-11-30T10:00:01.000000Z", "server_date": None}


def performance():
    for name, scale in (("d-run-1", 1.0), ("d-run-2", 1.2)):
        directory = OUT / name
        requests, levels = [], []
        for level, clients, posts in ((0, 1, 10), (1, 10, 20)):
            for seq in range(posts):
                bad = level == 1 and seq == 3 and name == "d-run-2"
                requests.append(request(level, clients, seq, "http_error" if bad else "ok",
                                        int((80 + 7 * seq + 40 * level) * scale), seq * 50))
            levels.append({"level_index": level, "concurrent_clients": clients,
                           "planned_posts": posts, "sent_posts": posts, "not_started": 0,
                           "max_overlap": clients, "start_offset_ms": 0,
                           "end_offset_ms": int(2000 * scale), "stopped_reason": "completed"})
        dump(directory / "requests.jsonl", requests)
        dump(directory / "levels.jsonl", levels)
        seal_files(directory, ("requests.jsonl", "levels.jsonl"), name="generator.json",
                   extra={"experiment": "d-query-load", "terminal_outcome": "completed",
                          "origin": "http://127.0.0.1:9", "manifest_experiment_id": "replay",
                          "manifest_state": "DRAFT", "manifest_sha256": "a" * 64,
                          "generator_sha256": "b" * 64, "derivation_sha256": None})
        document = json.loads((directory / "generator.json").read_text())
        document["run_id"] = name
        (directory / "generator.json").write_text(json.dumps(document, indent=2,
                                                             sort_keys=True) + "\n")
    ops = OUT / "ops"
    dump(ops / "capacity.jsonl", [
        {"ts_utc": "2026-11-30T10:00:00Z", "resource": "query-service", "kind": "trigger",
         "direction": "out", "target": 2},
        {"ts_utc": "2026-11-30T10:01:30Z", "resource": "query-service", "kind": "capacity",
         "running": 2},
        {"ts_utc": "2026-11-30T10:10:00Z", "resource": "query-service", "kind": "trigger",
         "direction": "in", "target": 1},
        {"ts_utc": "2026-11-30T10:20:00Z", "resource": "worker", "kind": "failure"},
        {"ts_utc": "2026-11-30T10:20:45Z", "resource": "worker", "kind": "recovered"}])
    (ops / "costs.json").write_text(json.dumps({"estimate": True, "items": [
        {"name": "replay compute", "usd": 0.4, "basis": "synthetic"},
        {"name": "replay NAT", "usd": 0.15, "basis": "synthetic"}]}, indent=2) + "\n")
    seal_files(ops, ("capacity.jsonl", "costs.json"))


REPORT = """HARNESS: replay
MODEL: replay
STATUS: {status}
OWNER: {owner}
WORK ORDER: replay
MANUAL ACTION REQUIRED: {manual}
BLOCKED-ON OWNER: {blocked}
BLOCKED-ON EVIDENCE: {evidence}
"""


def factory():
    root = OUT / "agent-runs"
    entries = [
        ("inbox", "20261101T000000Z-spark-engineer-P1-T1", "spark-engineer", "COMPLETE", "none", "none", "none"),
        ("inbox", "20261101T010000Z-spark-engineer-P1-T2", "spark-engineer", "COMPLETE", "none", "none", "none"),
        ("inbox", "20261101T020000Z-spark-engineer-P1-T2-R1", "spark-engineer", "COMPLETE", "none", "none", "none"),
        ("inbox", "20261101T030000Z-infra-engineer-P1-T3", "infra-engineer", "BLOCKED-ON", "none", "deploy-engineer", "Hook denied the write: guard-ownership"),
        ("phase-02", "20261102T000000Z-infra-engineer-P2-T1", "infra-engineer", "COMPLETE", "run the apply", "none", "none"),
        ("phase-02", "20261102T010000Z-infra-engineer-P2-T1-R1", "infra-engineer", "COMPLETE", "none", "none", "none"),
        ("phase-02", "20261102T020000Z-infra-engineer-P2-T1-R2", "infra-engineer", "FAILED", "none", "none", "none"),
    ]
    for phase, stem, owner, status, manual, blocked, evidence in entries:
        path = root / phase / f"{stem}.md"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(REPORT.format(status=status, owner=owner, manual=manual,
                                      blocked=blocked, evidence=evidence))
    review = root / "phase-02" / "review-01-P2-T1-R0.md"
    review.write_text("STATUS: COMPLETE\nOWNER: code-reviewer\n\n- **F1 MAJOR** `a.py:1`\n"
                      "- **F2 MINOR** `b.py:2`\n- **F3 MINOR** `c.py:3`\n- F4 NIT `d`\n")
    digest, count = common.tree_digest(root)
    (OUT / "agent-runs-seal.json").write_text(json.dumps({
        "run_id": "replay", "data_class": common.REPLAY, "files": {}, "tree_sha256": digest,
        "tree_files": count}, indent=2, sort_keys=True) + "\n")


def main():
    retrieval_and_answers()
    entity_resolution()
    graph()
    performance()
    factory()
    print(f"make_fixtures.py: wrote {OUT}")


if __name__ == "__main__":
    main()
