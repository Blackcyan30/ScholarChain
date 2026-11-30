"""Derive D and E tables from sealed raw files only; refuse raw files whose digest changed.

Percentiles use the nearest-rank method: the ceil(p/100 * n)-th smallest value.
Error rate is (sent - ok - pending) / sent: every sent request is in the denominator,
including timeouts and transport errors; unsent work is reported separately.
A row past its whole-request deadline (`over_deadline`) counts as a timeout.
`latency_ms_all` includes failed requests at their measured duration; `latency_ms_ok` is
HTTP 200 only.
Every summary carries its provenance; rehearsal data is marked and never written under
`experiments/`.
"""

import argparse
import hashlib
import json
import math
import os
import re
import sys
from collections import Counter
from datetime import datetime
from email.utils import parsedate_to_datetime
from pathlib import Path
from urllib.parse import urlsplit

SELF = Path(__file__).resolve()
REPO = SELF.parents[2]
PERCENTILES = (50, 95, 99)
FILES = {"d-query-load": ("requests.jsonl", "levels.jsonl"),
         "e-retrieval-modes": ("requests.jsonl", "evidence.jsonl")}
ALB_HOST = r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.us-east-2\.elb\.amazonaws\.com"
REHEARSAL = "REHEARSAL, NOT A LIVE MEASUREMENT"


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def percentile(values, p):
    ordered = sorted(values)
    if not ordered:
        return None
    return ordered[max(1, math.ceil(p / 100 * len(ordered))) - 1]


def percentiles(values):
    return {f"p{p}": percentile(values, p) for p in PERCENTILES}


def ratio(numerator, denominator):
    return round(numerator / denominator, 4) if denominator else None


def outcome(row):
    return "timeout" if row.get("over_deadline") is True else row["outcome"]


def load(raw_dir):
    raw_dir = Path(raw_dir)
    generator = json.loads((raw_dir / "generator.json").read_text(encoding="utf-8"))
    experiment = generator.get("experiment")
    require(experiment in FILES, f"unknown experiment {experiment!r} in generator.json")
    rehearsal = generator.get("rehearsal")
    require(type(rehearsal) is bool, "generator.json must say whether the run is a rehearsal")
    pin = generator.get("derivation_sha256")
    require(pin is not None or rehearsal,
            "a live run must record the derivation_sha256 its manifest signs")
    if pin is not None:
        own = hashlib.sha256(SELF.read_bytes()).hexdigest()
        require(pin == own, "this derive.py differs from the one the manifest pinned "
                "(derivation_sha256 in generator.json)")
    host = urlsplit(generator.get("origin") or "").hostname or ""
    if not rehearsal:
        require(re.fullmatch(ALB_HOST, host) is not None,
                "a live run's origin must be the applied ALB host")
    tables = {}
    for name in FILES[experiment]:
        data = (raw_dir / name).read_bytes()
        expected = generator["files"][name]
        require(hashlib.sha256(data).hexdigest() == expected["sha256"],
                f"{name} sha256 differs from generator.json: raw data changed")
        tables[name] = [json.loads(line) for line in data.decode("utf-8").splitlines()]
        require(len(tables[name]) == expected["lines"], f"{name} line count differs")
    return generator, tables


def provenance(generator):
    host = urlsplit(generator.get("origin") or "").hostname
    return {"rehearsal": generator["rehearsal"], "origin_host": host,
            "run_id": generator.get("run_id"),
            "manifest_experiment_id": generator.get("manifest_experiment_id"),
            "manifest_state": generator.get("manifest_state"),
            "manifest_sha256": generator.get("manifest_sha256"),
            "generator_sha256": generator.get("generator_sha256"),
            "derivation_sha256": generator.get("derivation_sha256"),
            "derivation_pinned": generator.get("derivation_sha256") is not None}


def clock_skew(rows):
    """Largest |client UTC - server Date|; Date headers that do not parse are counted apart."""
    worst, unparsed = None, 0
    for row in rows:
        if not row.get("server_date") or not row.get("ended_at_utc"):
            continue
        try:
            server = parsedate_to_datetime(row["server_date"])
            client = datetime.fromisoformat(row["ended_at_utc"].replace("Z", "+00:00"))
            skew = abs((client - server).total_seconds())
        except (TypeError, ValueError, IndexError, OverflowError):
            unparsed += 1
            continue
        worst = skew if worst is None else max(worst, skew)
    return (None if worst is None else round(worst, 3)), unparsed


