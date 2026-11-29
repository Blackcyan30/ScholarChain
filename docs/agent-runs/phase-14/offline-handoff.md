# Phase 14 offline deployment handoff

Read-only account checks await profile and account confirmation in chat.
The previous $0.01 Terraform plan and $6 Hadoop-only proposals stay parked.
No account call, deployment, cleanup, or spending is authorized by this document.

## What to set up

1. Identify the course AWS account and verify that `scholarchain-readonly` points to it.
   Use `scholarchain-project` only for separately approved operating actions.
   Leave `default` out of the release commands so they always name a profile.
2. Identify a pre-existing private state bucket in Ohio (`us-east-2`).
   It needs versioning, encryption, public-access blocking, and scoped state access.
   The project principal needs access to the state object and its S3 lock object.
   Keep the bucket, state, lock, encryption key, and grading archive outside deletion
   plans.
3. Copy the [backend template][backend] to `target/backend.hcl` in the release checkout.
   Git ignores `target/`.
   Replace the example bucket and allowed account ID.
   Use the agreed key, defaulting to `scholarchain/course/terraform.tfstate`.
   [Terraform][versions] pins Ohio, encrypted state, and native S3 lockfiles.
   Pass the file to the signed workflow with `--backend-config target/backend.hcl`.
   Keep profiles and credentials out of the backend file.
4. Identify the existing Ohio API configuration secret ARN and ACM certificate ARN
   for the approved HTTPS hostname.
   Use `runtime_api_secret_arn` and `runtime_ingress_certificate_arn`.
   Provide resource names or ARNs only.
   Confirm the versioned Bedrock model IDs in the release configuration.
   Use the same Titan ID on the worker and retrieval path.
   [Runtime inputs][runtime].
5. Set `owner` to a nonsecret team or project label and `expiration_date` to a
   valid UTC date in `YYYY-MM-DD` format.
   Terraform requires both values in the course configuration. [Inputs][foundation].
6. For a public smoke test, approve `enable_public_ingress=true` with the narrow
   operator IPv4 ranges in `ingress_ipv4_cidrs`.
   Use an individual operator's `/32` address where possible.
   Use an HTTPS hostname covered by the existing Ohio ACM certificate.
   Use `runtime_ingress_dns_name` from the applied release to identify the load
   balancer.
   Before smoke, verify from the approved operator network that the hostname reaches
   that load balancer and presents the expected certificate.
   Sign any DNS or course account change separately. [Ingress][ingress].

Suggested chat reply once the intended account is known:

```text
Use scholarchain-readonly for the listed read-only checks in us-east-2.
The expected AWS account ID is <12-digit course account ID>.
```

## Read-only preflight after confirmation

Run identity first and compare the returned account with the stated account.
Stop the account checks if it differs.
The following commands are limited to Ohio and the named profile.
They have no approved live output yet.

```sh
SC_PREFLIGHT_PROFILE=scholarchain-readonly
aws --profile "$SC_PREFLIGHT_PROFILE" --region us-east-2 sts get-caller-identity
```

```sh
aws --profile "$SC_PREFLIGHT_PROFILE" --region us-east-2 service-quotas \
  get-service-quota --service-code ec2 --quota-code L-1216C47A
aws --profile "$SC_PREFLIGHT_PROFILE" --region us-east-2 service-quotas \
  get-service-quota --service-code ec2 --quota-code L-34B43A08
aws --profile "$SC_PREFLIGHT_PROFILE" --region us-east-2 service-quotas \
  list-service-quotas --service-code elasticmapreduce
aws --profile "$SC_PREFLIGHT_PROFILE" --region us-east-2 neptune \
  describe-orderable-db-instance-options --engine neptune \
  --engine-version 1.4.7.1 --db-instance-class db.serverless
aws --profile "$SC_PREFLIGHT_PROFILE" --region us-east-2 s3vectors \
  list-vector-buckets --no-paginate --cli-input-json '{"maxResults":1}' \
  --query 'length(vectorBuckets)' --output json
aws --profile "$SC_PREFLIGHT_PROFILE" --region us-east-2 bedrock \
  get-foundation-model-availability --model-id amazon.titan-embed-text-v2:0
aws --profile "$SC_PREFLIGHT_PROFILE" --region us-east-2 bedrock \
  get-foundation-model-availability --model-id amazon.nova-lite-v1:0
```

