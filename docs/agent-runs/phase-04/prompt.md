# Phase 04 work orders

Verbatim, in the order they were given, then the orchestrator's task plan.

## 1. Resume order (human, Track 1, 2026-11-22)

```text
Resume Track 1 after a stop. Re-read the Track 1 section of STATUS.md and git log of
branch track-1, then continue the next open task under the AGENTS.md two-track rules.
Don't ask me anything; park blockers and keep going.
```

## 2. Phase 4 work order (spec, `docs/spec/assignment.md`)

The phase 4 work order is the section "Phase 4: implement raw ingestion and Hadoop
MapReduce" of the spec, with its gate, read together with "Detailed Hadoop
requirements".
Agents read those two sections there; they are not copied here.

## 3. Orchestrator task plan (Track 1, phases 4 and 5 share one gate)

Rules for every task:
- At most one task that runs sbt runs at a time in this worktree; tasks that run no sbt
  may run beside it.
- Each task ends with `sbt check` green when it changes source, a report in the inbox
  and the 8-line digest.
- After each COMPLETE task the orchestrator commits that task's files on `track-1`.
- Shared changes (`modules/core/**`, `build.sbt`, `project/**`, `datasets/**`, shared
  `tests/contracts/` files) are minimal and additive and are listed by
  documentation-engineer under "shared change" in the Track 1 section.

### Group 4A - contracts and build prerequisites

- P04-T1, domain-engineer.
  - Done means: Shared change, additive: `MatchCandidate` record (spec phase 4 job 5,
    entity linkage policy fields) at schema v1 with wire format, validation and a frozen
    golden JSON; plus only the records internal to phases 4 and 5 that no core record
    covers (for example a versioned reject record, an exact-identifier key record), each
    justified in the report; the DBLP record key pattern and OpenAlex leading-zero rule
    settled in core from the real DBLP key grammar and the samples (core known issue).
  - Check: `sbt check`.
- P04-T2, build-engineer.
  - Done means: `hadoop` gets a Test-scope Hadoop runtime (same `Versions.hadoop`) so
    LocalJobRunner or a mini-cluster runs real MapReduce jobs in
    `tests/module-unit/hadoop`; the hadoop job jar bundles the Scala 3 library and
    excludes Hadoop classes; `packageJobs` still green.
  - Check: `sbt check`, `sbt packageJobs`.
- P04-T3, dataset-engineer.
  - Done means: Carried items: manifest lines 307-309 no longer overstate the OpenAlex
    line-count check; `linkage_keys.py` prefix fold is Unicode-safe and matches the core
    rule; manifest DBLP key pattern and OpenAlex leading-zero rule match the rule P04-T1
    put in core.
  - Check: `datasets/scripts/validate-manifest.sh`,
    `datasets/scripts/selftest-validate-manifest.sh`.

Order: P04-T1 first; then P04-T2 and P04-T3 together.

### Group 4B - DBLP path

- P04-T4, test-engineer.
  - Done means: Cross-language test in `tests/contracts` that the core normalizers and
    `datasets/scripts/linkage_keys.py` agree on names, titles, DOIs and Unicode inputs
    (carried item).
  - Check: `sbt check`.
- P04-T5, hadoop-engineer.
  - Done means: J01 DblpExtractJob: an XML input format that never splits a top-level
    record across mappers; record types of the snapshot; key, title, ordered authors,
    year, venue, ee, url, type; valid WorkRecord and AuthorMention with provenance;
    versioned reject output; the required counters; run ID and snapshot in output paths;
    compressed intermediates; explicit partitioner; unit tests for entities, multiline
    titles, Unicode, missing optional fields, repeated authors and records near split
    boundaries; a LocalJobRunner test on `datasets/samples/dblp`; Q-DBLP-4 answered.
  - Check: `sbt check`.
- P04-T6, hadoop-engineer.
  - Done means: J07 PublicationTeamJob and J08 CoauthorPairExpansionJob: one team record
    per retained work, author-paper records keyed by mention and work ID, n*(n-1)/2
    unordered pairs per the core pair rule with work ID, year, position and provenance;
    oversize-team counter and policy; hand-checked tests for 1, 2, 3 and larger author
    lists; LocalJobRunner test.
  - Check: `sbt check`.

Order: P04-T4, then P04-T5, then P04-T6.

### Group 4C - sources, identity preparation, export

- P04-T7, hadoop-engineer.
  - Done means: J02 SourceNormalizeJob: one normalizer each for OpenAlex works, OpenAlex
    authors, Crossref and ORCID; source IDs, author IDs, affiliations, topics and work IDs
    kept; malformed and unsupported records to versioned reject outputs; tests on the
    samples.
  - Check: `sbt check`.
- P04-T8, hadoop-engineer.
  - Done means: J03 ExactIdentifierIndexJob and J04 ExactIdentifierJoinJob: normalized
    DOI, arXiv, ORCID, OpenAlex and Semantic Scholar keys; exact matches and exact
    conflicts as outputs; duplicate and conflict counters.
  - Check: `sbt check`.
- P04-T9, hadoop-engineer.
  - Done means: J05 BlockingKeyJob and J06 CandidateJoinJob: bounded blocks on names,
    initials, coauthor context, title, year, venue, affiliation and source; maximum block
    size, fallback keys, oversize counter and policy; deterministic features;
    MatchCandidate output.
  - Check: `sbt check`.
- P04-T10, hadoop-engineer.
  - Done means: J09 GraphCandidateExportJob; a local bounded pipeline driver that chains
    J01-J09 on the samples; two runs give equivalent logical output; a job contract
    document in `modules/hadoop/` covering every item of "Detailed Hadoop requirements"
    per job; the report gives the job graph, key-value contracts, partition counts,
    counters, rejects, output paths, maximum team size, largest pair expansion and largest
    block.
  - Check: `sbt check` and the local pipeline run.

Order: P04-T7, P04-T8, P04-T9, P04-T10.
The bounded EMR smoke-run script belongs to infra-engineer in phase 12 or 13.

### Group 4D - black-box tests and review

- P04-T11, test-engineer.
  - Done means: Adversarial XML, Unicode, missing-field, duplicate-ID, common-name and
    giant-team cases in `tests/adversarial` from the `hadoop` MODULE.md public API only;
    failures go through the black-box test loop.
  - Check: `sbt check`.
- P04-T12, code-reviewer (opus, pinned).
  - Done means: Phase 4 review against the phase 4 gate and "Detailed Hadoop
    requirements"; repair rounds until APPROVE (cap 5, then parked).
  - Check: review verdict.

The group 4C milestone updates `modules/hadoop/MODULE.md` (public API) before P04-T11.
Phase end: documentation-engineer files the reports and writes the phase report; the
orchestrator makes the phase-end checkpoint commit and starts phase 5 without stopping.
