# P15-T10 checks, timeline and pricing (infra-engineer)

Report: `20261130T092519Z-infra-engineer-P15-T10.md`.
Gates: `20261130T092519Z-infra-engineer-P15-T10-gates.md`.
All checks are offline or read-only; no plan.sh, no AWS write, REL untouched.
Times are CST on Monday 2026-11-30.

## 1. Steps: found, then fixed or open

Drafts in `IN` (`target/infra-engineer/p14`): `p15-draft-a2`, `-b2`, `-c2`, `-release`,
`-retire.tfvars`.
Each, with its placeholders filled by fixture values, plans under the mock provider
(scratch copy of the course config, `terraform test -var-file`): 5 of 5 pass.

A'' (starts off, staging, image)
- Found: C' file plus `pipeline_accepts_new_runs = false`; revision stays afba930, so no
  data fence. Fixed: drafted.
- Found: c631a0c is not on main (main is 6b592f7). Open: the human merges track-1 before
  A''; course_experiment checks the commit against main.
- Found: a rebuild of c631a0c (git archive plus `locked-check.sh`, as staging does) gives
  hadoopJar `5YrgjF...ue4=` (unchanged, reproducible) and sparkJar
  `eWEPwal6XF9sveTkUhFZGaH4zbtUmE7Ms9TERHJucrE=` (11,012,151 bytes, new). Publisher and ops
  checksums equal the C' file. Open: the REL dry run at `<X>` is the signed source.
- Found: ECR holds no image. Open: build-engineer packages at `<X>`; image lines in A''.

B'' (Spark window, Neptune, admission)
- Found: the Spark binding could not pass `--max-vector-documents` (`workflow.tf:89-115`).
  Fixed, test first: optional `bounded_pipeline.spark.max_vector_documents`, 1 to 50,000
  (`emr.tf`), appended only when set (`workflow.tf`); render test failed 0 != 1, then passed.
  The draft signs 11000.
- Found: four Hadoop readback values, sparkJar checksum, launch_by. Open: run-dependent.
- Found: archive key Enabled, cluster ACTIVE, secret and certificate ARNs present (read).

C'' (starts on, Spark run)
- Found: B'' minus the fence line. Fixed: drafted. Version expected `:8` (live `:5`).

Release
- Found: `runtime_answer_model_version` is required when query is active
  (`runtime.tf:207-211`); the S6 runbook omitted it. Fixed in the draft
  (`amazon.nova-lite-v1:0`, an assumption).
- Found: worker target 4 with in-flight counting is supported
  (`runtime.tf:101,458-470`) and tested (`phase15_operations.tftest.hcl:60-75`). Fixed: set
  in the draft with `worker` in the components and desired count 1.
- Found: `metric_version` has no readback field. Open: service-engineer names the label.
- Found: `runtime_stop_at` must be at least launch_by + 15 min; a fixture 10 min apart was
  refused (`neptune_loader.tf:310`). Fixed: the sizing rule is in the draft.

Loader
- Found: no offline mode in `launch-neptune-loader.sh`; it reads 15 gate fields
  (`neptune_loader_launch.py:88-93`). Fixed: all in the gate draft.

S7 and teardown
- Found: a retire plan after launch_by is refused (mocked, `workflow.tf:631-634`). So it is
  made after the last apply and before launch_by.
- Found: state bucket SSE-S3, so `BACKEND-KMS-ARN: none`; report bucket present.
- Open: `IN/dashboard-hashes.json` and `IN/extra-evidence-p15.json` (S7 sheet).

Scripts
- `deploy.sh`, `plan.sh`, `teardown-window.sh`, `launch-neptune-loader.sh`,
  `push-image.sh`: no offline check mode; `--help` parses; `bash -n` passes on all 16.

Titan quota (read-only, Service Quotas, us-east-2)
- `L-26C560CE` on-demand requests per minute for Titan Text Embeddings V2: 60,
  Adjustable false; tokens per minute 300,000.
- No Titan change request in the history of us-east-2, us-east-1 or us-west-2 (one Nova
  Lite request, CASE_CLOSED). 60 rpm holds: 11,000 requests take at least 3.06 h.

## 2. Ingestion preconditions (part 3 a)

The ingestion needs only the Spark publication and the services, not Neptune, the loader
or the Phase 14 smoke.
- `course_window.py:861`: clean REL HEAD equals the manifest commit.
- `:862`, `course_experiment.py:165-177`: manifest committed on main, its SHA in the gate.
- `:239-244`: `APPROVED-EXPERIMENT-COST-LIMIT-USD` equals `maxCostUsd`, within the budget.
- `:250-253`: the release receipt is READY at that commit.
- `:255-258` (`:59`, `:62`): now + 4 h + 5 min + 45 min <= `runtimeStopAt`.
- `:538`, `:321-340`: live worker bounds and the backlog policy equal the signed values.
- `:539`, `:352`: main queue empty, dead-letter queue holds the signed prior count.
- `:540`, `:529`: worker desired, running and pending all 0.
- `:542`: S3 Vectors holds the signed prior count.
- `:374`: `_load-manifests.ndjson` equals the signed SHA-256.
- `:553-556`: 10,000 <= chunks <= 11,000, messages <= maxMessages, messages > 4 x 2.
- Terraform: the admission and the window gate only workflow executions
  (`workflow.tf:629-634`) and the loader lease (`neptune_loader.tf:300-319`, `:72-77`); nothing binds
  ECS, SQS or S3 Vectors to them. Release-side: `runtime.tf:183-185` (stop within 8 h).

