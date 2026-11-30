# Phase 15 report index

Generated on 2026-11-30 by documentation-engineer from the file names and the
STATUS line in each filed report.
Reports are linked, never re-typed, and are filed unchanged.

## Outcome

Phase 15 ran the integrated pipeline on 2026-11-30 against the 100k DBLP subset.
Hadoop `p15-hadoop-100k-2` and Spark `p15-spark-100k-2` completed on EMR; the first
  Spark attempt failed on a timeout and was fixed.
The ingestion filled 10,500 vector documents over two runs.
The Neptune load did not complete today, and experiments D and E were not run; B and F
  were cut.
Details, root causes and manual steps are in the final report and in `docs/evaluation.md`.

## Reports in order

| Agent | STATUS | File |
| --- | --- | --- |
| experiment-engineer-P13 | COMPLETE | [20261124T232136Z-experiment-engineer-P13-P15-OFFLINE-EXPERIMENTS.md](20261124T232136Z-experiment-engineer-P13-P15-OFFLINE-EXPERIMENTS.md) |
| experiment-engineer-P13 | COMPLETE | [20261124T232937Z-experiment-engineer-P13-P15-OFFLINE-EXPERIMENTS-R1.md](20261124T232937Z-experiment-engineer-P13-P15-OFFLINE-EXPERIMENTS-R1.md) |
| experiment-engineer-P13 | COMPLETE | [20261124T233355Z-experiment-engineer-P13-P15-OFFLINE-EXPERIMENTS-R2.md](20261124T233355Z-experiment-engineer-P13-P15-OFFLINE-EXPERIMENTS-R2.md) |
| dataset-engineer | not stated | [20261129T094202Z-dataset-engineer-P15-B1-DATASET-manifest.md](20261129T094202Z-dataset-engineer-P15-B1-DATASET-manifest.md) |
| dataset-engineer | COMPLETE | [20261129T094202Z-dataset-engineer-P15-B1-DATASET.md](20261129T094202Z-dataset-engineer-P15-B1-DATASET.md) |
| infra-engineer | COMPLETE | [20261129T094808Z-infra-engineer-P15-B4-INFRA.md](20261129T094808Z-infra-engineer-P15-B4-INFRA.md) |
| dataset-engineer | COMPLETE | [20261129T095350Z-dataset-engineer-P15-B1-DATASET-R1.md](20261129T095350Z-dataset-engineer-P15-B1-DATASET-R1.md) |
| experiment-engineer | COMPLETE | [20261129T095443Z-experiment-engineer-P15-B1-EXP.md](20261129T095443Z-experiment-engineer-P15-B1-EXP.md) |
| infra-engineer | not stated | [20261129T095951Z-infra-engineer-P15-B1B3-INFRA-contract.md](20261129T095951Z-infra-engineer-P15-B1B3-INFRA-contract.md) |
| infra-engineer | COMPLETE | [20261129T095951Z-infra-engineer-P15-B1B3-INFRA.md](20261129T095951Z-infra-engineer-P15-B1B3-INFRA.md) |
| spark-engineer | COMPLETE | [20261129T100000Z-spark-engineer-P15-B2-SPARK.md](20261129T100000Z-spark-engineer-P15-B2-SPARK.md) |
| spark-engineer | COMPLETE | [20261129T103131Z-spark-engineer-P15-B2-SPARK-R1.md](20261129T103131Z-spark-engineer-P15-B2-SPARK-R1.md) |
| hadoop-engineer | COMPLETE | [20261129T104104Z-hadoop-engineer-P15-B1-HADOOP.md](20261129T104104Z-hadoop-engineer-P15-B1-HADOOP.md) |
| infra-engineer | not stated | [20261129T110000Z-infra-engineer-P15-B1B3-INFRA-R1-costs.md](20261129T110000Z-infra-engineer-P15-B1B3-INFRA-R1-costs.md) |
| infra-engineer | not stated | [20261129T110030Z-infra-engineer-P15-B1B3-INFRA-R1-contract.md](20261129T110030Z-infra-engineer-P15-B1B3-INFRA-R1-contract.md) |
| infra-engineer | COMPLETE | [20261129T110100Z-infra-engineer-P15-B1B3-INFRA-R1.md](20261129T110100Z-infra-engineer-P15-B1B3-INFRA-R1.md) |
| dataset-engineer | COMPLETE | [20261129T110847Z-dataset-engineer-P15-B1-DATASET-R2.md](20261129T110847Z-dataset-engineer-P15-B1-DATASET-R2.md) |
| dataset-engineer | COMPLETE | [20261129T110946Z-dataset-engineer-P15-B1-DATASET-R2-addendum.md](20261129T110946Z-dataset-engineer-P15-B1-DATASET-R2-addendum.md) |
| infra-engineer | COMPLETE | [20261129T111408Z-infra-engineer-P15-B1B3-INFRA-R2.md](20261129T111408Z-infra-engineer-P15-B1B3-INFRA-R2.md) |
| dataset-engineer | COMPLETE | [20261129T111439Z-dataset-engineer-P15-B1-DATASET-R3.md](20261129T111439Z-dataset-engineer-P15-B1-DATASET-R3.md) |
| infra-engineer | COMPLETE | [20261129T111605Z-infra-engineer-P15-B4-INFRA-R1.md](20261129T111605Z-infra-engineer-P15-B4-INFRA-R1.md) |
| infra-engineer | COMPLETE | [20261129T113523Z-infra-engineer-P15-INFRA-MINORS.md](20261129T113523Z-infra-engineer-P15-INFRA-MINORS.md) |
| experiment-engineer | COMPLETE | [20261129T113552Z-experiment-engineer-P15-B1-EXP-R1.md](20261129T113552Z-experiment-engineer-P15-B1-EXP-R1.md) |
| experiment-engineer | COMPLETE | [20261129T113928Z-experiment-engineer-P15-B1-EXP-R2.md](20261129T113928Z-experiment-engineer-P15-B1-EXP-R2.md) |
| experiment-engineer | COMPLETE | [20261130T022224Z-experiment-engineer-P15-T0-CUTS.md](20261130T022224Z-experiment-engineer-P15-T0-CUTS.md) |
| experiment-engineer | COMPLETE | [20261130T030346Z-experiment-engineer-P15-T2.md](20261130T030346Z-experiment-engineer-P15-T2.md) |
| infra-engineer | not stated | [20261130T032110Z-infra-engineer-P15-T1-findings.md](20261130T032110Z-infra-engineer-P15-T1-findings.md) |
| infra-engineer | BLOCKED-ON | [20261130T032110Z-infra-engineer-P15-T1.md](20261130T032110Z-infra-engineer-P15-T1.md) |
| experiment-engineer | BLOCKED-ON | [20261130T033517Z-experiment-engineer-P15-T2-R1.md](20261130T033517Z-experiment-engineer-P15-T2-R1.md) |
| experiment-engineer | not stated | [20261130T040500Z-experiment-engineer-P15-T2-R1-addendum-fixes.md](20261130T040500Z-experiment-engineer-P15-T2-R1-addendum-fixes.md) |
| experiment-engineer | BLOCKED-ON | [20261130T040500Z-experiment-engineer-P15-T2-R1-addendum.md](20261130T040500Z-experiment-engineer-P15-T2-R1-addendum.md) |
| infra-engineer | BLOCKED-ON | [20261130T040547Z-infra-engineer-P15-T1-R1.md](20261130T040547Z-infra-engineer-P15-T1-R1.md) |
| experiment-engineer | COMPLETE | [20261130T041615Z-experiment-engineer-P15-T2-SWEEP.md](20261130T041615Z-experiment-engineer-P15-T2-SWEEP.md) |
| infra-engineer | BLOCKED-ON | [20261130T042802Z-infra-engineer-P15-T1-R1-addendum.md](20261130T042802Z-infra-engineer-P15-T1-R1-addendum.md) |
| experiment-engineer | COMPLETE | [20261130T042928Z-experiment-engineer-P15-T2-SWEEP-2.md](20261130T042928Z-experiment-engineer-P15-T2-SWEEP-2.md) |
| infra-engineer | not stated | [20261130T044414Z-infra-engineer-P15-T1-R1-addendum-2-run-sheet.md](20261130T044414Z-infra-engineer-P15-T1-R1-addendum-2-run-sheet.md) |
| infra-engineer | COMPLETE | [20261130T044414Z-infra-engineer-P15-T1-R1-addendum-2.md](20261130T044414Z-infra-engineer-P15-T1-R1-addendum-2.md) |
| infra-engineer | COMPLETE | [20261130T050007Z-infra-engineer-P15-T1-SWEEP.md](20261130T050007Z-infra-engineer-P15-T1-SWEEP.md) |
| infra-engineer | BLOCKED-ON | [20261130T051502Z-infra-engineer-P15-T3-FLAKE.md](20261130T051502Z-infra-engineer-P15-T3-FLAKE.md) |
| experiment-engineer | not stated | [20261130T060518Z-experiment-engineer-P15-T4-READY-assessment.md](20261130T060518Z-experiment-engineer-P15-T4-READY-assessment.md) |
| experiment-engineer | not stated | [20261130T060650Z-experiment-engineer-P15-T4-READY-assessment.md](20261130T060650Z-experiment-engineer-P15-T4-READY-assessment.md) |
| experiment-engineer | COMPLETE | [20261130T060650Z-experiment-engineer-P15-T4-READY.md](20261130T060650Z-experiment-engineer-P15-T4-READY.md) |
| storage-engineer | not stated | [20261130T063043Z-storage-engineer-P15-T5-limits.md](20261130T063043Z-storage-engineer-P15-T5-limits.md) |
| storage-engineer | COMPLETE | [20261130T063043Z-storage-engineer-P15-T5.md](20261130T063043Z-storage-engineer-P15-T5.md) |
| spark-engineer | COMPLETE | [20261130T072309Z-spark-engineer-P15-T6.md](20261130T072309Z-spark-engineer-P15-T6.md) |
| service-engineer | COMPLETE | [20261130T073514Z-service-engineer-P15-T7.md](20261130T073514Z-service-engineer-P15-T7.md) |
| infra-engineer | COMPLETE | [20261130T074606Z-infra-engineer-P15-T8.md](20261130T074606Z-infra-engineer-P15-T8.md) |
| spark-engineer | COMPLETE | [20261130T082700Z-spark-engineer-P15-T6-R1.md](20261130T082700Z-spark-engineer-P15-T6-R1.md) |
| experiment-engineer | COMPLETE | [20261130T090500Z-experiment-engineer-P15-T9.md](20261130T090500Z-experiment-engineer-P15-T9.md) |
| infra-engineer | not stated | [20261130T092519Z-infra-engineer-P15-T10-checks.md](20261130T092519Z-infra-engineer-P15-T10-checks.md) |
| infra-engineer | not stated | [20261130T092519Z-infra-engineer-P15-T10-gates.md](20261130T092519Z-infra-engineer-P15-T10-gates.md) |
| infra-engineer | COMPLETE | [20261130T092519Z-infra-engineer-P15-T10.md](20261130T092519Z-infra-engineer-P15-T10.md) |
| infra-engineer | BLOCKED-ON | [20261130T093935Z-infra-engineer-P15-T13.md](20261130T093935Z-infra-engineer-P15-T13.md) |
| infra-engineer | COMPLETE | [20261130T094055Z-infra-engineer-P15-T14.md](20261130T094055Z-infra-engineer-P15-T14.md) |
| storage-engineer | COMPLETE | [20261130T094442Z-storage-engineer-P15-T12.md](20261130T094442Z-storage-engineer-P15-T12.md) |
| infra-engineer | not stated | [20261130T094513Z-infra-engineer-P15-T13-addendum-gate-a2.md](20261130T094513Z-infra-engineer-P15-T13-addendum-gate-a2.md) |
| infra-engineer | BLOCKED-ON | [20261130T094513Z-infra-engineer-P15-T13-addendum.md](20261130T094513Z-infra-engineer-P15-T13-addendum.md) |
| infra-engineer | not stated | [20261130T095027Z-infra-engineer-P15-T13-addendum2-gate-a2.md](20261130T095027Z-infra-engineer-P15-T13-addendum2-gate-a2.md) |
| infra-engineer | COMPLETE | [20261130T095027Z-infra-engineer-P15-T13-addendum2.md](20261130T095027Z-infra-engineer-P15-T13-addendum2.md) |
| service-engineer | COMPLETE | [20261130T095556Z-service-engineer-P15-T15.md](20261130T095556Z-service-engineer-P15-T15.md) |
| infra-engineer | COMPLETE | [20261130T100915Z-infra-engineer-P15-T16.md](20261130T100915Z-infra-engineer-P15-T16.md) |
| storage-engineer | COMPLETE | [20261130T101500Z-storage-engineer-P15-T12-R1.md](20261130T101500Z-storage-engineer-P15-T12-R1.md) |
| deploy-engineer | COMPLETE | [20261130T101848Z-deploy-engineer-P15-A2.md](20261130T101848Z-deploy-engineer-P15-A2.md) |
| storage-engineer | COMPLETE | [20261130T102000Z-storage-engineer-P15-T12-R2.md](20261130T102000Z-storage-engineer-P15-T12-R2.md) |
| service-engineer | BLOCKED-ON | [20261130T102800Z-service-engineer-P15-T15-R1.md](20261130T102800Z-service-engineer-P15-T15-R1.md) |
| service-engineer | COMPLETE | [20261130T104700Z-service-engineer-P15-T15-R1-addendum.md](20261130T104700Z-service-engineer-P15-T15-R1-addendum.md) |
| service-engineer | BLOCKED-ON | [20261130T110500Z-service-engineer-P15-T15-R2.md](20261130T110500Z-service-engineer-P15-T15-R2.md) |
| infra-engineer | not stated | [20261130T111257Z-infra-engineer-P15-T16-R1-scale-out.md](20261130T111257Z-infra-engineer-P15-T16-R1-scale-out.md) |
| infra-engineer | BLOCKED-ON | [20261130T111257Z-infra-engineer-P15-T16-R1.md](20261130T111257Z-infra-engineer-P15-T16-R1.md) |
| experiment-engineer | BLOCKED-ON | [20261130T112000Z-experiment-engineer-P15-RUN-H.md](20261130T112000Z-experiment-engineer-P15-RUN-H.md) |
| service-engineer | COMPLETE | [20261130T112000Z-service-engineer-P15-T15-R2-addendum.md](20261130T112000Z-service-engineer-P15-T15-R2-addendum.md) |
| build-engineer | COMPLETE | [20261130T113500Z-build-engineer-P15-IMG.md](20261130T113500Z-build-engineer-P15-IMG.md) |
| infra-engineer | not stated | [20261130T113500Z-infra-engineer-P15-T17-gate-b2.md](20261130T113500Z-infra-engineer-P15-T17-gate-b2.md) |
| infra-engineer | COMPLETE | [20261130T113500Z-infra-engineer-P15-T17.md](20261130T113500Z-infra-engineer-P15-T17.md) |
| experiment-engineer | FAILED | [20261130T114500Z-experiment-engineer-P15-RUN-H-addendum.md](20261130T114500Z-experiment-engineer-P15-RUN-H-addendum.md) |
| experiment-engineer | COMPLETE | [20261130T115500Z-experiment-engineer-P15-RUN-H2.md](20261130T115500Z-experiment-engineer-P15-RUN-H2.md) |
| deploy-engineer | FAILED | [20261130T120000Z-deploy-engineer-P15-B2.md](20261130T120000Z-deploy-engineer-P15-B2.md) |
| experiment-engineer | not stated | [20261130T120000Z-experiment-engineer-P15-T18-diff.md](20261130T120000Z-experiment-engineer-P15-T18-diff.md) |
| experiment-engineer | COMPLETE | [20261130T120000Z-experiment-engineer-P15-T18.md](20261130T120000Z-experiment-engineer-P15-T18.md) |
| experiment-engineer | not stated | [20261130T121500Z-experiment-engineer-P15-T11-checks.md](20261130T121500Z-experiment-engineer-P15-T11-checks.md) |
| experiment-engineer | COMPLETE | [20261130T121500Z-experiment-engineer-P15-T11.md](20261130T121500Z-experiment-engineer-P15-T11.md) |
| experiment-engineer | COMPLETE | [20261130T121500Z-experiment-engineer-P15-T18-addendum.md](20261130T121500Z-experiment-engineer-P15-T18-addendum.md) |
| infra-engineer | BLOCKED-ON | [20261130T121500Z-infra-engineer-P15-T19.md](20261130T121500Z-infra-engineer-P15-T19.md) |
| experiment-engineer | COMPLETE | [20261130T123000Z-experiment-engineer-P15-RUN-H2.md](20261130T123000Z-experiment-engineer-P15-RUN-H2.md) |
| build-engineer | COMPLETE | [20261130T123500Z-build-engineer-P15-IMG2.md](20261130T123500Z-build-engineer-P15-IMG2.md) |
| infra-engineer | not stated | [20261130T123500Z-infra-engineer-P15-T20-gate-b2.md](20261130T123500Z-infra-engineer-P15-T20-gate-b2.md) |
| infra-engineer | COMPLETE | [20261130T123500Z-infra-engineer-P15-T20.md](20261130T123500Z-infra-engineer-P15-T20.md) |
| deploy-engineer | COMPLETE | [20261130T125000Z-deploy-engineer-P15-B2b.md](20261130T125000Z-deploy-engineer-P15-B2b.md) |
| infra-engineer | not stated | [20261130T130500Z-infra-engineer-P15-T21-gate-c2.md](20261130T130500Z-infra-engineer-P15-T21-gate-c2.md) |
| infra-engineer | COMPLETE | [20261130T130500Z-infra-engineer-P15-T21.md](20261130T130500Z-infra-engineer-P15-T21.md) |
| deploy-engineer | COMPLETE | [20261130T131500Z-deploy-engineer-P15-C2.md](20261130T131500Z-deploy-engineer-P15-C2.md) |
| experiment-engineer | COMPLETE | [20261130T132000Z-experiment-engineer-P15-T22.md](20261130T132000Z-experiment-engineer-P15-T22.md) |
| experiment-engineer | FAILED | [20261130T134000Z-experiment-engineer-P15-RUN-S.md](20261130T134000Z-experiment-engineer-P15-RUN-S.md) |
| experiment-engineer | COMPLETE | [20261130T134500Z-experiment-engineer-P15-T23.md](20261130T134500Z-experiment-engineer-P15-T23.md) |
| spark-engineer | not stated | [20261130T144500Z-spark-engineer-P15-T24-complexity.md](20261130T144500Z-spark-engineer-P15-T24-complexity.md) |
| spark-engineer | COMPLETE | [20261130T144500Z-spark-engineer-P15-T24.md](20261130T144500Z-spark-engineer-P15-T24.md) |
| infra-engineer | not stated | [20261130T144600Z-infra-engineer-P15-T25-answers.md](20261130T144600Z-infra-engineer-P15-T25-answers.md) |
| infra-engineer | COMPLETE | [20261130T144600Z-infra-engineer-P15-T25.md](20261130T144600Z-infra-engineer-P15-T25.md) |
| infra-engineer | COMPLETE | [20261130T145500Z-infra-engineer-P15-T26.md](20261130T145500Z-infra-engineer-P15-T26.md) |
| infra-engineer | not stated | [20261130T150500Z-infra-engineer-P15-T27-answers.md](20261130T150500Z-infra-engineer-P15-T27-answers.md) |
| infra-engineer | COMPLETE | [20261130T150500Z-infra-engineer-P15-T27.md](20261130T150500Z-infra-engineer-P15-T27.md) |
| infra-engineer | COMPLETE | [20261130T151000Z-infra-engineer-P15-T26-addendum.md](20261130T151000Z-infra-engineer-P15-T26-addendum.md) |
| infra-engineer | not stated | [20261130T152000Z-infra-engineer-P15-T28-answers.md](20261130T152000Z-infra-engineer-P15-T28-answers.md) |
| infra-engineer | COMPLETE | [20261130T152000Z-infra-engineer-P15-T28.md](20261130T152000Z-infra-engineer-P15-T28.md) |
| storage-engineer | COMPLETE | [20261130T152000Z-storage-engineer-P15-T29.md](20261130T152000Z-storage-engineer-P15-T29.md) |
| infra-engineer | COMPLETE | [20261130T153000Z-infra-engineer-P15-T30.md](20261130T153000Z-infra-engineer-P15-T30.md) |
| spark-engineer | COMPLETE | [20261130T153000Z-spark-engineer-P15-T24-R1.md](20261130T153000Z-spark-engineer-P15-T24-R1.md) |
| infra-engineer | COMPLETE | [20261130T153500Z-infra-engineer-P15-T26-R2.md](20261130T153500Z-infra-engineer-P15-T26-R2.md) |
| storage-engineer | COMPLETE | [20261130T154000Z-storage-engineer-P15-T31.md](20261130T154000Z-storage-engineer-P15-T31.md) |
| infra-engineer | BLOCKED-ON | [20261130T155000Z-infra-engineer-P15-T32.md](20261130T155000Z-infra-engineer-P15-T32.md) |
| infra-engineer | COMPLETE | [20261130T155500Z-infra-engineer-P15-T32-R1.md](20261130T155500Z-infra-engineer-P15-T32-R1.md) |
| service-engineer | COMPLETE | [20261130T155500Z-service-engineer-P15-T33.md](20261130T155500Z-service-engineer-P15-T33.md) |
| infra-engineer | COMPLETE | [20261130T160000Z-infra-engineer-P15-T32-3r.md](20261130T160000Z-infra-engineer-P15-T32-3r.md) |
| infra-engineer | COMPLETE | [20261130T160500Z-infra-engineer-P15-T32-3r-addendum.md](20261130T160500Z-infra-engineer-P15-T32-3r-addendum.md) |
| storage-engineer | COMPLETE | [20261130T160500Z-storage-engineer-P15-T31-R1.md](20261130T160500Z-storage-engineer-P15-T31-R1.md) |
| experiment-engineer | BLOCKED-ON | [20261130T161000Z-experiment-engineer-P15-T34.md](20261130T161000Z-experiment-engineer-P15-T34.md) |
| infra-engineer | not stated | [20261130T161500Z-infra-engineer-P15-T35-gate-a3.md](20261130T161500Z-infra-engineer-P15-T35-gate-a3.md) |
| infra-engineer | COMPLETE | [20261130T161500Z-infra-engineer-P15-T35.md](20261130T161500Z-infra-engineer-P15-T35.md) |
| service-engineer | COMPLETE | [20261130T161500Z-service-engineer-P15-T33-R1.md](20261130T161500Z-service-engineer-P15-T33-R1.md) |
| experiment-engineer | COMPLETE | [20261130T162000Z-experiment-engineer-P15-T34-addendum.md](20261130T162000Z-experiment-engineer-P15-T34-addendum.md) |
| deploy-engineer | COMPLETE | [20261130T162500Z-deploy-engineer-P15-D-A3.md](20261130T162500Z-deploy-engineer-P15-D-A3.md) |
| infra-engineer | COMPLETE (draft stage; the B plan and th | [20261130T163000Z-infra-engineer-P15-T36.md](20261130T163000Z-infra-engineer-P15-T36.md) |
| storage-engineer | COMPLETE | [20261130T163000Z-storage-engineer-P15-T31-R2.md](20261130T163000Z-storage-engineer-P15-T31-R2.md) |
| experiment-engineer | COMPLETE | [20261130T163500Z-experiment-engineer-P15-T34-addendum2.md](20261130T163500Z-experiment-engineer-P15-T34-addendum2.md) |
| infra-engineer | COMPLETE | [20261130T163500Z-infra-engineer-P15-T36-addendum.md](20261130T163500Z-infra-engineer-P15-T36-addendum.md) |
| infra-engineer | COMPLETE | [20261130T163800Z-infra-engineer-P15-T36-addendum2.md](20261130T163800Z-infra-engineer-P15-T36-addendum2.md) |
| experiment-engineer | COMPLETE | [20261130T164000Z-experiment-engineer-P15-T34-addendum3.md](20261130T164000Z-experiment-engineer-P15-T34-addendum3.md) |
| infra-engineer | COMPLETE | [20261130T164500Z-infra-engineer-P15-T36-addendum3.md](20261130T164500Z-infra-engineer-P15-T36-addendum3.md) |
| infra-engineer | not stated | [20261130T164500Z-infra-engineer-P15-T36-gate-b3.md](20261130T164500Z-infra-engineer-P15-T36-gate-b3.md) |
| deploy-engineer | COMPLETE | [20261130T165000Z-deploy-engineer-P15-D-B3.md](20261130T165000Z-deploy-engineer-P15-D-B3.md) |
| infra-engineer | not stated | [20261130T165500Z-infra-engineer-P15-T37-gate-c3-draft.md](20261130T165500Z-infra-engineer-P15-T37-gate-c3-draft.md) |
| infra-engineer | not stated | [20261130T170000Z-infra-engineer-P15-T37-gate-c3.md](20261130T170000Z-infra-engineer-P15-T37-gate-c3.md) |
| infra-engineer | COMPLETE | [20261130T170000Z-infra-engineer-P15-T37.md](20261130T170000Z-infra-engineer-P15-T37.md) |
| deploy-engineer | COMPLETE | [20261130T170500Z-deploy-engineer-P15-D-C3.md](20261130T170500Z-deploy-engineer-P15-D-C3.md) |
| experiment-engineer | COMPLETE | [20261130T171000Z-experiment-engineer-P15-T38.md](20261130T171000Z-experiment-engineer-P15-T38.md) |
| experiment-engineer | FAILED | [20261130T173500Z-experiment-engineer-P15-RUN-S2.md](20261130T173500Z-experiment-engineer-P15-RUN-S2.md) |
| build-engineer | COMPLETE | [20261130T174500Z-build-engineer-P15-T39.md](20261130T174500Z-build-engineer-P15-T39.md) |
| infra-engineer | not stated | [20261130T175000Z-infra-engineer-P15-T40-gate-release.md](20261130T175000Z-infra-engineer-P15-T40-gate-release.md) |
| infra-engineer | COMPLETE | [20261130T175000Z-infra-engineer-P15-T40.md](20261130T175000Z-infra-engineer-P15-T40.md) |
| build-engineer | BLOCKED-ON | [20261130T175500Z-build-engineer-P15-T41.md](20261130T175500Z-build-engineer-P15-T41.md) |
| build-engineer | COMPLETE | [20261130T180000Z-build-engineer-P15-T41-R1.md](20261130T180000Z-build-engineer-P15-T41-R1.md) |
| infra-engineer | COMPLETE | [20261130T180500Z-infra-engineer-P15-T42.md](20261130T180500Z-infra-engineer-P15-T42.md) |
| deploy-engineer | COMPLETE | [20261130T181000Z-deploy-engineer-P15-D-IMG.md](20261130T181000Z-deploy-engineer-P15-D-IMG.md) |
| infra-engineer | COMPLETE | [20261130T181000Z-infra-engineer-P15-T40-addendum.md](20261130T181000Z-infra-engineer-P15-T40-addendum.md) |
| infra-engineer | COMPLETE | [20261130T181500Z-infra-engineer-P15-T43.md](20261130T181500Z-infra-engineer-P15-T43.md) |
| infra-engineer | COMPLETE | [20261130T182000Z-infra-engineer-P15-T45.md](20261130T182000Z-infra-engineer-P15-T45.md) |
| storage-engineer | COMPLETE | [20261130T182000Z-storage-engineer-P15-T44.md](20261130T182000Z-storage-engineer-P15-T44.md) |
| documentation-engineer | COMPLETE | [20261130T182500Z-documentation-engineer-P15-T46.md](20261130T182500Z-documentation-engineer-P15-T46.md) |
| infra-engineer | COMPLETE | [20261130T183000Z-infra-engineer-P15-T48.md](20261130T183000Z-infra-engineer-P15-T48.md) |
| rag-engineer | COMPLETE | [20261130T183000Z-rag-engineer-P15-T47.md](20261130T183000Z-rag-engineer-P15-T47.md) |
| infra-engineer | COMPLETE | [20261130T183500Z-infra-engineer-P15-T49.md](20261130T183500Z-infra-engineer-P15-T49.md) |
| rag-engineer | COMPLETE | [20261130T183500Z-rag-engineer-P15-T47-R1.md](20261130T183500Z-rag-engineer-P15-T47-R1.md) |
| rag-engineer | COMPLETE | [20261130T184000Z-rag-engineer-P15-T47-R2.md](20261130T184000Z-rag-engineer-P15-T47-R2.md) |
| infra-engineer | COMPLETE | [20261130T184500Z-infra-engineer-P15-T49-addendum.md](20261130T184500Z-infra-engineer-P15-T49-addendum.md) |
| rag-engineer | COMPLETE | [20261130T184500Z-rag-engineer-P15-T47-R3.md](20261130T184500Z-rag-engineer-P15-T47-R3.md) |
| service-engineer | COMPLETE | [20261130T185000Z-service-engineer-P15-T50.md](20261130T185000Z-service-engineer-P15-T50.md) |
| experiment-engineer | COMPLETE | [20261130T185500Z-experiment-engineer-P15-T51.md](20261130T185500Z-experiment-engineer-P15-T51.md) |
| experiment-engineer | COMPLETE | [20261130T190000Z-experiment-engineer-P15-T51-addendum.md](20261130T190000Z-experiment-engineer-P15-T51-addendum.md) |
| infra-engineer | not stated | [20261130T190000Z-infra-engineer-P15-T52-gate-delta.md](20261130T190000Z-infra-engineer-P15-T52-gate-delta.md) |
| infra-engineer | COMPLETE | [20261130T190000Z-infra-engineer-P15-T52.md](20261130T190000Z-infra-engineer-P15-T52.md) |
| infra-engineer | not stated | [20261130T190500Z-infra-engineer-P15-T53-gate-delta.md](20261130T190500Z-infra-engineer-P15-T53-gate-delta.md) |
| infra-engineer | COMPLETE | [20261130T190500Z-infra-engineer-P15-T53.md](20261130T190500Z-infra-engineer-P15-T53.md) |
| build-engineer | COMPLETE | [20261130T191500Z-build-engineer-P15-T54.md](20261130T191500Z-build-engineer-P15-T54.md) |
| infra-engineer | not stated | [20261130T191500Z-infra-engineer-P15-T55-gate-image-z.md](20261130T191500Z-infra-engineer-P15-T55-gate-image-z.md) |
| infra-engineer | COMPLETE (ready; the release plan waits  | [20261130T191500Z-infra-engineer-P15-T55.md](20261130T191500Z-infra-engineer-P15-T55.md) |
| deploy-engineer | COMPLETE | [20261130T192000Z-deploy-engineer-P15-D-IMGZ.md](20261130T192000Z-deploy-engineer-P15-D-IMGZ.md) |
| infra-engineer | not stated | [20261130T192500Z-infra-engineer-P15-T56-gate-sign2.md](20261130T192500Z-infra-engineer-P15-T56-gate-sign2.md) |
| infra-engineer | COMPLETE | [20261130T192500Z-infra-engineer-P15-T56.md](20261130T192500Z-infra-engineer-P15-T56.md) |
| deploy-engineer | BLOCKED-ON | [20261130T193000Z-deploy-engineer-P15-D-REL.md](20261130T193000Z-deploy-engineer-P15-D-REL.md) |
| infra-engineer | not stated | [20261130T193000Z-infra-engineer-P15-T57-gate-sign3.md](20261130T193000Z-infra-engineer-P15-T57-gate-sign3.md) |
| infra-engineer | COMPLETE (prepared; the retire plan wait | [20261130T193000Z-infra-engineer-P15-T57.md](20261130T193000Z-infra-engineer-P15-T57.md) |
| experiment-engineer | BLOCKED-ON | [20261130T193500Z-experiment-engineer-P15-T58.md](20261130T193500Z-experiment-engineer-P15-T58.md) |
| deploy-engineer | BLOCKED-ON | [20261130T194000Z-deploy-engineer-P15-D-REL-R1.md](20261130T194000Z-deploy-engineer-P15-D-REL-R1.md) |
| infra-engineer | BLOCKED-ON | [20261130T194500Z-infra-engineer-P15-T59.md](20261130T194500Z-infra-engineer-P15-T59.md) |
| infra-engineer | COMPLETE | [20261130T195000Z-infra-engineer-P15-T60.md](20261130T195000Z-infra-engineer-P15-T60.md) |
| build-engineer | COMPLETE | [20261130T195500Z-build-engineer-P15-T61.md](20261130T195500Z-build-engineer-P15-T61.md) |
| infra-engineer | not stated | [20261130T195500Z-infra-engineer-P15-T62-gate-sign1-z2.md](20261130T195500Z-infra-engineer-P15-T62-gate-sign1-z2.md) |
| infra-engineer | not stated | [20261130T195500Z-infra-engineer-P15-T62-gate-sign3-z2.md](20261130T195500Z-infra-engineer-P15-T62-gate-sign3-z2.md) |
| infra-engineer | COMPLETE (prepared; the release plan wai | [20261130T195500Z-infra-engineer-P15-T62.md](20261130T195500Z-infra-engineer-P15-T62.md) |
| deploy-engineer | COMPLETE | [20261130T200000Z-deploy-engineer-P15-D-IMGZ2.md](20261130T200000Z-deploy-engineer-P15-D-IMGZ2.md) |
| infra-engineer | COMPLETE | [20261130T200500Z-infra-engineer-P15-T63.md](20261130T200500Z-infra-engineer-P15-T63.md) |
| deploy-engineer | FAILED | [20261130T201500Z-deploy-engineer-P15-D-READY.md](20261130T201500Z-deploy-engineer-P15-D-READY.md) |
| infra-engineer | BLOCKED-ON | [20261130T201500Z-infra-engineer-P15-T65.md](20261130T201500Z-infra-engineer-P15-T65.md) |
| incident-responder | not stated | [20261130T202000Z-incident-responder-P15-INC1-diagnosis.md](20261130T202000Z-incident-responder-P15-INC1-diagnosis.md) |
| incident-responder | BLOCKED-ON | [20261130T202000Z-incident-responder-P15-INC1.md](20261130T202000Z-incident-responder-P15-INC1.md) |
| infra-engineer | BLOCKED-ON | [20261130T202500Z-infra-engineer-P15-T66.md](20261130T202500Z-infra-engineer-P15-T66.md) |
| infra-engineer | BLOCKED-ON (unchanged) | [20261130T203000Z-infra-engineer-P15-T66-addendum.md](20261130T203000Z-infra-engineer-P15-T66-addendum.md) |
| deploy-engineer | COMPLETE | [20261130T203500Z-deploy-engineer-P15-D-READ2.md](20261130T203500Z-deploy-engineer-P15-D-READ2.md) |
| infra-engineer | BLOCKED-ON | [20261130T203500Z-infra-engineer-P15-T69.md](20261130T203500Z-infra-engineer-P15-T69.md) |
| rag-engineer | COMPLETE | [20261130T203500Z-rag-engineer-P15-T67.md](20261130T203500Z-rag-engineer-P15-T67.md) |
| service-engineer | COMPLETE | [20261130T203500Z-service-engineer-P15-T68.md](20261130T203500Z-service-engineer-P15-T68.md) |
| incident-responder | not stated | [20261130T204000Z-incident-responder-P15-INC2-keys-and-loader.md](20261130T204000Z-incident-responder-P15-INC2-keys-and-loader.md) |
| incident-responder | BLOCKED-ON | [20261130T204000Z-incident-responder-P15-INC2.md](20261130T204000Z-incident-responder-P15-INC2.md) |
| deploy-engineer | COMPLETE | [20261130T204500Z-deploy-engineer-P15-D-READ3.md](20261130T204500Z-deploy-engineer-P15-D-READ3.md) |
| service-engineer | COMPLETE | [20261130T204500Z-service-engineer-P15-T70.md](20261130T204500Z-service-engineer-P15-T70.md) |
| incident-responder | COMPLETE | [20261130T205000Z-incident-responder-P15-INC3.md](20261130T205000Z-incident-responder-P15-INC3.md) |
| rag-engineer | COMPLETE | [20261130T205000Z-rag-engineer-P15-T71.md](20261130T205000Z-rag-engineer-P15-T71.md) |
| infra-engineer | BLOCKED-ON | [20261130T205500Z-infra-engineer-P15-T73.md](20261130T205500Z-infra-engineer-P15-T73.md) |
| rag-engineer | not stated | [20261130T205500Z-rag-engineer-P15-T71-addendum.md](20261130T205500Z-rag-engineer-P15-T71-addendum.md) |
| storage-engineer | COMPLETE | [20261130T205500Z-storage-engineer-P15-T72.md](20261130T205500Z-storage-engineer-P15-T72.md) |
| rag-engineer | COMPLETE | [20261130T210500Z-rag-engineer-P15-T74.md](20261130T210500Z-rag-engineer-P15-T74.md) |
| spark-engineer | COMPLETE | [20261130T210500Z-spark-engineer-P15-T75.md](20261130T210500Z-spark-engineer-P15-T75.md) |
| infra-engineer | COMPLETE | [20261130T211000Z-infra-engineer-P15-T76.md](20261130T211000Z-infra-engineer-P15-T76.md) |
| rag-engineer | not stated | [20261130T211000Z-rag-engineer-P15-T74-addendum.md](20261130T211000Z-rag-engineer-P15-T74-addendum.md) |
| rag-engineer | COMPLETE | [20261130T211000Z-rag-engineer-P15-T74.md](20261130T211000Z-rag-engineer-P15-T74.md) |
| infra-engineer | BLOCKED-ON | [20261130T211500Z-infra-engineer-P15-T78.md](20261130T211500Z-infra-engineer-P15-T78.md) |
| rag-engineer | COMPLETE | [20261130T211500Z-rag-engineer-P15-T77.md](20261130T211500Z-rag-engineer-P15-T77.md) |
| service-engineer | COMPLETE | [20261130T212000Z-service-engineer-P15-T79.md](20261130T212000Z-service-engineer-P15-T79.md) |
| deploy-engineer | FAILED | [20261130T212500Z-deploy-engineer-P15-D-SMOKE-OFF.md](20261130T212500Z-deploy-engineer-P15-D-SMOKE-OFF.md) |
| storage-engineer | COMPLETE | [20261130T212500Z-storage-engineer-P15-T80.md](20261130T212500Z-storage-engineer-P15-T80.md) |
| service-engineer | COMPLETE | [20261130T213000Z-service-engineer-P15-T81.md](20261130T213000Z-service-engineer-P15-T81.md) |
| rag-engineer | BLOCKED-ON | [20261130T213500Z-rag-engineer-P15-T82.md](20261130T213500Z-rag-engineer-P15-T82.md) |
| infra-engineer | COMPLETE | [20261130T214000Z-infra-engineer-P15-T83.md](20261130T214000Z-infra-engineer-P15-T83.md) |
| build-engineer | COMPLETE | [20261130T220000Z-build-engineer-P15-T84.md](20261130T220000Z-build-engineer-P15-T84.md) |
| infra-engineer | not stated | [20261130T220000Z-infra-engineer-P15-T85-gate-scripts.md](20261130T220000Z-infra-engineer-P15-T85-gate-scripts.md) |
| infra-engineer | COMPLETE (prepared; the release plan wai | [20261130T220000Z-infra-engineer-P15-T85.md](20261130T220000Z-infra-engineer-P15-T85.md) |
| deploy-engineer | COMPLETE | [20261130T220500Z-deploy-engineer-P15-D-IMGZ3.md](20261130T220500Z-deploy-engineer-P15-D-IMGZ3.md) |
| infra-engineer | COMPLETE | [20261130T221000Z-infra-engineer-P15-T86.md](20261130T221000Z-infra-engineer-P15-T86.md) |
| deploy-engineer | COMPLETE | [20261130T221500Z-deploy-engineer-P15-D-READ4.md](20261130T221500Z-deploy-engineer-P15-D-READ4.md) |
| experiment-engineer | COMPLETE | [20261130T221500Z-experiment-engineer-P15-T87.md](20261130T221500Z-experiment-engineer-P15-T87.md) |
| experiment-engineer | BLOCKED-ON | [20261130T222000Z-experiment-engineer-P15-T88.md](20261130T222000Z-experiment-engineer-P15-T88.md) |
| experiment-engineer | COMPLETE | [20261130T222500Z-experiment-engineer-P15-T88-R1.md](20261130T222500Z-experiment-engineer-P15-T88-R1.md) |
| experiment-engineer | FAILED | [20261130T223500Z-experiment-engineer-P15-RUN-I.md](20261130T223500Z-experiment-engineer-P15-RUN-I.md) |
| incident-responder | BLOCKED-ON | [20261130T224000Z-incident-responder-P15-INC4.md](20261130T224000Z-incident-responder-P15-INC4.md) |
| incident-responder | BLOCKED-ON | [20261130T224500Z-incident-responder-P15-INC5.md](20261130T224500Z-incident-responder-P15-INC5.md) |
| incident-responder | BLOCKED-ON | [20261130T225000Z-incident-responder-P15-INC6.md](20261130T225000Z-incident-responder-P15-INC6.md) |
| experiment-engineer | COMPLETE (prepared only; the top-up has  | [20261130T225500Z-experiment-engineer-P15-T89.md](20261130T225500Z-experiment-engineer-P15-T89.md) |
| incident-responder | COMPLETE | [20261130T230000Z-incident-responder-P15-INC7.md](20261130T230000Z-incident-responder-P15-INC7.md) |
| infra-engineer | BLOCKED-ON | [20261130T233000Z-infra-engineer-P15-T90.md](20261130T233000Z-infra-engineer-P15-T90.md) |
