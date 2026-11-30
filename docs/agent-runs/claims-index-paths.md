# Claims index, path list

Part of the [claims index](claims-index.md).
One entry per path that autograder V1 check E03 flagged: 195 entries, all in this file.
Source: `target/brief/autograder-v1/selfcheck-results.json` (git-ignored).
The list is generated from that file and from `git log`; no report text is changed.
Cause letters A to F are defined in the claims index.
A path longer than 90 characters is kept whole on its own line, never cut.
"Evidence" is the first file of that phase folder that names the path, or the phase
report set V1 read when no single file matches.

## Cause A. Path changed by other phases' commits (133)

- Phase 02: `docs/agents.md`
  Real path: `docs/agents.md`.
  Changed by phase 01, 03, 04, 05, 11 commits; first: ea40129 feat(agents): build the
    ScholarChain agent factory.
  Evidence: `docs/agent-runs/phase-02/step-10-dataset-engineer-report.md`.
- Phase 03: `modules/core/src/main/java/.gitkeep`
  Real path: `modules/core/src/main/java/.gitkeep`.
  Changed by phase 02 commits; first: e243a81 build(repo): add the ScholarChain build
    skeleton.
  Evidence: `docs/agent-runs/phase-03/step-04-domain-engineer-report-full.md`.
- Phase 03: `reports`
  Real path: `reports`.
  Changed by phase 02, 11, 13 commits; first: e243a81 build(repo): add the ScholarChain
    build skeleton.
  Evidence: `docs/agent-runs/phase-03/step-12-documentation-engineer-report.md`.
- Phase 04: `reports`
  Real path: `reports`.
  Changed by phase 02, 11, 13 commits; first: e243a81 build(repo): add the ScholarChain
    build skeleton.
  Evidence: `docs/agent-runs/phase-04/run-log-codex-j02-closeout.md`.
- Phase 05: `docs/agent-runs/phase-05/m5b-inventory.md`
  Real path: `docs/agent-runs/phase-05/m5b-inventory.md`.
  Changed by phase 04, 09 commits; first: 49ace46 docs(entity-resolution): checkpoint
    the adjudication batch.
  Evidence: the phase 05 report set V1 read.
- Phase 05: `docs/agent-runs/phase-05/review-04-report.md`
  Real path: `docs/agent-runs/phase-05/review-04-report.md`.
  Changed by phase 04, 09 commits; first: 5dac6a3 docs(entity-resolution): checkpoint
    the matching policy.
  Evidence:
    `docs/agent-runs/phase-05/20261122T145401Z-documentation-engineer-P05-M5A-addendum.md`.
- Phase 05: `docs/agent-runs/phase-05/review-05-report.md`
  Real path: `docs/agent-runs/phase-05/review-05-report.md`.
  Changed by phase 04, 09 commits; first: 49ace46 docs(entity-resolution): checkpoint
    the adjudication batch.
  Evidence:
    `docs/agent-runs/phase-05/20261122T151404Z-documentation-engineer-P05-M5B.md`.
- Phase 05: `docs/agent-runs/phase-05/review-06-report.md`
  Real path: `docs/agent-runs/phase-05/review-06-report.md`.
  Changed by phase 04, 09 commits; first: 49ace46 docs(entity-resolution): checkpoint
    the adjudication batch.
  Evidence: the phase 05 report set V1 read.
- Phase 05: `tests/adversarial/Phase5EntityResolutionSuite.scala`
  Real path: `tests/adversarial/Phase5EntityResolutionSuite.scala`.
  Changed by phase 04, 09 commits; first: bcaaf50 test(entity-resolution): challenge
    adjudication and match evidence.
  Evidence: `docs/agent-runs/phase-05/review-08-report.md`.
- Phase 07: `STATUS.md`
  Real path: `STATUS.md`.
  Changed by phase 02, 03, 04, 05, 09, 10, 11, 13, 14 commits; first: e243a81
    build(repo): add the ScholarChain build skeleton.
  Evidence:
    `docs/agent-runs/phase-07/20261122T083415Z-documentation-engineer-P07-T1-addendum.md`.
- Phase 07: `build.sbt`
  Real path: `build.sbt`.
  Changed by phase 02, 03, 04, 05, 09, 11 commits; first: e243a81 build(repo): add the
    ScholarChain build skeleton.
  Evidence: `docs/agent-runs/phase-07/run-log.md`.
- Phase 07: `docs/agent-runs/phase-07/phase-report.md`
  Real path: `docs/agent-runs/phase-07/phase-report.md`.
  Changed by phase 04 commits; first: 9bbbb37 feat(storage): commit the current vector
    files and phase 7 evidence.
  Evidence:
    `docs/agent-runs/phase-07/20261122T095258Z-documentation-engineer-P07-T8-draft.md`.
- Phase 07: `docs/agent-runs/phase-07/review-01-report.md`
  Real path: `docs/agent-runs/phase-07/review-01-report.md`.
  Changed by phase 04 commits; first: e4b6441 docs(track-2): record the pending phase 7
    and 8 gate.
  Evidence:
    `docs/agent-runs/phase-07/20261122T090647Z-documentation-engineer-P07-G1.md`.
- Phase 07: `docs/agent-runs/phase-07/review-04-report.md`
  Real path: `docs/agent-runs/phase-07/review-04-report.md`.
  Changed by phase 04 commits; first: e4b6441 docs(track-2): record the pending phase 7
    and 8 gate.
  Evidence:
    `docs/agent-runs/phase-07/20261122T090647Z-documentation-engineer-P07-G1.md`.
- Phase 07: `docs/agent-runs/phase-07/review-group-02-report.md`
  Real path: `docs/agent-runs/phase-07/review-group-02-report.md`.
  Changed by phase 04 commits; first: e4b6441 docs(track-2): record the pending phase 7
    and 8 gate.
  Evidence:
    `docs/agent-runs/phase-07/20261122T094108Z-documentation-engineer-P07-G2.md`.
- Phase 07: `docs/agent-runs/phase-07/run-log.md`
  Real path: `docs/agent-runs/phase-07/run-log.md`.
  Changed by phase 04 commits; first: 9bbbb37 feat(storage): commit the current vector
    files and phase 7 evidence.
  Evidence:
    `docs/agent-runs/phase-07/20261122T083609Z-documentation-engineer-P07-T1-addendum.md`.
- Phase 07: `modules/core/MODULE.md`
  Real path: `modules/core/MODULE.md`.
  Changed by phase 02, 03, 04, 09, 11 commits; first: e243a81 build(repo): add the
    ScholarChain build skeleton.
  Evidence:
    `docs/agent-runs/phase-07/20261122T085532Z-documentation-engineer-P07-T2-docs-addendum.md`.
- Phase 07: `modules/core/src/main/scala/scholarchain/core/ids/ExportHashFields.scala`
  Real path: `modules/core/src/main/scala/scholarchain/core/ids/ExportHashFields.scala`.
  Changed by phase 04 commits; first: 5e2af0d feat(core): add phase 6 export contracts.
  Evidence: `docs/agent-runs/phase-07/run-log.md`.
- Phase 07: `modules/core/src/main/scala/scholarchain/core/model/Exports.scala`
  Real path: `modules/core/src/main/scala/scholarchain/core/model/Exports.scala`.
  Changed by phase 04 commits; first: 5e2af0d feat(core): add phase 6 export contracts.
  Evidence:
    `docs/agent-runs/phase-07/20261122T090307Z-domain-engineer-P07-T2-addendum.md`.
- Phase 07: `modules/core/src/main/scala/scholarchain/core/validation/ExportValidators.scala`
  Real path:
    `modules/core/src/main/scala/scholarchain/core/validation/ExportValidators.scala`.
  Changed by phase 04 commits; first: 5e2af0d feat(core): add phase 6 export contracts.
  Evidence:
    `docs/agent-runs/phase-07/20261122T090307Z-domain-engineer-P07-T2-addendum.md`.
- Phase 07: `modules/storage/MODULE.md`
  Real path: `modules/storage/MODULE.md`.
  Changed by phase 02, 04, 05, 09, 11 commits; first: e243a81 build(repo): add the
    ScholarChain build skeleton.
  Evidence:
    `docs/agent-runs/phase-07/20261122T091327Z-storage-engineer-P07-T4-addendum.md`.
- Phase 07: `modules/storage/src/main/scala/scholarchain/storage/dynamodb/AwsDynamoPort.scala`
  Real path:
    `modules/storage/src/main/scala/scholarchain/storage/dynamodb/AwsDynamoPort.scala`.
  Changed by phase 04 commits; first: c67fc85 feat(storage): add DynamoDB conditional
    writes.
  Evidence:
    `docs/agent-runs/phase-07/20261122T091330Z-storage-engineer-P07-T5-addendum.md`.
- Phase 07: `modules/storage/src/main/scala/scholarchain/storage/dynamodb/DynamoStore.scala`
  Real path:
    `modules/storage/src/main/scala/scholarchain/storage/dynamodb/DynamoStore.scala`.
  Changed by phase 04 commits; first: c67fc85 feat(storage): add DynamoDB conditional
    writes.
  Evidence:
    `docs/agent-runs/phase-07/20261122T091330Z-storage-engineer-P07-T5-addendum.md`.
- Phase 07: `modules/storage/src/main/scala/scholarchain/storage/neptune/Neptune.scala`
  Real path:
    `modules/storage/src/main/scala/scholarchain/storage/neptune/Neptune.scala`.
  Changed by phase 04, 11, 13 commits; first: 3e165cc feat(storage): add local S3 and
    Neptune adapters.
  Evidence:
    `docs/agent-runs/phase-07/20261122T091327Z-storage-engineer-P07-T4-addendum.md`.
- Phase 07: `modules/storage/src/main/scala/scholarchain/storage/s3/Objects.scala`
  Real path: `modules/storage/src/main/scala/scholarchain/storage/s3/Objects.scala`.
  Changed by phase 04, 11 commits; first: 3e165cc feat(storage): add local S3 and
    Neptune adapters.
  Evidence:
    `docs/agent-runs/phase-07/20261122T091327Z-storage-engineer-P07-T4-addendum.md`.
- Phase 07: `modules/storage/src/main/scala/scholarchain/storage/vectors/AwsVectorPort.scala`
  Real path:
    `modules/storage/src/main/scala/scholarchain/storage/vectors/AwsVectorPort.scala`.
  Changed by phase 04 commits; first: 9bbbb37 feat(storage): commit the current vector
    files and phase 7 evidence.
  Evidence:
    `docs/agent-runs/phase-07/20261122T091323Z-storage-engineer-P07-T6-addendum.md`.
