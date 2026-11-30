HARNESS: claude-code
MODEL: claude-haiku-5-5 (mechanical task, standard tier)

STATUS: BLOCKED-ON
OWNER: experiment-engineer
WORK ORDER: P15-T58 (finalize ingest draft for the Z release)

FILES CREATED: none
FILES MODIFIED: experiments/phase15-course/approved-draft/p15-ingest-100k-1.json

COMMANDS RUN:
- python3 -B -c "... course_window.validate ..." (read-only, file)
- python3 -B -c "... course_window.validate ..." (in memory, state set to APPROVED)
- shasum -a 256 on the ingest draft

TEST RESULTS: none (no sbt, no writes on main).

VALIDATION RESULTS:
- course_window.validate, p15-ingest-100k-1.json - FAIL
  "OperationError expected an approved window manifest version 1 for its experiment"
  (state DRAFT, by design until the human signs).
- In memory with state APPROVED - FAIL
  "OperationError window time, sampling or cost limit is outside the supported bounds".
  Same require as the earlier receipt check; the receipt is still a placeholder.
- Manifest SHA-256 (DRAFT file) - ac4377487765ab2c4f0cf288fa7e4043607e9d7c7484afccd548cd639ee2b9eb

Set in the file: commit c96434326a799c638c019ce27231ca2659604d6e; prefix
pipeline-work/p15-spark-100k-2/spark/run_id=c328ffc9a8715ef1457d82ae4bd7c4fb/window=1989-2026;
loadManifestsSha256 9f2059e3...98fee (from the T57 report); maxMessages 16;
expectedFirstWrites 10500; minChunks 10000; maxChunks 10500; limits 6600 s and "1.95";
scaling 1, true, 0, 4; drainSamples 3 (unchanged).

ASSUMPTIONS:
- The release is not yet applied, so the priors were left as placeholders.
- pollSeconds stays 30, which is within the window bounds of 10 to 300 s.
- state stays DRAFT; the approval is the human's.

RISKS:
- deploymentReceiptSha256 is still a placeholder. The coordinator's list did not
  include its value, and the T57 report names only the source (the release READY receipt).
- priorVectors and priorDeadLetters are placeholders until the release is applied and
  the read-only reads are done.

MANUAL ACTION REQUIRED: none beyond the release apply and the receipt value.

BLOCKED-ON OWNER: deploy-engineer (the release READY receipt hash), or the coordinator to supply it.
BLOCKED-ON EVIDENCE: the in-memory check result above; no receipt value was given to me.
NEXT GATE: release applied, then priors read, receipt hash filled, then the state is signed.
