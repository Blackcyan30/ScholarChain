# P14-T18 schedule: Phase 14 ETA, gate merges, Phase 15 start (infra-engineer)

Report: `20261130T055700Z-infra-engineer-P14-T18.md`.
Read-only analysis of HEAD `bcafbc8`; no plan, no script, no AWS call.
All times are CST, Monday 2026-11-30, from 23:56 Sunday when this was written.
Line numbers are at `bcafbc8`.

## 0. Two findings that change the plan

F1, S4 is three applies, not one (the T3 runbook S4 is outdated).
- The Hadoop to Spark switch rewrites `aws_iam_policy.data_emr`
  (`data_access.tf:145`, `Statement = jsondecode(local.pipeline_spark_stage ? ...`).
- `inspect_plan` then demands `pipeline_accepts_new_runs = false` (`phase12_ops.py:533`,
  "keep pipeline starts disabled while updating shared EMR data grants").
- `deploy` runs `nat_drain_observation` before a fenced apply, which needs the live
  definition disabled (`phase12_ops.py:1134`, "the current workflow still permits starts").
- After S3 the live definition is enabled, so S4 is the S2 pattern again: S4-A (starts
  off, Hadoop binding kept), S4-B (Spark binding, Neptune, admission, fenced), S4-C (on).
- The same holds for any new Hadoop source: the Hadoop branch names
  `var.bounded_pipeline.source_key` in the same policy (`data_access.tf:188`).

F2, one loader window per state (code reading; confirm with a $0 mocked test first).
- From S6 on, `runtime_neptune_loader` is set and its six resources are in state.
- Dropping it deletes them, which `change_summary` refuses (`phase12_ops.py:393`) and the
  cleanup allowlist does not list (`course_cleanup.py:45-67`).
- Keeping it keeps two unconditional preconditions on the task definition:
  `local.neptune_loader_private_window` (`neptune_loader.tf:229`), which needs an
  admission, Neptune enabled and `!var.course_cleanup_enabled` (`:31`), and
  `local.neptune_loader_window_matches` (`:233`), the view run equal to the admission run.
- The admission then stays `p14-spark-1` forever, and the workflow predicate and IAM
  deny admit only that execution name (`workflow.tf:19-22`, `workflow_access.tf:140-146`).
- Consequence 1: after the Phase 14 sample window, no Phase 15 EMR run or second window
  can be admitted without a change to a safety check.
- Consequence 2: the human cleanup plan sets `course_cleanup_enabled = true` and so fails
  `:229`; the ALB (about $0.97 a day) would stay until a reviewed fix.
- Consequence 3: Experiment B cannot overlap an open window; it runs before it or is cut.

## 1. Measured and estimated durations

| Item | Value | Basis |
|---|---|---|
| infra plan and sheet | 20 to 23 min, 15 with known inputs | T12 21:32 to 21:55; T14 22:24 to 22:45 |
| human signature | 2 to 7 min | main 21:55 to 21:57, 22:45 to 22:49, 20:58 to 21:05 |
| small apply with checks | 4 to 8 min | S2 A signed 22:49, applied 22:52:32 |
| fix cycle | 40 to 75 min | S1 label 39, state names 43, IMDS 48, B drift about 70 |
| Neptune create | 15 to 20 min | estimate, not measured here |
| ALB, ECS stable, health | 10 to 15 min | estimate; `verify_services` allows 600 s |
| EMR sample run, Hadoop or Spark | 30 to 40 min | estimate; binding limit 3420 s plus 480 s |
| loader, query smoke | 10 to 15 min | estimate, 334 rows |
| archive and retirement | 25 to 30 min | estimate; Neptune final snapshot dominates |

## 2. Remaining sittings, Phase 14 as planned

| Sitting | Human signs | Needs from the step before | Script line |
|---|---|---|---|
| B | 5 lines plus staging at bcafbc8 | B receipt from plan.sh | `approvals` 258-268 |
| C | 5 lines | B applied; stale plan otherwise | `candidate` 600-620 |
| S3 | 7 lines | C receipt SHA-256 and `versionArn` | 338, 351 |
| S4-A | 5 lines | S3 finished (plan may be made during S3) | 533 |
| S4-B | 5 lines | Hadoop readback: `hadoopJ09RunId`, two SHA-256 | 1053-1061 |
| S4-C | 5 lines | S4-B applied | 533, 1134 |
| S5 | 3 lines | S4-C receipt SHA-256 and `versionArn` | 338, 351 |
| S6 | 5 lines | Spark readback, Neptune outputs, image | 455, 497 |
| S7 | about 32 lines | release applied: retire plan, ALB name, loader ARN | 677; window 1388-1410 |

