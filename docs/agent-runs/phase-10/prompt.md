# Phase 10 work order: REST microservices

Run Phase 10 on Codex, `track-2`, after the Phase 9 local work review.
Follow the [November 23 decisions](../human-decisions-2026-11-23.md) and final C2
in [Track 2 status](../../../STATUS.md).
The [assignment](../../spec/assignment.md), lines 1576-1658, sets the scope.
Use the REST contract at 2388-2579 and relevant configuration, observability, and
security requirements at 2629-2740.
Phase 10 covers the 1.0-point microservices rubric category and deliverable D11.

## Work groups

1. P10-T1, service-engineer: HTTP contracts, routing, errors, and operations.
   Implement lines 1619-1634 and the corresponding error/status contract at 2551-2579.
   Prove gates 1654-1657 for request handling, trace IDs, health, and contract data.
   Use strictly bounded HTTP/JSON input, explicit authorization, and thin route
   dispatch to typed service ports.
   Use the JDK HTTP server unless a concrete missing capability needs a build change.
2. P10-T2, service-engineer: query and job execution, state, and idempotency.
   Implement lines 1593-1603 and 1628-1631, with the cases at 1637-1644.
   Support synchronous and bounded asynchronous execution, scoped idempotency and
   auditable status/result transitions, deadlines, and dependency failure handling.
   Keep durable state and runtime execution behind ports; test repeat and conflict.
3. P10-T3, service-engineer: evidence, bounded graph exploration, and explain access.
   Implement lines 1605-1617, 1629 and 1645-1646.
   Return persisted evidence and observable derivation with scoped access and cursors.
   Compose the application with existing RAG and storage interfaces.
   Surface unavailable configured data as a typed result with clear operational state.
4. P10-T4, build-engineer: package the app and versioned RAG assets.
   Prove the reproducible build and package for lines 1580, 1648 and deliverable D11.
   Package canonical files under `prompts/` at the resource paths the RAG loader uses.
   Keep any shared build change minimal, additive, and listed in Track 2 status.
5. P10-T5, test-engineer: black-box contract examples and local query lifecycle.
   Cover test lines 1636-1646 and every gate at 1654-1658 through the public API.
   Use bounded fixtures and a loopback HTTP test to reach a cited answer, stored job,
   and evidence and explain responses.
   Match the published versioned API contract and all typed error and trace details.

Use the documented [Phase 9 public APIs](../../../modules/rag/MODULE.md).
If a Phase 9 dependency is parked, advance independent service work behind its typed
port and keep any stand-in data in tests.
Compose real clients against configured, verified data when those dependencies are
ready; do not edit Track 1's Phase 6 outputs or Phase 7/8 consumer contracts.
Keep service responsibilities independently scalable under documented composition.
Live AWS activity requires separate explicit authorization under C13.

Each source owner reproduces its gate tests before coding and proves the scoped cases.
Serialize full `sbt -Dsbt.task.cpus=1 check` under the C20 lock.
The reviewer maps exact gate lines to PASS or FAIL.
Record route and status tables, consistency and timeout policy, authentication,
dependency wiring, exact test counts, and the combined Phase 9/10 human gate packet.
Proceed to Phase 12 offline Terraform authoring and validation after the packet.
