HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: entity-resolution-engineer
WORK ORDER: P05-B4 C22 audit repair
FILES CREATED: this report
FILES MODIFIED: Entity-resolution `Adjudication.scala`, `ResolutionBatchMain.scala`,
`AdjudicationSuite.scala`, and `ResolutionBatchBedrockSuite.scala`.
COMMANDS RUN: C23 `scripts/locked-check.sh` with the sbt targets below.
TEST RESULTS:
- `entityResolution/testOnly scholarchain.entityresolution.ResolutionBatchBedrockSuite`
  reproduced the defect with 5 passed and 1 failed.
  The skipped row incorrectly recorded `ADJUDICATION_TRANSPORT_FAILURE`.
- `entityResolution/test` passed 56/56, including the 6 CLI cases, cache-hit ordering,
  13 batch and candidate CLI cases, and 2 evaluator cases.
VALIDATION RESULTS:
- `entityResolution/scalafmtCheck` and `entityResolution/Test/scalafmtCheck` passed.
- `git diff --check` passed.
- The CLI fixture used policy `review-v1`, reject/accept 0.55/0.85, band 0.55 to 0.80,
  model `test.adjudication-v1:0` and prompt `adjudication-v1`.
  It verified two attempts, one abstention and one skip with the distinct reason
  `ADJUDICATION_CALL_LIMIT_REACHED`. All three rows remained unresolved.
ASSUMPTIONS: Call permits apply to eligible cache misses.
RISKS: Live AWS, aggregate verification and 200-label metrics await separate evidence.
The existing port and core wire schema support the additional reason code.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: C22 re-review and orchestrator's queued Phase 5 aggregate and replay.
