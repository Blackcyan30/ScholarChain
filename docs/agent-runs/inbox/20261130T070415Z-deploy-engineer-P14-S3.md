HARNESS: claude-code
MODEL: claude-opus-5-5 (Claude Code `opus`, effort per work order)

STATUS: FAILED
OWNER: deploy-engineer
WORK ORDER: P14-S3, gate C sheet sections 8 and 9.
FILES CREATED: in `target/deploy-engineer/p14/`: `hadoop-run-bcafbc8.json` (receipt),
`hadoop-run-bcafbc8.log`, `p15-fetch-100k-1.log`, `p14-hadoop-1-execution-history.json`.
FILES MODIFIED: none
COMMANDS RUN: S3 preflight; `run-bounded-pipeline.sh` and `run-corpus-fetch.sh` (section 8);
read-only reads (execution history, EMR, CodeBuild, NAT); `sbt check` in t1.
TEST RESULTS: `sbt check` - fail: `scalafmt: 1 files must be formatted (modules/spark)`.
Files: `SparkExportMain.scala` and `SparkExportSuite.scala`, both edited mid-run by another
agent and not by me.
VALIDATION RESULTS:
- Preflight: main bd0fa86 adds only the two S3 lines; REL clean at bcafbc8 before and after.
- Run p14-hadoop-1: exit 1, `FAILED`, error `PipelineFailedAfterTermination`, 01:01:13 to
  01:03:33 -06:00, on version `:2`.
- Cluster j-00956921DRGBBL6MPZHJ: `TERMINATED_WITH_ERRORS VALIDATION_ERROR EMR service role
  arn:aws:iam::762197749394:role/scholarchain-course-emr-service is invalid`, 0 instance hours.
- Receipt SHA-256 81ef78491c3c231387e2a8aaab91ae01f13e401e4073b512ec4929e89410baea.
- Fetch p15-fetch-100k-1: exit 0, `VERIFIED p15-fetch-100k-1 integrated-100k bcafbc8... 102000
  71036857 5696daa8b0a29fb687ec9f9ee8d7f293ffdaed6c7d7cb27d854c133bb2e1b34b`.
- Fetch: one build, `SUCCEEDED`, 20 s; xmlKey
  `dblp-subset/snapshot_date=2026-11-01/integrated-100k/dblp-2026-11-01.integrated-100k.xml`.
- Cost: EMR 0 instance hours, so both runs together cost under $0.01 plus NAT time.
- No active EMR clusters; NAT nat-06116516f4523961f `available`.
ASSUMPTIONS: none
RISKS: section 9 was skipped (the run did not succeed). There was no retry, no `--resume` and
no rollback, because the C deploy itself verified. The NAT is still running and costs about
$0.045 an hour. Run ID p14-hadoop-1 is used up.
MANUAL ACTION REQUIRED: the human decides on a new run ID and a fix commit.
BLOCKED-ON OWNER: incident-responder (diagnosis), then infra-engineer (EMR service role).
BLOCKED-ON EVIDENCE: `EMR service role arn:aws:iam::762197749394:role/scholarchain-course-emr-service is invalid`
NEXT GATE: a human gate for the fix and a new S3 run ID.
