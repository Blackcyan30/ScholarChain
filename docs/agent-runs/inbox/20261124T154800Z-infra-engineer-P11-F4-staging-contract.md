# Bounded Hadoop staging operator contract

Use a clean checkout at reviewed revision `R`, with the human gate committed separately
on local `main`.
Use the Hadoop assembly produced from `R` by `hadoop/assembly` and keep the output paths
in ignored `target/` or outside the checkout.

## Local review

```bash
bash scripts/run-bounded-pipeline.sh --stage --dry-run --environment course \
  --account "$SC_APPROVED_ACCOUNT" --profile "$SC_APPROVED_PROFILE" \
  --hadoop-jar target/jobs/hadoop-0.1.0-SNAPSHOT.jar \
  --manifest target/hadoop-stage-manifest.json
```

The command prints the manifest SHA-256.
The manifest binds the Ohio account, profile, revision, bucket names, keys, byte counts,
hex SHA-256 digests and Base64 S3 checksums.
The DBLP sample entry pins 12,587 bytes and the expected single-part SSE-S3 ETag
`eda27bc693bebab95b75006371457fb0`.
The other three keys use `releases/<R>/jobs/` in the course artifact bucket.

## Separate C13 staging approval

Apply the separately approved inert foundation before staging.
The human approves this one staging action in chat with a dollar limit, then commits the
verbatim approval and the following fields in the chosen phase's `human-gate.md` on `main`.

```text
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: <R>
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: <12-digit account>
APPROVED-STAGING-AWS-PROFILE: <named stage writer profile>
APPROVED-STAGING-MANIFEST-SHA256: <printed SHA-256>
STAGING-COST-ESTIMATE-USD: <itemized staging estimate>
APPROVED-STAGING-LIMIT-USD: <human's stage limit>
STAGING-BUDGET-REMAINING-USD: <verified course budget balance>
```

The profile needs `s3:PutObject` and `s3:GetObject` on the four exact objects and bucket
access on the two exact buckets for `HeadBucket` and the missing-key `HeadObject` check.
S3 requires `s3:ListBucket` to return a missing-key 404 and to allow `HeadBucket`.
Confirm that behavior with the named writer and its credential setup before authorizing
upload.
AWS CLI 2.32.21 recognizes the request and response fields in local CLI skeletons.
[HeadBucket permissions][head-bucket] and [HeadObject permissions][head-object].

For the initial stage, allow at most two bucket HEADs, eight object HEADs, four PUTs,
one STS identity call and 136,327,163 bytes of S3 Standard storage.
At the AWS example rates of $0.005 per 1,000 requests and $0.023 per GB-month, the
estimate using the PUT rate for all 14 S3 requests is $0.00321 for one month.
Round up to a $0.01 staging-only proposal, then confirm retention, Ohio pricing and the
remaining course balance before requesting the signed limit.
Retained foundation resources, enable, EMR and cleanup have separate budgets.
[AWS S3 pricing example][pricing].

```bash
bash scripts/run-bounded-pipeline.sh --stage --upload --environment course \
  --account "$SC_APPROVED_ACCOUNT" --profile "$SC_APPROVED_PROFILE" \
  --hadoop-jar target/jobs/hadoop-0.1.0-SNAPSHOT.jar \
  --manifest target/hadoop-stage-manifest.json \
  --human-gate "$SC_STAGE_HUMAN_GATE" --receipt target/hadoop-stage-receipt.json
```

Use the `VERIFIED` receipt's `sourceETag` for Terraform `source_etag`.
Use the three artifact `checksumSHA256` values and the sample `sha256` for the
Hadoop graph binding in the separately approved enable plan.
Archive the manifest and receipt.
An `INCOMPLETE` receipt records the last attempted upload under `pendingObject` when
its outcome is unresolved.
Reconcile in the same approved scope with a fresh receipt path, subject to remaining
approval and cost, and reuse existing objects only if the checksums and lengths match.
The reviewed lifecycle fence still requires exact terminal-run evidence before NAT-off.
An absent launch or ambiguous execution remains unresolved.

[head-bucket]: https://docs.aws.amazon.com/cli/latest/reference/s3api/head-bucket.html
[head-object]: https://docs.aws.amazon.com/cli/latest/reference/s3api/head-object.html
[pricing]: https://docs.aws.amazon.com/solutions/latest/live-streaming-on-aws-with-amazon-s3/cost-example-1.html
