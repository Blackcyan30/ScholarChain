HARNESS: codex
MODEL: gpt-6.2-sol, high
STATUS: COMPLETE
OWNER: test-engineer
WORK ORDER: P07-T3, fairness repair to 20261122T084823Z-test-engineer-P07-T3.md
FILES CREATED: this addendum
FILES MODIFIED:
- tests/contracts/scholarchain/contracts/ExportV1ContractSuite.scala
COMMANDS RUN:
- `source toolchain/env.sh && sbt check`
- `sbt 'contractTests/testOnly scholarchain.contracts.ExportV1ContractSuite'`
  with the toolchain sourced in the same shell.
- `scalafmt --test` on ExportV1ContractSuite.scala with the toolchain sourced.
TEST RESULTS: `sbt check` - exit 0, 10 project test runs passed.
- Core, 105 passed, 0 failed, 0 ignored. ExternalIdsSuite 16, StrictJsonSuite 6,
  HoconConfigFileParserSuite 7, StableIdsSuite 15, ValidationSuite 19,
  ConfigLoaderSuite 16, ExportContractSuite 15, WireSuite 11.
- Contracts, 337 passed, 0 failed, 0 ignored. ExportV1ContractSuite 23,
  WireContractSuite 96, ConfigContractSuite 21, RejectionContractSuite 161,
  StableIdContractSuite 36.
- Focused `contractTests/testOnly` - 23 passed, 0 failed, 0 ignored.
VALIDATION RESULTS: scoped `scalafmt --test` - PASS.
The suite derives the path ID from the published formula, accepts valid policy and
window mutations with new IDs, and rejects stale IDs and malformed paths.
ASSUMPTIONS: Fixture reads are relative to the repository root used by `sbt check`.
RISKS: Physical Parquet files and graph edge lookups require downstream checks.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Orchestrator review and task commit.
