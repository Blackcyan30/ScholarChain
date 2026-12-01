HARNESS: claude-code
MODEL: claude-opus-5-5 (high tier, per work order)

STATUS: COMPLETE
OWNER: incident-responder
WORK ORDER: P15-INC3 (loader submit timeouts; source only, no AWS calls)
FILES CREATED: none besides this report
FILES MODIFIED: none
COMMANDS RUN: grep and sed on modules/services and modules/storage at 950e631; grep on the release tfvars
TEST RESULTS: none
VALIDATION RESULTS:
- Neptune client: apiCallTimeout 4 s, apiCallAttemptTimeout 3 s, 1 attempt (NeptuneLoadCommand.scala:77-82, applied at :113-122).
  These values are fixed; unlike S3 they do not scale with maxSeconds.
- Submit: one `startLoaderJob` POST (Neptune.scala:140-150).
  Any NonFatal error after the POST, including an SDK attempt timeout, sets the ledger to `Unknown` (Neptune.scala:266-282).
  Result: `held-unknown`, exit 4 (NeptuneLoadCommand.scala:159).
- Answer: yes. If Neptune takes more than 3 s to acknowledge, the client aborts after the request is sent, so Neptune may have accepted the job.
  The CPU rise after 18:55Z fits that.
  This is the same pattern as the query's 3 s S3 client: limits sized for samples.
- S3 verify path: 120 s per call, 119 s per attempt, because tfvars sets load_max_seconds 1200 (NeptuneLoadConfig.scala:19-24, :33).
  Verification passed. Not a cause.
- DynamoDB ledger client: also 4 s / 3 s (NeptuneLoadCommand.scala:102-112). Single-item writes, low risk.
ASSUMPTIONS: The submit timed out; the acknowledgement was not malformed (LoaderResponses, NeptuneLoadCommand.scala:211-221). Not proven without the loader status.
RISKS: Even with the fix, the next run will hit the `Unknown` ledger row and return `held-unknown` again (Neptune.scala:253). The code has no reconcile path.
MANUAL ACTION REQUIRED: Before the next run, the human reads GET /loader for this cluster and decides on the `Unknown` ledger row (data repair). No rerun today.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: service-engineer fix:
- Give the Neptune client a longer timeout for non-sample runs, scaled like s3CallSeconds (e.g. 60 s per call, 59 s per attempt, still 1 attempt), within maxSeconds.
- Optional, same change: the DynamoDB ledger client too.
- Add a feature test in which a slow loader fixture acknowledges after 5 s and the result is `pending`.
