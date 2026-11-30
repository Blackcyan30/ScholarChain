# Claims index

Built on 2026-11-30 for P17-T1 from the autograder V1 results (check E03, 195 lines).
It maps each path an agent report names to its real committed path, or says why no such
path exists.
It changes no report text; the reports stay as the agents wrote them.
History is not rewritten; every answer below is an index over what exists.

Source: `target/brief/autograder-v1/selfcheck-results.json` (git-ignored, it names the
student, so it is not committed).
Plan: [P17-T1][plan].
Files of this index:

- This file: the causes, the two-track ranges and the notes on E01, E04 and E05.
- [claims-index-paths.md](claims-index-paths.md): all 195 E03 paths, one entry each.
- [claims-index-commits.md](claims-index-commits.md): the commit-to-phase index
  for check G03, one row per commit (309 on track-1 at the time of writing).

## Causes of the 195 E03 lines

| Cause | Count | What it means |
| --- | --- | --- |
| A | 133 | The path exists; other phases' commits also changed it |
| B | 36 | An inbox path, later moved into a phase folder |
| C | 12 | Committed, in commits whose subject names no phase V1 reads |
| D | 7 | A `...` shortened path, all phase 03 |
| E | 5 | Git-ignored scratch under `target/`, all phase 14 |
| F | 2 | The path never existed, left untracked on purpose |

The counts add to 195, the same as the V1 list.
Every path appears in [claims-index-paths.md](claims-index-paths.md) with its cause.

### Cause A

Shared files (for example `STATUS.md`, `build.sbt`, `docs/agents.md`, `tests`) are
touched by many phases, and one commit often carries the work of several agents.
V1 matches a report's path to commits whose message names the same phase.
Where track-1 and track-2 worked in parallel, a path was also carried by checkpoint and
merge commits (see the ranges below).
Each entry in the path list gives the phases V1 found and the first commit.

### Cause B

Agents write reports only to `docs/agent-runs/inbox/`.
The documentation engineer later moves each file unchanged into the phase folder
(AGENTS.md, Reports), so the inbox path in a report no longer exists.
Each of the 36 entries gives the phase folder path and the commit that added it there.
The text of a moved file is the text the agent wrote.

### Cause C

These 12 files are committed.
The commits that carried them have subjects such as
`2c310d6 fix(infra): close the phase 14 deploy gaps for the sample smoke`
and `82f3dd5 feat(infra): add the evidence archive key to the foundation`.
The phase is in the commit body (`phase 14, infra-engineer`), which V1 does not read.
Their phase is in the [commit index](claims-index-commits.md).

### Cause D

Seven phase 03 reports abbreviate package folders with `...`.
Each entry gives the real path, found with `git ls-files`.

### Cause E

Five phase 14 reports name files under `target/infra-engineer/p14/`: two `.tfvars`
files and three Hadoop stage manifests.
`target/` is git-ignored by design, so these were never committed.
They are run scratch; the reports that name them carry the figures that matter.

### Cause F

- Phase 01: `stubtest/stub-tests.out` was an output file in the agent's scratch
  folder (`step-02-factory-engineer-report.md` line 12 says so).
  It was never committed.
- Phase 04: `tests/module-unit/hadoop/LocalMapReduceSmokeSuite.scala` was written by
  build-engineer outside its territory and left untracked on purpose.
  hadoop-engineer deleted it in P04-T5 (`phase-04/status-history.md`).
  No file replaced it under that name; `git ls-files tests/module-unit/hadoop` lists the
  suites that exist.

## Two-track commit ranges

Two-track mode ran from the human decision of 2026-11-22: track-1 (phases 4, 5, 6, 12)
and track-2 (phases 7, 8, 9, 10) committed on their own branches in parallel.
Rules: [AGENTS.md, Two-track mode][two-track].

