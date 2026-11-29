# Phase 11 offline test coverage

Source HEAD `3d0b40b18e8410ae42adfbecee969c411bedbec8` plus the P11-T1 test edits.
No production Scala or test sources changed between the 1,405-pass baseline at
`bdbce808c0f15e643a17d17d179e72cdcabe8773` and the Phase 11 source HEAD.
Git shows only scripts, Terraform and run reports in that range.
Existing Scala cases below were in that baseline, except the four new cases
and strengthened async poll.
The focused C23 run passed 25 tests with zero failures and zero ignores.
It ran all 10 HTTP lifecycle, 11 runtime benchmark and 4 vector storage tests.

## 21 required categories

1. **Malformed and truncated DBLP XML.** `Phase4HadoopSuite` tests both failures in
   split input, keeps valid neighbors and reconciles reject counters.
   `DblpXmlParserSuite` adds parser-only boundaries.
2. **Unicode and confusables.** `Phase4HadoopSuite` checks composed and decomposed
   accents, full-width letters, Chinese text and Latin versus Cyrillic name initials.
   `NormalizerAgreementContractSuite` compares Scala and Python against an oracle.
3. **Duplicate and conflicting DOI.** `Phase4HadoopSuite` tests that repeat J04 DOI
   evidence cannot multiply matches.
   `Phase5EntityResolutionSuite` tests a shared DOI with conflicting arXiv IDs.
4. **Common names and reordered author lists.** `ResolutionPolicySuite` tests that a
   reversed byline loses the deterministic bibliography match.
   `RuntimeBenchmarkContractSuite` tests unequal-confidence exact Morgan Lee matches
   and requires abstention before retrieval or synthesis.
5. **Very large blocks.** `Phase4HadoopSuite` exceeds a lowered blocker cap and checks
   all 12 common-name rows in review, no partial candidates and a bounded control pair.
   `LinkJobsSuite` checks oversized-block fallback.
   This establishes cap behavior with small fixtures.
   Default-cap and production-scale skew or spill stress remain unmeasured.
6. **Unresolved or conflicting graph endpoints.** `SparkExportSuite` checks distinct
   rejected mentions and refuses contradictory accepted identity components.
   `GraphStorageContractSuite` rejects dangling endpoints and unsupported coauthorship.
   Neptune loading uses artifact validation and local ports here.
7. **Empty and disconnected graphs.** The Spark known-graph oracle and
   `SparkExportSuite` require a disconnected result with no hop evidence.
   The runtime benchmark empty-cohort case uses an empty metric reader and requires
   abstention.
   A zero-work Spark export is not directly exercised by these cases.
8. **Known-graph metrics.** `SparkExportSuite` and `spark_known_graph.py check` assert
   distinct degree, component representative and size, shortest paths, bridge
   measures and k-core on triangle, tail and isolate fixtures.
   The standalone cross-stage oracle has retained Phase 6 evidence.
9. **Large teams and common-name resolution.** `Phase4HadoopSuite` checks all
   125,250 unique pairs for 501 authors.
   `RuntimeBenchmarkContractSuite` and `PlanningSuite` require exact-name ambiguity
   to survive retrieval orchestration and confidence differences.
10. **Missing metadata.** `SemanticSuite` verifies an omitted abstract and a profile
    rendered with no institution or metric data.
    `Phase4HadoopSuite` checks optional data omissions alongside required-field
    rejects.
    An explicit absent-profile result and absence of topic or institution associations
    across the complete ingestion-to-query path remain unverified.
11. **Duplicate vector keys and stale models.** `VectorStorageContractSuite` checks
    identical deduplication and rejects conflicting values for the same key.
    `EmbeddingRetrievalContractSuite` and `SemanticSuite` exclude incompatible
    model and schema versions, including when the fake ignores a requested filter.
12. **Instruction-like titles, abstracts and longer text chunks.**
    Three new `RuntimeBenchmarkContractSuite` cases check data/prompt separation,
    correct citation type and failure of a forged count using each source citation.
    The title comes from a path publication.
    The permitted abstract and later chunk pass through real templates, chunking,
    vector validation, text readback, synthesis input and claim verification.
    The later chunk is synthetic and uses the paper-abstract document path.
    Licensed full-text acquisition and live model behavior remain unverified.
13. **Malformed LLM JSON and invented identifiers.** `Phase5EntityResolutionSuite`
    rejects duplicate JSON keys, fabricated IDs and fabricated citations.
    `GroundedAnswerSuite` caps attempts for malformed structured replies.
    Model replies use fakes.
14. **Unsupported answer claims.** `GroundedAnswerSuite` checks a plausible citation
    applied to a wrong subject, value or window.
    The fused runtime benchmark checks metric alteration and a non-existent edge
    supported only by a descriptive excerpt.
15. **Neptune timeout.** `NeptuneGraphBrowserSuite` checks expired deadlines, SDK
    timeout mapping and an over-budget response.
    `HttpQueryLifecycleContractSuite` checks a durable workflow timeout separately.
    No live Neptune latency or HTTP-to-Neptune probe ran.
