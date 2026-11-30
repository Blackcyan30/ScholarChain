"""Group 1, entity resolution: precision, recall, F1, confusion matrix, coverage, paths.

Inputs (sealed): --raw directory with
  gold.jsonl         one row per reviewed pair: pair {kind, leftId, rightId} and label
                     (true/"SAME" = same entity, false/"DIFFERENT" = distinct), in the
                     shape of modules/entity-resolution/evaluation gold candidates.
  predictions.jsonl  one row per predicted pair: pair, decision {decision:
                     ACCEPTED|REJECTED|UNRESOLVED} (or outcome) and path
                     (EXACT_ID, DETERMINISTIC_BIBLIOGRAPHIC, PROBABILISTIC, LLM_ADJUDICATED).
A gold pair with no prediction is MISSING.  Counting rules:
  TP accepted and same, FP accepted and distinct, FN same and not accepted,
  TN distinct and not accepted.
  Coverage = labeled pairs with a prediction / labeled pairs.
  Unresolved rate = UNRESOLVED / labeled pairs.
  Intervals: Wilson 95%.  Per-path precision counts the accepted pairs of that path;
  per-path recall share is that path's TP over all same-entity pairs.
"""

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import common  # noqa: E402

OUTCOMES = ("ACCEPTED", "REJECTED", "UNRESOLVED", "MISSING")
PATHS = ("EXACT_ID", "DETERMINISTIC_BIBLIOGRAPHIC", "PROBABILISTIC", "LLM_ADJUDICATED")
SAME, DIFF = {True, "SAME", "same"}, {False, "DIFFERENT", "DISTINCT", "different"}


def key(row):
    pair = row["pair"]
    return pair["kind"], pair["leftId"], pair["rightId"]


def label_of(row):
    value = row.get("label")
    common.require(value in SAME | DIFF, f"gold row {key(row)} has no usable label: {value!r}")
    return value in SAME


def outcome_of(row):
    decision = row.get("decision")
    value = decision.get("decision") if isinstance(decision, dict) else row.get("outcome")
    common.require(value in OUTCOMES[:3], f"prediction {key(row)} has outcome {value!r}")
    return value


def prf(tp, fp, fn):
    p, r = common.ratio(tp, tp + fp), common.ratio(tp, tp + fn)
    f1 = None if p is None or r is None or p + r == 0 else 2 * p * r / (p + r)
    return p, r, f1


def metrics_row(name, items):
    tp = sum(1 for same, out, _ in items if same and out == "ACCEPTED")
    fp = sum(1 for same, out, _ in items if not same and out == "ACCEPTED")
    fn = sum(1 for same, out, _ in items if same and out != "ACCEPTED")
    tn = sum(1 for same, out, _ in items if not same and out != "ACCEPTED")
    p, r, f1 = prf(tp, fp, fn)
    n = len(items)
    covered = sum(1 for _, out, _ in items if out != "MISSING")
    unresolved = sum(1 for _, out, _ in items if out == "UNRESOLVED")
    return [name, n, tp, fp, fn, tn, p, common.interval(common.wilson(tp, tp + fp)), r,
            common.interval(common.wilson(tp, tp + fn)), f1, common.ratio(covered, n),
            common.ratio(unresolved, n), common.interval(common.wilson(unresolved, n))]


def build(args):
    label, _ = common.verify(args.raw, ("gold.jsonl", "predictions.jsonl"))
    gold = {}
    for row in common.read_jsonl(Path(args.raw) / "gold.jsonl"):
        common.require(key(row) not in gold, f"duplicate gold pair {key(row)}")
        gold[key(row)] = (label_of(row), row)
    predicted = {}
    for row in common.read_jsonl(Path(args.raw) / "predictions.jsonl"):
        common.require(key(row) not in predicted, f"duplicate prediction {key(row)}")
        predicted[key(row)] = row
    stray = set(predicted) - set(gold)
    items = []
    for k, (same, _) in sorted(gold.items()):
        row = predicted.get(k)
        items.append((same, outcome_of(row) if row else "MISSING",
                      row.get("path") if row else None))
    kinds = sorted({k[0] for k in gold})
    head = ["Slice", "Labeled pairs", "TP", "FP", "FN", "TN", "Precision", "Precision 95% CI",
            "Recall", "Recall 95% CI", "F1", "Coverage", "Unresolved rate",
            "Unresolved 95% CI"]
    summary = [metrics_row("all", items)] + [
        metrics_row(kind, [it for k, it in zip(sorted(gold), items) if k[0] == kind])
        for kind in kinds]
    total_same = sum(1 for same, _, _ in items if same)
    by_path = []
    for path in sorted({p for _, _, p in items if p}, key=lambda p: PATHS.index(p)
                       if p in PATHS else 9):
        part = [it for it in items if it[2] == path]
        acc = [it for it in part if it[1] == "ACCEPTED"]
        tp = sum(1 for s, _, _ in acc if s)
        by_path.append([path, len(part), len(acc), tp, len(acc) - tp,
                        common.ratio(tp, len(acc)),
                        common.interval(common.wilson(tp, len(acc))),
                        common.ratio(tp, total_same),
                        sum(1 for _, o, _ in part if o == "UNRESOLVED"),
                        sum(1 for _, o, _ in part if o == "REJECTED")])
    confusion = [[("same entity" if same else "distinct entities")] +
                 [sum(1 for s, o, _ in items if s == same and o == out) for out in OUTCOMES]
                 for same in (True, False)]
    notes = [f"{len(gold)} gold pairs, {len(predicted) - len(stray)} predicted, "
             f"{len(stray)} predictions outside the gold set (ignored)."]
    return label, [args.raw], [
        common.table("g1-er-summary", "Group 1: entity resolution quality", head, summary,
                     notes),
        common.table("g1-er-by-path", "Group 1: entity resolution by matching path",
                     ["Path", "Pairs routed", "Accepted", "TP", "FP", "Precision",
                      "Precision 95% CI", "Share of all same-entity pairs recovered",
                      "Unresolved", "Rejected"], by_path),
        common.table("g1-er-confusion", "Group 1: confusion matrix (gold label by outcome)",
                     ["Gold label"] + list(OUTCOMES), confusion)]


def add_args(cli):
    cli.add_argument("--raw", type=Path, required=True)


def main(argv=None):
    return common.run_cli("g1_entity_resolution.py", __doc__, add_args, build, argv)


if __name__ == "__main__":
    sys.exit(main())
