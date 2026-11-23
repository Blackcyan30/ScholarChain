HARNESS: codex  
MODEL: gpt-6.2-sol, high

```text
STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P04-T8+T9
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: git diff; git ls-files; rg; nl; python3 -B hash probe
TEST RESULTS: Author's ExactLinkRecordsSuite XML shows 4 passed. No test rerun.
VALIDATION RESULTS: REQUEST_CHANGES
```

- **MAJOR, domain-engineer.** Index DOI `10.1145/3489517.3530579` under
  `work:doi:10.1145/3489517.3530579` with ORCID provenance and no relationship.
  The work prefix bypasses the `self` check, allowing an ORCID `part-of` DOI
  to qualify as exact-match evidence. [ExactLinkRecords.scala](/Users/talha/dev/ScholarChain-t1/modules/core/src/main/scala/scholarchain/core/model/ExactLinkRecords.scala:53)
- **MAJOR, domain-engineer.** In the source-author test, change the provenance
  key from `A5062800747` to `A5062800748`. Validation accepts the unchanged
  subject and entry ID, attributing the ORCID to the wrong source record.
  [ExactLinkRecords.scala](/Users/talha/dev/ScholarChain-t1/modules/core/src/main/scala/scholarchain/core/model/ExactLinkRecords.scala:76)
- **MAJOR, domain-engineer.** Pass a J04 `source-author:` or `orcid-assertion:`
  endpoint into `MatchDecision`, or cite the frozen `exact-link:` ID in its
  derived provenance. Both fail stable-ID validation, blocking direct Phase 5
  linkage and evidence references. [StableIds.scala](/Users/talha/dev/ScholarChain-t1/modules/core/src/main/scala/scholarchain/core/ids/StableIds.scala:516)

```text
VALIDATION CONTINUED: Frozen hashes matched. Static checks confirmed v1 key
compatibility, canonical conflict ordering and self-match rejection.
ASSUMPTIONS: Repository URLs are deferred to Phase 5.
RISKS: Parked J02 and job integration were outside scope.
MANUAL ACTION REQUIRED: Route all three findings to domain-engineer.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Repair and adversarial re-review before commit.
```
