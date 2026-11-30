"""Group 5, performance and elasticity: throughput, latency, errors, scaling, cost.

Inputs (all sealed):
  --raw    one or more D raw directories (requests.jsonl, levels.jsonl, generator.json);
           the load-tests/phase15-query-load/derive.py derivation does the per-level
           arithmetic, so these tables and its summary.json agree by construction.
           Repeated runs give a mean and a 95% t interval per client level.
  --ops    optional directory (sealed) with
           capacity.jsonl  ts_utc, resource, kind (trigger|capacity|failure|recovered),
                           direction (out|in, on a trigger), target (on a trigger),
                           running (on a capacity row)
           costs.json      {"items": [{"name", "usd", "basis"}], "estimate": true}
Scaling delay: seconds from a trigger to the first later capacity row of the same
resource whose running count equals the trigger target.
Recovery time: seconds from a failure row to the next recovered row of that resource.
A trigger or failure with no later match is reported as "not reached" and kept.
"""

import importlib.util
import sys
from datetime import datetime
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import common  # noqa: E402

DERIVE = common.REPO / "load-tests/phase15-query-load/derive.py"


def load_derive():
    spec = importlib.util.spec_from_file_location("phase15_derive", DERIVE)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def stamp(text):
    return datetime.fromisoformat(text.replace("Z", "+00:00"))


def build(args):
    derive = load_derive()
    labels, summaries = [], []
    for raw in args.raw:
        label, _ = common.verify(raw, ("requests.jsonl", "levels.jsonl"))
        labels.append(label)
        try:
            summary = derive.derive(raw)
        except ValueError as error:
            raise common.Refused(str(error))
        common.require(summary["experiment"] == "d-query-load", f"{raw} is not a D run")
        summaries.append(summary)
    label = common.REPLAY if common.REPLAY in labels else common.LIVE
    by_clients = {}
    for summary in summaries:
        for level in summary["levels"]:
            by_clients.setdefault(level["clients"], []).append((summary["run_id"], level))
    rows = []
    for clients in sorted(by_clients):
        group = by_clients[clients]
        thr = [lv["throughput_ok_per_s"] for _, lv in group if lv["throughput_ok_per_s"]
               is not None]
        mean, ci = common.t_interval(thr)

        def pmean(name):
            return common.t_interval([lv["latency_ms_ok"][name] for _, lv in group
                                      if lv["latency_ms_ok"][name] is not None])[0]
        rows.append([clients, len(group), sum(lv["sent"] for _, lv in group),
                     sum(lv["outcomes"].get("ok", 0) for _, lv in group),
                     sum(lv["sent"] - lv["outcomes"].get("ok", 0)
                         - lv["outcomes"].get("pending", 0) for _, lv in group),
                     common.ratio(sum(lv["sent"] - lv["outcomes"].get("ok", 0)
                                      - lv["outcomes"].get("pending", 0) for _, lv in group),
                                  sum(lv["sent"] for _, lv in group)),
                     mean, common.interval(ci),
                     pmean("p50"), pmean("p95"), pmean("p99"),
                     all(lv["complete"] for _, lv in group)])
    headers = ["Clients", "Runs", "Sent", "OK", "Errors", "Error rate",
               "Throughput OK/s (mean over runs)", "Throughput 95% t CI",
               "p50 ms (OK, mean over runs)", "p95 ms (OK, mean over runs)",
               "p99 ms (OK, mean over runs)", "All levels complete"]
    notes = [f"Runs: {', '.join(s['run_id'] for s in summaries)}.",
             "Each run's percentiles are nearest-rank over its own HTTP 200 rows; the "
             "table shows their mean over runs.",
             "Latency percentiles are nearest-rank over HTTP 200 responses; the error rate "
             "counts every sent request, timeouts included, and pending 202s apart.",
             "With one run per level there is no run-to-run interval; the interval needs "
             "two or more runs."]
    tables = [common.table("g5-load", "Group 5: throughput, latency and errors by load level",
                           headers, rows, notes)]
    inputs = list(args.raw)
    if args.ops:
        names = ["capacity.jsonl", "costs.json"]
        ol, _ = common.verify(args.ops, names)
        label = common.REPLAY if common.REPLAY in (label, ol) else label
        inputs.append(args.ops)
        capacity = common.read_jsonl(Path(args.ops) / "capacity.jsonl")
        scaling = []
        for i, event in enumerate(capacity):
            if event["kind"] == "trigger":
                hit = next((e for e in capacity[i + 1:] if e["kind"] == "capacity"
                            and e["resource"] == event["resource"]
                            and e.get("running") == event["target"]), None)
                delay = (stamp(hit["ts_utc"]) - stamp(event["ts_utc"])).total_seconds() \
                    if hit else None
                scaling.append([event["resource"], f"scale {event['direction']}",
                                event["ts_utc"], event["target"], delay if hit else "not reached"])
            elif event["kind"] == "failure":
                hit = next((e for e in capacity[i + 1:] if e["kind"] == "recovered"
                            and e["resource"] == event["resource"]), None)
                delay = (stamp(hit["ts_utc"]) - stamp(event["ts_utc"])).total_seconds() \
                    if hit else None
                scaling.append([event["resource"], "recovery", event["ts_utc"], "-",
                                delay if hit else "not reached"])
        tables.append(common.table(
            "g5-scaling", "Group 5: scaling delay and recovery time",
            ["Resource", "Event", "Start (UTC)", "Target running", "Seconds"], scaling))
        costs = common.read_json(Path(args.ops) / "costs.json")
        items = costs["items"]
        total = sum(i["usd"] for i in items)
        tables.append(common.table(
            "g5-cost", "Group 5: estimated cost",
            ["Item", "USD", "Basis"],
            [[i["name"], f"{i['usd']:.2f}", i["basis"]] for i in items] +
            [["total", f"{total:.2f}", "estimate" if costs.get("estimate") else "billed"]]))
    return label, inputs, tables


def add_args(cli):
    cli.add_argument("--raw", type=Path, nargs="+", required=True)
    cli.add_argument("--ops", type=Path, default=None)


def main(argv=None):
    return common.run_cli("g5_performance.py", __doc__, add_args, build, argv)


if __name__ == "__main__":
    sys.exit(main())
