# One bounded Hadoop sample in Ohio

The first decision is permission to save one inert foundation plan in `us-east-2`
with up to **$0.01** for remote-state reads and locking.
The full sequence has an estimated cost of **$5.40** and a **$6.00** aggregate ceiling
against the $25 course budget.
It needs at least $6 in verified unspent course balance, a named approved profile and
AWS account, and the existing state backend.
The course balance and target remain unverified.
Each later live action needs a separate C13 decision. [C13][decisions].

## Scope and success

- Candidate source `fd2a72d3301f0c67e23e8f58a2ff71217733790d`.
  The exact candidate checkout and JAR manifest are pending. [Local record][report].
- Run one `hadoop-j09` Standard Step Functions execution with one fixed primary and
  one fixed core `m5.xlarge` on-demand instance on EMR 7.14.0.
  Run J01, J07, J08 and J09 on one 12,587-byte DBLP sample, with no scaling.
  The sample SHA-256 is
  `60070d172bf81e6afc44d8d1678e8a2ccb330a1713764cac1c21dca37c06a30f`.
  The Hadoop-only workflow leaves the legacy Spark path inactive. [Definition][flow].
- Expect 264 accepted J09 rows, zero J09 rejects and 107 v3 coauthor pairs from the
  checked-in sample.
  Local J01 produced one reject. [Local receipt][local].
- Preserve the exact Step Functions version and execution ARNs, cluster ID and
  termination time, logs pointer and immutable staging and deployment receipts.
  The independent readback verifies the sealed publication at the exact run prefix,
  including the J09 manifest, input inventory, four stage receipts and counters.
  Keep readback and drain evidence with the reviewed SHA-256s. [Step 9 operator][ops].

## Estimated charges

Public on-demand rates checked for Ohio on November 24, 2026.
The figures reserve one billing month for retained items and assume zero free credits.

| Meter and allowance | Estimate |
| --- | ---: |
| EC2, 2 instances × 1.25 h × $0.192 | $0.48000 |
| EMR surcharge, 2 instances × 1.25 h × $0.048 | $0.12000 |
| EBS, 128 GiB gp2 × $0.10 and 30 GiB gp3 × $0.08, 75 min | $0.02639 |
| NAT, 4 h × $0.045 and 0.25 GB × $0.045 | $0.19125 |
| One public IPv4 for NAT, 4 h × $0.005 | $0.02000 |
| S3, 1 GB-month, 2,000 tier 1 and 5,000 tier 2 requests | $0.03500 |
| Step Functions Standard, 200 transitions × $0.000025 | $0.00500 |
| CloudWatch logs, 0.1 GB × ($0.50 ingestion + $0.03 storage) | $0.05300 |
| One CloudWatch dashboard, one month | $3.00000 |
| One existing customer-managed KMS key and 2,000 requests | $1.00600 |
| One existing EMR TLS secret and 1,000 calls | $0.40500 |
| Backend and other metered calls, including plan allowance | $0.05000 |
| **Itemized estimate** | **$5.39164** |
| **Rounded estimate and proposed total ceiling** | **$5.40 / $6.00** |

S3 uses $0.023 per GB-month, $0.005 per 1,000 tier 1 requests, and $0.0004
per 1,000 tier 2 requests.
Its allowance includes up to $0.01 for staging.
KMS includes $1 per key-month and $0.03 per 10,000 applicable requests.
Secrets Manager includes $0.40 per secret-month and $0.05 per 10,000 calls.
The estimate assumes 720 hours per billing month for the EBS calculation.
[EC2][ec2], [EMR][emr], [EBS][ebs], [VPC][vpc], [S3][s3],
[Step Functions][sfn], [CloudWatch][cw], [KMS][kms], [Secrets Manager][secrets].

Review the saved plans for expected creates, paid resources and retention before
signing.
Keep Neptune, public ingress, metered alarms and general cleanup disabled.
Leave ECS desired counts at zero and the vector and model workloads unused.
Verify existing KMS and TLS prerequisites without provisioning them ad hoc.
The 75-minute and four-hour figures are budgeting allowances.
Paid enablement is blocked until the shutdown requirement below is satisfied.
Reprice with the actual resource plan, retention and account balance before each
signature.
Continuing retention beyond one month needs its own cost accounting.

## Local candidate and first live command

