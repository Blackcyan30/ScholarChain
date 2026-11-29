# Phase 6 local submission evidence

This addendum links the work order, validation, reviews and replay inputs for Phase 6.
The [phase report](phase-report.md) retains the original local gate findings.
The [assignment][assignment] separately requires a bounded EMR run.

## Preserve the original records

| Record | Evidence it preserves |
| --- | --- |
| [Phase 6 prompt](prompt.md) | Original work orders and exact review criteria |
| [Group 6A run log](run-log-codex-6a.md) | Local producer and consumer checkpoints |
| [Group 6A review](review-01-report.md) | Export and replay review findings |
| [Group 6A v3 reproduction][v3] | Observed J09 input, Spark invocation and digest |
| [Group 6B review](review-02-report.md) | Eight local analytics gate checks |
| [Independent verification][known-report] | Positive and negative fixture results |
| [Deferred finding](deferred.md) | The known launch-failure example limitation |

The prompt and three Group 6A records are working-tree files awaiting filing.
Include them with this index so the prompt and original evidence reach the submission.
The earlier documentation review denial is preserved in [P06-B1][denial].
Its exact command and underlying stderr are unavailable.
This index uses existing evidence to reconcile the filing gap.

## Tested revisions and human scope

- `8161d04f542007815a9dd490f55c396b0398fbba` is the original local Phase 6 review scope.
  Its review reported 1,178 passed, three ignored and zero failures for a worktree
  that also contained the uncommitted Phase 5 candidate.
  See the [original phase report](phase-report.md#local-analytics-evidence).
- `609d520bd4ab7704d8bb25b490152999a549dbcd` is the later bounded-local checkpoint.
  A clean archive of `2bdbd9a` plus the two committed test repairs passed 1,170,
  ignored four and failed zero under the locked full check.
  The first clean run failed eight tests, and the isolated retry left two timeouts.
  The [milestone evidence][checkpoint] records the clean result after both repairs.
- The human ratified the later checkpoint for the bounded-local Phase 4 and 6 scope.
  The merge and formal human gate records remained pending when this index was filed.
  See [Track 1 status](../../../STATUS.md#track-1).

## Replay from tracked samples

The linked procedures contain the observed commands.
These steps show how to select fresh outputs when replaying them from a clean checkout.
This index records an artifact readback and the earlier command results.

1. Open the repository root at the bounded-local checkpoint.
   Follow the [bounded Hadoop driver][hadoop] with a fresh absolute output root.
   Use the DBLP, OpenAlex, Crossref and ORCID inputs already tracked under
   [`datasets/samples`][samples].
   The [Hadoop validation][hadoop-proof] reports 15 stages and 747 J09 rows.
2. Under that output root, select the completed `J09-graph-candidate-export` directory.
   Its `_SUCCESS` and `_run-manifest.json` identify the input for Spark.
   Set the Spark input to this regenerated path.
   Follow the [bounded Spark export][spark] with a separate fresh destination and its
   own event log directory.
   The [analytics validation][analytics] records the 1989-2026 primary and 1989-2009
   comparison windows, plus stage, task and shuffle totals.
3. Take the produced window path from Spark's `EXPORT_PATH` output.
   Pass that path to the [offline loader and physical checks][loaders].
   Obtain the Spark test classpath after the producer run as shown in that record.
   The earlier [Group 6A v3 replay][v3-loaders] verified 29 manifests,
   23 Parquet parts and 1,317 Neptune CSV rows.
   The [Group 6B verification][known-report] records its own output counts separately.
4. For accepted identity and hand-checkable analytics, use the tracked
   [known-graph procedure][known] and its synthetic decisions.
   The ordinary four-source Hadoop export carried zero accepted identity decisions.
   The [independent results][known-report] record both decision-provenance variants
   and the expected two-hop query rejection at a one-hop limit.

The historical paths in the reproduction and test reports refer to observed outputs.
Use the newly emitted run and window paths when following the portable steps above.
Readback found both original completion markers and matched the archived v3
`_load-manifests.ndjson` SHA-256 against the [independent replay][v3-loaders].
Keep generated fixture outputs and event logs outside Git.
The offline checks cover file artifacts and consumer contracts.
They leave the required live EMR execution and AWS publication evidence open.

[assignment]: ../../spec/assignment.md
[v3]: run-log-codex-6a-v3-reproduction.md
[known-report]: ../inbox/20261123T174910Z-test-engineer-P06-T6.md
[denial]: ../inbox/20261123T174135Z-documentation-engineer-P06-B1.md
[checkpoint]: ../inbox/20261123T235758Z-documentation-engineer-C21-milestone.md
[hadoop]: ../../../modules/hadoop/JOBS.md#bounded-local-driver
[samples]: ../../../datasets/samples
[hadoop-proof]: ../inbox/20261123T153235Z-hadoop-engineer-P04-T10-validation.md
[spark]: ../../../modules/spark/EXPORT.md#reproduce-the-bounded-replay-fixture
[analytics]: ../inbox/20261123T174913Z-spark-engineer-P06-T5-validation.md
[loaders]: ../inbox/20261123T170508Z-test-engineer-P06-T3.md
[v3-loaders]: ../inbox/20261123T172210Z-test-engineer-P06-T3-addendum.md
[known]: ../../../tests/end-to-end/spark-known-graph.md
