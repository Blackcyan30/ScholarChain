# Module `entity-resolution`

## Purpose

Researcher and work identity resolution, including exact rules and scored features.
The owner is entity-resolution-engineer; documentation-engineer owns this file.

## Public API

The current API is described in the
[P05-T2+T3 attachment][api].
`ResolutionPolicy` evaluates a core `MatchCandidate` using a run, optional subject
evidence, and optional typed exact work evidence.
`ResolutionResult` exposes the decision, match path and `adjudicationEligible` flag.
Downstream adjudication must honor that flag.
The attachment's description of feature-only researcher acceptance is superseded by
the [P05-B3 isolation report][isolation].

## Done

The reported implementation provides normalization, exact identifier and conflict
rules, match features and a configuration-driven scoring policy.
Typed shared work keys and their policy evidence are supported.
The P05-B3 isolation preserves scores and exact identity paths while returning
`UNRESOLVED` and disabling adjudication for parked researcher acceptance cases.
The supported source scope was approved and committed at `ac0c387`.

## Not done

The adjudication port, batch outputs, review queue and evaluation harness are P05-T4
and P05-T5 work.
The live model adapter and cloud calls have not been implemented.
Hadoop-local J04 envelopes lack a shared core contract for direct batch consumption.

## Known issues

P05-B1 and P05-B3 are recorded in [Track 1 status](../../STATUS.md#parked).
Unapproved profile and mention exact evidence remains parked under P04-B6 to P04-B8.

## Dependencies

The sbt project is `entityResolution` and depends on `core`.
The supported policy uses the tracked core `ExactIdentifierKey` v1.
Untracked `ExactIndexEntry` and `ExactLinkEvidence` are outside that scope.
`packageJobs` packages it into `target/jobs/`.
Unit tests live under `tests/module-unit/entity-resolution/`.

[api]: ../../docs/agent-runs/phase-05/run-log.md
[isolation]: ../../docs/agent-runs/phase-05/run-log.md
