# P15-T11 checks and input inventory

## Placeholders in the drafts (each filled only in a scratchpad copy)

Spark `p15-spark-100k-1.json` (mode spark-j09, experimentId integrated):
- `commit`: B'' `bounded_pipeline.revision`, from the C'' apply.
- `dataset.inputSha256`: `inputInventorySha256` in the Hadoop readback of
  p15-hadoop-100k-2 (`phase12_ops.py:1597`; the B'' binding signs it).
- `planSha256`, `deploymentReceiptSha256`: C'' plan and deploy receipt.
- Fixed: runId, snapshot 2026-11-01, m6g.xlarge, 7200/7680 s, maxCostUsd 1.05
  (same as Hadoop; the human gate value must equal it).

Ingestion `p15-ingest-100k-1.json` (mode vector-ingestion, experimentId ingestion):
- `commit`, `deploymentReceiptSha256`: release READY receipt (07:00).
- `publication.prefix`: Spark readback (`pipeline-work/.../spark/run_id=<32 hex>/window=Y-Y`).
- `publication.loadManifestsSha256`: sha256 of `<prefix>/_load-manifests.ndjson`.
- `maxMessages`: count of `S3_VECTORS` lines in that file (cap 512).
- `expectedFirstWrites`: sum of those lines' `recordCount` minus shards F already wrote.
- `priorVectors`, `priorDeadLetters`: F result, or 0 and 0 if F runs later.
- `scaling.minCapacity`, `maxCapacity`: release output `runtime_worker_scaling`.
- Fixed: minChunks 10000, maxChunks 11000, target 4, countsInFlight true, drainSamples 3,
  pollSeconds 30, workflowSeconds 14400, maxCostUsd 1.85 (proposal: 4 h at
  $0.45 an hour = $1.80 plus Titan cents; the human sets the gate value).

## Offline checks (`bash scripts/run-experiment.sh --course --manifest M --validate-only`)

- Spark draft as filed: FAIL, "invalid experiment run, release or approved input identity"
  (expected, placeholders).
- Ingest draft as filed: FAIL, "invalid window account, profile, environment, region, run
  or commit" (expected).
- Scratchpad fake Spark (`/private/tmp/claude-501/-Users-talha-dev-ScholarChain-t1/117679db-2e72-48c0-86a1-8cfc965115d9/scratchpad/fake-spark.json`):
  PASS, SHA-256 086d2453f9ba083ab8d8b4c24138872f001729b93a7f88cc9e8a8112b25cea3b.
- Scratchpad fake ingest (`.../scratchpad/fake-ingest.json`; 16 messages, prior 625 and 1,
  scaling 0 to 2): PASS, SHA-256
  80e75aa1846b94a5bb04430849aed25485a98ffce3db065d7c7ab4b4f0343015.
- `python3 -B experiments/phase15-course/validate_drafts.py`: PASS (7 drafts).
- Not run: `--execute` modes, `course_window.py` prepare checks (need AWS), approval gate.
- Live-only refusals remain: messages must exceed target x maxCapacity (16 > 8 holds if
  Spark keeps about 16 partitions); `ends + 45 min <= runtimeStopAt` needs about 4 h 50 min
  of runtime left at launch.

## Inputs, by step: found, then fixed or open

- Embedding model: `amazon.titan-embed-text-v2:0` (`runtime_variables.tf:181`); found,
  fixed. The answer model is not an ingestion input.
- Titan rate: 60 rpm is an assumption in the cut list; the real quota is unread (no AWS
  call allowed). Open: infra-engineer or human reads Service Quotas before 08:25.
- MAX_SECONDS: ingestion 14400 (`course_window.py:58`), D 2700, E 1800, F 1800; found,
  fixed. At 60 rpm 11,000 chunks need 3.06 h, so 14400 s holds with 0.9 h spare.
- S3 Vectors: bucket `scholarchain-course-762197749394-vectors`; indexes
  researcher-profile-v1, collaboration-community-v1, paper-abstract-v1,
  collaboration-path-v1, topic-institution-summary-v1 (`data.tf:10`); found, fixed.
  The runner caps list-vectors at priorVectors + maxChunks, at most 50,000.
- Queues: `scholarchain-course-embedding` (visibility 180 s, the worker renews it;
  retention 4 d; long poll 20 s) and `-embedding-dlq` (retention 14 d); redrive
  maxReceiveCount 3; found, fixed (`workflow_access.tf:162-178`).
- Worker bounds: default 0 to 2 (`runtime.tf:67`); target 4 with in-flight counting must
  be applied (`course.tfvars.example:109`); open until the C'' plan shows it
  (infra-engineer).
- Spark cap: `--max-vector-documents 11000` is not yet in any binding (infra-engineer,
  per the P15-T6 report); open. Without it maxChunks 11000 refuses the run.
- Hadoop readback path for inputInventorySha256: not read, the run is polling; open.
- B1 (verifier typed-row cap 100,000) from the T4 assessment: owner storage-engineer;
  outside my territory, not rechecked here.
