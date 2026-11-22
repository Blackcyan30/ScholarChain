# Phase 03 report

Phase 03 (contracts, configuration and dataset manifests) is technically complete.
It awaits the human gate, which only the human writes.
The fourth review round approved the diff
([review-04-report.md](review-04-report.md)).

## Gate evidence

Each line is a spec gate item and the report that shows it.

- Provenance on every record: the reviewer found all 20 contract records carry a
  `Provenance`; `RunManifest` is the anchor and has none by design
  ([review-report.md](review-report.md)).
- Wire contract tests: 314 passed; core unit tests: 90
  ([review-04-report.md](review-04-report.md) for the 314;
  [step-R3a-domain-engineer-report.md](step-R3a-domain-engineer-report.md) for the 90).
- `sbt validateDatasets`: 183 checks, 0 failed; the validator self-test has 15 cases
  ([review-04-report.md](review-04-report.md)).
- No silent large fetches: every `--full` fetch is cloud-only
  (`--dest s3://${RAW_BUCKET}/...` with `SCHOLARCHAIN_CLOUD_JOB=1`), and the local cap is
  100 MiB per run
  ([step-05c-dataset-engineer-report.md](step-05c-dataset-engineer-report.md)).
  The round 1 MAJOR bug in the cap (`rm -rf` of the whole output directory) was
  repaired in R1.
- Pair ordering and time windows are tested
  ([review-report.md](review-report.md) checked these tests).
- The reviewer verified that no license, identifier, date or checksum was invented: each
  DBLP, OpenAlex, Crossref and ORCID value matched its cited source
  ([review-report.md](review-report.md)).

## Contracts by reference

The definitions live in [modules/core/MODULE.md](../../../modules/core/MODULE.md), not
here:
- stable ID formulas, in "Stable ID formulas";
- the pair rule, in "Pair canonicalization rule";
- config precedence, in "Configuration precedence";
- schema versions, in "Schema versions" (all 21 record types and the config at version 1).

## Human decisions of 2026-11-21

- The Mac is the build host.
- The six dataset questions are resolved (manifest `resolved_questions`).
- The wire number rule is strict.
- Fix N1 to N3 after round 3 (round 4 closed them).
- code-reviewer is read-only.
- Least-cost iron rule.
- No big data on the dev machine.

## Review history

- Round 1 ([review-report.md](review-report.md)): REQUEST_CHANGES, 7 findings, one MAJOR
  (`enforce_local_cap` ran `rm -rf` on the whole output directory) and six MINOR.
  Repairs: [R1](step-R1-dataset-engineer-report.md) and
  [R1b](step-R1b-domain-engineer-report.md).
- Round 2 ([review-02-report.md](review-02-report.md)): REQUEST_CHANGES.
  Repairs: [R2a](step-R2a-domain-engineer-report.md) and
  [R2b](step-R2b-dataset-engineer-report.md).
- Round 3 ([review-03-report.md](review-03-report.md)): F2 and F5 closed; N1 to N3 minor
  findings opened.
  The human decided to fix them.
  Repairs: [R3a](step-R3a-domain-engineer-report.md) and
  [R3b](step-R3b-dataset-engineer-report.md).
- Round 4 ([review-04-report.md](review-04-report.md)): APPROVE, N1 to N3 closed.
  All findings closed by round 4.
- The round 4 report header names sonnet at medium effort for code-reviewer, a high-tier
  role (see the run log).

## Carried items

- Minor, dataset-engineer: `datasets/scripts/linkage_keys.py` lines 119, 123 and 126 fold
  prefixes with `str.lower()` and `upper()`, so a Unicode look-alike (for example
  U+212A) can pass in Python where core returns Left.
- Minor, dataset-engineer: manifest lines 307-309 overstate the OpenAlex check; only the
  manual command at line 391 compares a part's line count to `record_count`.
- Suggested for test-engineer early in phase 4: no test checks that the Python and core
  normalizers agree.
- Unresolved dataset questions stay open in the manifest (nine at the group B milestone).
- Q-DBLP-4 for hadoop-engineer.
- Untouched: Spark Scala 2.12 versus 2.13 for EMR 7.x (decide before phase 6, with cost
  sign-off), Docker unverified on the Mac, `tests/build/check-contract.sh` outside
  `sbt check`, and the factory follow-ups (guard-dangerous false positives, the
  `(^|/)secrets/` pre-commit block, stale lines in `docs/agents.md`, the Opus floor for
  `.gitkeep` tasks).

## Pending ratification

- The P03-F1 factory amendment, report
  [factory-amendment-followup-report.md](factory-amendment-followup-report.md).
  The diff is in the session scratchpad, outside the repository:
  `/private/tmp/claude-501/-Users-talha-dev-ScholarChain/e1c09807-809d-4d6b-8a4b-58d23b7fe29a/scratchpad/P03-F1.diff`
- Claude Code's own subagent instructions discourage writing report `.md` files.
  Before ratifying, test quickly that an agent still writes its report to the inbox
  under the new rule.

## Process notes

- The old capture hook saved only stubs all phase; the full reports were recovered from
  the SubagentHandback payloads in the transcripts (see the run log).
- The classifier once denied an inbox move (T8b); it succeeded in T10.
- Versions used: [versions.md](versions.md).

## Reports

