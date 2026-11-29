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
The active release plan requests an initial count per component within its bounds.
Default bounds are query 1 to 3, graph 1 to 2, worker 0 to 2 and evidence 0 to 1;
`runtime_scaling_bounds` overrides them up to four tasks.
Bounds render only for components with a nonzero count in a stop-timed window;
every other component renders 0 to 0, so no policy can start a task outside it.
Query and graph track average CPU (`runtime_cpu_target_percent`).
The worker tracks visible SQS messages per running task
(`runtime_worker_backlog_target`) and a wake alarm adds one task from an empty fleet.
Every policy has a scale-in cooldown (`runtime_scale_in_cooldown_seconds`).
Scale down is scheduled at the approved UTC `runtime_stop_at`.
The stop schedule sets both bounds to zero, which policies cannot exceed.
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
In Hadoop mode, the approved plan pins the small, uncompressed DBLP XML S3 key and
expected ETag.
The workflow checks the approved ETag and size before starting EMR.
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

Each bounded cluster has an on-demand primary and an on-demand core `m5.xlarge`.
The legacy J01 extractor retains its separate managed scaling bound.
The `hadoop-j09` and `spark-j09` modes use fixed capacity.
The Hadoop sequence runs on EMR 7.14.0 and publishes a checksum-verified J09 closure.

`spark-j09` is a separate invocation after the signed Hadoop run has completed.
Take the earlier workflow's run name, final J09 stage run ID, and three digests from
`hadoopReadback`:
`publicationIndexSha256`, `j09ManifestSha256`, and `inputInventorySha256`.
Set them in the [course variable example][course-vars] for the new signed plan.
Before changing shared EMR grants, deploy with pipeline starts disabled and the current
Hadoop configuration.
Use the new Spark configuration in a separate plan that keeps starts disabled.
Deploy verifies the launch deny is effective and there are no active executions or
project clusters before it changes those grants.
Enable Spark starts in a separate reviewed plan after those grants are in place.
The Spark assembly must already have its full-object SHA-256 at the exact immutable
release key.
The Spark launch checks the JAR and earlier Hadoop seal before creating a cluster.
The job checks the manifest and inventory bytes, uses HDFS for staging, then publishes
to `pipeline-work/<Spark workflow run>/spark/` in the dedicated graph bucket.
S3A checks for directory markers before listing part files.
The Spark role can list the course's curated and graph buckets so [missing markers
return HTTP 404][s3-head-object].
Its curated object reads still target the selected J09 closure.
[EMR Spark 8.2.0 lists Spark 4.1.3 and Scala 2.13.17][emr-spark-820].
The pinned Hadoop publisher's J09 inventory has no external decision-file entries.
The sample launch path has a 64 MiB, 256-object input bound and needs a separate
readiness check for larger studies.

Local rehearsal runs both release assemblies and the real Hadoop publication
validator against file-backed Hadoop and S3 stand-ins.
It uses the rendered Spark class and arguments and verifies that Spark refuses the
sealed Hadoop input after a part is changed.
Set `SC_TERRAFORM` to the pinned Terraform binary and source `toolchain/env.sh` first.

```bash
SC_RUN_SPARK_REPLAY=1 python3 -B -m unittest scripts.tests.test_bounded_workflow_render
```

The workflow records the cluster ID immediately, then polls readiness with a bound.
Success and handled failure paths terminate the cluster explicitly.
If the launch acknowledgment is lost, the workflow avoids a duplicate launch.
Idle auto-termination is the fallback after an abandoned execution.
The platform result contains `runId`, `clusterId` and `logUri`.
The runner verifies cluster termination and file checksums before recording success
for either sealed mode.
The Spark receipt verifies version 4 of the export, including the output seal,
the load manifests, the CSV graph and typed researcher metrics.
The CSV check covers endpoint types, collaboration years, windows, counts and weights.
The metric check binds each row to its researcher, graph neighborhood and source works.
It records the observed runtime versions.
Managed launch and S3 publication still need separately approved AWS verification.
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
[emr-spark-820]:
  https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-spark820-release.html
[course-vars]: environments/course/course.tfvars.example
[emr-encryption]:
  https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-encryption-enable.html
[s3-conditional-writes]:
  https://docs.aws.amazon.com/AmazonS3/latest/userguide/conditional-writes-enforce.html
[s3-head-object]: https://docs.aws.amazon.com/AmazonS3/latest/API/API_HeadObject.html
[sfn-update]:
https://docs.aws.amazon.com/step-functions/latest/apireference/API_UpdateStateMachine.html
[dynamo-metrics]:
  https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/metrics-dimensions.html
