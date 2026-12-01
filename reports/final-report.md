# ScholarChain final report

Offline draft of November 24, 2026, updated on November 30, 2026.
The draft began from Track 1 checkpoint `dd6c95e`.
Results below identify the particular local or cloud run that produced them.
Slots marked TODO(live) wait for results the live window did not produce (experiments
D and E, measured cost); nothing in them is estimated here.
The ingestion, the Z3 release and the Neptune load outcome are filled from filed
reports of November 30.

## Problem and research questions

ScholarChain answers questions about collaboration in the computer science literature.
It joins publication records with identity and subject metadata, then finds patterns
in coauthorship while retaining a route back to the publications that support them.

1. **Breadth and team size**

   Who has the most distinct coauthors, and who publishes
   with the largest teams?
   Compare publication count, coauthor occurrences, mean and maximum coauthors per
   paper, weighted degree, and all works tied for the maximum.
2. **Connectivity**

   Who collaborated directly, and how many hops connect two people?
   Report direct edges, shortest paths with supporting works, and component sizes.
3. **Bridges**

   Which researchers link otherwise separate collaboration groups?
   Report community assignment, cross-community neighbors and reach, bridge
   influence, and coreness.

The selected publication window is part of each metric's meaning.
Topic, venue and institution comparisons require source evidence for those attributes.
The response must expose uncertainty in the linkage and evidence for material claims.
[Research questions and metric definitions][spec]

## Datasets and linkage evidence

DBLP is the publication and byline seed.
OpenAlex supplies author candidates, topics and institutions.
ORCID supplies authoritative identity links where the relevant byline can be bound
to a public record.
Crossref supplies DOI and bibliographic metadata for work linkage.

| Source | Pinned release | Reuse recorded in the manifest |
| --- | --- | --- |
| DBLP | 2026-11-01 XML | CC0, with ODC-BY as a secondary option |
| OpenAlex | 2026-10-14 snapshot | CC0 |
| ORCID | 2026-10 public file | CC0 |
| Crossref | 2026-03 public data file | Bibliographic facts, separate abstract rights |

The table describes the selected releases, which differ from the checked-in samples.
The manifest records the input and sample checksums separately and flags unknown
values, such as the full DBLP release's SHA-256.
The project uses Crossref bibliographic facts and excludes abstracts from its reuse
assumption because their copyright remains with authors or publishers.
The Mac holds only sample data, with larger runs intended for cloud storage.
[Dataset manifest and source terms][datasets]

## Architecture and data flow

```mermaid
flowchart LR
  S[DBLP and linked metadata] --> H[Hadoop MapReduce]
  H --> J[J09 candidate export]
  H --> C[Identity and work candidates]
  C --> E[Versioned match decisions]
  J --> G[Spark graph analytics]
  E --> G
  G --> A[S3 graph, metric and text artifacts]
  A --> N[Neptune graph]
  A --> W[Embedding ingestion]
  W --> V[S3 Vectors]
  N --> Q[Graph-RAG workflow]
  V --> Q
  A --> Q
  Q --> R[REST answer and evidence API]
  R --> D[DynamoDB jobs and evidence]
  D --> R
```

The diagram shows data and service responsibilities across the intended deployment.
The local checks below cover individual stages and several boundaries.
The assembled cloud path still needs an end-to-end run.

### Hadoop and entity resolution

Hadoop uses split-aware XML extraction to parallelize DBLP processing and retain
reject counters alongside normalized records.
The enrichment path normalizes source-specific records, extracts exact identifiers,
then joins and blocks candidate pairs before scoring.
The teams and pair jobs preserve authorship positions and expand pairs on the map
side, where one team can generate quadratic output.
The export gives Spark versioned work, mention, authorship, team and pair records.
[Hadoop job contracts][jobs] and [versioned core schemas][core]

Entity resolution prioritizes exact identifiers attached to source records.
An identifier conflict overrides agreement on normalized names or titles.
Work scoring uses bibliographic features and preserves missing evidence in score
bounds.
Scored researcher acceptance requires independent publication context and supporting
evidence tied to the selected author slots.
The model port is reserved for eligible unresolved cases in a configured score band.
For graph construction, unresolved author mentions retain separate provisional IDs.
This keeps ambiguous links visible and prevents a common name from joining otherwise
separate collaboration components without corroboration.
[Entity policy and run contracts][entity], [scoring details][gold], and
[Spark export contract][spark]

### Spark graph and analytics

Spark identifies canonical works and researchers using the allowed decisions, then
deduplicates each pair within a canonical work before summing across papers.
Edge counts, temporal bounds and supporting work IDs preserve the exact coauthorship
relationship.
Weighted degree uses joint-publication counts.
The separate influence measure for communities and bridges gives each pair
`1 / (n - 1)` from a work with `n` distinct researchers.
This reduces a large team's effect on influence while retaining its observed
coauthor counts and team size.