- Phase 07: `modules/storage/src/main/scala/scholarchain/storage/vectors/VectorMetadata.scala`
  Real path:
    `modules/storage/src/main/scala/scholarchain/storage/vectors/VectorMetadata.scala`.
  Changed by phase 04, 11 commits; first: 9bbbb37 feat(storage): commit the current
    vector files and phase 7 evidence.
  Evidence:
    `docs/agent-runs/phase-07/20261122T093322Z-storage-engineer-P07-T6-addendum.md`.
- Phase 07: `modules/storage/src/main/scala/scholarchain/storage/vectors/VectorStore.scala`
  Real path:
    `modules/storage/src/main/scala/scholarchain/storage/vectors/VectorStore.scala`.
  Changed by phase 04, 11 commits; first: 9bbbb37 feat(storage): commit the current
    vector files and phase 7 evidence.
  Evidence:
    `docs/agent-runs/phase-07/20261122T091323Z-storage-engineer-P07-T6-addendum.md`.
- Phase 07: `project/Versions.scala`
  Real path: `project/Versions.scala`.
  Changed by phase 02, 03, 04, 11 commits; first: e243a81 build(repo): add the
    ScholarChain build skeleton.
  Evidence: `docs/agent-runs/phase-07/run-log.md`.
- Phase 07: `reports`
  Real path: `reports`.
  Changed by phase 02, 11, 13 commits; first: e243a81 build(repo): add the ScholarChain
    build skeleton.
  Evidence:
    `docs/agent-runs/phase-07/20261122T091327Z-storage-engineer-P07-T4-addendum.md`.
- Phase 07: `tests`
  Real path: `tests`.
  Changed by phase 02, 03, 04, 05, 06, 09, 11, 13 commits; first: e243a81 build(repo):
    add the ScholarChain build skeleton.
  Evidence:
    `docs/agent-runs/phase-07/20261122T091327Z-storage-engineer-P07-T4-addendum.md`.
- Phase 07: `tests/contracts/scholarchain/contracts/ExportV1ContractSuite.scala`
  Real path: `tests/contracts/scholarchain/contracts/ExportV1ContractSuite.scala`.
  Changed by phase 04 commits; first: 9e3711e test(core): check the shared export
    contracts.
  Evidence: `docs/agent-runs/phase-07/run-log.md`.
- Phase 07: `tests/contracts/scholarchain/contracts/GraphStorageContractSuite.scala`
  Real path: `tests/contracts/scholarchain/contracts/GraphStorageContractSuite.scala`.
  Changed by phase 04 commits; first: 9bbbb37 feat(storage): commit the current vector
    files and phase 7 evidence.
  Evidence: `docs/agent-runs/phase-07/20261122T094804Z-test-engineer-P07-T7.md`.
- Phase 07: `tests/contracts/scholarchain/contracts/StorageReplayContractSuite.scala`
  Real path: `tests/contracts/scholarchain/contracts/StorageReplayContractSuite.scala`.
  Changed by phase 04 commits; first: 9bbbb37 feat(storage): commit the current vector
    files and phase 7 evidence.
  Evidence: `docs/agent-runs/phase-07/20261122T094804Z-test-engineer-P07-T7.md`.
- Phase 07: `tests/contracts/scholarchain/contracts/VectorStorageContractSuite.scala`
  Real path: `tests/contracts/scholarchain/contracts/VectorStorageContractSuite.scala`.
  Changed by phase 04, 11 commits; first: 9bbbb37 feat(storage): commit the current
    vector files and phase 7 evidence.
  Evidence: `docs/agent-runs/phase-07/20261122T094804Z-test-engineer-P07-T7.md`.
- Phase 07: `tests/integration/storage-phase15.md`
  Real path: `tests/integration/storage-phase15.md`.
  Changed by phase 04 commits; first: 9bbbb37 feat(storage): commit the current vector
    files and phase 7 evidence.
  Evidence: `docs/agent-runs/phase-07/phase-report.md`.
- Phase 07: `tests/integration/storage_phase15.py`
  Real path: `tests/integration/storage_phase15.py`.
  Changed by phase 04 commits; first: 9bbbb37 feat(storage): commit the current vector
    files and phase 7 evidence.
  Evidence: `docs/agent-runs/phase-07/phase-report.md`.
- Phase 07: `tests/module-unit/core/resources/export-v1/CommunityMembership.v1.json`
  Real path: `tests/module-unit/core/resources/export-v1/CommunityMembership.v1.json`.
  Changed by phase 04 commits; first: 5e2af0d feat(core): add phase 6 export contracts.
  Evidence: `docs/agent-runs/phase-07/20261122T084139Z-domain-engineer-P07-T2.md`.
- Phase 07: `tests/module-unit/core/resources/export-v1/CommunitySize.v1.json`
  Real path: `tests/module-unit/core/resources/export-v1/CommunitySize.v1.json`.
  Changed by phase 04 commits; first: 5e2af0d feat(core): add phase 6 export contracts.
  Evidence: `docs/agent-runs/phase-07/20261122T084139Z-domain-engineer-P07-T2.md`.
- Phase 07: `tests/module-unit/core/resources/export-v1/CrossCommunityEdge.v1.json`
  Real path: `tests/module-unit/core/resources/export-v1/CrossCommunityEdge.v1.json`.
  Changed by phase 04 commits; first: 5e2af0d feat(core): add phase 6 export contracts.
  Evidence: `docs/agent-runs/phase-07/20261122T084139Z-domain-engineer-P07-T2.md`.
- Phase 07: `tests/module-unit/core/resources/export-v1/LoadManifest.v1.json`
  Real path: `tests/module-unit/core/resources/export-v1/LoadManifest.v1.json`.
  Changed by phase 04 commits; first: 5e2af0d feat(core): add phase 6 export contracts.
  Evidence: `docs/agent-runs/phase-07/20261122T084139Z-domain-engineer-P07-T2.md`.
- Phase 07: `tests/module-unit/core/resources/export-v1/PathEvidence.v1.json`
  Real path: `tests/module-unit/core/resources/export-v1/PathEvidence.v1.json`.
  Changed by phase 04 commits; first: 5e2af0d feat(core): add phase 6 export contracts.
  Evidence:
    `docs/agent-runs/phase-07/20261122T084700Z-domain-engineer-P07-T2-addendum.md`.
- Phase 07: `tests/module-unit/core/resources/export-v1/SemanticDocument.v1.json`
  Real path: `tests/module-unit/core/resources/export-v1/SemanticDocument.v1.json`.
  Changed by phase 04 commits; first: 5e2af0d feat(core): add phase 6 export contracts.
  Evidence: `docs/agent-runs/phase-07/20261122T084139Z-domain-engineer-P07-T2.md`.
- Phase 07: `tests/module-unit/core/scholarchain/core/wire/ExportContractSuite.scala`
  Real path: `tests/module-unit/core/scholarchain/core/wire/ExportContractSuite.scala`.
  Changed by phase 04 commits; first: 5e2af0d feat(core): add phase 6 export contracts.
  Evidence:
    `docs/agent-runs/phase-07/20261122T090307Z-domain-engineer-P07-T2-addendum.md`.
- Phase 07: `tests/module-unit/storage/scholarchain/storage/dynamodb/DynamoStoreSuite.scala`
  Real path:
    `tests/module-unit/storage/scholarchain/storage/dynamodb/DynamoStoreSuite.scala`.
  Changed by phase 04 commits; first: c67fc85 feat(storage): add DynamoDB conditional
    writes.
  Evidence:
    `docs/agent-runs/phase-07/20261122T091330Z-storage-engineer-P07-T5-addendum.md`.
- Phase 07: `tests/module-unit/storage/scholarchain/storage/neptune/NeptuneSuite.scala`
  Real path:
    `tests/module-unit/storage/scholarchain/storage/neptune/NeptuneSuite.scala`.
  Changed by phase 04, 11 commits; first: 3e165cc feat(storage): add local S3 and
    Neptune adapters.
  Evidence:
    `docs/agent-runs/phase-07/20261122T091327Z-storage-engineer-P07-T4-addendum.md`.
- Phase 07: `tests/module-unit/storage/scholarchain/storage/s3/ObjectsSuite.scala`
  Real path: `tests/module-unit/storage/scholarchain/storage/s3/ObjectsSuite.scala`.
  Changed by phase 04 commits; first: 3e165cc feat(storage): add local S3 and Neptune
    adapters.
  Evidence:
    `docs/agent-runs/phase-07/20261122T091327Z-storage-engineer-P07-T4-addendum.md`.
- Phase 07: `tests/module-unit/storage/scholarchain/storage/vectors/VectorStoreSuite.scala`
  Real path:
    `tests/module-unit/storage/scholarchain/storage/vectors/VectorStoreSuite.scala`.
  Changed by phase 04, 11 commits; first: 9bbbb37 feat(storage): commit the current
    vector files and phase 7 evidence.
  Evidence:
    `docs/agent-runs/phase-07/20261122T091323Z-storage-engineer-P07-T6-addendum.md`.
- Phase 08: `STATUS.md`
  Real path: `STATUS.md`.
  Changed by phase 02, 03, 04, 05, 09, 10, 11, 13, 14 commits; first: e243a81
    build(repo): add the ScholarChain build skeleton.
  Evidence: `docs/agent-runs/phase-08/prompt.md`.
- Phase 08: `docs/agent-runs/phase-07/phase-report.md`
  Real path: `docs/agent-runs/phase-07/phase-report.md`.
  Changed by phase 04 commits; first: 9bbbb37 feat(storage): commit the current vector
    files and phase 7 evidence.
  Evidence: `docs/agent-runs/phase-08/run-log.md`.
- Phase 08: `docs/agent-runs/phase-07/run-log.md`
  Real path: `docs/agent-runs/phase-07/run-log.md`.
  Changed by phase 04 commits; first: 9bbbb37 feat(storage): commit the current vector
    files and phase 7 evidence.
  Evidence:
    `docs/agent-runs/phase-08/20261122T101848Z-documentation-engineer-P08-api-addendum.md`.
- Phase 08: `docs/agent-runs/phase-08`
  Real path: `docs/agent-runs/phase-08`.
  Changed by phase 04, 05, 09, 11 commits; first: e8390cd docs(track-2): record the
    phase 8 kickoff.
  Evidence:
    `docs/agent-runs/phase-08/20261122T104717Z-documentation-engineer-P08-T5-draft.md`.
