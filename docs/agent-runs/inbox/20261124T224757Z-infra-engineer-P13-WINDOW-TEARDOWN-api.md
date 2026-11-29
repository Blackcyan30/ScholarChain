# Window retirement operator contract

The watcher can start in the reviewed release checkout before any execution is submitted.
It waits for the exact approved launch lease to expire and proves the execution and EMR
cluster are terminal or proves two spaced observations of a fenced launch's absence.
It runs the signed CloudWatch capture, seals the receipt and three dashboard pairs,
publishes to protected S3, verifies archived bytes, and executes the saved plan once.
The ordinary human cleanup command stays separate.

## Plan and start

Retain the release's code, image, workflows, admission lease, DynamoDB, S3, CloudWatch,
and runtime Neptune endpoint and resource-ID pins in the window retirement variables.
For the retirement plan set both `course_retire_nat` and `course_retire_neptune` to true,
set every ECS desired count to zero and retain `course_cleanup_enabled=false`.
The deployment plan must already authorize the ephemeral Neptune deletion waiver and
keep final snapshots enabled with the signed run-specific snapshot name.
Save retirement against the deployed state while the admission lease is still open.
A subsequent state-changing apply can invalidate that saved plan.
Any stateful deletion and budget decision still require live human approval.

Set the shell variables to the reviewed values for the selected release.
The below commands describe the later authorized operation.

```bash
bash scripts/plan.sh --window-retirement --environment course \
  --profile "$course_profile" --account "$course_account" --run-id "$course_run" \
  --launch-by "$course_launch_by" --release "$course_emr_release" \
  --plan "$course_retirement_plan" --backend-config "$course_backend" \
  --var-file "$course_retirement_vars" --cost-usd "$course_retirement_estimate"
```

Inspect the sidecar receipt, starting with the two Neptune resource deletions.
Bind the same plan SHA and backend to the gate below.
Use the offline camera `--hash-definitions` mode to create the map of the three reviewed
CloudWatch definition SHA-256s, then sign the SHA-256 of the complete map file.
Compute the camera's `--approval-digest` with the same account, checkout, Region, run,
capture timestamps, exact workflow version, launch-by and dashboard hashes.
Use `--emr-from-terminal` and add `--load-balancer` only when its suffix is approved.
Choose an interval covering submission through EMR auto-termination, while allowing for
CloudWatch metric delivery latency.
The plan cost estimate includes the signed camera and the retained evidence costs.

After the human approval exists on local `main`, arm the watcher before the approved run.
Keep the release checkout pinned to the approved release commit, which can be older than
the gate-recording commit on `main`.
The watcher needs a writable durable output directory and supervised local process.

```bash
bash scripts/deploy.sh --teardown-window --environment course \
  --profile "$course_profile" --account "$course_account" --run-id "$course_run" \
  --plan "$course_retirement_plan" --backend-config "$course_backend" \
  --dashboard-hashes "$course_dashboard_hashes" --human-gate "$course_gate" \
  --watch-seconds "$course_watch_seconds" --receipt "$course_retirement_receipt"
```

The gate requires one line per field, with the values replaced before recording.
The AWS account is twelve digits, AWS Region is `us-east-2`, and the workflow ARN
includes `stateMachine:scholarchain-course-bounded-pipeline`.
The capture end and the run launch cutoff are both UTC timestamps with second precision.
Allowed outcome values are `succeeded`, `failed`, and `not-started` in a comma-separated
list with no whitespace.

