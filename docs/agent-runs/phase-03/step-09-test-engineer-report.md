HARNESS: claude-code
MODEL: opus, effort high

STATUS: COMPLETE
OWNER: test-engineer
WORK ORDER: P03-T9 (group B)
FILES CREATED: /Users/talha/dev/ScholarChain/tests/contracts/scholarchain/contracts/{ContractSupport,WireContractSuite,RejectionContractSuite,StableIdContractSuite,ConfigContractSuite}.scala; tests/contracts/resources/wire/*.v1.json (21 files); tests/contracts/resources/expected-ids.json; tests/contracts/fixtures-gen/make_wire_fixtures.py (computes the IDs in Python, independently of core)
FILES MODIFIED: tests/contracts/.gitkeep (deleted)
COMMANDS RUN: `source toolchain/env.sh && sbt -batch check`: format and compile pass; result `Failed: Total 312, Failed 11, Passed 301` (core 82/82 pass)
TEST RESULTS: Wire 93/94, Rejection 151/161, StableId 36/36, Config 21/21. Failing tests (expected vs actual):
- null Int `position`: rejected vs read as 0
- null Double `matchConfidence`: rejected vs 0.0
- null Boolean `abstained`: rejected vs false
- `year` 2019.5: rejected vs 2019
- `year` 2^31: rejected vs 2147483647
- `position` 0.5: rejected vs 0
- `jointPublicationCount` 1.5: rejected vs 1
- `year` "2019" (string): rejected vs 2019
- `jointPublicationCount` "1" (string): rejected vs 1
- `abstained` "false" (string): rejected vs false
- JSON integer 2^53+1: exact or rejected vs 9007199254740992
VALIDATION RESULTS: All six gate rejections are covered and pass. Also covered and passing: stable IDs, config precedence, unresolved `${VAR}`, unknown keys and no code defaults.
ASSUMPTIONS: Provenance needs a policy or prompt version (AGENTS.md rule 3). MODULE.md does not state this.
RISKS: The first three failures break the documented null rule. The other eight are undocumented coercions that silently corrupt data and need a code-reviewer fairness verdict. MODULE.md gaps: enum case names; `origins` holds the variable name.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code-reviewer fairness verdict, then domain-engineer repair