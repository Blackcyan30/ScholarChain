# Phase 14 gate packet (DRAFT)

Draft written 2026-11-30 before the Phase 14 boundary.
Finalized right after the Phase 14 query smoke passes and the ingestion is launched.
Nothing is torn down at that boundary.
Lines starting with TODO wait for an event; the source is named on the line.

## Decisions needed from the human

1. Write the Phase 14 gate record (block A below) in `human-gate.md` and `commit.txt`.
2. Add the phase 01 accepted commit line (block B below, E06).
3. Ratify the factory diff (block C below) and choose the `@docs/agents.md` import.
4. Send the B'' move when it is ready (decisions section 13).
5. TODO after the Phase 14 query smoke: any decision the smoke result raises.

## Reports and evidence

- Phase report: [phase-report.md](phase-report.md).
- Integrated Hadoop run evidence: `experiments/p15-hadoop-100k-2/raw/`.
- Deferred items: [deferred.md](deferred.md) and
  [Phase 15 deferred](../phase-15/deferred.md).
- Reviews: `review-01` to `review-08` in this folder.
- TODO after the Phase 14 query smoke: smoke receipt path.
- TODO after the ingestion launch: ingestion receipt path.

## Parked list

Taken from `STATUS.md` and the reports; see the phase report for evidence.
TODO at the boundary: mark each open or resolved.

- P14-B2: service-engineer report write denied by guard-ownership.
- P14-B3: `bash -n` of the sheet shell blocks denied by a hook.
- F9: Spot task group at count 0 unproven (P15-D1).
- P15-B5: flaky test fix skipped by the human's decision.
- Rule 9 slip, P15-T10: kept for the final report (decisions section 13).

## Human gate record lines (ready to paste)

Block A, Phase 14 gate record.
Fill every field only from the observed state; none of these values is invented.

```text
# Phase 14 human gate
Reviewed: docs/agent-runs/phase-14/phase-report.md and the evidence it links.
Accepted: TODO after the Phase 14 query smoke (query smoke result)
Rejected: TODO
Manual changes: TODO (the merge and release-folder moves the human ran)
Remaining risk: TODO (Neptune, NAT and ingestion running until the teardown)
APPROVED-COMMIT: TODO 40-hex SHA of the accepted commit on main
APPROVED-ENVIRONMENT: course
COST-ESTIMATE-USD: TODO from the Phase 14 report spend section
BUDGET-REMAINING-USD: TODO from the AWS billing read
```

`commit.txt` holds the accepted commit hash, TODO the same 40-hex SHA.
Only the human writes `human-gate.md` and `commit.txt`.
P01 (plan P17-T3) needs `prompt.md`, an agent report, `human-gate.md` and `commit.txt`
in this folder on `main`.

