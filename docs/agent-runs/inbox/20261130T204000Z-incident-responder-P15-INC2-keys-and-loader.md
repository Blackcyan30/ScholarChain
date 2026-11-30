# P15-INC2 detail (companion of 20261130T204000Z-incident-responder-P15-INC2.md)

Read-only, about 19:05Z to 19:12Z AWS time; source at 950e631 in ScholarChain-t1.

## 1. S3 keys the query load reads, in order, against the grant

Prefix P = `pipeline-work/p15-spark-100k-2/spark/run_id=c328ffc9a8715ef1457d82ae4bd7c4fb/window=1989-2026/`.
Every read is a single `GetObject` on `P + path` (`BoundedGraphExport.scala:158-176`).
The code never lists, so it never uses `s3:ListBucket`.
The grant is `runtime_access.tf:31-45`, attached as `ReadApprovedGraphPublication` in `data_access.tf:79-84`.

| # | Code (file:line) | Key | Grant (runtime_access.tf) | Live |
|---|---|---|---|---|
| 1 | BoundedGraphExport.scala:51 | `_SUCCESS` | :32 | yes, 72 B |
| 2 | BoundedGraphExport.scala:57 | `_publication-index.ndjson` | :33 | yes, 34.4 MB |
| 3 | BoundedGraphExport.scala:81 | `_load-manifests.ndjson` | :35 | yes |
| 4 | BoundedGraphExport.scala:111 (verifySnapshot) | `_run-manifest.json` | :34 | yes |
| 5 | BoundedGraphReaders.scala:72, Export:144 | `replay/runtime-metrics/part-00000`..`00015` | :36 | yes, 16 |
| 6 | BoundedGraphReaders.scala:85 | `replay/runtime-researchers/part-*` | :37 | none live, none indexed, so no read |
| 7 | BoundedGraphReaders.scala:106 | `replay/dynamodb/part-00000`..`00015` | :38 | yes, 16 |
| 8 | BoundedGraphReaders.scala:112 | `replay/graph/part-00000`..`00015` | :39 | yes, 16 |

- Shards are read only when both the index and the manifests list them
  (`BoundedGraphExport.scala:129-133`).
  The manifest paths are exactly `replay/<dir>/part-NNNNN` (local `_load-manifests.ndjson`).
- Result: none of the keys is denied. Every key the load reads matches a granted name or a
  `part-*` pattern.
  The bucket uses AES256 (D-READ2), so KMS is not involved.
- Texts (`texts/*`) are read only at query time, not at startup.
- The GetObject-only hypothesis is refuted. A denial cannot explain the 3 s failure.

### What the 3 s points to instead

- All four query streams last 2.98 to 3.18 s, first event to last event.
  The 3 s is consistent across the four, so it is likely a timer, not data-dependent work.
- The query S3 client is built with `sdkSettings(3000)` (`ProductionRuntime.scala:106-108`,
  `:418-424`): `apiCallTimeout` 3000 ms, attempt 2900 ms, one attempt.
  `BoundedGraphExport.read` overrides both per request with min(remaining, 5 s)
  (`BoundedGraphExport.scala:161-167`).
- Likely but unproven: a GetObject, most likely the 34.4 MB `_publication-index.ndjson`
  (read 2), exceeds a timeout. The SDK exception then maps to `Unavailable`
  (`BoundedGraphReaders.scala:60-61`), which surfaces as `InvalidPublication`.
  The reason is discarded at `ProductionRuntime.scala:130-131`, so the logs cannot confirm it.
- Smallest confirmation (service-engineer, code plus feature test): log the `QueryIssue`
  reason at `ProductionRuntime.scala:130-131`.
  Smallest likely fix in the same change: build the query's S3 client for the startup load
  without the 3 s client timeouts, or with a timeout sized for a 34 MB to 121 MB object.
  Neither change touches data.

## 2. Loader task 0d1e6718: exit 4, `held-unknown`

- `NeptuneLoadCommand.scala:159`: `Held(SubmitOutcome.Unknown)` is exit 4 `held-unknown`.
  It is not a refusal, not `rejected`, and not the wait timeout. A wait timeout is `timed-out`,
  exit 1 (`:59-61`), and still running is `pending`, exit 3 (`:161`).
- `SubmitOutcome.Unknown` comes from `Neptune.scala:251-282` in one of two ways:
  - a. The DynamoDB submission ledger row was already `Unknown` from an earlier attempt
    (`:253`). The loader family has only one stopped task, 0d1e6718, so this is unlikely.
  - b. More likely: this attempt reserved the claim, then `StartLoaderJob` returned an
    invalid load ID or threw (`:270-282`), and the ledger row was set to `Unknown`.
    The Neptune client allows 4 s per call and 3 s per attempt, with one attempt
    (`NeptuneLoadCommand.scala:77-82`).
    A POST that timed out after it was sent may still have started a bulk load.
- Is the load running? CloudWatch `AWS/Neptune` `CPUUtilization` Maximum for
  `scholarchain-course-graph` rose after the task stopped at 12:55:31 -06:00:
  27% (12:50), 52% (12:55), 47% (13:00), 65% (13:05).
  Graph is crash-looping, and query does not touch Neptune at startup, so neither explains
  the load.
  This suggests a bulk load was accepted and is still running, but it is not proof.
  `VolumeBytesUsed` has not grown yet (136.7 MB at 13:00).
- Read-only ways to know:
  1. Neptune loader status, `GET /loader?details=true` (CLI
     `aws neptunedata list-loader-jobs` and `get-loader-job-status --load-id <id>`).
     It must reach the in-VPC endpoint, for example as a one-off task in the VPC.
     That is the authoritative answer.
  2. The ledger row in ArtifactRegistry, sort key `neptune-load-submission-v1`
     (`NeptuneLoadCommand.scala:246-250`): its state is `Unknown` with no load ID.
     My role's `dynamodb:Scan` was denied.
  3. Keep watching Neptune `CPUUtilization` and `VolumeBytesUsed`; a return to the baseline
     with volume growth means the load finished.
- A rerun of the loader will not submit again: a reserved `Unknown` claim returns
  `held-unknown` again (`Neptune.scala:253`).
  Clearing or repairing that ledger row is a data repair and a human decision (law 3).
  It must wait until (1) shows whether a load exists, or a duplicate load could follow.
