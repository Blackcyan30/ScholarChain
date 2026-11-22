# ScholarChain status

## Shared

- Phase 03 is ratified at 542da44; the gate is recorded in f5733a7
  ([gate](docs/agent-runs/phase-03/human-gate.md),
  [report](docs/agent-runs/phase-03/phase-report.md)).
- The P04-F1 two-track amendment (`AGENTS.md`, "Two-track mode") is committed at
  3310852.
- Two tracks run until phase 10, then one orchestrator again; `main` is the merge point
  and only the human changes it.
- Constraints:
  - No AWS and nothing that costs money without the human's sign-off; budget $25.
  - sbt and every check run on the Mac after `source toolchain/env.sh`.
  - uPickle is the only JSON library; core code imports it through `StrictJson`.
  - Module owners never edit the build.
  - No big data on the dev machine; every `--full` fetch is cloud-only.
- Contracts: [modules/core/MODULE.md](modules/core/MODULE.md).
- Carried, not track-specific:
  - `tests/build/check-contract.sh` is not in `sbt check` (about one minute).
  - Docker is not installed on the Mac, so `dockerLocal` is unverified.
  - Factory follow-ups: guard-dangerous false positives, the `(^|/)secrets/`
    pre-commit block, stale lines in `docs/agents.md`, the Opus floor for `.gitkeep`
    tasks.
- BLOCKED-ON: none.

## Track 1

- Codex, `~/dev/ScholarChain-t1`, branch `track-1`.
- Phases 4 and 5 run with one gate at the end of phase 5, then phases 6 and 12.
- Done means and checks of every task live in
  [phase 4](docs/agent-runs/phase-04/prompt.md) (section 3) and
  [phase 5](docs/agent-runs/phase-05/prompt.md) (section 2).
- Groups 4A and 4B are done ([run log](docs/agent-runs/phase-04/run-log.md)).
  4A: plan 4670fae, T1 79ccb65, T3 1b9ba71, T2 a73f4a2.
  4B: T4 974d810, T5 ab8ccda, T5a 86d055a, T6 5343202, T6a-T6c be44900, T6d 507ef84.
  Group 4C supported paths are checkpointed; the parked items are listed below.
- Human decisions, 2026-11-22, to include in the phase 5 gate packet:
  - D1: The Claude Code usage cutoff permits this mid-group switch to Codex.
    The fixed-harness rule is waived for this switch; ratify its wording at the
    phase 4 and 5 gate.
    A switch back may occur only at a group boundary.
  - D2: Unfinished reviews of Claude-authored tasks use a fresh high-effort Codex
    reviewer as an exception to same-harness review.
  - D3: P04-T10a (hadoop-engineer), before T11 and T12, fixes priority H1 in J08.
    Expand all teams of at least two using streaming pairs; the oversize threshold is
    for reporting and counters only, and each pair retains its team size.
    Test exact n*(n-1)/2 counts for teams of 1, 2, 3, larger, and above threshold.
    Phase 6 Spark preserves exact jointPublicationCount and separately adds and
    documents per-paper 1/(n-1) fractional weight for communities and bridges.
    Phase 6 verifies hand-checked counts and weights.
    P04-T12's supported repair was approved at `12b40d4`.
  - D4: Repair only blocker or major spec-gate, graded-requirement, correctness,
    provenance, idempotency, or security findings.
    Report minor findings and nits for phase 11; re-review open blocker and major
    findings and repair-scope regressions only, and park a second occurrence.
  - D5: From the next task, merge coherent remaining group tasks by owner, with
    around four jobs or components at most per order, preserving every task ID.
    Each merged order gets its own `sbt check`, fresh code-reviewer and commit.
    Keep repairs in the same task and owner, without new lettered repair tasks.
    Allow one addendum per report; put later evidence in the next task report.
    Work orders cite earlier reports by path without restating them.
    Committed work remains and already dispatched work finishes as-is.
