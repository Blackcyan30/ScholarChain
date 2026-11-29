# Phase 15 findings deferred

Format: ID, severity, file:line, one sentence, review path.
"n/a" means the review gives no line.
Sources: the code-reviewer reports saved as `review-NN-*.md` in this folder.
No saved re-review exists for the dataset repair (R3).
Recheck each item against the current code at the deferred sweep.

## Open decisions and process

- P15-D1 | MINOR | `infra/terraform/environments/course/workflow.tf:224` | F9 count-0
  doubt: no AWS page confirms that RunJobFlow or the Step Functions createCluster accepts
  a Spot task group at count 0 at launch.
  Decision at the Phase 15 gate: start the Spot group at 1 node at the On-Demand price
  cap, $0.2035/h, at most $0.61 for 3 h, which adds $0 to the priced worst case.
  Owner: infra-engineer, human at the gate. [Review][r7]
- P15-D2 | MAJOR (process) | `inbox/...infra-engineer-P15-B1B3-INFRA.md` | The author of
  the B1B3 infra work ran on sonnet while infra-engineer is high tier (F8, R0 and R1);
  this goes to the human. Owner: orchestrator. [Review][r6]
- P15-D3 | MINOR | `infra/terraform/environments/course/runtime_access.tf:n/a` | The
  mantle `Resource "*"` could narrow to
  `arn:aws:bedrock-mantle:us-east-2:<account>:project/*` once a smoke proves the ARN, and
  first access may need an `aws-marketplace:Subscribe` subscription. [Review][r10]

## Dataset (owner dataset-engineer)

- P15-D4 | MINOR | `datasets/scripts/fetch-dblp-subset.sh:n/a` | `--source-sha256` is
  recorded in the manifest without being checked (R1 deferred; the upload was rewritten
  in R2, so recheck). [Review][r2]
- P15-D5 | MINOR | `datasets/scripts/fetch-dblp-subset.sh:n/a` | The final object is not
  re-checked after `aws s3 mv` (R1 deferred; recheck after the R2 put-object rewrite).
  [Review][r2]
- P15-D6 | MINOR | `tests/module-unit/datasets/...` floor test | A dead `if False else`
  in the floor test. [Review][r3]
- P15-D7 | MINOR | `datasets/scripts/fetch-dblp-subset.sh:n/a` | Caps up to 5 GiB go
  past Hadoop's 512 MiB ceiling; the launcher refuses them. [Review][r3]
- P15-D8 | MINOR | `common.sh` (shared change) | The `common.sh` md5 edit should be listed
  as a shared change in `STATUS.md`. Owner: documentation-engineer, part 2 of
  C14-MILESTONE-P11-P13. [Review][r2]

## Hadoop (owner hadoop-engineer)

- P15-D9 | MINOR | `tests/module-unit/hadoop/.../BoundedDblpGraphPipelineSuite.scala:347`
  | Hadoop test item: no test passes `--max-input-bytes` through `main` (lines 468, 481),
  so a typo in the flag would show only on EMR. [Review][r4]
- P15-D10 | MINOR | `BoundedDblpGraphPipelineSuite.scala:20-21` | Hadoop test item:
  the 10 min timeout covers the whole suite, and the large test takes about 170 s and
  130 MiB on every `sbt check`, leaving files behind if killed. [Review][r4]
- P15-D11 | MINOR | `modules/hadoop/MODULE.md:n/a` | MODULE.md does not document the new
  `--max-input-bytes` flag. Owner: documentation-engineer. [Review][r4]
- Review findings 3 and 4 of the Hadoop review (the `REJECTS_WRITTEN` check and the
  launcher flag) were routed to infra-engineer and show CLOSED as F2 and F4 in the
  B1B3 R1 review. [Review][r6]

## Infra B1B3 (owner infra-engineer), R1 deferred

- P15-D12 | MINOR | `scripts/lib/bounded_hadoop_publication.py:n/a` | Any J09 reject
  row fails the publication closed. [Review][r6]
- P15-D13 | MINOR | `scripts/lib/phase12_ops.py:n/a` | The operator readback downloads
  up to 2 GiB to the host with a 420 s timeout. [Review][r6]
- P15-D14 | MINOR | `scripts/lib/bounded_hadoop_publication.py:n/a` | Burst Spark can
  consume a non-burst Hadoop publication. [Review][r6]
- P15-D15 | MINOR | `infra/terraform/environments/course/emr.tf:n/a` | NAT hours in the
  gap between the two stages are not in the priced worst case. [Review][r6]
- P15-D16 | MINOR | `experiments/phase15-course/b-burst.json:27` | `accepted_works_floor`
  still read 100000 at R2 (nothing reads the field); owner experiment-engineer; the
  P15-B1-EXP-R1 report lists the file as modified and the R2 review approved it.
  [Review][r7]

## Infra B4 and Luna (owner infra-engineer), R1 findings

- P15-D17 | MINOR | `infra/terraform/environments/course/runtime.tf:452` | R1: exact
  capacity could scale in under a late metric.
  The P15-INFRA-MINORS report says the wake policy is now +1
  ChangeInCapacity; no re-review is saved. [Review][r10]
- P15-D18 | MINOR | `runtime.tf:123` | R2: with alarms off and worker min 0, target
  tracking can drain the worker to 0.
  P15-INFRA-MINORS adds a precondition; unreviewed. [Review][r10]
- P15-D19 | MINOR | `runtime_access.tf:177` | L1: a null model ID renders a null IAM
  condition.
  P15-INFRA-MINORS gates the count and validates the model ID; unreviewed. [Review][r10]
- P15-D20 | MINOR | `scripts/lib/course_cleanup.py:n/a` | Not checked: that a scaling
  policy's Terraform ID is its name, and the egress to bedrock-mantle. [Review][r10]

## Spark (owner spark-engineer), review R1 verdict APPROVE

- P15-D21 | MINOR | `tests/module-unit/spark/.../SparkExportSuite.scala:1234` | Spark test
  name: the test says "grows" but now hits the upfront size check; naming only.
  [Review][r11]

## Experiments (owner experiment-engineer), review R2 verdict APPROVE

- P15-D22 | MINOR | `experiments/phase15-course/validate_drafts.py:59-72` | The YAML
  parser gaps: it accepts three inputs that are not valid YAML (`102000#x`, a
  misindented sibling and a duplicate key); impact is small because the sha pin and the
  hard-coded BOUNDS still hold. [Review][r13]
- P15-D23 | MINOR | `experiments/phase15-course/test_validate_drafts.py:197` | The
  burst-250k replace changes nothing, so no comment on a burst-250k line is tested.
  [Review][r13]

[r2]: review-02-P15-B1-DATASET-R1.md
[r3]: review-03-P15-B1-DATASET-R2.md
[r4]: review-04-P15-B1-HADOOP-R0.md
[r6]: review-06-P15-B1B3-INFRA-R1.md
[r7]: review-07-P15-B1B3-INFRA-R2.md
[r8]: review-08-P15-B2-SPARK-R0.md
[r10]: review-10-P15-B4-INFRA-R1.md
[r11]: review-11-P15-B2-SPARK-R1.md
[r13]: review-13-P15-B1-EXP-R2.md
