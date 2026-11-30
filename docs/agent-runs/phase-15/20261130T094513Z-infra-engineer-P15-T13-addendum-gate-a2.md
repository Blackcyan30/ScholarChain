# P15-T13 gate A'' draft at 33b5690 (infra-engineer) - NOT SIGNABLE: plan pending

Report: `20261130T094513Z-infra-engineer-P15-T13-addendum.md`.
Nothing here is approved, and nothing here has written to AWS.
`IN` is `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14`.
`<A2-PLAN>` is still open: plan.sh failed with `could not start terraform`.
Fill it with `planSha256` from `IN/course-p15-33b5690-a2.tfplan.receipt.json` once
the receipt and `shasum -a 256` agree.

## A'': starts off at 33b5690, staging p14-stage-8, no image lines

```text
APPROVED-COMMIT: 33b56904a8a1714313be823e8514d05d7f8a4e57
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: <A2-PLAN>
COST-ESTIMATE-USD: 0.10
BUDGET-REMAINING-USD: 24.40
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: 33b56904a8a1714313be823e8514d05d7f8a4e57
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: 762197749394
APPROVED-STAGING-AWS-PROFILE: scholarchain-project
APPROVED-STAGING-MANIFEST-SHA256: 0f6a1fa3a101e0d8403fb090b6b4544fad421eb5a371c7c59edfe62a8feba4cd
APPROVED-STAGING-ATTEMPT-ID: p14-stage-8
APPROVED-STAGING-PUT-OBJECTS: hadoopJar,publisher,ops,sparkJar
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.01
STAGING-BUDGET-REMAINING-USD: 24.30
```

- Cost 0.10: NAT, EIP and KMS from the A'' apply to the Spark start, about 1.9 h at
  $0.05 an hour (the P15-T10 estimate); the plan's own updates are free.
- Budget 24.40: the conservative figure (24.60 less about 0.20 for p15-hadoop-100k-2).
  The staging budget is that less the A'' cost, as in the signed B' block.
- Staging: `IN/hadoop-stage-manifest-33b5690.json`, dry run exit 0, prefix
  `releases/33b5690.../jobs/`.
  The JAR, publisher and ops checksums equal the tfvars values (unchanged since bcafbc8).
- Tfvars: `IN/course-p15-33b5690-a2.tfvars`, SHA-256
  `e23bea01453060c123f203d7116abe31511603c29b566d6d1978f25b587f3617`.
- Expected plan: 0 to add, 2 to change (state machine disabled and published,
  `pipeline_emr[0]` deny added), 0 to destroy.
  Stop if: it shows any delete or replace.