- Phase 4:
  - 4B (done): T4 test-engineer, normalizer agreement; T5 J01; T5a dataset-engineer,
    Q-DBLP-4; T6 J07 and J08; T6a domain-engineer, v2 records; T6b hadoop-engineer,
    J07 and J08 to v2; T6c test-engineer, version-aware contracts; T6d hadoop-engineer,
    flaky test.
  - 4C: P04-T7 J02 is paused, with uncommitted files named in
    [its report](docs/agent-runs/phase-04/20261122T114831Z-hadoop-engineer-P04-T7.md).
    P04-T10a H1 is complete at `e9344bc`: 501 authors yielded 125,250 pairs.
    P04-T8+T9 supported work-link and candidate paths are committed at `71b00e3`.
    Standalone J09 is committed at `33a6ea2`.
    The uncommitted local driver and its end-to-end test path are parked under
    P04-B9 and P04-B10.
    Two sample comparisons remain in
    [P04-T10 evidence](docs/agent-runs/phase-04/20261122T125741Z-hadoop-engineer-P04-T10-evidence.md).
    The J02-dependent full pipeline run is parked.
  - 4D: T11 build prerequisite `698f85a` and adversarial tests `f84fc59` are committed.
    T12's supported repair `12b40d4` was approved in
    [review 17](docs/agent-runs/phase-04/review-17-report.md).
    The [phase report](docs/agent-runs/phase-04/phase-report.md) records remaining parks.
    The full Phase 4 gate remains incomplete.
- Phase 5:
  - 5A supported scope is done: P05-T1 `e3b8cbd`, P05-T2+T3 `ac0c387`.
    See the [run log](docs/agent-runs/phase-05/run-log.md) and parks below.
    Spark's analysis is a recommendation pending runtime proof.
  - 5B supported scope is done at `56be269`, approved in
    [review 06](docs/agent-runs/phase-05/review-06-report.md).
  - 5C supported scope is approved in [review 10](docs/agent-runs/phase-05/review-10-report.md)
    and committed at `1ef9eda`.
    Human ratification is pending and the full gates remain incomplete.
  - Previously parked Hadoop and core files remain uncommitted; see `git status --short`.
- Carried items it owns:
  - Nine dataset questions stay unresolved in the manifest.
  - Spark Scala 2.12 vs 2.13 for EMR 7.x: analysis in P05-T1, settled in phase 6,
    cheapest correct first, with cost sign-off.
- Open items:
  - Full DBLP input must be decompressed before J01, as `.gz` is refused
    (infra-engineer, phase 12 or 13).
  - J01 does not read `www` person records, so `dblp_person_key` needs a reader later
    (Q-DBLP-2).
  - The J01 job-level split test uses 1500 and 301 byte splits; split sizes 1-600 are
    covered by the record reader suite.
  - Phase 5: DBLP's disambiguated author names (homonym suffix such as " 0001") are a
    candidate exact identity rule for P05-T2.
    Today an author with no ORCID is its own provisional researcher on each paper.
  - Two hook denials in P04-T4 (an awk count; `rm` of /tmp/p04t4probe, still there)
    are known guard false positives (factory follow-up).
  - slf4j NOP warning on the hadoop test classpath (minor, build-engineer).
  - J01 LocalJobRunner setup remains intermittently failing, as recorded in P04-B11.

### Shared changes

- Earlier groups: see [status history](docs/agent-runs/phase-04/status-history.md).
- P04-T5a (86d055a): `datasets/` manifest, Q-DBLP-4 moved to resolved.
- P04-T6a (be44900): `modules/core` records `CoauthorPairCandidate` and
  `PublicationTeam` at schema v2, plus a version-aware fixture lookup in
  `tests/contracts`.
- Source observation and affiliation contracts: `da3c4ae`, `e6ed5ba`, `63953f5`.
- Pair-candidate v3 with team size: `2a7e626`.
- P04-T11 Test-only Hadoop client API and runtime dependencies in `build.sbt`:
  `698f85a`; [build report](docs/agent-runs/phase-04/20261122T133007Z-build-engineer-P04-T11.md).
- P05-T2+T3 uses the tracked core `ExactIdentifierKey` v1.
  Untracked `ExactIndexEntry` and `ExactLinkEvidence` are outside its supported scope.

### Parked

- P05-B7, entity-resolution-engineer: bare J06 job-directory input is set aside.
  The repeated CLI data-drop risk is in
  [review 09](docs/agent-runs/phase-05/review-09-report.md).
  Validated `/candidates` directories and explicit files remain supported.
  Isolation rejects bare directories in both CLIs, as [review 10](docs/agent-runs/phase-05/review-10-report.md)
  records.
  Unpark after implementing complete job-directory input and independent review.