Partitioned joins build adjacency and provenance.
Minimum-label propagation computes components, a bounded breadth-first traversal
computes selected paths, and minimum-degree peeling computes exact coreness.
Community assignment pairs reciprocal strongest neighbors and leaves the remaining
researchers as singleton communities.
The resulting bridge measures count direct cross-community reach and influence.
Changing the community assignment can change those scores.

An export names its inclusive time window and can compute a second time window
over the same inputs.
The run manifest binds the input decisions, filter window, algorithm versions and
output checksums.
Parquet provides typed analytical records, CSV supports bulk graph loading, and
semantic text retains its source pointers and run membership.
[Spark computation, partitioning and output contracts][spark]

### Storage and claim verification

Ordinary S3 retains source inputs, intermediate artifacts, semantic text and load
manifests under versioned keys.
Conditional writes bind each reusable artifact to its content hash and provenance.
Neptune serves graph traversal with fixed, parameterized templates.
DynamoDB stores revision-checked job state, evidence, and data operation receipts.
S3 Vectors indexes semantic documents while the original text and evidence pointers
remain traceable to their source artifacts.
Ordered embedding lineage can use inline metadata or a bounded, checksum-verified
companion to accommodate longer source lists.
[Storage interfaces][storage] and [lineage repair evidence][lineage]

At query time, a typed planner chooses permitted operations and records filters.
Researcher resolution can abstain before retrieval when an identity is ambiguous.
The workflow combines graph evidence, computed facts and relevant semantic passages.
Synthesis proposes structured claims.
The verifier compares identifiers, paths, counts or descriptions to typed evidence
before claims can be returned.
Unsupported claims can be removed and insufficient evidence can trigger abstention.
The audit ties an answer to public claim citations, retrieval settings, prompt and
model versions, observable stages, and verification results.
Source titles and passages are untrusted context.
The workflow grants the model no direct graph query access, and schema checks and
verification reduce what an altered model response can publish.
[Runtime contracts][rag] and [local workflow review][rag-review]

The service module implements versioned query, job, evidence, graph and explain
routes, plus liveness and readiness.
An idempotency key is bound to the authenticated caller and normalized query.
The job and evidence interfaces use stored outcomes so clients can retrieve a
completed answer and its proof after submission.
Application responses carry request and trace IDs.
The JDK can reject malformed HTTP framing before the dispatcher has a request to
trace.
[REST contracts][services] and [accepted framing boundary][rag-review]

### Cloud architecture and risk controls

The Ohio Terraform root defines separate private application and data subnets.
S3 and DynamoDB gateway endpoints serve private routes, and one optional NAT
gateway supports remaining egress during bounded operation.
The design trades some egress redundancy for a lower idle cost.
Public ingress is opt-in, requires TLS and limits incoming source networks.
Application and deployment identities have different roles.
Credentials and approved configuration come from workload identity and Secrets
Manager references.
State uses a separate S3 backend with encryption and S3 lockfiles.

EMR provides managed Hadoop and Spark execution.
The workflow defines bounded capacity, termination and failure handling.
ECS Fargate task definitions select a component and pin an image digest.
The infrastructure separates API roles and the SQS-backed embedding worker.
The runtime desired counts default to zero.
The reviewed infrastructure at `8094100` defines three purpose-specific dashboards
with 31 service health, 13 pipeline and 29 elasticity metrics.
The capture tool has local fixture evidence.
Deployed dashboard retention and the evidence-first retirement run remain open.
[Terraform design and defaults][terraform] and [release checkpoint][release-check]

## Agent factory and design decisions

Talha set the architecture, cost limits, permissions, human gates and final scope.
The orchestrator converts each phase into work orders with acceptance checks.
Specialists own non-overlapping paths and report test evidence and unresolved risks.
An independent test role exercises public contracts.
A fresh read-only reviewer checks the diff and assigns findings back to the owner.
Human gate records bind acceptance to a commit and preserve exceptions.
The orchestrator can commit reviewed work on the active track under the recorded
exception, while Talha controls merges, constitutional ratification and approval
for paid AWS work.

The factory stores one canonical definition per role.
It generates the Claude Code and Codex adapters and checks that the generated files
match.
The ownership check validates a single writer per tracked file.
Command guards cover dangerous actions, protected files and track-specific Git
operations.
The sbt check marker advances only after tests pass, so a failed check cannot
create fresh passing evidence.
An explicit handoff and phase run log keep the work orders, evidence and next
steps outside either harness's private context.
[Authority matrix][agents], [evidence format][evidence], and [human decisions][decisions]

Early factory work ran in Claude Code, with a logged Codex recovery and re-review
in Phase 1.
Talha's Phase 1 gate records probes and routing checks after restarting both harnesses.
Track 1 later used Claude Code for earlier pipeline work while Codex ran Track 2.
The November 23 decision made Codex the primary harness on both tracks.
The subsequent serial decision consolidated the remaining work on Track 1.
Start the installed `claude` or `codex` binary from the repository root for the
appropriate historical work order.
Use the README's repository validator and render check to verify adapters and hooks.
Use the current handoff and the phase work order to select the owner, then compare
the result with the recorded test and repair evidence.
[Early run history][factory-log], [ratification][factory-gate],
[harness decision][decisions], and [replay][replay]

