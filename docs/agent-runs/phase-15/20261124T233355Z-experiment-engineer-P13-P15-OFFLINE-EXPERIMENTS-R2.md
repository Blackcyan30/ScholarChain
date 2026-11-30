HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P13-P15-OFFLINE-EXPERIMENTS R2
FILES CREATED: This addendum.
FILES MODIFIED: Phase 15 course README, B and C drafts, validator and its tests.
COMMANDS RUN: Python draft validation and unittest discovery, awk, Git diff.
TEST RESULTS: `python3 -B -m unittest discover -s experiments/phase15-course`
reproduced two red failures, then passed all nine tests. B rejects fixed capacity
and missing scale-in proof. C rejects new text/model rules and mutated typed pins.
VALIDATION RESULTS: All seven drafts pass the local validator. Line and scoped diff
checks pass. B leaves mode selection empty and requires both events in capacity data.
C pins the reviewed Titan model ID and requires ordered chunk IDs, per-chunk hashes,
and model ID/version. Source run, cohort digest and deployed model version stay empty.
ASSUMPTIONS: Titan Text Embeddings V2 remains the priced model, pending deployment.
RISKS: No live run or AWS call. The $10.33 draft subtotal remains unchanged.
MANUAL ACTION REQUIRED: Separate approval before managed execution.
BLOCKED-ON OWNER: none for R2 drafting
BLOCKED-ON EVIDENCE: none
NEXT GATE: Independent scoped re-review.