- P05-B6, factory-engineer: the historical report edit was denied and remains untouched.
  Source and checkpoint evidence are separate; unpark through authorized guard review.
  Verbatim denial:
  ```text
  docs/agent-runs/inbox/20261122T152405Z-documentation-engineer-P05-M5B.md is append-only for documentation-engineer: write a new file, never edit or delete an existing one.
  ```
- P05-B4, entity-resolution-engineer: live model adapter and validation are pending.
  Local batch made zero model calls; unpark after live-model authorization and setup.
  Evidence: [review 06](docs/agent-runs/phase-05/review-06-report.md).
- P05-B5, human: label the 200 genuine gold pairs, all currently null.
  Actual quality metrics are unavailable until labeling; fixture metrics are test-only.
  Unpark with human labels, then run independent evaluation.
  Evidence: [review 06](docs/agent-runs/phase-05/review-06-report.md).
- P05-B1, domain-engineer: J04's `SubjectIndexEntry` and `ExactPairConflict`
  envelopes are Hadoop-local and lack a shared core contract.
  Direct batch consumption and conflict-only pair enumeration are set aside.
  Typed shared work keys and policy evidence remain supported.
  Unpark with a reviewed shared contract or bounded complete shared assertions and
  candidate selection, as described in the
  [API report](docs/agent-runs/phase-05/20261122T143241Z-entity-resolution-engineer-P05-T2+T3-api.md).
- P05-B2, factory-engineer: an optional Spark review diagnostic was denied.
  The diagnostic is set aside with no retry or workaround.
  Unpark through an authorized factory review of the guard.
  Verbatim denial:
  ```text
  Blocked by guard-ownership hook: this command cannot be checked (a command word from a variable or substitution, a shell alias, xargs or unparsable quoting); run the plain command in your own worktree (AGENTS.md, hard rule 8 and Two-track mode; docs/agents.md section 4, two-track amendment). A denied action is a stop (AGENTS.md, Hard rules): report BLOCKED-ON with this message verbatim and stop; never reach the same result through another tool (a shell redirect, tee, cp, mv, a script or another agent).
  ```
- P05-B3, entity-resolution-engineer: the probabilistic researcher false merge
  recurred in [review 02](docs/agent-runs/phase-05/review-02-report.md).
  Feature-only researcher acceptance and adjudication are set aside; scores and exact
  identity paths remain supported, per the
  [isolation report](docs/agent-runs/phase-05/20261122T144620Z-entity-resolution-engineer-P05-T2+T3.md).
  Unpark after validated same-publication binding and a fresh review.
- P04-B1, factory-engineer: the optional read-only active Git hook-path diagnostic
  was denied; normal checks and commits are not set aside.
  Unpark if needed by human inspection or ratification of a read-only guard distinction.
  Verbatim denial:
  ```text
  Command blocked by PreToolUse hook: Blocked by guard-dangerous hook: the command matches forbidden pattern 'core.hooksPath'. Agents never run this. If it is really needed, a human runs it manually; the approved paths are in docs/agents.md section 6..
  ```
- P04-B2, hadoop-engineer: compressed ORCID input is parked under D4.
  Plain one-file-per-profile XML remains usable.
  Unpark after a verified versioned reject regression for a corrupt CRC and a check
  that distinguishes storage I/O failures.
  Verbatim evidence from [review 02](docs/agent-runs/phase-04/review-02-report.md):
  "Flip one bit in an ORCID gzip trailer CRC.
  Hadoop 3.4.1’s built-in decoder throws plain `IOException`
  (`gzip stream CRC failure`).
  That exception escapes reader initialization and can fail the batch before a
  versioned reject is written."
- P04-B3, factory-engineer: an in-place source-report correction was denied.
  The source report and its companion evidence remain at:
  - `docs/agent-runs/phase-04/20261122T113825Z-hadoop-engineer-P04-T7.md`
  - `docs/agent-runs/phase-04/20261122T113825Z-hadoop-engineer-P04-T7-samples.md`
  Verbatim denial: `is append-only for hadoop-engineer: write a new file, never edit or delete an existing one.`
  Unpark through authorized evidence recording without editing the denied file.
