# P11-F3 reproduction and startup scope

## Publication latch

The original failure was at `QueryRoutesSuite.scala:165` from `await(committed)` at
line 788. The fixture had reached a synchronous HTTP 202 and released `releaseWrite`.
It then stalled before the fake storage port could report the conditional write.

The service has two relevant deadline paths. The worker deadline or synchronous
caller can cancel and interrupt the workflow. Its bounded storage call can then
interrupt the in-flight storage task. The fake Dynamo write ignores this interrupt so
it can complete its CAS after the response. The expiry read waits for `committed` to
give the success CAS the first chance to advance the revision.

`javap -c -p` on pinned MUnit 1.3.6 `munit.Assertions` shows that `assert` evaluates
the by-name condition under a monitor on the suite object through `munitCaptureClues`.
The caller or the expiry reader could hold that monitor while waiting for `committed`.
If the writer tried to enter the same monitor for `await(releaseWrite)`, it could not
reach its CAS or signal `committed`, even once the release latch opened.

The diagnostic fixture gated the writer after it observed that `releaseWrite` was
closed and before it called its existing `await(releaseWrite)`. The test thread
waited for that gate, then received 202 from the actual dispatcher and opened
`releaseWrite`. An override of `committed.await` released the writer's gate once the
test thread entered that await. The gate used `Semaphore.acquireUninterruptibly()`
so a real deadline interrupt could not bypass the selected order. The pre-fix test
then failed at the caller's `await(committed)` while the writer needed the same MUnit
monitor. With the helper fix the same fixture passed and verified HTTP 200 replay and
job result equality, with one workflow invocation. The temporary gate was removed.

## Smallest offline rollout

The source entry point builds the evidence/explain application with `AwsDynamoPort`,
bounded readiness checks and scoped bearer grants. `ServiceConfig` rejects `query`,
`graph` and `worker` at startup with dedicated errors. `ServiceRuntime.application`
is the injected composition used by fixtures. The reviewed route table, status codes,
deadlines, dependencies and authorization are in
[the services module contract](../../../modules/services/MODULE.md).

| Component | Prerequisites and owner |
| --- | --- |
| Query and jobs | Service-engineer binds the reviewed RAG workflow to `AuditedQueryExecution` and maps the request, deadline, result, evidence and audit. RAG and storage owners supply bounded ports for the selected run, views, models and stores. A dispatcher fixture must cover query, jobs and durable evidence with the wired adapter. |
| Graph | RAG owns the scoped, parameterized Neptune read templates. `NeptuneGraphBrowser` covers exact-node reads. Scoped, bounded neighborhood pagination still needs a backend. Service-engineer binds `GraphReader`, the tenant-to-run allowlist, the 32-byte cursor key and typed error mapping. |
| Embedding worker | Storage-engineer supplies the queue message contract and receive, acknowledgement and replay behavior around `EmbeddingBatch`. Service-engineer binds the non-HTTP startup and shutdown lifecycle with bounded clients. Queue, manifest and model settings must be fed into that composition. |

Use component-specific startup fixtures with bounded dependency ports first. The human
owns credential and authorization design decisions. Infra-engineer supplies and
validates the matching deployment configuration and least-privilege IAM offline only.
Build-engineer owns any required packaging change. A packaged process probe remains
subject to its recorded human guard. Live calls require the separate human AWS gate.
