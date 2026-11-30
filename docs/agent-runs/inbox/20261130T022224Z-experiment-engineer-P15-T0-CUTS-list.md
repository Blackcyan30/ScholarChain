# P15-T0-CUTS: Phase 15 cut list (experiment-engineer, 2026-11-30 02:22 UTC)

Read-only analysis; no AWS call was made and nothing was run against AWS.
It is written at Sun 2026-11-29 20:22 CST, about 26.6 h before the Mon 23:00 CST deadline.

## 0. Sources and conventions

- [H] `docs/agent-runs/phase-14/offline-handoff.md` (Ohio cost table, lines 342-354).
- [K] `phase-15/20261129T110000Z-infra-engineer-P15-B1B3-INFRA-R1-costs.md`.
- [R1] and [R3]: the Phase 14 T1 and T3 runbooks in `docs/agent-runs/phase-14/`.
- [S] `docs/spec/assignment.md`; quotes give the line number.
- [M] the drafts in `experiments/phase15-course/*.json`.
- "E:" marks an estimate that has no source, followed by its basis.
- Prices: EMR pair $0.407/h, one Spot node capped at $0.2035/h, NAT $0.050/h ([K] 6-8).
- Neptune serverless $0.1608 to $0.3216/h at 1 to 2 NCU ([H] 323).
- ALB $0.0405/h ([H] 320); everything left up costs about $0.86/h ([H] 392).
- Titan $0.02 per 1M input tokens, 10,000 chunks about $0.05 ([H] 329-330).
- Nova Lite $0.06 input and $0.24 output per 1M tokens ([H] 331).
- The $16.03 packet worst case includes the $1.23 Phase 14 smoke row ([H] 344, [K] 30).
  The Phase 15 rows alone are $14.39 at line estimate and $14.80 worst case.
- Budget left after Phase 14: $23.40 at its $1.60 expected, $22.00 at its $3.00 limit.

### Titan 60 rpm arithmetic (applies to every item that embeds)

- Titan V2 takes one text per request, so 10,000 chunks need 10,000 requests.
- At 60 rpm: 10,000 / 60 = 166.7 min = 2.78 h, the hard floor with zero retries.
- The handoff assumes 2.25 s per item per worker: 6.25 worker-hours, 3.13 h with the
  two-worker maximum ([H] 365-366, `runtime.tf:69` worker max 2).
- So integrated ingestion takes 2.8 to 3.1 h whatever the quota, unless the measured
  per-item time is well under 2.25 s.
- With the 600 rpm raise and E: 0.5 s per item (basis: Titan plus one S3 Vectors put),
  two workers give 4 items/s, about 42 min; the raise only matters if items are fast.
- Every fused or vector-only query also makes one Titan call, so D and E compete with
  ingestion for the same 60 rpm and must run after it drains.

## 1. Readiness gaps (time, not dollars; these decide the deadline)

None of these is a cost; each needs agent work and a review before its sitting.

1. No approved runner exists for C, D, E, F or the 10,000-chunk ingestion.
   `scripts/lib/course_experiment.py:89-90` accepts only `experimentId` A or B.
   The vector-ingestion `--execute` mode "currently exits nonzero after preflight"
   (`experiments/phase15-vector-ingestion/README.md`).
   Owner: infra-engineer (operations runner), storage-engineer (live adapter wiring).
2. No load generator: `load-tests/` is empty, and D15 asks for "load generators"
   ([S] 2779).
   Owner: experiment-engineer.
3. No cloud job runs the corpus fetch: `datasets/scripts/common.sh:38` expects
   `SCHOLARCHAIN_CLOUD_JOB=1` "set by the phase 15 job definition", and no such
   definition exists under `infra/` or `scripts/`.
   Owner: infra-engineer, with dataset-engineer.
4. Enrichment for 100,000 works is unmeasured: "The selected enrichment counts, bytes,
   and acquisition time are still unmeasured" ([H] 465).
   Owner: dataset-engineer.
5. Experiment C as drafted cannot show a worker scale-out.
   It enqueues 20 messages ([M] c-embedding-backlog.json) and the backlog target is 100
   visible messages per running task (`runtime_variables.tf:79-82`), so 20 per task
   stays under target.
   Owner: experiment-engineer (manifest), infra-engineer (the target variable).
