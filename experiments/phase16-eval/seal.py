"""Seal a frozen raw input so a generator can refuse it if it later changes.

  seal.py DIR --files a.jsonl b.json --data-class LIVE --run-id RUN [--out DIR/seal.json]
  seal.py DIR --tree .md --data-class LIVE --run-id RUN --out experiments/phase16-eval/seals/g6.json

The seal is a new file; the raw files are never edited.  Refuses to overwrite a seal.
"""

import argparse
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import common  # noqa: E402


def seal(directory, files=(), tree=None, data_class=common.LIVE, run_id="", out=None):
    directory = Path(directory)
    document = {"run_id": run_id, "data_class": data_class, "files": {
        n: {"sha256": common.sha256_file(directory / n),
            "lines": len((directory / n).read_text(encoding="utf-8").splitlines())}
        for n in files}}
    if tree:
        document["tree_sha256"], document["tree_files"] = common.tree_digest(directory, tree)
    out = Path(out or directory / "seal.json")
    if out.exists():
        raise common.Refused(f"{out} exists; a seal is never overwritten")
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(document, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    return out


def main(argv=None):
    cli = argparse.ArgumentParser(prog="seal.py", description=__doc__.split("\n")[0])
    cli.add_argument("directory", type=Path)
    cli.add_argument("--files", nargs="*", default=[])
    cli.add_argument("--tree", default=None)
    cli.add_argument("--data-class", choices=(common.LIVE, common.REPLAY), default=common.LIVE)
    cli.add_argument("--run-id", default="")
    cli.add_argument("--out", type=Path, default=None)
    args = cli.parse_args(argv)
    try:
        print(f"seal.py: wrote {seal(args.directory, args.files, args.tree, args.data_class, args.run_id, args.out)}")
    except (common.Refused, OSError) as error:
        print(f"seal.py: refused: {error}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