The EC2 queries report the applied standard On-Demand and Spot vCPU quota ceilings.
The EMR query reports separate limits including active clusters and group size.
Budget eight available On-Demand vCPUs for the proposed four-vCPU primary and core.
Budget four more Spot vCPUs per optional extra task node.
The quota outputs alone do not measure available headroom.
Confirm headroom and release-specific EMR 8.2.0 orderability before authorizing runs.
For Neptune, require at least one orderable option.
The S3 Vectors check requests one page with at most one bucket and prints its count.
The CLI input was validated against a local skeleton with no service request.
[AWS CLI list-vector-buckets reference][vector-list].
A successful empty S3 Vectors response confirms the endpoint and list permission.
Treat access denied as inconclusive about regional service availability.

Use only the model IDs selected for the release in the Bedrock calls.
Titan Text Embeddings V2 is the costed embedding model.
Nova Lite is a regional synthesis candidate and needs selection for the signed release.
If adjudication uses a different configured model, check availability by its exact ID.
Public region listings describe model geography.
The availability responses describe regional and account entitlement status.
The deployed task role's invocation needs separate smoke evidence.
[Nova Lite regional availability][nova] and [Bedrock model pricing][bedrock].

## Smallest deployed sample proof

Use the [committed 12,587-byte DBLP sample][sample].
Its SHA-256 is
`60070d172bf81e6afc44d8d1678e8a2ccb330a1713764cac1c21dca37c06a30f`.
The local Hadoop-to-Spark replay yielded 24 works, 107 coauthor edges, and 59 metric rows.
Eight provisional researchers tied at seven distinct coauthors in 1989 to 2026.
The reviewed [test harness][known-answer-harness] is in
`3636b435fb5ea44523154390d3b6a963d2a1f19c`.
The local test used the real bounded producer and the packaged query and evidence
processes against loopback S3 and DynamoDB stand-ins.
It verified 267 sealed publication objects and checked the eight-way tie independently.
The query returned eight verified citations that both packaged roles resolved.
For example, `evidence:e39e43140eb7f023774a9d27756a60ac` resolved for
`run:f3b4907d754a7b0c69d015d4c9e3ec8f` in the 1989 to 2026 graph window.
The model stand-in echoed the service's authoritative claims.
The test did not measure managed model behavior.
The detached release checkout at harness revision
`3636b435fb5ea44523154390d3b6a963d2a1f19c` reproduced the result with the service JAR
from package `d0fb346e15e779ca0de72ca9b5b84f4924f08ffd`.
The [local receipt][known-answer-receipt] preserves every output value and only
changes the JSON formatting. [Release rehearsal][release-rehearsal].
The review deferred a fixture assertion for changed explain question text with its
query ID and window preserved.
The deployed query against the sample export remains unverified.
[Local test result][known-answer-result], [reproduction][known-answer-repro],
[assertion rerun][known-answer-r2].

The clean detached release at `bc1dec4` also passed package, loopback smoke and
local archive verification.
Use that [recording fallback][demo] if the deployed proof remains open.

The reviewed reusable Neptune loader facade is at
`bc1dec428de55db659b88cafbcedfbf2fcad7f95`.
It checked the four actual Spark v4 CSVs against 334 typed graph rows and 107
coauthor supports.
Local stand-ins observed one simulated start and a verified receipt on repeated calls.
The regression tests rejected substituted rows and CSVs missing populated properties.
The final shared check finished at 18:24:33 CST with 1,482 passes, three ignored and
zero failures.
[Loader design][loader-api], [initial replay][loader-report],
[negative tests and repeat receipt][loader-r2], [shared check][loader-check].

