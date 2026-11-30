"""Shared helpers for the Phase 16 table generators: seals, intervals, deterministic output.

Every generator reads frozen raw inputs by path, refuses an input whose SHA-256 differs
from its seal, and writes a Markdown table and a CSV that are byte-stable for the same
input (rerun with --check to compare).
Standard library only.
"""

import argparse
import csv
import hashlib
import json
import math
import random
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
REPLAY = "offline replay fixture"
LIVE = "LIVE"
BENCHMARK = REPO / "modules/rag/evaluation/collaboration-v1.json"
T975 = {1: 12.706, 2: 4.303, 3: 3.182, 4: 2.776, 5: 2.571, 6: 2.447, 7: 2.365, 8: 2.306,
        9: 2.262, 10: 2.228, 15: 2.131, 20: 2.086, 30: 2.042}


class Refused(Exception):
    """An input is missing, unsealed or changed; the generator writes nothing."""


def require(condition, reason):
    if not condition:
        raise Refused(reason)


def sha256_file(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def read_json(path):
    try:
        return json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, ValueError) as error:
        raise Refused(f"cannot read {path}: {error}")


def read_jsonl(path):
    try:
        text = Path(path).read_text(encoding="utf-8")
        return [json.loads(line) for line in text.splitlines() if line.strip()]
    except (OSError, ValueError) as error:
        raise Refused(f"cannot read {path}: {error}")


def tree_digest(root, suffix=".md"):
    lines = [f"{p.relative_to(root).as_posix()} {sha256_file(p)}"
             for p in sorted(Path(root).rglob(f"*{suffix}"))]
    return hashlib.sha256("\n".join(lines).encode()).hexdigest(), len(lines)


def data_class(seal):
    if seal.get("rehearsal") is True or seal.get("data_class") == REPLAY:
        return REPLAY
    require(seal.get("data_class", LIVE) == LIVE, "seal data_class must be LIVE or "
            f"{REPLAY!r}")
    return LIVE


def verify(directory, names=(), seal=None, tree=None):
    """Check the seal (seal.json or generator.json) against the files; return its class."""
    directory = Path(directory)
    require(directory.is_dir(), f"input directory missing: {directory}")
    seal_path = Path(seal) if seal else next(
        (directory / n for n in ("seal.json", "generator.json") if (directory / n).is_file()),
        None)
    require(seal_path is not None, f"no seal.json or generator.json in {directory}")
    document = read_json(seal_path)
    listed = document.get("files", {})
    for name in names:
        require(name in listed, f"{name} is not listed in the seal {seal_path}")
        require((directory / name).is_file(), f"{name} missing in {directory}")
        require(sha256_file(directory / name) == listed[name]["sha256"],
                f"{name} sha256 differs from the seal: raw data changed")
    if tree:
        digest, count = tree_digest(directory, tree)
        require(document.get("tree_sha256") == digest and document.get("tree_files") == count,
                f"{directory} {tree} tree differs from the seal")
    return data_class(document), document


def ratio(num, den):
    return None if not den else num / den


def wilson(k, n, z=1.96):
    """Wilson score interval for a proportion; None for an empty denominator."""
    if not n:
        return None
    p = k / n
    centre = (p + z * z / (2 * n)) / (1 + z * z / n)
    half = z * math.sqrt(p * (1 - p) / n + z * z / (4 * n * n)) / (1 + z * z / n)
    return max(0.0, centre - half), min(1.0, centre + half)


def bootstrap(values, resamples=2000, seed=16):
    """Mean and 95% percentile bootstrap interval over per-case values."""
    values = list(values)
    if not values:
        return None, None
    mean = sum(values) / len(values)
    if len(values) < 2:
        return mean, None
    rng = random.Random(seed)
    means = sorted(sum(rng.choice(values) for _ in values) / len(values)
                   for _ in range(resamples))
    return mean, (means[int(0.025 * resamples)], means[int(0.975 * resamples) - 1])


