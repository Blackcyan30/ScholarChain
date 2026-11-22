# P05-T4 and P05-T5 APIs and validation

## Files created

Under `modules/entity-resolution/src/main/scala/scholarchain/entityresolution/`:

- `Adjudication.scala`
- `GoldCandidates.scala`
- `ResolutionBatch.scala`
- `ResolutionBatchMain.scala`
- `evaluation/GoldEvaluation.scala`

Under `modules/entity-resolution/src/main/resources/scholarchain/entityresolution/`:

- `adjudication-v1.txt`
- `adjudication-v1.schema.json`

Under `tests/module-unit/entity-resolution/scholarchain/entityresolution/`:

- `AdjudicationSuite.scala`
- `BatchFixtures.scala`
- `GoldEvaluationSuite.scala`
- `ResolutionBatchSuite.scala`

Gold artifact: `modules/entity-resolution/evaluation/dblp-sample-gold-candidates.jsonl`.

## Public API for module notes and black-box tests

- `AdjudicationPrompt.bundled` loads prompt `adjudication-v1`.
- `AdjudicationPort.complete(prompt, evidenceJson): Either[String, String]` receives
  policy-scoped evidence JSON separately from the static prompt.
- `AdjudicationCache.inMemory(maxEntries = 1024)` is bounded and retains valid replies.
- `Adjudicator(prompt, modelVersion, port, cache)` exposes
  `resolve(policy, candidate, result, evidence): ResolutionResult`.
  It requires the actual eligibility flag and the configured LLM band.
  It preserves the source and target, validates echoed IDs and cited field names, and
  records valid abstentions as unresolved with model and prompt provenance.
  Malformed or failed responses preserve the deterministic decision.
- `AdjudicationReply.read(raw, request)` enforces JSON types, required keys, duplicate
  rejection, endpoint binding, cited fields, outcome-specific reasons and confidence.
- `AdjudicationKey.forRequest(request, promptVersion, modelVersion, policyVersion)` uses
  exact UTF-8 request bytes hashed with SHA-256, with each version stored separately.
- `ResolutionBatch.run(policy, run, works, candidates, workKeys, adjudicator,
  adjudicationEnabled)` returns `Either[String, ResolutionBatchResult]`.
  It keeps one decision per canonical pair and retains the ordered candidate inputs.
  Conflicts take precedence over merges, and an unresolved exact claim takes precedence
  over a probabilistic result.
  `reviewQueue` contains unresolved and conflict results.
  A model port requires explicit enablement.
  Researcher matching uses only identifiers embedded in bound author mentions.
- `GoldCandidates.select(works, candidates, perKind)` prioritizes distinct pipeline
  pairs and supplements them via stable hash ordering over normalized source endpoints.
  Supplemental pairs stay outside production matching and are flagged as such.
- `GoldEvaluation.evaluate(labels, predictions, sweep)` consumes explicit pair labels,
  serialized predictions, and reject/accept threshold pairs.
  The batch reads only normalized works, work keys and candidates.

## Reproduction

Use `source toolchain/env.sh` before sbt.
The archived Phase 4 source is in `bounded-two-runs4869222295983233740/a` under
`TMPDIR`, within `snapshot=dblp.sample`.
Only completed partition folders from the recorded independent jobs are used.

| Input | Upstream run | Selected partition |
| --- | --- | --- |
| J01 | `855eb05440f8ea4f7ba1397e1f0375eb` | `J01-dblp-extract/works` |
| J03 | `75f01a21f6da3dc965947fc7140b18e8` | `J03-exact-identifier-index/index` |
| J06 | `571098062fb3b46eae7f1383cc2b07ec` | `J06-candidate-join/candidates` |

Invoke `entityResolution/runMain scholarchain.entityresolution.ResolutionBatchMain`
with these positional arguments in order:

1. A new output directory.
2. `p05-t4-t5-bounded-v1 er-bounded-v1 0.80 0.25 0.40 0.70 2026-11-22T15:05:00Z`.
3. The full paths to the three partitions above, in the same order.

The runner takes work, exact work key and candidate selections pinned by the caller.
Use `-` for the exact key argument only when there are no additional assertions.
Completed upstream manifest IDs, source provenance and the selected input digest
anchor the batch manifest.
The run has policy `er-bounded-v1`, accept threshold 0.80, reject threshold 0.25, and
LLM band [0.40, 0.70).
The prompt version is `adjudication-v1`; the local model version is absent.
The programmatic test uses `test-model` and a fake port.

