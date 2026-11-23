HARNESS: codex
MODEL: gpt-6.2-sol, high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P04-T8+T9
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: git status, git diff, git ls-tree, rg, nl, gzip, jq, javap
TEST RESULTS: Saved suite XML - 7 passed. No rerun.
VALIDATION RESULTS: REQUEST_CHANGES

- **MAJOR, hadoop-engineer.** Feeding J03 only the sample work `conf/dac/1989` creates no `index/` directory. J04 fails on the missing input instead of producing zero matches. [ExactIdentifierIndexJob.scala](/Users/talha/dev/ScholarChain-t1/modules/hadoop/src/main/scala/scholarchain/hadoop/link/ExactIdentifierIndexJob.scala:173)
- **MAJOR, hadoop-engineer.** The saved J04 fixture matches `journals/x/2` with `journals/x/3` but attributes both endpoints to `journals/x/1`. The test passes with incorrect audit provenance. [ExactIdentifierJoinJob.scala](/Users/talha/dev/ScholarChain-t1/modules/hadoop/src/main/scala/scholarchain/hadoop/link/ExactIdentifierJoinJob.scala:225)
- **MAJOR, hadoop-engineer.** An arXiv v1 work with native ID `2401.12345` and empty optional `arxivId` silently loses its authoritative exact key. Crossref has the same gap for native DOIs. [ExactIdentifierIndexJob.scala](/Users/talha/dev/ScholarChain-t1/modules/hadoop/src/main/scala/scholarchain/hadoop/link/ExactIdentifierIndexJob.scala:23)
- **MAJOR, hadoop-engineer.** With 51 DBLP and 50 OpenAlex solo mentions of `J Smith` and no affiliations, both name blocks overflow at 100. J05 lacks the required source-based fallback. [BlockingKeyJob.scala](/Users/talha/dev/ScholarChain-t1/modules/hadoop/src/main/scala/scholarchain/hadoop/link/BlockingKeyJob.scala:49)
- **MAJOR, hadoop-engineer.** Two caller-selected J05 subsets of the same upstream run share an output ID. The second silently reuses the first subset’s blocks. [LinkJobSupport.scala](/Users/talha/dev/ScholarChain-t1/modules/hadoop/src/main/scala/scholarchain/hadoop/link/LinkJobSupport.scala:96)

`git diff --check` passed. STATUS edits are Track 1 only, and review 07 supports the recorded parks. J03–J06 use committed v1 types.

ASSUMPTIONS: none
RISKS: Parked J02, its JOBS.md section and draft exact contracts were outside scope.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Route repairs to hadoop-engineer for fresh review.
