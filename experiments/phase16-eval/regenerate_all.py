"""Group 7, reproducibility: regenerate every Phase 16 table with one command.

  python3 -B experiments/phase16-eval/regenerate_all.py --config inputs.replay.json
  python3 -B experiments/phase16-eval/regenerate_all.py --config inputs.live.json
  ... --check          recompute and compare with the files already written
  ... --only g3 g4     run only these groups

The config names, per group, the frozen raw paths (relative to the repository root) and
the output folder.  A path still holding a <PLACEHOLDER> is refused before anything runs.
Groups run cheapest first: g3, g4, g1, g2, g5, g6.  A refused group does not stop the
others; the exit code is 2 if any group was refused and 1 if --check found a difference.
The run writes only under the output folder, plus index.md listing the tables.
"""

import argparse
import json
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import common  # noqa: E402
import g1_entity_resolution, g2_graph_correctness, g3_retrieval  # noqa: E402,E401
import g4_answer_quality, g5_performance, g6_factory  # noqa: E402,E401

GROUPS = {"g3": g3_retrieval, "g4": g4_answer_quality, "g1": g1_entity_resolution,
          "g2": g2_graph_correctness, "g5": g5_performance, "g6": g6_factory}
PATH_OPTIONS = {"raw", "reviewed", "benchmark", "ops", "runs", "seal"}


def argv_for(group, options, out):
    argv = []
    for name, value in options.items():
        values = value if isinstance(value, list) else [value]
        for item in values:
            if isinstance(item, str) and re.search(r"<[A-Za-z0-9_-]+>", item):
                raise common.Refused(f"{group}: {name} still holds a placeholder: {item}")
        argv += [f"--{name}"] + [str(common.REPO / v) for v in values]
    return argv + ["--out", str(out)]


def main(argv=None):
    cli = argparse.ArgumentParser(prog="regenerate_all.py", description=__doc__.split("\n")[0])
    cli.add_argument("--config", type=Path, required=True)
    cli.add_argument("--check", action="store_true")
    cli.add_argument("--only", nargs="+", choices=sorted(GROUPS), default=None)
    args = cli.parse_args(argv)
    config_path = args.config if args.config.is_absolute() or args.config.exists() \
        else common.HERE / args.config
    config = common.read_json(config_path)
    out = common.REPO / config["out"]
    status, listing = 0, []
    for group in [g for g in GROUPS if args.only is None or g in args.only]:
        options = config["groups"].get(group)
        if options is None:
            print(f"regenerate_all.py: {group}: not configured, skipped")
            continue
        try:
            group_argv = argv_for(group, options, out / group)
        except common.Refused as error:
            print(f"regenerate_all.py: refused: {error}", file=sys.stderr)
            status = max(status, 2)
            continue
        code = GROUPS[group].main(group_argv + (["--check"] if args.check else []))
        status = max(status, code)
        listing.append(f"- {group}: exit {code}, folder `{(out / group).relative_to(common.REPO)}`")
    if not args.check and listing and status == 0:
        out.mkdir(parents=True, exist_ok=True)
        (out / "index.md").write_text(
            f"# Phase 16 tables\n\nConfig: `{config.get('name')}`, data class "
            f"**{config.get('data_class')}**.\n\n" + "\n".join(listing) + "\n", encoding="utf-8")
    return status


if __name__ == "__main__":
    sys.exit(main())
