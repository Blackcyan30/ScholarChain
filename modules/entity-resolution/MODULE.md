# Module `entity-resolution`

## Purpose

Researcher and work identity resolution, including exact rules and scored features.
The owner is entity-resolution-engineer; documentation-engineer owns this file.

## Public API

The committed baseline API is described in the
[P05-T2+T3 attachment][api].
`ResolutionPolicy` evaluates a core `MatchCandidate` using a run, optional subject
evidence, and optional typed exact work evidence.
`ResolutionResult` exposes the decision, match path and `adjudicationEligible` flag.
Downstream adjudication must honor that flag.
The attachment's description of feature-only researcher acceptance is superseded by
the [P05-B3 isolation report][isolation].

The following P05-T4 and P05-T5 API was approved in [review 06][review].
Its source and local evidence are indexed in the [phase 5 run log][batch-api].
All types below are in `scholarchain.entityresolution` unless otherwise specified.

### Adjudication

`AdjudicationPrompt(version: String, text: String)` requires nonempty values.
`AdjudicationPrompt.bundled` loads `adjudication-v1`.
Implement `AdjudicationPort.complete(prompt: AdjudicationPrompt, evidenceJson: String):
Either[String, String]` to supply a model transport.
The static prompt and JSON evidence are separate inputs; source text is untrusted data.

`new Adjudicator(prompt, modelVersion, port, cache)` requires a nonempty model version.
`resolve(policy: ResolutionPolicy, candidate: MatchCandidate, run: ResolutionRun,
evidence: Vector[SubjectEvidence], exactWork: ExactWorkEvidence =
ExactWorkEvidence.empty): Either[String, ResolutionResult]` scores current evidence
before any cache lookup or port call.
It requires unambiguous source works for both endpoints and rejects external author keys.
Only an eligible unresolved probabilistic work result in the configured band can call it.
P05-B3 excludes feature-only researcher acceptance and adjudication.
An abstention remains unresolved and records model and prompt provenance.
Transport or invalid reply failure preserves the deterministic decision and adds a reason.

The reply must echo `candidateId`, `sourceId` and `targetId` exactly.
It must contain exactly those IDs plus `outcome`, `citedFields`, `confidence` and
`reasonCodes`, with no duplicate keys and at most 4096 characters.
Confidence must be finite and between zero and one.
Citations must be distinct fields supplied in the request, and accept or reject must
cite at least one field.
Outcomes `accept`, `reject`, and `abstain` require respectively the single reason
`SAME_ENTITY`, `DISTINCT_ENTITIES`, and `INSUFFICIENT_EVIDENCE`.
Evidence fields are bound to the candidate's source records, and text is capped at
512 Unicode code points.
The request JSON contains `candidateId`, `sourceId`, `targetId`, `kind` and `fields`.
Fields can include bound left and right titles and names and up to 32 finite features.
These checks constrain replies; they do not prove a model will resist prompt injection.

`AdjudicationCache.inMemory(maxEntries: Int = 1024)` creates a bounded cache.
`AdjudicationKey.forRequest(request, promptVersion, modelVersion, policyVersion)`
combines an input hash with the three separate versions.
The hash binds the request JSON, candidate, selected source evidence, relevant exact
work keys and policy thresholds, including evidence not sent in the model JSON.
The adjudicator caches verified replies, including valid abstentions, but not failures.

### Batch and evaluation

`ResolutionBatch.run(policy: ResolutionPolicy, run: ResolutionRun,
works: Vector[WorkRecord], candidates: Vector[MatchCandidate],
workKeys: Vector[ExactIdentifierKey] = Vector.empty,
adjudicator: Option[Adjudicator] = None, adjudicationEnabled: Boolean = false):
Either[String, ResolutionBatchResult]` requires bound normalized work endpoints.
Enabling adjudication without an adjudicator returns an error.
`ResolutionBatchResult.predictions` contains one result per canonical pair, with
ordered candidate inputs; `reviewQueue` selects unresolved and conflict decisions.
Conflicts take precedence over merges, and unresolved exact claims over scored results.
Only identifiers embedded in bound author mentions are used for researcher matching.
`SubjectEvidence.identifiers` accepts work assertions only.
Embedded author identifiers remain supported on validated author slots.
Both CLI readers reconcile complete J06 candidate directories against run counters.
Explicit part files and completed zero-row candidate inputs remain supported.
Bare J06 job directories are rejected under P05-B7 isolation.
`ResolutionBatchMain` publishes outcome partitions, predictions, review queue, run
manifest and summary independently of gold cohort selection.
`GoldCandidatesMain` separately selects a cohort of 100 pairs per entity kind and
requires an output path, works input and at least one candidate input.

`GoldCandidates.select(works: Vector[WorkRecord], candidates: Vector[MatchCandidate],
perKind: Int): Either[String, Vector[GoldCandidate]]` chooses candidate pairs and
supplemental normalized-record audit pairs, which are not production matches.
In `scholarchain.entityresolution.evaluation`, construct
`GoldLabel(pair: PairKey, sameEntity: Boolean)`,
`EvaluationPrediction(pair: PairKey, outcome: MatchOutcome, path: PredictionPath,
score: Option[ScoreEvidence])`, and `Thresholds(reject: Double, accept: Double)`.
`GoldEvaluation.evaluate(labels: Vector[GoldLabel],
predictions: Vector[EvaluationPrediction], sweep: Vector[Thresholds]):
Either[String, EvaluationReport]` evaluates supplied labels independently.
It rejects duplicate pairs and score policy violations, including researcher
`canAccept` scores.
Its metrics retain missing predictions and report slices and threshold sensitivity.

## Done

The reported implementation provides normalization, exact identifier and conflict
rules, match features and a configuration-driven scoring policy.
Typed shared work keys and their policy evidence are supported.
The P05-B3 isolation preserves scores and exact identity paths while returning
`UNRESOLVED` and disabling adjudication for parked researcher acceptance cases.
The supported source scope was approved and committed at `ac0c387`.
The committed P05-T4 and P05-T5 baseline provides a local adjudication port, batch
outputs, review queue and offline evaluation harness. [Baseline evidence][batch-api].

## Not done

The live model adapter and cloud calls have not been implemented (P05-B4).
The checked-in candidate cohort remains unlabeled.
This checkpoint stages the separate 200-label evaluation Markdown as auditable evidence.
Entity candidate Scala and tests remain uncommitted and unaccepted.
See the [Phase 5 evidence addendum][phase5-evidence].

## Known issues

The candidate failed the review on P05-B7 after five repairs.
Both candidate CLIs reject a valid regular `export/candidates` beside `_SUCCESS`.
See the [reproduction][p05-b7] for the candidate finding.

## Dependencies

The sbt project is `entityResolution` and depends on `core`.
The committed policy consumes core `ExactIdentifierKey` v1.
Adoption of the committed `ExactIndexEntry` and `ExactLinkEvidence` contracts is
outside the baseline API.
`packageJobs` packages it into `target/jobs/`.
Unit tests live under `tests/module-unit/entity-resolution/`.

[api]: ../../docs/agent-runs/phase-05/run-log.md
[isolation]: ../../docs/agent-runs/phase-05/run-log.md
[batch-api]: ../../docs/agent-runs/phase-05/run-log.md
[review]: ../../docs/agent-runs/phase-05/review-06-report.md
[phase5-evidence]:
 ../../docs/agent-runs/phase-05/phase-report-codex-evidence-addendum.md
[p05-b7]: ../../docs/agent-runs/phase-05/run-log-codex-p05-b7.md
