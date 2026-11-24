# P10-M3 evidence, graph, explain and bounded HTTP lifecycle

## Run and repair record

- P10-T3 initially reproduced three expected baseline 404s and then passed 7/7.
  The first review found incomplete publication visibility, a valid graph source URI
  rejection, an explain projection gap and a missing graph circuit breaker.
  [Initial validation][initial], [initial review](#p10-t3-initial-review).
- The first repair made reads depend on the durable terminal success state.
  A per-caller evidence directory promotes a successful candidate even when another
  query sharing the citation is pending or failed.
  It also admitted safe graph URIs, added the graph circuit and emitted numeric
  latency, retry and cache counters.
  Scoped evidence was 47/47 and the intermediate combined check passed 1,237 tests.
  [Repair report][t3], [validation][repair], [first re-review](#p10-t3-first-re-review).
- The first re-review reproduced loss of the effective natural EPFL selector.
  A fresh named `service-engineer` used the reproduction first under final C2.
  RED was 12/15 with three reproduced failures.
  GREEN was 15/15 after strict bounded projection of effective selector arrays.
  [Second repair][selectors], [final re-review](#p10-t3-final-re-review).
- P10-T5 corrected its fixture after the fairness ruling on a non-contract URI and
  field aliases. The numeric-counter assertion stayed fixed after a FAIR decision.
  The final contract run passed 10/10 including exact citations, cross-caller isolation
  and durable replay through a new server instance.
  [Test report][t5], [fairness](#p10-t5-fairness), [final review](#p10-t5-final-review).
- P10-T6 reproduced conflicting `META-INF/io.netty.versions.properties` resources.
  The exact-path concat keeps the 60 original properties across ten Netty modules.
  [Build report][t6], [packaging review](#p10-t6-review).

## Final C20 and artifact readback

The C20 lock serialized the combined check and assembly and was released afterward.
The combined test run included tracked Phase 10 and uncommitted Phase 9 drafts.
[Build receipt][t6].

| Check | Observed result, November 23 CST |
| --- | --- |
| `sbt -Dsbt.task.cpus=1 check` | At 11:03:42, 10 project runs passed. |
| Totals | 1,240 passed, six ignored, zero failures and zero errors. |
| Service suites | 50 passed: 15 read, 24 query and 11 HTTP. |
| REST loopback contract | 10 passed, zero failures, errors or skips. |
| `sbt -Dsbt.task.cpus=1 services/assembly` | At 11:03:50, exit 0. |
| Pinned JShell probe | Three exact prompt resources and ten Netty modules, exit 0. |
| ZIP properties comparison | Preserved all 60 properties in one resource entry. |

The local check and assembly logs are under `/tmp/scholarchain-p10-t6.MzGyad/`.
The JAR is `target/services/services-0.1.0-SNAPSHOT.jar`, 36,985,674 bytes.
Run the classpath receipt against that JAR from the repository root.

```sh
source toolchain/env.sh
jshell -q -R-Dscholarchain.test.jar=target/services/services-0.1.0-SNAPSHOT.jar \
  -R-Dscholarchain.test.servicesAssembly=true project/check-packaged-prompts.jsh
```

The independently checked SHA-256 is below.

```text
4868da097e3ebaac5253d5c7014d3337ce923b90adb52198116e21beb9d663ee
```

The manifest has no `Main-Class`. [Production dependency](phase-report.md#p10-b3).

## P10-T3 initial review

```text
HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: BLOCKED-ON
OWNER: code-reviewer
WORK ORDER: P10-T3
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: `git status`, `git diff`, `rg`, `sed`, `nl`
TEST RESULTS: Owner reported three expected baseline 404s, followed by 7/7 passing and scoped format passing. C12 applies to the known P10-T3 failures and active P10-T5 fixture inquiry.

VALIDATION RESULTS: REQUEST_CHANGES. All four findings are C3 fix-now, owned by service-engineer.

- **MAJOR** [QueryArchive.scala:53](/Users/talha/dev/ScholarChain-t2/modules/services/src/main/scala/scholarchain/services/read/QueryArchive.scala:53), [QueryArchive.scala:143](/Users/talha/dev/ScholarChain-t2/modules/services/src/main/scala/scholarchain/services/read/QueryArchive.scala:143). Commit E1’s alias, then fail E2’s write. Query A returns 502, while its evidence bundle and explanation return 200. A subsequent successful query citing E1 still resolves directly to failed A’s evidence.
- **MAJOR** [ReadDocuments.scala:64](/Users/talha/dev/ScholarChain-t2/modules/services/src/main/scala/scholarchain/services/read/ReadDocuments.scala:64). T5’s core-valid `graph://fixture/conf/fixture/ValdesM21` is rejected. POST returns 502 before publishing a cited answer. The specification leaves the URI scheme open.
- **MAJOR** [ReadDocuments.scala:173](/Users/talha/dev/ScholarChain-t2/modules/services/src/main/scala/scholarchain/services/read/ReadDocuments.scala:173), [ReadDocuments.scala:189](/Users/talha/dev/ScholarChain-t2/modules/services/src/main/scala/scholarchain/services/read/ReadDocuments.scala:189). T5’s executed `limit=4` and `window=2021..2023` disappear from the 200 explanation.
- **MAJOR** [GraphReadService.scala:67](/Users/talha/dev/ScholarChain-t2/modules/services/src/main/scala/scholarchain/services/read/GraphReadService.scala:67). Repeated immediate graph failures keep calling the dependency and returning 502. The read path lacks a circuit breaker.

PASS locally: 1606, 1610–1613, 1615, 1617, 1629, 1631–1634, 1641, 1654–1656, 1658 with the owner fixture. Public neighborhood bounds pass. FAIL: 1607, 1616, 1630, 1646, 1657 and the corresponding public evidence and explain behavior with T5. Tampered, foreign and filter-mismatched cursors are rejected.

ASSUMPTIONS: The graph port supplies stable ordering.
RISKS: Live binding, dependency-side deadlines and cross-page ordering remain unverified.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: service-engineer
BLOCKED-ON EVIDENCE: “Source files changed but the tests have not passed since the newest change (.claude/.last-test-run is missing or older).” C12 routes the known failures to P10-T3. The reviewer is read-only.
NEXT GATE: P10-T3 repair, full check and fresh review.
```

## P10-T3 first re-review

```text
HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P10-T3 re-review
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: `git diff --check` passed. Read-only source and test XML inspection.
TEST RESULTS: Current XML shows 47/47 service tests and 10/10 lifecycle tests passed. No reviewer rerun under C12.

VALIDATION RESULTS: **REQUEST_CHANGES**.

- **MAJOR, C3, service-engineer.** Submit `Show the strongest bridges at EPFL` with empty structured constraints. The planner records `institutions=["EPFL"]`. The explain response drops that parameter and reports `metadataFilters.institutions=[]`, misrepresenting the executed selection. Reproduce with the audited execution fixture and project bounded, validated executed selectors. [ReadDocuments.scala](/Users/talha/dev/ScholarChain-t2/modules/services/src/main/scala/scholarchain/services/read/ReadDocuments.scala:173) · [QueryPlanner.scala](/Users/talha/dev/ScholarChain-t2/modules/rag/src/main/scala/scholarchain/rag/runtime/QueryPlanner.scala:696)
- **CLOSED** for partial publication, candidate masking, graph provenance URIs, executed numeric bounds, the graph circuit breaker, and numeric counters. Concurrent publication, lost acknowledgements, and malformed or foreign cursors passed.
- **PASS locally** for 1606–1607, 1610–1612, 1615, 1617, 1629–1634, 1641, 1646, 1654–1658, 2537–2539, and 2541–2549. **FAIL** for 1616, 2536, and 2540 on effective natural-language filters. C3-deferred findings are none.

ASSUMPTIONS: The graph adapter enforces caller scope and deadlines at the datastore.
RISKS: Deployed adapters and JDK-native framing remain outside review.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Service-engineer repair and fresh scoped re-review.
```

## P10-T3 final re-review

```text
HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P10-T3 effective selector re-review
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: `git diff --check` passed. Read-only source, spec and saved test-log inspection.
TEST RESULTS: Saved `services/testOnly *ReadRoutesSuite` RED 12/15 with three expected failures, then GREEN 15/15 with zero failures, errors or skips (11:02:37 CST). No reviewer rerun.
VALIDATION RESULTS: APPROVE, no findings. CLOSED: the EPFL natural-language reproduction preserves the executed selector in `plan.parameters` and in typed metadata. Explicitly empty arrays override request defaults, missing selectors preserve the prior metadata fallback, and malformed, null, nested or oversized lists fail with a correlated 502 before publication. The visitor bounds encoded size, item count and decoded label length and excludes malformed Unicode and controls. The allowlists still drop internal instruction and reasoning keys. PASS 1616–1617 and 2536, 2540, 2549. Scoped PASS 1654–1658 through projection-only routing, correlated errors, unchanged liveness and existing contract/lifecycle coverage.
ASSUMPTIONS: none
RISKS: Native HTTP framing and production adapter deployment remain separate. The final combined check is in progress.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Combined C20 result and scoped checkpoint.
```

## P10-T5 fairness

```text
HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P10-T5 fixture fairness. C12 applies to the known P10-T3/P10-T5 failures.
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none this turn
TEST RESULTS: Earlier read-only hash check passed for both frozen evidence IDs.
VALIDATION RESULTS: **FAIR** to require successful sync and async lifecycles under
assignment lines 1637–1638, 1641–1646, and 1658. **NOT FAIR** as written:

- MAJOR, test-engineer. `HttpQueryLifecycleFixture.scala:70` uses
  `graph://fixture/...`. Core accepts it. The HTTP requirements do not require it.
  `ReadDocuments.scala:64–85` rejects the scheme, and `QueryArchive.scala:41–46`
  returns 502 before auditing or writing evidence. Stable IDs, paths, DBLP provenance,
  claim citations, and audit identity and year bounds are consistent.
- MAJOR, test-engineer. `HttpQueryLifecycleContractSuite.scala:182,195` expects
  `limit` and `window` to survive explain projection. P10-T3 validation lines 56–59
  document that arbitrary audit keys are dropped.

ASSUMPTIONS: The 6-pass, 4-fail result came from the work order.
RISKS: No post-repair run.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Test-engineer should use `urn:scholarchain:graph:...`, regenerate both
frozen evidence IDs and their citations, and assert `graphLimit`, `windowStartYear`,
and `windowEndYear`. Rerun all ten cases with lifecycle, provenance, replay, and
tenant isolation assertions intact.
```

```text
P10-T5 counter fairness: FAIR. Assignment 1616 and 2546–2547 require JSON latency/retry/cache counts, and 1657 requires examples to match. Exact fixture expects 10/1/1 as numbers, with no precision conflict. At ReadDocuments.scala:237–240 all aggregate values pass Longs into ujson and appear as strings. At :205–209 the same conversion also makes stage latency a string while stage retries and cache hits are numeric Ints (AuditStage types at ReadContracts.scala:36). Service-engineer repair: use explicit numeric ujson output for aggregate fields and per-stage latency; keep Long aggregation for cumulative retry/cache counts. Existing bounds (64 stages, 900000 ms per stage and nonnegative Int retry/cache counts) keep all sums within exact JSON double integer precision. Preserve all 10 T5 assertions. No rerun under C12.
```

## P10-T5 final review

```text
HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P10-T5
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: `git status`, `git diff`, `rg`, `nl`, `sed`, `stat`
TEST RESULTS: Retained `contractTests/testOnly *HttpQueryLifecycleContractSuite` receipt shows 10 passed, 0 failed, 0 errors, 0 skipped. No rerun.
VALIDATION RESULTS: APPROVE. PASS 1637–1646 and 1657–1658. Real loopback covers both query modes, correlated typed errors, health versus readiness, and durable replay on a new server with one execution. Swapping claim citations would fail the frozen ID and provenance assertions. Cross-subject and cross-tenant evidence, explain, and job access is tested. Canonical plan controls and numeric counters are asserted.
ASSUMPTIONS: none
RISKS: C3 deferred coverage improvement, MINOR, test-engineer. At `HttpQueryLifecycleContractSuite.scala:239`, a missing job `stage` would pass this test. P10-T2 scoped acceptance covers assignment line 1603. Live AWS and raw HTTP framing were outside scope.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Combined C20 check and scoped checkpoint.
```

## P10-T6 review

```text
P10-T6 scoped review APPROVE, no findings. Independently read the pinned ten Netty JARs: six module-prefixed properties per JAR, 60 unique keys, each resource newline-terminated. Pinned `javap` confirms Version.identify(ClassLoader) merges Properties across resources and requires all six keys for each reported module. Exact-path concat preserves aggregate metadata and leaves default/manifest/signature rules untouched. The isolated-loader probe requires all ten modules and exact prompt bytes, with its new mode off by default. Phase2 packaging controls 1022,1025–26,1039,1047–49 PASS on diff. Latest 1648 check and actual assembly/probe are pending owner evidence, 1649 and 1657–58 are separate scopes. `java -jar` entrypoint remains outside P10-T6; no services main found.
```

[initial]: ../inbox/20261123T164300Z-service-engineer-P10-T3-validation.md
[repair]: ../inbox/20261123T164300Z-service-engineer-P10-T3-repair-validation.md
[t3]: ../inbox/20261123T165750Z-service-engineer-P10-T3.md
[selectors]: ../inbox/20261123T170438Z-service-engineer-P10-T3-effective-plan.md
[t5]: ../inbox/20261123T165819Z-test-engineer-P10-T5.md
[t6]: ../inbox/20261123T170425Z-build-engineer-P10-T6.md
