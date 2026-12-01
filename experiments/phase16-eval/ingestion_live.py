"""Derive the live ingestion table from the sealed-by-copy runner evidence.

Reads experiments/p15-ingest-100k-{1,2}/raw/result.json and queue.jsonl only.
Throughput is firstWrites divided by two stated windows: enqueue to last queue sample,
and (run 2 only, drained) first worker running to drain. No other rates are computed.
"""
import csv, json, pathlib, datetime as dt

ROOT = pathlib.Path(__file__).resolve().parents[2]
OUT = ROOT / "experiments/phase16-eval/derived/live/ingestion"


def ts(s):
    return dt.datetime.strptime(s, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=dt.timezone.utc)


def load(n):
    raw = ROOT / f"experiments/p15-ingest-100k-{n}/raw"
    res = json.loads((raw / "result.json").read_text())
    q = [json.loads(l) for l in (raw / "queue.jsonl").read_text().splitlines() if l]
    return res, q


rows = []
for n in (1, 2):
    r, q = load(n)
    w, v = r["workers"], r["vectors"]
    enq = ts(r["enqueue"]["lastSentAt"])
    last = ts(q[-1]["at"])
    first_run = ts(w["scaleOut"][0]["at"])
    win = (last - enq).total_seconds()
    rows.append({
        "run": r["runId"], "runner_status": r["status"],
        "started": r["attemptStartedAt"], "ended": r["attemptEndedAt"],
        "first_writes": v["firstWrites"],
        "vectors_before": sum(v["before"].values()), "vectors_after": sum(v["after"].values()),
        "per_index_after": "; ".join(f"{k}={x}" for k, x in v["after"].items() if x),
        "vec_per_s_enqueue_to_last_sample": round(v["firstWrites"] / win, 3),
        "window_s": int(win),
        "scale_out_1st_task_at": w["scaleOut"][0]["at"],
        "scale_out_to_4_at": next(e["at"] for e in w["scaleOut"] if e["running"] == 4),
        "max_running": w["maxRunning"], "max_dead_letter": w["maxDeadLetter"],
        "max_queue_dlq_visible": max(x["deadLetterVisible"] for x in q),
        "runner_scale_in": "; ".join(e["at"] for e in w["scaleIn"]) or "none",
        "drained_at": w["drainedAt"] or "not drained",
        "vec_per_s_first_worker_to_drain": round(v["firstWrites"] / (ts(w["drainedAt"]) - first_run).total_seconds(), 3) if w["drainedAt"] else "n/a",
        "approved_limit_usd": r["approval"]["approvedLimitUsd"],
    })
OUT.mkdir(parents=True, exist_ok=True)
with open(OUT / "ingestion-runs.csv", "w", newline="") as f:
    wr = csv.DictWriter(f, fieldnames=list(rows[0])); wr.writeheader(); wr.writerows(rows)
keys = list(rows[0])
md = ["# Ingestion runs (live, us-east-2)", "", "| field | " + " | ".join(r["run"] for r in rows) + " |",
      "| --- | --- | --- |"]
md += [f"| {k} | " + " | ".join(str(r[k]) for r in rows) + " |" for k in keys[1:]]
(OUT / "ingestion-runs.md").write_text("\n".join(md) + "\n")
print("\n".join(md))