- Phase 08: `docs/agent-runs/phase-08/gate-packet.md`
  Real path: `docs/agent-runs/phase-08/gate-packet.md`.
  Changed by phase 04 commits; first: e4b6441 docs(track-2): record the pending phase 7
    and 8 gate.
  Evidence:
    `docs/agent-runs/phase-08/20261122T104717Z-documentation-engineer-P08-T5-draft.md`.
- Phase 08: `docs/agent-runs/phase-08/phase-report.md`
  Real path: `docs/agent-runs/phase-08/phase-report.md`.
  Changed by phase 04 commits; first: e4b6441 docs(track-2): record the pending phase 7
    and 8 gate.
  Evidence:
    `docs/agent-runs/phase-08/20261122T104717Z-documentation-engineer-P08-T5-draft.md`.
- Phase 08: `docs/agent-runs/phase-08/run-log.md`
  Real path: `docs/agent-runs/phase-08/run-log.md`.
  Changed by phase 04 commits; first: e8390cd docs(track-2): record the phase 8 kickoff.
  Evidence:
    `docs/agent-runs/phase-08/20261122T095535Z-documentation-engineer-P08-T1.md`.
- Phase 08: `experiments/phase15-vector-ingestion/README.md`
  Real path: `experiments/phase15-vector-ingestion/README.md`.
  Changed by phase 04 commits; first: d3c3dc3 docs(experiments): prepare the bounded
    vector ingestion manifest.
  Evidence: `docs/agent-runs/phase-08/20261122T095656Z-experiment-engineer-P08-B1.md`.
- Phase 08: `experiments/phase15-vector-ingestion/manifest.template.json`
  Real path: `experiments/phase15-vector-ingestion/manifest.template.json`.
  Changed by phase 04 commits; first: d3c3dc3 docs(experiments): prepare the bounded
    vector ingestion manifest.
  Evidence:
    `docs/agent-runs/phase-08/20261122T100311Z-infra-engineer-P08-B1-command.md`.
- Phase 08: `modules/rag/MODULE.md`
  Real path: `modules/rag/MODULE.md`.
  Changed by phase 02, 04, 05, 09, 11 commits; first: e243a81 build(repo): add the
    ScholarChain build skeleton.
  Evidence: `docs/agent-runs/phase-08/phase-report.md`.
- Phase 08: `modules/rag/src/main/scala/scholarchain/rag/semantic/RenderedSemantic.scala`
  Real path:
    `modules/rag/src/main/scala/scholarchain/rag/semantic/RenderedSemantic.scala`.
  Changed by phase 04 commits; first: 6e23edc feat(rag): add verified semantic context
    retrieval.
  Evidence: `docs/agent-runs/phase-08/20261122T102412Z-rag-engineer-P08-T2-addendum.md`.
- Phase 08: `modules/rag/src/main/scala/scholarchain/rag/semantic/SemanticRetrieval.scala`
  Real path:
    `modules/rag/src/main/scala/scholarchain/rag/semantic/SemanticRetrieval.scala`.
  Changed by phase 04, 05, 09, 11 commits; first: 6e23edc feat(rag): add verified
    semantic context retrieval.
  Evidence: `docs/agent-runs/phase-08/20261122T102412Z-rag-engineer-P08-T2-addendum.md`.
- Phase 08: `modules/rag/src/main/scala/scholarchain/rag/semantic/SemanticTemplates.scala`
  Real path:
    `modules/rag/src/main/scala/scholarchain/rag/semantic/SemanticTemplates.scala`.
  Changed by phase 04 commits; first: 6e23edc feat(rag): add verified semantic context
    retrieval.
  Evidence: `docs/agent-runs/phase-08/20261122T100340Z-rag-engineer-P08-T2.md`.
- Phase 08: `modules/storage/MODULE.md`
  Real path: `modules/storage/MODULE.md`.
  Changed by phase 02, 04, 05, 09, 11 commits; first: e243a81 build(repo): add the
    ScholarChain build skeleton.
  Evidence:
    `docs/agent-runs/phase-08/20261122T105210Z-documentation-engineer-P08-T5-addendum.md`.
- Phase 08: `modules/storage/src/main/scala/scholarchain/storage/dynamodb/DynamoStore.scala`
  Real path:
    `modules/storage/src/main/scala/scholarchain/storage/dynamodb/DynamoStore.scala`.
  Changed by phase 04 commits; first: c67fc85 feat(storage): add DynamoDB conditional
    writes.
  Evidence:
    `docs/agent-runs/phase-08/20261122T103027Z-storage-engineer-P08-T3-addendum.md`.
- Phase 08: `modules/storage/src/main/scala/scholarchain/storage/embeddings/EmbeddingBatch.scala`
  Real path:
    `modules/storage/src/main/scala/scholarchain/storage/embeddings/EmbeddingBatch.scala`.
  Changed by phase 04, 11 commits; first: 19110e8 feat(storage): add bounded embedding
    ingestion.
  Evidence: `docs/agent-runs/phase-08/review-g3-reopened-02-report.md`.
- Phase 08: `modules/storage/src/main/scala/scholarchain/storage/embeddings/S3BoundedTextReader.scala`
  Real path:
    `modules/storage/src/main/scala/scholarchain/storage/embeddings/S3BoundedTextReader.scala`.
  Changed by phase 04, 11 commits; first: 19110e8 feat(storage): add bounded embedding
    ingestion.
  Evidence: `docs/agent-runs/phase-08/20261122T100327Z-storage-engineer-P08-T3.md`.
- Phase 08: `modules/storage/src/main/scala/scholarchain/storage/vectors/AwsVectorPort.scala`
  Real path:
    `modules/storage/src/main/scala/scholarchain/storage/vectors/AwsVectorPort.scala`.
  Changed by phase 04 commits; first: 9bbbb37 feat(storage): commit the current vector
    files and phase 7 evidence.
  Evidence:
    `docs/agent-runs/phase-08/20261122T103027Z-storage-engineer-P08-T3-addendum.md`.
- Phase 08: `modules/storage/src/main/scala/scholarchain/storage/vectors/VectorMetadata.scala`
  Real path:
    `modules/storage/src/main/scala/scholarchain/storage/vectors/VectorMetadata.scala`.
  Changed by phase 04, 11 commits; first: 9bbbb37 feat(storage): commit the current
    vector files and phase 7 evidence.
  Evidence:
    `docs/agent-runs/phase-08/20261122T102252Z-storage-engineer-P08-T3-addendum.md`.
- Phase 08: `modules/storage/src/main/scala/scholarchain/storage/vectors/VectorProvenance.scala`
  Real path:
    `modules/storage/src/main/scala/scholarchain/storage/vectors/VectorProvenance.scala`.
  Changed by phase 04 commits; first: 9bbbb37 feat(storage): commit the current vector
    files and phase 7 evidence.
  Evidence:
    `docs/agent-runs/phase-08/20261122T101624Z-storage-engineer-P08-T3-addendum.md`.
- Phase 08: `modules/storage/src/main/scala/scholarchain/storage/vectors/VectorStore.scala`
  Real path:
    `modules/storage/src/main/scala/scholarchain/storage/vectors/VectorStore.scala`.
  Changed by phase 04, 11 commits; first: 9bbbb37 feat(storage): commit the current
    vector files and phase 7 evidence.
  Evidence:
    `docs/agent-runs/phase-08/20261122T103418Z-storage-engineer-P08-T3-addendum.md`.
- Phase 08: `prompts/schemas/semantic-context-v1.json`
  Real path: `prompts/schemas/semantic-context-v1.json`.
  Changed by phase 04, 11 commits; first: 6e23edc feat(rag): add verified semantic
    context retrieval.
  Evidence: `docs/agent-runs/phase-08/20261122T101610Z-rag-engineer-P08-T2-addendum.md`.
- Phase 08: `reports`
  Real path: `reports`.
  Changed by phase 02, 11, 13 commits; first: e243a81 build(repo): add the ScholarChain
    build skeleton.
  Evidence:
    `docs/agent-runs/phase-08/20261122T100311Z-infra-engineer-P08-B1-command.md`.
- Phase 08: `scripts/run-experiment.sh`
  Real path: `scripts/run-experiment.sh`.
  Changed by phase 04, 11, 13 commits; first: 625a400 test(experiments): validate vector
    ingestion manifests offline.
  Evidence:
    `docs/agent-runs/phase-08/20261122T100311Z-infra-engineer-P08-B1-command.md`.
- Phase 08: `scripts/tests/test_run_experiment.py`
  Real path: `scripts/tests/test_run_experiment.py`.
  Changed by phase 04 commits; first: 625a400 test(experiments): validate vector
    ingestion manifests offline.
  Evidence:
    `docs/agent-runs/phase-08/20261122T100311Z-infra-engineer-P08-B1-command.md`.
- Phase 08: `tests/contracts/scholarchain/contracts/EmbeddingRetrievalContractSuite.scala`
  Real path:
    `tests/contracts/scholarchain/contracts/EmbeddingRetrievalContractSuite.scala`.
  Changed by phase 04, 11 commits; first: 5bfb23f test(rag): check embedding ingestion
    and retrieval together.
  Evidence: `docs/agent-runs/phase-08/20261122T104300Z-test-engineer-P08-T4.md`.
- Phase 08: `tests/integration/vector-ingestion-phase15.md`
  Real path: `tests/integration/vector-ingestion-phase15.md`.
  Changed by phase 04 commits; first: 5bfb23f test(rag): check embedding ingestion and
    retrieval together.
  Evidence: `docs/agent-runs/phase-08/20261122T104300Z-test-engineer-P08-T4.md`.
- Phase 08: `tests/module-unit/rag/scholarchain/rag/semantic/SemanticSuite.scala`
  Real path: `tests/module-unit/rag/scholarchain/rag/semantic/SemanticSuite.scala`.
  Changed by phase 04, 11 commits; first: 6e23edc feat(rag): add verified semantic
    context retrieval.
  Evidence: `docs/agent-runs/phase-08/20261122T102412Z-rag-engineer-P08-T2-addendum.md`.
- Phase 08: `tests/module-unit/storage/scholarchain/storage/embeddings/EmbeddingBatchSuite.scala`
  Real path:
    `tests/module-unit/storage/scholarchain/storage/embeddings/EmbeddingBatchSuite.scala`.
  Changed by phase 04, 11 commits; first: 19110e8 feat(storage): add bounded embedding
    ingestion.
  Evidence:
    `docs/agent-runs/phase-08/20261122T103418Z-storage-engineer-P08-T3-addendum.md`.
