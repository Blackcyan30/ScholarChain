# P15-T4-READY: option 1 readiness assessment (experiment-engineer)

Read-only code reading at `bb7b9b1` (track-1); no AWS call, no manifest written.
Times are CST Monday 2026-11-30, from the P14-T18 option 1 table.
Report: `20261130T060650Z-experiment-engineer-P15-T4-READY.md`.
This file supersedes `20261130T060518Z-experiment-engineer-P15-T4-READY-assessment.md`
(same findings; that copy has table lines over 90 characters and is create-only).

## 0. Two blockers found (both code, both before option 1 can pass)

B1, the verified Neptune load refuses a 100,000-work publication.
- `S3NeptuneArtifactVerifier.scala:147-148` requires the typed parts under
  `replay/graph/` to sum to at most `MaxTypedRows = 100000L` (`:254`).
  Its read budget is 64 MiB (`:256`).
- `LoadArtifacts.scala:180-189` writes nodes, edges, temporal pairs and every canonical
  work into `replay/graph`, so 102,000 works alone pass the cap.
- `SparkNeptuneLoad.scala:64` uses this verifier on the loader path.
- So the loader stops with "typed graph parts are incomplete or outside the bounded
  export" and loads nothing: no Phase 14 query smoke, no D, no E graph modes.
- Owner: storage-engineer (verifier bounds), with a review.
  It is not an option 1 "no code change" item.

B2, nothing bounds the vector chunks to about 10,000.
- `InitialEvidence.scala:212-224` emits one document per researcher, community, path,
  topic and abstract in the window.
  There is no document cap or sampling flag (`SparkExportMain.scala:146-170`).
- 102,000 DBLP works very likely give well over 10,000 researcher profiles alone.
  That is an estimate; the count exists only after the Spark run.
- The ingestion sends every `S3_VECTORS` line (`course_window.py:337-360`), no subset.
- Titan at 60 rpm and the 4 h cap (`MAX_SECONDS`, `course_window.py:55`) allow about
  12,800 to 14,400 chunks; `MAX_VECTORS = 50000` (`:72`).
- Above the signed `maxChunks` the runner refuses before any send (`:500-503`).
  That is safe, but it leaves the spec line 463 minimum unmet.
- Owner: spark-engineer (a bounded, deterministic document selection) or
  infra-engineer (a signed shard subset in the runner).
- The only no-code lever is a narrower Spark year window in the B'' binding.
  It is chosen blind, before any per-year count exists.

## 1. What each step needs, and when

Knowable now:
- Account `762197749394`, region, environment `course`, profile `scholarchain-project`.
- State machine ARN, `scholarchain-course-bounded-pipeline` in us-east-2.
- Run IDs, chosen now; each fenced run ID must equal its `course_window_admission`.
- Instance type `m6g.xlarge`, fallback `m5.xlarge`.
- Generator, derivation, cohort and benchmark digests (as in the drafts), D levels,
  E 30 cases, worker target 4 with in-flight counting.
- Hadoop and Spark `workflowSeconds` 7200 and `pollSeconds` 7680 (`emr.tf:233`).

Each manifest is committed as `docs/agent-runs/phase-15/approved/<runId>.json` on main.
The gate holds exactly one `APPROVED-EXPERIMENT-MANIFEST-SHA256`
(`phase12_ops.py:249`).
So each run is one human commit on main.

Known only after a receipt or readback, by step:
- Corpus fetch: the 7 gate fields are known now (`corpus_fetch.py:73-76`).
  Its commit must equal the C tfvars `course_corpus_fetch.revision` and be an
  ancestor of main; `docs/agent-runs/phase-15/human-gate.md` does not exist yet.
  `works`, `bytes`, `sha256` and `s3Key` come from the fetch `result.json`.
- Integrated Hadoop: `dataset.snapshot` and `dataset.inputSha256` from the fetch
  `result.json`, signed in B'.
  `commit` from the B' `bounded_pipeline.revision`.
  `planSha256` and `deploymentReceiptSha256` from the C' (starts on) deploy receipt.
  `maxCostUsd` at least the run gate's `approvedLimitUsd`.
- Integrated Spark: `dataset.inputSha256` from the Hadoop readback
  `inputInventorySha256`, signed in B''.
  `planSha256` and `deploymentReceiptSha256` from the C'' deploy receipt.
- Ingestion: `deploymentReceiptSha256` from the release READY receipt (07:00).
  `publication.prefix` and `loadManifestsSha256` from the Spark readback and a read of
  `_load-manifests.ndjson`.
  `maxChunks`, `expectedFirstWrites` and `maxMessages` from the same file
  (sum of `recordCount`, line count); `minChunks` is 10000.
  `priorVectors` and `priorDeadLetters` from the loader and smoke readback.
  `scaling.minCapacity` and `maxCapacity` from the release output
  `runtime_worker_scaling`.
