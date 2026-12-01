# P15-T4-READY: option 1 readiness assessment (experiment-engineer)

Read-only code reading at `bb7b9b1` (track-1); no AWS call, no manifest written.
Times are CST Monday 2026-11-30, from the P14-T18 option 1 table.
Report: `20261130T060518Z-experiment-engineer-P15-T4-READY.md`.

## 0. Two blockers found (both code, both before option 1 can pass)

B1, the verified Neptune load refuses a 100,000-work publication.
- `S3NeptuneArtifactVerifier.scala:147-148` requires the typed parts under `replay/graph/`
  to sum to at most `MaxTypedRows = 100000L` (`:254`); the read budget is 64 MiB (`:256`).
- `LoadArtifacts.scala:180-189` writes nodes, edges, temporal pairs and every canonical
  work into `replay/graph`, so 102,000 works alone pass the cap.
- `SparkNeptuneLoad.scala:64` uses this verifier on the loader path.
- So the loader stops with "typed graph parts are incomplete or outside the bounded
  export", and nothing is loaded: no Phase 14 query smoke, no D, no E graph modes.
- Owner: storage-engineer (verifier bounds), with a review; not an option 1 "no code
  change" item.

B2, nothing bounds the vector chunks to about 10,000.
- `InitialEvidence.scala:212-224` emits one document per researcher, community, path,
  topic and abstract in the window; there is no document cap or sampling flag
  (`SparkExportMain.scala:146-170`).
- 102,000 DBLP works very likely give well over 10,000 researcher profiles alone
  (estimate, not measured; the count exists only after the Spark run).
- The ingestion sends every `S3_VECTORS` line (`course_window.py:337-360`), with no subset.
- Titan at 60 rpm and the 4 h cap (`MAX_SECONDS`, `course_window.py:55`) allow about
  12,800 to 14,400 chunks; `MAX_VECTORS = 50000` (`:72`).
- Above the signed `maxChunks` the runner refuses before any send (`:500-503`), which is
  safe but leaves the spec line 463 minimum unmet.
- Owner: spark-engineer (a bounded, deterministic document selection) or infra-engineer
  (a signed shard subset in the runner).
  The only no-code lever is a narrower Spark year window in the B'' binding, chosen
  blind, before any per-year count exists.

## 1. What each step needs, and when

Constant and knowable now: account `762197749394`, region, environment `course`,
profile `scholarchain-project`, state machine ARN
`arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline`,
run IDs (chosen now, but each fenced run ID must equal its `course_window_admission`),
instance type `m6g.xlarge` (fallback `m5.xlarge`), generator, derivation, cohort and
benchmark digests (as in the drafts), D levels, E 30 cases, scaling target 4 with
in-flight counting.
Every manifest is committed under `docs/agent-runs/phase-15/approved/<runId>.json` on main,
and the gate holds exactly one `APPROVED-EXPERIMENT-MANIFEST-SHA256`
(`phase12_ops.py:249`), so each run is one human commit on main.

| Step | Field | Known after |
|---|---|---|
| Corpus fetch | 7 gate fields (`corpus_fetch.py:73-76`) | now; commit = C `course_corpus_fetch.revision` and an ancestor of main |
| Corpus fetch | `works`, `bytes`, `sha256`, `s3Key` | fetch `result.json` (`scripts/target/corpus-fetch/<commit>/<run>/`) |
| Hadoop | `dataset.snapshot`, `dataset.inputSha256` | fetch `result.json` (`subset.sha256`), signed in B' |
| Hadoop | `commit` | B' tfvars `bounded_pipeline.revision` |
| Hadoop | `limits.workflowSeconds` 7200, `pollSeconds` 7680 | now (integrated profile, `emr.tf:233`) |
| Hadoop | `planSha256`, `deploymentReceiptSha256` | C' (starts on) deploy receipt and its saved plan |
| Hadoop | `maxCostUsd` | the run gate's `approvedLimitUsd` (must not exceed it) |
| Spark | `dataset.inputSha256` | Hadoop readback `inputInventorySha256`, signed in B'' |
| Spark | `planSha256`, `deploymentReceiptSha256` | C'' deploy receipt |
| Ingestion | `deploymentReceiptSha256` | release READY receipt (07:00 sitting) |
| Ingestion | `publication.prefix`, `loadManifestsSha256` | Spark run readback and a read of `_load-manifests.ndjson` |
| Ingestion | `minChunks` 10000; `maxChunks`, `expectedFirstWrites`, `maxMessages` | Spark readback (sum of `recordCount`, line count) |
| Ingestion | `priorVectors`, `priorDeadLetters` | loader and smoke readback (S3 Vectors count, DLQ depth) |
| Ingestion | `scaling.minCapacity`, `maxCapacity` | release apply output `runtime_worker_scaling` |
| C record | `source.runId`, `source.resultSha256` | ingestion `result.json` with status `DRAINED` |
| D, E | `deploymentReceiptSha256` | release READY receipt; start inside `runtimeStopAt` |
| F | `publication`, `recovery.lineSha256`, `expectedFirstWrites` | Spark readback, and ingestion result for the prior counts |

