HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: BLOCKED-ON
OWNER: domain-engineer
WORK ORDER: P07-T2 review repair round 1.
FILES CREATED: this report and
docs/agent-runs/inbox/20261122T084700Z-domain-engineer-P07-T2-api-addendum.md.
FILES MODIFIED: modules/core/src/main/scala/scholarchain/core/model/Exports.scala,
modules/core/src/main/scala/scholarchain/core/validation/ExportValidators.scala,
tests/module-unit/core/scholarchain/core/wire/ExportContractSuite.scala,
tests/module-unit/core/resources/export-v1/PathEvidence.v1.json.
COMMANDS RUN: `source toolchain/env.sh && sbt 'core/scalafmt' 'core/Test/scalafmt' check`.
TEST RESULTS: command FAIL; core 103 passed, contracts 333 passed and 3 failed.
VALIDATION RESULTS: formatting and compilation passed; the full check exited 1.
ASSUMPTIONS: Path identity includes ordered hops, window, source and policy/prompt.
RISKS: The independent test failure requires a fairness ruling before further repair.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: code-reviewer
BLOCKED-ON EVIDENCE:
`ExportV1ContractSuite.PathEvidence: provenance requires source records, run, and policy or prompt`
failed with `invalid PathEvidence: evidenceId [IdMismatch]: expected
evidence:c6a2d667d8ae122b3cec6b6b799fcab5`.
`ExportV1ContractSuite.inclusive windows accept equal years and reject reversed bounds`
failed with `invalid PathEvidence: evidenceId [IdMismatch]: expected
evidence:8c006e18eaaca8b195eadb6e2335c410`.
`ExportV1ContractSuite.graph path IDs depend on node order and paths require one edge per hop`
expected `evidence:4dfafd79585fb48cfa69375d82a72601` and obtained
`evidence:1b367890315be3b284432493595906f8`.
NEXT GATE: Independent reviewer judges the three contract assertions and writes a repair brief.
