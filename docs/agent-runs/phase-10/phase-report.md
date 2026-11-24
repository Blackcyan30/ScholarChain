# Phase 10 report - REST microservices

The locally reviewed REST runtime provides query and job, evidence and explain, and
graph route groups. The bounded loopback fixture returns a cited answer and verifies
the evidence and explanation through HTTP. Production binding is parked under
[P10-B3](#p10-b3). [Work order](prompt.md), [group evidence][group].

## Locally reviewed scope

| Task | Owner | Track 2 commit |
| --- | --- | --- |
| P10-T1 HTTP foundation | service-engineer | `5933f83` |
| P10-T2 durable query jobs | service-engineer | `c7a5097` |
| P10-T4 prompt resources | build-engineer | `3c1504b` |
| P10-T6 assembled Netty metadata | build-engineer | `16d68ba` |
| P10-T3 evidence, graph, explain and composition | service-engineer | `584cb1e` |
| P10-T5 loopback REST contracts | test-engineer | `36f7372` |

The last C20 `sbt -Dsbt.task.cpus=1 check` exited 0 at 11:03:42 CST on November 23.
Ten project runs reported 1,240 passed, six ignored, zero failures and zero errors.
The 50 service tests include 15 read, 24 query and 11 HTTP tests.
All 10 REST loopback tests passed.
The worktree included uncommitted Phase 9 drafts. [Check evidence][group].

## Requirements and gate

| Assignment lines | Local evidence and disposition |
| --- | --- |
| 1593-1603 | Sync and async jobs, durable state, stage, errors and results pass. |
| 1605-1617 | Scoped evidence, bounded graph and public explain output pass. |
| 1619-1634 | HTTP and operations pass locally. Production auth remains P10-B3. |
| 1637-1646 | Every required behavior runs in the bounded loopback suite and passes. |
| 1648-1649 | Combined check passes. Route and operational details follow below. |
| 1654 | Thin dispatch to typed ports passes. |
| 1655 | Correlated application errors pass. Native framing remains P10-B1. |
| 1656 | Public health reveals liveness only. |
| 1657 | The versioned examples agree with the contract tests. |
| 1658 | A loopback request reaches a cited answer and persisted evidence. |

[Assignment][spec], [HTTP review](http-foundation.md#scoped-review),
[query and asset review](query-jobs-and-assets.md), [read and contract review][group].

## Routes and status codes

| Method and path | Success or expected state |
| --- | --- |
| `POST /v1/query` | 200 completed sync or 202 accepted or pending. |
| `GET /v1/jobs/{jobId}` | 200 with state, stage, timestamps and result or error. |
| `GET /v1/jobs/{jobId}/result` | 200 result, 409 pending or the stored typed error. |
| `GET /v1/evidence/{evidenceId}` | 200 with source and supporting content. |
| `GET /v1/queries/{queryId}/evidence` | 200 with the caller's published bundle. |
| `GET /v1/graph/nodes/{nodeId}` | 200 with the validated graph node. |
| `GET /v1/graph/nodes/{nodeId}/neighbors` | 200 with neighbors and page cursor. |
| `GET /v1/explain/{queryId}` | 200 with executed plan and allowlisted audit fields. |
| `GET /healthz` | 200 public liveness. |
| `GET /readyz` | 200 readiness or 503 `NOT_READY`. |
| `GET /metrics` | 200 authorized optional snapshot, 404 when disabled. |

| Status | Error codes |
| --- | --- |
| 400 | `INVALID_REQUEST` |
| 401, 403, 404, 405 | `UNAUTHORIZED`, `FORBIDDEN`, `NOT_FOUND`, `METHOD_NOT_ALLOWED` |
| 409 | `IDEMPOTENCY_CONFLICT`, `INCOMPATIBLE_STATE` |
| 413, 415 | `PAYLOAD_TOO_LARGE`, `UNSUPPORTED_MEDIA_TYPE` |
| 422 | `UNSUPPORTED_CONSTRAINT`, `UNSUPPORTED_RETRIEVAL_MODE` |
| 429, 500, 502 | `RATE_LIMITED`, `INTERNAL_ERROR`, `DOWNSTREAM_FAILURE` |
| 503, 504 | `NOT_READY` or `UNAVAILABLE`, `TIMEOUT` |

An unknown or out-of-scope resource returns 404.
An application error includes `error`, `message`, `requestId`, `traceId` and `retryable`.
Responses from the dispatcher carry `X-Request-Id` and `X-Trace-Id`.
[Service API][api], [wire types][wire], [exercised JSON examples][examples].

## Composition, authentication and time limits

The JDK HTTP transport delegates to `ApiDispatcher`.
`ServiceRuntime` selects `Queries`, `EvidenceAndExplain` and `Graph` independently.
Query workers call `AuditedQueryExecution` and persist job state and evidence through
`DynamoStore`.
Read routes expose evidence and explain after durable job success and check tenant and
subject before returning results.
Graph routes call the injected `GraphReader` with caller identity and a deadline.
Neighborhoods enforce depth 1-3, limit 1-200 and allowlisted edge types.
The opaque cursor expires after 15 minutes and binds the caller and query parameters.
[Runtime][runtime], [graph bounds][graph], [archive][archive].

The required injected `Authorization` checks a single credential header and the route.
It returns a subject and tenant before private routes parse a request body.
The public health route reports only liveness and readiness waits up to 250 ms.
The pinned transport caps request intake at six seconds and response transmission at
30 seconds, plus timer granularity.
[Transport milestone](http-foundation.md), [service API][api].

Default query deadlines are 15 s sync and 60 s async, with a 2 s datastore budget.
Evidence reads default to 2 s and graph reads to 1.5 s.
Bounded workers and separate query and graph circuits protect dependencies.
Each circuit defaults to a threshold of three failures and a 30 s reset interval.
Query state uses conditional writes and keyed reconciliation, so a replay or ambiguous
write does not require another model call.
[Query milestone](query-jobs-and-assets.md), [settings][runtime], [query settings][qs].

## P10-B3

`services/assembly` produced a 36,985,674-byte JAR.
The pinned JShell probe verified three byte-matched prompt resources and ten Netty
modules. A ZIP comparison verified all 60 Netty properties. [Artifact evidence][group].

The JAR manifest has no `Main-Class`.
The local runtime starts with injected fixture ports, and valid public examples
exercise it through an actual loopback connection.
`service-engineer` needs an accepted Phase 9 Graph-RAG dependency, deployed credential
and startup configuration, plus a real adapter for Neptune graph reads.
The deployed path and Docker remain unverified.
[Planner dependency][planner], [gate decisions](gate-packet.md).

## Report index

- P10-T1 and P10-M1 receipts and reviews. [HTTP foundation](http-foundation.md).
- P10-T2, P10-T4 and P10-M2 receipts and reviews.
  [Jobs and assets](query-jobs-and-assets.md).
- P10-T3, P10-T5, P10-T6 and P10-M3 receipts and reviews. [Final group][group].
- [Run log continuation](run-log-final.md), [versions](versions.md),
  [Phase 11 deferred finding](deferred.md).

[api]: ../../../modules/services/MODULE.md
[examples]: ../../../tests/contracts/resources/http-query-lifecycle-v1.json
[group]: read-routes-and-lifecycle.md
[planner]: ../phase-09/run-log.md#p09-b2
[spec]: ../../spec/assignment.md#phase-10-expose-the-runtime-through-restful-microservices
[wire]:
  ../../../modules/services/src/main/scala/scholarchain/services/http/ApiContracts.scala
[runtime]: ../../../modules/services/MODULE.md#runtime-composition-and-audited-reads
[graph]: ../inbox/20261123T164300Z-service-engineer-P10-T3-repair-validation.md
[archive]:
  ../../../modules/services/src/main/scala/scholarchain/services/read/QueryArchive.scala
[qs]:
  ../../../modules/services/src/main/scala/scholarchain/services/query/QueryWorkers.scala
