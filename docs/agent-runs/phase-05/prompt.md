# Phase 05 work orders

Verbatim, in the order they were given, then the orchestrator's task plan.

## 1. Phase 5 work order (spec, `docs/spec/assignment.md`)

The phase 5 work order is the section "Phase 5: implement entity resolution" of the
spec, with its gate, read together with "Entity linkage policy".
Agents read those two sections there; they are not copied here.
Phases 4 and 5 share one gate (AGENTS.md, Two-track mode); the resume order is in
`docs/agent-runs/phase-04/prompt.md`.

## 2. Orchestrator task plan (Track 1)

The rules for every task are those of the phase 4 plan, section 3.

### Group 5A - analysis, exact rules, scoring

- P05-T1, spark-engineer.
  - Done means: Written analysis, no code and no build change: which Spark and Scala
    combination fits what exists (Scala 3.3 LTS core, Hadoop 3.4, EMR 7.x), cheapest
    correct first, with the evidence, the risks and what phase 6 must prove
    (PROJECT_MEMORY.md, Spark and Scala rule).
  - Check: report and its analysis file exist.
- P05-T2, entity-resolution-engineer.
  - Done means: Exact identifier rules for DOI, arXiv, ORCID, OpenAlex, Semantic Scholar
    and repository URL over the phase 4 J04 outputs; normalization for Unicode,
    punctuation, whitespace, title markup, initials, name order and DOI prefixes; conflict
    detection when authoritative IDs disagree, never a silent merge; MatchDecision outputs
    with every field of the linkage policy.
  - Check: `sbt check`.
- P05-T3, entity-resolution-engineer.
  - Done means: Feature functions (name similarity, initials, author order, coauthor
    overlap, affiliation, external IDs, title similarity, year distance, venue, citation
    neighborhood when available, source reliability) over phase 4 MatchCandidate records;
    a versioned scoring policy with separate ACCEPTED, REJECTED and UNRESOLVED thresholds
    in configuration.
  - Check: `sbt check`.

Order: P05-T1 beside P05-T2; then P05-T3.

### Group 5B - adjudication, outputs, evaluation harness

- P05-T4, entity-resolution-engineer.
  - Done means: LLM adjudication behind a port, only for the bounded UNRESOLVED band:
    strict JSON schema with accept, reject and abstain; versioned prompt in
    `src/main/resources`; a guard that rejects any identifier not in the candidates and
    never alters source records; a cache keyed by input hash, prompt, model and policy
    versions; the live model adapter and any cloud call stay behind a config switch, with
    a test-scope fake only.
  - Check: `sbt check`.
- P05-T5, entity-resolution-engineer.
  - Done means: A batch runner producing accepted, rejected, unresolved and conflict
    outputs from the phase 4 local pipeline outputs; a review queue; a gold-set candidate
    file of at least 200 pairs traceable to source records with empty human labels; an
    evaluation harness (precision, recall, F1, confusion matrix, coverage, per match path,
    error analysis, threshold sensitivity) proven on a test-scope labeled fixture;
    matching code never reads labels.
  - Check: `sbt check` and the local run.

Order: P05-T4, then P05-T5.
Human labeling of the gold set and any live LLM call are parked when reached.

### Group 5C - black-box tests, review, gate

- P05-T6, test-engineer.
  - Done means: Black-box cases from the `entity-resolution` MODULE.md public API:
    exact-ID conflicts never merge, the adjudicator can abstain, a manufactured
    identifier is rejected, prompt injection in names and titles, cache keys change with
    each version, Unicode.
  - Check: `sbt check`.
- P05-T7, code-reviewer (opus, pinned).
  - Done means: Phase 5 review against the phase 5 gate and the linkage policy, including
    no leakage from evaluation labels into matching; repair rounds until APPROVE (cap 5,
    then parked).
  - Check: review verdict.

The group 5B milestone updates `modules/entity-resolution/MODULE.md` before P05-T6.
Phase end: documentation-engineer files the reports, writes the phase report and the
gate packet `docs/agent-runs/phase-05/gate-packet.md`, and ends the Track 1 section with
`GATE: WAITING FOR HUMAN`; the orchestrator commits and stops.
