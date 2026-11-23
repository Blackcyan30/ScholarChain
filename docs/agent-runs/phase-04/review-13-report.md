HARNESS: codex
MODEL: gpt-6.2-sol, high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P04-T10 standalone J09 precommit
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: git status, git diff, git ls-files, rg, cat, sed, nl, javap, python3, awk, test
TEST RESULTS: Saved sbt streams confirm clean compilation without the parked driver or its suite, one standalone test passed, and `markTestRun` recorded 10 passing project test runs.
VALIDATION RESULTS: REQUEST_CHANGES.

- MAJOR, [GraphCandidateExportJob.scala](/Users/talha/dev/ScholarChain-t1/modules/hadoop/src/main/scala/scholarchain/hadoop/export/GraphCandidateExportJob.scala:132), hadoop-engineer. Call `run` with `Spec.inputs` containing only `a.jsonl` and a base configuration whose `mapreduce.input.fileinputformat.inputdir` points to `b.jsonl`. `javap` confirms Hadoop appends `a` and reads both. Records from `b` enter an export whose fingerprint, lineage, and cache key cover only `a`. Changes to `b` can leave stale output eligible for reuse.

Readback confirmed both saved gzip exports preserve accepted lines byte for byte, reconcile counters at 4 input, 3 accepted, and 1 rejected, and bind rejects to their export runs. `test -s` and `git diff --check` passed for review 12 filing and the Track 1 P04-B9/B10 status update.

ASSUMPTIONS: The caller fingerprints the declared immutable inputs.
RISKS: Parked code excluded. No sbt rerun or live replay of the inherited-path case.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Set the job’s input paths from `Spec.inputs`, regress the inherited-path case, and re-review.
