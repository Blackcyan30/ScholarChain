HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: COMPLETE (offline submission ledger scope)
OWNER: storage-engineer
WORK ORDER: P07-B5, Track 2
FILES CREATED:
- modules/storage/src/main/scala/scholarchain/storage/neptune/DynamoSubmissionLedger.scala
- tests/module-unit/storage/scholarchain/storage/neptune/DynamoSubmissionLedgerSuite.scala
FILES MODIFIED: none
COMMANDS RUN: Pinned `sbt` scoped formatting, focused suite and locked full check.
TEST RESULTS:
- `sbt -Dsbt.task.cpus=1 'storage/testOnly *DynamoSubmissionLedgerSuite'` red: missing type.
- Same focused suite green: 6 passed, 0 failures, 0 errors.
- `sbt -Dsbt.task.cpus=1 check`: 1,246 passed, 6 ignored, 0 failures, 10 project runs.
  `target/p07-b5-sbt-check-20261124T012835Z.log`; C20 lock released.
VALIDATION RESULTS: ArtifactRegistry keys hash source identity and isolate the ledger
schema; revision-conditional transitions keep the exact manifest and load ID.
Uncertain claims never authorize another request. Row payload cap is 384 KiB against
the DynamoDB 400 KiB item limit. [Conditional PutItem][dynamo].
ASSUMPTIONS: Strong Dynamo reads and one graph destination per environment table.
RISKS: The Neptune manifest hashes `replay/neptune-files.ndjson`, which pins CSV file
digests. Neptune reads the whole source prefix. The publisher must seal that set and
pin typed CoauthorEdge and WorkRecord support to reconstruct the validated graph.
[Neptune source rules][source]. Loader IAM still needs prefix listing and narrowly
scoped ArtifactRegistry GetItem/PutItem. The production SDK must disable automatic
StartLoaderJob retries. A stranded claim requires reconciliation before reuse.
MANUAL ACTION REQUIRED: none for the offline ledger.
BLOCKED-ON OWNER: orchestrator for routing producer, graph verifier and AWS wiring.
BLOCKED-ON EVIDENCE: Existing CSV omits representative-work IDs and full work records.
NEXT GATE: Independent ledger review. Verified graph activation stays pending.

[dynamo]: https://docs.aws.amazon.com/amazondynamodb/latest/APIReference/API_PutItem.html
[source]: https://docs.aws.amazon.com/neptune/latest/userguide/load-api-reference-load.html