Block B, phase 01 gate line for E06.
The human adds it personally ("I'll add the accepted commit ea40129 line to the phase
01 human gate myself", decisions section 9).
V1 says the phase 01 gate mentions 6919c8f735, not the accepted commit ea40129cd0.

```text
Accepted commit: ea40129cd03d6e26161ebf40db05df2bc9344d3d (ea40129)
```

Block C, factory ratification of
`docs/agent-runs/inbox/20261130T104500Z-factory-engineer-P17-T5-diff.diff`.
The diff has 20 files and 424 lines.
Its report says `git apply --check --reverse` passed and that it was a reverted tree.
Before the apply, run the commands from `~/dev/ScholarChain-t1` on `track-1`.
The file may have moved to a phase folder at the boundary; use its filed path then.

```text
git apply --check docs/agent-runs/inbox/20261130T104500Z-factory-engineer-P17-T5-diff.diff
git apply docs/agent-runs/inbox/20261130T104500Z-factory-engineer-P17-T5-diff.diff
.claude/hooks/validate-agent-files.sh
.agents/render.sh --check
python3 -B -m unittest discover -s .claude/hooks -p 'test_guard_dangerous.py'
ROUTER=claude .agents/routing-suite.sh
ROUTER=codex .agents/routing-suite.sh
git status --short
```

Expected, from the factory-engineer report:
validate OK for 19 roles, render OK for 44 generated files, 14 guard tests OK,
routing 158/158 under each harness.
Then commit the applied files as a factory change, per AGENTS.md commit format
(for example `chore(agents): ratify the P17-T5 factory diff`), in the human's voice.
After the commit, restart every harness (Claude Code and Codex) so the constitutional
change takes effect.
Open choice for the human: the diff makes CLAUDE.md import `@docs/agents.md` again
(V1 check R06).
That adds about 16K tokens (62,175 characters) to every Claude Code session and
subagent start, about 5K to 21K, and reverses the token amendment of commit 3c00e13.
Codex is not affected.
Option 1: keep the import, which closes R06.
Option 2: drop the import line before the commit and accept the R06 finding.
The plan puts this change last before the tag; the human decides when to apply it.
TODO at the boundary: confirm whether to apply now or before the tag.

## Phase 15 kickoff (for a fresh orchestrator session)

The human decided that Phase 15 starts in a fresh orchestrator session after this gate
(decisions section 12, item 5).

### Live state at the boundary

- The ingestion is running.
- The recording window is open.
- Neptune is up.
- The NAT gateway and the pipeline runtime are running and billing.
- Nothing is torn down yet.
- TODO at the boundary: ingestion run ID, start time, receipt path; query smoke receipt;
  the main and track-1 SHAs; spend and remaining budget.

### Timeline (2026-11-30, CST, from the orchestrator's notes)

- The ingestion ends about 11:50.
- Experiments D and E run right after the ingestion.
- Part A of the demo is recorded about 08:30 during the ingestion.
- Part B is recorded after D and E.
- The teardown starts after the human says "recording done", about 13:30.
- The 16:55 stop-only extension is dropped unless it is needed.
- The tag and submission are about 16:00.
- Hard stop 18:00 (the human has an exam).
- The deadline is 20:00; the tag and submission are done by 19:15 at the latest.
- Experiment B is the Spark-only burst on the 100k Hadoop output; experiment F is cut.

### Standing rules

- Release checkout preamble, five steps for every command in a release checkout:
  cd to the checkout; `source toolchain/env.sh` in the same shell; `python3 -B` for every
  python call; launchers only through their `scripts/*.sh` wrappers with repo-relative
  gate paths; a Terraform command with the pinned Terraform as a literal PATH prefix.
  Step 5 is carried by the factory diff above until it is ratified; until then the
  orchestrator writes all five steps into each work order.
- Rule 9 strict: a denial is a stop and a park line, never the same result through
  another tool.
- Token rules (decisions section 12): standard roles on sonnet; mechanical filing on
  haiku; code-reviewer, infra-engineer and deploy-engineer on opus; work orders name
  only the exact files and sections to read; short digests; small review findings are
  batched into one sweep.
- Asks go in one code block at the top, after WAITING ON YOU.
- The demo script has an Obsidian copy that is kept in step with
  `docs/demo-script.md`.
- Linked code changes one agent at a time: storage first, then services.
- Never write the certificate file extension (decisions section 11).
- Spend is the least that completes the assignment; every cost needs the human's
  sign-off.

### First files to read

1. `STATUS.md`, the track-1 section and its Parked list.
2. `docs/agent-runs/phase-14/gate-packet.md` (this file) and its phase report.
3. `docs/agent-runs/phase-15/deferred.md` and
   `docs/agent-runs/phase-15/recording-window.md`.
4. `docs/agent-runs/human-decisions-2026-11-23.md`, sections 9 to 13.
5. `docs/agent-runs/phase-17/plan-v1-2026-11-29.md`, the evidence-at-each-gate section.
6. `git log --oneline -20` on `track-1`, and the newest inbox reports.

TODO at the boundary: this line is the final line of the finished packet.

GATE: WAITING FOR HUMAN
