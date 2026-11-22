HARNESS: codex
MODEL: gpt-6.2-sol, high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P04-T12
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: `git diff --check`, `git diff`, `git show`, `javap`, `python3 -B`.
TEST RESULTS: Saved JUnit XML, 47 scoped tests passed, 1 skipped. Adversarial, 6 passed.
VALIDATION RESULTS: REQUEST_CHANGES. Scoped `git diff --check` passed.

- CLOSED: Declared input paths override inherited paths. Zero-byte manifests rebuild and
  valid manifests reuse. Standard comment splits and oversized closing tags hold.
- CLOSED: The false Crossref key cannot match. Distinct DBLP suffixes yield a pair,
  and swapped mention IDs are rejected.
- OPEN, MAJOR, hadoop-engineer. `DblpXmlInputFormat.scala:28,193`: gzip containing
  article `a/b/10`, saved as `dblp.xml`, has zero `<` bytes. Suffix-only detection
  lets J01 report zero records. D4 repeat.
- MAJOR, hadoop-engineer. `ExactIdentifierJoinJob.scala:195,202`: J03 emits both
  `10.1234/native` and optional `10.1234/other` for the same Crossref work. J04 sends
  both to unresolved and drops the conflict count required by `JOBS.md:126`.
- MAJOR, hadoop-engineer. `TeamBuilder.scala:69`: NFC and NFD `José García` on one
  paper no longer collapse. J08 emits a spurious pair.
- MAJOR, hadoop-engineer. `TeamBuilder.scala:36`, `PublicationTeamJob.scala:48,73`:
  Rebuild and rerun J07 on the suffix fixture with the packaged `0.1.0-SNAPSHOT`
  code version. The unchanged policy and run key reuse the old one-member team.

ASSUMPTIONS: none.
RISKS: Parked code, older JOBS hunks, fresh sbt and EMR runs excluded.
MANUAL ACTION REQUIRED: none.
BLOCKED-ON OWNER: none.
BLOCKED-ON EVIDENCE: none.
NEXT GATE: Park the gzip recurrence under D4. Route regressions. Phase 4 remains incomplete.
