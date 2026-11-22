# Phase 07 report

The [combined gate packet](../phase-08/gate-packet.md) records the current pending
human decisions and the separate committed and candidate check evidence.

Status: local Phase 7 approved by the final adversarial review.
The unparked local storage implementation and independent tests are recorded below.
The initial staging denial under P07-B4 was resolved after the human restored access.
The orchestrator resumed task commits and is preparing the phase-end checkpoint.
The human's later current-files decision resolved the P07-B7 vector staging block.
Commit `9bbbb37` records the current vector files and P07-T7/T8 evidence for both phases.
The P07-T1 kickoff evidence was committed separately, with shared notes reserved for
their final Phase 7 checkpoint version.

## Local evidence

The final vector repair report records a sourced `sbt check` with 107 core, 34 storage
and 347 contract tests passing, for 488 total and no failures.
One P07-B5 test was ignored.
The orchestrator also observed an isolated reconstructed Phase 7 source tree pass the
sourced check with 488 tests and one P07-B5 test ignored, with no Phase 8 source.
The independent P07-T7 report records 10 storage contract checks and eight rejected
offline preflight invocations.
It also records a mocked four-read CLI test.
The Phase 15 live command was not executed.
The final reviewer ran 18 unit tests and seven contract tests, with one parked test
ignored, and approved the local phase.

Evidence is filed in this directory with the original timestamped report names.
The kickoff, core contracts, SDK, storage and independent test work correspond to
P07-T1 through P07-T10 in `run-log.md`.
The last sourced check is in `20261122T095212Z-storage-engineer-P07-T6-addendum.md`.
The independent tests are in `20261122T094804Z-test-engineer-P07-T7.md`.
The final review is `review-final-report.md`.

The detailed API, schemas, conditional-write and replay behavior, vector metadata,
caller-supplied batch limits and SDK dependencies are in `modules/storage/MODULE.md`.
The local SDK uses four AWS Java v2 clients at 2.59.7.
The [AWS service limits](aws-service-limits.md) record cites current documentation and
compares it with the local caller-supplied limits and retry behavior.
Account-specific quotas, deployment configuration and actual AWS behavior remain open.

- S3 Vectors documents 500 vectors per put, a 20 MiB request limit and class-specific
  metadata limits, with caller-configured local caps and no active rate limiter.
- Neptune supports a queue of 64 loads when `queueRequest` is enabled.
- DynamoDB permits 400 KiB items, 2,048-byte partition keys and 1,024-byte sort keys.
- Titan Text Embeddings V2 accepts up to 8,192 tokens or 50,000 characters and returns
  1,024, 512 or 256 dimensions.

The linked record provides each AWS source URL, retry defaults and deployment gaps.

## Deferred live readback

The bounded Phase 15 readback command and fixture configuration are documented in
`tests/integration/storage-phase15.md`.
The command requires an approved environment, named AWS profile, cost and seeded
fixtures, and performs at most four read requests with one attempt each.

```sh
python3 tests/integration/storage_phase15.py --enable-aws \
  --profile "$SCHOLARCHAIN_APPROVED_PROFILE" --region us-east-2 \
  --config "$SCHOLARCHAIN_STORAGE_FIXTURES" --timeout 15
```

## Parked work

- P07-B1: bounded live AWS storage readback awaits Phase 15 authorization.
- P07-B2: optional hook inspection was denied.
- P07-B3: the orchestrator recovered both verbatim kickoff prompt copies.
  The original denied write remains recorded in the run log.
- P07-B5: documentation access is restored.
  Neptune CSV conformance, production immutable artifact verification, durable
  submission ledger and service-specific replay remain open.
- P07-B7: the current-files commit `9bbbb37` resolved vector and P07-T7/T8 staging.

P07-B6 was resolved when the authorized exact Scala probe exited 0.
The historical denial and retry output are recorded in `run-log.md`.

The denial evidence and unpark details are in `run-log.md` and Track 2 in `STATUS.md`.