The image push signs its own fields (`image_push.py:128-135`), at the release commit.

## 3. Critical path, no refusals (ETA 06:15)

| Step | Start | End |
|---|---|---|
| B plan and sheet (in progress), sign, apply | 23:56 | 00:18 |
| C plan and sheet, sign, apply | 00:18 | 00:47 |
| S3 lines, Hadoop run; S4-A plan and image build meanwhile | 00:47 | 01:30 |
| S4-A sign and apply | 01:30 | 01:39 |
| S4-B plan (launch_by 05:30), sign, apply with Neptune | 01:39 | 02:25 |
| S4-C plan, sign, apply | 02:25 | 02:50 |
| S5 lines, Spark run | 02:50 | 03:30 |
| S6 plan, sign, apply to READY | 03:30 | 04:15 |
| S7 retire plan, digests, sheet, sign | 04:15 | 04:55 |
| loader, query smoke, watcher start | 04:55 | 05:10 |
| watcher waits for LAUNCH-BY + 30 s and CAPTURE-END | 05:10 | 05:45 |
| archive, retirement apply, verification | 05:45 | 06:15 |

- Range 05:45 to 07:00; EMR, Neptune and ALB times are not yet measured.
- Retirement cannot start before `launch_by + 30 s` (`window_teardown.py:245`) or before
  CAPTURE-END (`:987`).
- CAPTURE-END may be LAUNCH-BY + 2 min instead of + 15: `_capture_interval` only needs it
  after the Spark cluster end (`:887-896`); that saves about 13 minutes, no check changes.
- launch_by is fixed at the S4-B plan and every later plan must keep it in the next 8 h
  (`workflow.tf:625-626`, `neptune_loader.tf:50-54`).

## 4. Two refusals at 60 to 75 minutes each (ETA 08:30)

- Likely spots: the first enabled JSONata update at C (T13 risk), the first RunJobFlow at
  S3, Neptune at S4-B, ALB and certificate at S6, the never-sent archive preflight at S7.
- Both before the S4-B plan: plus 2 h 00 to 2 h 30, so 08:15 to 08:45.
- One inside the window: the 20-minute slack in launch_by is gone and the window lapses.
  Padding launch_by by 75 minutes costs about $0.56 and moves the no-refusal ETA to 07:30.
- One refusal and no padding: about 07:15 to 07:30. 07:00 holds only with none.

## 5. Merges (no code or check change)

No adjacent pair becomes one signature:
- B with C, S4-A with S4-B, S4-B with S4-C: the later plan is stale after the earlier
  apply, and `APPROVED-PLAN-SHA256` exists once (`phase12_ops.py:249`, "exactly one").
- C with S3, S4-C with S5: the run signs the deploy receipt by SHA-256 and its version
  (`:338`, `:351`); both exist only after the apply.
  The plan, cost and budget lines are shared, so the five constant run lines can be
  signed with the apply and only two lines follow.
- S3 with S4-A, S5 with S6: one `APPROVED-PLAN-SHA256` cannot name the run plan
  (`:335`) and the next apply plan (`:264`) at once; S4-B and S6 also need run readbacks.
  Do not commit the next gate while a run polls: `--resume` rereads the gate.
