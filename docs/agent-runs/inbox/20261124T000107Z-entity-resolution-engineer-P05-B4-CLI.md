HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: BLOCKED-ON
OWNER: entity-resolution-engineer
WORK ORDER: P05-B4 opt-in batch CLI
FILES CREATED: `ResolutionBatchBedrockSuite.scala` under the entity-resolution unit tests,
and this report.
FILES MODIFIED: `ResolutionBatchMain.scala` under entity-resolution main sources.
COMMANDS RUN: Pinned toolchain, focused sbt, file-scoped scalafmt, whitespace check.
TEST RESULTS:
- `sbt -Dsbt.task.cpus=1 'entityResolution/testOnly *ResolutionBatchBedrockSuite'`
  failed before wiring because the injectable CLI entry did not exist.
- Focused `testOnly *ResolutionBatchBedrockSuite *BedrockAdjudicationPortSuite`
  passed eight, with zero failed or ignored.
VALIDATION RESULTS: `scalafmt --test` passed for both files and `git diff --check` passed.
An offline fake SDK verified `adjudication-v1`, `review-v1` and the configured model ID.
The enabled run capped attempts at two and recorded one skip, one verified abstention,
three unresolved decisions and client closure.
Without `--bedrock`, it did not open a client and kept the legacy manifest parameters.
ASSUMPTIONS: Explicit mode requires `--bedrock <model-id> <call-limit>` before existing
arguments, with limits 1-20 and one SDK attempt per call.
RISKS: No live model, packaging, aggregate or gold verification ran.
The older gold metrics are therefore unchanged and not rerun for this draft.
MANUAL ACTION REQUIRED: Parent owns the separate aggregate/replay verification stop.
BLOCKED-ON OWNER: human
BLOCKED-ON EVIDENCE: Prior P05-B7 report records the ownership hook denial.
NEXT GATE: Independent draft review, then verification and capped live approval.
