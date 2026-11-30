# Phase 15 work order (reconstructed record)

This file is a reconstructed record, written on 2026-11-30 by documentation-engineer
at the orchestrator's request.
The orchestrator never saved the issued text as a file, so this is a summary and not
the verbatim work order.
It is built from the spec work order for Phase 15 in
[the assignment](../../spec/assignment.md), the Phase 15 kickoff in the
[Phase 14 gate packet](../phase-14/gate-packet.md), the human decisions of 2026-11-29
and 2026-11-30 in [human decisions](../human-decisions-2026-11-23.md), and the task
reports in this folder.
Nothing here is a new decision.

## Work order as issued

- Run the approved data pipeline and elasticity experiments with the
  experiment-engineer agent, without changing production algorithms.
- Integrated run on at least 100,000 DBLP works: Hadoop (J01, J07, J08, J09), then
  Spark, then ingestion of at least 10,000 vector documents into S3 Vectors.
- Experiments A to F as the spec lists them (baseline, burst, embedding backlog, query
  load, retrieval modes, recovery), each with its workload, run IDs, timings and cost.
- Every AWS change or run needs the human's signed gate for the exact saved plan, its
  SHA-256 and its cost estimate.
  The deploy script is the only path, and no agent runs the raw infrastructure
  commands that change or destroy the cloud.
- Budget: $25 hard cap for the whole course.
  The cheapest correct option comes first.
- Region us-east-2; clusters terminate themselves; evidence is archived before teardown.

## Changes by the human during the phase

- 2026-11-30 about 04:20 CST: the deadline moved to 20:00 CST, with a hard stop at
  18:00 for the human's exam; the tag and submission by 16:00.
- Experiment B was cut to a Spark-only burst, then stayed cut; F was cut, to be
  re-decided only if the ingestion ended by about 12:55.
- The 10,500 vector document cap and a backlog target of 1.
- Titan V2 embedding calls in three Regions; Nova Lite stays the answer model.
- Rule 9 strict: a denial is a stop.

Outcome and evidence: [phase report](phase-report.md), the reports in this folder, and
the [final report](../../../reports/final-report.md).