- `main` took merges, not edits, from both tracks.
  The merge commits, from `git log --merges`, are:
  `4807b86` (main into track-2, 11-23), `2a2b400`, `1bf135d` and `aef1efe` (track-2
  commits merged by hash, 11-23), `6567f16` and `1aff1f2` (track-2 merges, 11-23),
  `a866727` (main into track-1, 11-24), `d577ac3` (track-1 offline release work, 11-29)
  and `34d8b27` (track-1 work for phases 11 to 15, 11-29).
- Checkpoint commits `1b2acd3` (phases 4 and 5) and `14dd5e1` (phases 7 and 8) carry the
  filed reports of two phases at once; V1 sees one commit for two phases.
- Track-2 ended on 11-23 at `23a3498`; `git merge-base track-1 track-2` is that commit,
  so track-2 is fully contained in track-1.
- Serial work from 11-24 (phases 11 to 15) ran on track-1 only.
  `git log` subjects name the phase from phase 14 on (`docs(phase-15): ...`).

The first phase each commit names is in the
[commit index](claims-index-commits.md).
A phase named only in a body may be an incidental mention; the "Named in" column shows
which.

## Check G03: commits that name a phase

V1 reads the subject, found 15 of 229 commits at its run, and lists phases 01 to 03,
06 to 10, 12 and 13 as unnamed.
The project convention puts `phase NN, <agent>` in the body (AGENTS.md, Commits).
The [commit index](claims-index-commits.md) shows, for all 309 commits at the time of
writing, 103 that name a phase in the subject, 184 in the body and 22 in neither.
The 22 are early or merge commits with no phase; none is invented.
From now on subjects use `docs(phase-NN): ...` where the change is a filing.

## Check E01: phases 06 and 09

V1 reads files for the 14 report fields.
Phases 06 and 09 hold no step report files with those 14 fields; the files that hold
the record of the work are:

- Phase 06: `phase-06/run-log-codex-6a.md`, `phase-06/phase-report.md`,
  `phase-06/review-01-report.md` and `phase-06/review-02-report.md`.
- Phase 09: `phase-09/run-log.md`, `phase-09/phase-report.md`,
  `phase-09/closeout-addendum.md` and `phase-09/retrieval-evidence.md`.

No report was edited to satisfy the checker.

## Check E04: files changed but not in the report

The files V1 lists for phases 01 to 06 and 09 to 13 are mostly generated or shared:

- Rendered adapters (`.claude/agents/`, `.codex/agents/`), which `.agents/render.sh`
  regenerates from `.agents/roles/*.md`, so an agent report names the source, not each
  copy.
- Control-plane files changed under factory-engineer work orders and ratified by the
  human (`docs/agents.md`, hooks, `.agents/**`).
- Notes files (`STATUS.md`, `PROJECT_MEMORY.md`, `MODULE.md`) that the documentation
  engineer updates at each milestone from the reports.
- `build.sbt`, `project/**` and `.gitignore`, changed by build-engineer for the phase.

Every such change is in git history, and the commit index gives the phase each commit
names.
Phase 06 lists one file:
`tests/module-unit/spark/scholarchain/spark/SparkExportSuite.scala`.
This index does not claim that every file was disclosed in a report; a reader can follow
any file with `git log --follow <path>`.

## Check E05: owner mismatches

V1 says the ownership source was "fallback parse of docs/agents.md table (misses prose
and secondary columns)", so it pairs a report's agent with every file in the phase's
commits.
In this project a track orchestrator or the human commits, and one commit carries the
files of several agents.
The territory rows that decide ownership are in `docs/agents.md` section 2, which the
hooks read from disk and enforce on every write.
`.claude/hooks/validate-agent-files.sh` replayed on 2026-11-30 exit 0 and reported:
"2554 files with one writer".

## Live rows

None of the 195 paths is a claim about a live AWS run.
Live run claims are in the phase 14 and 15 reports and their gate packets.

[plan]: phase-17/plan-v1-2026-11-29.md
[two-track]: ../../AGENTS.md#two-track-mode-human-decision-of-2026-11-22