- P04-B4, hadoop-engineer: the P04-T7 review loop reached its five-round cap.
  Supported sample runs passed, but J02 remains unapproved and uncommitted.
  The open finding is recorded verbatim in
  [review 05](docs/agent-runs/phase-04/review-05-report.md):
  "With `--max-file-bytes 2147483647`, a 2147483648-byte plain profile requires an
  unrepresentable Java byte array before the reader sets its oversize flag.
  The task fails before emitting a reject."
  Unpark by isolating the huge-file limit through bounded streaming or configuration,
  then run a fresh review.
- P04-B5, factory-engineer: the reviewer diagnostic was denied.
  The complete verbatim denial and command are in
  [review 05](docs/agent-runs/phase-04/review-05-report.md).
  The denied diagnostic is set aside with no retry.
  Unpark through human review or an authorized read-only invocation.
- P04-B6, domain-engineer: inconsistent provenance can bypass ORCID relationship
  validation, as shown in [review 07](docs/agent-runs/phase-04/review-07-report.md).
  The finding repeated under D4.
- P04-B7, domain-engineer: an assertion can retain its ID under another profile key,
  as shown in [review 07](docs/agent-runs/phase-04/review-07-report.md).
  The finding repeated under D4.
  P04-B6 and P04-B7 set aside the unapproved exact-evidence contract for profile
  and assertion subjects and its advanced integration.
  The untouched draft paths are in
  [domain report](docs/agent-runs/phase-04/20261122T120952Z-domain-engineer-P04-T8-T9.md).
  Unpark after correcting source binding and obtaining a fresh review.
- P04-B8, hadoop-engineer: J04 can attribute a mention to the wrong publication.
  The repeated finding and concrete input are in
  [review 09](docs/agent-runs/phase-04/review-09-report.md).
  Author-mention exact linking is set aside under D4.
  Supported work exact links and bounded probabilistic candidates continue.
  Unpark after verifying source-work and mention binding and obtaining a fresh review.
- P04-B9, hadoop-engineer: directory symlinks can be omitted from the input hash
  while Hadoop follows them, allowing stale cached results.
  The isolation also failed for a glob-expanded symlinked input in
  [review 12](docs/agent-runs/phase-04/review-12-report.md).
  The uncommitted `LocalBoundedPipeline` and its end-to-end test path are set aside.
  Unpark after hashing consistently with the traversed inputs and fresh review.
- P04-B10, hadoop-engineer: cached J05 `blocks/` can retain its directory and
  completion markers after its part files are removed.
  J06 then consumes zero blocks despite a positive persisted count.
  The finding is in [review 12](docs/agent-runs/phase-04/review-12-report.md).
  The local driver and its end-to-end test path are set aside.
  Unpark after checking positive completion counts against consumed part files and
  obtaining a fresh review.
- P04-B11, hadoop-engineer: J01 LocalJobRunner setup fails intermittently.
  The [test report](docs/agent-runs/phase-04/20261122T134049Z-test-engineer-P04-T11.md)
  records `J01-dblp-extract failed for run
  run:e93bc4a2da345836a64b1dbac0c2f063; see the job log`.
  Four instrumented aggregate checks passed without reproducing the cause, per the
  [diagnostic](docs/agent-runs/phase-04/20261122T134540Z-hadoop-engineer-P04-T11.md).
  The [stock retry](docs/agent-runs/phase-04/20261122T134725Z-test-engineer-P04-T11-addendum.md)
  passed.
  The cause remains unresolved; collect the underlying LocalJobRunner exception
  before further repair.

- P04-B12, hadoop-engineer: J01 can report false empty success when gzip-compressed
  bytes use an `.xml` alias, as in [review 16](docs/agent-runs/phase-04/review-16-report.md).
  This repeated finding is parked under D4.
  Raw uncompressed XML remains in scope; compressed bytes under aliases and the full
  phase gate are parked pending content validation and a real reader regression.

[Phase 4 and 5 gate packet](docs/agent-runs/phase-05/gate-packet.md)
GATE: WAITING FOR HUMAN

## Track 2

- Codex, `~/dev/ScholarChain-t2`, branch `track-2`.
- Phases 7 and 8 tonight with one gate at the end of phase 8, then 9 and 10.
- Next task: its documentation-engineer writes the phase 7 and 8 task lists here,
  then domain-engineer adds the phase 6 to 7/8 export contracts.
- Carried items it owns: none yet.

### Parked

none.