- Phase 08: `tests/module-unit/storage/scholarchain/storage/embeddings/S3BoundedTextReaderSuite.scala`
  Real path:
    `tests/module-unit/storage/scholarchain/storage/embeddings/S3BoundedTextReaderSuite.scala`.
  Changed by phase 04, 11 commits; first: 19110e8 feat(storage): add bounded embedding
    ingestion.
  Evidence:
    `docs/agent-runs/phase-08/20261122T101624Z-storage-engineer-P08-T3-addendum.md`.
- Phase 08: `tests/module-unit/storage/scholarchain/storage/vectors/VectorStoreSuite.scala`
  Real path:
    `tests/module-unit/storage/scholarchain/storage/vectors/VectorStoreSuite.scala`.
  Changed by phase 04, 11 commits; first: 9bbbb37 feat(storage): commit the current
    vector files and phase 7 evidence.
  Evidence:
    `docs/agent-runs/phase-08/20261122T102252Z-storage-engineer-P08-T3-addendum.md`.
- Phase 13: `.claude/hooks/guard-dangerous.sh`
  Real path: `.claude/hooks/guard-dangerous.sh`.
  Changed by phase 01, 04, 05, 11 commits; first: ea40129 feat(agents): build the
    ScholarChain agent factory.
  Evidence:
    `docs/agent-runs/phase-13/20261129T091556Z-factory-engineer-C14-FACTORY-HOOKS.md`.
- Phase 13: `.claude/settings.json`
  Real path: `.claude/settings.json`.
  Changed by phase 01, 03, 04 commits; first: ea40129 feat(agents): build the
    ScholarChain agent factory.
  Evidence: `docs/agent-runs/phase-13/deferred.md`.
- Phase 13: `docs/agents.md`
  Real path: `docs/agents.md`.
  Changed by phase 01, 03, 04, 05, 11 commits; first: ea40129 feat(agents): build the
    ScholarChain agent factory.
  Evidence: `docs/agent-runs/phase-13/gate-packet-c14.md`.
- Phase 14: `infra/terraform/environments/course`
  Real path: `infra/terraform/environments/course`.
  Changed by phase 05, 09, 11, 12, 13 commits; first: 9834ee1 feat(infra): add the
    course Terraform foundation.
  Evidence:
    `docs/agent-runs/phase-14/20261129T210945Z-infra-engineer-P14-SWEEP-INFRA-addendum.md`.
- Phase 14: `infra/terraform/environments/course/course.tfvars.example`
  Real path: `infra/terraform/environments/course/course.tfvars.example`.
  Changed by phase 05, 09, 11, 13 commits; first: 9834ee1 feat(infra): add the course
    Terraform foundation.
  Evidence: the phase 14 report set V1 read.
- Phase 14: `infra/terraform/environments/course/tests/runtime_answer_provider.tftest.hcl`
  Real path:
    `infra/terraform/environments/course/tests/runtime_answer_provider.tftest.hcl`.
  Changed by phase 11, 13 commits; first: b95c45f feat(infra): add bounded ECS
    autoscaling and the Luna answer settings.
  Evidence: the phase 14 report set V1 read.
- Phase 14: `infra/terraform/environments/course/workflow.tf`
  Real path: `infra/terraform/environments/course/workflow.tf`.
  Changed by phase 05, 09, 11, 12, 13 commits; first: 9e144fb feat(infra): define
    bounded EMR and ECS execution.
  Evidence:
    `docs/agent-runs/phase-14/20261129T210500Z-infra-engineer-P14-SWEEP-INFRA.md`.
- Phase 14: `modules/rag/src/main/scala/scholarchain/rag/runtime/MantleAnswerModel.scala`
  Real path:
    `modules/rag/src/main/scala/scholarchain/rag/runtime/MantleAnswerModel.scala`.
  Changed by phase 11, 13 commits; first: 49e6caf feat(services): add a GPT-5.6 Luna
    answer fallback behind a provider switch.
  Evidence:
    `docs/agent-runs/phase-14/20261129T112812Z-rag-engineer-P14-FALLBACK-RAG-R1.md`.
- Phase 14: `modules/services`
  Real path: `modules/services`.
  Changed by phase 02, 05, 09, 10, 11, 13 commits; first: e243a81 build(repo): add the
    ScholarChain build skeleton.
  Evidence: `docs/agent-runs/phase-14/deferred.md`.
- Phase 14: `modules/services/src/main/scala/scholarchain/services`
  Real path: `modules/services/src/main/scala/scholarchain/services`.
  Changed by phase 05, 09, 11, 13 commits; first: 5933f83 feat(services): add the HTTP
    transport foundation.
  Evidence:
    `docs/agent-runs/phase-14/20261129T051000Z-service-engineer-P14-FALLBACK-SVC.md`.
- Phase 14: `modules/services/src/main/scala/scholarchain/services/http/MetricSink.scala`
  Real path:
    `modules/services/src/main/scala/scholarchain/services/http/MetricSink.scala`.
  Changed by phase 11, 13 commits; first: 49e6caf feat(services): add a GPT-5.6 Luna
    answer fallback behind a provider switch.
  Evidence:
    `docs/agent-runs/phase-14/20261129T051000Z-service-engineer-P14-FALLBACK-SVC.md`.
- Phase 14: `modules/services/src/main/scala/scholarchain/services/query/QueryService.scala`
  Real path:
    `modules/services/src/main/scala/scholarchain/services/query/QueryService.scala`.
  Changed by phase 05, 09, 11, 13 commits; first: c7a5097 feat(services): add durable
    query jobs.
  Evidence: `docs/agent-runs/phase-14/digest-P14-SWEEP-SVC-orchestrator-copy.md`.
- Phase 14: `modules/services/src/main/scala/scholarchain/services/runtime/AnswerModels.scala`
  Real path:
    `modules/services/src/main/scala/scholarchain/services/runtime/AnswerModels.scala`.
  Changed by phase 11, 13 commits; first: 49e6caf feat(services): add a GPT-5.6 Luna
    answer fallback behind a provider switch.
  Evidence:
    `docs/agent-runs/phase-14/20261129T051000Z-service-engineer-P14-FALLBACK-SVC.md`.
- Phase 14: `modules/services/src/main/scala/scholarchain/services/runtime/MeteredVectorPort.scala`
  Real path:
    `modules/services/src/main/scala/scholarchain/services/runtime/MeteredVectorPort.scala`.
  Changed by phase 11, 13 commits; first: 49e6caf feat(services): add a GPT-5.6 Luna
    answer fallback behind a provider switch.
  Evidence:
    `docs/agent-runs/phase-14/20261129T051000Z-service-engineer-P14-FALLBACK-SVC.md`.
- Phase 14: `scripts/lib/course_cleanup.py`
  Real path: `scripts/lib/course_cleanup.py`.
  Changed by phase 11, 13 commits; first: 1f873c0 chore(track-1): checkpoint unreviewed
    drafts for harness switch.
  Evidence:
    `docs/agent-runs/phase-14/20261129T210500Z-infra-engineer-P14-SWEEP-INFRA.md`.
- Phase 14: `scripts/lib/phase12_ops.py`
  Real path: `scripts/lib/phase12_ops.py`.
  Changed by phase 05, 09, 11, 13 commits; first: 7ffcf02 feat(ops): add reviewed
    release and bounded-run scripts.
  Evidence: `docs/agent-runs/phase-14/20261129T191050Z-infra-engineer-P14-T2.md`.
- Phase 14: `scripts/lib/window_teardown.py`
  Real path: `scripts/lib/window_teardown.py`.
  Changed by phase 11, 13 commits; first: 1f873c0 chore(track-1): checkpoint unreviewed
    drafts for harness switch.
  Evidence:
    `docs/agent-runs/phase-14/20261129T210500Z-infra-engineer-P14-SWEEP-INFRA.md`.
- Phase 14: `scripts/smoke-test.sh`
  Real path: `scripts/smoke-test.sh`.
  Changed by phase 05, 09, 11 commits; first: 7ffcf02 feat(ops): add reviewed release
    and bounded-run scripts.
  Evidence:
    `docs/agent-runs/phase-14/20261129T200347Z-infra-engineer-P14-T3-runbook.md`.
- Phase 14: `scripts/tests`
  Real path: `scripts/tests`.
  Changed by phase 04, 05, 09, 11, 12, 13 commits; first: 625a400 test(experiments):
    validate vector ingestion manifests offline.
  Evidence:
    `docs/agent-runs/phase-14/20261129T210945Z-infra-engineer-P14-SWEEP-INFRA-addendum.md`.
- Phase 14: `scripts/tests/test_bounded_workflow_render.py`
  Real path: `scripts/tests/test_bounded_workflow_render.py`.
  Changed by phase 11, 12, 13 commits; first: 3d0b40b feat(ops): run the bounded Hadoop
    graph pipeline on EMR.
  Evidence:
    `docs/agent-runs/phase-14/20261129T210500Z-infra-engineer-P14-SWEEP-INFRA.md`.
- Phase 14: `scripts/tests/test_course_cleanup.py`
  Real path: `scripts/tests/test_course_cleanup.py`.
  Changed by phase 11, 13 commits; first: 1f873c0 chore(track-1): checkpoint unreviewed
    drafts for harness switch.
  Evidence: `docs/agent-runs/phase-14/20261129T202719Z-infra-engineer-P14-T4.md`.
- Phase 14: `scripts/tests/test_window_teardown.py`
  Real path: `scripts/tests/test_window_teardown.py`.
  Changed by phase 11, 13 commits; first: 1f873c0 chore(track-1): checkpoint unreviewed
    drafts for harness switch.
  Evidence:
    `docs/agent-runs/phase-14/20261129T210500Z-infra-engineer-P14-SWEEP-INFRA.md`.
- Phase 14: `tests`
  Real path: `tests`.
  Changed by phase 02, 03, 04, 05, 06, 09, 11, 13 commits; first: e243a81 build(repo):
    add the ScholarChain build skeleton.
  Evidence:
    `docs/agent-runs/phase-14/20261129T210945Z-infra-engineer-P14-SWEEP-INFRA-addendum.md`.