16. **DynamoDB conditional write conflict.** `StorageReplayContractSuite` checks an
    identical replay, stale revision and changed intent, then rereads the winner.
    `DynamoStoreSuite` checks conditional and consistent read request construction.
    `DynamoSubmissionLedgerSuite` races two local claimants.
17. **S3 Vectors throttling.** The new `VectorStorageContractSuite` case drives a typed
    SDK 429 through the real adapter with a local client.
    It checks equal retry payloads, success after one throttle and unknown outcome
    after bounded exhaustion.
    `EmbeddingRetrievalContractSuite` also checks quarantine on a lost receipt.
18. **Workflow replay and idempotency.** `HttpQueryLifecycleContractSuite` restarts
    the loopback server with the same durable fake, then verifies the stable job URL,
    output and one workflow invocation.
    `QueryRoutesSuite` tests concurrent admission and an ambiguous create.
    `BoundedDblpGraphPipelineSuite` checks checked-output reuse and input pinning.
19. **API authentication, authorization, malformed input and timeouts.**
    `HttpQueryLifecycleContractSuite` asserts 401 before body parsing, 403, scope
    isolation, typed 400, 422, 502 and 504, and health versus readiness.
    The P10-T5-D1 case now requires a nonblank running stage and the field at
    completion and after server restart.
    The authorization and dependency ports use local fakes.
20. **Logging redaction.** `PackagedStartupSuite` checks SDK request and transport
    logging are disabled by default.
    The loopback HTTP contract excludes synthetic credential canaries from error
    responses.
    Neither test samples real production request logs, SDK logs or CloudWatch.
21. **Configuration omissions.** `ConfigContractSuite` checks all keys absent,
    unknown keys and unsupported versions.
    `PackagedStartupSuite` checks the app's injected configuration requirements.

## Required inventory

| Assignment item | Example asserting behavior |
| --- | --- |
| Parser | `DblpXmlParserSuite`, malformed records and valid recovery |
| Stable IDs | `StableIdContractSuite`, frozen hashes and canonical pair order |
| Serialization | `WireContractSuite`, golden round trips and malformed envelopes |
| Hadoop mapper and reducer | `Phase4HadoopSuite`, map/reduce teams and J04 joins |
| Features and thresholds | `ResolutionPolicySuite`, feature missingness and bands |
| Small known Spark graphs | `SparkExportSuite`, triangle, tail, isolates and diamond |
| Storage | `StorageReplayContractSuite`, immutable S3 and conditional DynamoDB |
| Vector metadata | `VectorStorageContractSuite`, compact pointers and key collisions |
| Structured RAG output | `GroundedAnswerSuite`, malformed output and attempt bound |
| Retrieved instructions | `RuntimeBenchmarkContractSuite`, title, abstract, chunk |
| Claim verification | `GroundedAnswerSuite`, wrong value, subject or scope |
| API | `HttpQueryLifecycleContractSuite`, sync, async, reads and isolation |
| Idempotency | `HttpQueryLifecycleContractSuite`, replay after server restart |
| Failure and retry | `VectorStorageContractSuite`, typed SDK 429 and exhaustion |
| Configuration | `ConfigContractSuite`, complete omission and bad versions |
| Bounded E2E | `BoundedDblpGraphPipelineSuite`, XML to J09 and checked replay |

## Execution surfaces and release gaps

- `python3 -B tests/module-unit/datasets/test_linkage_keys.py` passed 10/10.
- `bash tests/build/check-scenario-selection.sh` passed 1/1.
- The shell block for P06-D1 passed all four stub-launch scenarios.
  Only the expected rejection without a completion marker exited zero.
- The Python normalizer oracle runs inside `NormalizerAgreementContractSuite`.
  `make_wire_fixtures.py` generates frozen test data and is not a test invocation.
- The Phase 6 physical Parquet and known-graph oracles need a completed local J09,
  Spark outputs, linked decisions and the pinned Java/Spark classpath.
  The retained Phase 6 record verified two known-graph variants and a separate
  four-source replay. [P06-T6 report][spark-report]
- `tests/build/check-contract.sh` needs a supported Linux host with GNU tools.
  It runs isolated historical raw-sbt scenarios, separate from the C23 macOS queue.
  The supported scenario-selector-only case above was exercised.
- The 83 Phase 12 script mocks with pinned Terraform were recorded on the detached
  Step 9 review surface. They are separate from the Scala totals. [Ops report][ops]
- The Scala AWS suite needs the explicit Phase 15 JVM and named profile opt-in, the
  approved disposable Ohio resources and authorized network reachability.
  The Python storage integration also needs those live prerequisites.
  No credentials or live calls were used.
- The retained real services assembly declares the JVM entry point, but the query
  and graph roles each exited 1 for missing production bindings and the worker
  exited 1 because the image lacked its role binding.
  The HTTP lifecycle suite verifies the local composition with fakes.

[spark-report]: 20261123T174910Z-test-engineer-P06-T6.md
[ops]: 20261124T130258Z-infra-engineer-C24-STEP9-R3.md
