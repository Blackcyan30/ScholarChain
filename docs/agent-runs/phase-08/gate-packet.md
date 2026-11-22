# Phases 07 and 08 pending human review packet

This packet is pending human review, with G2 and G3 conditions unmet.
No final ratification is recorded here.

- [Phase 7 report](../phase-07/phase-report.md) records the local storage work.
- [Phase 8 report](phase-report.md) records the local embedding and retrieval work.
- [G1 and G4 review](review-g1-g4-report.md) approves the reviewed local scopes.
- [G2 initial review](review-g2-01-report.md) records two major findings.
- [G2 re-review](review-g2-02-report.md) closes cleanup and repeats task isolation.
- [G3 final re-review](review-g3-05-report.md) records the open receipt defect.

## Parked work and decisions

- P08-B6, build-engineer with test-engineer: the G2 candidate suite and runbook remain
  uncommitted because ordinary `sbt check` can select live cases via inherited JVM flags.
  Candidate paths are `tests/contracts/scholarchain/contracts/AwsStorageIntegrationSuite.scala`
  and `tests/integration/aws-storage-scala-phase15.md`.
  Create a separate live build task isolated from ordinary checks, even with inherited
  JVM flags, then run an offline regression and obtain a fresh independent review.
  The [re-review](review-g2-02-report.md) records the recurring finding.
- P08-B7, storage-engineer: a cancelled failure-receipt write can leave a reserved
  job without its receipt, as shown by the [final review](review-g3-05-report.md).
  Recover the exact failure receipt and verify replay before independent approval.
  The uncommitted candidate paths are `build.sbt`,
  `modules/storage/src/main/scala/scholarchain/storage/dynamodb/DynamoStore.scala`,
  `modules/storage/src/main/scala/scholarchain/storage/embeddings/EmbeddingBatch.scala`,
  `modules/storage/src/main/scala/scholarchain/storage/embeddings/BedrockTitanEmbedder.scala`,
  `tests/module-unit/storage/scholarchain/storage/dynamodb/DynamoStoreSuite.scala`,
  `tests/module-unit/storage/scholarchain/storage/embeddings/EmbeddingBatchSuite.scala`,
  and `tests/module-unit/storage/scholarchain/storage/embeddings/BedrockTitanEmbedderSuite.scala`.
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

## Phase 15 preparation

The [bounded Python storage readback](../../../tests/integration/storage-phase15.md)
describes the approved profile, fixtures and its guarded command.
The [vector experiment preparation](../../../experiments/phase15-vector-ingestion/README.md)
describes offline preflight and the future guarded execution entry point.
The Scala G2 command in its untracked runbook is a candidate pending P08-B6 isolation.
No AWS calls or cost-bearing runs were authorized for this local work.
No live ingestion measurements were produced.

## Cross-track decision

Before integration, compare Track 1 Phase 6 Spark outputs with Track 2 schema-v1 core
exports, including identifiers, Parquet mappings and fixtures.
Resolve any contract mismatches between the owning agents before accepting the merge.

## Phase 11 review items

- Add non-ASCII coverage to the hand-checked Neptune CSV fixture.
- At revision `9bbbb37`, the Phase 7 report linked a P07-T6 report absent at that
  revision; preserve that historical finding even if the current link is restored.
