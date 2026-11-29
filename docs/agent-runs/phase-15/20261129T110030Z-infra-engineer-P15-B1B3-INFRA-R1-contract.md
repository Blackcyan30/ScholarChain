HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5), per the work order

# P15-B1B3-INFRA R1 contract: names, limits and downstream effects

This replaces `20261129T095951Z-infra-engineer-P15-B1B3-INFRA-contract.md`, which stays
untouched.

## bounded_pipeline (emr.tf)

- `run_size`: `sample` (default), `baseline`, `integrated` or `burst`.
- `instance_type`: sample only m5.xlarge; larger sizes m6g.xlarge (default) or m5.xlarge.
- `hadoop_graph.input_max_bytes` (the label's bound) is at most 512 MiB, Hadoop's own
  `--max-input-bytes` maximum (launcher and Terraform both refuse more).
- `hadoop_graph.input_manifest` has the nine producer fields.
  Manifest `works` must be at least the run size's accepted-works floor.
  The stage `source_sha256` equals manifest `sha256`, `s3_key` equals `source_key`
  (must end in `.xml`, never `.manifest.json` or `.xml.staging`) and `bytes` is within
  `input_max_bytes`.
- `handoff.max_bytes` (default 2147483648) and `handoff.max_objects` (default 8192).

## Input object requirement (producer)

The staged DBLP subset must be one single PutObject sent with `--checksum-sha256`
(and `--if-none-match '*'`, see below).
S3 stores a FULL_OBJECT SHA-256 only for that.
A multipart upload (`aws s3 cp -`, `aws s3 mv`) has only a composite checksum.
Three gates then refuse the object with `ApprovedInputUnavailableOrOversize` or the launcher
message `Staged input has no FULL_OBJECT SHA-256`: the workflow `CheckInputSize`, and the
EMR launcher `head-object --checksum-mode ENABLED` (type, base64 digest and length).
Tests: `test_staged_object_needs_a_full_object_sha256_equal_to_the_signed_digest` and the
rendered `CheckInputSize` condition.
Raw bucket policy: the whole `dblp-subset/*` prefix is create-only (PutObject needs
`if-none-match`) and undeletable, like `bounded/dblp/*`.
The producer therefore needs conditional writes and cannot delete a staging key there.

## Run profiles (emr.tf, locals.pipeline_profiles)

Each of the Hadoop and Spark executions runs its own cluster and gets its own window;
the two sum to the run window.
A step limit is its window minus 3000 s (24 cluster polls, seal check, one 1440 s
termination).

| size | Hadoop window / step / job | Spark window / step | total | floor (J01 ACCEPTED) | Spot |
| --- | --- | --- | ---: | ---: | --- |
| sample | 3420 / 960 / 360 | 3420 / 600 | - | 0 | no |
| baseline | 6000 / 3000 / 2000 | 4800 / 1800 | 3 h | 100000 | no |
| integrated | 7200 / 4200 / 3200 | 7200 / 4200 | 4 h | 100000 | no |
| burst | 7200 / 4200 / 3200 | 10800 / 7800 | 5 h | 250000 | Spark only |

- Publish limit 600 s for the larger sizes (150 s for the sample).
- Burst Spark: managed scaling min 1, max 3, max core 1, max On-Demand 1 (one On-Demand
  core plus at most two Spot task nodes), dynamic allocation 1 to 8 executors.
  Every other execution has no scaling policy and fixed executors.
- Worst-case cost per profile is in `...-P15-B1B3-INFRA-R1-costs.md`.

## Accepted-works gate (publisher, launcher, binding)

- The floor comes from `dataset-manifest.yaml` `bounded_producer.accepted_gate`, not from the
  manifest `works`: J01 `ACCEPTED_RECORDS >= floor`, else the publisher fails before the
  seal and so before any Spark run.
- Reject invariant (as Hadoop `JobSupport.reconcile`):
  `REJECTS_WRITTEN = REJECTED_RECORDS + FIELD_DROPS` (a missing FIELD_DROPS is 0).
- Launcher: 20 pinned arguments, passes `--max-input-bytes "$source_bytes"` to the jar.
  The publisher takes `--source-sha256`, `--min-accepted-works`, `--max-bytes`,
  `--max-objects`.
- Terraform output `pipeline_run_binding` (always `jsonencode`d per mode, so numbers stay
  numbers): `maxInputBytes`, `maxInputObjects`, `executionSeconds` (the execution's window),
  and for Hadoop `sourceSha256` and `minAcceptedWorks`.
  Readback reports `hadoopAcceptedRecords` and `hadoopInputRecords`.
- Operator wait: `executionSeconds + 480` when signed, else 3900 (sample); the Spark
  readback reader keeps 64 MiB without a signed `maxInputBytes`.

## Human prerequisites for burst

- `AWSServiceRoleForEC2Spot` must exist (once per account), created by a human:
  `aws iam get-role --role-name AWSServiceRoleForEC2Spot || aws iam create-service-linked-role --aws-service-name spot.amazonaws.com`
- The burst Spark plan adds one `aws_kms_grant.emr_spot` on the EBS key for that role
  (the eight operations of the EC2 Spot user guide).
  Applying it needs the role and `kms:CreateGrant` on the key; Terraform never manages the
  role.
- `scripts/lib/course_cleanup_plan.py` treats every `aws_kms_` type as protected; the grant
  exists only while a burst Spark configuration is deployed.

## Names the other owners align with

- Spark flags `--max-input-bytes`, `--max-input-objects` (always from `handoff`).
- Producer: single conditional PutObject for the `.xml` object and its `.manifest.json`.
- `course_experiment.py` accepts experiment A on a fixed workflow (sample or larger pin,
  windows up to 10800 s) and experiment B only on the burst Spark workflow with the exact
  scaling bounds above.
