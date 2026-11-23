HARNESS: codex  
MODEL: gpt-6.2-sol, high

STATUS: BLOCKED-ON  
OWNER: code-reviewer  
WORK ORDER: P04-T8+T9 / P04-B6 and P04-B7  
FILES CREATED: none  
FILES MODIFIED: none  
COMMANDS RUN: `git status`, `git ls-files`, `rg`, `nl`, `javap`, `python3 -B` with JShell.  
TEST RESULTS: JShell `Wire.readValidated` completed eight probes.  
VALIDATION RESULTS: REQUEST_CHANGES

- **CLOSED B6 and B7.** The original provenance relabel and profile substitution were rejected. Changed put-code and non-`self` DOI were also rejected.
- **MAJOR, domain-engineer.** The ORCID profile for `0000-0001-8274-9688` accepts `0000-0001-7348-5625` as its exact key. OpenAlex work `W1` also accepts `W2` as its native key. Both permit false links. [Profile check](/Users/talha/dev/ScholarChain-t1/modules/core/src/main/scala/scholarchain/core/model/ExactLinkRecords.scala:86) · [Work check](/Users/talha/dev/ScholarChain-t1/modules/core/src/main/scala/scholarchain/core/model/ExactLinkRecords.scala:72)
- **MAJOR, domain-engineer.** `snapshot:s2:2026-11-01` is rejected because the draft expects `semantic-scholar`. J03 uses `s2`. [Snapshot check](/Users/talha/dev/ScholarChain-t1/modules/core/src/main/scala/scholarchain/core/model/ExactLinkRecords.scala:61) · [J03 mapping](/Users/talha/dev/ScholarChain-t1/modules/hadoop/src/main/scala/scholarchain/hadoop/link/ExactIdentifierIndexJob.scala:94)

ASSUMPTIONS: none  
RISKS: Full `sbt check` and producer integration remain unverified.  
MANUAL ACTION REQUIRED: none  
BLOCKED-ON OWNER: orchestrator  
BLOCKED-ON EVIDENCE: Source files changed but the tests have not passed since the newest change (.claude/.last-test-run is missing or older). Run 'sbt check' and fix every failure before you finish; report BLOCKED-ON after 3 failed attempts.  
NEXT GATE: Route core repairs and full check to the owners. Hadoop integration still needs source-to-author verification and P04-B8 author-slot binding.
