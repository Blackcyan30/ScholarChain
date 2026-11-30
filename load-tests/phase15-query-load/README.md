# Phase 15 query load generator (D) and retrieval-mode driver (E)

`loadgen.py` sends the bounded requests of experiments D and E and writes raw rows.
It is one self-contained file, because the approved runner executes a scratch copy of
the committed bytes.
`derive.py` computes the D and E tables from those raw rows only.
Both use the Python standard library; the tests need no network beyond loopback and no AWS.

```sh
python3 -B -m unittest discover -s load-tests/phase15-query-load/tests
```

## What it sends

- D: fused synchronous `POST /v1/query` at the manifest's levels, Plan A 1, 10, 50 and 100
  clients with 40, 60, 100 and 100 POSTs (300 in all).
  Each level is a closed loop: all clients start together at a barrier and each takes the
  next request until the level's POST cap or its wall-clock cap.
  Questions come from the pinned cohort `d-query-cohort.json`, in the same order at every
  level.
- E: each of the 30 pinned benchmark cases once in `graph-only`, `vector-only` and
  `fused` (90 POSTs), one at a time, with the mode order rotated per case.
  It then reads up to 10 cited evidence IDs per answer, 900 reads at most.
- Every intent has its own `Idempotency-Key`; nothing is retried.

## Bounds

- Hard caps compiled into `loadgen.py` that no manifest or plan can raise: D 300 POSTs,
  100 clients, 600 s per level; E 90 POSTs, 900 evidence reads, 1,800 s; 20 s per request.
- The whole request (connect, TLS, headers and body) is cut at its timeout by a watchdog.
  A reply that ends later is recorded as a `timeout` with `DeadlineExceeded`.
- When a wall-clock cap is reached no new request starts.
  The bound for D is the sum of the level caps and pauses, plus one request timeout and
  5 s of watchdog grace per level; the generator refuses a manifest that does not fit
  in `elapsed_seconds`.
  E stops starting requests one request timeout plus 5 s before its limit.
- The approved live path is runner mode, through `scripts/run-experiment.sh`.
  A live run also needs an `https` origin on the applied ALB host
  `*.us-east-2.elb.amazonaws.com` and a CA bundle path.
  The ALB certificate is self-signed, so a live run without a readable, loadable CA bundle
  path is refused before any request.
  In runner mode, the single live mechanism, the path comes only from `CURL_CA_BUNDLE`.
  Manifest mode applies the same rules to `--cacert` and needs an `APPROVED` manifest
  whose `execution.run_id` equals `--run-id`.
