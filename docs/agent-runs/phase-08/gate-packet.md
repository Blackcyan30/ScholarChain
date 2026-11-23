# Phases 07 and 08 pending human review packet

The local G2, G3 and build repairs passed review and are committed.
No final ratification is recorded here.

- [Phase 7 report](../phase-07/phase-report.md) records the local storage work.
- [Phase 8 report](phase-report.md) records the local embedding and retrieval work.
- [G1 and G4 review](review-g1-g4-report.md) approves the reviewed local scopes.
- [G2 initial review](review-g2-01-report.md) records two major findings.
- [G2 re-review](review-g2-02-report.md) closes cleanup and repeats task isolation.
- [G3 final re-review](review-g3-05-report.md) records the open receipt defect.
- [Reopened G3 review](review-g3-reopened-01-report.md) requests a cleanup repair.
- [Reopened G2 review](review-g2-reopened-report.md) approves isolation and records
  its stop hook; [build review](review-build-reopened-report.md) approves the build.
- [Final G3 review](review-g3-reopened-03-report.md) approves the receipt repair.

## Parked work and decisions

P08-B6 and P08-B7 were reopened as local G2 and G3 work.
G2, build and G3 were committed as `2c0788a`, `697ab3a` and `581f389`.
P08-B6 and P08-B7 are closed for local implementation; live checks remain parked.
The [later checks](check-evidence.md#reopened-local-candidates) report 542 passes
and three ignored in ordinary checks, and one pass and four ignored in the dedicated
profile-unset suite.
The [resumed check](check-evidence.md#resumed-local-check) includes the G3 repair and
reports 543 passed and three ignored, plus one pass and four ignored in the dedicated
profile-unset suite.

- P08-B9, Track 1 and human: the consumer compatibility check awaits an actual Phase 6
  producer fixture and a human integration decision.
  Track 1 head `47be1b7` is Phase 5 with Spark placeholders; no fixture is available.
- P08-B8, human: a Phase 3 inbox restoration was denied by the ownership hook.
  The byte-identical attachment remains under `docs/agent-runs/phase-03/`.
  The [report](../inbox/20261122T113301Z-documentation-engineer-P08-T5-resume.md)
  preserves the verbatim denial; human resolution is required.
- P07-B1 parks bounded live storage readback until Phase 15 authorization.
- P07-B2 parks the denied optional hook inspection.
- P08-B1 parks 10,000-vector ingestion and its measured results.
- P08-B2 parks live Bedrock calls pending a reviewed live runner, approved profile,
  wall-clock bound and Phase 15 cost authorization.
- P08-B3 parks reconciliation of ambiguous or interrupted unrecorded vector writes.
- P08-B4 and P08-B5 preserve denied edits to append-only evidence.

P07-B7 was resolved by commit `9bbbb37` as recorded in the G1 and G4 review.
P07-B3 was resolved by the orchestrator's recovery of both verbatim kickoff copies:
[Phase 7 prompt](../phase-07/prompt.md) and [Phase 8 prompt](prompt.md).
The original denied write remains in the Phase 7 run log.
Account quotas and live service behavior remain unverified.

## Local verification

The [check evidence](check-evidence.md) records committed source at `1e6bf7d`:
525 passed and three ignored, with the profile unset, from a temporary archive.
The separate candidate worktree check reported 538 passed and seven ignored.
The latter includes the uncommitted G2 and G3 candidates and is not a committed check.
The [G3 candidate report](../inbox/20261122T112749Z-storage-engineer-P08-G3.md)
records its check; no live AWS execution was performed.
The [final local check](check-evidence.md#final-receipt-repair-check) reports 544
passed and three ignored, and one passed and four ignored in the dedicated suite.

## Phase 15 preparation

The [bounded Python storage readback](../../../tests/integration/storage-phase15.md)
describes the approved profile, fixtures and its guarded command.
The [vector experiment preparation](../../../experiments/phase15-vector-ingestion/README.md)
describes offline preflight and the future guarded execution entry point.
The reviewed Scala G2 runbook and dedicated configuration are committed.
No AWS calls or cost-bearing runs were authorized for this local work.
No live ingestion measurements were produced.
The human requests one itemized approval for any later useful paid proof of concept,
with Terraform-only provisioning and minimum suitable capacity.

## Cross-track decision

Before integration, compare Track 1 Phase 6 Spark outputs with Track 2 schema-v1 core
exports, including identifiers, Parquet mappings and fixtures.
The local consumer check awaits an actual Track 1 Phase 6 output fixture.
Resolve any contract mismatches between the owning agents before accepting the merge.

## Phase 11 review items

- Add non-ASCII coverage to the hand-checked Neptune CSV fixture.
- At revision `9bbbb37`, the Phase 7 report linked a P07-T6 report absent at that
  revision; preserve that historical finding even if the current link is restored.