- Phase 14: `tests/module-unit/rag/scholarchain/rag/runtime/GroundedAnswerSuite.scala`
  Real path: `tests/module-unit/rag/scholarchain/rag/runtime/GroundedAnswerSuite.scala`.
  Changed by phase 05, 09, 11, 13 commits; first: ddc269f feat(rag): verify and audit
    evidence-backed answers.
  Evidence:
    `docs/agent-runs/phase-14/20261129T104500Z-rag-engineer-P14-FALLBACK-RAG.md`.
- Phase 14: `tests/module-unit/rag/scholarchain/rag/runtime/MantleAnswerModelSuite.scala`
  Real path:
    `tests/module-unit/rag/scholarchain/rag/runtime/MantleAnswerModelSuite.scala`.
  Changed by phase 11, 13 commits; first: 49e6caf feat(services): add a GPT-5.6 Luna
    answer fallback behind a provider switch.
  Evidence:
    `docs/agent-runs/phase-14/20261129T112812Z-rag-engineer-P14-FALLBACK-RAG-R1.md`.
- Phase 14: `tests/module-unit/services`
  Real path: `tests/module-unit/services`.
  Changed by phase 02, 05, 09, 11, 13 commits; first: e243a81 build(repo): add the
    ScholarChain build skeleton.
  Evidence:
    `docs/agent-runs/phase-14/20261129T051000Z-service-engineer-P14-FALLBACK-SVC.md`.
- Phase 14: `tests/module-unit/services/scholarchain/services/http/ApiMetricsSuite.scala`
  Real path:
    `tests/module-unit/services/scholarchain/services/http/ApiMetricsSuite.scala`.
  Changed by phase 11, 13 commits; first: 49e6caf feat(services): add a GPT-5.6 Luna
    answer fallback behind a provider switch.
  Evidence:
    `docs/agent-runs/phase-14/20261129T051000Z-service-engineer-P14-FALLBACK-SVC.md`.
- Phase 14: `tests/module-unit/services/scholarchain/services/runtime/AnswerProviderSuite.scala`
  Real path:
    `tests/module-unit/services/scholarchain/services/runtime/AnswerProviderSuite.scala`.
  Changed by phase 11, 13 commits; first: 49e6caf feat(services): add a GPT-5.6 Luna
    answer fallback behind a provider switch.
  Evidence:
    `docs/agent-runs/phase-14/20261129T051000Z-service-engineer-P14-FALLBACK-SVC.md`.
- Phase 14: `tests/module-unit/services/scholarchain/services/runtime/VectorMetricsSuite.scala`
  Real path:
    `tests/module-unit/services/scholarchain/services/runtime/VectorMetricsSuite.scala`.
  Changed by phase 11, 13 commits; first: 49e6caf feat(services): add a GPT-5.6 Luna
    answer fallback behind a provider switch.
  Evidence:
    `docs/agent-runs/phase-14/20261129T051000Z-service-engineer-P14-FALLBACK-SVC.md`.
- Phase 15: `datasets/dataset-manifest.yaml`
  Real path: `datasets/dataset-manifest.yaml`.
  Changed by phase 03, 04, 09, 11, 13 commits; first: 542da44 feat(core): add the data
    contracts, stable ids and dataset manifest.
  Evidence:
    `docs/agent-runs/phase-15/20261129T110847Z-dataset-engineer-P15-B1-DATASET-R2.md`.
- Phase 15: `datasets/schemas/dblp.md`
  Real path: `datasets/schemas/dblp.md`.
  Changed by phase 03, 11, 13 commits; first: 542da44 feat(core): add the data
    contracts, stable ids and dataset manifest.
  Evidence:
    `docs/agent-runs/phase-15/20261129T110847Z-dataset-engineer-P15-B1-DATASET-R2.md`.
- Phase 15: `datasets/scripts/common.sh`
  Real path: `datasets/scripts/common.sh`.
  Changed by phase 03, 11, 13 commits; first: 542da44 feat(core): add the data
    contracts, stable ids and dataset manifest.
  Evidence:
    `docs/agent-runs/phase-15/20261129T095350Z-dataset-engineer-P15-B1-DATASET-R1.md`.
- Phase 15: `datasets/scripts/dblp_subset.py`
  Real path: `datasets/scripts/dblp_subset.py`.
  Changed by phase 11, 13 commits; first: 6f40a96 feat(datasets): add a bounded
    cloud-side DBLP subset producer.
  Evidence:
    `docs/agent-runs/phase-15/20261129T094202Z-dataset-engineer-P15-B1-DATASET.md`.
- Phase 15: `datasets/scripts/fetch-dblp-subset.sh`
  Real path: `datasets/scripts/fetch-dblp-subset.sh`.
  Changed by phase 11, 13 commits; first: 6f40a96 feat(datasets): add a bounded
    cloud-side DBLP subset producer.
  Evidence:
    `docs/agent-runs/phase-15/20261129T110847Z-dataset-engineer-P15-B1-DATASET-R2.md`.
- Phase 15: `experiments/phase15-course/validate_drafts.py`
  Real path: `experiments/phase15-course/validate_drafts.py`.
  Changed by phase 11, 13 commits; first: 87eb099 docs(experiments): prepare seven
    bounded run plans.
  Evidence: `docs/agent-runs/phase-15/review-12-P15-B1-EXP-R0.md`.
- Phase 15: `infra/terraform/environments/course/emr.tf`
  Real path: `infra/terraform/environments/course/emr.tf`.
  Changed by phase 05, 09, 11, 13 commits; first: 9e144fb feat(infra): define bounded
    EMR and ECS execution.
  Evidence:
    `docs/agent-runs/phase-15/20261129T111408Z-infra-engineer-P15-B1B3-INFRA-R2.md`.
- Phase 15: `infra/terraform/environments/course/tests/emr_larger_run.tftest.hcl`
  Real path: `infra/terraform/environments/course/tests/emr_larger_run.tftest.hcl`.
  Changed by phase 11, 13 commits; first: 89d64a8 feat(infra): launch bounded EMR runs
    from a signed subset manifest with managed scaling.
  Evidence:
    `docs/agent-runs/phase-15/20261129T110100Z-infra-engineer-P15-B1B3-INFRA-R1.md`.
- Phase 15: `infra/terraform/environments/course/tests/runtime_answer_provider.tftest.hcl`
  Real path:
    `infra/terraform/environments/course/tests/runtime_answer_provider.tftest.hcl`.
  Changed by phase 11, 13 commits; first: b95c45f feat(infra): add bounded ECS
    autoscaling and the Luna answer settings.
  Evidence:
    `docs/agent-runs/phase-15/20261129T111605Z-infra-engineer-P15-B4-INFRA-R1.md`.
- Phase 15: `infra/terraform/environments/course/tests/runtime_scaling.tftest.hcl`
  Real path: `infra/terraform/environments/course/tests/runtime_scaling.tftest.hcl`.
  Changed by phase 11, 13 commits; first: b95c45f feat(infra): add bounded ECS
    autoscaling and the Luna answer settings.
  Evidence: `docs/agent-runs/phase-15/20261129T094808Z-infra-engineer-P15-B4-INFRA.md`.
- Phase 15: `infra/terraform/environments/course/workflow.tf`
  Real path: `infra/terraform/environments/course/workflow.tf`.
  Changed by phase 05, 09, 11, 12, 13 commits; first: 9e144fb feat(infra): define
    bounded EMR and ECS execution.
  Evidence:
    `docs/agent-runs/phase-15/20261129T111408Z-infra-engineer-P15-B1B3-INFRA-R2.md`.
- Phase 15: `infra/terraform/execution.md`
  Real path: `infra/terraform/execution.md`.
  Changed by phase 05, 09, 11, 13 commits; first: 9e144fb feat(infra): define bounded
    EMR and ECS execution.
  Evidence: `docs/agent-runs/phase-15/20261129T094808Z-infra-engineer-P15-B4-INFRA.md`.
- Phase 15: `modules/hadoop/src/main/scala/scholarchain/hadoop/export/BoundedDblpGraphPipeline.scala`
  Real path:
    `modules/hadoop/src/main/scala/scholarchain/hadoop/export/BoundedDblpGraphPipeline.scala`.
  Changed by phase 05, 11, 13 commits; first: b8a5ce9 chore(track-1): checkpoint
    unreviewed drafts before serial merge.
  Evidence:
    `docs/agent-runs/phase-15/20261129T104104Z-hadoop-engineer-P15-B1-HADOOP.md`.
- Phase 15: `modules/spark/EXPORT.md`
  Real path: `modules/spark/EXPORT.md`.
  Changed by phase 04, 05, 11, 13 commits; first: 33b7394 feat(spark): export temporal
    collaboration graphs.
  Evidence: `docs/agent-runs/phase-15/review-08-P15-B2-SPARK-R0.md`.
- Phase 15: `modules/spark/src/main/scala/scholarchain/spark/CloudInputStaging.scala`
  Real path: `modules/spark/src/main/scala/scholarchain/spark/CloudInputStaging.scala`.
  Changed by phase 05, 11, 13 commits; first: b8a5ce9 chore(track-1): checkpoint
    unreviewed drafts before serial merge.
  Evidence: `docs/agent-runs/phase-15/20261129T100000Z-spark-engineer-P15-B2-SPARK.md`.
- Phase 15: `modules/spark/src/main/scala/scholarchain/spark/SparkExportMain.scala`
  Real path: `modules/spark/src/main/scala/scholarchain/spark/SparkExportMain.scala`.
  Changed by phase 04, 05, 11, 13 commits; first: 33b7394 feat(spark): export temporal
    collaboration graphs.
  Evidence: `docs/agent-runs/phase-15/20261129T100000Z-spark-engineer-P15-B2-SPARK.md`.
- Phase 15: `scripts/lib/course_experiment.py`
  Real path: `scripts/lib/course_experiment.py`.
  Changed by phase 11, 13 commits; first: b192ac1 feat(ops): execute signed experiment
    stages.
  Evidence:
    `docs/agent-runs/phase-15/20261129T111408Z-infra-engineer-P15-B1B3-INFRA-R2.md`.
- Phase 15: `scripts/tests/test_bounded_workflow_render.py`
  Real path: `scripts/tests/test_bounded_workflow_render.py`.
  Changed by phase 11, 12, 13 commits; first: 3d0b40b feat(ops): run the bounded Hadoop
    graph pipeline on EMR.
  Evidence:
    `docs/agent-runs/phase-15/20261129T111408Z-infra-engineer-P15-B1B3-INFRA-R2.md`.
