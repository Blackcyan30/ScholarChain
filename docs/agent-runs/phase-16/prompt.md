# Phase 16 work order (reconstructed record)

This file is a reconstructed record, written on 2026-11-30 by documentation-engineer
at the orchestrator's request.
The orchestrator never saved the issued text as a file, so this is a summary and not
the verbatim work order.
It is built from the spec work order for Phase 16 in
[the assignment](../../spec/assignment.md), the evaluation scope in the Phase 14 gate
packet, `experiments/phase16-eval/README.md`, and the reports in this folder.

## Work order as issued

- Evaluate the system with separate measurements for every stage, with the
  experiment-engineer agent running the approved suite and documentation-engineer
  preparing results after the raw outputs are frozen.
- Groups: entity resolution; graph correctness; retrieval; answer quality; performance
  and cost; the agentic factory; reproducibility.
- Every table reads frozen raw inputs by path, refuses an input that differs from its
  seal, and is labelled "offline replay fixture" when built from fixtures.
- Cloud-dependent slots (ingestion, experiments D and E, cost) stay marked
  TODO(live) until the live window produced raw data; nothing is estimated in them.
- On 2026-11-30 the human asked for the Phase 16 evaluation to run on the offline
  replay first (usage above 25 percent), then to fill the live slots from the day's
  evidence.

Outcome: [reports in this folder](phase-report.md) and
[docs/evaluation.md](../../evaluation.md).
