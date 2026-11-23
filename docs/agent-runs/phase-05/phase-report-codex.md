# Phase 5 Codex phase report

The [joint review](review-joint-codex-report.md) returned REQUEST_CHANGES.
The previously approved baseline remains recorded in the
[earlier report](phase-report.md).
The entity candidate code, tests and reviewed evaluation document remain uncommitted.
The [joint gate packet](gate-packet-codex.md) requests a decision after the repair cap.

## Gate evidence

The reviewer recorded PASS on all six evidence items below for their supported scope.

1. Exact conflicts do not silently merge in the supported path.
2. The offline model port can abstain.
3. Source traceability was verified for 400 DBLP endpoints.
4. The cohort contains 200 human labels.
5. Precision and recall are reported separately and are both undefined for papers.
6. Matching processes exclude evaluation labels.

See the [joint review](review-joint-codex-report.md) and [reviewed evaluation][gold].

## Measured and unmeasured results

For researchers, 47 of 47 acceptances were correct, with precision 100% and recall
47/51 (92.16%). The four misses were one pair without a candidate and three unresolved
pairs. For papers, all 100 labels were negative and there were zero accepts.
Paper precision, recall and F1 are undefined for this cohort.
The evaluation reused this reviewed cohort and provides no held-out results.
Any improvement from better blocking or stronger corroboration is a working hypothesis.
No such improvement enters the measured scores. [Reviewed evaluation][gold].

## Remaining gate finding

P05-B7 reached five repairs. Both explicit-file CLIs reject one valid regular file
named `export/candidates` beside `export/_SUCCESS`.
The classifier sends that file to the directory-only J06 reader.
The reviewer verified the case statically at `ResolutionBatchMain.scala:119`.
See the [reproduction and owner evidence](run-log-codex-p05-b7.md).

The paper supplement has 11 unfilled decisions. Live model validation is pending.
The [reviewed evaluation][gold] records the sample boundaries and offline replay.

[gold]: ../../../modules/entity-resolution/evaluation/p05-b5-reviewed-evaluation.md