The reviewed private loader command is at `e9ed01574d7757230df85b02a358d30937e34f44`.
The packaged test read the real sealed sample and used loopback stand-ins for AWS.
One simulated submission returned a verified receipt for 334 rows.
The test held four malformed submission acknowledgements and rejected seven invalid
status reads without resubmitting.
The repository check passed 1,486 tests with three ignored and zero failures.
The review deferred a minor case from a synthetic response with a contradictory
failed-feed count and no diagnostic detail.
[Runner interface][runner-interface], [R2 package and shared check][runner-r2].

The reviewed private task Terraform binding is at
`93d65e356433f72db3b71d5dfc8e921afeae7d90`.
Its 18 provider-free fixture checks covered the binding and runtime dashboards.
The binding pins the approved export and supplies the exact private Fargate task
configuration for a separate launch.
Full provider validation and a reviewed saved plan remain open.
The paid sample also needs a signed private launcher and a rehearsed drain and
retirement path that accounts for the loader task.
Native AWS execution remains unverified. [Binding check][task-check],
[binding interface][task-interface], [shared check][task-check-addendum].

1. Use the reviewed clean release revision and source-controlled scripts.
   Approve the account, region, remaining budget, release commit, exact saved plan
   checksum, and reviewed changes before an apply.
   Stage the pinned sample under separately approved run limits and verify the
   sealed Hadoop/Spark export and evidence indexes.
2. Review and separately sign the updated release that binds the verified sample
   to the private loader and freezes its CSV prefix.
   Verify the applied binding and sign a fresh retirement plan before launch.
   Obtain separate approval for the private task launch and its bounded advances.
   Match the image, roles, task revision, and private network to
   `neptune_loader_launch` from the applied state.
   Reconcile any unclear submission against durable records with the same signed
   inputs.
   Verify the native load receipt and terminal task state before proceeding.
3. Confirm the deployed image digest and task revisions.
   Check `/healthz` and `/readyz`.
   Ask `Who has the most distinct coauthors from 1989 to 2026?` through
   `POST /v1/query` in graph-only mode with a graph limit of eight.
   Confirm the cited top count is seven and compare the returned researchers and tie
   handling with the sample metric rows.
   Retrieve a verified cited ID through `GET /v1/evidence/{evidenceId}`.
   Confirm the same ID, a resolvable sample record, provenance, and the graph run.
   The release smoke code also checks idempotent replay and typed errors.
   [Release smoke implementation][smoke].
4. If the approved model and sample vector load are ready, issue a separate fused
   query and check the returned evidence and its provenance.
   Save the graph-only proof independently of this additional test.
   The Hadoop-only run remains an optional diagnostic.
5. Verify no critical alarm remains active.
   Reconcile the private task inventory against the launch and terminal receipts.
   Archive the release digest, run receipts, query and evidence responses,
   alarm snapshot, and the inventory recorded before teardown.
   Export the service, pipeline, and elasticity dashboards as JSON plus screenshots
   before their final removal.
   Apply the signed teardown only after the [retirement checks][automatic-retirement]
   pass, then append its outcome and post-teardown inventory.
   [Deployment gate][phase14], [Neptune pricing][neptune],
   and [Neptune stop and restart][neptune-stop].

## Teardown and cost stop

The release must rehearse automatic teardown after archived evidence for success,
failure, and launch absence.
The clean `d0fb346` rehearsal verified package, smoke and local archive output.
The later reviewed Terraform source configures scoped runtime access, qualified
window admission and the guarded NAT and Neptune retirement options.
The automatic retirement draft remains uncommitted after a recovery review finding.
The local watcher exited on a mismatched version pointer before it could resume after
repair, which can leave already provisioned resources running.
Resolve that review finding and verify the exact signed retirement plan before a paid
window.
[Clean rehearsal and watcher finding][release-rehearsal], [Terraform review][p12-c14].

