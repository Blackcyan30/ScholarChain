# Module `spark`

## Purpose

Temporal weighted coauthorship graph construction and distributed graph analytics.
The analytics are degrees, components, distances, communities, bridge scores, k-core,
trends and evidence paths.

## Owner and paths

- Owner: spark-engineer (documentation-engineer owns only this file).
- sbt project: `sparkAnalytics`; folder: `modules/spark`.
- Source roots, empty `.gitkeep` placeholders only:
  - `modules/spark/src/main/scala`
- Unit-test root: `tests/module-unit/spark/` (never `src/test`).

## Public API

None yet.
No source exists, so there is nothing to document or to test black-box.

## Done

- The sbt project compiles with no application logic (phase 2).
- Source and unit-test roots exist as `.gitkeep` placeholders.

## Not done

- All application code and all unit tests.
- No test case exists; `sbt check` reports 0 test cases for this module.

## Known issues

OPEN, blocking for phase 6 cloud runs.
Scala 3 needs the Scala 2.13 library, while EMR 7.x Spark 3.5 runs on Scala 2.12.
Scala varargs methods such as `select`, `groupBy` and `agg` can fail at link time.
The failure is NoSuchMethodError.
Compiling here proves only that it compiles.
The human decides the Spark runtime before phase 6.
Evidence: `docs/agent-runs/phase-02/step-08-spark-engineer-report.md`, RISKS item 1.

Local Spark tests on JDK 17 will need `Test / fork := true` and `--add-opens` JVM options.
Ask build-engineer when the first Spark test is written.

A graph library such as GraphFrames would be a new dependency.
It raises the same 2.12 vs 2.13 question and goes through build-engineer.

## Dependencies

- Project: `core`.
- Library: `spark-sql` 3.5.9 via `CrossVersion.for3Use2_13`, Provided.
- Packaged by `packageJobs` into `target/jobs/`.

Allowed by the boundary table in `AGENTS.md`; no module depends on `services`.
