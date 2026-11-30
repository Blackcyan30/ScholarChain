HARNESS: claude-code
MODEL: claude-haiku-5-5 (mechanical task, standard tier)

STATUS: BLOCKED-ON
OWNER: experiment-engineer
WORK ORDER: P15-T34

FILES CREATED: experiments/phase15-course/approved-draft/p15-spark-100k-2.json
FILES MODIFIED: experiments/phase15-course/approved-draft/p15-ingest-100k-1.json

COMMANDS RUN:
python3 -B experiments/phase15-course/validate_drafts.py;
python3 -B json.load on both drafts; course_experiment.validate and
course_window.validate (python3 -B, offline, no sbt, no AWS).

TEST RESULTS:
- validate_drafts.py - PASS ("Validated 7 DRAFT manifests"). It reads only the seven
  Plan A files, not approved-draft/, so it checks neither draft.
- json.load p15-spark-100k-2.json and p15-ingest-100k-1.json - JSON OK both.

VALIDATION RESULTS:
- course_experiment.validate, p15-spark-100k-1.final.json - PASS.
- course_experiment.validate, p15-spark-100k-2.json as written - FAIL
  "expected an approved stage manifest version 1" (state DRAFT, by design).
- course_experiment.validate, spark-2 in memory with state APPROVED and the
  6cc9ff commit - PASS. The limits rule accepts pollSeconds 10080.
- course_window.validate, committed ingest draft - FAIL "invalid window account,
  profile, environment, region, run or commit" (placeholders, as before).
- course_window.validate, new ingest draft - FAIL "unexpected window manifest fields".
  The validator rejects the fields I added: top-level expectedDurationMinutes,
  ingestion.scaling.regions and ingestion.scaling.requestsPerMinutePerRegion.
  Stopped here per the work order; no validator edited.

ASSUMPTIONS:
- Spark-2 keeps run 1's dataset.inputSha256 (56e3...), per "same j09 SHAs".
- pollSeconds is 10080 (workflow + 480), since the stage rule needs workflow <= poll.
- State is DRAFT in both files, because the approval belongs to the human.
- minCapacity is 0, from T32-R1 ("scales 0 to 4").

RISKS:
- Spark-2 planSha256 and deploymentReceiptSha256 are run 1's values for 6cc9ff.
  They must be replaced at the deploy of X, or the draft cannot run.
- Executor shape is not in the manifest, because the stage schema rejects unknown
  keys. It is bound by planSha256. emr.tf:291-292 matches the order (4, 2304m, client,
  driver 3g, AM 512m).
- Ingest draft is not valid until the window schema gains the three fields.
- Ingest placeholders (commit, receipt, prefix, prior counts) are unchanged.
- Nothing committed, applied or run.

MANUAL ACTION REQUIRED: Human decides the window schema names, then signs spark-2.

BLOCKED-ON OWNER: infra-engineer (owner of scripts/lib/course_window.py; to confirm
against docs/agents.md section 2, not read in this run).
BLOCKED-ON EVIDENCE: "OperationError unexpected window manifest fields" from
course_window.validate on p15-ingest-100k-1.json.
NEXT GATE: Schema names for regions, rpm per region and expected duration, then
re-validation.
