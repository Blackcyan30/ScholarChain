HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: test-engineer
WORK ORDER: P14-KNOWN-ANSWER-LOCAL
FILES CREATED: `tests/integration/known_answer_sample.py` and this record's
`-reproduction.md` attachment.
FILES MODIFIED: none
COMMANDS RUN: Prebuilt producer fixture, receiver CLI twice, SHA-256 and whitespace
checks. The attachment records exact invocation and package digests.
TEST RESULTS: The producer fixture passed 1/1 in 62.911 seconds, including refusal
of a tampered J09 shard. The final packaged receiver CLI exited 0 and retrieved
all eight verified citations through both a query process and a separate evidence
process. It observed one model call after an idempotent replay.
VALIDATION RESULTS: The sealed 12,587-byte source produced 24 works, 107 coauthor
edges, 59 metric rows, four Neptune CSVs and 42 load manifests. The portable harness
checked 267 sealed publication objects including seal and index, recomputed eight
ties of seven from the independent typed graph view, and matched the public answer,
source URI, selected snapshot and evidence run. Whitespace validation passed.
ASSUMPTIONS: The retained job JARs and cached Scala 2.13 classpaths came from earlier
builds. S3 and DynamoDB use loopback stand-ins. The local model echoes the service's
authoritative claims without selecting or repairing them.
RISKS: Managed AWS, real model behavior and the full shared check were outside this
execution. This replay uses one small tracked sample. No AWS call or shared sbt run.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Independent harness review. Send the observed result to Phase 14 docs.
