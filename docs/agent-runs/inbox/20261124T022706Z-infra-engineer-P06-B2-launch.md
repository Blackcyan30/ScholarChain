# P06-B2 staged Spark proof

Apply the attached diff only after review, on the Track 2 workflow base
`c380790c706dfabae02dce9fe0143ee1f0cdb66c` or its reviewed successor.
This is a prospective proof, with no AWS calls or Terraform plan in this work order.
The Hadoop-only mode remains a J01 extraction proof on EMR 7.14.0.
The Spark-only mode starts from a separately staged J09 export and Phase 5 decisions.
It does not run a new full raw-to-graph pipeline on AWS.

## Local artifact binding

Use the actual archived J09 v2 run `22b222d5ff10d5ecc7464cbe28212054`.
Use actual archived entity run `ad8dbcdda0e404ce4076772009c3f6f7`.
These outcomes have 47 accepted, 13 conflicts, 12 unresolved and zero rejected.
The bundle retains the empty rejected object in the provenance ledger.
The input inventory and Spark arguments select the three populated outcome files.
The standalone offline bundle produced 26 objects totaling 135,199 bytes
with the test bucket name `scholarchain-course-example-curated`.
Its inventory had 20 J09 entries and three decision entries.
When the actual curated bucket is known, rebuild the inventory for its exact S3 URI.
The inventory SHA changes when its decision URIs change.

```bash
cd /Users/talha/dev/ScholarChain
j09_base=/private/tmp/scholarchain-p04-locale.pATlou/ordinary
j09_path="$j09_base/snapshot=dblp.sample"
j09_path="$j09_path/run_id=22b222d5ff10d5ecc7464cbe28212054"
j09_path="$j09_path/J09-graph-candidate-export"
phase5_path=/tmp/scholarchain-p05-b357-review.R2cXyIK7/batch
snapshot=p06-22b222d5-ad8dbcdd
j09_sha=08953d7d3ca42c0444b822f24c39e57305ed3e42901b07f380031342c2a2c0e1
phase5_sha=e8d8efb221899d62ce66be50ef7a354fa7b50ab83365f30f86d2aa25f3097f25
proof_dir="$(mktemp -d /tmp/scholarchain-approved-spark-proof.XXXXXX)"
python3 -B scripts/lib/prepare_spark_proof.py \
  --j09 "$j09_path" --phase5 "$phase5_path" \
  --s3-prefix "s3://$CURATED_BUCKET/bounded/j09/$snapshot/" \
  --bundle "$proof_dir/bundle" \
  --j09-manifest-sha256 "$j09_sha" --phase5-manifest-sha256 "$phase5_sha"
```

Obtain `CURATED_BUCKET` from the reviewed course environment.
Stage the files under `$proof_dir/bundle/objects/` at the exact URIs in
`$proof_dir/bundle/objects.tsv`, using a separately approved staging operation.
The bucket only accepts create-only writes.
Each small input must use a single AES256-encrypted PUT with `If-None-Match: *`.
Read back ETag, content length and full-object SHA-256 after staging.
Compare all three to the bundle before using the generated config.
The script predicts ETags for single-part AES256 uploads.
The exact S3 upload and verification remain unexecuted.

For the release JAR, require the reviewed commit and its artifact bytes.
The candidate Spark 4.1.3 JAR SHA-256 is:

```text
74a923768c7e342268adf79d71d2809359dd2def35e13aa2bc7d47523188312f
```

The corresponding Base64 checksum is:

```text
dKkjdox+NCJorfedcdKAk1ndLe814TqivH1HUjGIMS8=
```

This is a local package identity pending final replay and release approval.
Bind the final reviewed JAR at `s3://<artifact>/releases/<commit>/jobs/<jar>`.
Stage it create-only with a full-object SHA-256, then verify
`HeadObject(ChecksumMode=ENABLED).ChecksumSHA256` against its local digest.
Use the following to write a JSON fragment for the reviewed course tfvars.
Set `APPROVED_REVISION`, `SPARK_JAR_BASENAME`, and `EXISTING_EBS_KMS_KEY_ARN`
from the approved release and existing environment.
Set `SPARK_JAR_CHECKSUM_B64` from the final verified local JAR.

```bash
jq --arg revision "$APPROVED_REVISION" \
  --arg snapshot "$snapshot" --arg kms "$EXISTING_EBS_KMS_KEY_ARN" \
  --arg jar "$SPARK_JAR_BASENAME" --arg checksum "$SPARK_JAR_CHECKSUM_B64" \
  '{bounded_pipeline:{revision:$revision,snapshot_label:$snapshot,
     ebs_kms_key_arn:$kms,
     spark:(. + {jar:$jar,jar_checksum_sha256:$checksum,start_year:1989,
                 end_year:2026,comparison_end_year:2009})}}' \
  "$proof_dir/bundle/spark-inputs.json" > "$proof_dir/proof.auto.tfvars.json"
```

