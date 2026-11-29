# Bounded Hadoop staging contract, review repair

This supersedes the argv, attempt limits and storage estimate details in
`20261124T154800Z-infra-engineer-P11-F4-staging-contract.md`.
The Ohio target, guard rails, required S3 access and foundation sequence carry forward.

## Build and review

Run from a clean checkout at reviewed revision `R` with the pinned sbt and JDK installed.
The script builds from a fresh Git export of `R` using the C23 build queue.
It runs `hadoop/clean` and `hadoop/assembly` and takes `target/jobs/` from that export.
The build wait is at most 30 minutes, with up to 20 seconds for termination.

```bash
bash scripts/run-bounded-pipeline.sh --stage --dry-run --environment course \
  --account "$SC_APPROVED_ACCOUNT" --profile "$SC_APPROVED_PROFILE" \
  --manifest target/hadoop-stage-manifest.json
```

Archive the manifest and printed SHA-256 for review.
The manifest SHA pins the checkout ID, revision and four artifact records.
The script stores the assembled JAR by revision and content digest below
`scholarchain-hadoop-staging/` in the Git common directory.
Retain that directory, its checkout ID and the create-only attempt records through the
end of reconciliation and while any associated approval remains usable.
Linked worktrees share it, and a separate clone requires a new approval.

## One upload attempt

After the inert foundation and separate C13 staging approval, sign these fields in the
chosen phase's `human-gate.md` on `main` with the verbatim approval and cost estimate.

```text
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: <R>
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: <12-digit account>
APPROVED-STAGING-AWS-PROFILE: <named stage writer profile>
APPROVED-STAGING-MANIFEST-SHA256: <printed SHA-256>
APPROVED-STAGING-ATTEMPT-ID: <new identifier, e.g. hadoop-stage-1>
APPROVED-STAGING-PUT-OBJECTS: sample,hadoopJar,publisher,ops
STAGING-COST-ESTIMATE-USD: <itemized staging estimate>
APPROVED-STAGING-LIMIT-USD: <human's stage limit>
STAGING-BUDGET-REMAINING-USD: <verified course budget balance>
```

```bash
bash scripts/run-bounded-pipeline.sh --stage --upload --environment course \
  --account "$SC_APPROVED_ACCOUNT" --profile "$SC_APPROVED_PROFILE" \
  --manifest target/hadoop-stage-manifest.json \
  --human-gate "$SC_STAGE_HUMAN_GATE" --receipt target/hadoop-stage-receipt.json
```

The approval permits one upload invocation past the initial cloud preflight.
The script records the attempt ID before the first possible PUT and rejects a used ID
even when the caller supplies a new receipt path or the preceding attempt timed out.
Each signed object ID permits at most one PUT attempt that invocation.
S3 HEAD evidence is separate from the write responses.

One initial invocation has at most four PUTs, two bucket HEADs, eight object HEADs,
and one STS call.
One read-only resume adds up to two bucket HEADs, four object HEADs and one STS call.
The corrected maximum storage is 136,327,467 bytes, including the 12,587-byte sample.
At the earlier AWS example rates, even 20 S3 requests charged at the PUT rate and one
month of storage are under $0.00324.
The $0.01 staging-only proposal therefore still covers the first attempt and one resume
at those rates, subject to current Ohio pricing, retention and remaining balance.

## Reconcile with readback

```bash
bash scripts/run-bounded-pipeline.sh --stage --resume --environment course \
  --account "$SC_APPROVED_ACCOUNT" --profile "$SC_APPROVED_PROFILE" \
  --manifest target/hadoop-stage-manifest.json \
  --human-gate "$SC_STAGE_HUMAN_GATE" --receipt target/hadoop-stage-resume.json
```

This makes no PUT call.
It emits `VERIFIED` when all four objects match or exits nonzero with an `INCOMPLETE`
receipt if objects remain missing or a preflight fails.
An `INCOMPLETE` receipt lists conclusively absent keys as `MISSING`.
Use a fresh C13 approval and a new `APPROVED-STAGING-ATTEMPT-ID` for any remaining
PUTs, with only the missing object IDs in `APPROVED-STAGING-PUT-OBJECTS`.
Retain the old manifest and receipts, and allocate a new receipt path each time.

Receipts include `attemptId`, `approvedPutObjects`, `putAttempts`,
`estimatedCostUsd`, `approvedLimitUsd`, `budgetRemainingUsd` and `manifestSha256`.
`pendingObject` marks a started PUT without completed readback.
For the separately approved enable plan, take the observed `sourceETag` from a
`VERIFIED` receipt and use the sample hex SHA and artifact Base64 checksums as before.
NAT-off still requires exact terminal-run and cluster evidence under the Step 9 fence.
