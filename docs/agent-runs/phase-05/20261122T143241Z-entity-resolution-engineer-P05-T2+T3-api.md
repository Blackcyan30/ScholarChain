# P05-T2 and P05-T3 public API and validation

## Source and test inventory

Under `modules/entity-resolution/src/main/scala/scholarchain/entityresolution/`:

- `MatchEvidence.scala`
- `MatchFeatures.scala`
- `MatchNormalization.scala`
- `ResolutionPolicy.scala`

Under `tests/module-unit/entity-resolution/scholarchain/entityresolution/`:

- `ResolutionPolicySuite.scala`

## Policy API

- `ResolutionPolicy(config: EntityResolutionConfig)` validates the score bands.
- `evaluate(candidate, run, evidence, exactWork): Either[String, ResolutionResult]`
  takes a core `MatchCandidate`, `ResolutionRun(runId, decidedAt)`, optional
  `Vector[SubjectEvidence]`, and optional `ExactWorkEvidence` for the selected inputs.
- `ResolutionResult(decision, path, adjudicationEligible)` carries the validated core
  decision and its match path.
- `scoreOutcome(score)` and `inAdjudicationBand(score)` expose configuration semantics.
- `SubjectEvidence(work, metadata, citations, identifiers)` carries the relevant core
  `WorkRecord` and optional `SourceWorkMetadata`, cited work IDs and `ExactIdentifierKey`s.
- `ExactWorkEvidence.read(lines)` consumes shared v1 `ExactIdentifierKey` JSON lines.
  `fromKeys(keys)` accepts already decoded work assertions for the same bounded selection.
- `MatchNormalization.title`, `name`, `compatibleName` and `repositoryUrl` expose text
  normalization and persistent item URL handling.

The policy expects complete authoritative assertions for the selected subjects.
The caller pins the source selections to the upstream manifests and run context.
Shared work assertions can come from J03 index rows and J04 subject conflict rows.
The policy accepts a J04 exact block only when the same typed value is independently
bound on both sides and all available authoritative families are compatible.
Any observed contradiction in a single-valued ID family produces `CONFLICT` first.
The exact input and its alternate blocking candidate receive the same conflict checks.
The J04 `SubjectIndexEntry` and `ExactPairConflict` envelopes are Hadoop-local.
A batch adapter for those envelopes needs a shared contract or a bounded complete shared
assertion input with candidate selection before it can report conflict-only pairs.

Researcher inputs use the published work and a recomputed mention ID for each slot.
The source, native key, snapshot and stable subject must agree before an assertion
becomes authoritative.
The policy does not ingest deferred J04 mention keys or unapproved profile/assertion
records (P04-B6, P04-B7 and P04-B8).
Different slots on the same work require exact identity evidence for acceptance.
Matching a DBLP homonym suffix alone cannot establish identity.

Repository matching accepts explicit `REPOSITORY_URL` metadata for Zenodo, HAL and
Handle persistent item routes.
It normalizes supported route aliases and preserves item versions and case semantics.
Repository URLs may identify multiple deposits of a work and are not single-valued.

## Features and diagnostics

- Core Unicode folding, punctuation and whitespace normalization, title inline markup
  removal, explicit surname order, initials, and core external ID normalization.
- Work title, author overlap, researcher name, coauthor, affiliation and citation scores
  use Jaccard over normalized tokens, labels or stable IDs, as applicable.
- Author order is compatible aligned slots divided by the larger author sequence size.
- Exact bibliography requires equal normalized title, observed equal year and complete
  compatible author sequence with at least one full-name or exact identifier match.
- Initials and venue compatibility are binary.
- Year distance is absolute; year proximity is `1/(1+distance)`.
- Source reliability uses the lower of the fixed source priors.
  The priors are 1.0 for Crossref, arXiv and ORCID, 0.95 for DBLP, and 0.85 for
  OpenAlex and Semantic Scholar.
- External identifier evidence records agreement and conflict by family.
  Exact identifier agreement and conflict precede probabilistic features.
- J06 binary positives fill feature gaps; ambiguous J06 zeros remain in audit inputs.
  Researcher acceptance and adjudication eligibility require two bound mention records.

| Work feature | Weight | Researcher feature | Weight |
|---|---:|---|---:|
| Title similarity | 0.47 | Name similarity | 0.45 |
| Author order | 0.18 | Initials compatibility | 0.08 |
| Author overlap | 0.06 | Coauthor overlap | 0.20 |
| Year proximity | 0.15 | Affiliation compatibility | 0.12 |
| Venue compatibility | 0.04 | Citation overlap | 0.12 |
| Citation overlap | 0.08 | Source reliability | 0.03 |
| Source reliability | 0.02 | | |

The weighted observed features form the lower match score.
The upper score also includes all missing feature weights.
Acceptance requires the inclusive lower-score threshold and corroborating evidence.
Rejection requires the upper score to fall strictly below the rejection threshold.
Other cases remain unresolved, including sparse inputs.
Eligibility requires corroboration and an unresolved score in the configured LLM band.
No production thresholds or policy version are embedded in source.

## Tests and follow-up

The targeted suite passed 14 tests, with zero failures and ignores.
The full retry passed 940 tests with four pre-existing ignores.
Tests exercised all six required identifier classes, same-subject and alternate-family
disagreement, malformed provenance, stable URL checks, homonyms and score boundaries.
Gold evaluation and actual LLM validation are scheduled for P05-T4+T5.
