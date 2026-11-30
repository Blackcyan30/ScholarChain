# P15-T16-R1 - worker scale-out risk at 2 x 27 rpm

Companion of `20261130T111257Z-infra-engineer-P15-T16-R1.md`.
Offline estimate from the Terraform, `execution.md` 196-212 and `EmbeddingWorker.scala`.
AWS timings are typical documented behavior, not measured here.

## The risk

One worker at 27 rpm embeds 11,000 chunks in 11,000 / 27 = about 407 minutes.
That is over the 240-minute runner cap (workflowSeconds 14400).
So the ingestion finishes in time only if a second task starts early and both stay up.

## What brings the worker to 2

- Shard count: about 16 SQS messages (16 Spark partitions, about 690 chunks each).
  One shard takes about 25.5 minutes at 27 rpm.
- Wake: with 0 running tasks, the wake alarm (`IF(FILL(m2, 0) < 1, m1, 0)`, 60 s period,
  1 evaluation) fires on the first visible message and adds one task.
  Its step cooldown is the scale-out cooldown, 60 s.
  If the first task has not yet reported in Container Insights after that cooldown, the
  alarm is still in ALARM and can add a second task, capped by max_capacity 2.
- Backlog target 4, in-flight counted: with one task, (visible + in-flight) / running is
  about 16 / 1 = 16, above 4.
  Target tracking asks for ceil(1 x 16 / 4) = 4 tasks, capped at 2.
  Its high alarm needs about 3 one-minute datapoints.
  `prepare_ingestion` already requires messages > target x max (16 > 8).
- Cooldowns: scale-out 60 s does not block this first step-up; scale-in 120 s only
  spaces later scale-ins.

## Expected time to 2 running tasks

About 1-3 min for the SQS metric and wake alarm, 1-2 min for the first Fargate task,
1-2 min until Container Insights reports it, about 3 min for the high alarm, then
1-2 min for the second task: about 7-12 minutes after the enqueue.
The wake re-fire can make it about 3-5 minutes.
An idle queue's SQS metrics can lag by up to about 15 minutes more.
Each minute on one task costs about 30 seconds of total time.
Without a scale-in, the drain ends at about 205-220 minutes.

## The tail risk (new finding)

With target 4 and two busy tasks, 4 shards left give (2 + 2) / 2 = 2.
That is below 4, so target tracking asks for ceil(2 x 2 / 4) = 1 task.
The low alarm needs 15 datapoints in 15 minutes.
It is already in ALARM from the time 7 shards are left (3.5 per task).
So the scale-in can come as soon as 4 shards are left, about 50 minutes before the end.
ECS then stops one of the two busy tasks; the worker has no task scale-in protection.
Its shard comes back after its 180-second lease, and the Skipped status means published
records are not embedded again.
But the last 3 or 4 shards then run on one worker at 27 rpm.
Rough timeline: drain at about 255-260 minutes instead of about 216, over the 240 cap.
`execution.md` 209-212 already names this busy-task cut-off.

Cheapest fix, a human choice because the signed C manifest's `scaling.targetPerTask` must
match: `runtime_worker_backlog_target = 1`.
With target 1 the policy asks for 1 task only when 1 shard is left, and its low alarm then
needs 15 more minutes, by which time the last shard has drained.
Scale-out still shows (16 > 1 x 2), and C's scale-in still shows when the fleet goes 2 to 0.
Estimated drain: about 216 minutes, a 24-minute margin.
Target 2 is a middle ground: scale-in at 2 shards left, about 227 minutes.
Not changed in this task.

## min_capacity 2 for the ingestion window

Safer for the deadline: no wake or scale-out dependency and no busy-task scale-in, so the
drain is about 204 minutes.
But it breaks experiment C, and the ingestion run itself:
- `idle_workers` in `course_window.py` refuses to prepare unless the worker is at
  0 desired and 0 running ("so a scale-out is observable").
- `run_record` needs initialRunning 0, maxRunning equal to maxCapacity, finalRunning 0
  and a scale-in.
- Two tasks would also run for the whole window, not just the drain.
So it is not recommended; target 1 keeps the evidence and removes the tail risk.