6. Human steps: the Spot service-linked role before any burst (B1B3 R1 report), and the
   P15-D1 decision (Spot group at 1 node) at the gate.

E: closing gaps 1 to 5 with reviews takes 4 to 6 agent hours (basis: the B1 to B4
repair loops of 2026-11-29 took two to three rounds each).
It can run tonight and overnight in parallel with Phase 14, at $0.

## 2. Ranked cut list (best cut first)

Rank is dollars and hours saved for the least mark risk.
Ranks 1 to 6 are safe cuts; 7 to 10 risk part of a mark; 11 to 13 lose a requirement.

### 1. Experiment A as its own run: reuse the integrated trace

- What: Hadoop plus Spark on the 100,000-work subset at fixed 1 + 1 capacity.
  Owner: experiment-engineer (manifest and run), deploy-engineer (applies).
- Cost: line $1.50 ([H] 346); worst EMR plus NAT $1.371 ([K] 14).
  E: expected $0.70 (basis: 1.5 h x $0.407 plus 2 h NAT).
- Time: E: 2 h plus two sittings (basis: one Hadoop and one Spark run sitting, [R1] 256).
- Serves: "Run the bounded corpus at minimum EMR capacity." ([S] 2016, Experiment A).
- Risk if cut: none, when the integrated run already is that run.
  The integrated draft has fixed capacity, 1 + 1 nodes and no Spot ([M] integrated.json),
  and the handoff allows "Reuse the integrated trace only if it satisfies all baseline
  controls", "That saves $1.50" ([H] 373-375).
- Cheapest correct alternative: an A manifest that points at the integrated run IDs and
  records input and output records, task counts, duration, shuffle, failures and cost.
  Cost $0, time 0 h, sittings 0.

### 2. Experiment C as its own run: fold it into the integrated ingestion

- What: a controlled chunk backlog with SQS depth, worker count, throughput, retries,
  drain time.
  Owner: experiment-engineer.
- Cost: line $0.45 ([H] 348); worst taken as the line.
- Time: 1 h window ([M] c), Titan part 1,000 / 60 = 16.7 min; one sitting share.
- Serves: "Enqueue a controlled number of text chunks." and "Observe SQS queue depth,
  embedding-worker task count, throughput, retry count, and drain time." ([S] 2025-2026)
  and the embedding-worker row "Queue depth, desired and running tasks, drain time"
  ([S] 2056).
- Risk if cut: none, if the 10,000-chunk ingestion is recorded as C.
  As drafted, C is the weaker proof: gap 5 says it does not scale out.
- Cheapest correct alternative: a C manifest bound to the integrated publication run,
  its exact 10,000 ordered chunk IDs and the same queue.
  The 10,000-chunk backlog passes the 100-per-task target if it is enqueued as more than
  200 messages, so the worker goes 0 to 1 (wake), 1 to 2 (backlog) and back in on drain.
  Assumption to verify before signing: the chunks-per-message granularity
  (owner storage-engineer).
  Cost $0 extra (the integrated row carries $0.60 for model, worker-hours and logs,
  [H] 362), time 0 h extra.

### 3. Experiment D request count: keep four levels, cut 600 POSTs to 300

- What: synchronous fused queries at 1, 10, 50 and 100 clients.
  Owner: experiment-engineer (generator and run).
