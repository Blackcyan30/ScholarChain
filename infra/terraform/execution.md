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
Each worker task paces Titan V2 at `runtime_worker_embedding_rpm`
(`SCHOLARCHAIN_EMBEDDING_RPM`, 4 to 60), or at the binary default of 50 when unset.
Below 4 rpm the paced gap between calls (60 / rpm seconds) outlasts the worker's
17-second Titan call deadline, so the plan refuses it.
The 60 rpm Titan V2 quota is account-wide and cannot be raised.
So while the worker can run tasks, its max_capacity times that rate must be at most 55,
which leaves 5 rpm for the query path; the plan fails otherwise.
The default worker range of 0 to 2 at 50 rpm is therefore refused inside a window.
The Phase 15 release sets the worker to 0 to 2 at 27 rpm (54 rpm in total), so
experiment C keeps its 0 to 2 scale-out.
Two workers embed 11,000 chunks in about 204 minutes plus the scale-out ramp.
One worker at 27 rpm would take about 407 minutes, over the 240-minute runner cap,
so the run depends on the second task starting.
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

## Phase 15 operations (P15-T1)

Every Phase 15 addition is new and opt-in.
A plan without it changes nothing that is live.

### Bounded corpus fetch

`course_corpus_fetch = { revision, bounds, expires_at }` adds one CodeBuild project.
It is the cheapest correct job for the fetch: one small ARM build outside the VPC.
It reaches the public DBLP release and S3 over CodeBuild's own egress.
So it needs no NAT hour, no image build and no EMR cluster, and nothing lands on the Mac.
Its role reads only the bundle of that revision and the pinned source copy.
It writes and reads back only the two subset keys of each approved bound.
Its grants end at `expires_at`.
After that the job is inert and costs nothing; its logs expire after 7 days.
Keep `course_corpus_fetch` set in every later plan.
A plan that drops it would delete the four resources, which the deploy path refuses.
They are not on the cleanup allowlist either, so they stay as retained, listed resources
until a reviewed cleanup change adds them.
The raw bucket policy already makes those keys create-only.
The build verifies the bundle SHA-256, then runs `fetch-dblp-subset.sh --run` with
`SCHOLARCHAIN_CLOUD_JOB=1`.
Build time is capped at 75 minutes and queue time at 15 minutes, with one build at a time.
The worst case is $0.38, priced at the Linux small rate; builds inside the monthly
CodeBuild free tier cost $0.

`scripts/run-corpus-fetch.sh --account A --profile P --run-id R --bound B` starts it once.
The phase-15 `human-gate.md` on main must sign these fields, one line each:
`APPROVED-CORPUS-FETCH-COMMIT`, `-RUN-ID`, `-BOUND`, `-ACCOUNT`, `-PROFILE`,
`CORPUS-FETCH-COST-LIMIT-USD` (at least $0.38) and `BUDGET-REMAINING-USD`.
The runner refuses a dirty tree, project drift and an existing destination.
It uploads the `git archive` of the three dataset files create-only.
Then it starts one build, stops it at the deadline and verifies the subset checksum
against the producer manifest.
`result.json` under `scripts/target/corpus-fetch/<commit>/<run-id>/` holds the values
for `bounded_pipeline.hadoop_graph.input_manifest`.

### Worker backlog and message granularity

One SQS message is one `S3_VECTORS` line of the Spark `_load-manifests.ndjson`.
That line is a `LoadManifest` of at most 8 KiB.
It names one `replay/vector-jobs/part-*` shard.
Spark writes those shards with at most 1,024 rows and 8 MiB each
(`BoundedVectorShardOutputFormat`), one file per partition of the export.
The integrated profile has 16 partitions, so 10,000 chunks make about 16 messages of
about 625 chunks, not more than 200.
With the default target of 100 per task, one worker never scales out.
For a 0 to 1 to 2 and back run, set `runtime_worker_backlog_target = 4` and
`runtime_worker_backlog_counts_in_flight = true`, and keep two workers within the Titan
share with `runtime_worker_embedding_rpm = 27` (54 rpm in total).
The wake alarm then starts the first task, and 16 shards per task exceed 4, so a second
task starts.
Counting held shards delays scale-in, but it does not guard a busy task.
Two tasks that each hold a shard, with none visible, give (0 + 2) / 2 = 1, below 4.
Target tracking can then stop one of them after its 15-minute low alarm.
That shard returns once its visibility lapses, at one more receive.
Three receives send it to the DLQ.
The last task cannot go to 0 while it holds a shard: one held shard gives
desired = ceil(1 x 1 / 4) = 1.
So the 1 to 0 step comes only from an empty queue.
The runner records each cut-off as a receive in `queue.jsonl` and fails the run if a
dead letter appears.
A real guard is ECS task scale-in protection set by the worker while it holds a shard.
That is not delivered; it needs service-engineer code and an IAM grant.
The `runtime_worker_scaling` output publishes the values a manifest signs.

