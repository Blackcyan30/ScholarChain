HARNESS: codex
MODEL: gpt-6.2-sol, high

STATUS: COMPLETE  
OWNER: code-reviewer  
WORK ORDER: P04-T8+T9  
FILES CREATED: none  
FILES MODIFIED: none  
COMMANDS RUN: git status, git diff, git ls-files, rg, nl, python3 -B  
TEST RESULTS: Existing ExactLinkRecordsSuite XML records 5 passed.  
VALIDATION RESULTS: REQUEST_CHANGES

- **OPEN, MAJOR, domain-engineer.** An ORCID work ID with unchanged ORCID
  provenance now fails. Relabel `sourceType` as `OPENALEX` while retaining
  `snapshot:orcid:ORCID_2026_10` and the ORCID record key, and validation accepts
  the work ID without a relationship. A non-self DOI can still enter exact
  linkage through inconsistent provenance. [ExactLinkRecords.scala](/Users/talha/dev/ScholarChain-t1/modules/core/src/main/scala/scholarchain/core/model/ExactLinkRecords.scala:74)
- **OPEN, MAJOR, domain-engineer.** The original OpenAlex key substitution fails.
  Replace the ORCID assertion’s provenance key with `0000-0001-7348-5625` and
  leave its subject and entry IDs unchanged. Validation accepts the assertion
  under a different profile. [ExactLinkRecords.scala](/Users/talha/dev/ScholarChain-t1/modules/core/src/main/scala/scholarchain/core/model/ExactLinkRecords.scala:57)
- **CLOSED.** The suite confirms both source endpoint kinds and exact-link
  provenance round-trip in `MatchDecision`. The hash probe confirmed frozen IDs
  and distinct source-reference IDs in the `evidence:` namespace.

ASSUMPTIONS: none  
RISKS: Parked J02 and runtime job integration were outside scope. No sbt rerun.  
MANUAL ACTION REQUIRED: Record the repeated findings under D4.  
BLOCKED-ON OWNER: none  
BLOCKED-ON EVIDENCE: none  
NEXT GATE: Keep the affected exact-link contract pending.
