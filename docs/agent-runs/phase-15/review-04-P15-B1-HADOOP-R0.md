HARNESS: claude-code
MODEL: claude-opus-5-5 (high tier)

**Verdict: APPROVE.** All five requirements pass and the findings are all MINOR. I did not run any tests.

| Req | Result | Evidence |
|---|---|---|
| H1 | PASS | `DblpXmlInputFormat` reads in 64 KiB chunks, keeps at most one 16 MiB record, and starts each split on a record start. The pin step copies the input in chunks. Jobs J07, J08 and J09 group per key only. The only other 64 MiB cap is `WholeFileReader`, ORCID only. |
| H2 | PASS | Accepted range is 1 to 512 MiB, checked before any filesystem action. Over the bound it fails with "exceeds the N byte bound". The bound is not in run IDs or the receipt, which is right: it only guards. |
| H3 | PASS | `runJobs` never reads `maxInputBytes`, so the sample's run IDs, counters and hashes are unchanged. |
| H4 | PASS (Hadoop side) | J01 ACCEPTED_RECORDS counts one per distinct work. FIELD_DROPS adds only to REJECTS_WRITTEN (`JobSupport.scala:79`). |
| H5 | PASS | The generated input is about 140k works and crosses the 32 MiB split edge. The test asserts accepted equals generated and 0 rejects. The JUnit XML of 04:33, newer than both edited files, shows 13 tests, 0 failures. No large leftover is in TMPDIR. |

**Findings** (all NEW)
1. MINOR, `BoundedDblpGraphPipelineSuite.scala:347`: no test passes `--max-input-bytes` through `main` (lines 468, 481). A typo in the flag would only show on EMR. Owner: hadoop-engineer.
2. MINOR, same suite, lines 20-21: the 10 min timeout applies to the whole suite, not just the big test. That test takes 170 s and about 130 MiB on every `sbt check`, and if the run is killed it leaves those files behind. Owner: hadoop-engineer.
3. MINOR, outside the Hadoop scope, `scripts/lib/bounded_hadoop_publication.py:308`: it requires REJECTS_WRITTEN to equal REJECTED_RECORDS, which breaks when FIELD_DROPS is above 0. Repro: `<author orcid="0000-0002-1825-0098">` makes FIELD_DROPS 1, and publish fails "J01 counters differ" after the paid EMR run. Owner: infra-engineer.
4. MINOR, outside scope: `run_bounded_hadoop_step.sh:87-92` does not pass the flag yet, so the 134 MB burst input still fails. Also `emr.tf:173` allows up to 1 GiB while Hadoop stops at 512 MiB. Owner: infra-engineer.

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P15-B1-HADOOP
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: git status/diff; grep; read JUnit XML
TEST RESULTS: JUnit XML BoundedDblpGraphPipelineSuite - tests="13" failures="0" errors="0"
VALIDATION RESULTS: APPROVE; findings 1-4 MINOR
ASSUMPTIONS: none
RISKS: did not run tests; `MODULE.md` does not document the new flag yet (documentation-engineer)
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: infra-engineer passes the flag and fixes the REJECTS_WRITTEN check