### Automatic retirement for one approved window

Apply the approved sample binding and CSV freeze before generating the retirement
plan for that configuration.
Verify those changes against the sample and release using the applied state.
Sign the fresh retirement plan before starting the private task.
Review the saved retirement plan for the exact approved run and launch deadline.
The plan lists the Neptune writer, cluster, NAT and associated temporary resources.
It preserves the evidence archive, its KMS key, the state backend, and retained data.
The human signs the delete list and exact saved plan SHA-256.
Keep the approved window configuration, including `pipeline_accepts_new_runs=true`
and the signed `course_window_admission` lease.
The admission guard allows only that run before its deadline.
Keep Terraform state stable while waiting to apply the signed retirement plan.
An intervening configuration or state change invalidates the saved plan.

Wait for the approved lease to expire.
Verify that the workflow drained and EMR terminated, or confirm launch absence.
Before automatic retirement, require signed evidence that the pinned one-shot ECS
task has stopped or never started, and that its native Neptune load reached a
terminal state or was verified absent.
Tie the evidence to the exact release, approved sample, task definition, ECS
cluster ARN and Neptune cluster resource ID.
Include the actual task ARN and load ID if created, with the launch, task status
and native load receipts or the evidence that proves absence.
Keep the outcome as held while the submission remains unresolved.
Record a terminal load failure as a failure.

If the task or load is still running or its state is unknown, hold automatic
deletion and retain the receipts and current inventory.
The human reviews the exact before inventory and separately signs any bounded
failure response or forced retirement plan.
Preserve the evidence and verify the exact after inventory if that plan runs.

Archive and verify the grading evidence before applying the unchanged signed plan.
Verify after apply that ECS is at zero and NAT and Neptune are gone.
Use the reviewed window configuration for Neptune deletion protection and the final
snapshot.
Keep the public load balancer's retention window in the cost estimate.
Controller support for these private loader checks and managed verification remain
open.
[Window and retirement configuration][retirement].

### Separately approved manual retirement

Use a separate human gate and reviewed preparation plan for a manual disable.
Set `pipeline_accepts_new_runs=false` only in that plan and independently verify drain.
The `nat-off` operation removes the NAT gateway and Elastic IP.
It leaves the load balancer and Neptune cluster in place.
A manual change requires new review and signatures for any later saved plan based on
the resulting state.
Set the signed automatic plan aside when choosing manual preparation.
Manual Neptune preparation requires a reviewed protection change before deletion.
General cleanup remains human-only and disabled pending authorization.
Review the exact ALB, listeners, rules and target groups in a separate signed plan
for ALB removal.
[Plan guard][smoke], [ingress resources][ingress], [Neptune resources][data].

ECS scaling to zero leaves the public ALB billed at about $0.04 per hour, or
$0.97 per day at one LCU and two public IPv4 addresses.
If a plan deliberately retains the ALB, price the entire interval through removal.
Stopping Neptune still bills storage and restarts the cluster after seven days.
The current configuration requires a final Neptune snapshot.
Record and price that snapshot's retention separately if it is kept.
Any proposal to skip it requires the human's explicit approval.
[Load balancing rates][alb] and [Neptune stop and restart][neptune-stop].

If any removal or scale-to-zero cannot be verified, preserve the evidence and
after inventory with the outstanding resources and estimate their ongoing charges.
For an automatic window, preserve its expired launch lease.
Report the outstanding action to the human.
Obtain separate approval for a safe retry or extended retention.
Do not start a new paid window while existing resources are unaccounted for.
[Deployment gate][phase14].

## Ohio cost estimates

The following are planning estimates in USD using public Ohio rates reviewed on
November 24, 2026.
The estimate assumes standard regional pricing, no credits, and room in the
account's dashboard allowance.
Replace these estimates with reviewed runtime limits and measured costs before a
larger run is signed.
Verify prior course spend and current account charges separately.

