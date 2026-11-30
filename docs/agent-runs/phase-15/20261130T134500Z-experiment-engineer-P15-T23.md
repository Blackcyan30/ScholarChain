HARNESS: claude-code
MODEL: sonnet (Sonnet 5.5), effort per work order (low)

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-T23, read-only feasibility of experiment F as a stop-one-task test
FILES CREATED: this report
FILES MODIFIED: none
COMMANDS RUN: Read f-recovery.json; grep and sed on scripts/lib/course_window.py,
scripts/run-experiment.sh, experiments/phase15-course/README.md, the CUTS list; grep of
infra/terraform and EmbeddingQueue.scala for the SQS settings (outside the named files,
read-only, needed for Q2). No AWS call.

## 1. Is there an approved fault injector? No
- course_window.py has the F mode `embedding-recovery` (line 46, 55, 58). Its handler
  `run_recovery` (797-840) injects a poison message into the queue (send, 802-807), waits
  for the dead-letter queue, reads the DLQ without deleting it (816-818), then sends one
  corrected line and one replay and checks first writes equal [1, 0] (822-840).
- Grep for stop-task, terminate, lease and visibility in course_window.py and
  run-experiment.sh finds no task-stop code. The only visibility use is the DLQ read
  (`--visibility-timeout 30`, line 816). run-experiment.sh has no recovery mode at all;
  README says it "separately validates a vector-ingestion manifest and stops before
  execution" (README 134-135).
- So a stop-task would be an ad hoc `aws ecs stop-task`, a cloud write outside any approved
  handler (AGENTS.md rule 5; README 126-127: "Reject ... unrecognized operations").
  A human running it as operator is the human's call, not something an agent may do.
  Nothing records it: `Sampler` and `fleet_summary` exist only inside the live window
  modes, and f-recovery.json itself is DRAFT with commit_sha, run_id, approval null
  (f-recovery.json 3, 23-32).
- Also F as written is not a worker termination. It is a poison message in an isolated run
  after ingestion drains ("starts_after ... depth 0", f-recovery.json 65), which the
  manifest serves via [S] 2037's "poison message" option.

## 2. Stop a worker during ingestion (estimate, not measured)
- Queue: visibility_timeout_seconds = 180, maxReceiveCount = 3
  (workflow_access.tf 171, 177; phase15_operations.tf 28). The worker can extend the lease
  with `renew` (EmbeddingQueue.scala 46-54), so a killed task's message returns when its
  last lease runs out, at most about 180 s after the last renew, plus ECS replacement
  (about 1-2 min to start, in parallel).
- Ingestion cost: about 3-4 min at half capacity plus the redo of one slice, so roughly
  2-5 min of the 20 min margin. One stop is affordable; a second is not.
- Receive count: the in-flight message gets +1 (2 of 3 used on its next delivery). If the
  same message were hit twice it would reach 3 and go to the DLQ, losing that slice from
  the integrated corpus. That is the real risk.

## 3. Gates and evidence
- Gate lines: the committed F manifest SHA-256 with state APPROVED (today DRAFT, nulls),
  the human's approval record for $0.30 within the shared window ($1.36 line; remaining
  budget as of the sign-off), and a fault approval that today has no home because no handler
  exists. The ad hoc stop needs the human's explicit instruction recorded by the human.
- Cost: no new resource; the stop adds under $0.01 (a few Fargate minutes of the replacement).
  The F manifest's $0.30 line covers the poison version.
- Proof of recovery needed: stop time (operator note), ECS service events for task
  stopped and started (time to replace), SQS ReceiveCount and the redelivery time
  (time to detect and redeliver), the slice's vectors written, final queue depth 0 and DLQ
  depth unchanged, and vector count equal to 10,500 chunks (none lost). Only the SQS
  depth and vector count parts are collected by today's code, and only in a run mode.

## 4. Verdict: NO (not as an approved experiment today)
Real risk: no approved handler or recorder, so F would rest on an ad hoc CLI write
with hand-kept evidence that is not reproducible (iron law 1), mid-ingestion with
a 20 min margin and a 3-receive cap that could dead-letter a slice.
Cheapest correct option stays as the CUTS list says: run F as the poison-message
mode after D and E in the shared window, no extra sitting ([CUTS rank 9]).
If the human still wants a worker stop, it would need a reviewed handler (new work for
run-scripts owner infra-engineer plus manifest change) and a new manifest; not attempted.

ASSUMPTIONS: replacement time and the lease timing are inferred from the settings above;
not measured; the ECS service desired count restores a stopped task.
RISKS: none beyond the above; nothing was run or changed.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: the human decides the F form; the poison form needs the C-F window approval.