The human owns the clean candidate checkout at the exact source SHA.
Run these commands from its root and create the ignored output directory first.
The local dry run builds the Hadoop release from a fresh Git export through the queue.
It emits a manifest that pins the checkout ID and hashes, with no AWS calls.
Save the printed SHA-256 before requesting upload. [Staging contract][stage1].

```sh
mkdir -p target
bash scripts/run-bounded-pipeline.sh --stage --dry-run --environment course \
  --account "$SC_APPROVED_ACCOUNT" --profile "$SC_APPROVED_PROFILE" \
  --manifest target/hadoop-stage-manifest.json
```

After C13 approval, save only the inert foundation plan below.
Use an approved existing backend and variables with no `bounded_pipeline`, NAT,
public ingress or running services.
The wrapper first verifies the target identity.
Save the plan and wrapper sidecar for review, without applying either.
The `--cost-usd` value records the prospective apply and retention estimate in the
sidecar.
The cost authority for saving this plan is separately capped at $0.01.

```sh
bash scripts/plan.sh --environment course --operation foundation \
  --account "$SC_APPROVED_ACCOUNT" --profile "$SC_APPROVED_PROFILE" \
  --backend-config "$SC_BACKEND_CONFIG" --var-file "$SC_FOUNDATION_VARS" \
  --plan target/course-foundation.tfplan --cost-usd 4.50
```

## Later actions requiring separate signatures

1. **Inert foundation.** Review the changes, backend and variable hashes and cost.
   The human signs the exact plan SHA-256, candidate SHA, environment and budget
   in the selected gate on local main.
   Assign the approved role and profile per gate.
   Apply through the deploy wrapper to establish the inert workflow and buckets.

   ```sh
   bash scripts/deploy.sh --environment course --account "$SC_APPROVED_ACCOUNT" \
     --profile "$SC_APPROVED_PROFILE" --backend-config "$SC_BACKEND_CONFIG" \
     --plan target/course-foundation.tfplan --human-gate "$SC_FOUNDATION_HUMAN_GATE" \
     --receipt target/course-foundation-receipt.json
   ```

2. **Stage exactly four objects.** Sign the dry-run manifest hash and checkout,
   attempt ID, account, profile, scope and a $0.01 limit.
   Authorize sample, Hadoop JAR, publisher and operator script.
   One upload plus one read-only resume permits up to four PUTs, 16 HEADs and
   two STS calls.
   The resume can run after the upload exits and requires a new receipt path under
   the same approval.
   A write retry needs a fresh approval and exact missing objects.
   [Signing fields and commands][stage1], [attempt limits][stage2].

   ```sh
   bash scripts/run-bounded-pipeline.sh --stage --upload --environment course \
     --account "$SC_APPROVED_ACCOUNT" --profile "$SC_APPROVED_PROFILE" \
     --manifest target/hadoop-stage-manifest.json \
     --human-gate "$SC_STAGE_HUMAN_GATE" --receipt target/hadoop-stage-receipt.json
   ```

   ```sh
   bash scripts/run-bounded-pipeline.sh --stage --resume --environment course \
     --account "$SC_APPROVED_ACCOUNT" --profile "$SC_APPROVED_PROFILE" \
     --manifest target/hadoop-stage-manifest.json \
     --human-gate "$SC_STAGE_HUMAN_GATE" --receipt target/hadoop-stage-resume.json
   ```

3. **Enable, currently blocked.** Require a `VERIFIED` staging receipt and a
   verified, reproducible, separately authorized shutdown procedure for a
   never-started or absent execution.
   The candidate scripts provide no such procedure.
   If Step Functions never creates the approved execution, there is no terminal
   receipt for NAT-off.
   Read-only resume can recover a run that exists but cannot create a missing
   terminal receipt.
   Keep NAT and workflow starts disabled until that shutdown procedure is verified
   and approved under C13.
   The first inert plan remains independent. [Drain constraints][drain].

   Set the sample ETag without quotes, sample hex SHA-256, and three asset Base64
   SHA-256 checksums from the verified evidence.
   Set `bounded_pipeline` to the candidate revision and `hadoop-j09`, allow starts,
   and enable private egress. [Example variables][vars].
   Use the same plan command with operation `foundation`, the enable variables,
   a new enable plan path and a newly itemized estimate.
   The enable plan must contain a fully known state-machine definition.
   Review and sign the exact enable plan SHA.
   Apply via the same deploy wrapper with the enable plan, gate and a new receipt
   that identifies the published version.
   Before paid enablement, line up the exact-run launch, disable and NAT-off
   operators, and confirm the permissions and budget for ambiguity resolution.

