HARNESS: codex
MODEL: gpt-6.2-sol, high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P04-T8+T9 review 08 re-review
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: git status, git log, git diff, rg, nl, sed, stat, find, python3 -B
TEST RESULTS: Saved J03 and link-suite XML readback passed. 11 tests, zero failures.
VALIDATION RESULTS: REQUEST_CHANGES. Staged and unstaged git diff --check passed.

- CLOSED. `conf/dac/1989` produced an empty `index/` and J04 produced zero matches.
- OPEN, MAJOR, hadoop-engineer, `ExactIdentifierJoinJob.scala:185`.
  The work fixture now attributes both endpoints correctly and isolates mismatches.
  Give the position-zero mention of `journals/x/2` the provenance of `journals/x/1`
  and the same ORCID as a mention on `journals/x/3`. J03 copies the provenance.
  J04 checks only native key format for mentions and emits an exact candidate that
  attributes the first mention to the wrong publication. Park this recurrence under D4.
- CLOSED. Native DOI and arXiv keys survived missing optional fields. Disagreements
  retained both assertions.
- CLOSED. The 101-entry fixture yielded 2,550 distinct cross-source pairs. J06 sent
  all 303 entries from the three oversized blocks to review.
- CLOSED. Two selections from one upstream run produced distinct manifests and blocks.

ASSUMPTIONS: Callers fingerprint the exact immutable selection.
RISKS: J02, parked contracts, cloud execution and fresh test runs were outside scope.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Park the repeated provenance gap under D4.
