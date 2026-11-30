# Claims index

Skeleton for P17-T1, built on 2026-11-30 from the V1 results (check E03, 195 lines).
It maps each path an agent report names to its real committed path, or says why no such
path exists.
It changes no report text; the reports stay as the agents wrote them.
Rows marked TODO are not yet resolved.
TODO(P17-T1 final pass): finish the rows after the last Phase 16 and 17 reports are
filed, so every flagged path is covered.

Source: `target/brief/autograder-v1/selfcheck-results.json` (git-ignored, it names the
student, so it is not committed).
Plan: [P17-T1][plan].

## Columns

| Column | Meaning |
| --- | --- |
| Phase | The phase folder of the report that makes the claim |
| Claimed path | The path as V1 printed it |
| Cause | One of the causes below |
| Real path | The committed path, or `none` |
| Commit or note | The commit that carried it, or why none exists |
| Evidence ID | The report file name, review or gate that carries the claim |

## Causes (counts from V1)

| Cause | Count | How the index answers it |
| --- | --- | --- |
| A. Path changed by other phases' commits (two-track and cross-phase ranges) | 133 | TODO: one row per path, the commit and the phase that carried it |
| B. Inbox path, later moved into a phase folder | 36 | TODO: the folder path after filing; the move is a rename, not an edit |
| C. Committed in commits V1 attributes to no phase | 12 | TODO: commit hash and subject |
| D. Shortened `.../` path | 7 | Resolved below |
| E. Git-ignored scratch under `target/` | 5 | TODO: name them; they were never committed by design |
| F. Path never existed | 2 | Resolved below |

Total 195.

## Two-track commit ranges

TODO: explain which commits carried which phase while Track 1 (phases 4, 5, 6, 12) and
Track 2 (phases 7, 8, 9, 10) ran in parallel, from `git log --name-status` of
`track-1`, `track-2` and the merges into `main`.
Offline source: the rules in [AGENTS.md, Two-track mode][two-track].

## Resolved rows (known offline)

Cause D: the V1 path uses `...` for the package folders.
Real paths were found with `git ls-files`.

| Phase | Claimed path | Real path | Evidence ID |
| --- | --- | --- | --- |
| 03 | `modules/core/.../config/ConfigLoader.scala` | `modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala` | TODO(phase-03 report name) |
| 03 | `modules/core/.../ids/ExternalIds.scala` | `modules/core/src/main/scala/scholarchain/core/ids/ExternalIds.scala` | TODO |
| 03 | `modules/core/.../ids/StableIds.scala` | `modules/core/src/main/scala/scholarchain/core/ids/StableIds.scala` | TODO |
| 03 | `modules/core/.../model/Records.scala` | `modules/core/src/main/scala/scholarchain/core/model/Records.scala` | TODO |
| 03 | `tests/module-unit/core/.../ids/ExternalIdsSuite.scala` | `tests/module-unit/core/scholarchain/core/ids/ExternalIdsSuite.scala` | TODO |
| 03 | `tests/module-unit/core/.../ids/StableIdsSuite.scala` | `tests/module-unit/core/scholarchain/core/ids/StableIdsSuite.scala` | TODO |
| 03 | `tests/module-unit/core/.../wire/WireSuite.scala` | `tests/module-unit/core/scholarchain/core/wire/WireSuite.scala` | TODO |

Cause F: paths that never existed in the repository.
The V1 message says the same, and the plan records them as left untracked on purpose.

| Phase | Claimed path | Real path | Note |
| --- | --- | --- | --- |
| 01 | `stubtest/stub-tests.out` | none | Never committed (V1 says the path never existed) |
| 04 | `tests/module-unit/hadoop/LocalMapReduceSmokeSuite.scala` | none | TODO(confirm which suite replaced it) |

## Live rows

None of the 195 paths is a claim about a live AWS run.
TODO(P17-T1 final pass): if the Phase 15 to 17 reports add claims about live runs, list
them here with the run ID and the evidence file it will come from.

[plan]: phase-17/plan-v1-2026-11-29.md
[two-track]: ../../AGENTS.md#two-track-mode-human-decision-of-2026-11-22
