# P10-T3 REST read and runtime validation

## Routes and status

| GET route | Success document | Resource lookup |
| --- | --- | --- |
| `/v1/evidence/{evidenceId}` | One evidence item and provenance | Caller-scoped ID |
| `/v1/queries/{queryId}/evidence` | Bundle, evidence items and provenance | Query owner |
| `/v1/graph/nodes/{nodeId}` | Node ID, class, label and provenance | Graph reader |
| `/v1/graph/nodes/{nodeId}/neighbors` | Typed paths and next cursor | Graph reader |
| `/v1/explain/{queryId}` | Plan, stages, versions, scores and counters | Query owner |

Every successful read returns 200.
Invalid graph filters and cursors return 400 before a graph call.
Missing credentials return 401, and a denied authenticated operation returns 403.
Unknown IDs and cross-owner query and evidence reads return 404.
Invalid dependency data and downstream failures return 502.
Saturated pools and typed unavailable dependencies return 503, and timeouts return 504.
All application errors include the response request and trace IDs.

The graph defaults to both directions, one hop, 50 results and all five allowed types.
The API caps depth at three and the result count at 200.
The service validates returned paths, edge types and orientation against the request.
A 15-minute encrypted cursor binds the caller, node, direction, depth, limit and types.
Replicas need the same injected 32-byte cursor key to resume each other's cursors.
The service rejects graph pages over 768 KiB.
The graph port receives a deadline and must enforce it at the underlying dependency.

## Runtime and persistence

The JDK HTTP transport calls the dispatcher, then the route services and their ports.
`ServiceRuntime.start` hosts query and job, evidence and explain, and graph route groups.
The settings select groups, and each instance provides readiness and optional metrics.
Authentication uses the existing injected `Authorization` callback and route labels.
Evidence and explain additionally check durable query ownership through `QueryService`.

The query service executes the injected audited workflow and validates query identities,
the core evidence bundle, and the attachment of answer citations to the bundle.
The publishing path writes a 320 KiB maximum immutable query snapshot to `EvidenceBundle`.
Owner-scoped aliases reference that snapshot for direct evidence reads.
The first valid publication of a stable ID determines its direct view for that owner.
Per-query bundles preserve the version and score recorded for each query.
Conditional creates replay byte-for-byte writes, with one retry after a timeout.
A successful answer requires every alias write to succeed.
The snapshot and alias rows are independent of the query terminal row.
A completed snapshot can survive a later alias or query-terminal failure.
Reads authorize the durable query owner and validate the snapshot identity.

Graph calls default to 1.5 seconds and use a separate worker and queue limit.
An archive read or write defaults to two seconds, with its own bounded pool.
The query service controls an independent deadline for authorizing query access and
the existing query-execution circuit breaker.
Query execution passes the smaller remaining workflow deadline to the archive writer.
An individual evidence lookup does two archive reads and a query-ownership check.

Explain projects declared plan fields, stage counters, identifiers and claim outcomes.
It drops arbitrary plan and metadata keys and derives public claim outcomes from the
same answer that supplied the evidence references.
The fixture places an internal marker in an unapproved plan key and verifies its omission.

## Local coverage and production dependencies

The focused suite covers persisted replay, restart, owner and tenant isolation,
ambiguous writes, a missing citation, graph bounds, typed errors and cursor binding.
The loopback test reaches a cited answer, persisted evidence and distinct health states
across query-only and evidence-only instances.

The packaged runtime entry point still needs a deployed credential verifier and
accepted Phase 9 workflow inputs under P09-B2.
The committed Neptune `ReadQueries` exposes only a researcher lookup.
A production `GraphReader` needs generic bounded node and neighborhood access with
actual validated graph data.
The production binder must provide these dependencies and the graph cursor key.
No AWS client calls were made.