F finding: vector keys are per publication run (`EmbeddingBatch.scala:378`
`VectorKey.deriveForRun`), so F after the ingestion, on the same publication, writes
`[0, 0]` and shows no recovered write.
The runner supports F before the ingestion (`course_window.py:168-169`): F writes about
625, then the ingestion signs `priorVectors` and `priorDeadLetters = 1`; this costs about
30 minutes (one shard plus the 15-minute worker scale-in).

## 2. Spec minimums and the unattended ingestion

- Works: the fetch takes the first 102,000 works in stream order (`dblp_subset.py:39`);
  the Hadoop J01 gate needs 100,000 accepted, so rejects must stay under 2.0%.
  Unmeasured; a miss fails at the Hadoop publication, before Spark, while attended.
  The fetch runner verifies only `works > 0` (`corpus_fetch.py:189`); B' must check
  `works >= 100000` (Terraform does, `emr.tf:122`).
- Chunks: not met as drafted (B2).
  Spec line 463 says "At least 10,000", so the drafts' exact 10,000 is stricter than needed.
- Enrichment: no step fetches OpenAlex, ORCID or Crossref, so the integrated run is
  DBLP only and `paper-abstract-v1` stays empty; the draft's `enrichment` list is unmet.
- Time: ingestion signed 08:25 needs `runtimeStopAt >= 13:20` (4 h + 5 min + 45 min,
  `course_window.py:283`); the release plan at about 06:40 caps it near 14:40 (8 h).
  D, E and F then fit only if ingestion drains by about 11:45 and the human is back by
  then; at the full 4 h, E and F miss their start cutoffs (13:05 for D, 13:20 for E, F).

What can fail unattended, and what stops it:

| Failure | Effect | Stop |
|---|---|---|
| AWS session expires (P14-B1 happened) or the Mac sleeps | runner fails, `result.json` FAILED; C cannot be recorded | workers drain anyway; ECS scales in on empty queue |
| Titan throttling (embedder: 3 attempts, 100 ms to 1 s) | redeliveries; a shard at 3 receives goes to the DLQ | status `DEAD_LETTERED`; under 10,000 chunks |
| Target tracking stops a busy worker (`execution.md` 198-206) | extra receive, DLQ risk | same as above |
| Deadline 14,400 s | status `DEADLINE` | `runtime_stop_at` scheduled action sets ECS 0-0 (`runtime.tf:84-90`) |
| Nobody returns | NAT, Neptune, ALB keep billing about $0.41/h | teardown needs `RECORDING-DONE-UTC`, so nothing stops them |

## 3. Phase 14 gate requirement

- Spec, `docs/spec/assignment.md:1996`: "Smoke query returns an evidence-backed response
  using bounded fixtures or loaded sample data."
- `plan-c14-2026-11-29.md` and `STATUS.md` contain no "loaded sample data" line; plan
  section 7 expects "8 citations, top count 7", the sample's known answer.
- `query_checks` (`phase12_ops.py:875-900`) asserts only a verified citation, its evidence,
  an idempotent replay and a typed error, so it passes on any verified load.
- A bounded 102,000-work subset is "loaded sample data" in the spec's sense, so the gate is
  met in principle, but only once B1 is fixed; the "8 citations, top count 7" known
  answer then rests on the offline receipt, not the live smoke.
- Unmeasured: the coauthor-breadth query over 100,000 works must answer inside the 25 s
  curl cap (`phase12_ops.py:828`); the draft prerequisite "large-corpus serving capacity or
  a separately scoped deployed query view" is open.
- The Phase 14 "Deployment report is archived" item waits for the shared window's archive.

## 4. Mark risks, option 1 versus option 2

| Risk | Option 1 (shared window) | Option 2 (sample window first) |
|---|---|---|
| Phase 14 live smoke | behind B1 and an unmeasured 100k query; high | 334-row sample, verifier passes; low |
| Phase 15 integrated | B1 and B2 block it | same blockers, plus the F2 safety-check change |
| Concentration | one failed window loses both live smokes | Phase 14 evidence banked first |
| Cost | saves the sample window, about $1.86 worst case | spends it |
| Time | fits only with no refusal and a return by about 11:45 | integrated run not before 09:10 |

Fallback if the shared window fails:
- Before B'' (about 04:35): the S3 sample Hadoop readback still exists, so plan B'' as the
  sample Spark window (option 2 for Phase 14) and park the integrated Spark run.
- After B'': F2 allows no second loader window, so Phase 14 falls back to the offline
  release and its known-answer receipt; Phase 15 keeps whatever raw evidence exists,
  failed runs included.