The observed directories are `/tmp/scholarchain-p05-t4-t5-20261122-verified-a` and
`/tmp/scholarchain-p05-t4-t5-20261122-verified-b`.
Both contain all four outcome JSONL files, `predictions.jsonl`, `review-queue.jsonl`,
`gold-candidates.jsonl`, `run-manifest.json`, and `summary.json`.
`diff -qr` verified all nine files byte for byte.
Run ID: `run:5a9bf3c8eb642913a336b5ea7f2653e7`.
The full validation log is `/tmp/scholarchain-p05-t4-t5-20261122-final.log`.

## Observed results and gold status

24 J01 works embed 59 source author mentions.
19 work assertions were read from versioned J03 rows.
36 author assertions were counted as deferred and never used to score identities.
161 J06 candidate rows represent 72 distinct pairs.
The historical J04 match and pair-conflict partitions contained zero rows.

| Entity kind | Path | Accepted | Rejected | Unresolved | Conflict |
| --- | --- | ---: | ---: | ---: | ---: |
| Researcher | Exact ID | 47 | 0 | 0 | 0 |
| Researcher | Probabilistic | 0 | 0 | 5 | 0 |
| Work | Exact ID | 0 | 0 | 0 | 13 |
| Work | Probabilistic | 0 | 0 | 7 | 0 |

Unresolved rates are 5/52 (9.6%) for researchers, 7/20 (35%) for works, and 12/72
(16.7%) overall.
No pair was eligible for adjudication in this run and no calls were made.
The review queue holds 25 records, including the `CONFLICT_DOI` decision for
`conf/dac/2016` and `conf/dac/2021` and the parked researcher decision for
`conf/dac/TsengLHS15` and `conf/dac/TsengLLHS16`.
These are decisions awaiting labels, not proven errors.

The cohort contains 100 researcher pairs (52 pipeline, 48 supplemental) and 100 work
pairs (20 pipeline, 80 supplemental).
All 400 endpoints were matched back to the actual J01 ID, native key, snapshot and
author slot where applicable.
Its SHA-256 is `401ae56cb5191a53c591f54e8ba99bd6a9f453e1bf5eeae8ea27d51c7046fafe`.

Invoke
`entityResolution/runMain scholarchain.entityresolution.evaluation.GoldEvaluationMain`
with the gold JSONL path, prediction JSONL path and optional `reject:accept` pairs.
The real cohort run used `0.25:0.80 0.20:0.75` and reported 200 pending labels.
Human labels are JSON booleans in the review copy.
There is no real confusion matrix, precision, recall, F1, error sample, or sensitivity
estimate until those labels exist.

## Labeled test fixture

Fixture precision is accepted matches divided by all accepts.
Recall counts every nonaccepted labeled match as a false negative, including absent
predictions.
Coverage counts final accept and reject decisions over all labeled pairs.
The unresolved rate divides emitted unresolved decisions by emitted predictions.
Confusion matrices retain the separate `NO_PREDICTION` column.
Sensitivity freezes exact and deterministic outcomes and reclassifies the lower and
upper scores of probabilistic and LLM paths without using model responses.
The researcher acceptance bypass is disabled for every tested threshold.

| Slice | Labels | Precision | Recall | F1 | Coverage |
| --- | ---: | ---: | ---: | ---: | ---: |
| Work | 5 | 0.50 | 0.33 | 0.40 | 0.40 |
| Researcher | 1 | unavailable | unavailable | unavailable | 1.00 |
| Exact ID | 2 | 1.00 | 1.00 | 1.00 | 0.50 |
| Deterministic bibliography | 0 | unavailable | unavailable | unavailable | unavailable |
| Probabilistic | 2 | 0.00 | unavailable | 0.00 | 1.00 |
| LLM adjudicated | 1 | unavailable | 0.00 | 0.00 | 0.00 |

In the work fixture one positive is accepted, one abstains and one has no prediction.
One negative is accepted and one is in conflict.
The researcher fixture has one negative, correctly rejected.
The error examples are the false-positive pair `a2/b2` and false-negative pairs
`a3/b3` and `a5/b5`; there are fewer than ten of either.
Tests additionally exercise deterministic bibliographic acceptance, all four batch
partitions, strict JSON and input binding, cache version changes, and a fake abstention.
P05-B1 keeps Hadoop-local pair-conflict envelopes and conflict-only enumeration parked.
P05-B3 keeps feature-only researcher acceptance and adjudication parked.
