# Phase 4 and 5 gate packet

Human ratification of the shared gate remains pending.
On 2026-11-22 the human directed Track 1 to finish the open work in phases 4 and 5
before phase 6.
The human did not accept either phase with its open gaps.
Checkpoint `47be1b7` records the earlier supported gate packet as historical evidence.
Codex is carrying out the current repairs while the choice of harness and purchase,
and final ratification of the D1 waiver wording, remain undecided.
The human authorized P04-T7 damaged compressed and oversized input repairs, visible
reject tests, and a real ORCID profile trace to the correct author.
The human requested a source-binding recommendation and a full Hadoop run proposal.
A dataset change has not been authorized.
[Review 19](../phase-04/review-19-report.md) closed P04-B4 and left P04-B2 open.
The follow-up repair was denied by automated screening and parked as P04-B13.
The earlier P04-T7 full-check pass predates two new J02 regression tests.
Three subsequent full checks failed those tests and produced no new passing marker.
The [Track 1 status](../../../STATUS.md#parked) records the verbatim denial and
unpark condition.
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

P05-B5 human labeling is complete for the 200 DBLP sample pairs in the external
review workbook and reviewed gold file identified in [Track 1 status](../../../STATUS.md#track-1).
The original tracked cohort remains unlabeled.
All 100 paper labels are different, so this set cannot estimate same-paper recall.
The local evaluation has zero pending labels.
For researchers, 47 of 47 accepted links are correct, recall is 47/51, and
coverage is 47/100 under the evaluator's definitions.
Paper precision, recall and F1 are undefined, with zero accepted coverage.
The raw output is `~/Documents/ScholarChain-review/p05-b5-evaluation-200.json`.
An 11-pair paper supplement is ready for human review at
`~/Documents/ScholarChain-review/phase-05-paper-match-supplement.xlsx`.
The separate supplement has no labels or generated predictions yet.
It needs typed normalized source inputs and predictions before scoring.
P05-B4 requires authorization and setup for live-model validation.
The local batch reported zero model calls in [review 06](review-06-report.md).
The Spark and Scala recommendation requires Phase 6 runtime proof and any applicable
cloud cost approval, per the
[analysis](20261122T142414Z-spark-engineer-P05-T1-analysis.md).

P05-T7's [initial review](review-07-report.md) requested two repairs.
The [owner report](20261122T154305Z-entity-resolution-engineer-P05-T7.md) records
the fixes and reported tests.
[Review 10](review-10-report.md) approved the supported scope and P05-B7 isolation.
