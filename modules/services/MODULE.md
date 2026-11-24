# Module `services`

## Purpose

Serve the versioned REST API and expose liveness, readiness and optional metrics.

## Owner and paths

- Owner is service-engineer.
- sbt project is `services`, with sources under `modules/services/src/main/scala/`.
- Unit tests live under `tests/module-unit/services/`.

## Public API

The Scala interfaces live in `scholarchain.services.http`.
`JdkHttpTransport.start(bind, dispatcher, workerCount)` returns an `AutoCloseable`
transport with its bound `address`.
`ApiDispatcher.dispatch(HttpRequest)` returns an `HttpResponse`.
It delegates to `QueryRoutes`, `EvidenceRoutes`, `GraphRoutes` and `ExplainRoutes`.
`Operations` supplies a readiness callback and an optional metrics snapshot.
[Transport][transport], [dispatcher][dispatch], [contracts][contracts].

| Method and path | Behavior |
| --- | --- |
| `GET /healthz` | Public liveness, 200 with `status: ok`. |
| `GET /readyz` | Public readiness, 200 with `status: ready` or 503 `NOT_READY`. |
| `GET /metrics` | Authorized snapshot when enabled, otherwise 404. |
| `POST /v1/query` | `QueryRoutes.submit` returns 200 or 202. |
| `GET /v1/jobs/{jobId}` | `QueryRoutes.job` reads job state. |
| `GET /v1/jobs/{jobId}/result` | `QueryRoutes.result` reads the job result. |
| `GET /v1/evidence/{evidenceId}` | `EvidenceRoutes.evidence` reads one item. |
| `GET /v1/queries/{queryId}/evidence` | `EvidenceRoutes.queryEvidence` reads a bundle. |
| `GET /v1/graph/nodes/{nodeId}` | `GraphRoutes.node` reads a node. |
| `GET /v1/graph/nodes/{nodeId}/neighbors` | `GraphRoutes.neighbors` takes parameters. |
| `GET /v1/explain/{queryId}` | `ExplainRoutes.explain` reads query derivation. |

[Route mapping and status codes][validation].

All `/v1` routes require authorization before any body read.
The `Authorization` port receives one credential header and the named route operation.
It returns a caller with a `subject` and `tenant` in the `RequestContext`.
`POST /v1/query` accepts an uncompressed UTF-8 JSON object and an optional single
`Idempotency-Key` of up to 128 characters, then forwards both to `QueryRoutes`.
Only the neighbors route accepts query parameters.
[Dispatcher][dispatch], [JSON codec][json].

Responses issued by the dispatcher have server-generated `X-Request-Id` and
`X-Trace-Id` headers.
Application errors use `ApiError` and return the matching `requestId`, `traceId`,
stable `error` code, public `message` and `retryable` flag in JSON.
HEAD responses from the transport carry headers only.
[Contracts][contracts], [dispatcher][dispatch], [transport][transport].

### Query and job API

The service and execution port live in `scholarchain.services.query`.
Create `QueryService(execution, store, settings, clock)` with a `QueryExecution`, a
`DynamoStore`, optional `QuerySettings` and optional UTC `Clock`.
It implements `QueryRoutes` and owns worker resources released by `close()`.
`authorizeQuery(queryId, context)` checks the same tenant and subject as the job routes.
Missing or out-of-scope queries and jobs return the same 404 to the caller.
[Service][query-service], [route types][contracts].

`QueryExecution.execute(input)` returns `Either[ApiError, QueryExecutionResult]`.
`QueryExecutionInput` contains `queryId`, the resolved `QueryRequest`, `RequestContext`
and an absolute `Instant` deadline.
Adapters must honor the remaining deadline and interruption for each dependency call.
`QueryExecutionResult(answer, researchers)` carries a core `AnswerResponse` and an
optional vector of `QueryResearcher(displayName, metrics, claimIds)`.
Use the input `queryId` in the answer and link researchers to supported claim IDs.
Each supported claim has verified or partially supported status and evidence IDs.
[Execution and request types][query-request], [result validation][query-response].

A minimal version 1 POST body contains `{"question":"Who collaborated on this work?"}`.
`schemaVersion` defaults to `1` and `mode` defaults to `synchronous`.
Set `mode` to `asynchronous` for a job response.
The optional `constraints` object accepts `yearFrom`, `yearTo`, `topics`,
`institutions` and `venues`.
The optional `analysis` object accepts `rankingMetric`, `includeTeamSize`,
`includeBridgeMetrics`, `includeCommunities` and `includePaths`.
The optional `retrieval` object accepts `mode`, `graphLimit`, `vectorLimit` and
`maxPathDepth`.
The default retrieval mode is `fused` and the other enabled defaults are
`graph-only` and `vector-only`.
`hybrid` requires explicit enablement in `QueryRequestLimits`.
The default ceilings for graph, vector and path depth are 100, 50 and 6.
The optional `output` object accepts `includeEvidence`, `includeScores` and
`includeUncertainty`, all defaulting to `true`.
Unsupported constraints or retrieval modes return typed 422 responses.
[Request model, defaults and validation][query-request].

| Operation | Response |
| --- | --- |
| Submit synchronously | 200 with the completed answer, or 202 while pending. |
| Submit asynchronously | 202 with `jobId`, `queryId`, `status` and `statusUrl`. |
| Poll a job | 200 with `state`, `stage`, timestamps, `resultUrl` and `error`. |
| Read a pending result | 409 `INCOMPATIBLE_STATE`. |
| Read a succeeded result | 200 with the stored answer. |
| Read a failed result | The stored typed error, such as 504 `TIMEOUT`. |
| Reuse the same key with a changed intent | 409 `IDEMPOTENCY_CONFLICT`. |