| Step | Agent | STATUS | File |
|---|---|---|---|
| - | orchestrator | COMPLETE (prompt saved verbatim) | [prompt.md](prompt.md) |
| 1 (T1) | documentation-engineer | COMPLETE | [step-01-documentation-engineer-report.md](step-01-documentation-engineer-report.md) |
| 1b (T1b) | documentation-engineer | COMPLETE | [step-01b-documentation-engineer-report.md](step-01b-documentation-engineer-report.md) |
| 2 (T0a) | toolchain-engineer | COMPLETE | [step-02-toolchain-engineer-report.md](step-02-toolchain-engineer-report.md) |
| 2 (T2) | dataset-engineer | COMPLETE | [step-02-dataset-engineer-report.md](step-02-dataset-engineer-report.md) |
| 3 (T0b) | build-engineer | COMPLETE | [step-03-build-engineer-report.md](step-03-build-engineer-report.md) |
| 4 (T3) | domain-engineer | BLOCKED-ON build-engineer (Typesafe Config) | [step-04-domain-engineer-report-full.md](step-04-domain-engineer-report-full.md) (stub: [step-04-domain-engineer-report.md](step-04-domain-engineer-report.md)) |
| 4 (T4) | documentation-engineer | COMPLETE | [step-04-documentation-engineer-report.md](step-04-documentation-engineer-report.md) |
| 5a (T5a) | dataset-engineer | BLOCKED-ON (items 1, 3, 4 done; item 2 not adopted) | [step-05a-dataset-engineer-report.md](step-05a-dataset-engineer-report.md) |
| 5b (T5b) | dataset-engineer | COMPLETE | [step-05b-dataset-engineer-report.md](step-05b-dataset-engineer-report.md) |
| 5c (T5c) | dataset-engineer | COMPLETE | [step-05c-dataset-engineer-report.md](step-05c-dataset-engineer-report.md) |
| 6 (T6) | build-engineer | COMPLETE | [step-06-build-engineer-report.md](step-06-build-engineer-report.md) |
| 7 (T7) | dependency-updater | COMPLETE (Typesafe Config 1.4.10) | [step-07-dependency-updater-report.md](step-07-dependency-updater-report.md) |
| 8 (T8) | domain-engineer | COMPLETE | [step-08-domain-engineer-report.md](step-08-domain-engineer-report.md) |
| 8b (T8b) | documentation-engineer | BLOCKED-ON (inbox move denied then; resolved in T10) | [step-08b-documentation-engineer-report.md](step-08b-documentation-engineer-report.md) |
| 9 (T9) | test-engineer | COMPLETE | [step-09-test-engineer-report.md](step-09-test-engineer-report.md) |
| 9r (T9r) | code-reviewer | COMPLETE (fairness verdict) | [review-fairness-01.md](review-fairness-01.md) |
| 9b (T9b) | test-engineer | COMPLETE | [step-09b-test-engineer-report.md](step-09b-test-engineer-report.md) |
| 9c (T9c) | documentation-engineer | COMPLETE | [step-09c-documentation-engineer-report.md](step-09c-documentation-engineer-report.md) |
| 9d (T9d) | domain-engineer | COMPLETE | [step-09d-domain-engineer-report.md](step-09d-domain-engineer-report.md) |
| F1 (P03-F1) | factory-engineer | BLOCKED-ON (first report, amendment drafted) | [factory-amendment-report.md](factory-amendment-report.md) |
| F1 follow-up | factory-engineer | COMPLETE (pending human ratification) | [factory-amendment-followup-report.md](factory-amendment-followup-report.md) |
| 10 (T10) | documentation-engineer | COMPLETE | [step-10-documentation-engineer-report.md](step-10-documentation-engineer-report.md) |
| 11 (T11) | code-reviewer | COMPLETE (REQUEST_CHANGES, 7 findings, 1 MAJOR) | [review-report.md](review-report.md) |
| R1 | dataset-engineer | COMPLETE (findings 1-5, 7) | [step-R1-dataset-engineer-report.md](step-R1-dataset-engineer-report.md) |
| R1b | domain-engineer | COMPLETE (finding 6) | [step-R1b-domain-engineer-report.md](step-R1b-domain-engineer-report.md) |
| 11b (T11b) | code-reviewer | COMPLETE (round 2, REQUEST_CHANGES) | [review-02-report.md](review-02-report.md) |
| R2a | domain-engineer | COMPLETE | [step-R2a-domain-engineer-report.md](step-R2a-domain-engineer-report.md) |
| R2b | dataset-engineer | COMPLETE | [step-R2b-dataset-engineer-report.md](step-R2b-dataset-engineer-report.md) |
| 11c (T11c) | code-reviewer | COMPLETE (round 3, REQUEST_CHANGES, N1-N3 minor) | [review-03-report.md](review-03-report.md) |
| R3a | domain-engineer | COMPLETE (N1) | [step-R3a-domain-engineer-report.md](step-R3a-domain-engineer-report.md) |
| R3b | dataset-engineer | COMPLETE (N2, N3) | [step-R3b-dataset-engineer-report.md](step-R3b-dataset-engineer-report.md) |
| 11d (T11d) | code-reviewer | COMPLETE (round 4, APPROVE) | [review-04-report.md](review-04-report.md) |
| 12 (T12) | documentation-engineer | COMPLETE | [step-12-documentation-engineer-report.md](step-12-documentation-engineer-report.md) |