Review the merged tfvars alongside the pre-existing network and environment settings.
The new config is part of a saved plan requiring a separate review and signature.
The existing approved plan workflow is the only way to activate it.

## One paid proof, only after the human approves the exact operation

This is a proposed one-run approval, with an estimate of **$0.75** and an
explicit maximum of **$2 incremental**, or less if the remaining budget is below $2.
It assumes the existing course foundation and NAT are already provisioned.
It covers no new VPC, NAT, database, network widening, or other setup operation.
Confirm IAM, release availability in `us-east-2`, budget, and artifact staging first.

| Item | Planning allowance |
| --- | ---: |
| Two m5.xlarge at $0.20 EC2 ceiling plus $0.048 EMR each, up to one hour | $0.50 |
| Two bounded EBS allocations, up to one hour | $0.04 |
| Existing NAT and its public IPv4, reserve two billed hours | $0.10 |
| NAT data, reserve up to 1 GiB | $0.05 |
| S3 proof data and requests, step transitions, KMS and bounded logs | $0.06 |
| Total estimate | $0.75 |

The exact live EC2 rate, EBS layout and current account charges need rechecking.
The EMR rate is from the public Ohio price list.
The Amazon VPC pricing examples use $0.045 per NAT-hour and GiB processed.
The S3 gateway endpoint already exists in the course plan.
EMR is fixed at one primary and one core with no Spark-mode scaling.
The workflow deadline is 45 minutes, with a ten-minute Spark step limit.
EMR idle auto-termination is five minutes.
The 30-minute receipt poll may end before the workflow does.
Retain that execution ARN, keep watching to terminal state, and never resubmit it.
Have the approved operator available throughout the run to reconcile termination.
If the cluster remains live or incremental costs approach the cap, stop new work and
use only the already approved cleanup path, or obtain separate emergency approval.
The resulting receipt requires observed cluster state `TERMINATED`.
The approved course cleanup sequence and versioned evidence retention remain separate.

[Public Ohio EMR price list][emr-price]
[AWS VPC pricing][vpc-price]
[EMR Spark 8.2 release notes][release]

## Launch and read back

Require the clean approved release on main, the deployed approved plan, and the
human-owned run gate with commit, target, profile, state-machine ARN, run ID,
estimate and limit.
Set each shell variable to the exact human-approved value.
`P06_RUN_ID` must be one fresh lowercase identifier, with no prior output.

```bash
scripts/run-bounded-pipeline.sh \
  --environment course --account "$APPROVED_AWS_ACCOUNT" \
  --profile "$APPROVED_AWS_PROFILE" \
  --human-gate docs/agent-runs/phase-14/human-gate.md \
  --state-machine-arn "$APPROVED_STATE_MACHINE_ARN" \
  --run-id "$P06_RUN_ID" --wait-seconds 1800 \
  --receipt "$proof_dir/spark-cloud-receipt.json"
jq -e '.status == "SUCCEEDED"
  and .sparkReadback.clusterState == "TERMINATED"
  and .sparkReadback.releaseLabel == "emr-spark-8.2.0"' \
  "$proof_dir/spark-cloud-receipt.json"
jq '{output,sparkReadback}' "$proof_dir/spark-cloud-receipt.json"
```

Spark writes in HDFS staging and publishes to the exact curated prefix.
The final folder is under
`pipeline-work/<workflow-run>/spark/run_id=<graph-run>/window=1989-2026/`.
The workflow checks the five root control files and the exact output window.
The operator script then independently HEADs the immutable JAR and describes EMR.
It downloads the root marker and publication index and checks their SHA-256.
It reads every named object once and verifies the exact byte SHA-256.
It validates each load-manifest URI and content hash, including the Neptune CSV index.
It checks the runtime, approved code revision, input inventory and decision digests.
The receipt contains the exact index, manifest, counter and durable cluster log paths.
The verifier holds at most one bounded readback object on disk at a time.
An independent local mirror check read 677 files and 42 load manifests,
totaling 3,429,985 bytes, from the earlier archive probe.
Managed Spark runtime and durable post-termination logs are pending live evidence.

[emr-price]:
  https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/ElasticMapReduce/current/us-east-2/index.json
[vpc-price]: https://aws.amazon.com/vpc/pricing/
[release]: https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-spark820-release.html
