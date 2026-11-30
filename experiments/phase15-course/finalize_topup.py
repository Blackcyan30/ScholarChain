#!/usr/bin/env python3 -B
"""Finalize the ingestion top-up manifest p15-ingest-100k-2 from LIVE read-only counts.

Reads (no writes anywhere): sts identity, SQS queue depths, ECS worker counts, S3 Vectors keys,
the pinned Spark load manifests.  Fills priorVectors, priorDeadLetters, expectedFirstWrites and the
chunk bounds, validates with scripts/lib/course_window.validate as is, writes the final file
(create-only) and prints its SHA-256.  Refuses while the queue is busy or workers run: the runner's
own preflight would refuse too, and the counts would drift before launch.

Usage: python3 -B experiments/phase15-course/finalize_topup.py [--dry-run]
"""
import argparse
import hashlib
import json
import sys
from pathlib import Path
from tempfile import TemporaryDirectory

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[1] / "scripts/lib"))
import course_window as cw  # noqa: E402

DRAFT = HERE / "approved-draft/p15-ingest-100k-2.approved.json"
FINAL = HERE / "approved-draft/p15-ingest-100k-2.final.json"
GOAL_LOW, GOAL_HIGH = 10000, 10500


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--dry-run", action="store_true", help="read and validate, write nothing")
    args = parser.parse_args()
    draft = json.loads(DRAFT.read_text())
    spec = draft["ingestion"]
    target = cw.ops.Target(argparse.Namespace(account=draft["account"], profile=draft["profile"],
                                              environment=draft["environment"]))
    target.identify()
    where = cw.names(draft)
    main_q, _ = cw.depth(target, where["queue"])
    dead_q, _ = cw.depth(target, where["deadLetter"])
    workers = cw.worker_counts(target, where["cluster"])
    if any(main_q.values()) or workers != {"desired": 0, "running": 0, "pending": 0}:
        sys.exit(f"REFUSED: queue {main_q} workers {workers}; need an empty queue and 0 workers "
                 "(runner preflight demands the same). Nothing written.")
    if dead_q["inFlight"] or dead_q["delayed"]:
        sys.exit(f"REFUSED: dead-letter queue not settled {dead_q}")
    counts = cw.vector_counts(target, where["vectorBucket"], cw.MAX_VECTORS)
    prior, dead = sum(counts.values()), dead_q["visible"]
    with TemporaryDirectory(prefix="topup-") as scratch:
        probe = dict(draft, ingestion=dict(spec, priorVectors=0, priorDeadLetters=0))
        lines = cw.publication_lines(target, where, probe["ingestion"], scratch)
    chunks = sum(row["recordCount"] for _, row in lines)
    if not (GOAL_LOW <= chunks <= GOAL_HIGH) or prior > chunks or len(lines) > spec["maxMessages"]:
        sys.exit(f"REFUSED: publication chunks {chunks}, prior {prior}, messages {len(lines)} "
                 f"do not fit {GOAL_LOW}..{GOAL_HIGH}")
    # The shards are re-sent whole; their vector keys are derived, so the keys already written are
    # overwritten and only the missing ones count as first writes.  Final total = chunks.
    spec.update(priorVectors=prior, priorDeadLetters=dead, minChunks=GOAL_LOW, maxChunks=GOAL_HIGH,
                expectedFirstWrites=chunks - prior)
    data = (json.dumps(draft, indent=2) + "\n").encode()
    cw.validate(json.loads(data))
    digest = hashlib.sha256(data).hexdigest()
    if not args.dry_run:
        with FINAL.open("xb") as handle:
            handle.write(data)
    print(f"priorVectors={prior} priorDeadLetters={dead} publicationChunks={chunks} "
          f"expectedFirstWrites={chunks - prior} totalAfter={chunks}")
    print(f"{'DRY RUN, not written' if args.dry_run else 'written ' + str(FINAL)}")
    print(f"SHA-256 {digest}")


if __name__ == "__main__":
    main()
