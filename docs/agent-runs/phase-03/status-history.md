# Phase 03 status history

Pruned from `STATUS.md` at the group A milestone.

## Group A task list as planned

- T0a toolchain-engineer (sonnet, medium): make `toolchain/` platform-aware (darwin-arm64
  and linux-x64); install JDK, sbt and scalafmt on the Mac in user space.
  Check: `source toolchain/env.sh`, then `java -version`, `sbt --version`,
  `scalafmt --version`.
- T0b build-engineer: re-verify the phase 2 build on the Mac.
  Check: `sbt check` passes on the Mac.
- T1 documentation-engineer: the phase 3 STATUS rewrite and the run-log.
- T2 dataset-engineer (opus, raised to high: license and checksum accuracy):
  `datasets/dataset-manifest.yaml` for DBLP XML plus DTD and at least three enrichments,
  with cited licenses, snapshots and checksums (UNVERIFIED where not verifiable);
  bounded idempotent scripts, legal samples, schema notes and a validation command.
- T3 domain-engineer (opus, raised to high: shared contracts): the 20 immutable records
  in `modules/core`, stable ID functions, the six enums, validation, uPickle wire formats
  with schema versions, configuration loader, unit tests with frozen JSON examples.
  A new library is requested in the report, not added.
- T4 documentation-engineer milestone: file reports, public API section of
  `modules/core/MODULE.md`, update STATUS.

## Group A outcome

- T0a COMPLETE, T0b COMPLETE, T1 and T1b COMPLETE, T2 COMPLETE.
- T3 BLOCKED-ON build-engineer: the HOCON parser needs `com.typesafe:config`.
- Reports: `step-01` to `step-04` in this folder, and `run-log.md`.

## Carried items as of the phase 3 start

- Spark Scala 2.12 vs 2.13 is open for the human before phase 6.
- `tests/build/check-contract.sh` is not wired into `sbt check` (runs sbt recursively).
- Docker is not installed on the Mac, so `dockerLocal` is unverified.
- Phase 6: local Spark tests on JDK 17 need `Test / fork := true` and `--add-opens`.

## Group B plan as written (pruned from STATUS.md at the group B milestone)

- T5a dataset-engineer: align the linkage keys with the core ID functions.
- T6 build-engineer: wire Typesafe Config in `core`; decide whether manifest validation
  joins `sbt check`.
- T7 dependency-updater: pin the library in `project/Versions.scala`.
- T8 domain-engineer: `HoconConfigFileParser` and tests loading `scholarchain-v1.conf`.
- T9 test-engineer: black-box contract tests in `tests/contracts`.
- T10 documentation-engineer milestone.
- Group A open questions listed in STATUS: Q-DBLP-3, Q-OA-1, Q-OA-2, Q-OA-4, Q-ORCID-1,
  Q-ORCID-3 (the six were resolved by the human on 2026-11-21, see
  `datasets/dataset-manifest.yaml` `resolved_questions`).
- The earlier "pending factory amendment" line (report size, report files, no stops)
  was superseded by the P03-F1 amendment now in STATUS.md.

## Pruned at the phase 03 end milestone (T12)

Group B and group C task lists and outcomes, as they stood in `STATUS.md`:
- Group C was T11 (fresh code-reviewer on the whole diff), a repair loop of at most 3
  rounds, and T12 (the phase report).
- Group B in `STATUS.md` read: `sbt check` green with 88 core tests and 314 contract
  tests; the manifest validator passed with 179 checks (T5c); Typesafe Config 1.4.10 in
  `core`; the strict wire rule in `StrictJson`; linkage keys aligned; the black-box
  loop (fairness verdict `review-fairness-01.md`, repairs T9b and T9d); cloud-only
  `--full` fetches with a 100 MiB local cap (T5c).
- Pending then: the P03-F1 amendment and the deleted `.gitkeep` files; uncommitted
  state of 67 files.