4. **Run once.** Sign the run ID, base and versioned workflow ARNs, enable plan SHA,
   deployment receipt SHA, commit, account, profile and limit against the balance.
   Keep the 3,900-second default poll and readback budget. [Approval checks][ops].

   ```sh
   bash scripts/run-bounded-pipeline.sh --environment course \
     --account "$SC_APPROVED_ACCOUNT" --profile "$SC_APPROVED_PROFILE" \
     --state-machine-arn "$SC_WORKFLOW_ARN" \
     --run-id "$SC_RUN_ID" --plan "$SC_ENABLE_PLAN" --human-gate "$SC_RUN_HUMAN_GATE" \
     --deployment-receipt "$SC_ENABLE_RECEIPT" --receipt target/course-hadoop-run.json
   ```

   Resume an ambiguous response with the same arguments plus `--resume` and a
   fresh receipt.
   The resume is read-only.
   Retain evidence of the manifest, publication seal, counters and exact cluster
   termination before acceptance.

5. **Disable, drain and turn NAT off.** Save and sign another `foundation` plan
   for the same pipeline with `pipeline_accepts_new_runs=false` and private
   egress still enabled.
   Apply through the deploy wrapper to fence additional starts.
   The approved operator needs `states:GetExecutionHistory` for the exact run.
   For NAT removal retain the inert Hadoop configuration, keep cleanup disabled,
   and set `enable_private_egress=false`.
   Save a new plan with `scripts/plan.sh --operation nat-off` and matching variables.
   Sign that plan SHA, the exact drain receipt SHA, run ID and version ARN.
   Only expected NAT and EIP removal and their egress dependencies are allowed.

   ```sh
   bash scripts/deploy.sh --nat-off --environment course \
     --account "$SC_APPROVED_ACCOUNT" --profile "$SC_APPROVED_PROFILE" \
     --backend-config "$SC_BACKEND_CONFIG" \
     --plan "$SC_NAT_OFF_PLAN" --human-gate "$SC_NAT_OFF_HUMAN_GATE" \
     --drain-receipt "$SC_DRAIN_RECEIPT" --receipt target/course-nat-off-receipt.json
   ```

   NAT-off verifies exact terminal history and a matching terminated EMR cluster,
   or concrete evidence of a rejected request before cluster creation.
   An absent execution, ambiguous creation or unconfirmed termination blocks
   the scripted NAT-off path.
   Use approved read-only reconciliation and escalate unresolved history promptly to
   the human operator.
   Budget for the definite shutdown path before enabling.
   Archive the closed-run evidence and check the retained-resource charges.
   General cleanup remains parked. [Scoped drain review][drain].

[decisions]: ../human-decisions-2026-11-23.md
[report]: phase-report.md
[local]: ../inbox/20261124T111602Z-hadoop-engineer-C24-STEP9-receipt-contract.md
[flow]: ../../../infra/terraform/environments/course/workflow.tf
[ops]: ../../../scripts/lib/phase12_ops.py
[vars]: ../../../infra/terraform/environments/course/course.tfvars.example
[stage1]: ../inbox/20261124T155936Z-infra-engineer-P11-F4-R1-staging-contract.md
[stage2]: ../inbox/20261124T160543Z-infra-engineer-P11-F4-R2-staging-contract.md
[drain]: ../phase-12/review-c24-step9-r3.md
[ec2]: https://aws.amazon.com/ec2/pricing/on-demand/
[emr]: https://aws.amazon.com/emr/pricing/
[ebs]: https://aws.amazon.com/ebs/pricing/
[vpc]: https://aws.amazon.com/vpc/pricing/
[s3]: https://aws.amazon.com/s3/pricing/
[sfn]: https://aws.amazon.com/step-functions/pricing/
[cw]: https://aws.amazon.com/cloudwatch/pricing/
[kms]: https://aws.amazon.com/kms/pricing/
[secrets]: https://aws.amazon.com/secrets-manager/pricing/
