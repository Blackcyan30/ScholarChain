# ScholarChain status

Phase end of 2026-11-30 (track-1, Claude Code, worktree `~/dev/ScholarChain-t1`).
The previous version (state of 2026-11-29) is in
[status-history.md](docs/agent-runs/phase-17/status-history.md).
Human decisions:
[human-decisions-2026-11-23.md](docs/agent-runs/human-decisions-2026-11-23.md).
Hard limits: $25 cap, deadline 20:00 CST on 2026-11-30, the human's own stop 18:00.

## Done

- Phases 14 and 15: Z3 release `8aa7b9e` READY (runtime stop 2026-12-01 00:00 UTC);
  Hadoop `p15-hadoop-100k-2` and Spark `p15-spark-100k-2` completed on EMR;
  ingestion 10,500 vectors over two runs (`p15-ingest-100k-1` and `-2`).
- Phase 16: evaluation generators and offline replay tables; live ingestion slots.
  Index: [evaluation](docs/evaluation.md).
- Phase 17: documentation, claims index, final report with the manual interventions, the
  failures of 2026-11-30 and the root cause list
  ([final report](reports/final-report.md)), and demo Part B replanned ([demo script](docs/demo-script.md)).
- Phase folders 15, 16 and 17 hold `prompt.md` (reconstructed records), `phase-report.md`
  and their reports, filed unchanged from the inbox.

## Not done (negative results kept)

- Neptune bulk load: not completed (3 s submit timeout, unknown-claim handling, 200 ms
  graph readiness probe).
  Spark Neptune export in S3: 1,698,403 records, `sha256:892fc8cb...`.
- Experiments D and E not run; B and F cut.
  Measured cost not available (signed ceilings only).
- Live query serves metric questions only (metrics-only replay); paths and communities
  are shown from the Spark export in S3.
- Window teardown skipped; the cleanup path lacks an archive acceptance (P15-T90).

## Half done and uncommitted

- Working tree is uncommitted: the three-phase evidence filing (about 230 moved
  reports), `docs/evaluation.md`, `reports/final-report.md`, `docs/demo-script.md`,
  `STATUS.md`, the phase 15 to 17 `prompt.md` and `phase-report.md`.
- Untracked experiment files from the ingestion (`p15-ingest-100k-*` manifests,
  `finalize_topup.py`); owner experiment-engineer.
- In the inbox on purpose: P15-T0-CUTS-list (referenced by experiment drafts) and the
  P17-T5 factory diff and report (awaiting ratification).
- About 460 older inbox files (phases 4 to 14) were not in this milestone's scope.

## Next steps

1. Human commits (staging the files above), then on main writes the proposed
   `commit.txt` for phases 14 to 17 and `human-gate.md` for 16 and 17 from
   [the proposal](docs/agent-runs/inbox/20261130T233000Z-documentation-engineer-P17-G3-human-files.md).
2. Human runs the cleanup after 18:00 CST (ECS stops itself at 18:00; NAT, Neptune and
   ALB stay billable, about 0.24 USD an hour by estimate).
3. Rerun autograder V1 after the commit:
   `cd /Users/talha/dev/CS441_Autograder_For_Students/V1` then
   `./selfcheck.sh --student <NetID> --out <dir outside the repo>`
   `/Users/talha/dev/ScholarChain-t1`.
4. No TODO slot is open in the final report or `docs/evaluation.md`; D and E are
   recorded as not run.

## Open blockers

- BLOCKED-ON: human, for the commit, the gate and commit files, and the cleanup.
- Open autograder items: K01, E06, C03, C01, C02, F03, O02, A01, R03, R06
  (see the
  [P17-G1 report](docs/agent-runs/phase-17/20261130T214500Z-documentation-engineer-P17-G1.md)).

## AWS setup values (non-secret)

- Account `762197749394`, region `us-east-2`, profile `scholarchain-project`.
- State bucket `scholarchain-tfstate-762197749394-use2`.
- Smoke token and CA bundle stay in `~/.scholarchain`; never print them.

## Standing rules

- Every sbt run goes through `bash scripts/locked-check.sh`.
- Rule 9: a denied action is a stop; hooks block some command words even in prose.
- Local data stays at samples scale.
