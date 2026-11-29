# Phase 5 local gate held at the C24 checkpoint

1. Approve the reviewed local Phase 5 scope with the recorded gold-set limits.
2. Authorize landing only the P10-T7 explain-timeout repair before the Phase 5 commit.

Reply in chat. The C21 brief was sent and saved in Obsidian at 04:22 CST.
Phase 5 gate files follow a passing shared check and a Phase 5 commit for review.
[Brief copy][brief].

## Resume condition

Once both decisions arrive, route the targeted timeout repair to service-engineer.
An observed dependency timeout must count exactly once before the caller gets 504.
Cancellation alone remains neutral. [P10-T7 checkpoint][service].
Obtain fresh review and a passing queued full check on the actual Track 1 tree.
The check must renew the shared test marker.
The orchestrator lands the targeted repair first and then the separate Phase 5 commit.
Spark pin preflight proceeds in scratch while the decision is pending.
After Phase 5, verify and commit the Spark pin, then finish the remaining service
and cleanup work, verify the EMR driver, run Phase 11 and prepare the priced AWS plan.
[C24 brief][brief] and [Spark pin preflight][spark].

## Commit and test state

Clean `main` is at `4c6e71220b8159d4914f2cf28b2077f0638caff3`.
It contains the human gate records for Phases 4, 6, 9, 10 and 12.
Track 1 is at `a765743ea13a4a6f86656642d7ff299f50a81f25` and has diverged from `main`.
The Phase 5 audit edits are in four worktree files alongside the preserved drafts.
Phase 5 approval and its source commit are pending. [C24 brief][brief].

The sole failure in both exact queued Track 1 checks was
`PackagedStartupSuite.scala:232`.
The fourth explain request produced `(504, 8)` instead of `(503, 6)`.
Each pair is the HTTP status and the cumulative DynamoDB evidence-read count.
The shared marker predates the source edits. [Exact check addendum][aggregate]
and [latest JUnit reports][exact-junit].

The scoped queue ran the aggregate and assembly on the Track 1 snapshot and the exact
Phase 5 edits, with only service source and unit-test trees restored to `5512f0e`.
It passed 1,382 tests, ignored three, assembled entity resolution and renewed its
isolated marker. [Scoped module][scoped-modules] and [contract JUnit][scoped-junit]
report trees, [isolated marker][scoped-marker].
The [assembly][jar] had SHA-256
`d94179912f319c731b9411f6e2743a311c9c5055e45d35d31d411b6125353595`.

## Phase 5 evidence and limits

- P05-B7 received fresh reviewer APPROVE for local scope.
  Both CLIs now accept a valid explicit `candidates` file beside `_SUCCESS`.
  Review passed all six spec gate lines, covering supported identifier conflicts,
  model abstention, provenance, human labels, separate metrics and label isolation.
  [Assignment gate][spec], [earlier reproduction][candidate] and [brief][brief].
- That review raised a major optional P05-B4 audit finding.
  The repair distinguishes a skipped adjudication call from a transport failure.
  The regression run had five passes and one failure before the repair.
  All 56 entity-resolution tests then passed and C22 scoped re-review approved.
  The exact Track 1 gate remains open. [Owner report][audit] and [brief][brief].
- The replay matched the 200-pair reviewed cohort and all 72 predictions byte for
  byte, with 47 accepted, 13 conflicts, 12 unresolved and zero rejected.
  Researcher precision was 47/47, recall 47/51 and F1 95.9%.
  All 100 reviewed work pairs were distinct and none had an accepted prediction.
  Work precision, recall and F1 are undefined.
  The 11 supplement labels stayed outside the cohort by prior decision.
  [Metrics][evaluation], [cohort][cohort], [predictions][predictions] and
  [replay summary][replay-summary].
- P05-B1 preserves the historical boundary around direct J04 conflict-only ingest.
  J04 retains those conflicts upstream and the local gate covers supported batch
  inputs. Live Bedrock remains unverified. [P05-B1 evidence][j04] and [brief][brief].

## Step 5 read-only checks

The orchestrator recorded successful JDK `javap` and workflow `git apply --check`
probes. The read-only Git `core.hooksPath` check was allowed and found it unset.
These checks leave the pending patch and Git configuration in place.
The original optional invocations were unavailable for replay here.
[Prior workflow record][workflow] and [prior JDK probe record][jdk].

The plan, deploy, rollback, bounded-pipeline and smoke-test wrappers printed Bash help.
Each has tracked mode `100644`. [Wrapper sources][wrappers].
Cleanup passed a syntax check only. The mocked Phase 12 ops suite passed 22/22.
Actual cleanup is human-only and the raw credential environment packaged probe
remains forbidden. [Mocked ops report][ops] and [cleanup boundary][cleanup].

[brief]: ../../../target/c24-phase5-brief.md
[service]: ../inbox/20261124T033710Z-service-engineer-P10-T7.md
[aggregate]: ../inbox/20261124T101519Z-entity-resolution-engineer-P05-B4-audit-addendum.md
[exact-junit]: ../../../modules/services/target/test-reports/
[scoped-modules]: ../../../target/c24-p05-aggregate/modules/
[scoped-junit]: ../../../target/c24-p05-aggregate/target/tests/
[scoped-marker]: ../../../target/c24-p05-aggregate/.claude/.last-test-run
[jar]: ../../../target/c24-p05-aggregate/target/jobs/entityResolution-0.1.0-SNAPSHOT.jar
[spec]: ../../spec/assignment.md#phase-5-implement-entity-resolution
[candidate]: run-log-codex-p05-b7.md
[audit]: ../inbox/20261124T101124Z-entity-resolution-engineer-P05-B4-audit.md
[evaluation]: ../../../modules/entity-resolution/evaluation/p05-b5-reviewed-evaluation.md
[cohort]: ../../../target/c24-p05-b7-audit-cohort.jsonl
[predictions]: ../../../target/c24-p05-b7-audit-batch/predictions.jsonl
[replay-summary]: ../../../target/c24-p05-b7-audit-batch/summary.json
[j04]: 20261122T151018Z-entity-resolution-engineer-P05-T4+T5-evidence.md
[workflow]: ../inbox/20261124T022706Z-infra-engineer-P06-B2.md
[jdk]: ../inbox/20261124T025354Z-build-engineer-P06-B2-timeouts.md
[ops]: ../inbox/20261123T174144Z-infra-engineer-P12-T4-smoke-repair.md
[cleanup]: ../phase-06/gate-packet-p06-b2-resume.md#parked-operations-and-owners
[spark]: ../inbox/20261124T102523Z-dependency-updater-C24-STEP7.md
[wrappers]: ../../../scripts/
