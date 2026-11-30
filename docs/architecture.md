# Architecture

ScholarChain answers collaboration questions about scholarly authors with evidence.
It has a build-time pipeline that makes artifacts and a runtime service that answers.
The two sides meet only through versioned `core` contracts on S3
([module boundaries](../AGENTS.md#module-dependency-boundaries)).
Status of evidence: local and offline results are linked below; every cloud result is a
TODO until its run is archived.

## Build-time pipeline

```mermaid
flowchart LR
  D[DBLP and linked metadata] --> H[Hadoop J01 to J09]
  H --> X[J09 graph-export-v2]
  H --> E[Entity resolution MatchDecision v1]
  X --> S[Spark temporal graph and metrics]
  E --> S
  S --> P[Parquet graph, metric and text exports with load manifests]
  P --> N[Neptune bulk load]
  P --> I[Embedding ingestion via SQS]
  I --> V[S3 Vectors]
  P --> DB[DynamoDB manifests and evidence]
```

- Hadoop job contracts: [JOBS.md](../modules/hadoop/JOBS.md).
- Spark export contract: [EXPORT.md](../modules/spark/EXPORT.md).
- Identity matching and policy:
  [entity-resolution](../modules/entity-resolution/MODULE.md).
- Loaders and key schemas: [storage](../modules/storage/MODULE.md).
- Local proof of the chain: [final report, verified local results][fr-local].
- TODO(P15 integrated Hadoop, Spark and ingestion runs): link the archived run
  records here once filed under `docs/agent-runs/phase-15/`.

## Runtime

```mermaid
flowchart LR
  C[Client] --> API[services: /v1 routes]
  API --> Q[rag: planner, resolver, retrieval, fusion]
  Q --> N[Neptune graph templates]
  Q --> V[S3 Vectors]
  Q --> B[Bedrock embeddings and answer model]
  Q --> CV[claim verification against evidence IDs]
  API --> DB[DynamoDB jobs and evidence]
  W[SQS embedding worker] --> V
```

- Route reference:
  [services MODULE.md, public API](../modules/services/MODULE.md#public-api).
- Query plan, fusion and claim verification: [rag](../modules/rag/MODULE.md).
- Dependency rule: `services` depends on `core`, `rag`, `storage`; no module depends on
  `services`.
- Local packaged proof (loopback stand-ins, known answer with eight verified
  citations): [final report][fr-local].
- TODO(P15 live smoke): deployed query, graph and worker health and a live known-answer
  response, from the Phase 15 or 16 smoke record.

## Infrastructure

Terraform under `infra/terraform/` defines the Ohio (`us-east-2`) VPC, KMS, S3,
EMR, DynamoDB, Neptune, S3 Vectors, ECR, ECS Fargate, Step Functions, SQS and
dashboards.
ECS desired counts default to zero and ephemeral resources retire after a run.
See the [Terraform README](../infra/terraform/README.md) and the
[cloud architecture section of the final report][fr-arch].
Fixed ARNs and model IDs are explained in
[configuration-rationale.md](configuration-rationale.md).

## Agent system

The agent roles, ownership and gates are in [docs/agents.md](agents.md).
The [README section](../README.md#reproducing-the-agentic-workflow) reproduces them.

[fr-local]: ../reports/final-report.md#verified-local-results
[fr-arch]: ../reports/final-report.md#cloud-architecture-and-risk-controls