```text
APPROVED-COMMIT: <exact release commit>
APPROVED-ENVIRONMENT: course
BUDGET-REMAINING-USD: <remaining budget>
APPROVED-DASHBOARD-CAPTURE-SHA256: <camera request digest>
APPROVED-WINDOW-ACCOUNT: <account>
APPROVED-WINDOW-PROFILE: <profile>
APPROVED-WINDOW-WRITER-ARN: <exact AWS caller ARN>
APPROVED-WINDOW-RUN-ID: <run ID>
APPROVED-WINDOW-LAUNCH-BY: <launch deadline>
APPROVED-WINDOW-RELEASE-LABEL: <EMR release label>
APPROVED-WINDOW-MACHINE-ARN: <course Step Functions ARN>
APPROVED-WINDOW-MACHINE-VERSION-ARN: <numeric published version ARN>
APPROVED-WINDOW-DEFINITION-SHA256: <published definition digest>
APPROVED-WINDOW-PLAN-SHA256: <retirement saved plan SHA-256>
APPROVED-WINDOW-BACKEND-SHA256: <backend configuration file SHA-256>
APPROVED-WINDOW-BACKEND-BUCKET: <protected state bucket>
APPROVED-WINDOW-BACKEND-STATE-KEY: <protected state object key>
APPROVED-WINDOW-BACKEND-KMS-ARN: <state KMS ARN or none>
APPROVED-WINDOW-ARCHIVE-BUCKET: scholarchain-course-<account>-us-east-2-report
APPROVED-WINDOW-ARCHIVE-PREFIX: windows
APPROVED-WINDOW-ARCHIVE-KMS-ARN: <evidence KMS ARN>
APPROVED-WINDOW-OUTCOMES: succeeded,failed,not-started
APPROVED-WINDOW-WATCH-SECONDS: <bound no greater than 36000>
APPROVED-WINDOW-CAPTURE-START: <UTC start>
APPROVED-WINDOW-CAPTURE-END: <UTC end>
APPROVED-WINDOW-CAPTURE-ALB: <approved app/name/id suffix or none>
APPROVED-WINDOW-DASHBOARD-HASHES-SHA256: <dashboard map file SHA-256>
APPROVED-WINDOW-COST-ESTIMATE-USD: <upper cost estimate>
APPROVED-WINDOW-EXTRA-EVIDENCE-SHA256: <grading selection file SHA-256 or none>
```

## Required grading receipts for successful execution

For a successful full window, use `--extra-evidence-spec` with a gate-bound list of
specific receipts that a separately authorized release-smoke or experiment emits.
Automated producers stage each exact path beneath `scripts/target/staging/<commit>/<run>`
after completing the corresponding check.
Publish each file atomically so the watcher sees a complete receipt.
`release-smoke` uses the repository's `release-live` receipt, including an actual verified
evidence ID, query ID, typed error trace and the reviewed active deployment plan SHA-256.
`experiment-result` uses an actual result JSON with schema version 1, the approved commit,
`environment`, `runId`, `experimentId`, `status` of `succeeded`, UTC `startedAt` and
`finishedAt`, and a nonempty `measurements` object.
The following selection shows both supported receipt types.

```json
{
  "schemaVersion": 1,
  "artifacts": [
    {
      "kind": "release-smoke",
      "path": "grading/deployed-smoke.json",
      "deploymentPlanSha256": "<SHA-256 of the active deployment plan>"
    },
    {
      "kind": "experiment-result",
      "path": "grading/query-load.json",
      "experimentId": "query-load"
    }
  ]
}
```

If a required successful-run file is absent, capture waits within the approved time bound.
A failed or absent workflow uses its verified run receipt and dashboard evidence.
A smoke-only deployment with no published bounded workflow needs a separate proof of
admission closure before this path can cover its teardown.

## Evidence and recovery

The archive is sealed locally in `scripts/target/evidence/<commit>/<run>` and enters S3
at `windows/<commit>/<run>`.
The script checks versioning, create-only and deletion-deny policies, caller identity,
KMS key, expected owner, and the size and full SHA-256 of every uploaded object.
Data files verify before the immutable manifest is published.
The immutable `_retirement-attempt.json` records the before inventory and reserves the
single application of that plan.
The normal receipt beside before and after inventories reaches `VERIFIED` only after
the physical deletions, final Neptune snapshot, zero ECS capacity, retained archive,
dashboard identities and closed launch lease all read back.

If capture, publication or validation fails before the attempt exists, the saved plan is
held and the evidence directory is retained.
Retrying an already stored artifact accepts it only if its full readback matches.
Once an attempt exists, use the same approved arguments with `--reconcile`,
`--watch-seconds 0`, and a fresh receipt path to verify the existing attempt without
S3 writes or Terraform application.
Keep the local sealed archive for that reconciliation.
An uncertain or partial apply requires human review before any replacement plan.
Retained services and snapshots may still accrue fees until physically verified.

Public API references for the remote integrity and image operations are the AWS
[S3 conditional-write rules](https://docs.aws.amazon.com/AmazonS3/latest/userguide/conditional-writes.html),
[CloudWatch widget image CLI](https://docs.aws.amazon.com/cli/latest/reference/cloudwatch/get-metric-widget-image.html),
and [EMR inventory API](https://docs.aws.amazon.com/emr/latest/APIReference/API_ListClusters.html).