def t_interval(values):
    """Mean and 95% t interval across repeated runs; None below two runs."""
    values = list(values)
    if not values:
        return None, None
    mean = sum(values) / len(values)
    if len(values) < 2:
        return mean, None
    df = len(values) - 1
    crit = T975.get(df) or T975[max(k for k in T975 if k <= df)] if df <= 30 else 1.96
    sd = math.sqrt(sum((v - mean) ** 2 for v in values) / df)
    half = crit * sd / math.sqrt(len(values))
    return mean, (mean - half, mean + half)


def percentile(values, p):
    ordered = sorted(values)
    return ordered[max(1, math.ceil(p / 100 * len(ordered))) - 1] if ordered else None


def num(value, digits=4):
    if value is None:
        return "-"
    if isinstance(value, bool):
        return str(value).lower()
    if isinstance(value, float):
        return f"{value:.{digits}f}"
    return str(value)


def interval(ci):
    return "-" if ci is None else f"[{ci[0]:.4f}, {ci[1]:.4f}]"


def table(stem, title, headers, rows, notes=()):
    return {"stem": stem, "title": title, "headers": list(headers),
            "rows": [[num(c) for c in r] for r in rows], "notes": list(notes)}


def render(tab, label, inputs):
    banner = ("OFFLINE REPLAY FIXTURE: synthetic rows that test the generator; "
              "not a measurement of the deployed system."
              if label == REPLAY else "Live measurement from frozen raw inputs.")
    lines = [f"# {tab['title']}", "", f"Data class: **{label}**", "", banner, "",
             "| " + " | ".join(tab["headers"]) + " |",
             "| " + " | ".join("---" for _ in tab["headers"]) + " |"]
    lines += ["| " + " | ".join(c.replace("|", "/") for c in row) + " |"
              for row in tab["rows"]]
    lines += [""] + [f"- {note}" for note in tab["notes"]]
    lines += ["- Inputs: " + ", ".join(f"`{i}`" for i in inputs), ""]
    md = "\n".join(lines)
    out = [list(tab["headers"])] + tab["rows"]
    csv_lines = []

    class Sink:
        def write(self, text):
            csv_lines.append(text)
    csv.writer(Sink(), lineterminator="\n").writerows(out)
    return md, "".join(csv_lines)


def emit(out_dir, tables, label, inputs, check=False):
    out_dir = Path(out_dir)
    files = {}
    for tab in tables:
        md, csv_text = render(tab, label, inputs)
        files[f"{tab['stem']}.md"], files[f"{tab['stem']}.csv"] = md, csv_text
    if check:
        return all((out_dir / n).is_file() and (out_dir / n).read_text(encoding="utf-8") == t
                   for n, t in files.items())
    out_dir.mkdir(parents=True, exist_ok=True)
    for name, text in files.items():
        (out_dir / name).write_text(text, encoding="utf-8")
    return sorted(files)


def run_cli(prog, doc, add_args, build, argv=None):
    """build(namespace) -> (label, inputs, tables); exit 0 ok, 1 --check differs, 2 refused."""
    cli = argparse.ArgumentParser(prog=prog, description=doc, allow_abbrev=False)
    add_args(cli)
    cli.add_argument("--out", type=Path, required=True)
    cli.add_argument("--check", action="store_true",
                     help="recompute and compare with the files already in --out")
    args = cli.parse_args(argv)
    try:
        label, inputs, tables = build(args)
        result = emit(args.out, tables, label, inputs, args.check)
    except (Refused, KeyError, TypeError, ValueError) as error:
        print(f"{prog}: refused: {error}", file=sys.stderr)
        return 2
    if args.check:
        print(f"{prog}: derived files match" if result else f"{prog}: derived files DIFFER")
        return 0 if result else 1
    print(f"{prog}: wrote {len(result)} files to {args.out} ({label})")
    return 0


def load_benchmark(path=None):
    """Return (cases by id, benchmark version, sha256) for the versioned question set."""
    path = Path(path or BENCHMARK)
    document = read_json(path)
    cases = {c["id"]: c for c in document["cases"]}
    require(len(cases) == len(document["cases"]), "duplicate benchmark case ids")
    return cases, document["benchmarkVersion"], sha256_file(path)
