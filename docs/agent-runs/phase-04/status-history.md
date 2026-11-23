# Phase 04 status history

Content pruned from `STATUS.md` (Track 1) at milestone P04-M4B, 2026-11-22.

- Group 4A line: "`sbt check` passed at P04-T1: core 99 tests, contracts 314."
- Carried items done: cross-language normalizer agreement test (P04-T4, 974d810);
  Q-DBLP-4 (P04-T5, ab8ccda; manifest at 86d055a).
- Open item resolved: build-engineer wrote
  `tests/module-unit/hadoop/LocalMapReduceSmokeSuite.scala` outside its territory;
  hadoop-engineer deleted it on purpose in P04-T5.
- Shared changes of group 4A:
  - The P04-F1 amendment line in the shared top was updated (committed at 3310852).
  - The manifest carried item moved out of the shared top into the Track 1 section.
  - P04-T1 (79ccb65): `modules/core` records `MatchCandidate`, `ExactIdentifierKey`
    and `RejectRecord`; additive edits to Wire, Validation and StableIds plus two new
    files.
  - P04-T2 (a73f4a2): `build.sbt` adds Test-scope `hadoop-client-runtime` to `hadoop`.
  - P04-T3 (1b9ba71): `datasets/` manifest wording and `linkage_keys.py` ASCII-only
    fold.