def outcome_block(rows):
    outcomes = Counter(outcome(row) for row in rows)
    sent = len(rows)
    ok, pending = outcomes.get("ok", 0), outcomes.get("pending", 0)
    return {
        "sent": sent, "outcomes": dict(sorted(outcomes.items())),
        "error_rate": ratio(sent - ok - pending, sent), "pending_rate": ratio(pending, sent),
        "latency_ms_all": percentiles([row["latency_ms"] for row in rows]),
        "latency_ms_ok": percentiles([row["latency_ms"] for row in rows
                                      if outcome(row) == "ok"]),
    }


def head(generator, rows, experiment, method):
    skew, unparsed = clock_skew(rows)
    return {"run_id": generator["run_id"], "experiment": experiment,
            "data_class": REHEARSAL if generator["rehearsal"] else "LIVE",
            "provenance": provenance(generator),
            "terminal_outcome": generator["terminal_outcome"],
            "clock_skew_seconds_max": skew, "unparsed_server_dates": unparsed,
            "method": method}


def derive_d(generator, tables):
    requests, levels = tables["requests.jsonl"], tables["levels.jsonl"]
    recorded = {level["level_index"]: level for level in levels}
    result = []
    for index in sorted(set(recorded) | {row["level_index"] for row in requests}):
        rows = [row for row in requests if row["level_index"] == index]
        block = outcome_block(rows)
        ok = block["outcomes"].get("ok", 0)
        level = recorded.get(index)
        if level is None:
            # An interrupted run can leave request rows without their level record: flag it.
            offsets = [row["start_offset_ms"] for row in rows] + \
                [row["end_offset_ms"] for row in rows]
            wall_ms = max(offsets) - min(offsets) if offsets else 0
            result.append(dict(
                block, level_index=index, clients=rows[0]["concurrent_clients"],
                planned=None, not_started=None, max_overlap=max(
                    row["inflight_at_start"] for row in rows),
                stopped_reason="missing_level_record", wall_seconds=round(wall_ms / 1000, 3),
                throughput_ok_per_s=ratio(ok * 1000, wall_ms),
                throughput_sent_per_s=ratio(block["sent"] * 1000, wall_ms), complete=False))
            continue
        require(len(rows) == level["sent_posts"],
                f"level {index}: request rows differ from sent_posts")
        wall_ms = level["end_offset_ms"] - level["start_offset_ms"]
        result.append(dict(
            block, level_index=index, clients=level["concurrent_clients"],
            planned=level["planned_posts"], not_started=level["not_started"],
            max_overlap=level["max_overlap"], stopped_reason=level["stopped_reason"],
            wall_seconds=round(wall_ms / 1000, 3),
            throughput_ok_per_s=ratio(ok * 1000, wall_ms),
            throughput_sent_per_s=ratio(block["sent"] * 1000, wall_ms),
            complete=(level["stopped_reason"] == "completed"
                      and block["sent"] == level["planned_posts"]
                      and level["max_overlap"] >= level["concurrent_clients"]),
        ))
    return dict(head(generator, requests, "d-query-load",
                     "nearest-rank percentiles; error_rate=(sent-ok-pending)/sent; "
                     "over-deadline rows are timeouts"), levels=result)


def derive_e(generator, tables):
    requests, evidence = tables["requests.jsonl"], tables["evidence.jsonl"]
    modes = {}
    for mode in sorted({row["mode"] for row in requests}):
        cells = [row for row in requests if row["mode"] == mode]
        sent = [row for row in cells if row["outcome"] != "not_started"]
        block = outcome_block(sent)
        ok = [row for row in sent if outcome(row) == "ok"]
        reads = Counter(outcome(row) for row in evidence if row["mode"] == mode)
        modes[mode] = dict(
            block, cells=len(cells), not_started=len(cells) - len(sent),
            case_coverage=ratio(len(ok), len(cells)),
            abstained=sum(1 for row in ok
                          if isinstance(row.get("response"), dict)
                          and row["response"].get("abstained") is True),
            evidence_reads=dict(sorted(reads.items())),
        )
    return dict(head(generator, requests, "e-retrieval-modes",
                     "nearest-rank percentiles; error_rate=(sent-ok-pending)/sent; "
                     "over-deadline rows are timeouts; Recall@K, MRR and claim support are "
                     "Phase 16 derivations from requests.jsonl and evidence.jsonl"),
                modes=modes)


def derive(raw_dir):
    generator, tables = load(raw_dir)
    if generator["experiment"] == "d-query-load":
        return derive_d(generator, tables)
    return derive_e(generator, tables)


