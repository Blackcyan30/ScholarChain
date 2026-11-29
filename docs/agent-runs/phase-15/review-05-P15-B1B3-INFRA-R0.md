HARNESS: claude-code
MODEL: opus (claude-opus-5-5), effort high

My verdict is REQUEST_CHANGES. The 100,000-works gate is effectively always true, and two realistic-input defects mean the scaled run cannot launch or cannot publish. I confirmed both by running the code.

| Req | Result |
|---|---|
| L1 | FAIL. Defaults and the over-bound refusal hold, but a producer object can never pass the checksum check (F3), and Hadoop keeps its 64 MiB limit (F4) |
| L2 | PASS. Only the exact key is used (workflow.tf:72/273, workflow_access.tf:101, data_access.tf:188) and the key must end in `.xml`. The tests have a gap (F10) |
| L3 | FAIL (F1) |
| L4 | PASS as rendered: scaling 1 to 3, 1 core, executors 1 to 8, 4 h and 5 h, termination on success and on failure. Missing pieces in F7 and F9 |
| L5 | PASS. Spark flags, binding and readers line up, and the Spark ceilings match (2 GiB, 8192). One problem in F11 |
| L6 | No unreviewed scale-out path: PASS. Cost: FAIL (F5) |
| L7 | course_experiment is MAJOR, owner is infra-engineer itself (scripts/**), so it is mis-routed (F6). `dblp-subset/` protection is MINOR (F12). Spot role is MAJOR (F9). Hadoop 64 MiB: the launcher side is MAJOR (F4) |

All findings are NEW:
- **F1 MAJOR**, bounded_hadoop_publication.py:309, phase12_ops.py:1402, emr.tf:119. The gate checks INPUT_RECORDS (all record types) against the manifest's own `works`, which only has to be at least 1. Repro: INPUT 120,000, ACCEPTED 50,000, min 102,000 passes `stage_counters`. Owner infra-engineer.
- **F2 MAJOR**, bounded_hadoop_publication.py:308. The check `REJECTS_WRITTEN == REJECTED` ignores FIELD_DROPS, which Hadoop's own invariant includes (JobSupport.scala:79). Repro: one invalid ORCID refuses the run after hours of EMR time. Owner infra-engineer.
- **F3 MAJOR**, workflow.tf:288 against fetch-dblp-subset.sh:102,118. The producer uploads in parts (`s3 cp -`, then `s3 mv`), so S3 never stores a FULL_OBJECT SHA-256. The run always ends in InvalidInput. Owner dataset-engineer, plus an infra contract test.
- **F4 MAJOR**, run_bounded_hadoop_step.sh:87, emr.tf:173. `--max-input-bytes` is never passed to Hadoop. The 1 GiB ceiling is above Hadoop's 512 MiB maximum. Repro: the example's 73,400,320 bytes exceed Hadoop's 67,108,864 default. Owners infra-engineer and hadoop-engineer.
- **F5 MAJOR**, emr.tf pipeline_profiles. Each of the two executions (Hadoop, then Spark) gets the full time window and both can scale out. Worst case (Spot priced at On-Demand, as the budget does) is $6.51 integrated and $8.14 burst, against $1.63 and $2.85 assumed. That totals about $25.8, above the $25 cap. Owner infra-engineer.
- **F6 MAJOR**, course_experiment.py:99,354,358,379. It rejects scaled workflows. Owner infra-engineer.
- **F7 MAJOR**, emr.tf:107-111. There is no fixed-capacity profile for the 100k input, so Experiment A (minimum capacity, spec 2015-2016) cannot be configured. Owner infra-engineer.
- **F8 MAJOR**, process. The author ran on sonnet, but infra-engineer is high tier (.agents/roles/infra-engineer.md:18). Owner orchestrator.
- **F9 MAJOR**, the Spot service-linked role and the EBS key grant are missing. The claim that EMR creates the Spot task group has no source in the repo. Owner infra-engineer, then a human plan.
- **F10 MINOR**. There are no negative tests for `.manifest.json` or `.xml.staging` keys. Owner infra-engineer.
- **F11 MINOR**, phase12_ops.py:1650, 1823. Without a binding, the reader limit goes from 64 MiB to 2 GiB, which contradicts the contract file. The 3,900 s operator wait does not cover a 4 to 5 hour run. Owner infra-engineer.
- **F12 MINOR**, data.tf:41, data_access.tf:54. Owner infra-engineer; the producer will need conditional writes.

I tried hostile and realistic inputs: path traversal, the producer's sibling keys, the bound plus one, mismatched label or key, a mixed sample and manifest, the timeout fit, and the hex-to-base64 conversion. All held.

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P15-B1B3-INFRA
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: git diff/status; unittest; terraform init -backend=false, validate, fmt -check, test; python3 -B repros of stage_counters
TEST RESULTS: `SC_RUN_SPARK_REPLAY=0 python3 -B -m unittest discover -s scripts/tests` - OK, 383 tests (skipped=3); `terraform test` - 8 passed, 0 failed
VALIDATION RESULTS: REQUEST_CHANGES (F1 to F12 above); terraform validate - Success; fmt -check - rc 0
ASSUMPTIONS: S3 supports FULL_OBJECT only for CRC checksums on multipart uploads (AWS behavior, not checked offline)
RISKS: I did not review the operator readback download size, window_teardown, runtime.tf, or whether EMR auto-creates the Spot task group
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: repair, then an adversarial re-review