- SIGTERM (the runner's deadline) stops new requests.
  In-flight requests end within their timeout, the files are sealed with
  `terminal_outcome: stopped`, `summary.json` says `INCOMPLETE`, and the exit is 3.
  Runner-mode D plans its levels to end 10 s before `deadlineUtc`, so a run that uses its
  whole budget seals before any SIGTERM.
- A `DRAFT` manifest runs only with `--rehearsal` against a loopback origin, which uses the
  system trust store.
  Rehearsal raw data is refused under `experiments/`; write it to a scratch folder.
- The manifest pins `loadgen.py` and `derive.py` by SHA-256.
  The generator refuses a stale pin and records the derivation digest in
  `generator.json`; in runner mode it comes from `workload.derivationSha256`, which a plan
  must carry.
  `derive.py` refuses to derive when its own digest differs, and refuses a live run that
  recorded no derivation digest; only a rehearsal may be unpinned.

## Raw data

Files are created exclusively (an existing file stops the run before any request), sealed
read-only under a lock after every client thread has joined, and hashed in
`generator.json`.

| File | One row per |
| --- | --- |
| `requests.jsonl` (D and E) | POST, sent or (E only) `not_started`: UTC start and end, monotonic offsets, latency, HTTP status, outcome, typed error, `X-Trace-Id`, query ID, server `Date`; D adds the in-flight count at start, E the case, mode and full response |
| `levels.jsonl` (D) | level: planned and sent POSTs, not started, maximum overlap, stop reason |
| `evidence.jsonl` (E) | evidence read: case, mode, query ID, evidence ID, status, response |
| `generator.json` | run: rehearsal flag, origin, manifest ID, state and digest, generator and derivation digests, caps, clock origin, file digests, terminal outcome |
| `summary.json` | run: `requestsSent` (POSTs) and `status` `COMPLETE` or `INCOMPLETE` (runner contract) |

Outcomes: `ok` (200 with a JSON object body), `pending` (202 with a JSON object body),
`http_error`, `timeout`, `transport_error`, `invalid_response`, `oversize`,
`client_error`, and `not_started` (E only).
`invalid_response` covers an unparseable, non-UTF-8 or hostile body, a body nested more
than 64 levels deep (`TooDeep`), and a 200 or 202 whose body is empty or not a JSON object
(`NotAnObject`); none of these counts as `ok`.
Every sent request gets a row, whatever its reply.
A row whose response cannot be encoded is written without it, with
`row_serialization_error`.
If E aborts part way, every cell it did not reach still gets a `not_started` row.
A run that fails after its first request still seals its files with
`terminal_outcome: interrupted` and exits 3, never reported as refused.
Exit codes: 0 complete, 2 refused before any request, 3 incomplete or failed after start.
Latency includes TLS setup: each request opens a new connection.

## Derived tables

```sh
python3 -B load-tests/phase15-query-load/derive.py \
  --raw experiments/phase15-course/raw/<run-id> \
  --out experiments/phase15-course/derived/<run-id>
python3 -B load-tests/phase15-query-load/derive.py --check \
  --raw experiments/phase15-course/raw/<run-id> \
  --out experiments/phase15-course/derived/<run-id>
```

- `derive.py` refuses raw files whose SHA-256 differs from `generator.json`.
- Every summary carries a `provenance` block: rehearsal flag, origin host, run ID,
  manifest ID, state and digest, generator and derivation digests.
  `data_class` is `LIVE` or `REHEARSAL, NOT A LIVE MEASUREMENT`, and a rehearsal table's
  title says so.
  A live run's origin must be the ALB host; rehearsal data is refused as output under
  `experiments/`.
- Percentiles are nearest-rank (the ceil(p/100 x n)-th smallest).
- Error rate is (sent - ok - pending) / sent: timeouts, over-deadline rows and transport
  errors stay in the denominator; unsent work is counted apart as `not_started`.
- `latency_ms_all` includes failed requests at their measured duration; `latency_ms_ok`
  is HTTP 200 only.
- A D level is `complete` only when it sent every planned POST and reached its full
  client overlap.
  Request rows of a level with no `levels.jsonl` record (an interrupted run) are kept and
  flagged `missing_level_record`, never dropped.
- A server `Date` header that does not parse is counted in `unparsed_server_dates`, not
  fatal.
- `--check` recomputes and compares byte for byte, which is the reproducibility check.
- Recall at K, MRR and claim support for E are Phase 16 derivations from the same raw.

## Secrets and the CA bundle

The bearer token is read at runtime from exactly one source and never printed, logged
or written:

- `--token-file <path>`: a private regular file (mode 600) you own;
- `--token-secret-arn <smoke token secret ARN>` with `--aws-profile`: the AWS CLI
  `secretsmanager get-secret-value`, output captured, never echoed;
- otherwise the `SCHOLARCHAIN_SMOKE_BEARER_TOKEN` environment variable, as in the smoke.

The single live mechanism for the CA bundle is runner mode: the operator gives the CA
bundle path to the runner, and the runner sets `CURL_CA_BUNDLE` to it.
Manifest mode takes the same path as `--cacert <CA bundle path the operator gives>`.

## The approved runner (`scripts/lib/course_window.py`, owner infra-engineer)

The runner calls `python3 -I -B <scratch copy> --plan <plan.json> --out <dir>` with only
`PATH`, `LANG`, `SCHOLARCHAIN_SMOKE_BEARER_TOKEN`, `CURL_CA_BUNDLE` and
`SCHOLARCHAIN_RUN_ID` in the environment (`infra/terraform/execution.md`, "Window
experiments").
`loadgen.py` supports that mode: it reads `origin`, `runId`, `maxRequests`, `workload`
and `deadlineUtc`, writes `requests.jsonl` (one row per POST) and `summary.json`, and
exits 0 when complete and 3 when incomplete.
In runner mode D shares the time left before `deadlineUtc` across its levels, and E uses
the manifest's retrieval settings and evidence caps as defaults.

These parts of the runner contract do not yet match; infra-engineer owns the fix:

1. The plan carries only `questionsSha256` (D) and `benchmarkSha256` (E), not the text.
   A scratch copy cannot read the repository, so the generator refuses the plan.
   Needed: `workload.questionsDocument` and `workload.benchmarkDocument`, the UTF-8 text
   of the signed files read with `committed_blob` from the release commit, whose SHA-256
   equals the signed digest.
   D also needs the cohort path, `load-tests/phase15-query-load/d-query-cohort.json`, in
   its workload so that the runner can read it.
   Both workloads must carry `derivationSha256`, the signed digest of `derive.py`;
   without it the plan is refused.
2. `workload` has no retrieval settings or evidence-read caps.
   Until it does, the generator uses graphLimit 8, vectorLimit 5, maxPathDepth 2, 10
   reads per answer and 900 in all, the values the D and E manifests sign.
3. E POST rows are in `requests.jsonl`, as the runner counts them; evidence GETs are in
   `evidence.jsonl` and are not counted in `requestsSent`.
4. `MAX_SECONDS["query-load"]` is 2,700 s; the D manifest's timeout is 1,800 s, inside it.
5. The runner should run `derive.py` on the output directory after a `COMPLETE` or
   `INCOMPLETE` exit.
