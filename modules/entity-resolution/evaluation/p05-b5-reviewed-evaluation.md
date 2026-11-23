# Phase 5 reviewed DBLP evaluation

## Cohort and provenance

Talha reviewed 200 unique pairs in `phase-05-gold-review.xlsx`.
The researcher sheet has 51 same and 49 distinct labels.
The paper sheet has 100 distinct labels.
The workbook, labeled JSONL and provenance map are in `~/Documents/ScholarChain-review/`.
The provenance map joins workbook sheet, row, compact pair ID and decision.
The labeled JSONL retains stable IDs, native DBLP keys, author positions, snapshot IDs,
producer run IDs and candidate IDs.

Read-only verification joined all 200 workbook decisions by the two native keys and
author positions and traced all 400 endpoints to J01 and the tracked DBLP sample XML.
The same check verified the 161 J06 candidate IDs across 72 predicted pairs.
The remaining 128 audited pairs were selected from normalized records and had no
prediction.
`GoldCandidatesMain` reproduced the checked-in unlabeled cohort byte for byte when
given the complete J06 job root.
A direct `candidates` selection with parent run markers, including `_SUCCESS`,
requires a complete J06 manifest, matching counters and matching row provenance.

| Input | SHA-256 |
| --- | --- |
| Reviewed XLSX | `2d3e519843d9b572d1f1866deaa0015de1b24ed2cba542738cdeaf997c654b62` |
| Labeled JSONL | `c655d9320c3b936ad1118ab1d8e163d9d48d8c7dbc6f87de0a5c7b9b551b2f36` |
| Provenance map | `ca428e65a74a9d626098789b582ae3b061d2c39a28c413df7aa7505c63da4553` |
| Cohort JSONL | `401ae56cb5191a53c591f54e8ba99bd6a9f453e1bf5eeae8ea27d51c7046fafe` |
| DBLP sample XML | `60070d172bf81e6afc44d8d1678e8a2ccb330a1713764cac1c21dca37c06a30f` |

## Policy and evaluation protocol

The counted evaluation uses fixed `er-bounded-v2` settings inherited from the earlier
local run: accept at 0.80, reject below 0.25 and adjudication band `[0.40, 0.70)`.
The bundled prompt is `adjudication-v1`.
The local CLI used zero model calls, so the run has no model or prompt invocation.
The repository’s offline adjudicator tests exercise strict reply validation and
abstention through a fake port.
All 13 observed work identifier conflicts entered the conflict output.

Work scoring uses title-token overlap, byline compatibility and overlap, year proximity,
venue equality, citation overlap and source reliability.
Researcher scoring uses name-token overlap, initials compatibility, coauthor overlap,
affiliation overlap, citation overlap and source reliability.
Coauthors are matched one to one by compatible authoritative identifiers or by a
unique compatible full name on each bound byline.
Conflicting identifiers override displayed name agreement.
The researcher policy requires separate bound publication contexts, compatible names,
unambiguous byline slots, overlapping coauthors and overlapping affiliations or
citations for scored acceptance or adjudication.
An identifier on a selected mention that recurs on an opposing coauthor excludes
that coauthor from overlap and blocks scored acceptance and adjudication.
The score records a lower bound from observed features and an upper bound that
includes available weight for missing observations.

`ResolutionBatchMain` reads normalized works, work keys and candidate rows.
Only the offline evaluator reads the gold label file, after predictions are written.
The calibration probe reuses these 200 pairs in a separate threshold sensitivity
invocation.
This is descriptive reuse of a previously reviewed cohort without a held-out split.
The sweep selected no threshold and changed no matching input or parameter.

## Counted metrics

Confusion entries are ordered as accept, reject, unresolved, conflict, no prediction.
Coverage counts accept or reject divided by labeled pairs in the slice.
Unresolved rate uses pairs with a prediction as the denominator.
Precision, recall and F1 use acceptance as the positive prediction.
Path-level recall is conditional on assignment to that path.
A dash means a zero denominator, and `No path` accounts for unpredicted pairs.

| Entity and path | Same | Distinct | Prec. | Recall | F1 | Cov. | Unres. |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: |
| Researcher, all | 47/0/3/0/1 | 0/0/2/0/47 | 1.0000 | .9216 | .9592 | .47 | .0962 |
| Researcher, exact ID | 47/0/0/0/0 | 0/0/0/0/0 | 1 | 1 | 1 | 1 | 0 |
| Researcher, bibliographic | 0/0/0/0/0 | 0/0/0/0/0 | - | - | - | - | - |
| Researcher, probabilistic | 0/0/3/0/0 | 0/0/2/0/0 | - | 0 | 0 | 0 | 1 |
| Researcher, LLM | 0/0/0/0/0 | 0/0/0/0/0 | - | - | - | - | - |
| Researcher, no path | 0/0/0/0/1 | 0/0/0/0/47 | - | 0 | 0 | 0 | - |
| Work, all | 0/0/0/0/0 | 0/0/7/13/80 | - | - | - | 0 | .35 |
| Work, exact ID | 0/0/0/0/0 | 0/0/0/13/0 | - | - | - | 0 | 0 |
| Work, bibliographic | 0/0/0/0/0 | 0/0/0/0/0 | - | - | - | - | - |
| Work, probabilistic | 0/0/0/0/0 | 0/0/7/0/0 | - | - | - | 0 | 1 |
| Work, LLM | 0/0/0/0/0 | 0/0/0/0/0 | - | - | - | - | - |
| Work, no path | 0/0/0/0/0 | 0/0/0/0/80 | - | - | - | 0 | - |