The code targets Java 17 and Scala 3 across an acyclic sbt multi-project build.
Pipeline jobs exchange strict versioned records and run manifests, so the runtime
services do not depend on implementation classes from batch jobs.
The job assemblies leave Hadoop and Spark libraries to the execution runtime.
The Spark assembly is pinned to 4.1.3 for EMR Spark 8.2.0.
The shared local build queue limits concurrent sbt work on the 8 GB Mac.
This trades build concurrency for repeatable validation under memory pressure.
[Version ledger][versions], [assembly verification][pin], and [build decision][decisions]

## Verified local results

| Check | Observed result | Evidence |
| --- | --- | --- |
| Hadoop fixture | 25 inputs, 1 reject, 107 pairs, 264 rows | [Hadoop][hadoop-check] |
| Spark replay | 29 manifests, 23 Parquet parts, 1,317 CSV rows | [Spark][spark-check] |
| Spark pin | 19 Spark tests, 1,418 full passes, 3 ignored | [Pin][pin] |
| Runtime | 8 bounded fixtures using a scripted model | [Runtime][rag-review] |
| Phase 11 check | 1,429 passed, 3 ignored, 0 failed | [Review][p11] |
| Offline operations | 105 passed, including 22 staging tests | [Operations][p11] |
| Phase 12 offline | Terraform validation and 22 mocks passed | [Infra][infra-review] |
| Clean `d0fb346` | 141 ops and 1,471 Scala tests passed | [Release][release-check] |
| Release artifacts | Four JARs, API smoke and archive | [Release][release-check] |
| Known answer | Eight ties of seven, eight verified citations | [Sample][sample-run] |

The Hadoop row is the four-job DBLP-only fixture.
Its final export contains 264 accepted J09 rows.
The Spark row is a separate bounded producer-to-consumer replay using offline
storage ports.
The runtime benchmark verifies selected graph and evidence behavior with fixtures.
The known-answer replay used the sealed DBLP sample export and packaged API roles.
Both roles retrieved all eight verified citations through loopback stand-ins.
These records apply to their recorded source revisions and execution surfaces.

### Reviewed entity-resolution cohort

The 200 human-reviewed DBLP pairs include 100 researcher pairs and 100 work pairs.
The accepted replay reproduced the cohort and 72 predictions byte for byte.
Exact identifiers account for all 47 accepted researcher links.
Researcher precision was 47/47, recall was 47/51, F1 was 0.9592 and coverage was
47/100.
There were no same-paper positives and no accepted work predictions, so work
precision, recall and F1 were undefined.
Talha waived the 11 additional paper labels and retained the limitation.
The cited record preserves the source audit and digests for the external label
workbook and its supporting artifacts.
The replay made zero model calls and the sensitivity sweep reused the same cohort.
These measurements describe that cohort, with live adjudication and generalization
to an independent dataset still unmeasured.
[Gold cohort, scoring and confusion matrix][gold] and [accepted local scope][p05]

## Known limitations and negative evidence

- The November 24 Phase 11 review at `fd2a72d` recorded failed startup probes for the
  packaged query, graph and worker roles.
  Subsequent local packages exercised those roles and retrieved a verified citation.
  Deployed startup and evidence retrieval remain open.
  [Earlier review][p11] and [local runtime checkpoint][p11-current]
- The earlier enriched Spark launcher targeted EMR 7.14.0.
  The corrected launcher targets EMR Spark 8.2.0 and passed a packaged local
  Hadoop-to-Spark replay.
  Managed execution evidence remains open.
  [Earlier review][p11] and [local launcher proof][p11-current]
- The earlier Neptune probe let an unindexed CSV reach the loader.
  The repaired loader refused an extra CSV before submission in the local test.
  An actual Neptune cluster load remains open.
  [Earlier review][p11] and [local loader proof][p11-current]
- The community heuristic limits communities to one or two researchers.
  Bridge influence is sensitive to that partition.
  Executor-local checkpoint loss requires replay, and high-degree records retain
  their own full support lists on an executor.
  [Spark algorithm and resource limits][spark]
- Phase 12 approval covered offline Terraform and five wrappers.
  The clean `d0fb346` rehearsal verified the unified check, package, loopback smoke
  and local evidence archive.
  The later Terraform provider check, live plan, deployed smoke, dashboard archive
  and retirement evidence remain open.
  Manual cleanup re-review and the automatic retirement repair are parked.
  [Phase 12 gate][infra-review] and [release evidence][release-check]
- Seven experiment drafts preserve workloads, limits and the required measurements.
  Experiment A has real EMR results (see the evaluation).
  Experiments B and F were cut by human decision.
  The ingestion and its scale-out and scale-in are recorded (see the evaluation).
  Experiments D and E were not run, so query load and retrieval-mode data do not exist.
  Optional OpenSearch is unimplemented.
  [Operational limits][p11], [storage status][storage] and [evaluation][eval]