def cell(value):
    return "-" if value is None else str(value)


def markdown(summary):
    source = summary["provenance"]
    title = f"# {summary['experiment']} run {summary['run_id']}"
    if source["rehearsal"]:
        title += f" ({REHEARSAL})"
    lines = [title, "",
             f"Data class: {summary['data_class']}.",
             f"Origin host: {cell(source['origin_host'])}; manifest "
             f"{cell(source['manifest_experiment_id'])} ({cell(source['manifest_state'])}) "
             f"SHA-256 {cell(source['manifest_sha256'])}.",
             f"Generator SHA-256 {cell(source['generator_sha256'])}; derivation pinned: "
             f"{'yes' if source['derivation_pinned'] else 'no'}.",
             f"Terminal outcome: {summary['terminal_outcome']}.",
             f"Method: {summary['method']}.",
             f"Largest client to server clock difference (s): "
             f"{cell(summary['clock_skew_seconds_max'])}; unparsed server dates: "
             f"{summary['unparsed_server_dates']}.", ""]
    if summary["experiment"] == "d-query-load":
        lines += ["| Clients | Planned | Sent | OK | Errors | Error rate | p50 ms | p95 ms "
                  "| p99 ms | OK/s | Overlap | Complete |",
                  "| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: "
                  "| ---: | --- |"]
        for lv in summary["levels"]:
            ok = lv["outcomes"].get("ok", 0)
            lat = lv["latency_ms_all"]
            lines.append(f"| {lv['clients']} | {cell(lv['planned'])} | {lv['sent']} | {ok} | "
                         f"{lv['sent'] - ok - lv['outcomes'].get('pending', 0)} | "
                         f"{cell(lv['error_rate'])} | {cell(lat['p50'])} | {cell(lat['p95'])} | "
                         f"{cell(lat['p99'])} | {cell(lv['throughput_ok_per_s'])} | "
                         f"{lv['max_overlap']} | {'yes' if lv['complete'] else 'no'} |")
    else:
        lines += ["| Mode | Cells | Sent | OK | Abstained | Error rate | Coverage | p50 ms "
                  "| p95 ms | p99 ms |",
                  "| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |"]
        for mode, block in summary["modes"].items():
            lat = block["latency_ms_all"]
            lines.append(f"| {mode} | {block['cells']} | {block['sent']} | "
                         f"{block['outcomes'].get('ok', 0)} | {block['abstained']} | "
                         f"{cell(block['error_rate'])} | {cell(block['case_coverage'])} | "
                         f"{cell(lat['p50'])} | {cell(lat['p95'])} | {cell(lat['p99'])} |")
    return "\n".join(lines) + "\n"


def rendered(raw_dir):
    summary = derive(raw_dir)
    return summary, {"summary.json": json.dumps(summary, sort_keys=True, indent=2) + "\n",
                     "summary.md": markdown(summary)}


def inside(path, root):
    try:
        Path(os.path.abspath(path)).relative_to(Path(os.path.abspath(root)))
        return True
    except ValueError:
        return False


def write(raw_dir, out_dir):
    summary, texts = rendered(raw_dir)
    require(not (summary["provenance"]["rehearsal"] and inside(out_dir, REPO / "experiments")),
            "rehearsal data is never derived into experiments/; use a scratch folder")
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    for name, text in texts.items():
        (out_dir / name).write_text(text, encoding="utf-8")


def check(raw_dir, out_dir):
    _, texts = rendered(raw_dir)
    return all((Path(out_dir) / name).is_file()
               and (Path(out_dir) / name).read_text(encoding="utf-8") == text
               for name, text in texts.items())


def main(argv=None):
    cli = argparse.ArgumentParser(prog="derive.py", allow_abbrev=False,
                                  description="Derive D or E summaries from sealed raw files.")
    cli.add_argument("--raw", type=Path, required=True)
    cli.add_argument("--out", type=Path, required=True)
    cli.add_argument("--check", action="store_true",
                     help="recompute and compare with the existing derived files")
    args = cli.parse_args(argv)
    try:
        if args.check:
            same = check(args.raw, args.out)
            print("derive: derived files match the raw data" if same
                  else "derive: derived files DIFFER from the raw data")
            return 0 if same else 1
        write(args.raw, args.out)
    except (OSError, ValueError, KeyError) as error:
        print(f"derive: refused: {error}", file=sys.stderr)
        return 2
    print(f"derive: wrote {args.out}/summary.json and summary.md")
    return 0


if __name__ == "__main__":
    sys.exit(main())