Work precision is undefined because there were no accepted work predictions.
Work recall and F1 are undefined because the sample had zero reviewed positive work
pairs and zero accepted work predictions.
The 11 separate paper supplement decisions are blank and were excluded.
They still need human labels plus source-bound inputs and predictions.
The DBLP cohort exercised no independent-context researcher acceptances.
Source-bound unit fixtures exercise that outcome and an eligible researcher model
reply that abstains.
Replaying the archived DBLP cohort after the coauthor and adjudication changes
reproduced all 72 feature vectors and both evaluation JSON outputs.
The wrong-slot repair replayed the same archive through its `candidates` partition.
It reproduced all 72 prediction rows and the 200-pair cohort byte for byte.
The counted and threshold-sensitivity evaluation outputs also matched.

## Observed errors

There were zero false positives and four false negatives.
The suffix after `#` is the zero-based author position in the native DBLP work.

| Workbook pair | DBLP endpoints | Result |
| --- | --- | --- |
| `R-db06b14fda1f4eef` | `conf/dac/ChenW97#1`, `conf/dac/LuoWH10#1` | No J06 pair |
| `R-f08e1a7e8b6c1fde` | `conf/dac/ChangJC12#2`, `conf/dac/HoCCC05#2` | Unresolved |
| `R-6d388b08cfd01aa3` | `conf/dac/ChangJC14#1`, `conf/dac/ChangJC12#1` | Unresolved |
| `R-11f9648bf245941f` | `conf/dac/ChangJC14#2`, `conf/dac/HoCCC05#2` | Unresolved |

The missed Wong pair has different displayed names and no J06 candidate.
The two unresolved Chang comparisons scored 0.5585 and the Jiang pair scored 0.7585.
All three lacked the corroboration required for automatic researcher acceptance.

## Calibration probe

The separate sweep replayed recorded score bounds and acceptance support at these
reject and accept settings.
Exact, conflict and no-prediction outcomes retain their counted evaluation treatment.

| Reject | Accept | Researcher P / R / F1 / coverage | Work P / R / F1 / coverage |
| ---: | ---: | --- | --- |
| .20 | .75 | 1.0000 / .9216 / .9592 / .47 | - / - / - / 0 |
| .25 | .80 | 1.0000 / .9216 / .9592 / .47 | - / - / - / 0 |
| .30 | .85 | 1.0000 / .9216 / .9592 / .47 | - / - / - / 0 |
| .45 | .90 | 1.0000 / .9216 / .9592 / .47 | - / - / - / 0 |

All four settings preserved the confusion rows and unresolved rates.
The 47 accepted links use exact ID evidence, and the remaining researcher candidates
lack the context required to accept.
The tested cutoffs did not cross a decision boundary for the seven scored work pairs.

## Reproduction

Use the completed Phase 4 archive under
`$TMPDIR/bounded-two-runs4869222295983233740/a/snapshot=dblp.sample/`.
Return to these run directories and use their named partitions.

| Job | Run ID suffix | Input path inside job |
| --- | --- | --- |
| `J01-dblp-extract` | `855eb05440f8ea4f7ba1397e1f0375eb` | `works` |
| `J03-exact-identifier-index` | `75f01a21f6da3dc965947fc7140b18e8` | `index` |
| `J06-candidate-join` | `571098062fb3b46eae7f1383cc2b07ec` | job root |

Source `toolchain/env.sh` before sbt.
Run `entityResolution/runMain scholarchain.entityresolution.ResolutionBatchMain` with
a new output directory, the following arguments, then the three selected inputs.

```text
p05-b357-review er-bounded-v2 0.80 0.25 0.40 0.70 2026-11-23T13:33:46Z
```

Run `entityResolution/runMain scholarchain.entityresolution.evaluation.GoldEvaluationMain`
with `p05-b5-gold-200.jsonl` and the batch output `predictions.jsonl`.
Repeat with `0.20:0.75 0.25:0.80 0.30:0.85 0.45:0.90` for the calibration probe.

The run `ad8dbcdda0e404ce4076772009c3f6f7` produced 72 distinct predictions from
161 rows, with 47 accepted, 12 unresolved and 13 conflicts.
Prediction SHA-256 is `c3dfc6844d76c999c94fdcb22263f6a27d6492268f009536a3cb19fc9ea51896`.
Full local command and output log:
`/tmp/scholarchain-p05-b357-review.R2cXyIK7/green-and-evaluation.log`.
Direct-partition replay log: `/tmp/scholarchain-p05-second.Px0yuK/replay.log`.
Replay after the parent success-marker repair:
`/tmp/scholarchain-p05-archive.gJk17w/replay.log`.