- Cost: line $0.75 for 600 POSTs ([H] 349).
  E: 300 POSTs cost about $0.40 (basis: Nova at 4,000 input and 500 output tokens per
  answer is $0.36 per 1,000 answers, plus half the line's runtime share).
- Time: 45 min line; E: 30 min for 300 (Titan floor 300 / 60 = 5 min of query embeds).
  No extra sitting: it runs in the release-window sitting.
- Serves: "Run at least four concurrency levels such as 1, 10, 50, and 100 concurrent
  clients, adjusted for budget." ([S] 2029), D15 load generators ([S] 2779), Phase 16
  "Throughput, p50, p95, p99, errors, scaling delay, recovery time, and estimated cost."
  ([S] 2111).
- Risk if cut to 300: none; four levels stay, and "adjusted for budget" covers counts.
  Expected result to report as measured: at 60 rpm the fused path tops out near
  1 query/s, so levels 50 and 100 should show queueing and timeouts at 20 s; keep those
  errors in the denominator ("Never silently discard failed runs.", [S] 2045).
- Cheapest correct alternative: 40, 60, 100 and 100 POSTs at 1, 10, 50 and 100 clients.

### 4. The shared C-F runtime window: 3 h down to about 1.5 h

- What: Neptune, NAT, ALB and four Fargate tasks kept up for C to F.
  Owner: deploy-engineer (window), experiment-engineer (runs).
- Cost: line $1.36 for 3 h ([H] 352).
  E: $0.55 for 1.5 h (basis: $0.29/h at 1 NCU to $0.45/h at 2 NCU, [H] 320-323).
- Time: saves 1.5 h of window.
- Serves: no requirement by itself; it hosts D, E and F.
- Risk if cut: none, if C is folded (rank 2) and D is 300 POSTs (rank 3).
- Cheapest correct alternative: D, E and F back to back right after the ingestion
  drains, about 1.5 h, then archive and the signed retirement.

### 5. Retained resources after teardown: clean up within a day

- What: first-month storage, keys, secrets, DNS and logs, plus the kept ALB.
  Owner: the human (`scripts/cleanup.sh`).
- Cost: line $2.70 ([H] 353); the ALB adds $0.97 per day until cleanup ([R1] 237).
  E: $1.20 if the human cleans up within one day (basis: KMS and secrets prorate hourly,
  ALB one day).
- Serves: "Provide a cleanup script and resource inventory." (Cost controls) and
  "Cloud resources are left running beyond the approved period without explanation: up
  to 2 points lost" (Deductions).
- Risk if cut: none; cutting here means cleaning up sooner, which also protects marks.
- Cheapest correct alternative: cleanup right after the Phase 16 raw freeze.

### 6. Optional items: cut with no mark risk

- OpenSearch fourth mode: "If OpenSearch is implemented, compare the hot or hybrid tier
  as a fourth mode." ([S] 2034); not implemented, so $0 and no risk.
- Luna answers: off by human decision; $0.
- Repeated EMR runs for variability: Phase 16 asks for variability "where repeated runs
  are feasible" ([S] 2130); D's per-level percentiles give the variability.
  Saved: one more integrated pass, $3.69 worst.
- The `m5.xlarge` fallback: only if `m6g.xlarge` is not orderable; it adds about $1.32
  ([H] 376).

### 7. Experiment B at 250,000 works: cut to a Spark-only, higher-partition burst

- What: Hadoop and Spark on 250,000 works, Spark with up to 2 Spot task nodes under
  managed scaling, target 1,000,000 edges.
  Owner: experiment-engineer (manifest), infra-engineer (profile), deploy-engineer.
- Cost: line $3.34 ([H] 347); worst $3.747 ([K] 29).
  E: expected $1.80 (basis: Hadoop 1 h x $0.407, Spark 1.5 h x ($0.407 plus 2 Spot nodes
  at about $0.08/h), NAT 2.5 h, the row's $0.241 other cost).
- Time: E: 3 h plus 4 sittings (basis: Hadoop run, Spark window, Spark run and a burst
  profile plan, like [R3] S3 to S5); about 0.7 h net if it overlaps the ingestion.
- Serves: "Run a larger manifest or higher partition count." and "Observe EMR managed
  scaling or the approved instance-fleet response." ([S] 2020-2021), the EMR row "Node or
  capacity units over time, pending work, duration" ([S] 2055), and "At least 1,000,000
  graph edges in the scale experiment, subject to course budget." ([S] 462).
- Risk if cut to Spark-only on the 100,000 Hadoop output: partial.
  The work order wording is met ("or higher partition count"), but E: 100,000 works give
  fewer than 1,000,000 edges (basis: about 3 to 6 pairs per DBLP paper), and "A smaller
  final scale requires instructor approval and a written explanation of the limiting
  factor." ([S] 467); the budget qualifier on line 462 is the written explanation.
- Cheapest correct alternative: a new B manifest that reruns Spark on the integrated
  Hadoop publication with a higher partition count and managed scaling.
  P15-D14 says burst Spark can already consume a non-burst Hadoop publication; infra-
  engineer must confirm that is an allowed path before it is signed.
  Cost: worst $2.83 (Spark 3 h x $0.814, NAT 3 h, $0.241); E: expected $1.20.
  Time: E: 1.5 to 2 h, 2 sittings.

### 8. Experiment B entirely

- Cost saved: $3.747 worst ([K] 29), E: $1.80 expected; 3 h and 4 sittings.
- Risk if cut: partial, with a real chance of more.
  The gate needs only "At least one scale-out and one scale-in event are shown."
  ([S] 2065) and the worker backlog gives that, so "No measured elasticity: up to 1.5
  points lost" ([S] 3066) does not apply.
  But the EMR row of the scaling table ([S] 2055) and Experiment B have no evidence, so
  part of "Elasticity, observability, and resilience | 1.0" ([S] 3041) is at risk.
- Cheapest correct alternative: rank 7 instead.

### 9. Experiment F live: replace with the offline retry and dead-letter tests

- What: one poison message in an isolated run, dead-letter receipt, one corrected write,
  one idempotent replay with zero writes.
  Owner: experiment-engineer.
- Cost: line $0.30 ([H] 351); E: $0.05 of model use inside the shared window.
- Time: 30 min ([M] f), no extra sitting.
- Serves: "Trigger one safe failure such as a worker termination, transient downstream
  failure, or poison message." ([S] 2037), D15 "failure run" ([S] 2779), demo item
  "21. One failure and recovery example." ([S] 2916).
- Risk if cut: partial; an offline test is not the live "failure recovery" in [S] 3041.
- Cheapest correct alternative: keep it live, back to back after D and E.

### 10. Experiment E live: replace with the offline fixture comparison

- What: 30 benchmark cases x graph-only, vector-only and fused, at most 90 POSTs.
  Owner: experiment-engineer.
- Cost: line $0.30 ([H] 350); Titan 60 calls is 1 min of quota.
- Time: 30 min ([M] e), no extra sitting.
- Serves: "Compare graph-only, S3-Vectors-only, and fused retrieval." ([S] 2033), Phase 16
  "Results for graph-only, vector-only, and fused retrieval." ([S] 2099) and "Evaluation
  quality | 1.0" ([S] 3042).
  Its saved answers also feed the Phase 16 answer-quality group at $0 more.
- Risk if cut: partial; "S3-Vectors-only" without the deployed index is not S3 Vectors.
- Cheapest correct alternative: keep it live; it is the cheapest item in the phase.

### 11. Experiment D with fewer than four levels, or no live load

- Risk: lost requirement: "at least four concurrency levels" ([S] 2029) and the
  Phase 16 performance group ([S] 2111).
- Do not cut; use rank 3.

### 12. Integrated scale below 100,000 works or 10,000 chunks

- What: the integrated functional run, Hadoop, entity resolution, Spark, Neptune load and
  10,000-chunk ingestion.
  Owner: experiment-engineer, with dataset-, infra- and deploy-engineer.
- Cost: line $3.69 ([H] 345), already the full-window figure; EMR plus NAT worst $1.828
  of its $1.878 share ([K] 28).
  E: expected $2.40 (basis: EMR 1.5 h x $0.407, NAT 5 h, Neptune, ALB and Fargate 3 h at
  1 NCU, plus the row's $0.60 for model, workers and logs).
- Time: E: 7.5 h with sittings (fetch 0.3 h, EMR 1.5 h, loader 0.4 h, ingestion 3.1 h,
  D, E and F 1.5 h, archive 0.5 h); Titan floor alone 2.78 h.
  Sittings: E: 7 (basis: Phase 14 S2 to S7 [R1] 255-257, plus one fetch sitting).
- Serves: "At least 100,000 DBLP works in the integrated functional run." and "At least
  10,000 text chunks embedded in S3 Vectors." ([S] 461-463), Phase 8 "a bounded AWS
  ingestion of at least 10,000 vectors" ([S] 1471).
- Risk if scaled down: lost requirement without instructor approval ([S] 467); there is
  no time to get one before the deadline.
- Cheapest correct alternative: none; the draft is already at the floor (100,000 to
  102,000 works, exactly 10,000 chunks).

### 13. The integrated run entirely, relying on Phase 14 evidence

- Phase 14 gives a 24-work sample on EMR, a 334-row Neptune load and a graph-only query
  ([R3]), so Hadoop and Spark "EMR run" evidence exists.
- Risk: lost requirements: the dataset-scope minimums ([S] 461-463), every C to F input,
  and the only cheap scale-out source; worst case it pulls in "S3 Vectors absent"
  deductions.
- Do not cut.

### Not cuttable at any price (cost about $0)

- Dashboards and their capture: demo "19. CloudWatch elasticity dashboard." ([S] 2914).
  $0 inside the free allowance; three chargeable dashboards would add $9 ([H] 337).
  Check the account's dashboard count read-only before signing.
- Evidence archive, synchronized UTC clocks, raw immutability and the signed teardown.
- Cost by experiment: "The final report must estimate cost by major experiment"
  ([S] 2757).
- Phase 16 entity, graph and factory evaluations: offline over frozen raw data, $0.

## 3. Three plans

All figures are Phase 15 only; "E" is expected and is an estimate, "W" is worst case.
Common to all three: rank 1 (A reused), rank 2 (C folded), rank 3 (D at 300), rank 4
(1.5 h window), rank 5 (cleanup within a day), rank 6 (optional items cut), corpus fetch
(E: $0.05, W: $0.15, basis NAT processing on under 0.5 GB), E and F live.

| Plan | B form | E $ | W $ | E hours | Sittings |
| --- | --- | ---: | ---: | ---: | ---: |
| A full marks, cheapest | 250k burst, overlapped | 7.00 | 13.00 | 8.2 | 11 |
| B saves most time | B cut | 5.20 | 9.25 | 7.5 | 7 |
| C minimum, every stated req. | Spark-only burst | 6.40 | 12.08 | 7.9 | 9 |

- Sum for A: fetch 0.05/0.15, integrated 2.40/3.69, B 1.80/3.75, D 0.40/0.75,
  E 0.30/0.30, F 0.30/0.30, window 0.55/1.36, retained 1.20/2.70.
- B differs from A by dropping B: minus 1.80/3.75.
- C differs from A by the rank 7 burst: 1.20/2.83 instead of 1.80/3.75.
- Hours: E: 7.5 h integrated path; B overlapped with the 3.1 h ingestion adds about
  0.7 h (A), the Spark-only burst about 0.4 h (C); run serially, B adds about 3 h.
- Worst-case hours: about 13 h for A (every window to its timeout, [K] 14-16).
- Every plan fits the budget: A worst $13.00 against $22.00 to $23.40 left.

## 4. Recommendation

I recommend Plan A, run with overlaps, with fixed fallback times.
It is the only plan with no partial-mark risk, and it costs $0.60 more expected than C.
It is also $1.80 cheaper in the worst case than the drafted set ($14.80 Phase 15 rows,
[K] 30 less [H] 344), because A and C are folded and D and the window are smaller.
The deadline is the risk, not the money.
Phase 14 needs a 5 to 6 h Monday block ([R3] 419), so Plan A's 8.2 h fits only if:
1. The six readiness gaps close tonight and overnight, at $0, before Monday's block.
2. The corpus fetch and the integrated Hadoop stage start as soon as Phase 14's Spark
   cluster has terminated (one cluster at a time), during Phase 14 S6 and S7.
3. B runs during the 3.1 h ingestion, and the human writes Phase 17 docs and records
   the video in that unattended stretch.
4. Phase 16 offline groups run by agent on frozen raw data as each experiment closes.
Fallbacks: if the integrated Spark stage has not finished by Mon 15:00 CST, switch to
Plan C; if it has not finished by Mon 17:00 CST, switch to Plan B and record the cut as
a limitation with its reason.
If the readiness gaps are not reviewed by Mon 12:00 CST, C to F cannot run through
approved scripts, and only A and B could run; that case needs the human's call.
