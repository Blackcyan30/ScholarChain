HARNESS: claude-code
MODEL: claude-opus-5-5 (high tier, per work order)

STATUS: BLOCKED-ON
OWNER: incident-responder
WORK ORDER: P15-INC2 (query key grant versus the load reads; loader exit 4 held-unknown)
FILES CREATED: docs/agent-runs/inbox/20261130T204000Z-incident-responder-P15-INC2-keys-and-loader.md
FILES MODIFIED: none
COMMANDS RUN: aws ecs list-tasks (loader family); aws dynamodb describe-table (artifact registry); aws cloudwatch get-metric-statistics AWS/Neptune CPUUtilization and VolumeBytesUsed; local grep and git diff 76b58b1 950e631 on rag.
TEST RESULTS: none
VALIDATION RESULTS:
- No key is denied. The load does 8 GetObject read steps and never lists. Every key is
  granted at runtime_access.tf:32-39.
- The 3 s failure is consistent across all four streams, which points to the S3 client's 3 s
  timeout (ProductionRuntime.scala:106-108, 418-424), likely on the 34 MB index. This is
  unproven, because the reason is dropped at ProductionRuntime.scala:130-131.
- Loader exit 4 `held-unknown` (NeptuneLoadCommand.scala:159): the submit was ambiguous
  (Neptune.scala:270-282). It is not a refusal or a wait timeout.
- Neptune CPU rose from 27% to 65% after the task stopped, so a bulk load is probably running.
- Details: companion file.
ASSUMPTIONS: The CPU rise is the bulk load; only the Neptune `/loader` status can confirm it.
RISKS: A loader rerun returns `held-unknown` again. Clearing the ledger row before knowing
whether a load exists could cause a duplicate load. I took no actions.
MANUAL ACTION REQUIRED: The human (or a one-off task in the VPC) reads `neptunedata
list-loader-jobs` and `get-loader-job-status`. The human then decides on the `Unknown`
ledger row.
BLOCKED-ON OWNER: service-engineer (reason logging and the S3 timeout for the startup load); human (loader status, ledger row)
BLOCKED-ON EVIDENCE: "not authorized to perform: dynamodb:Scan on resource: arn:aws:dynamodb:us-east-2:762197749394:table/scholarchain-course-artifact-registry"
NEXT GATE: The human gets the loader job status, then decides on the query fix release.
