# P17-T-DEMO-2 findings, gathered before the block (read-only, for the rerun)

Attachment to `20261130T042902Z-documentation-engineer-P17-T-DEMO-2.md`.
Nothing below was written into `docs/demo-script.md` or the decisions file.

## Item 11: openCypher templates the `/v1/graph` routes run

- Route wiring: `ProductionRuntime.scala` line 225 builds `NeptuneGraphBrowser`, used by
  `ProductionGraph.scala` line 15.
- Node read: `NodeQuery`, `modules/rag/src/main/scala/scholarchain/rag/runtime/`
  `NeptuneGraphBrowser.scala` lines 146 to 150 (called at line 117).
- Neighbors: `Neighborhood.statement`, same file lines 185 to 208 (called at line 91).
- Both are sent with the prefix `USING QUERY:TIMEOUTMILLISECONDS <ms>` (line 133) and
  JSON parameters `nodeId`, `runId`, `afterId`, `edgeTypes`.

## Item 11: Neptune load status

- No archived `LOAD_COMPLETED` exists: `target/deploy-engineer/p14/` has no
  `loader.json` (the Phase 14 S2 apply failed before any load).
- The status is `loadStatus` in the loader's one outcome document
  (`NeptuneLoadCommand.scala` line 153), kept in the launcher receipt `loader.json`
  (`scripts/lib/neptune_loader_launch.py` line 8) and in log group
  `/scholarchain/course/ecs/neptune-loader` (`neptune_loader.tf` line 200).
- The Phase 14 S1 sheet reads it with `logs get-log-events` (P14-T6 sheet line 270).
- The Phase 15 `loader.json` path is not named by any committed file yet.

## Item 16: the live test (observed)

- Test: `GroundedAnswerSuite.scala` line 1181,
  `a forged claim proposed by the Luna model is dropped by verification`.
- Command, observed exit 0 in 6 seconds wall time, warm build:
  `bash scripts/locked-check.sh 'rag/testOnly scholarchain.rag.runtime.GroundedAnswerSuite`
  `-- -v "*forged claim proposed by the Luna model is dropped by verification"'`
  (one argument; split here only for line length).
  Pass line: `[info] Passed: Total 1, Failed 0, Errors 0, Passed 1`; `-v` prints the
  test name with `+`.
- A `-z "<name>"` filter matches nothing under MUnit (observed `Ignored 1`, `Total 0`);
  do not use it.

## Item 16: dropped or unsupported claim counts

- No CloudWatch metric counts them: the only service metrics are `ApiErrors`,
  `VectorWrites`, `VectorQueryDurationMs`, `VectorRejected`, `VectorRetries`
  (`MetricSink.scala` lines 20 to 24) and `QueryDurationMs`, `QueryErrors`
  (`NeptuneQueryMetrics.scala` lines 60 and 61).
- The DynamoDB audit record (`sk` = `audit-v1`, `QueryAudit.scala` line 114) holds
  `claimStatuses`: one status per proposed claim, unsupported and conflicting included
  (`QueryWorkflow.scala` line 605, from `ClaimVerificationAgent.verify`).
  It is a list, not a count.
- Published claims are always `VERIFIED` (`ClaimVerificationAgent.scala` line 116);
  `/v1/explain` lists only published claims (`ReadDocuments.scala` line 290).
  The current B16 line "only VERIFIED or PARTIALLY_SUPPORTED" should read VERIFIED.