- Price one `m6g.xlarge` primary and one `m6g.xlarge` core on demand.
  Each has four vCPUs and 16 GiB, and costs $0.193 per hour including EMR.
  The pair costs $0.386 per hour, plus about $0.021 for EBS.
  Orderability with EMR Spark 8.2.0 in Ohio still needs confirmation.
  The current [launcher][launcher] uses `m5.xlarge` at $0.240 per node-hour with EMR.
  `c6g.xlarge` costs $0.170 and has 8 GiB.
  Revisit it after measuring room for YARN daemons, driver, and executors.
  Allow at most two extra task nodes on Spot.
  Price them at the On-Demand rate including EMR to avoid assuming a Spot discount.
  Run Hadoop and Spark sequentially to limit peak On-Demand vCPUs.
  [EC2 rates][ec2], [EMR rates][emr], [EBS rates][ebs],
  and [release-specific instance lookup][emr-matrix].
- Price NAT at $0.045 per hour plus $0.045 per GB and one IPv4 address at $0.005
  per hour.
  Price one public ALB at $0.0405 per hour with one LCU and two IPv4 addresses.
  Four 0.25-vCPU, 0.5-GiB ARM Fargate tasks total $0.0395 per hour.
  Confirm that the released packages fit those task sizes.
  One serverless Neptune writer at 1 to 2 NCUs costs $0.1608 to $0.3216 per hour,
  plus storage and I/O.
  An orderable `db.t4g.medium` at $0.093 per hour could serve the smoke if verified.
  The estimates keep one serverless writer for measured service windows.
  [VPC][vpc], [load balancing][alb], [Fargate][fargate], [Neptune][neptune],
  and [Neptune instance guidance][neptune-classes].
- Titan costs $0.02 per million input tokens.
  The 10,000-chunk case at 250 tokens per chunk costs about $0.05 for first attempts.
  Nova Lite costs $0.06 input and $0.24 output per million tokens in the priced mode.
  S3 Vectors charges for bytes written and stored and for queries.
  At 5 KiB per chunk the initial 10,000 puts cost about $0.010.
  [Bedrock][bedrock] and [S3][s3].
- Keep three dashboards of at most 50 metrics each through the final run.
  Dashboards cost zero if the account has room within the free allowance.
  Three extra dashboards would add $9 and require a revised budget.
  One scheduled image export of up to 150 metric requests costs around $0.003.
  Budget alarms, log ingestion, retention, and any custom metrics separately.
  [CloudWatch][cloudwatch].

| Work | Input and time limit | Estimate |
| --- | --- | ---: |
| Phase 14 smoke | 12,587 B sample, <=2h services, <=45m EMR | $1.23 |
| Integrated run | >=100k DBLP + pinned enrichment, 4h EMR, 5h NAT | $3.69 |
| A. Baseline | Same 100k, 3h minimum EMR capacity | $1.50 |
| B. Burst | Start at 250k, target >=1M edges, 5h EMR, 4 Spot node-hours | $3.34 |
| C. Backlog | Controlled 1k-chunk split of the 10k corpus, <=1h | $0.45 |
| D. Load | 1/10/50/100 clients, <=600 requests, <=45m | $0.75 |
| E. Retrieval | 30 questions x 3 modes, <=90 queries, <=30m | $0.30 |
| F. Recovery | One controlled failed message, <=30m | $0.30 |
| Shared C-F | 3h Neptune, NAT, ALB, and four capped Fargate tasks | $1.36 |
| Retained | First-month storage, keys, secrets, DNS, and logs | $2.70 |
| **Combined** | Before tax, credits, or prior course spend | **$15.62** |

The $1.23 smoke estimate predates any measurement of private task startup or how
long the sample binding and CSV freeze take on AWS.
Before signing, reprice Fargate startup and runtime, log use and any extra NAT or
release window time against observed evidence or reviewed limits.
Add prior course spend when checking the remaining budget.