- Phase 15: `scripts/tests/test_course_experiment.py`
  Real path: `scripts/tests/test_course_experiment.py`.
  Changed by phase 11, 13 commits; first: b192ac1 feat(ops): execute signed experiment
    stages.
  Evidence:
    `docs/agent-runs/phase-15/20261129T111408Z-infra-engineer-P15-B1B3-INFRA-R2.md`.
- Phase 15: `scripts/tests/test_runtime_dashboards.py`
  Real path: `scripts/tests/test_runtime_dashboards.py`.
  Changed by phase 11, 12, 13 commits; first: 8094100 feat(aws): scope runtime and arm
    course retirement.
  Evidence: `docs/agent-runs/phase-15/20261129T094808Z-infra-engineer-P15-B4-INFRA.md`.
- Phase 15: `tests/module-unit/datasets/test_dblp_subset.py`
  Real path: `tests/module-unit/datasets/test_dblp_subset.py`.
  Changed by phase 11, 13 commits; first: 6f40a96 feat(datasets): add a bounded
    cloud-side DBLP subset producer.
  Evidence:
    `docs/agent-runs/phase-15/20261129T094202Z-dataset-engineer-P15-B1-DATASET.md`.
- Phase 15: `tests/module-unit/datasets/test_fetch_dblp_subset.py`
  Real path: `tests/module-unit/datasets/test_fetch_dblp_subset.py`.
  Changed by phase 11, 13 commits; first: 6f40a96 feat(datasets): add a bounded
    cloud-side DBLP subset producer.
  Evidence:
    `docs/agent-runs/phase-15/20261129T110847Z-dataset-engineer-P15-B1-DATASET-R2.md`.
- Phase 15: `tests/module-unit/hadoop/BoundedDblpGraphPipelineSuite.scala`
  Real path: `tests/module-unit/hadoop/BoundedDblpGraphPipelineSuite.scala`.
  Changed by phase 05, 11, 13 commits; first: b8a5ce9 chore(track-1): checkpoint
    unreviewed drafts before serial merge.
  Evidence:
    `docs/agent-runs/phase-15/20261129T104104Z-hadoop-engineer-P15-B1-HADOOP.md`.
- Phase 15: `tests/module-unit/spark/scholarchain/spark/CloudInputStagingSuite.scala`
  Real path: `tests/module-unit/spark/scholarchain/spark/CloudInputStagingSuite.scala`.
  Changed by phase 11, 13 commits; first: 70b16cf feat(spark): take J09 staging bounds
    from the signed run config.
  Evidence: `docs/agent-runs/phase-15/20261129T100000Z-spark-engineer-P15-B2-SPARK.md`.
- Phase 15: `tests/module-unit/spark/scholarchain/spark/SparkExportSuite.scala`
  Real path: `tests/module-unit/spark/scholarchain/spark/SparkExportSuite.scala`.
  Changed by phase 04, 05, 06, 11, 13 commits; first: 33b7394 feat(spark): export
    temporal collaboration graphs.
  Evidence: `docs/agent-runs/phase-15/20261129T100000Z-spark-engineer-P15-B2-SPARK.md`.

## Cause B. Inbox path, later filed in a phase folder (36)

- Phase 04: `docs/agent-runs/inbox/20261122T120201Z-domain-engineer-P04-T8-T9-api.md`
  Real path:
    `docs/agent-runs/phase-04/20261122T120201Z-domain-engineer-P04-T8-T9-api.md`.
  Filed from inbox, byte-identical move; first commit 88e7fc8 docs(hadoop): file the
    phase 4 job evidence and public APIs.
  Evidence:
    `docs/agent-runs/phase-04/20261122T120401Z-domain-engineer-P04-T8-T9-api.md`.
- Phase 04: `docs/agent-runs/inbox/20261122T120401Z-domain-engineer-P04-T8-T9-api.md`
  Real path:
    `docs/agent-runs/phase-04/20261122T120401Z-domain-engineer-P04-T8-T9-api.md`.
  Filed from inbox, byte-identical move; first commit 88e7fc8 docs(hadoop): file the
    phase 4 job evidence and public APIs.
  Evidence:
    `docs/agent-runs/phase-04/20261122T120952Z-domain-engineer-P04-T8-T9-api.md`.
- Phase 04: `docs/agent-runs/inbox/20261122T120952Z-domain-engineer-P04-T8-T9-api.md`
  Real path:
    `docs/agent-runs/phase-04/20261122T120952Z-domain-engineer-P04-T8-T9-api.md`.
  Filed from inbox, byte-identical move; first commit 88e7fc8 docs(hadoop): file the
    phase 4 job evidence and public APIs.
  Evidence: `docs/agent-runs/phase-04/20261122T120952Z-domain-engineer-P04-T8-T9.md`.
- Phase 04: `docs/agent-runs/inbox/20261122T125741Z-hadoop-engineer-P04-T10.md`
  Real path: `docs/agent-runs/phase-04/20261122T125741Z-hadoop-engineer-P04-T10.md`.
  Filed from inbox, byte-identical move; first commit 88e7fc8 docs(hadoop): file the
    phase 4 job evidence and public APIs.
  Evidence: `docs/agent-runs/phase-04/20261122T131211Z-hadoop-engineer-P04-T10.md`.
- Phase 04: `docs/agent-runs/inbox/20261123T020107Z-domain-engineer-P04-T8-T9-binding.md`
  Real path:
    `docs/agent-runs/phase-04/20261123T020107Z-domain-engineer-P04-T8-T9-binding.md`.
  Filed from inbox, byte-identical move; first commit 2a858b0 docs(agent-runs): file the
    reopened phase 4 and 5 records.
  Evidence: `docs/agent-runs/phase-04/20261123T020107Z-domain-engineer-P04-T8-T9.md`.
- Phase 07: `docs/agent-runs/inbox/20261122T084110Z-domain-engineer-P07-T2-api.md`
  Real path: `docs/agent-runs/phase-07/20261122T084110Z-domain-engineer-P07-T2-api.md`.
  Filed from inbox, byte-identical move; first commit 5e2af0d feat(core): add phase 6
    export contracts.
  Evidence: `docs/agent-runs/phase-07/20261122T084139Z-domain-engineer-P07-T2.md`.
- Phase 07: `docs/agent-runs/inbox/20261122T084700Z-domain-engineer-P07-T2-api-addendum.md`
  Real path:
    `docs/agent-runs/phase-07/20261122T084700Z-domain-engineer-P07-T2-api-addendum.md`.
  Filed from inbox, byte-identical move; first commit 5e2af0d feat(core): add phase 6
    export contracts.
  Evidence:
    `docs/agent-runs/phase-07/20261122T084700Z-domain-engineer-P07-T2-addendum.md`.
- Phase 07: `docs/agent-runs/inbox/20261122T085300Z-domain-engineer-P07-T2-api-addendum.md`
  Real path:
    `docs/agent-runs/phase-07/20261122T085300Z-domain-engineer-P07-T2-api-addendum.md`.
  Filed from inbox, byte-identical move; first commit 5e2af0d feat(core): add phase 6
    export contracts.
  Evidence:
    `docs/agent-runs/phase-07/20261122T085400Z-domain-engineer-P07-T2-addendum.md`.
- Phase 07: `docs/agent-runs/inbox/20261122T085830Z-domain-engineer-P07-T2-api-addendum.md`
  Real path:
    `docs/agent-runs/phase-07/20261122T085830Z-domain-engineer-P07-T2-api-addendum.md`.
  Filed from inbox, byte-identical move; first commit 5e2af0d feat(core): add phase 6
    export contracts.
  Evidence:
    `docs/agent-runs/phase-07/20261122T085831Z-domain-engineer-P07-T2-addendum.md`.
- Phase 07: `docs/agent-runs/inbox/20261122T091234Z-storage-engineer-P07-T5-api.md`
  Real path: `docs/agent-runs/phase-07/20261122T091234Z-storage-engineer-P07-T5-api.md`.
  Filed from inbox, byte-identical move; first commit c67fc85 feat(storage): add
    DynamoDB conditional writes.
  Evidence:
    `docs/agent-runs/phase-07/20261122T091956Z-storage-engineer-P07-T5-api-addendum.md`.
- Phase 07: `docs/agent-runs/inbox/20261122T091323Z-storage-engineer-P07-T6-api.md`
  Real path: `docs/agent-runs/phase-07/20261122T091323Z-storage-engineer-P07-T6-api.md`.
  Filed from inbox, byte-identical move; first commit e4b6441 docs(track-2): record the
    pending phase 7 and 8 gate.
  Evidence:
    `docs/agent-runs/phase-07/20261122T091323Z-storage-engineer-P07-T6-addendum.md`.
- Phase 07: `docs/agent-runs/inbox/20261122T091327Z-storage-engineer-P07-T4-api.md`
  Real path: `docs/agent-runs/phase-07/20261122T091327Z-storage-engineer-P07-T4-api.md`.
  Filed from inbox, byte-identical move; first commit 3e165cc feat(storage): add local
    S3 and Neptune adapters.
  Evidence:
    `docs/agent-runs/phase-07/20261122T091327Z-storage-engineer-P07-T4-addendum.md`.
- Phase 07: `docs/agent-runs/inbox/20261122T091956Z-storage-engineer-P07-T5-api-addendum.md`
  Real path:
    `docs/agent-runs/phase-07/20261122T091956Z-storage-engineer-P07-T5-api-addendum.md`.
  Filed from inbox, byte-identical move; first commit c67fc85 feat(storage): add
    DynamoDB conditional writes.
  Evidence:
    `docs/agent-runs/phase-07/20261122T092208Z-storage-engineer-P07-T5-addendum.md`.
- Phase 07: `docs/agent-runs/inbox/20261122T092155Z-storage-engineer-P07-T6-api-addendum.md`
  Real path:
    `docs/agent-runs/phase-07/20261122T092155Z-storage-engineer-P07-T6-api-addendum.md`.
  Filed from inbox, byte-identical move; first commit e4b6441 docs(track-2): record the
    pending phase 7 and 8 gate.
  Evidence:
    `docs/agent-runs/phase-07/20261122T092848Z-storage-engineer-P07-T6-api-addendum.md`.
- Phase 07: `docs/agent-runs/inbox/20261122T092848Z-storage-engineer-P07-T6-api-addendum.md`
  Real path:
    `docs/agent-runs/phase-07/20261122T092848Z-storage-engineer-P07-T6-api-addendum.md`.
  Filed from inbox, byte-identical move; first commit e4b6441 docs(track-2): record the
    pending phase 7 and 8 gate.
  Evidence:
    `docs/agent-runs/phase-07/20261122T092848Z-storage-engineer-P07-T6-addendum.md`.
