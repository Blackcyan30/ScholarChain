HARNESS: codex  
MODEL: gpt-6.2-sol, high

STATUS: COMPLETE  
OWNER: code-reviewer  
WORK ORDER: P04-T7  
FILES CREATED: none  
FILES MODIFIED: none  
COMMANDS RUN: `git status`, `git diff`, scoped file reads, `javap -p -c`  
TEST RESULTS: Author-reported `sbt check` PASS (67 Hadoop, 108 core, 708 contracts).  
VALIDATION RESULTS: REQUEST_CHANGES for J02. APPROVE for the additive `SourceWorkAffiliation` contract. OpenAlex strings, ORCID RORs and Crossref alternative IDs CLOSED. Gzip reject OPEN. `git diff --check` passed.

- **MAJOR, repeated.** Flip one bit in an ORCID gzip trailer CRC. Hadoop 3.4.1’s built-in decoder throws plain `IOException` (`gzip stream CRC failure`). That exception escapes reader initialization and can fail the batch before a versioned reject is written. Owner hadoop-engineer. [WholeFileInputFormat.scala:45](/Users/talha/dev/ScholarChain-t1/modules/hadoop/src/main/scala/scholarchain/hadoop/source/WholeFileInputFormat.scala:45)
- **MAJOR.** Sample `0000-0002-0564-5719` supplies Ringgold `33561` for National Taiwan University. The ROR-only branch drops the typed employer ID, leaving name-only evidence for matching. Owner hadoop-engineer. [OrcidNormalizer.scala:102](/Users/talha/dev/ScholarChain-t1/modules/hadoop/src/main/scala/scholarchain/hadoop/source/OrcidNormalizer.scala:102)

Static probes confirmed truncation and storage failures take distinct paths. The affiliation validator rejects mismatched author slots and missing policy provenance.

ASSUMPTIONS: none  
RISKS: LocalJobRunner and EMR execution were outside this review.  
MANUAL ACTION REQUIRED: none  
BLOCKED-ON OWNER: none  
BLOCKED-ON EVIDENCE: none  
NEXT GATE: Park the repeated gzip finding under D4 and route the Ringgold finding.