### Window experiments

`scripts/run-experiment.sh --course --manifest M --execute` also runs the window modes of
`scripts/lib/course_window.py`.
The manifest is approved the same way as A and B: committed under
`docs/agent-runs/phase-15/approved/` and signed by `APPROVED-EXPERIMENT-MANIFEST-SHA256`.
The gate also signs `APPROVED-EXPERIMENT-COST-LIMIT-USD`, equal to the manifest limit,
which must fit `BUDGET-REMAINING-USD`.
A live mode needs `--deployment-receipt`, the READY release receipt.
Its `runtimeStopAt` must leave the whole bounded run, five minutes and the 45-minute
recording window (`docs/agent-runs/phase-15/recording-window.md`).
Every read-only check runs before the evidence folder exists, so a refusal leaves the run
ID unused.
The ingestion and F also refuse unless the worker is at 0 desired and running tasks.

| Mode | Experiment | What the runner does |
| --- | --- | --- |
| `trace-reuse` | A | Checks the integrated EMR results; no cloud call |
| `vector-ingestion` | ingestion | Sends each shard once, samples the drain |
| `backlog-record` | C | Checks the ingestion scaled out and back; no call |
| `query-load` | D | Runs the committed generator against the receipt origin |
| `retrieval-modes` | E | The same generator contract for the three retrieval modes |
| `embedding-recovery` | F | Poison to the DLQ, one shard, one zero-write replay |

F leaves its poison in the dead-letter queue as retained evidence.
A later ingestion signs that count as `priorDeadLetters`.
Every ingestion signs its exact `expectedFirstWrites`.
So a shard that F already published counts as a skip, not a write.
The integrated EMR stages run as experiment `integrated` at the fixed On-Demand pair.
B's Hadoop stage also keeps that pair; only B's burst Spark stage adds Spot task nodes.

The generator contract for D and E matches `load-tests/phase15-query-load/loadgen.py`:
- The manifest signs the generator and `derive.py` by path and SHA-256.
  The runner executes scratch copies of the committed bytes, never the working copy.
- It is called as `--plan <plan.json> --out <dir>`.
  `plan.json` holds `origin`, `maxRequests`, `workload` and `deadlineUtc`.
  The workload carries the committed text of the signed cohort (`questionsDocument`, D)
  or benchmark (`benchmarkDocument`, E), and `derivationSha256`.
- `maxRequests` equals the level sum (D, at most 300) or cases x 3 (E, at most 90).
- `deadlineUtc` ends 120 s before the runner's own deadline.
  At its deadline the runner sends SIGTERM to the whole process group, then SIGKILL 30 s
  later; every other exit stops the group the same way.
- Its environment holds only `PATH`, `LANG`, `SCHOLARCHAIN_SMOKE_BEARER_TOKEN`,
  `CURL_CA_BUNDLE` and `SCHOLARCHAIN_RUN_ID`: no AWS credentials.
  The CA bundle reaches it only as the `CURL_CA_BUNDLE` path.
  The runner checks that the path is readable, makes it absolute (the generator runs in a
  scratch folder), and never opens or records it.
- Before the evidence folder exists, the runner runs the signed generator with
  `--plan-only` on the exact plan, so a plan it would refuse leaves the run ID unused.
- D and E refuse unless query and graph each run at least one task.
- It writes one `requests.jsonl` row per POST sent, and `summary.json`.
  The runner counts the rows on every exit; more than `maxRequests` fails the run.
- After a sealed run the runner runs `derive.py` and then its `--check`, into `derived/`.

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