[Service behavior][query-service], [response fields][query-response],
[retained lifecycle tests][query-suite].

An accepted async replay keeps the same job URL, including after job completion.
A completed sync replay returns its stored outcome.
`Idempotency-Key` is scoped to the authenticated tenant and subject.
The digest uses normalized intent before applying deployment-specific retrieval limits.
The first conditional write records the admission decision, including queue rejection.
Revision-checked updates guard `QUEUED` and `RUNNING` transitions to `SUCCEEDED` or
`FAILED`, allowing polling and concurrent replay to converge on the stored result.
An ambiguous create acknowledgement is reconciled by a keyed read.
Default sync, async and datastore deadlines are 15 s, 60 s and 2 s, respectively.
Live workers reconcile deadline expiry independently of polling.
After process loss, a keyed read reconciles a stale pending row without rerunning
model work.
[Service][query-service], [session persistence][query-store], [settings][query-settings].

### Runtime composition and audited reads

`ServiceRuntime.start` binds a socket and returns an `AutoCloseable` runtime.
`ServiceRuntime.application` returns an `AutoCloseable` application with its dispatcher.
Both accept `AuditedQueryExecution`, `DynamoStore`, `GraphReader`, `Authorization`,
`Operations`, a 32-byte cursor key and optional `ServiceRuntimeSettings`.
Select `Queries`, `EvidenceAndExplain` and `Graph` independently in `components`.
[Runtime factory and settings][runtime].

`AuditedQueryExecution.execute` takes `QueryExecutionInput` and returns either an
`ApiError` or `AuditedQueryResult(result, evidence, audit)`.
Use the same query ID for the result and evidence bundle.
`QueryAudit` supplies the executed plan, stage observations, retrieval details,
scores, prompt and model versions and metadata filters.
Evidence and explain are visible only after the caller's job succeeds durably.
Explain includes the effective selectors and numeric latency, retry and cache counts.
Unapproved audit keys and private reasoning stay outside the public response.
[Public contracts][read-contracts], [visibility and audit evidence][read-milestone].

`GraphReader` receives either a node ID or `GraphNeighborhood` and a
`GraphReadContext` with caller scope and deadline.
Implementations must enforce scope and deadline at the datastore and preserve stable
pagination. Requests accept `direction=in|out|both`, depth 1-3, limit 1-200 and the
documented edge types. `cursor` is opaque, scoped and valid for 15 minutes.
Default read and graph deadlines are 2 s and 1.5 s.
Public evidence includes compact supporting content and provenance where applicable.
[Graph adapter contract][read-contracts], [REST examples][examples].

## Done

The HTTP foundation bounds input to 64 KiB, output to 1 MiB and JSON depth to 24
by default.
With the JDK server initialized through the transport, intake and response timers
are capped at six and 30 seconds, respectively, plus timer granularity.
The readiness endpoint waits up to 250 ms for a single daemon probe with no queue.
Liveness bypasses that probe.
[Transport][transport], [milestone evidence][milestone].

Durable query jobs, idempotent submission and bounded dependency calls are implemented.
[Query milestone][query-milestone].
The real HTTP loopback suite passes all 10 bounded fixture tests.
`services/assembly` builds a JAR with three exact prompt assets and complete Netty
metadata for all ten pinned modules. [Read and packaging evidence][read-milestone].

## Not done

- P10-B3 holds the packaged main, deployed credential verifier, encrypted ingress
  and production Graph-RAG and Neptune read bindings. [Phase report][phase-report].

## Known issues

The pinned JDK emits a native 400 for some invalid wire framing before dispatch.
The combined gate owns the interpretation of that response under line 1655.
[P10-B1][milestone].
Docker has yet to be validated on the Mac.
The async poll contract follow-up is deferred to Phase 11.
[P10-T5-D1](../../docs/agent-runs/phase-10/deferred.md).

## Dependencies

The sbt project depends on `core`, `rag` and `storage`.
P10-T1 uses the JDK HTTP server and uPickle JSON without importing the Phase 9 drafts.
The runtime classpath includes `logback-classic`.
`services/assembly` packages the service for `docker/services/Dockerfile`.
[Build](../../build.sbt), [Dockerfile](../../docker/services/Dockerfile).

[contracts]: src/main/scala/scholarchain/services/http/ApiContracts.scala
[dispatch]: src/main/scala/scholarchain/services/http/ApiDispatcher.scala
[json]: src/main/scala/scholarchain/services/http/HttpJson.scala
[transport]: src/main/scala/scholarchain/services/http/JdkHttpTransport.scala
[milestone]: ../../docs/agent-runs/phase-10/http-foundation.md
[query-milestone]: ../../docs/agent-runs/phase-10/query-jobs-and-assets.md
[query-service]: src/main/scala/scholarchain/services/query/QueryService.scala
[query-request]: src/main/scala/scholarchain/services/query/QueryRequest.scala
[query-response]: src/main/scala/scholarchain/services/query/QueryResponses.scala
[query-store]: src/main/scala/scholarchain/services/query/QuerySessions.scala
[query-settings]: src/main/scala/scholarchain/services/query/QueryWorkers.scala
[query-suite]:
  ../../tests/module-unit/services/scholarchain/services/query/QueryRoutesSuite.scala
[validation]:
  ../../docs/agent-runs/inbox/20261123T151820Z-service-engineer-P10-T1-validation.md
[runtime]: src/main/scala/scholarchain/services/runtime/ServiceRuntime.scala
[read-contracts]: src/main/scala/scholarchain/services/read/ReadContracts.scala
[read-milestone]: ../../docs/agent-runs/phase-10/read-routes-and-lifecycle.md
[phase-report]: ../../docs/agent-runs/phase-10/phase-report.md#p10-b3
[examples]: ../../tests/contracts/resources/http-query-lifecycle-v1.json