The integrated estimate includes three hours of Neptune, Fargate, and ALB, and $0.60
for data, model use, extra worker-hours, and logging.
The integrated run includes at least 10,000 distinct text chunks embedded in S3 Vectors.
At an assumed 2.25 seconds per item, 10,000 embeddings take 6.25 worker-hours, or
3.13 hours with two fully utilized workers before overhead.
Budget up to four hours for ingestion inside the five-hour NAT window.
The five-hour estimate requires measured elapsed time or a proven overlap with EMR.
If both stages use their full window sequentially, budget three more NAT hours
at about $0.15 plus traffic and reconcile the schedule before approval.
The shared C-F row covers base services once.
The A row is a separate forecast.
Reuse the integrated trace only if it satisfies all baseline controls and preserves
the same input, output, task, duration, shuffle, failure, and cost measurements.
That saves $1.50.
At comparable runtimes, fallback `m5.xlarge` adds about $1.32 for the integrated,
A, and B rows across 12 On-Demand pair-hours and four extra task node-hours.
The retained estimate counts one $1 KMS key, two secrets at $0.80 combined, $0.50
private DNS, $0.25 for state, artifacts, and ECR, and $0.15 for logs or archive.
Compare these with already incurred and incremental charges, including any
retained Neptune snapshot.
Prior spend is unverified.
Apply a proposed $20 planning ceiling including $4.38 reserve.
That leaves $5 of the $25 cap for prior spend or remaining work.
At $9 for three chargeable dashboards, the forecast becomes $24.62 before reserve
and prior spend, so reduce cost or obtain a revised approval before running.

For a missed stop, recompute from the additional resource-hours and usage.
At the modeled cap, one extra hour costs about $0.407 for the EMR pair and EBS,
$0.050 for NAT and its IPv4, $0.0405 for the ALB and its two IPv4 addresses,
$0.0395 for four Fargate tasks, and up to $0.3216 for the Neptune writer.
That is about $0.86 per hour if all of them stay active.
Add any extra task-node and worker hours, NAT traffic, Neptune storage, I/O and
snapshots, model and vector use, and log or metric charges separately.
Treat an extension that would exceed an approved bound as a new approval.

## Evidence and size gates before Phase 15

### Launch and scaling limits

The current enriched EMR path has a 57-minute Step Functions execution limit and
a ten-minute Spark step limit.
It launches one On-Demand primary and one On-Demand core, with two fixed Spark
executors and dynamic allocation disabled.
The enriched route omits the managed scaling policy present on the simpler route.
The three-, four-, and five-hour price windows describe future reviewed run
settings.
The five-hour B forecast assumes a reviewed bounded fleet or managed-scaling
configuration supporting up to two extra Spot task nodes and compatible timeouts.
Before approval, show that the revised workflow renders the intended capacity,
timeouts, and user-bounded limits, and can release capacity on success and failure.
During the experiment, save requested, provisioned, and released capacity over time
with proof of scale-out and scale-in.
[EMR workflow][launcher] and [experiment gate][phase15].

The current ECS configuration allows only zero or one task per service.
It schedules a stop and has no load-driven scaling policies for the worker,
query, or graph roles.
Experiment C needs a reviewed backlog policy that can reach two workers and
scale back down.
For the controlled 1,000-chunk backlog, record queue depth per running task,
desired and running task counts, embeddings per second, retries and drain time.
For the larger ingestion window, measure per-worker throughput before fixing the
runtime and cost ceiling.
Experiment D can measure client concurrency only once the API is deployed.
Phase 15 requires these policies and measurements:

- Graph answer retrieval in the query role: ECS target tracking on CPU or request
  count, with a p95 graph-retrieval latency alarm.
  Record query task counts, CPU, and graph-retrieval p95 during scale-out and scale-in.
- Vector retrieval in the query role: ECS target tracking on CPU or request count.
  Record query task counts and vector query latency and errors.