## 3. Order and contention (part 3 b and c)

b) Ingestion first, then loader and query smoke during it: allowed.
- The worker must first scale in to 0 (`:529`): about 15 to 20 min after the release apply.
  The loader (up to 900 s) and the smoke fit inside that wait.
- Loader: before `launch_by` minus 3 min; its lease is launch_by + 900 s; no ingestion check
  reads it.
- Contention: loader S3 reads (graph bucket, Neptune CSV prefix) and the Neptune load do
  not touch Titan or SQS.
- Titan does contend: the query service embeds each question (`runtime_access.tf:17`) under
  the same account quota of 60 rpm. The production clients make 1 attempt
  (`ProductionRuntime.scala:274`, `BedrockTitanEmbedder.scala:84-93` retries only above 1).
  A throttled smoke call fails the smoke; a throttled worker call fails that record.
- Risk beyond this task (owner service-engineer or storage-engineer): no request pacing
  was found in the worker, so two workers may exceed 60 rpm and throttle on their own.

c) Release apply during the Spark run: no.
- The query and graph services need the Spark view (`runtime.tf:194-198`), and the loader
  needs the view and its index (`neptune_loader.tf:34`, `:62-66`); both come from the Spark readback.
- The ingestion needs the Spark publication anyway (`course_window.py:374`).
- What does overlap: image package and push (A'' lines), the release tfvars skeleton and
  the Neptune pins. A same-commit plan in REL would not move REL or touch the fence (the
  release does not change the workflow or `data_emr`), but it saves nothing on its own.

## 4. Timeline (T0 = Hadoop end with readback; expected 03:50, worst 05:15)

| Step | Min | Expected end |
|---|---|---|
| REL to `<X>`, staging dry run (about 5 min, measured), image package beside it | 8 | 03:58 |
| A'' plan and sheet | 15 | 04:13 |
| A'' signature | 5 | 04:18 |
| A'' apply, staging upload, image push | 12 | 04:30 |
| B'' plan and sheet | 15 | 04:45 |
| B'' signature, then apply with Neptune create | 30 | 05:15 |
| C'' plan, signature, apply | 21 | 05:36 |
| Spark manifest on main, run lines signed | 12 | 05:48 |
| Spark run with readback (worst +73) | 55 | 06:43 |
| Release plan, signature, apply to READY | 35 | 07:18 |
| Loader and window signature, loader, query smoke | 25 | 07:43 |
| Ingestion manifest on main and signature | 15 | 07:58 |

- Without changes (sequential): ingestion launch about 07:58.
- With b) (ingestion manifest drafted at READY, signed with the loader lines, launch when
  the worker is idle): 07:35, the earliest start; loader and smoke run beside it.
- With c): no change (0 min).
- With the vector-cap review: none if the review and merge finish before T0 (about 35 min).
- Before 09:05: yes, 67 to 90 min to spare expected.
  A worst Spark run gives 09:11 without b) (misses) and 08:48 with b).
  A worst Hadoop end (05:15) gives 09:23 without b) and 09:00 with b).
- Window values: launch_by about 12:30 (B'' plan + 7 h 45 min); `runtime_stop_at` about
  14:53 (release plan + 7 h 55 min), which leaves 4 h 50 min for a 07:35 to 10:03 launch.

## 5. Pause 09:10 to 14:15 (5.08 h)

Per hour (Price List, us-east-2): Neptune $0.1608 per NCU (1 to 2.5 NCU, so $0.161 to
$0.402), NAT $0.045 plus EIP $0.005, ALB about $0.0405, each 0.25 vCPU ARM task $0.0099
(three services $0.0296, worker up to two), Titan $0.00002 per 1K tokens.

- Leave it up: $0.29/h idle, $1.49 for the pause (worst $0.53/h, $2.71).
- Neptune off: not possible with the current code.
  - Retiring Neptune requires every ECS count at 0 (`runtime.tf:177-179`), which stops the
    ingestion.
  - A Phase 15 teardown waits for `RECORDING-DONE-UTC` (`window_teardown.py:1409-1422`).
  - Reopening needs a Neptune create and a reload in a new window.
  - Stopping the cluster by CLI is an ad hoc write.
  - It would save the Neptune hours, $0.82 (worst $2.04), less about $0.25 to recreate and
    reload; not worth a reviewed change. Recommend leaving it up.

## 6. B'' through the S7 teardown in one go

- Terraform allows it in one window, and the retire plan works before launch_by.
- But the stop time is capped at the last release-type plan + 8 h, and every non-retire
  plan must come before launch_by (`neptune_loader.tf:304-307`).
- With the 09:10 to 14:15 absence, D, E, F and the recording cannot fit by 14:53.
- Option 1 (cheapest that works): a stop-only extension signed by 09:00 (stop about 16:55),
  the retire plan made unattended after it and before 12:30, F cut (rank 9):
  D 14:15 to 15:00, E to 15:30, recording 15:30 to 16:15.
- Option 2: a second admission after launch_by to reach 21:00. Terraform allows it
  (`loader_window_sequence.tftest.hcl` run a1), but no script test covers the watcher with
  a not-started admission. It needs a $0 mocked test first.
