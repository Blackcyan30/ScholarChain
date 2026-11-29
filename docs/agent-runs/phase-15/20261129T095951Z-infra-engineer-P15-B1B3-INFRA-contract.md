# P15-B1B3-INFRA contract: names, limits and downstream effects

## bounded_pipeline additions (emr.tf)
- `run_size`: sample (default), integrated or burst.
- `instance_type`: sample only m5.xlarge; scaled m6g.xlarge (default) or m5.xlarge.
- `hadoop_graph.input_max_bytes` (the label's bound, at most 1 GiB) and
  `hadoop_graph.input_manifest` with the nine producer fields.
  The stage config `source_sha256` must equal manifest `sha256`.
  Manifest `s3_key` must equal `source_key`, `snapshot_label` must equal the config label,
  and `bytes` must not exceed `input_max_bytes`.
- `handoff.max_bytes` (default 2147483648) and `handoff.max_objects` (default 8192).

## Run profiles (emr.tf, locals.pipeline_profiles)

| size | execution | Spark step | Hadoop step | Hadoop job / publish | partitions |
| --- | ---: | ---: | ---: | ---: | ---: |
| sample | 3420 | 600 | 960 | 360 / 150 | 2 |
| integrated | 14400 | 11400 | 11400 | 10400 / 600 | 16 |
| burst | 18000 | 15000 | 15000 | 14000 / 600 | 16 |

Scaled sizes: managed scaling in Instances, min 1, max 3, max core 1, max On-Demand 1
(so 1 On-Demand core plus at most 2 Spot task nodes).
Spark dynamic allocation: min 1, initial 2, max 8 executors, 1 core and 2g each.
The tests assert the worst-case path (24 cluster polls, one terminate task) plus 600 s
fits inside each execution timeout.

## Names the other owners must align with
- Spark flags passed: `--max-input-bytes` and `--max-input-objects` (spark-engineer's
  names), always from `handoff`.
  Run manifest parameters `maxInputBytes` and `maxInputObjects` (strings) are compared in
  `verify_spark_publication` when the binding signs them.
- Terraform output `pipeline_run_binding` gains `maxInputBytes` and `maxInputObjects`
  (both modes) and, for hadoop-j09, `sourceSha256` and `minInputWorks`.
  The bounds are all-or-none and optional in `pipeline_binding`, so older receipts keep
  sample defaults.
- Publisher flags: `--source-sha256`, `--min-input-works`, `--max-bytes`, `--max-objects`.
  The sample keeps 256 objects and 64 MiB; other inputs use the signed bounds, with the
  publisher's own object count held to one S3 listing page (1000).
- Readback adds `sourceSha256`, `hadoopAcceptedRecords` (J01 ACCEPTED_RECORDS) and
  `hadoopInputRecords` (J01 INPUT_RECORDS).
  `acceptedRecords` stays the J09 total.
  A post-Hadoop gate of ACCEPTED_RECORDS >= 100,000 can read `hadoopAcceptedRecords` from
  `evidence["hadoopReadback"]` in the run receipt.

## Downstream effects left for their owners
- `scripts/lib/course_experiment.py` still pins 12587 bytes and fixed instance groups in
  its stage and signed-limit checks, so it rejects a scaled or larger workflow.
- The Hadoop jar `BoundedDblpGraphPipeline.SourceLimit` is 64 MiB.
  hadoop-engineer must raise it before a larger input can run.
- Producer keys sit under `dblp-subset/`, outside the protected `bounded/dblp/*` raw
  prefix of `data.tf` line 41 and `data_access.tf` line 54.
  Create-only protection of the input object does not cover them (not edited, outside the
  work order's file list).
- Spot needs the `AWSServiceRoleForEC2Spot` service-linked role.
  AmazonEMRServicePolicy_v2 does not create it, and the EBS key policy may need to allow
  it (IAM change, human decision).
- Spark launches now always pass `--max-input-bytes` and `--max-input-objects`, so the
  Spark assembly of the approved revision must include spark-engineer's change.
