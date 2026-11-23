HARNESS: codex  
MODEL: gpt-6.2-sol high

STATUS: COMPLETE  
OWNER: code-reviewer  
WORK ORDER: P04-T7  
FILES CREATED: none  
FILES MODIFIED: none  
COMMANDS RUN: `git status`, `git diff`, `git show`, `rg`, `nl`, `sed`.  
TEST RESULTS: Owner’s isolated C20 `sbt -Dsbt.task.cpus=1 check` passed.
I verified the saved log: 1,130 passed, 6 ignored, 0 failures, including 25 J02 tests.  
VALIDATION RESULTS: **J02 APPROVE.** No new C3 findings.

- **CLOSED, shard identity.** `SourceNormalizeJob.scala:52,99,116` hashes, records,
  and uses the same qualified selector. The two-shard and inherited-input glob
  cases passed.
- **CLOSED, malformed ORCID UTF-8.** `WholeFileInputFormat.scala:51` strictly
  decodes before XML parsing. The invalid byte produced one versioned reject
  without an excerpt. Valid international text, including literal U+FFFD, survived.
- **PASS, versioned malformed and unsupported rejects.** The mapper routes
  reader failures to typed reject output. Truncated members and bad CRCs rejected.
- **PASS, visible counters and rejects.** Counters reconciled against the fixture.
- **PASS, equivalent logical output.** Each shard replay reused its own run.
  Deterministic normalizer comparisons passed.
- **PASS, sample provenance.** Validated records retained source IDs, snapshot,
  run, and policy. The malformed UTF-8 reject retained file and run provenance.
- **PASS, regression probes.** Gzip rollover, storage interruption, exact cap,
  and one byte over behaved as specified. Committed Hadoop dependencies remain
  core-only. The J02 hunk passed whitespace validation.

ASSUMPTIONS: Selected snapshot files and glob membership are immutable.  
RISKS: Live AWS, other jobs, and the separately parked diagnostic were outside scope.  
MANUAL ACTION REQUIRED: none  
BLOCKED-ON OWNER: none  
BLOCKED-ON EVIDENCE: none  
NEXT GATE: Orchestrator can proceed with J02.
