# ScholarChain final report

Offline draft, November 24, 2026.
The draft began from Track 1 checkpoint `dd6c95e`.
Results below identify the particular local run that produced them.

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
  S3 Vectors and Bedrock live results, load and recovery data, and observed
  scale-out and scale-in are outstanding.
  Optional OpenSearch is unimplemented.
  [Operational limits][p11] and [storage status][storage]

## Deployment, experiments, costs and release evidence

Pending approved and archived evidence for the remaining report sections.

- **Release and smoke**

  Add the accepted commit, saved plan digest, image digests,
  revision and health checks, known-answer response, retrieved evidence, and run
  and dashboard archive pointers.
- **Elasticity and recovery**

  Report each experiment's workload, run IDs, timings,
  throughput, latency, errors, capacity changes, retries and recovery.
  Preserve failed runs and the before and after resource inventories.
- **Retrieval and answer evaluation**

  Add the versioned question set and expected
  evidence, compare retrieval modes, and report claim support, errors and
  abstention against the frozen inputs.
- **Cost**

  Itemize measured or estimated costs by run with the basis, exclusions,
  retained resource costs, cleanup evidence and the combined course total.
  The course cap is $25.
- **Factory evaluation and lessons**

  Derive acceptance, repair and intervention
  counts from the run logs and attach the calculation.
  Record recurring failure causes, safeguards that helped and limitations.
- **Reproduction and submission**

  Link the final clean-checkout replay, signed
  gates, release manifest, submission README commands, final tag and demo.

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