- Ranking and synthesis in the query role: scale on queue depth, CPU, or requests
  with a bounded maximum.
  Record task counts, queue depth, p95 latency, and LLM latency.

Graph-only `POST /v1/query` runs in the query ECS role alongside vector retrieval,
ranking, and synthesis.
The separate graph browser role serves HTTP reads and can be measured on its own.
The shared role scales together, so measurements cannot establish independent
scaling for its retrieval, ranking, or synthesis stages.
Document that limit and measure the stages separately where instrumentation allows.
Implement and review the bounded policies before claiming load-driven scaling.
Record actual desired and running task counts for scale-out and scale-in.
[Phase 15 scaling rules][phase15], `ProductionRuntime.scala` in [bindings][bindings],
[runtime count bounds][runtime], and [ECS scheduling][ecs].

### Dataset and export limits

The pinned November 1 DBLP source is 1,116,142,729 compressed bytes.
The earlier measured 8 MiB compressed prefix contains 85,637 complete XML records
across record types, which is insufficient to prove 100,000 works.
For the integrated run, stage a deterministic cloud-side subset of at least 100,000
actual works and record its size.
The current `hadoop-j09` launcher pins the tracked 12,587-byte DBLP input and its
exact SHA-256 in configuration, staging, and workflow launch checks.
It cannot produce the 100,000-work handoff as written.
Review and rehearse a larger-input producer that enforces the agreed corpus bound,
pins its manifest and checksums, and verifies the staged input before launch.
That producer and the downstream Spark staging limit both need changes.
[Hadoop launch validation][hadoop-config] and [workflow input check][launcher].

The manifest limits enrichment to linked OpenAlex works and related entities,
valid ORCID identifiers, and Crossref DOI matches.
The selected enrichment counts, bytes, and acquisition time are still unmeasured.
Avoid bulk enrichment downloads for a bounded run.
[Pinned dataset manifest][datasets].

Use committed manifests for every A-F run.
Record synchronized clocks, capacity changes in both directions, input and output
counts, service metrics, throughput, latency, failures, recovery, and duration.
Preserve raw data, failed runs, and reproducible plots.
For the burst, measure whether 250,000 works reach one million graph edges.
If they do not, increase only under a newly approved bound or get written
instructor approval for the documented reduction.
[Dataset minimums][sizes] and [experiment gate][phase15].

Spark currently permits at most 64 MiB and 256 J09 staging objects.
The sample's 18,112 J09 bytes across 24 works extrapolate to 75.5 MB at 100,000 works
before enrichment.
That projection is a sensitivity estimate using a small sample.
Record the actual S3 staging bytes and object counts and prove a reviewed larger
handoff before authorizing distributed runs.
The service's bounded S3 reader separately caps a snapshot at 32 MiB and 100,000
rows.
Prove indexed or partitioned serving for larger graph views before claiming
full-corpus query support.
Keep only samples on the Mac.
Pin dataset sizes, hashes, and cloud locations before spending.

The final release, native AWS runs, account availability, AWS charges, and
automatic teardown on success, failure, and launch absence remain evidence gates.
An offline package test and public prices cannot close them.

[backend]: ../../../infra/terraform/environments/course/backend.hcl.example
[versions]: ../../../infra/terraform/environments/course/versions.tf
[foundation]: ../../../infra/terraform/environments/course/foundation_variables.tf
[runtime]: ../../../infra/terraform/environments/course/runtime_variables.tf
[launcher]: ../../../infra/terraform/environments/course/workflow.tf
[hadoop-config]: ../../../infra/terraform/environments/course/emr.tf
[ecs]: ../../../infra/terraform/environments/course/runtime.tf
[bindings]:
  ../../../modules/services/src/main/scala/scholarchain/services/runtime/
