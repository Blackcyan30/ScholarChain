# P15-T25 answers: the fastest correct path to a Spark rerun (infra-engineer)

Report: `20261130T144600Z-infra-engineer-P15-T25.md`.
This is a read-only analysis: no plan was run and nothing was written to AWS.
Times are CST on 2026-11-30 unless they end in `Z`.

## 0. What fired

- The run used `run_size = "integrated"`, not baseline.
  Its execution limit is 7200 s and its Spark step limit is 4200 s (`emr.tf:253-257`).
  The C'' plan shows `RunSpark` 4200 s and the execution 7200 s.
- The `RunSpark` `addStep.sync` started at 07:20:48 and hit `States.Timeout` at 08:30:48.
  That is the 4200 s step limit (`workflow.tf:518`), not the execution limit.
  The 4800 s in the work order is the baseline profile.
- The executors are fixed for every non-burst size: `--num-executors 2 --executor-cores 1
  --executor-memory 2g`, with dynamic allocation off (`workflow.tf:99-101`).
  The core node is one m6g.xlarge (4 vCPU, 16 GiB; YARN about 12 GiB), so about half of it sat idle.

## 1. Where executors and timeouts are set, and whether the revision moves

- Executors: hardcoded in `workflow.tf:99-101`, with no variable.
  The burst branch (`workflow.tf:92-98`) uses dynamic allocation up to 8 executors.
- Timeouts: the `integrated` row of `local.pipeline_profiles` (`emr.tf:253-257`), with
  `spark_step_timeout` and `spark_execution_timeout`.
  The rule in `emr.tf:233-234` is step = window - 3000 s.
  An example with room: step 6600, execution 9600, under the 10800 burst ceiling.
- Changing either one is a code change, so it needs a reviewed commit X on main.
  The revision moves to X: the run binding must equal the commit at deploy and at run
  (`phase12_ops.py:1037` via `capture_workflow` `:1122`; `course_experiment.py:182`, `:545`).
  The same holds for a Spark-only fix (a new JAR).
- The only lever without a commit is `run_size = "burst"` (dynamic allocation, 7800/10800 s).
  I do not recommend it:
  - It needs the Spot service-linked role, which is absent; the `aws_kms_grant.emr_spot`
    apply requires that role (`emr.tf:462-475`), so the human must take an IAM step.
  - `course_experiment.py:71-76, 426-445` accepts the burst cluster shape (3 groups) only for
    experiment B, so the integrated run, and the release view bound to it, would fail.
- Terraform tests that cross-check profile values must change in the same commit.
  The integrated experiment manifest is new anyway: it needs a new run ID, because
  `p15-spark-100k-1` is a used execution name.

## 2. The plan and apply cycle for a new commit X

All three fence steps are needed again, and a new image package and push are needed.
- A (starts off) at X, with the revision kept at 6cc9fcf.
  `data_emr` is a no-op, so the plan is not fenced (the A'' pattern).
  Expected changes: `pipeline_emr[0]` gets the historical deny, and the workflow is disabled and published.
  The window lines and Neptune stay.
  Why A is needed: the B apply changes `data_emr`, and `deploy.sh` then runs the fence
  observation, which refuses while the live workflow permits starts
  (`phase12_ops.py:528-534, 706-709, 1133-1140`). Live is enabled on `:7` today.
- Staging at X (`p14-stage-11`): dry run, then upload before B.
- B (fenced) at X: the revision moves to X, `data_emr` and `pipeline_emr` change to the X release keys.
  The admission becomes the new run ID (for example `p15-spark-100k-2`), and the cap becomes the
  ingestion `maxChunks` (10000 if that is the new minimum).
  `launch_by` can stay 20:00Z. The loader is not in state yet, so the new admission is allowed.
- C (starts on) at X, publishing `:9` or the next version.
  Then the experiment manifest for the new run ID, and the run.
- Image: the release plan needs `--runtime-revision` equal to the commit (`phase12_ops.py:576`).
  The push is tagged and receipted by the clean commit (`image_push.py:126-133`).
  So build-engineer packages at X and the push is signed again (0.01).
  Do both in parallel with A and B.
- A and B cannot share one plan or one sitting: the B plan exists only after the A apply.

## 3. Minutes per step

The basis is today's observed times: staging dry run 1.5 to 2 min; plan.sh about 0.5 to 1 min;
IAM and SFN applies 2 to 3 min; human sign and commit about 10 min; cluster ready about 4 min.

| Step | Spark-only fix | Infra-only change |
|---|---|---|
| Change, test, review, merge | 45-60 (spark-engineer; sbt check) | 30-40 (emr.tf and workflow.tf, terraform test) |
| Package (parallel) and staging dry run | 15 | 15 |
| A: plan, sign, apply | 15 | 15 |
| B: staging upload, plan, sign, apply | 20 | 20 |
| C: plan, sign, apply, plus the run manifest | 25 | 25 |
| Spark run: cluster start, step, termination | 10 + step | 10 + step |
| Image push (parallel with B and C) | 0 on the path | 0 on the path |
| Release: plan, sign, apply, loader | 35 | 35 |
| Total before the ingestion launch | about 165 + step | about 150 + step |

- Infra-only cost: the run limit becomes about 1.40 for an execution limit of 9600 s
  (2.9 h x $0.386, EBS 0.06, NAT 0.15, other 0.03 = 1.36).
  A Spark-only fix keeps 1.05 if the limits stay.
- Idle cost while waiting: Neptune at 1 NCU plus NAT is about $0.21 an hour.
- From now (08:36), launching the ingestion at 11:45 leaves 189 min.
  The step therefore needs to finish in about 25 to 40 min, and the fix work must start at once.

## 4. Window values for an 11:45 ingestion launch (10000 chunks, about 216 min)

| Value | Today (signed in draft) | Needed | Why |
|---|---|---|---|
| `runtime_stop_at` | 21:30Z (15:30) | at least 22:35Z (16:35); about 23:30Z (17:30) to also cover D and E | `course_window.py:255-258`: launch + 14400 s + 5 min + 45 min |
| `launch_by` | 20:00Z (14:00) | 20:00Z can stay | every plan (A, B, C, release, retire) is before 14:00 |
| Release plan time | - | at or after stop - 8 h, so 15:30Z (09:30) for 23:30Z | `runtime.tf:199-200` |
| Retire plan | before 14:00 | after the release apply and loader (about 11:40), started by 13:55 | `workflow.tf:632-636` |

- With `launch_by` 14:00 and `runtime_stop_at` 15:30: the 11:45 ingestion launch is refused.
  `course_window.py:257` needs a stop time of at least 16:35, and 15:30 is 65 min short.
  Nothing else refuses: the loader can run by 13:57, `stop >= launch_by + 15 min` holds, and
  the capture order `B2-TIME < L <= STOP` holds.
- The ingestion ends about 15:21. D and E after it run until about 16:36, Part B until about 17:20,
  and the teardown takes about 45 min: about 18:05, 5 min past the human's 18:00 hard stop.
  To keep 18:00: run D or E during the ingestion if the query rate allows (Titan has 5 rpm
  left for queries), or cut one of them.
- After 14:00 the workflow and IAM refuse any further Spark start (launch_by).
  If the rerun itself fails, there is no third try today without a new admission plan.
