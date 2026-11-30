HARNESS: claude-code
MODEL: claude-opus-5-5 (high tier, per work order)

STATUS: BLOCKED-ON
OWNER: incident-responder
WORK ORDER: P15-INC4 (loader:3 exit 4 held-unknown again, task 4fb0d548)
FILES CREATED: none besides this report
FILES MODIFIED: none
COMMANDS RUN:
- aws ecs: describe-tasks, describe-task-definition (loader:3, max-seconds env only), describe-services.
- aws logs describe-log-streams; aws cloudwatch get-metric-statistics for Neptune CPU and volume.
- aws neptune describe-db-clusters; aws ec2 describe-security-groups.
- git show 8aa7b9e; python3 -B read of the receipt.
TEST RESULTS: none
VALIDATION RESULTS:
- Cause: the loader never sent the job to Neptune, so the 60 s timeout never came into play.
  - The ledger row from the first run (0d1e6718, 18:55Z) is still `Unknown`.
  - Its key is the same for both runs: the same cluster, the same manifest (NeptuneLoadConfig.scala:33).
  - After verification, `ledger.reserve` finds that row and returns `Claim.Unknown` (DynamoSubmissionLedger.scala:35-47; Neptune.scala:250-253).
  - The loader then exits with `held-unknown`, code 4 (NeptuneLoadCommand.scala:169).
- The 60 s path was active: MAX_SECONDS is 1200, not the 35 s sample bound, so Neptune calls get 60 s / 59 s (NeptuneLoadConfig.scala:29-30, used at NeptuneLoadCommand.scala:139-140).
- Timing:
  - Task ran 20:15:38Z to 20:20:04Z.
  - Its only log line (the outcome) is at 20:19:39.7Z, 4m01s after start.
  - The first run took 3m50s; the 11 s difference rules out a 60 s wait.
- Network was not the problem; no POST was sent. Neptune's security group allows 8182 from three groups. I did not confirm the loader's group: its ENI was already deleted.
- Neptune activity, mixed signals:
  - CPU max: 65% (19:00Z), 64% (19:45Z), 100% (20:00Z), 50% (20:15Z).
  - VolumeBytesUsed stays flat at 136.7 to 139.9 MB.
  - Whether the first job runs or completed is unknown until the `/loader` status is read.
ASSUMPTIONS: The ledger row is `Unknown`. I could not read it: dynamodb:Scan was denied earlier.
RISKS: Clearing the row while the first job is still active could cause a duplicate load. I took no actions.
MANUAL ACTION REQUIRED: The human, from inside the VPC, reads `neptunedata list-loader-jobs` and `get-loader-job-status`, then decides how to settle the `Unknown` row:
- If the job is LOAD_COMPLETED: record it as submitted with its load ID.
- If the job is absent: release the row.
The smallest code fix is in the next gate.
BLOCKED-ON OWNER: human (loader status, ledger decision); service-engineer (reconcile code)
BLOCKED-ON EVIDENCE: receipt outcome `held-unknown`, exit 4, 20:19:39.7Z after 4m01s
NEXT GATE: service-engineer: on `Claim.Unknown`, reconcile against `GET /loader` (one job for this source becomes pending or verified; none releases the row), with a feature test.
