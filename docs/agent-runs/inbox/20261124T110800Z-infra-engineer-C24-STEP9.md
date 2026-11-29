HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: C24-STEP9
FILES CREATED: This report.
FILES MODIFIED: none
COMMANDS RUN: `rg`, `sed`, `cat`, `shasum -a 256`, `wc -c`, AWS public docs.
TEST RESULTS: none
VALIDATION RESULTS: Sample SHA-256 matched the bounded driver fixture
  `60070d172bf81e6afc44d8d1678e8a2ccb330a1713764cac1c21dca37c06a30f`.
  `wc -c` reported 12,587 bytes.
ASSUMPTIONS: Separate Hadoop and optional staged-input Spark proofs.
RISKS: Both workflow versions launch J01 alone.
  The current runner accepts URI syntax as evidence.
MANUAL ACTION REQUIRED: Later sign the itemized setup plan SHA-256 and cost,
  immutable staging, and separately the exact bounded runs under the $25 cap.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE:

- Infra-engineer, course `emr.tf`/`workflow.tf`: preflight sample S3 ETag/size
  and revision-keyed assembly SHA-256.
  Launch `scholarchain.hadoop.graphoutput.BoundedDblpGraphPipeline` on Hadoop-only
  EMR 7.14 with `--input s3://<raw>/<key> --source-sha256 <hex>`,
  `--output-base hdfs:///tmp/scholarchain/<run>/hadoop`,
  `--snapshot-label <label> --code-version <R> --reducers 1`.
  The driver stages verified XML and runs J01 → J07 → J08 → J09.
  Use `terminateCluster.sync` on success/failure, idle fallback and tagged
  reconciliation after timeout. [EMR 7.14][hadoop] · [Termination][terminate]
- Hadoop-engineer, `BoundedDblpGraphPipeline.scala`: add optional
  `--result-file <fresh-local-path>` for the primary-node publisher.
  Atomically emit versioned stage paths, IDs, lineage and receipt digests after J09.
  Test exact fixture results and absence on failure.
- Infra-engineer: publish metadata, stage evidence and J09 gzip parts by
  conditional PUT to `pipeline-work/<run>/hadoop/`; seal last with an inventory hash.
  Scope IAM to pinned reads, create-only output/log writes and read-only verification.
  In `phase12_ops.py`, verify the seal, inventory bytes, stage lineage, J09 v2
  and typed gzip rows against counters before success.
  Expect 264 accepted, zero J09 rejects and 107 v3 pairs.
- Build-engineer: reproducible Spark 4.1.3 assembly.
  Separate EMR Spark 8.2 uses its Scala 2.13.17 runtime first and consumes an
  independently pinned J09 inventory. [EMR Spark 8.2][spark]
- Offline checks: Bash syntax, `terraform fmt -check`, `init -backend=false`,
  `terraform validate`, ASL fixture checks and
  `python3 -B -m unittest discover -s scripts/tests -p test_phase12_ops.py`.
  Step 11 pricing needs reviewed release and publication/readback contracts.
  To cover both proofs in one setup plan, enable both bounded modes in that plan.

[hadoop]: https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-7140-release.html
[terminate]: https://docs.aws.amazon.com/step-functions/latest/dg/connect-emr.html
[spark]: https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-spark820-release.html
