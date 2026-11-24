# Course execution resources

The `environments/course` root uses `us-east-2`.
Phase 12 authoring made zero live AWS calls and spent $0.
The plan review, priced estimate and live service checks remain later gates.

## Runtime release

ECR retains immutable release tags and scans each pushed image.
ECS tasks use the digest corresponding to the full Git SHA tag.
The release scripts verify that association before applying a saved plan.
The Terraform inputs are `runtime_image_git_sha` and `runtime_image_digest`.
Omitting both leaves all services and task definitions disabled.
Supplying both enables the chosen `runtime_components` with zero tasks by default.
The active release plan can request at most one ARM64 Fargate task per component.
Scale down is scheduled at the approved UTC `runtime_stop_at`.
The scaling target can only run zero or one task per component.
The stop schedule sets both bounds to zero.
Verify the stop window is still in the future before applying a saved plan.

The query component owns query and jobs routes and runs retrieval, ranking,
synthesis and verification as one workflow.
Evidence and explain share a read component.
The graph routes and optional embedding worker have independent capacity and roles.
ECS registers the HTTP components in a private DNS namespace.
Optional public HTTPS ingress requires explicit CIDRs and an existing ACM certificate.
TLS terminates at the load balancer in that mode and the task hop uses private HTTP.
`runtime_ingress_dns_name` identifies the load balancer for the approved certificate
and DNS configuration.

Runtime task permissions are scoped to service data, queue or approved model ARNs.
The evidence reader can promote only evidence-directory rows while serving reads.
The task execution role handles pull, logs and an optional configuration secret ARN.
The optional release role verifies ECS revisions and publishes release artifacts.
It has no direct infrastructure deployment permission.
The separately approved Terraform operator retains control of infrastructure changes.

The tested services archive has no `Main-Class`.
Phase 14 requires a bootable artifact that binds these component and config inputs,
checks readiness, and enforces request, model and token budgets.
The worker starts only with an approved worker implementation and model ARN.

## Bounded pipeline

The state machine creates no EMR cluster with `bounded_pipeline` unset.
The only caller field is a lowercase `runId` of up to 48 characters.
Use that same value as the Standard execution name to keep retries idempotent.
The approved plan pins the small, uncompressed DBLP XML S3 key and expected ETag.
The workflow checks that the object matches the approved ETag and is at most 64 MiB
before it starts EMR.
No source data is downloaded to a developer machine.

Artifacts reside below `releases/<revision>/jobs/` and optional bootstrap below
`releases/<revision>/bootstrap/` in the artifact bucket.
The JAR and bootstrap objects must be the reviewed immutable release artifacts.
With bootstrap enabled, the instance role can read the one configured bootstrap path.
The bucket policy makes `bounded/dblp/`, release jobs and release bootstrap create-only.
Phase 13 publishing must use `PutObject` with `If-None-Match: *`.
Multipart clients must send that header on `CompleteMultipartUpload`.
Copy operations into these lanes are unsupported by the conditional-write policy.
A failed duplicate upload keeps the original bytes and needs readback before reuse.
The policy denies deleting versions and creating delete markers in the protected lanes.
Only an approved ephemeral cleanup plan removes that deletion denial.
Terraform rejects a configured bounded pipeline in course cleanup mode.
The state machine remains on its disabled entry in that mode.
Ordinary snapshot staging and curated publication retain their existing policies.

Before weakening the deletion denial, block new starts and drain existing executions.
In a separately approved change, set `pipeline_accepts_new_runs = false`.
Keep `bounded_pipeline` populated with its approved inputs and
`course_cleanup_enabled = false` so active runs retain their EMR permissions and
protected input bytes.
Verify that the disabled definition has taken effect before checking for the drain.
Running executions and starts just after the update can use the previous definition.
[Step Functions update behavior][sfn-update]
Allow those runs to finish and archive evidence of zero active Step Functions executions
and no remaining per-run EMR clusters.
A later cleanup plan may remove `bounded_pipeline` and relax the protected-lane
deletion denial only after that evidence is archived and the plan is separately approved.

The configuration takes an existing EBS encryption key ARN in the approved account.
The key policy must admit the exact EMR service and instance roles.
EMR-managed certificates secure cluster traffic, with generated certificate material
managed by AWS and certificate references in Secrets Manager.

The initial cluster has a primary and a core `m5.xlarge` on demand.
Managed scaling allows at most three core capacity units plus the primary.
It runs a fixed Hadoop extractor with one reducer and bounded XML record and split sizes.
Optional Spark arguments are fixed in the approved plan.
`@HADOOP_OUTPUT@` and `@SPARK_OUTPUT@` expand to the per-run staging prefixes.
Confirm the Phase 6 runner contract and Hadoop/Spark binary compatibility before use.
No complete end-to-end graph publication has been verified on EMR.

The workflow records the cluster ID immediately, then polls readiness with a bound.
Success and handled failure paths terminate the cluster explicitly.
If the launch acknowledgment is lost, the workflow avoids a duplicate launch.
Idle auto-termination is the fallback after an abandoned execution.
The platform result contains `runId`, `clusterId` and `logUri`.
After a successful job it also returns the observed `manifestS3Uri` and its
`evidencePrefix` under curated `pipeline-work/<runId>/hadoop/`.
The capacity and time bounds apply to each workflow invocation.
Run one cost-bearing invocation at a time under the human approval workflow.

## Observability and cost boundary

The dashboard covers native EMR capacity, ECS task state, queue age and backlog,
DynamoDB usage and throttling, and workflow outcomes.
DynamoDB displays five tables' consumed capacity and table-level throttle event sums.
[DynamoDB metric dimensions][dynamo-metrics]
Enter the actual EMR cluster ID from the run receipt in the dashboard variable.
The `ScholarChain` widgets define planned application metric names, including
Hadoop and Spark counters, Neptune and vector timing, API p50/p95/p99 and errors,
model tokens, claim status, evidence bytes, and abstention counts.
Custom series remain empty until the live applications emit that instrumentation.
The dashboard has no observed elasticity run in Phase 12.
Alarms are opt-in and can target an approved regional SNS topic.

The cost-bearing switches are outbound private networking, optional public load
balancer, active ECS tasks, EMR invocations, alarms, logs and service requests.
The $25 cumulative limit and the next live cost estimate are human gate evidence.

[EMR with Step Functions][emr-workflow]

[EMR encryption][emr-encryption]

[S3 conditional write enforcement][s3-conditional-writes]

[emr-workflow]: https://docs.aws.amazon.com/step-functions/latest/dg/connect-emr.html
[emr-encryption]:
  https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-encryption-enable.html
[s3-conditional-writes]:
  https://docs.aws.amazon.com/AmazonS3/latest/userguide/conditional-writes-enforce.html
[sfn-update]:
https://docs.aws.amazon.com/step-functions/latest/apireference/API_UpdateStateMachine.html
[dynamo-metrics]:
  https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/metrics-dimensions.html