- S6 with S7: S7 needs the retire plan made after the release apply, the ALB name ("exists
  only after this apply", `:677`) and the loader task ARN output.
  Its fields do not collide, so S7 is one additive commit; loader and teardown already
  share it.

Real merges:
- Image push into gate B or C: it reads only commit, environment, config digest, its
  cost and budget (`image_push.py:128-135`); Docker opened once; redo after a fix commit.
- Phase 15 corpus fetch into gate C: add `course_corpus_fetch` to the C tfvars (four
  creates, allowed) and sign the seven fetch fields in a new phase-15 `human-gate.md`
  (`corpus_fetch.py:73-76`), all known in advance.
  It needs the fetch commit on main (`corpus_fetch.py:72`); bcafbc8 is not an ancestor of
  main today (`git merge-base --is-ancestor`), so the human merges track-1 first.
  It runs beside S3 (CodeBuild outside the VPC, no state change), $0 to $0.38.
  Every later tfvars, the retire file included, keeps the field; the C sheet lists it.

## 6. Phase 15 before 09:10

State and locks:
- One state; the lock is held only during plan and apply (`-lock-timeout=60s`), so runs
  and the fetch overlap freely, but every apply makes the next saved plan stale.
- Phase 15 Terraform changes therefore join the Phase 14 tfvars lineage, never a side
  apply.

Reuse of the live Phase 14 window: no.
- NAT can be shared, but Neptune and services are tied to the `p14-spark-1` admission (F2).
- So the Phase 14 sample window, as planned, ends the Phase 15 integrated run unless a
  safety check changes; that decision falls at the S4-B plan, about 01:40, not at 07:00.

Option 1, cheapest correct, no code change: one shared window.
- Keep B, C (with the fetch) and S3 (the cheap first RunJobFlow, beside the fetch).
- Then the integrated Hadoop stage instead of the sample Spark window, and the window
  opens on the integrated Spark run; Phase 14 release, loader and query smoke run in it.
- The Phase 14 gate asks for a smoke on "loaded sample data"; the bounded 100,000-work
  load meets it.
- Cost: integrated $2.40 expected, $4.59 limit, plus about $0.80 left of S2 and S3; it
  saves the sample window's $1.86 worst case.
- Mark risk: low on the spec, medium on concentration: one failed window costs both live
  smokes, and the offline release is the fallback.
- Readiness risk: the runner manifests for `integrated` do not exist yet
  (`experiments/phase15-course/` holds drafts); experiment-engineer writes each after its
  deploy receipt exists.
- Sign the window in the phase-15 gate, so the recording rule
  (`window_teardown.py:1412-1426`) still holds.

Signatures for option 1, no refusals:

| Time | Gate | What |
|---|---|---|
| 00:05 | phase-14 | B (plus staging, plus image push if built) |
| 00:30 | main | human merges track-1; creates phase-15 gate with the fetch fields |
| 00:35 | phase-14 | C with the fetch resources, plus the five constant S3 lines |
| 00:47 | phase-14 | S3 two lines; the fetch starts beside it |
| 01:30 | phase-14 | A' starts off |
| 02:05 | phase-14 | B' 100,000-work binding, fenced (needs the fetch result) |
| 02:32 | phase-14 | C' starts on |
| 02:55 | phase-15 | integrated Hadoop manifest; the integrated run starts about 03:00 |
| 04:05 | phase-15 | A'' starts off |
| 04:35 | phase-15 | B'' Spark window with Neptune and admission |
| 05:15 | phase-15 | C'' starts on |
| 05:35 | phase-15 | integrated Spark manifest |
| 07:00 | phase-15 | release (Phase 14 deploy evidence) |
| 07:50 | phase-15 | window and loader fields; Phase 14 query smoke about 08:20 |
| 08:25 | phase-15 | ingestion manifest; up to 4 h, unattended after 09:10 |

- After return: C record, D, E and F (one manifest field each), `RECORDING-DONE-UTC`,
  then the teardown, all before `runtime_stop_at`, which cannot move after launch_by.
- With two refusals the integrated Hadoop stage still starts by about 05:30.
  Then park after it, starts off and Neptune not created: NAT only, about $0.05 an hour,
  and open the window on return; an open window costs about $0.45 an hour and lapses 8 h
  after its plan.

Option 2: Phase 14 sample window as planned (06:15 to 08:30), then Phase 15.
- Before 09:10 only the fetch can run; the integrated run needs a reviewed change to the
  loader preconditions and the cleanup allowlist, which the human ruled out for this.

## 7. Before choosing

- infra-engineer: a $0 mocked `terraform test` for F2 (a plan after a configured loader
  with a new admission, and the cleanup plan), about 30 to 45 minutes, before 01:40.
- experiment-engineer: readiness of the integrated runner manifests and the fetch run.
