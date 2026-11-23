# Phase 08 report

Status: local G2, G3 and build repairs are reviewed and committed.
[G3 review](review-g3-reopened-01-report.md) identifies a second-interrupt defect.
P08-B6 and P08-B7 identify the earlier isolation and receipt findings.
The [check evidence](check-evidence.md) distinguishes the 525-pass committed source
check from the 538-pass candidate worktree check.

## Local evidence

The P08-T4 repair report records `source toolchain/env.sh && sbt check` passing 522
tests with no failures and three parked tests ignored.
The later P08-T3 phase gate repair records 524 passed, zero failed and three ignored.
The independent embedding and retrieval contract suite passed four tests with one
parked test ignored.
The offline experiment preflight suite passed 10 tests.
The local RAG and storage scopes received group review approval.
The final review approved unparked Phase 8.

The public contracts and local limitations are in `modules/rag/MODULE.md` and
`modules/storage/MODULE.md`.
Reports and group reviews are filed in this folder.
No live Bedrock or AWS ingestion was run.

## Deferred work

P08-B1 parks the bounded vector ingestion, P08-B2 parks live Bedrock calls and P08-B3
parks real-service reconciliation of unknown or interrupted writes.
P08-B4 parks a denied formatting edit while preserving the original move list.
P08-B6 records the earlier G2 isolation finding and candidate suite and runbook.
The reopened work and later offline checks are recorded in
[check evidence](check-evidence.md#reopened-local-candidates).
The [resumed check](check-evidence.md#resumed-local-check) covers the G3 repair.
The [final check](check-evidence.md#final-receipt-repair-check) covers the final repair.
The [final G3 review](review-g3-reopened-03-report.md) approved the local scope.
The combined gate packet records commands, evidence and decisions.

## Evidence index

Reports, API attachments, offline preparation and group reviews are linked below.
The final review and milestone records are included alongside the owner reports.

- [Evidence 1](20261122T104020Z-documentation-engineer-P08-G4-moves.md)
- [Evidence 2](20261122T104020Z-documentation-engineer-P08-G4.md)
- [Evidence 3](20261122T104103Z-documentation-engineer-P08-B4.md)
- [Evidence 4](20261122T104300Z-test-engineer-P08-T4.md)
- [Evidence 5](20261122T104550Z-test-engineer-P08-T4-addendum.md)
- [Evidence 6](20261122T104717Z-documentation-engineer-P08-T5-draft.md)
- [Evidence 7](20261122T105059Z-storage-engineer-P08-T3-addendum.md)
- [Evidence 8](20261122T105059Z-storage-engineer-P08-T3-api-addendum.md)
- [Evidence 9](20261122T095535Z-documentation-engineer-P08-T1.md)
- [Evidence 10](20261122T095656Z-experiment-engineer-P08-B1.md)
- [Evidence 11](20261122T095746Z-experiment-engineer-P08-B1-addendum.md)
- [Evidence 12](20261122T100252Z-storage-engineer-P08-T3-api.md)
- [Evidence 13](20261122T100311Z-infra-engineer-P08-B1-command.md)
- [Evidence 14](20261122T100311Z-infra-engineer-P08-B1.md)
- [Evidence 15](20261122T100327Z-storage-engineer-P08-T3.md)
- [Evidence 16](20261122T100340Z-rag-engineer-P08-T2-api.md)
- [Evidence 17](20261122T100340Z-rag-engineer-P08-T2.md)
- [Evidence 18](20261122T100429Z-experiment-engineer-P08-B1-addendum.md)
- [Evidence 19](20261122T100557Z-documentation-engineer-P08-api.md)
- [Evidence 20](20261122T101610Z-rag-engineer-P08-T2-addendum.md)
- [Evidence 21](20261122T101610Z-rag-engineer-P08-T2-api-addendum.md)
- [Evidence 22](20261122T101624Z-storage-engineer-P08-T3-addendum.md)
- [Evidence 23](20261122T101624Z-storage-engineer-P08-T3-api-addendum.md)
- [Evidence 24](20261122T101632Z-infra-engineer-P08-B1-addendum.md)
- [Evidence 25](20261122T101848Z-documentation-engineer-P08-api-addendum.md)
- [Evidence 26](20261122T102033Z-documentation-engineer-P08-T1-addendum.md)
- [Evidence 27](20261122T102252Z-storage-engineer-P08-T3-addendum.md)
- [Evidence 28](20261122T102252Z-storage-engineer-P08-T3-api-addendum.md)
- [Evidence 29](20261122T102412Z-rag-engineer-P08-T2-addendum.md)
- [Evidence 30](20261122T102412Z-rag-engineer-P08-T2-api-addendum.md)
- [Evidence 31](20261122T102540Z-documentation-engineer-P08-api-addendum.md)
- [Evidence 32](20261122T102825Z-rag-engineer-P08-T2-addendum.md)
- [Evidence 33](20261122T102825Z-rag-engineer-P08-T2-api-addendum.md)
- [Evidence 34](20261122T103027Z-storage-engineer-P08-T3-addendum.md)
- [Evidence 35](20261122T103027Z-storage-engineer-P08-T3-api-addendum.md)
- [Evidence 36](20261122T103110Z-documentation-engineer-P08-G4.md)
- [Evidence 37](20261122T103418Z-storage-engineer-P08-T3-addendum.md)
- [Evidence 38](20261122T103418Z-storage-engineer-P08-T3-api-addendum.md)
- [Evidence 39](20261122T103745Z-storage-engineer-P08-T3-addendum.md)
- [Evidence 40](review-rag-group-report.md)
- [Evidence 41](review-storage-group-report.md)
- [Final review](review-final-report.md)
- [Gate repair documentation](20261122T105210Z-documentation-engineer-P08-T5-addendum.md)
- [G1 and G4 review](review-g1-g4-report.md)
- [G2 initial review](review-g2-01-report.md)
- [G2 re-review](review-g2-02-report.md)
- [G3 re-review](review-g3-02-report.md)
- [G3 interruption re-review](review-g3-03-report.md)
- [G3 SDK cancellation re-review](review-g3-04-report.md)
- [G3 final re-review](review-g3-05-report.md)

The initial G3 review remains in the local Codex kickoff rollout.
Its exact public final text was not recovered for this record.