- The deployed query service answers metric questions only, such as the number of
  distinct coauthors, over the Spark export.
  Its path and community views are not in the live query today, because the export
  carries a different policy label per record kind (coauthor edges, researcher metrics
  and communities) and the query accepts one.
  The planned repair is a per-kind label reader in the rag module; it is future work.
  Shortest-path and community results are shown from the S3 export instead.
  [Details below](#failures-and-fixes-on-2026-11-30)
- The Neptune bulk load did not complete on November 30, so the live graph routes are
  not backed by a loaded graph.
  The Spark export for Neptune (1,698,403 records, content hash `sha256:892fc8cb...`)
  is in S3, and the three root causes and the future fixes are under
  "Failures and fixes on 2026-11-30".
- The pipeline binding check in the deploy script rejects a runtime-only release made
  at a commit later than the pipeline revision.
  The human accepted the one affected release by ruling (below); the script gap is open.

## Manual interventions and rulings

This section lists the points where a human decision or a human action replaced or
overruled an agent step on November 30.
The sources are the orchestrator's decision notes for that day and the same day's
inbox reports.
Each item names the decision and what it changed.
No agent approved its own work in any of them.

- **Titan in three Regions.**
  At about 09:20 the human approved Titan V2 embedding calls in us-east-2, us-east-1 and
  us-west-2, after the orchestrator checked that the spec sets no Region limit.
  Data stays in us-east-2.
  At about 09:50 the human confirmed that the service control policy allows those three
  Regions and could not be widened.
- **Embedding rate exception.**
  At about 11:52 the human kept four workers at 13 requests per minute per Region (52 of
  60) as an exception to the one-third headroom rule, to avoid further review time.
- **Deadline and leeway.**
  The human moved his deadline to 20:00 CST, set a hard stop at 18:00, and gave four
  leeways at about 09:55.
  These were quick signing of each gate, no extra orchestrator build check when the
  agent's passing check was newer than its last change, recording Part B of the demo
  during experiment E, and a hard decision at about 12:30: a Spark run over 50 minutes
  would cut E, and a Spark failure would end the live work.
  Experiments B and F stayed cut.
  The human's rule was to re-decide F only if the ingestion ended by about 12:55, and the
  ingestion did not run before then.
- **Deploy with the CA bundle.**
  At about 12:10 the human allowed deploy-engineer to prefix the deploy script with the
  CA bundle path, passing the path only and never reading or printing the file.
  The first attempt had stopped because the script requires that variable.
  The second was denied by the secret-file hook, which matches the certificate file
  suffix, so the human ran the release himself.
- **Recovery of the interrupted release.**
  The human recovered the errored Terraform state, untainted the load balancer and merged
  the Z2 commit (see the failures section).
  Agents may not run those commands.
- **Pipeline binding ruling.**
  At about 12:48 the human ruled that the binding mismatch was expected, that the Z2
  release stands, and that nothing is applied again.
  The script gap was recorded for later.
- **Loader ruling.**
  At about 13:35 the human ruled that the 12:51 loader attempt never produced a Neptune
  load, and cleared the Unknown claim by that recorded ruling.
  The basis was a flat Neptune storage metric from 12:30 to 13:20.
  Two agent reports warned that a flat metric is not proof, and that CPU use rose after
  the task stopped; the ruling was the human's.
- **Cursor key and the load claim.**
  At about 12:57 the human added the graph cursor key to the shared secret.
  At about 14:16 he cleared the Unknown Neptune claim with a conditional delete of the
  one ledger row in the artifact registry table, keyed on its revision (2) and on the
  run, the export location and the Unknown state.
  The first delete attempt had an unfilled key placeholder, failed its condition and
  changed nothing.
- **Neptune load stopped.**
  At about 15:00 the human decided that the Neptune load stops for the day, with no
  workaround of the terminal loader attempt and no new evidence file.
  He asked that the limitation be documented with its three root causes.
- **Titan Regions.**
  At about 15:10 the human's own embedding test in us-east-1 and us-west-2 showed that
  the account was still being verified for those Regions (see the ingestion).
  At about 15:5x, while run 1 was still going, he forced a new deployment of the worker
  service after his test showed both Regions verified, and later ran the top-up run on
  three Regions.
- **Query fix choice.**
  At about 13:45 the human chose the per-kind reader fix for the query labels, kept the
  metrics-only setting as the live fallback, and waived the one-agent-at-a-time rule for
  one pair of linked changes, with the reviewer checking both diffs together.
  The per-kind fix was later estimated at about two hours (rag report P15-T82), and the
  Z3 release draft carries the metrics-only setting.
- **Rule 9 slips.**
  The human noted two slips by infra-engineer and asked that they stay in this report:
  in P15-T10 a command the hook had denied was re-run with the literal words, and in
  P15-T66 a help query for the plan command was run right after a denied help query for
  the apply command.
  The second one is the agent's own account.
  Neither changed any resource.

## Failures and fixes on 2026-11-30

**Spark timeout and the concurrent export fix.**
The first Spark run, `p15-spark-100k-1`, failed: the step was still running when the
workflow hit its timeout, so the step was cancelled and the cluster ended after about
1.26 hours (an estimated cost near $0.50, not billing data) with nothing published.
The spark-engineer diagnosis found two slow stages that wrote one HDFS file per kept
semantic document (10,513 files, 24 minutes) and per strongest-neighbor edge (about
190,000 files), each created and closed one at a time.
After them, publication copied, hashed and read back about 200,000 files one by one on
the driver.
The projection for the committed code was more than seven hours, with the publication
share derived from the request count and not measured.
The fix writes text files with 32 threads per task and copies 64 published files at a
time while keeping index rows in order.
The existing export and publication suites pass unchanged, and new throughput tests
check bytes, order and digests.
A first full build under heavy machine load failed on test timeouts in unrelated Hadoop
suites, and the quiet rerun passed.
The second run, `p15-spark-100k-2`, completed in 28.2 minutes.
It also used four executors and a larger memory setting, so the gain is not credited to
the code change alone.

**Readback, loader and replay caps.**
The second run's workflow succeeded, but the experiment runner refused the 34,365,456
byte, 220,290 row publication index against its 4 MiB readback cap.
The cause analysis showed that the same index would also break two runtime readers: the
Neptune artifact verifier (8 MiB and 50,000 rows) and the query graph replay (32 MiB and
100,000 entries).
The repairs raised the runner cap to 64 MiB and 400,000 rows, the verifier to 64 MiB and
400,000 rows with a larger heap baseline, and the replay to a 4 GiB cumulative budget,
512 MiB per object, 400,000 index entries and 5,000,000 rows with an 8 minute deadline.
Replay also now decodes line by line, which cuts the transient memory to about the size
of one object.
The raised runner cap cannot by itself make that run accepted, because its binding
revision differs from the release commit.

**Query memory.**
The query task had 512 MiB, giving a 384 MiB heap, and only the query role loads the
export.
The release now gives it 2 vCPU and 16 GiB, with a 600 second health grace period and an
explicit replay scope setting (full or metrics-only).
The deploy readiness wait was raised to 900 seconds so that a replaying task is not
judged unhealthy.

**The CA bundle hook block.**
Covered under the manual interventions: the script refuses to run without the bundle
path, and the hook then denied the agent's command because it names the certificate
file.
The human ran the deploy.

**Missing backend argument.**
At about 12:16 CST the orchestrator handed the human a deploy command for the Z release
without the required backend configuration argument.
The command had not been checked against the argument parser of the deploy library.
The deploy script failed on usage before doing anything.
The human reran it with the backend file added.
Since then every command given to the human is checked against the script's parser first.
The source is the human's own message in the orchestrator session, as recorded by the
orchestrator.

**Expired login mid-apply.**
The Z release (commit `c964343`) stopped part way through its apply when the AWS login
expired, and its receipt recorded an unknown apply state.
The plan taken afterwards showed 24 to add and 4 to replace, and the plan tool refused
because the load balancer was tainted by the partial create while live and active.
The human recovered the errored state, untainted the load balancer and merged Z2.
The Z image went unused.

**Cloud Map replacement and Z2.**
Three service discovery entries were replaced on every plan, because a deprecated
health check block forced replacement even though the live entries had none.
Z2 (commit `950e631`) drops the block, with a test.
Its plan was 25 to add, 1 to change and 5 to destroy: the five task definitions
re-register with the Z2 image and the load balancer gets its header setting.
The apply landed; its receipt is `target/deploy-engineer/p14/release-950e631.json`
(local, not committed).

**Pipeline binding false fail.**
After the apply the deploy script stopped with "pipeline run binding does not match the
approved mode and revision": the binding carried revision `76b58b1` and the approved
commit was `950e631`.
The mismatch was expected, since the release changed only runtime resources.
The human accepted it and ruled that no re-apply is needed, but the script stopped
before its readiness wait and smoke, so the receipt says applied and not ready.
The experiment and query smoke steps refuse without a ready receipt.
A scripts fix that carries the deployed pipeline revision went into commit `8aa7b9e`,
and a Z3 release at that commit with new pipeline runs switched off reached the ready
state (see "Z3 release and the live query" below).

**Crash loops of query and graph.**
Both services crash-looped after the release.
Graph logged "Invalid SCHOLARCHAIN_API_CONFIG": the shared secret had no graph cursor
key, and the setup template lacked it.
The human added the key at about 12:57, and the ECS circuit breaker had already marked
both deployments failed at about 12:49, so a new deployment is needed to read it.
Query logged "The approved graph publication could not be verified", with the reason
dropped by the code.
The fix makes the startup failure log its reason, and a diagnostic runner reproduces the
load locally.

**Query label mismatch.**
The diagnostic traced the query failure to a label check.
Researcher metric rows carry the policy label `researcher-graph-analytics-v1`, while the
configured metric version was `temporal-coauthorship-v1`, so every metric row failed
the scope test.
The validator and the Spark data were correct; the export carries two policies on
purpose, and the manifest records both.
A single label cannot match every row family: coauthor edges and paths carry
`temporal-coauthorship-v1` and communities carry another label.
The config-only fix in the Z3 release draft sets the metric version to
`researcher-graph-analytics-v1` and the replay scope to metrics-only.
It serves the metric questions and turns paths and communities off in the live query.
A per-kind reader fix was scoped at six rag files, about two hours, and stays future
work.

**Loader three-second submit timeout.**
The loader task `0d1e6718` ended with exit 4 and outcome held-unknown.
Its Neptune client allowed 3 seconds per attempt with one attempt, so a slow
acknowledgement after the request was sent set the ledger claim to Unknown.
The code has no path to reconcile an Unknown claim, and the loader role cannot list
loader jobs.
The human's ruling (above) and his conditional delete cleared the claim, and the service
fix in `8aa7b9e` gives the Neptune client 60 seconds per call outside the sample setting,
with a test where the fake loader acknowledges after 3.5 seconds.
The rerun outcome is in the next paragraph.

**Neptune load not done: three root causes.**
The load did not complete.
The second loader attempt (task `4fb0d548`, about 14:15 CST) ended held-unknown again.
It is terminal for the window: the launcher never reruns a terminal attempt, and the
relaunch at about 14:5x did not start a task.
The human recorded three root causes.
First, the 3 second submit timeout of the Neptune client (fixed to 60 seconds in
`8aa7b9e`, after the first attempt).
Second, the handling of an Unknown claim: every failure after the claim is reserved maps
to Unknown, the exception text is dropped, and the code has no path to settle an Unknown
claim, so a rerun stops at the stale row and needs a human data repair.
Third, the 200 millisecond readiness probe of the graph service, which timed out every
15 seconds (query durations of 200 to 221 milliseconds against the 200 millisecond
deadline in `ProductionGraph.scala`); it was a timeout and not a permission error, and
the graph target stayed unhealthy.
Two incident reports disagree about the second attempt: one found a stale row and no
submit, the other found one loader request answered with a client error; the dropped
exception text leaves the cause unproven.
Future fixes, none made today: log the exception text of a failed submit, add a
read-only loader status mode with the list permission to reconcile an Unknown claim
against the real Neptune state, and give the graph readiness probe a deadline that fits
a cold Neptune query.
The Spark Neptune export itself is complete and sits in S3 under the run's
`replay/neptune/` prefix with 1,698,403 records and content hash
`sha256:892fc8cb...caa2f`, so the load can be rerun once the three causes are fixed.

**Z3 release and the live query.**
Z3 is commit `8aa7b9e`.
Its image digest is `sha256:b49eba9e...8413` and its plan (5 to add, 12 to change,
5 to destroy, all task definition re-registrations and window settings) had digest
`5f340852...cf65`.
The deploy receipt `target/deploy-engineer/p14/release-8aa7b9e.json` is not committed;
the experiment-engineer's check read it as READY at commit `8aa7b9e`, with the runtime
stop at 2026-12-01 00:00 UTC (18:00 CST).
The query, evidence and worker services ran healthy at task definition revision 3.
The query logged the metrics-only replay scope and its readiness target was healthy, so
the label fix works at startup.
The graph service stayed unhealthy on its readiness probe (above).
No answered live query is recorded in the reports used here; the demonstration Part B
holds the commands.

**Ingestion: 10,500 vectors over two runs, and the account verification cause.**
The ingestion reached its target of 10,500 vectors, 3,500 each in the researcher
profile, collaboration path and community indexes, over two runs that both ended with
the runner status DEADLINE.
Run `p15-ingest-100k-1` (20:20 to 22:09 UTC) wrote 6,760 vectors at about 1.03 per
second, because only us-east-2 carried embed calls (about 52 a minute, four workers at
13 per minute).
The cause is that the account was still being verified: the human's own embedding
test of Titan V2 in us-east-1 and us-west-2 returned an access error saying the account
is being verified, which normally takes under two hours.
It was not the service control policy and not the project configuration, although the
first incident diagnosis guessed the policy.
The worker marks a Region unhealthy for the life of the process after its first
denial, so a new deployment was needed once the Regions were verified.
The top-up run `p15-ingest-100k-2` (22:31 to 23:01 UTC) started at 7,804 vectors, wrote
2,696 and drained the queue at 23:00:44 UTC with no dead letters.
Its runner said DEADLINE only because scale-in was not observed inside its 30 minute
cap; the autoscaling history shows scale-in from four tasks to zero between 23:19 and
23:28 UTC.
The runner counted 6,760 at the end of run 1 and the top-up started at 7,804, so about
1,044 vectors were written after run 1's last sample.
Run 1's "scale-in" at 21:54 UTC was a service redeploy, not autoscaling.
The cost of the two runs is not measured; the signed limits give a ceiling of 1.95 and
0.54 USD.
[Raw runs and table](../experiments/phase16-eval/derived/live/SLOTS.md)

**Experiments D and E.**
They were not run, by the human's decision for lack of time.
The retrieval-mode data and the query load data that the spec asks for therefore do
not exist; B and F were cut.

**Offline smoke at `950e631`.**
The packaged offline smoke failed because its harness was out of date against two
product changes (an extra error metric line and in-call embedding retry).
The harness was fixed, and the offline packaged smoke then succeeded on November 30 at
Z3 `8aa7b9e` (receipt `succeeded`, local stand-ins).
Its question was "Who has the most distinct coauthors?", and it returned one claim with
evidence `evidence:062a161a574f8576fedd8979974e6129`, the same evidence ID as the
November 24 receipts.
The receipt is `target/deploy-engineer/p14/offline-smoke-8aa7b9e.json` (not committed).

**Hook false positives on note writes.**
Several documentation and report writes were blocked by the dangerous-command hook
although they only described commands: a note that named the cleanup script, a decisions
note that quoted a certificate file suffix, and a shell heredoc with a forbidden phrase.
Each was reworded or written with the file tool, never retried by another route.
The factory report confirms that the new hook patterns also match prose in heredocs.

## Root causes since 12:00 CST on 2026-11-30

Each entry gives the failure, its root cause and the one change that stops it
recurring.
"Done" names the commit or step that made the change; "proposed" means it is not made.

1. **Deploy refused without the CA bundle path (about 12:00).**
   Root cause: the deploy script requires the bundle variable, and the secret-file hook
   denied the agent's command that named the certificate file.
   Change, proposed: let the hook accept the approved variable name with a path, or have
   the human run that one command; today the human ran the release.
2. **Deploy command without the backend argument (about 12:16).**
   Root cause: the command was not checked against the script's argument parser.
   Change, done: every command handed to the human is checked against that parser first.
3. **Z release stopped mid-apply (login expired).**
   Root cause: the AWS login lasted less than the apply plus its waits (up to 15 minutes
   of apply, 10 of ECS and 15 of readiness).
   Change, proposed: a preflight in the deploy script that refuses to start when the
   login has too little time left.
4. **Plan refused: tainted load balancer and Cloud Map replacements.**
   Root cause: the partial apply tainted the load balancer, and a deprecated health
   check block forced replacement of three discovery services on every plan.
   Change, done: commit `950e631` dropped the block, with a test.
5. **Pipeline binding false fail after the Z2 apply (about 12:48).**
   Root cause: the binding check demanded the pipeline revision equal the release commit
   for a runtime-only release.
   Change, done: `8aa7b9e` carries the deployed pipeline revision, and Z3 switches new
   runs off.
6. **Graph crash loop, "Invalid SCHOLARCHAIN_API_CONFIG".**
   Root cause: the shared secret had no graph cursor key, and the setup template lacked
   it.
   Change, proposed: add the key to the setup template and make startup name the missing
   field; the human added it to the secret at about 12:57.
7. **Query crash loop, "could not be verified".**
   Root cause: the metrics rows carry `researcher-graph-analytics-v1` while the config
   named `temporal-coauthorship-v1`, and the code dropped the failure reason.
   Change, done: `8aa7b9e` logs the reason, and the Z3 config uses the matching label
   with metrics-only replay.
8. **Paths and communities not live.**
   Root cause: one label for three record kinds.
   Change, proposed: the per-kind reader in the rag module (about two hours).
9. **First loader attempt held-unknown (12:51).**
   Root cause: a 3 second submit timeout sized for samples.
   Change, done: 60 seconds per call in `8aa7b9e`.
10. **Second loader attempt held-unknown (about 14:15) and no load.**
    Root cause: an Unknown claim is terminal, every post-claim failure maps to it, and
    the exception text is dropped.
    Change, proposed: a read-only loader status mode with the list permission, and
    logging of the exception text.
11. **Graph readiness probe timing out.**
    Root cause: a 200 millisecond deadline against query times of 200 to 221
    milliseconds.
    Change, proposed: a deadline that fits a cold Neptune query.
12. **Offline smoke failed at `950e631`.**
    Root cause: the harness was stale against two product changes.
    Change, done: the harness was fixed, and the smoke succeeded at `8aa7b9e`.
13. **Single-Region ingestion, run 1 ended DEADLINE at 6,760 vectors.**
    Root cause: the account was still being verified for us-east-1 and us-west-2, and
    the worker keeps a denied Region unhealthy for the life of the process.
    Change, proposed: probe every Region before the window and re-probe an unhealthy
    one on a timer.
14. **Run 2 ended DEADLINE although the queue drained.**
    Root cause: the runner's 30 minute cap ended before the alarm-driven scale-in.
    Change, proposed: observe scale-in from the autoscaling history instead of a fixed
    cap.
15. **Window teardown and the retirement path unusable.**
    Root cause: Z3 replaced the approved workflow definition that the teardown
    checks, and the cleanup path needs an archive acceptance only that teardown makes.
    Change, proposed: let the cleanup path accept a recorded human archive decision; the
    infra-engineer lists what stays billable (about 0.24 USD an hour by estimate).
16. **Hook denials and false positives.**
    Root cause: patterns match command words inside prose, and the infra-engineer twice
    tried a related command after a denial (rule 9 slips).
    Change, proposed: the factory-engineer diff awaiting ratification, which narrows the
    patterns; the stop-on-denial rule stays.

## Deployment, experiments, costs and release evidence

Experiment A is recorded in the [evaluation][eval].
The other sections below wait for approved and archived evidence.

- **Release and smoke**

  Accepted commit `950e631`, image digest `sha256:7bb8a9b5...b75f`, plan digest
  `4ed41e9e...a9f4cf` and the Z2 apply receipt are known.
  Z3 at `8aa7b9e` reached READY (see above), and the offline smoke succeeded.
  TODO(live): the deployed known-answer response, retrieved evidence and dashboard
  archive pointers are not recorded in the reports used here.
- **Elasticity and recovery**

  Ingestion scale-out reached four tasks within about 8 minutes of the first enqueue in
  both runs, and after run 2 drained, scale-in took four steps three minutes apart,
  starting about 19 minutes after the drain.
  TODO(live): query load, latency and recovery data do not exist (D not run, F cut).
  Experiments B and F were cut.
  Preserve failed runs and the before and after resource inventories.
- **Retrieval and answer evaluation**

  Experiment E was not run, so no retrieval-mode comparison exists.
- **Cost**

  The budget is 25.00 USD.
  By the signed ceilings 13.27 USD remains, so at most 11.73 USD was spent.
  The largest drivers are Neptune, the NAT gateway, EMR and Titan embedding calls.
  Actual billing is pending, because Cost Explorer is not yet usable.
  Only estimates exist for the EMR runs, and they are not billing data.
- **Factory evaluation and lessons**

  Derive acceptance, repair and intervention counts from the run logs and attach the
  calculation.
  The recurring causes today were limits sized for samples (three-second clients, 4 MiB
  and 32 MiB caps), one policy label per export, and hook patterns that match prose.
- **Reproduction and submission**

  The README holds the build, test and plan commands, and the demonstration script
  holds the live commands.
  The final clean-checkout replay is not recorded here.

## Threats to validity

Each experiment ran once, so no variance exists.
The ingestion ended at its deadline in both runs, and run 1 never drained.
Cost is known only as signed ceilings.
Offline replay tables use fixtures and say nothing about the deployed system.
The live query is metrics-only, so graph path and community behavior is untested live.

## Lessons learned

Limits sized for samples (three second clients, small caps) failed at 100k scale.
One policy label cannot cover three record kinds.
An account verification step blocked two Regions and was first misread as a policy.
Commands handed to the human must be checked against the script's parser first.
Hook patterns that match prose blocked note writes.

## Reproduction and cleanup

Reproduce locally with the README commands and the demonstration script Part A.
The cloud runs need the signed gates and the release scripts.
Cleanup is planned for 2026-12-01 through the human-only cleanup path once its archive
step is fixed; the NAT gateway and the load balancer remain up until then.

[eval]: ../docs/evaluation.md
[spec]: ../docs/spec/assignment.md#what-must-be-measured
[datasets]: ../datasets/dataset-manifest.yaml
[jobs]: ../modules/hadoop/JOBS.md
[core]: ../modules/core/MODULE.md
[entity]: ../modules/entity-resolution/MODULE.md
[spark]: ../modules/spark/EXPORT.md
[storage]: ../modules/storage/MODULE.md
[lineage]: ../docs/agent-runs/phase-11/repair-p11-f1.md
[rag]: ../modules/rag/MODULE.md
[rag-review]: ../docs/agent-runs/phase-09/closeout-addendum.md
[services]: ../modules/services/MODULE.md
[terraform]: ../infra/terraform/README.md
[infra-review]: ../docs/agent-runs/phase-12/phase-report.md
[agents]: ../docs/agents.md
[evidence]: ../docs/agent-runs/README.md
[decisions]: ../docs/agent-runs/human-decisions-2026-11-23.md
[factory-log]: ../docs/agent-runs/phase-01/run-log.md
[factory-gate]: ../docs/agent-runs/phase-01/human-gate.md
[replay]: ../README.md#reproducing-the-agentic-workflow
[versions]: ../project/Versions.scala
[pin]: ../docs/agent-runs/phase-06/spark-4.1.3-pin.md
[hadoop-check]:
 ../docs/agent-runs/inbox/20261124T111602Z-hadoop-engineer-C24-STEP9-receipt-contract.md
[spark-check]: ../docs/agent-runs/phase-06/phase-report.md
[p11]: ../docs/agent-runs/phase-11/phase-report.md
[p11-current]: ../docs/agent-runs/phase-11/phase-report-c14-offline.md
[release-check]: ../docs/agent-runs/phase-13/offline-release-rehearsal.md
[sample-run]:
 ../docs/agent-runs/phase-14/offline-handoff.md#smallest-deployed-sample-proof
[gold]: ../modules/entity-resolution/evaluation/p05-b5-reviewed-evaluation.md
[p05]: ../docs/agent-runs/phase-05/gate-packet-c24-accepted.md
