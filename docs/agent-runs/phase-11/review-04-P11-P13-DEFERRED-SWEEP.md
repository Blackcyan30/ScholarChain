HARNESS: claude-code
MODEL: opus (claude-opus-5-5), high tier

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P11-P13-DEFERRED-SWEEP
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: git diff -- scripts; the new tests run against the HEAD module in memory (5 failures, so the tests fail first); the full unittest suite; bash -n scripts/plan.sh; course_cleanup_plan --help (offline)
TEST RESULTS: `SC_TERRAFORM=... SC_RUN_SPARK_REPLAY=0 python3 -B -m unittest discover -s scripts/tests` - Ran 420, OK (skipped=3)
VALIDATION RESULTS: `bash -n scripts/plan.sh` - pass. APPROVE.
Item table: P11-D1 AGREE (cli:509, tested). P11-D2 AGREE. P11-D3 AGREE. P11-D4 AGREE. P13-D1 AGREE (contract:51-53, `_STAMP` :83). P13-D2 AGREE (seal only after the outcome plus capture end, :943-953). P13-D3 AGREE. P13-D4 AGREE. P13-D5 AGREE (the diff removes only the step 6 clause, with no new contradiction).
Findings, both NEW, MINOR, owner infra-engineer:
1. course_cleanup_plan.py:206-213. The help says to run from the repository root, but `-chdir` resolves relative `-var-file`, `-out` and `-backend-config` paths against the course root. Impact: a file-not-found error. No cost.
2. course_cleanup_plan.py:55. `any()` counts retire_neptune when only `course_unlock_neptune_deletion = true` is set. Impact: the receipt over-reports. Nothing reads that field; `deletions` stays correct.
Probes that held: an unknown action is refused; Ctrl-C cleans up; archive, KMS and backend refusals pass; cleanup.sh unchanged; the help commands are placeholders that cannot run as written, and apply is described in prose only.
ASSUMPTIONS: none
RISKS: did not review core.planned_deletions, the apply path, live Terraform behavior or P13-D6 to D9; untracked scripts/tests/__pycache__/
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: human gate
