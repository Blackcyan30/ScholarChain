HARNESS: codex  
MODEL: gpt-6.2-sol, high

STATUS: BLOCKED-ON  
OWNER: code-reviewer  
WORK ORDER: P04-T8+T9  
FILES CREATED: none  
FILES MODIFIED: none  
COMMANDS RUN: `git status --short`, `git diff --stat`, `rg`, `sed`, `nl`  
TEST RESULTS: none independently run  
VALIDATION RESULTS: REQUEST_CHANGES. MAJOR at `ExactLinkRecords.scala:96`. An OpenAlex W1 fallback subject (`work:sc1:`) accepts W2 as its native key when provenance contains `[W1, W2]` and the entry ID is recomputed. This permits false exact-link evidence. Owner is domain-engineer. The ORCID profile mismatch, W1/W2 mismatch for source-native subjects, and canonical S2 snapshot findings are closed. The cross-source DOI still passes static review.  
ASSUMPTIONS: none  
RISKS: Producer integration and the full test suite remain unverified.  
MANUAL ACTION REQUIRED: none  
BLOCKED-ON OWNER: orchestrator  
BLOCKED-ON EVIDENCE: “Source files changed but the tests have not passed since the newest change (.claude/.last-test-run is missing or older).” The reviewer’s read-only tool fence prohibits creating the marker or editing source.  
NEXT GATE: Route the fallback binding repair to domain-engineer, then run `sbt check` and request a fresh review.
