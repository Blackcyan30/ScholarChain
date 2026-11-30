# Evaluation

Methods, raw-result pointers, tables, uncertainty and threats to validity.
Only offline results exist at the time of writing.
Every cloud result is a TODO naming its run and the file it will come from.

## Entity resolution

- Method: 200 human-reviewed DBLP pairs (100 researcher, 100 work); replay of the
  scoring policy with zero model calls.
- Raw and derived evidence: [reviewed evaluation][gold].
- Results, as recorded there and in the [final report][fr]:

| Measure | Value |
| --- | --- |
| Researcher precision | 47/47 |
| Researcher recall | 47/51 |
| Researcher F1 | 0.9592 |
| Coverage | 47/100 |
| Work precision, recall, F1 | undefined (no positives, no accepted work predictions) |

- Uncertainty: one cohort, small counts; no confidence interval was computed.
- Threats: labels cover one dataset; 11 extra paper labels were waived by the human;
  live adjudication is unmeasured.

## Retrieval and answers

- Method: bounded runtime benchmark with a scripted model, eight fixtures.
- Evidence: [rag evaluation](../modules/rag/evaluation/README.md).
- Threat: scripted model, so answer quality and Bedrock behaviour are unmeasured.
- TODO(experiment E, retrieval modes): live tables and plots from
  `experiments/phase15-course/` raw results.

## Scale and elasticity (experiments A to F)

| Experiment | Question | Result |
| --- | --- | --- |
| A baseline | EMR time at 100k works | TODO(run ID, raw file under `experiments/`) |
| B burst | Scale-out and scale-in | TODO |
| C embedding backlog | Drain time at 2 workers | TODO |
| D query load | Latency at several concurrencies | TODO |
| E retrieval modes | Graph, vector, fused | TODO |
| F recovery | Retry and recovery times | TODO |

Experiment drafts: [experiments README](../experiments/phase15-course/README.md).
Method for each (workload, capacity records, clock sync) is in the
[handoff gates][gates].
Plots: TODO(derive from raw data; no plot exists yet).

## Local test counts

Recorded in the [final report][fr-local]: the clean `d0fb346` run passed 141 operations
tests and 1,471 Scala tests.
Replay one module:

```sh
source toolchain/env.sh
bash scripts/locked-check.sh 'core/test'
```

Observed on 2026-11-30: `Passed: Total 152, Failed 0, Errors 0, Passed 152`.

[gold]: ../modules/entity-resolution/evaluation/p05-b5-reviewed-evaluation.md
[fr]: ../reports/final-report.md#reviewed-entity-resolution-cohort
[fr-local]: ../reports/final-report.md#verified-local-results
[gates]: agent-runs/phase-14/offline-handoff.md#evidence-and-size-gates-before-phase-15
