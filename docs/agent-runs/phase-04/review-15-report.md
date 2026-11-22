HARNESS: codex
MODEL: gpt-6.2-sol, high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P04-T12
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: `git`, `rg`, `nl`, `sed`, `cat`, `stat`, `javap`, `python3 -B`.
TEST RESULTS: P04-T11 reported `sbt check` passed on stock retry. JUnit XML readback confirmed six adversarial tests passed, with zero failures or skips. The check marker is newer than the suite source.
VALIDATION RESULTS: REQUEST_CHANGES. All findings are MAJOR, owned by hadoop-engineer.

- Input isolation and recovery. With inherited `inputdir=b` and declared input `a`, undeclared rows enter the run in `DblpExtractJob.scala:104`, `ExactIdentifierIndexJob.scala:108`, `LinkJobSupport.scala:128`, `PublicationTeamJob.scala:81`, and `CoauthorPairExpansionJob.scala:95`. `JobSupport.scala:34,52` also permanently skips a run with `_SUCCESS` and a zero-byte manifest after an interrupted write.
- J01 reader. `DblpXmlInputFormat.scala:20,103` reads a gzip article as raw bytes and silently succeeds with zero records. At `:105,191`, a fake article in a top-level comment becomes a work when its opener lands at byte 10 of a 10-byte split. At `:277,324`, an 8,192-space closing tag bypasses a 64-byte record cap.
- J04 work identity. `ExactIdentifierJoinJob.scala:190` accepts a Crossref key for `work:doi:10.1234/native` with native provenance but asserted DOI `10.1234/other`, yielding a false exact match.
- J07–J08 teams. `TeamBuilder.scala:70,106` collapses `Bing Li 0001` and `Bing Li 0002`, losing their pair. `CoauthorPairExpansionJob.scala:240` accepts swapped mention IDs with unchanged positions, misattributing pair endpoints.

Scoped `git diff --check` passed. Artifact readback confirmed 125,250 unique pairs with provenance, 3,139 equal historical sample lines, and 29 byte-identical tracked archive originals.
ASSUMPTIONS: none.
RISKS: P04-B11 records the recurring J01 setup failure. Four instrumented passes and the stock retry passed, with cause unresolved. P04-B1–B10 remain parked. Historical equivalence came from the parked driver. The full Phase 4 gate remains incomplete. No fresh sbt or EMR run.
MANUAL ACTION REQUIRED: none.
BLOCKED-ON OWNER: none.
BLOCKED-ON EVIDENCE: none.
NEXT GATE: Route the supported-path repairs for fresh P04-T12 re-review.
