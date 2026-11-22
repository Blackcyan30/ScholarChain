# Phase 4 and 5 gate packet

Human ratification of the shared gate remains pending.
Phase 4's supported checkpoint is `3579e1b`.
The [Phase 4 report](../phase-04/phase-report.md) and
[Phase 5 report](phase-report.md) distinguish supported scope from full gates.
The [Phase 4 run log](../phase-04/run-log.md) and [Phase 5 run log](run-log.md)
index the filed reports and reviews.

## Human decisions to carry forward

The source is [Track 1 status](../../../STATUS.md#track-1).

- D1: The Claude Code cutoff permits the mid-group switch to Codex.
  Ratify the fixed-harness waiver wording at this gate.
  A switch back may occur only at a group boundary.
- D2: Use a fresh high-effort Codex reviewer for unfinished Claude-authored reviews as
  an exception to same-harness review.
- D3: Expand every team of at least two with streaming pairs and retain team size.
  The oversize threshold is for reporting and counters only.
  Test exact pair counts across the specified sizes.
  Phase 6 preserves exact `jointPublicationCount` and separately adds per-paper
  `1/(n-1)` fractional weight for communities and bridges.
  Phase 6 documents both measures and verifies hand-checked counts and weights.
- D4: Repair blocker or major spec-gate, graded-requirement, correctness, provenance,
  idempotency or security findings.
  Report minor findings and nits for Phase 11.
  Re-review open blocker and major findings and repair-scope regressions only.
  Park a second occurrence.
- D5: Merge same-group open work per owner when coherent, with at most about four jobs
  or components per order, preserving every original task ID.
  Each order gets its own `sbt check`, fresh code-reviewer review and own commit.
  Keep repairs with the same owner and ID, without new lettered repair tasks.
  Allow at most one addendum per report and use the next report for later evidence.
  Cite older reports by path without restating them.
  Preserve committed work and let already running work finish as-is.

## Supported results and boundaries

[Phase 4 review 15](../phase-04/review-15-report.md) verifies 125,250 unique pairs
for the 501-author team.
Reviewed J01 accepts plain decompressed DBLP XML.
Plain one-file-per-profile ORCID XML was sample-checked in the uncommitted, parked
J02 draft; its ingestion is not part of approved supported scope.
Compressed bytes under XML aliases and compressed ORCID input remain parked, as
[status](../../../STATUS.md#parked) records.
[Review 10](review-10-report.md) records the selected `/candidates` replay of 161
rows to 72 decisions and 25 review rows, and 200 unchanged unlabeled gold rows.
The [owner report](20261122T154305Z-entity-resolution-engineer-P05-T7.md) records
968 passed and five ignored in `sbt check`, and zero local model calls.

## Parks and remaining evidence

[Track 1 status](../../../STATUS.md#parked) contains P04-B1 through P04-B12 and
P05-B1 through P05-B5, including owners, evidence, set-aside scope and unpark steps.
P05-B6 is the additional factory-engineer report-edit denial recorded verbatim in the
[partial archive inventory](m5c-partial-inventory.md).
The denied historical edit remains untouched; source and checkpoint evidence are
separate.
Unparking requires an authorized factory review of the report guard.

P05-B7 is owned by entity-resolution-engineer.
Bare J06 job-directory input is parked after a repeated CLI data-drop risk in
[review 09](review-09-report.md).
Validated `/candidates` directories and explicit files remain supported.
Isolation rejects bare job directories in both CLIs, as
[review 10](review-10-report.md) records.
Unpark after implementing complete job-directory input and independent review.

P05-B5 requires human labels for the 200 currently unlabeled gold pairs before
independent quality evaluation.
P05-B4 requires authorization and setup for live-model validation.
The local batch reported zero model calls in [review 06](review-06-report.md).
The Spark and Scala recommendation requires Phase 6 runtime proof and any applicable
cloud cost approval, per the
[analysis](20261122T142414Z-spark-engineer-P05-T1-analysis.md).

P05-T7's [initial review](review-07-report.md) requested two repairs.
The [owner report](20261122T154305Z-entity-resolution-engineer-P05-T7.md) records
the fixes and reported tests.
[Review 10](review-10-report.md) approved the supported scope and P05-B7 isolation.