- C record: `source.runId` and `source.resultSha256` from the ingestion `result.json`,
  which must say `DRAINED`.
- D and E: `deploymentReceiptSha256` from the release READY receipt.
- F: `publication` and `recovery.lineSha256` from the Spark readback; the prior
  counts from the ingestion result.

F finding: vector keys are per publication run (`EmbeddingBatch.scala:378`,
`VectorKey.deriveForRun`).
So F after the ingestion, on the same publication, writes `[0, 0]`: no recovered write.
The runner supports F before the ingestion (`course_window.py:168-169`).
F then writes about 625, and the ingestion signs `priorVectors` and
`priorDeadLetters = 1`.
That costs about 30 minutes: one shard plus the 15-minute worker scale-in.

## 2. Spec minimums and the unattended ingestion

- Works: the fetch takes the first 102,000 works in stream order
  (`dblp_subset.py:39`).
  The Hadoop J01 gate needs 100,000 accepted, so rejects must stay under 2.0%.
  This is unmeasured; a miss fails at the Hadoop publication, before Spark, attended.
  The fetch runner checks only `works > 0` (`corpus_fetch.py:189`); Terraform checks
  the floor at B' (`emr.tf:122`).
- Chunks: not met as drafted (B2).
  Spec line 463 says "At least 10,000", so the drafts' exact 10,000 is stricter.
- Enrichment: no step fetches OpenAlex, ORCID or Crossref.
  The integrated run is DBLP only, and `paper-abstract-v1` stays empty.
- Time: an ingestion signed at 08:25 needs `runtimeStopAt` at 13:20 or later
  (4 h plus 5 min plus 45 min, `course_window.py:283`).
  A release plan at about 06:40 caps `runtimeStopAt` near 14:40 (8 h).
- D, E and F fit only if the ingestion drains by about 11:45 and the human is back.
  With the full 4 h, E and F miss their start cutoffs (D 13:05, E and F 13:20).

What can fail unattended, and what stops it:
- AWS session expiry (P14-B1 already happened) or a sleeping Mac: the runner fails
  and writes `result.json` FAILED, so C cannot be recorded.
  The workers still drain the queue and scale in on an empty queue.
- Titan throttling (the embedder tries 3 times, 100 ms to 1 s backoff):
  redeliveries, and a shard at 3 receives goes to the DLQ.
  The runner ends `DEAD_LETTERED`, with fewer than 10,000 chunks.
- Target tracking can stop a busy worker (`infra/terraform/execution.md:198-206`):
  one more receive, the same DLQ risk.
- The 14,400 s deadline: status `DEADLINE`.
  The `runtime_stop_at` scheduled action sets ECS to 0-0 (`runtime.tf:84-90`).
- Nobody returns: NAT, Neptune and the ALB keep billing about $0.41 an hour.
  Teardown needs `RECORDING-DONE-UTC`, so nothing stops them.

## 3. Phase 14 gate requirement

- Spec, `docs/spec/assignment.md:1996`: "Smoke query returns an evidence-backed
  response using bounded fixtures or loaded sample data."
- `plan-c14-2026-11-29.md` and `STATUS.md` hold no "loaded sample data" line.
  Plan section 7 expects "8 citations, top count 7", the sample's known answer.
- `query_checks` (`phase12_ops.py:875-900`) asserts only a verified citation, its
  evidence, an idempotent replay and a typed error, so any verified load passes.
- A bounded 102,000-work subset is "loaded sample data" in the spec's sense.
  So the gate is met in principle, but only once B1 is fixed.
  The "8 citations, top count 7" answer then rests on the offline receipt.
- Unmeasured: the coauthor-breadth query over 100,000 works must answer inside the
  25 s curl cap (`phase12_ops.py:828`).
  The draft prerequisite "large-corpus serving capacity or a separately scoped
  deployed query view" is open.
- The Phase 14 "Deployment report is archived" item waits for the shared archive.

## 4. Mark risks, option 1 versus option 2

Option 1, shared window:
- Phase 14 live smoke sits behind B1 and an unmeasured 100k query: high risk.
- One failed window loses both live smokes.
- Saves the sample window, about $1.86 worst case.
- Fits only with no refusal and a human back by about 11:45.

Option 2, sample window first:
- Phase 14 smoke on the 334-row sample, which the verifier accepts: low risk.
- Phase 14 evidence is banked before any integrated work.
- The integrated run cannot start before 09:10 and also needs the F2 change.

Both options: B1 and B2 block the Phase 15 integrated run until fixed.

Fallback if the shared window fails:
- Before B'' (about 04:35): the S3 sample Hadoop readback still exists.
  Plan B'' as the sample Spark window (option 2 for Phase 14) and park the
  integrated Spark run.
- After B'': F2 allows no second loader window.
  Phase 14 falls back to the offline release and its known-answer receipt.
  Phase 15 keeps whatever raw evidence exists, failed runs included.
