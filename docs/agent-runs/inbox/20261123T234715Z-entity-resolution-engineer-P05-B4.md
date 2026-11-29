HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: BLOCKED-ON
OWNER: entity-resolution-engineer
WORK ORDER: P05-B4 transport draft
FILES CREATED: modules/entity-resolution/src/main/scala/scholarchain/entityresolution/BedrockAdjudicationPort.scala, tests/module-unit/entity-resolution/scholarchain/entityresolution/BedrockAdjudicationPortSuite.scala
FILES MODIFIED: none
COMMANDS RUN: focused sbt test with pinned toolchain, focused scalafmt check, git status
TEST RESULTS:
- `sbt -Dsbt.task.cpus=1 'entityResolution/testOnly *BedrockAdjudicationPortSuite'` red, missing adapter.
- Same command green, 5 passed and 0 failed.
- `scalafmt --mode any --test` on both files passed.
VALIDATION RESULTS: Fake SDK checks 512 tokens, 15s total, 10s per attempt, distinct
prompt and evidence fields, clean text, and incomplete or failed responses.
Existing policy, reply schema, cache and evidence binding were untouched.
No gold evaluation or live calls ran.
ASSUMPTIONS: The opt-in runner will own the SDK client.
RISKS: The CLI cannot invoke this draft yet.
Wire an explicit model ID and per-run call cap before invoking the packaged CLI.
The CLI should close its client, set SDK attempts to one, count cache-miss calls,
and record prompt, model and policy versions.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: track-1 orchestrator
BLOCKED-ON EVIDENCE: Work order limited validation to the focused suite while
independent drafts are pending, so the repository-wide check has not been run.
NEXT GATE: Review the transport and route opt-in batch wiring.
