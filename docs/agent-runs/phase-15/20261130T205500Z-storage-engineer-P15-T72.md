HARNESS: claude-code
MODEL: sonnet (Sonnet 5.5), standard tier

STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: P15-T72, read-only analysis of the Unknown Neptune claim for run c328ffc9a8715ef1457d82ae4bd7c4fb

FILES CREATED: this report only
FILES MODIFIED: none
COMMANDS RUN: grep and sed reads only; nothing against AWS.
TEST RESULTS: not run (no source change)
VALIDATION RESULTS: n/a

## 1. Reconciling an Unknown claim: there is no code path
- The ledger treats Unknown as terminal. `DynamoSubmissionLedger.scala:24-39` (`acquire`) re-acquires a claim only when its state is Unsent (line 36). `claimState` (line 49-54) maps Unknown to `Claim.Unknown`, and `Neptune.scala:253` turns it into `SubmitOutcome.Unknown`.
- `SparkNeptuneLoad.advance` (SparkNeptuneLoad.scala:61-73) returns `Held(Unknown)` before any status call (line 69 `case held => Held(held)`).
- `settle` (DynamoSubmissionLedger.scala:77-92) only allows Claimed to a terminal state; Submitted to Unknown is a no-op, and Unknown to anything else throws "already settled".
- The ledger record for Unknown has `loadId = None` (line 29; invariant at line 118: loadId present only when Submitted). So there is nothing to pass to `getLoaderJobStatus`.
- No code lists loader jobs. The only status call is `SparkNeptuneLoad.readStatus` (line 79), which needs a load ID from a Submitted record.
- Minimal legitimate path that cannot double load (needs a code change, not done, not in this order):
  (a) A read-only `neptune-load-status` mode in NeptuneLoadCommand (Main.scala:12 dispatches on args.head) that calls Neptune `GET /loader` (list) and `GET /loader/{id}` and prints, per job, loadId, fullUri, status and counters, and writes nothing. It matches jobs by `fullUri == manifest.artifactUri`.
  (b) A ledger method that settles Unknown to Submitted(loadId) only when a job with that exact `fullUri` exists, so the existing `readStatus` verification runs. If no job exists, it settles Unknown to Unsent (the state `acquire` already re-acquires), recording the evidence (list result with timestamp) in the run report.
  (c) Without (b), a human can write the Unsent state only by an ad hoc DynamoDB write, which the rules forbid for agents. The human or deploy-engineer should run the status mode; I do not delete or repair the row.
- Honest caveat on the flat VolumeBytesUsed: it is not proof that no job ran. A job may be queued or have loaded nothing, and Neptune volume grows in large steps. Only the loader job list is proof.

## 2. Checking read-only right now
- The only in-VPC command is `neptune-load` (NeptuneLoadCommand.scala:13 in Main.scala); it submits (NEW mode) and has no status or list mode. Do not run it: it stops at the Unknown claim (exit 4, as seen), but it is not a status check.
- IAM blocks a list even from a new mode: loader role grants only `neptune-db:StartLoaderJob` and `neptune-db:GetLoaderJobStatus` (infra/terraform/environments/course/neptune_loader.tf:197, data_access.tf:323). Listing loader jobs needs `neptune-db:ListLoaderJobs`, granted nowhere; the runtime role is `ReadDataViaQuery` OpenCypher only (runtime_access.tf:148). `GetLoaderJobStatus` needs a load ID, which the Unknown claim does not have.
- So the answer is: no existing path. The human needs a one-off ECS task or an in-VPC shell with a role that has ListLoaderJobs and GetLoaderJobStatus, or a new status mode plus an IAM line from infra-engineer. Neptune console and CloudWatch cannot list loader jobs. CloudWatch `LoaderRequests` or similar metrics cannot be assumed.

## 3. Would a rerun after the client-timeout fix be refused
Yes. A rerun reaches `ledger.reserve` (Neptune.scala:250), finds the Unknown row and returns `Held(Unknown)` (exit 4, "held-unknown") without any SDK call. The timeout fix alone does not help.
Exact preconditions to clear it:
1. A reconcile step (see 1) has recorded evidence about the real Neptune state for `fullUri` = this run's Neptune artifact URI: either no job (then Unknown becomes Unsent) or a job (then Submitted with its load ID, and the loader reports its status).
2. Or the human deletes or replaces the DynamoDB claim row (key version `neptune-load-submission-v1`, cluster ledger prefix from NeptuneLoadConfig.scala:26). Agents never do this.
3. Same manifest only: a changed manifest returns Conflict (DynamoSubmissionLedger.scala:45), not a fresh claim.
After that, the rerun needs the longer client timeouts (NeptuneLoadCommand.scala:77-82) and the cap fix (P15-T44) in the loader image.

ASSUMPTIONS: the Unknown row has no load ID (per the invariant); the ECS task used the P15-T44 caps.
RISKS: if the ambiguous submit actually reached Neptune, a job may exist; a rerun that skips the check risks a duplicate load (Neptune upserts the same IDs, but I do not rely on that).
MANUAL ACTION REQUIRED: human decision: approve a status mode plus a ListLoaderJobs grant, or run a one-off in-VPC check.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: the Neptune loader job list for the run's URI
NEXT GATE: orchestrator decides: storage-engineer adds the read-only status mode and reconcile method; infra-engineer adds `neptune-db:ListLoaderJobs` to the loader role; deploy-engineer runs it.