- Phase 08: `docs/agent-runs/inbox/20261122T100252Z-storage-engineer-P08-T3-api.md`
  Real path: `docs/agent-runs/phase-08/20261122T100252Z-storage-engineer-P08-T3-api.md`.
  Filed from inbox, byte-identical move; first commit 19110e8 feat(storage): add bounded
    embedding ingestion.
  Evidence:
    `docs/agent-runs/phase-08/20261122T101624Z-storage-engineer-P08-T3-api-addendum.md`.
- Phase 08: `docs/agent-runs/inbox/20261122T100340Z-rag-engineer-P08-T2-api.md`
  Real path: `docs/agent-runs/phase-08/20261122T100340Z-rag-engineer-P08-T2-api.md`.
  Filed from inbox, byte-identical move; first commit 6e23edc feat(rag): add verified
    semantic context retrieval.
  Evidence: `docs/agent-runs/phase-08/20261122T100340Z-rag-engineer-P08-T2.md`.
- Phase 08: `docs/agent-runs/inbox/20261122T101610Z-rag-engineer-P08-T2-api-addendum.md`
  Real path:
    `docs/agent-runs/phase-08/20261122T101610Z-rag-engineer-P08-T2-api-addendum.md`.
  Filed from inbox, byte-identical move; first commit 6e23edc feat(rag): add verified
    semantic context retrieval.
  Evidence: `docs/agent-runs/phase-08/20261122T101610Z-rag-engineer-P08-T2-addendum.md`.
- Phase 08: `docs/agent-runs/inbox/20261122T101624Z-storage-engineer-P08-T3-api-addendum.md`
  Real path:
    `docs/agent-runs/phase-08/20261122T101624Z-storage-engineer-P08-T3-api-addendum.md`.
  Filed from inbox, byte-identical move; first commit 19110e8 feat(storage): add bounded
    embedding ingestion.
  Evidence: `docs/agent-runs/phase-08/phase-report.md`.
- Phase 08: `docs/agent-runs/inbox/20261122T102252Z-storage-engineer-P08-T3-api-addendum.md`
  Real path:
    `docs/agent-runs/phase-08/20261122T102252Z-storage-engineer-P08-T3-api-addendum.md`.
  Filed from inbox, byte-identical move; first commit 19110e8 feat(storage): add bounded
    embedding ingestion.
  Evidence:
    `docs/agent-runs/phase-08/20261122T102252Z-storage-engineer-P08-T3-addendum.md`.
- Phase 08: `docs/agent-runs/inbox/20261122T102412Z-rag-engineer-P08-T2-api-addendum.md`
  Real path:
    `docs/agent-runs/phase-08/20261122T102412Z-rag-engineer-P08-T2-api-addendum.md`.
  Filed from inbox, byte-identical move; first commit 6e23edc feat(rag): add verified
    semantic context retrieval.
  Evidence: `docs/agent-runs/phase-08/20261122T102412Z-rag-engineer-P08-T2-addendum.md`.
- Phase 08: `docs/agent-runs/inbox/20261122T102825Z-rag-engineer-P08-T2-api-addendum.md`
  Real path:
    `docs/agent-runs/phase-08/20261122T102825Z-rag-engineer-P08-T2-api-addendum.md`.
  Filed from inbox, byte-identical move; first commit 6e23edc feat(rag): add verified
    semantic context retrieval.
  Evidence: `docs/agent-runs/phase-08/20261122T102825Z-rag-engineer-P08-T2-addendum.md`.
- Phase 08: `docs/agent-runs/inbox/20261122T103027Z-storage-engineer-P08-T3-api-addendum.md`
  Real path:
    `docs/agent-runs/phase-08/20261122T103027Z-storage-engineer-P08-T3-api-addendum.md`.
  Filed from inbox, byte-identical move; first commit 19110e8 feat(storage): add bounded
    embedding ingestion.
  Evidence:
    `docs/agent-runs/phase-08/20261122T103027Z-storage-engineer-P08-T3-addendum.md`.
- Phase 08: `docs/agent-runs/inbox/20261122T103418Z-storage-engineer-P08-T3-api-addendum.md`
  Real path:
    `docs/agent-runs/phase-08/20261122T103418Z-storage-engineer-P08-T3-api-addendum.md`.
  Filed from inbox, byte-identical move; first commit 19110e8 feat(storage): add bounded
    embedding ingestion.
  Evidence:
    `docs/agent-runs/phase-08/20261122T103418Z-storage-engineer-P08-T3-addendum.md`.
- Phase 08: `docs/agent-runs/inbox/20261122T104300Z-test-engineer-P08-T4.md`
  Real path: `docs/agent-runs/phase-08/20261122T104300Z-test-engineer-P08-T4.md`.
  Filed from inbox, byte-identical move; first commit 5bfb23f test(rag): check embedding
    ingestion and retrieval together.
  Evidence: `docs/agent-runs/phase-08/20261122T104300Z-test-engineer-P08-T4.md`.
- Phase 08: `docs/agent-runs/inbox/20261122T104550Z-test-engineer-P08-T4-addendum.md`
  Real path:
    `docs/agent-runs/phase-08/20261122T104550Z-test-engineer-P08-T4-addendum.md`.
  Filed from inbox, byte-identical move; first commit 5bfb23f test(rag): check embedding
    ingestion and retrieval together.
  Evidence: `docs/agent-runs/phase-08/phase-report.md`.
- Phase 08: `docs/agent-runs/inbox/20261122T105059Z-storage-engineer-P08-T3-api-addendum.md`
  Real path:
    `docs/agent-runs/phase-08/20261122T105059Z-storage-engineer-P08-T3-api-addendum.md`.
  Filed from inbox, byte-identical move; first commit 19110e8 feat(storage): add bounded
    embedding ingestion.
  Evidence: `docs/agent-runs/phase-08/phase-report.md`.
- Phase 13: `docs/agent-runs/inbox/20261129T091556Z-factory-engineer-C14-FACTORY-HOOKS-diff.diff`
  Real path:
    `docs/agent-runs/phase-13/20261129T091556Z-factory-engineer-C14-FACTORY-HOOKS-diff.diff`.
  Filed from inbox, byte-identical move; first commit e6423d4 docs(gates): file the
    phase 11 and 13 records and the phase 14 plan.
  Evidence:
    `docs/agent-runs/phase-13/20261129T091556Z-factory-engineer-C14-FACTORY-HOOKS.md`.
- Phase 13: `docs/agent-runs/inbox/20261129T091645Z-factory-engineer-C14-FACTORY-HOOKS-final.diff`
  Real path:
    `docs/agent-runs/phase-13/20261129T091645Z-factory-engineer-C14-FACTORY-HOOKS-final.diff`.
  Filed from inbox, byte-identical move; first commit e6423d4 docs(gates): file the
    phase 11 and 13 records and the phase 14 plan.
  Evidence:
    `docs/agent-runs/phase-13/20261129T091645Z-factory-engineer-C14-FACTORY-HOOKS-addendum.md`.
- Phase 13: `docs/agent-runs/inbox/20261129T093554Z-factory-engineer-C14-FACTORY-HOOKS-R1-final.diff`
  Real path:
    `docs/agent-runs/phase-13/20261129T093554Z-factory-engineer-C14-FACTORY-HOOKS-R1-final.diff`.
  Filed from inbox, byte-identical move; first commit e6423d4 docs(gates): file the
    phase 11 and 13 records and the phase 14 plan.
  Evidence:
    `docs/agent-runs/phase-13/20261129T093700Z-factory-engineer-C14-FACTORY-HOOKS-R1.md`.
- Phase 13: `docs/agent-runs/inbox/20261129T110633Z-factory-engineer-C14-FACTORY-HOOKS-R2-final.diff`
  Real path:
    `docs/agent-runs/phase-13/20261129T110633Z-factory-engineer-C14-FACTORY-HOOKS-R2-final.diff`.
  Filed from inbox, byte-identical move; first commit e6423d4 docs(gates): file the
    phase 11 and 13 records and the phase 14 plan.
  Evidence:
    `docs/agent-runs/phase-13/20261129T110800Z-factory-engineer-C14-FACTORY-HOOKS-R2-retry.md`.
- Phase 14: `docs/agent-runs/inbox/20261129T051000Z-service-engineer-P14-FALLBACK-SVC-infra.md`
  Real path:
    `docs/agent-runs/phase-14/20261129T051000Z-service-engineer-P14-FALLBACK-SVC-infra.md`.
  Filed from inbox, byte-identical move; first commit e6423d4 docs(gates): file the
    phase 11 and 13 records and the phase 14 plan.
  Evidence:
    `docs/agent-runs/phase-14/20261129T051000Z-service-engineer-P14-FALLBACK-SVC.md`.
- Phase 14: `docs/agent-runs/inbox/20261129T104500Z-rag-engineer-P14-FALLBACK-RAG-wiring.md`
  Real path:
    `docs/agent-runs/phase-14/20261129T104500Z-rag-engineer-P14-FALLBACK-RAG-wiring.md`.
  Filed from inbox, byte-identical move; first commit e6423d4 docs(gates): file the
    phase 11 and 13 records and the phase 14 plan.
  Evidence:
    `docs/agent-runs/phase-14/20261129T112811Z-rag-engineer-P14-FALLBACK-RAG-addendum.md`.
- Phase 14: `docs/agent-runs/inbox/20261129T212054Z-infra-engineer-P14-T6-s1-sheet.md`
  Real path:
    `docs/agent-runs/phase-14/20261129T212054Z-infra-engineer-P14-T6-s1-sheet.md`.
  Filed from inbox, byte-identical move; first commit 3f22ee7 docs(phase-14): file the
    group 1 records and the deferred sweep outcome.
  Evidence: `docs/agent-runs/phase-14/20261129T212054Z-infra-engineer-P14-T6.md`.
- Phase 15: `docs/agent-runs/inbox/20261129T094202Z-dataset-engineer-P15-B1-DATASET-manifest.md`
  Real path:
    `docs/agent-runs/phase-15/20261129T094202Z-dataset-engineer-P15-B1-DATASET-manifest.md`.
  Filed from inbox, byte-identical move; first commit e6423d4 docs(gates): file the
    phase 11 and 13 records and the phase 14 plan.
  Evidence:
    `docs/agent-runs/phase-15/20261129T094202Z-dataset-engineer-P15-B1-DATASET.md`.
