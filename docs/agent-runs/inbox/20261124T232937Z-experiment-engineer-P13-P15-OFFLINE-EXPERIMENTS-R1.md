HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P13-P15-OFFLINE-EXPERIMENTS R1
FILES CREATED: `experiments/phase15-course/test_validate_drafts.py` and this addendum.
FILES MODIFIED: The phase15-course README, C and F drafts, and `validate_drafts.py`.
COMMANDS RUN: Python draft validation and unittest discovery, awk, Git diff.
TEST RESULTS: `python3 -B -m unittest discover -s experiments/phase15-course` ran
seven tests. Red had six failures and two subtest errors. Green passed all seven.
Red reproduced 10-hour B EMR, 1,000 C workers, missing B capacity evidence,
populated D cohort digest, unknown commands, and absent fresh C/F publication rules.
Green also rejects changed instance, request, metric, and recovered-write limits.
VALIDATION RESULTS: The draft validator, 90-column check, and scoped diff check pass.
C/F reuse input cohorts with fresh publication identities and preserved lineage.
C expects 1,000 confirmed first writes apart from skips. F expects one recovered
write and zero extra writes on replay. All draft bindings and observations stay empty.
ASSUMPTIONS: Fresh publication verification must be implemented in the live producer.
RISKS: No live dispatch or measurement. The $10.33 draft subtotal is unchanged.
MANUAL ACTION REQUIRED: Separate approval before managed execution.
BLOCKED-ON OWNER: none for R1 drafting
BLOCKED-ON EVIDENCE: none
NEXT GATE: Independent scoped re-review.
