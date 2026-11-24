# P10-T1 HTTP validation

| Method | Path | Authentication | Handler |
| --- | --- | --- | --- |
| GET | `/healthz` | Public | Liveness |
| GET | `/readyz` | Public | Readiness probe |
| GET | `/metrics` | Required when enabled | Metrics snapshot |
| POST | `/v1/query` | Required | `QueryRoutes.submit` |
| GET | `/v1/jobs/{jobId}` | Required | `QueryRoutes.job` |
| GET | `/v1/jobs/{jobId}/result` | Required | `QueryRoutes.result` |
| GET | `/v1/evidence/{evidenceId}` | Required | `EvidenceRoutes.evidence` |
| GET | `/v1/queries/{queryId}/evidence` | Required | `EvidenceRoutes.queryEvidence` |
| GET | `/v1/graph/nodes/{nodeId}` | Required | `GraphRoutes.node` |
| GET | `/v1/graph/nodes/{nodeId}/neighbors` | Required | `GraphRoutes.neighbors` |
| GET | `/v1/explain/{queryId}` | Required | `ExplainRoutes.explain` |

| Status | Codes |
| --- | --- |
| 200, 202 | JSON result or accepted query |
| 400 | `INVALID_REQUEST` |
| 401 | `UNAUTHORIZED` |
| 403 | `FORBIDDEN` |
| 404 | `NOT_FOUND` |
| 405 | `METHOD_NOT_ALLOWED` |
| 409 | `IDEMPOTENCY_CONFLICT`, `INCOMPATIBLE_STATE` |
| 413 | `PAYLOAD_TOO_LARGE` |
| 415 | `UNSUPPORTED_MEDIA_TYPE` |
| 422 | `UNSUPPORTED_CONSTRAINT`, `UNSUPPORTED_RETRIEVAL_MODE` |
| 429 | `RATE_LIMITED` |
| 500 | `INTERNAL_ERROR` |
| 502 | `DOWNSTREAM_FAILURE` |
| 503 | `NOT_READY`, `UNAVAILABLE` |
| 504 | `TIMEOUT` |

Application errors carry a stable public message, retry flag, and server-generated
request and trace IDs in the JSON and headers.
HEAD responses carry IDs in headers and no body per HTTP semantics.
Requests rejected by the JDK before dispatch and connections closed at transport
deadlines are outside the application envelope.

JDK transport passes requests to the dispatcher and bounded uPickle codec.
The dispatcher depends on the authorization verifier, operational probes and typed
service ports.
T1 has no dependency on Phase 9 runtime drafts.
The verifier receives one Authorization header and the named operation, then supplies
a subject and tenant to the application.
The fixture uses the Test scheme.
The deployment authentication scheme, verifier and encrypted ingress require a human
decision before runtime composition.

Default body budgets are 64 KiB in and 1 MiB out, with 24 JSON nesting levels.
The transport caps 128 connections and defaults to eight workers with a bounded queue.
In a fresh JVM, JDK timers cap request intake at six seconds and the response phase at
30 seconds plus scheduling granularity.
Connection closure under these timers protects worker I/O.
Application deadlines, retry and breaker policy belong to the T2 and T3 ports.

## Loopback results

The pinned JDK `jshell` baseline exercised the empty HTTP server before production code.
All four assertions missed: liveness, readiness, protected job and unknown route.
The empty server returned 404 without a trace header for each.
The temporary `services/Test/runMain scholarchain.services.http.ApiDispatcherSuite`
probe passed nine assertions against `JdkHttpTransport` with fakes.
It verified 200 liveness, 503 readiness, 401 on the protected job, 404 on the unknown
route, 400 on malformed JSON, 413 on an oversized body and 200 on an accepted request.
It checked response IDs for each HTTP result and matching JSON error IDs where present.
A partial unauthorized upload received 401 without completing the request.
A partial authorized upload closed at 1081 ms with a configured one-second request cap.
The retained dispatcher suite uses direct calls, with no network or timing dependency.