- Phase 15: `docs/agent-runs/inbox/20261129T095951Z-infra-engineer-P15-B1B3-INFRA-contract.md`
  Real path:
    `docs/agent-runs/phase-15/20261129T095951Z-infra-engineer-P15-B1B3-INFRA-contract.md`.
  Filed from inbox, byte-identical move; first commit e6423d4 docs(gates): file the
    phase 11 and 13 records and the phase 14 plan.
  Evidence:
    `docs/agent-runs/phase-15/20261129T110030Z-infra-engineer-P15-B1B3-INFRA-R1-contract.md`.

## Cause C. Committed, but in commits V1 attributes to no phase (12)

- Phase 13: `.claude/hooks/test_verify_tests_ran.py`
  Real path: `.claude/hooks/test_verify_tests_ran.py`.
  V1 attributes no phase to the commits that carried it; last: 983329d chore(factory):
    ratify the C14 hook fixes; first: 983329d chore(factory): ratify the C14 hook fixes.
  Evidence:
    `docs/agent-runs/phase-13/20261129T091556Z-factory-engineer-C14-FACTORY-HOOKS.md`.
- Phase 14: `infra/terraform/environments/course/evidence_archive_key.tf`
  Real path: `infra/terraform/environments/course/evidence_archive_key.tf`.
  V1 attributes no phase to the commits that carried it; last: 82f3dd5 feat(infra): add
    the evidence archive key to the foundation; first: 82f3dd5 feat(infra): add the
    evidence archive key to the foundation.
  Evidence: `docs/agent-runs/phase-14/20261129T202719Z-infra-engineer-P14-T4.md`.
- Phase 14: `infra/terraform/environments/course/tests/emr_storage_key.tftest.hcl`
  Real path: `infra/terraform/environments/course/tests/emr_storage_key.tftest.hcl`.
  V1 attributes no phase to the commits that carried it; last: 82f3dd5 feat(infra): add
    the evidence archive key to the foundation; first: 2c310d6 fix(infra): close the
    phase 14 deploy gaps for the sample smoke.
  Evidence: the phase 14 report set V1 read.
- Phase 14: `infra/terraform/environments/course/tests/evidence_archive_key.tftest.hcl`
  Real path:
    `infra/terraform/environments/course/tests/evidence_archive_key.tftest.hcl`.
  V1 attributes no phase to the commits that carried it; last: 82f3dd5 feat(infra): add
    the evidence archive key to the foundation; first: 82f3dd5 feat(infra): add the
    evidence archive key to the foundation.
  Evidence: `docs/agent-runs/phase-14/20261129T202719Z-infra-engineer-P14-T4.md`.
- Phase 14: `scripts/launch-neptune-loader.sh`
  Real path: `scripts/launch-neptune-loader.sh`.
  V1 attributes no phase to the commits that carried it; last: 2c310d6 fix(infra): close
    the phase 14 deploy gaps for the sample smoke; first: 2c310d6 fix(infra): close the
    phase 14 deploy gaps for the sample smoke.
  Evidence:
    `docs/agent-runs/phase-14/20261129T200347Z-infra-engineer-P14-T3-runbook.md`.
- Phase 14: `scripts/lib/image_push.py`
  Real path: `scripts/lib/image_push.py`.
  V1 attributes no phase to the commits that carried it; last: 2c310d6 fix(infra): close
    the phase 14 deploy gaps for the sample smoke; first: 2c310d6 fix(infra): close the
    phase 14 deploy gaps for the sample smoke.
  Evidence: `docs/agent-runs/phase-14/20261129T191050Z-infra-engineer-P14-T2.md`.
- Phase 14: `scripts/lib/neptune_loader_launch.py`
  Real path: `scripts/lib/neptune_loader_launch.py`.
  V1 attributes no phase to the commits that carried it; last: 433742a fix(scripts):
    sweep the phase 14 deferred deploy items; first: 2c310d6 fix(infra): close the phase
    14 deploy gaps for the sample smoke.
  Evidence:
    `docs/agent-runs/phase-14/20261129T210500Z-infra-engineer-P14-SWEEP-INFRA.md`.
- Phase 14: `scripts/push-image.sh`
  Real path: `scripts/push-image.sh`.
  V1 attributes no phase to the commits that carried it; last: 2c310d6 fix(infra): close
    the phase 14 deploy gaps for the sample smoke; first: 2c310d6 fix(infra): close the
    phase 14 deploy gaps for the sample smoke.
  Evidence:
    `docs/agent-runs/phase-14/20261129T200347Z-infra-engineer-P14-T3-runbook.md`.
- Phase 14: `scripts/tests/test_emr_key_retirement.py`
  Real path: `scripts/tests/test_emr_key_retirement.py`.
  V1 attributes no phase to the commits that carried it; last: bcafbc8 fix(infra):
    ignore the EMR rewrite of the security configuration and let cleanup retire its
    record; first: 2c310d6 fix(infra): close the phase 14 deploy gaps for the sample
    smoke.
  Evidence: `docs/agent-runs/phase-14/20261129T193654Z-infra-engineer-P14-T2-R1.md`.
- Phase 14: `scripts/tests/test_image_push.py`
  Real path: `scripts/tests/test_image_push.py`.
  V1 attributes no phase to the commits that carried it; last: 2c310d6 fix(infra): close
    the phase 14 deploy gaps for the sample smoke; first: 2c310d6 fix(infra): close the
    phase 14 deploy gaps for the sample smoke.
  Evidence: `docs/agent-runs/phase-14/20261129T191050Z-infra-engineer-P14-T2.md`.
- Phase 14: `scripts/tests/test_neptune_loader_launch.py`
  Real path: `scripts/tests/test_neptune_loader_launch.py`.
  V1 attributes no phase to the commits that carried it; last: 433742a fix(scripts):
    sweep the phase 14 deferred deploy items; first: 2c310d6 fix(infra): close the phase
    14 deploy gaps for the sample smoke.
  Evidence:
    `docs/agent-runs/phase-14/20261129T210500Z-infra-engineer-P14-SWEEP-INFRA.md`.
- Phase 14: `scripts/tests/test_release_window_smoke.py`
  Real path: `scripts/tests/test_release_window_smoke.py`.
  V1 attributes no phase to the commits that carried it; last: 2c310d6 fix(infra): close
    the phase 14 deploy gaps for the sample smoke; first: 2c310d6 fix(infra): close the
    phase 14 deploy gaps for the sample smoke.
  Evidence: `docs/agent-runs/phase-14/20261129T191050Z-infra-engineer-P14-T2.md`.

## Cause D. Shortened path (7)

- Phase 03: `modules/core/.../config/ConfigLoader.scala`
  Real path: `modules/core/src/main/scala/scholarchain/core/config/ConfigLoader.scala`.
  Shortened path in the report.
  Evidence: `docs/agent-runs/phase-03/step-08-domain-engineer-report.md`.
- Phase 03: `modules/core/.../ids/ExternalIds.scala`
  Real path: `modules/core/src/main/scala/scholarchain/core/ids/ExternalIds.scala`.
  Shortened path in the report.
  Evidence: `docs/agent-runs/phase-03/step-08-domain-engineer-report.md`.
- Phase 03: `modules/core/.../ids/StableIds.scala`
  Real path: `modules/core/src/main/scala/scholarchain/core/ids/StableIds.scala`.
  Shortened path in the report.
  Evidence: `docs/agent-runs/phase-03/step-08-domain-engineer-report.md`.
- Phase 03: `modules/core/.../model/Records.scala`
  Real path: `modules/core/src/main/scala/scholarchain/core/model/Records.scala`.
  Shortened path in the report.
  Evidence: `docs/agent-runs/phase-03/step-09d-domain-engineer-report.md`.
- Phase 03: `tests/module-unit/core/.../ids/ExternalIdsSuite.scala`
  Real path: `tests/module-unit/core/scholarchain/core/ids/ExternalIdsSuite.scala`.
  Shortened path in the report.
  Evidence: `docs/agent-runs/phase-03/step-08-domain-engineer-report.md`.
- Phase 03: `tests/module-unit/core/.../ids/StableIdsSuite.scala`
  Real path: `tests/module-unit/core/scholarchain/core/ids/StableIdsSuite.scala`.
  Shortened path in the report.
  Evidence: `docs/agent-runs/phase-03/step-08-domain-engineer-report.md`.
- Phase 03: `tests/module-unit/core/.../wire/WireSuite.scala`
  Real path: `tests/module-unit/core/scholarchain/core/wire/WireSuite.scala`.
  Shortened path in the report.
  Evidence: `docs/agent-runs/phase-03/step-09d-domain-engineer-report.md`.

## Cause E. Git-ignored scratch (5)

- Phase 14: `target/infra-engineer/p14/course-foundation.tfvars`
  Real path: none.
  Git-ignored scratch under target/, never committed by design.
  Evidence: `docs/agent-runs/phase-14/20261129T200347Z-infra-engineer-P14-T3.md`.
- Phase 14: `target/infra-engineer/p14/course-hadoop.tfvars`
  Real path: none.
  Git-ignored scratch under target/, never committed by design.
  Evidence: `docs/agent-runs/phase-14/20261129T200347Z-infra-engineer-P14-T3.md`.
- Phase 14: `target/infra-engineer/p14/hadoop-stage-manifest-0f32377.json`
  Real path: none.
  Git-ignored scratch under target/, never committed by design.
  Evidence:
    `docs/agent-runs/phase-14/20261129T212054Z-infra-engineer-P14-T6-s1-sheet.md`.
- Phase 14: `target/infra-engineer/p14/hadoop-stage-manifest-82f3dd5.json`
  Real path: none.
  Git-ignored scratch under target/, never committed by design.
  Evidence: `docs/agent-runs/phase-14/20261129T204445Z-infra-engineer-P14-T5.md`.
- Phase 14: `target/infra-engineer/p14/hadoop-stage-manifest.json`
  Real path: none.
  Git-ignored scratch under target/, never committed by design.
  Evidence: `docs/agent-runs/phase-14/20261129T200347Z-infra-engineer-P14-T3.md`.

## Cause F. Path never existed (2)

- Phase 01: `stubtest/stub-tests.out`
  Real path: none.
  Never committed.
  Evidence: `docs/agent-runs/phase-01/step-02-factory-engineer-report.md`.
- Phase 04: `tests/module-unit/hadoop/LocalMapReduceSmokeSuite.scala`
  Real path: none.
  Never committed.
  Evidence: `docs/agent-runs/phase-04/status-history.md`.
