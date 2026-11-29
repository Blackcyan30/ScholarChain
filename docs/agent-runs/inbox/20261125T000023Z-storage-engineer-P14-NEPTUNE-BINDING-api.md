# Bounded Neptune loading for the known-answer sample

`SparkNeptuneLoad(neptune, s3, dynamoStore, loaderConfig).advance(approval)`
takes four pins from the independently verified Spark publication receipt.
Use the Spark run ID in `sparkReadback.runId` and the exact export base URI.
Prepend `sha256:` to the receipt's `publicationIndexSha256` and
`loadManifestSha256` values to construct `SparkNeptuneLoadApproval`.
The shared verifier requires those pins, one matching Neptune manifest, typed graph
evidence, and a byte-for-byte verified inventory under `replay/neptune/`.
The existing bounds are 2,048 CSV objects, 50,000 index entries, 100,000 typed rows,
8 MiB per metadata or typed object, and 64 MiB read per invocation.

The loader uses `ArtifactRegistry` and a permanent record keyed by the source URI.
Conditional writes surround one SDK submission attempt in Neptune's `NEW` mode.
`Held` covers a conflict, a submission in progress, or an unknown submission.
An ambiguous POST leaves a durable hold or a claim stranded for reconciliation.
A known load ID allows a single status GET per invocation.
`Pending` permits polling the same approved load after the caller's chosen delay.
`Rejected` reports the failed terminal status or the completed load's bad counters.
`Verified` requires `LOAD_COMPLETED`, a matching source URI, zero duplicates and
errors, and a final inventory matching the one verified before submission.
Neptune counts CSV labels and properties, so its total is checked against the
approved graph row count as a lower bound. [AWS loader status][status].

The private runner still needs to verify the signed deployment and sample receipts,
pin the AWS account, region, Neptune endpoint and loader role, and select an
ArtifactRegistry ledger namespace dedicated to that cluster's lifetime.
Give its principal `neptune-db:StartLoaderJob` and `neptune-db:GetLoaderJobStatus`,
strongly consistent DynamoDB read and conditional-write access, and scoped S3 reads.
The cluster's bulk-loader role needs S3/KMS access for the exact immutable prefix.
The runner must keep that prefix frozen against writes or deletes through completion.
Neptune loads by literal S3 prefix and resolves it asynchronously. [AWS loader][load].
Use one SDK attempt and bounded client timeouts and polling in the runner.
Archive the load ID, source URI, approved hashes and terminal counters with the
deployed known-answer query and evidence readback.
The sample-sized verifier needs a separate scale review for the 100,000-work run.

[load]: https://docs.aws.amazon.com/neptune/latest/userguide/load-api-reference-load.html
[status]: https://docs.aws.amazon.com/neptune/latest/userguide/load-api-reference-status-response.html