[ingress]: ../../../infra/terraform/environments/course/runtime_ingress.tf
[data]: ../../../infra/terraform/environments/course/data.tf
[datasets]: ../../../datasets/dataset-manifest.yaml
[sample]: ../../../datasets/samples/dblp/dblp-sample.xml
[known-answer-harness]: ../../../tests/integration/known_answer_sample.py
[known-answer-receipt]: known-answer-release-receipt.json
[known-answer-result]: ../inbox/20261124T232450Z-test-engineer-P14-KNOWN-ANSWER-LOCAL.md
[known-answer-repro]:
 ../inbox/20261124T232450Z-test-engineer-P14-KNOWN-ANSWER-LOCAL-reproduction.md
[known-answer-r2]:
 ../inbox/20261124T233813Z-test-engineer-P14-KNOWN-ANSWER-LOCAL-R2-addendum.md
[loader-api]: ../inbox/20261125T000023Z-storage-engineer-P14-NEPTUNE-BINDING-api.md
[loader-report]: ../inbox/20261125T000023Z-storage-engineer-P14-NEPTUNE-BINDING.md
[loader-r2]:
 ../inbox/20261125T002137Z-storage-engineer-P14-NEPTUNE-BINDING-R2-addendum.md
[loader-check]:
 ../inbox/20261125T002444Z-storage-engineer-P14-NEPTUNE-BINDING-R2-check-addendum.md
[runner-interface]:
 ../inbox/20261125T003934Z-service-engineer-P14-NEPTUNE-RUNNER-interface.md
[runner-r2]:
 ../inbox/20261125T010421Z-service-engineer-P14-NEPTUNE-RUNNER-R2-addendum.md
[task-interface]:
 ../inbox/20261125T005105Z-infra-engineer-P14-NEPTUNE-PRIVATE-TASK-interface.md
[task-check]: ../inbox/20261125T005105Z-infra-engineer-P14-NEPTUNE-PRIVATE-TASK.md
[task-check-addendum]:
 ../inbox/20261125T005830Z-infra-engineer-P14-NEPTUNE-PRIVATE-TASK-addendum.md
[demo]: ../../../reports/demo-run-sheet.md
[release-rehearsal]: ../phase-13/offline-release-rehearsal.md
[p12-c14]: ../phase-12/runtime-retirement-c14-checkpoint.md
[retirement]: ../inbox/20261124T223823Z-infra-engineer-P11-COURSE-RETIREMENT-api.md
[automatic-retirement]: #automatic-retirement-for-one-approved-window
[smoke]: ../../../scripts/lib/phase12_ops.py
[phase14]: ../../spec/assignment.md#phase-14-apply-and-deploy-through-human-approval
[phase15]:
  ../../spec/assignment.md#phase-15-run-the-data-pipeline-and-elasticity-experiments
[sizes]: ../../spec/assignment.md#required-dataset-scope
[ec2]: https://aws.amazon.com/ec2/pricing/on-demand/
[emr]: https://aws.amazon.com/emr/pricing/
[ebs]: https://aws.amazon.com/ebs/pricing/
[emr-matrix]:
  https://docs.aws.amazon.com/emr/latest/APIReference/API_ListSupportedInstanceTypes.html
[vpc]: https://aws.amazon.com/vpc/pricing/
[alb]: https://aws.amazon.com/elasticloadbalancing/pricing/
[fargate]: https://aws.amazon.com/fargate/pricing/
[neptune]: https://aws.amazon.com/neptune/pricing/
[neptune-classes]:
  https://docs.aws.amazon.com/neptune/latest/userguide/instance-types.html
[neptune-stop]:
  https://docs.aws.amazon.com/neptune/latest/userguide/manage-console-stop-start.html
[bedrock]: https://aws.amazon.com/bedrock/pricing/
[nova]:
  https://docs.aws.amazon.com/bedrock/latest/userguide/model-card-amazon-nova-lite.html
[s3]: https://aws.amazon.com/s3/pricing/
[cloudwatch]: https://aws.amazon.com/cloudwatch/pricing/
[vector-list]:
 https://docs.aws.amazon.com/cli/latest/reference/s3vectors/list-vector-buckets.html
