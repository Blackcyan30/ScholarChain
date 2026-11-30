"""Group 2 (counters view): graph size and integrity from committed run counters.

The record-level g2 generator needs researchers, works and edges files that the 100k runs
did not commit.  This script derives only what the committed counter files support:
  experiments/p15-hadoop-100k-2/raw/s3-curated/stages/*/_counters.json  (hadoop stages)
  experiments/p15-spark-100k-2/raw/s3-graph/_counters.json              (spark export)
  both runner/result.json files (status of the runner)
Nothing is estimated; every row names its source file and key.  Cross-stage rows compare
two counters of the same run chain for equality and report match or MISMATCH.
  g2_counters.py --out DIR [--check]
"""

import argparse
import csv
import io
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import common  # noqa: E402

H = "experiments/p15-hadoop-100k-2/raw"
S = "experiments/p15-spark-100k-2/raw"
SPARK_NOTE = ("S3 readback by experiment-engineer, not runner-accepted "
              "(runner result: status FAILED, pipelineStatus VALIDATION_FAILED)")
HADOOP_NOTE = "runner-accepted (status SUCCEEDED)"


def load(rel):
    return common.read_json(common.REPO / rel)


def build():
    j01 = load(f"{H}/s3-curated/stages/J01-dblp-extract/_counters.json")
    j07 = load(f"{H}/s3-curated/stages/J07-publication-team/_counters.json")
    j08 = load(f"{H}/s3-curated/stages/J08-coauthor-pair-expansion/_counters.json")
    j09 = load(f"{H}/s3-curated/j09/_counters.json")
    sp = load(f"{S}/s3-graph/_counters.json")
    hres, sres = load(f"{H}/runner/result.json"), load(f"{S}/runner/result.json")
    rows = []

    def add(measure, value, source, note):
        rows.append([measure, value, source, note])

    for key in ("INPUT_RECORDS", "ACCEPTED_RECORDS", "REJECTED_RECORDS", "WORKS_WRITTEN",
                "MENTIONS_WRITTEN"):
        add(f"hadoop J01 {key}", j01[key], f"{H}/s3-curated/stages/J01-dblp-extract/_counters.json",
            HADOOP_NOTE)
    add("hadoop J07 TEAMS_WRITTEN", j07["TEAMS_WRITTEN"], f"{H}/s3-curated/stages/J07-publication-team/_counters.json", HADOOP_NOTE)
    add("hadoop J08 EMITTED_PAIRS", j08["EMITTED_PAIRS"], f"{H}/s3-curated/stages/J08-coauthor-pair-expansion/_counters.json", HADOOP_NOTE)
    add("hadoop J09 FIELD_DROPS", j09["FIELD_DROPS"], f"{H}/s3-curated/j09/_counters.json", HADOOP_NOTE)
    for key in ("works", "authorship", "nodes", "edges", "coauthor-edges", "components",
                "largest-component-size", "singleton-researchers", "k-core", "path-evidence",
                "integrity-violations", "semantic-documents", "vector-documents-kept",
                "vector-documents-total"):
        add(f"spark {key}", sp[key], f"{S}/s3-graph/_counters.json", SPARK_NOTE)
    for label, a, b in (
            ("hadoop J01 MENTIONS_WRITTEN = J07 AUTHORSHIP_WRITTEN", j01["MENTIONS_WRITTEN"], j07["AUTHORSHIP_WRITTEN"]),
            ("hadoop J07 TEAMS_WRITTEN = J08 INPUT_RECORDS", j07["TEAMS_WRITTEN"], j08["INPUT_RECORDS"]),
            ("hadoop J01 MENTIONS_WRITTEN = spark hadoop-authorship", j01["MENTIONS_WRITTEN"], sp["hadoop-authorship"]),
            ("hadoop J08 EMITTED_PAIRS = spark hadoop-pair-candidates", j08["EMITTED_PAIRS"], sp["hadoop-pair-candidates"]),
            ("hadoop J07 TEAMS_WRITTEN = spark hadoop-teams", j07["TEAMS_WRITTEN"], sp["hadoop-teams"])):
        add(f"check: {label}", f"{a} vs {b}: {'match' if a == b else 'MISMATCH'}",
            "counters named in the row", "cross-stage equality, no estimate")
    add("runner status p15-hadoop-100k-2", f"{hres['status']} / {hres['pipelineStatus']}", f"{H}/runner/result.json", "")
    add("runner status p15-spark-100k-2", f"{sres['status']} / {sres['pipelineStatus']}", f"{S}/runner/result.json", SPARK_NOTE)
    return rows


def render(rows):
    head = ["Measure", "Value", "Source", "Status"]
    md = ["# Group 2 (counters view): graph size and integrity, live 100k", "",
          "Data class: **LIVE 100k counters** (run p15-hadoop-100k-2 and p15-spark-100k-2).", "",
          "Record-level checks (duplicates, orphans, edge support, known-result cases, "
          "provenance audit) are TODO(live): g2 raw inputs, graph-export of the integrated run, "
          "not committed for these runs.", "",
          "| " + " | ".join(head) + " |", "|" + " --- |" * len(head)]
    md += ["| " + " | ".join(str(c) for c in r) + " |" for r in rows]
    buf = io.StringIO()
    writer = csv.writer(buf, lineterminator="\n")
    writer.writerow(head)
    writer.writerows(rows)
    return "\n".join(md) + "\n", buf.getvalue()


def main(argv=None):
    cli = argparse.ArgumentParser(prog="g2_counters.py")
    cli.add_argument("--out", type=Path, required=True)
    cli.add_argument("--check", action="store_true")
    args = cli.parse_args(argv)
    try:
        md, csv_text = render(build())
    except common.Refused as error:
        print(f"g2_counters.py: refused: {error}", file=sys.stderr)
        return 2
    files = {"g2-counters.md": md, "g2-counters.csv": csv_text}
    if args.check:
        same = all((args.out / n).is_file() and (args.out / n).read_text() == t for n, t in files.items())
        print("g2_counters.py: derived files " + ("match" if same else "DIFFER"))
        return 0 if same else 1
    args.out.mkdir(parents=True, exist_ok=True)
    for n, t in files.items():
        (args.out / n).write_text(t, encoding="utf-8")
    print(f"g2_counters.py: wrote {len(files)} files to {args.out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
