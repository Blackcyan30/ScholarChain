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
- Human direction, 2026-11-22: reopen phases 4 and 5 and resolve their open work.
  Neither phase is accepted with the open gaps, and phase 6 waits for both to finish.
  The supported gate checkpoint `47be1b7` remains historical evidence.
  Codex is carrying out the current repairs while harness selection and purchase,
  and final D1 waiver wording ratification, remain undecided.
- P04-T7, hadoop-engineer: repair damaged compressed and oversized source
  input handling, test recorded rejects, and trace a real ORCID profile to its author.
  Review 19 closed P04-B4 and left P04-B2 open; repair is blocked under P04-B13.
  The human requested a source-binding recommendation and a local Hadoop run proposal.
  A dataset change has not been authorized.
- Human stop checkpoint, 2026-11-23: HEAD is `47be1b7` on branch `track-1`.
  The human will restart Track 1 with new rules.
  The human's resume prompt is
  `~/obsidian_notes/Prompts/ScholarChain/ScholarChain - Track 1 Phases 4-5 Resume.md`.
  P04-T7's uncommitted J02 source files, tests and `modules/hadoop/JOBS.md` are the
  hadoop-engineer's uncommitted repair draft.
  The uncommitted `ExactLinkRecords.scala` draft, v3/v4 tests and wire fixtures belong
  to domain-engineer.
  The local driver, `GraphExportSuite.scala` and J09-only `JOBS.md` hunk belong to
  hadoop-engineer; all are unapproved drafts.
  The [P04-T7 report](docs/agent-runs/phase-04/run-log.md#reopened-phase-4-analysis)
  records an earlier passing focused check and full check.
  That pass predates two new regression tests in the half-done, untracked
  `tests/module-unit/hadoop/SourceNormalizeJobSuite.scala`.
  The orchestrator reports a later full check failed those two tests and timed out
  in existing Hadoop and adversarial suites.
  A second full check with both test projects serialized failed the same two J02 tests
  while the timeout suites passed; Hadoop had 102 passed, two failed, and three ignored.
  A third serialized full check exited 1 at 20:28:25 CST with the same two failures
  and Hadoop 102 passed and three ignored.
  No new passing test marker was produced after those test changes.
  [Review 19](docs/agent-runs/phase-04/review-19-report.md) requested changes.
  P04-B13 blocks the requested owner repair pending authorized resolution of a denial.
  Restart next step: read this checkpoint, the new human rules and the filed reviews,
  then determine the permitted next work while preserving all uncommitted drafts.
  Once the denial is resolved, route P04-B2 repair and a fresh scoped review.
  Commit only after approval, with the J02-only JOBS.md hunk.
  Source binding and the local pipeline remain under P04-T8+T9/T10.
  JOBS.md also contains an unrelated parked J09/driver hunk and needs selective staging.
  The [reopened analysis](docs/agent-runs/phase-04/run-log.md#reopened-phase-4-analysis)
  links the binding design and dataset options.
  Human review workbook: `~/Documents/ScholarChain-review/phase-05-gold-review.xlsx`.
  The human completed all 200 DBLP sample labels in the workbook.
  Reviewed labels and provenance are in `~/Documents/ScholarChain-review/` as
  `p05-b5-gold-200.jsonl` and `p05-b5-provenance-200.json`.
  Evaluation output is `p05-b5-evaluation-200.json` in that directory.
  The paper subset has no same-paper examples.
  A separate 11-pair blank-label supplement is ready for human review at
  `~/Documents/ScholarChain-review/phase-05-paper-match-supplement.xlsx`.
  The supplement needs typed normalized source inputs and generated predictions.
  Dataset curation and workbook evidence are in the [P05-B5 dataset report][p05-data]
  and [workbook report][p05-workbook].
  The original 200-pair baseline remains separate.
  Source binding has six focused passes in an uncommitted core draft.
  P04-T8+T9 re-review found the native W1/W2 mismatch recurs via a `work:sc1:`
  fallback when provenance carries both IDs, at `ExactLinkRecords.scala:96`.
  Park that recurrence under D4; bind fallback to one authoritative native key before
  integration; the latest verdict is REQUEST_CHANGES in [review 24][review24].
  The preceding core verdict is [review 22][review22].
  The local bounded driver has 10 focused passes and one ignored after its latest fix.
  The latest P04-T10 verdict is REQUEST_CHANGES in [review 23][review23].
  It closed the duplicate-file major finding from [review 21][review21].
  [Review 20][review20] records the separate report of that same review.
  An ignored `_scratch` directory can unnecessarily change an export fingerprint and
  run ID; this minor finding is deferred to Phase 11.
  Integrated source input is unfinished.
  See the [domain addendum][p04-domain-new] and [driver report][p04-driver-new].
  P04-B13 remains blocked; the human requested authorized review of the denial.
  An official Support draft was provided and no Support case was sent.
  The browser host was unavailable.
  No aggregate approval or new passing test marker was recorded.
  Verify with `git status --short`, `.agents/render.sh --check`, and
  `source toolchain/env.sh && sbt -Dsbt.task.cpus=1 check`.
  Resume from the human's outside loop with
  `cd ~/dev/ScholarChain-t1 && codex "Read STATUS.md and continue its next step."`.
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

- P04-B13, hadoop-engineer: review 19 follow-up was blocked by automated screening.
  The P04-B2 repair is set aside; preserve the uncommitted J02 draft and review.
  No owner repair digest followed the denial.
  Later full checks failed on two new J02 regression tests, as recorded above.
  Unpark only through authorized review and resolution of the denial.
  Do not retry or route around it, including through another harness.
  Verbatim denial:
  ```text
  Agent errored: This content was flagged for possible cybersecurity risk. If this seems wrong, try rephrasing your request. If you’re doing authorized security work that requires more cyber permissive safeguards, apply for Daybreak access via https://platform.openai.com/settings/organization/status-and-access before retrying.
  ```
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
- P05-B5, entity-resolution-engineer: human labeling of the DBLP sample is complete.
  Researcher labels are 51 same and 49 different; all 100 work labels are different.
  The separate reviewed gold file has 200 labels and no blank or unsure entries.
  The tracked original cohort remains unlabeled.
  Evaluation on run `b8e7c970bf817bd9b92f1c546c5bd292` has zero pending labels.
  For researchers, 47 of 47 accepted links are correct, recall is 47/51, and
  coverage is 47/100 under the evaluator's definitions.
  Paper precision, recall and F1 are undefined, with zero accepted coverage.
  See `~/Documents/ScholarChain-review/p05-b5-evaluation-200.json` for raw metrics.
  The work subset cannot estimate recall without labeled same-paper examples.
  The 11-pair supplement has blank labels and awaits human review.
  Typed normalized source inputs and predictions are also needed for scoring.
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
Phase 4 and 5 work is active.
The shared gate will be presented again when ready.

[p05-data]: docs/agent-runs/inbox/20261123T110031Z-dataset-engineer-P05-B5.md
[p05-workbook]: docs/agent-runs/inbox/20261123T110336Z-entity-resolution-engineer-P05-B5.md
[p04-domain-new]:
  docs/agent-runs/inbox/20261123T111320Z-domain-engineer-P04-T8+T9-addendum.md
[p04-driver-new]: docs/agent-runs/inbox/20261123T111230Z-hadoop-engineer-P04-T10.md
[review20]: docs/agent-runs/phase-04/review-20-report.md
[review21]: docs/agent-runs/phase-04/review-21-report.md
[review22]: docs/agent-runs/phase-04/review-22-report.md
[review23]: docs/agent-runs/phase-04/review-23-report.md
[review24]: docs/agent-runs/phase-04/review-24-report.md

## Track 2

- Codex, `track-2`. [C1-C21](docs/agent-runs/human-decisions-2026-11-23.md).
- Shared `3888f54` via `4807b86`, Phase 10 build/probe/contracts and Track 2 memory.

```text
  C2 final (C14, record it verbatim in your STATUS.md section; after any compaction it
  replaces C2 in docs/agent-runs/human-decisions-2026-11-23.md):
  - Every agent runs on the model and effort in its .codex/agents file, which is
    gpt-6.2-sol high for every role since commit 3888f54. The orchestrator also runs
    gpt-6.2-sol high.
  - Every spawn_agent call sets agent_type to the owning role. Never spawn untyped.
  - Never ask for a model or reasoning effort at spawn time; Codex ignores it on typed
    spawns. No Astra and no medium or low effort for any role.
  - A second repair round on the same finding is a fresh owner agent, told to take a
    different approach, with the reviewer's reproduction as its first failing test.
  - Report MODEL lines are self-reported. If a model must be proven, read the agent's
    rollout file under ~/.codex/sessions (turn_context "model").
```

### C21 human brief (verbatim)

```text
C21 (C14 human decision, typed by me in chat. Record it verbatim in your STATUS.md
section and in docs/agent-runs/human-decisions-2026-11-23.md, and follow it after any
compaction.)

The human brief. I talk only to you now and I read only the chat. I do not open
reports, gate packets, STATUS.md or notes. If something is not in your chat message, I
will not know it. Write a brief at every gate, when nothing unparked remains, before a
cut-off, and whenever I ask about progress or what to do. Give full detail. Be as long
as needed to be complete, in short plain sentences, with no padding.

SWEEP FIRST, from files, not memory. By default the scope is the work you are running
now: the current phase or phases of your track. When I ask for the whole project,
sweep every phase and both tracks.
In scope:
- The Parked items, reports, deferred.md and gate packet of the current phases.
- Carry-forward: open items from earlier phases that touch the current work. Search all
  reports for MANUAL ACTION REQUIRED and RISKS that are not none and that name a
  current phase, its module, or a later AWS run of it; read only those hits.
- The spec and rubric items of the current phases. Flag anything that would lose marks,
  or that would not run on AWS as built: runtime or version mismatches, output that
  never reaches S3, missing production wiring, missing evidence.
- git status of your worktree. Uncommitted work is a risk of loss; say how big it is.
- The other track only where its open items block or change yours.
Materiality: report what has a real chance of costing marks, the deadline, money or
finished work. Leave out unlikely edge cases and nits, or give them one line under
Parked. Do not start new work to chase them.
Mark each item resolved (cite where) or open. Every material open item goes in the
brief.

THE BRIEF, in this order:

What you need to do: a numbered list of every action that is mine, one line each,
pointing to its section below.

Bottom line: main and track commit SHAs and whether main can fast-forward, what is
committed vs only in the worktree, hours left to Wed Nov 25 23:00 CST, phases done
and left, on track or not, and any time lost waiting on me.

Then one section per problem or decision, ranked by risk to marks or the deadline,
with the heading "## N. <plain title> · <ID> · <Decide | Approve | Run | FYI>":
- What is wrong: concrete facts (versions, files, counts, an example input). Say what
  is verified and what is inferred or unproven, and the evidence.
- Why it matters: marks (name the rubric or spec item), deadline, money, lost work,
  and what it blocks later.
- Options: at least the simplest and the cheapest correct options you checked,
  including managed AWS offerings and current releases (check AWS docs), each with
  its tradeoff. Your recommendation, why, and the steps you will take if I approve.
- Nearby gaps: related problems you found while checking this one.
- What I need from you: the exact decision or act, and a ready reply line.
Never use a park ID or a term without a one-line plain explanation.

Commands for me, in order: the folder and branch, the exact command with full SHAs,
what I should see, and what to do if I see something else.

What you do next without me, in order.

Parked and not needing me now: one plain line each.

Not checked: what you could not verify.

One reply: a single block with all your recommended decisions, so I can approve
everything in one paste or edit a line.

BEFORE YOU SEND IT, spawn a fresh code-reviewer (typed, read-only) with the brief and
the sweep sources, and ask: what is missing, understated or a weak recommendation that
could cost marks, the deadline, money or work? Fix the brief with what it finds.

Also save the same brief as a new file
~/obsidian_notes/Prompts/ScholarChain/ScholarChain - Brief YYYY-MM-DD HHMM.md
(CST time), so the commands stay copyable. One sentence per line, at most 90 characters
per line, no em dashes, never overwrite an earlier brief. If the write is denied, say
so in chat. The file is a copy; the chat message is the brief.

To make it permanent: factory-engineer prepares a constitutional diff that adds C21 to
the orchestrator entry in docs/agents.md and to the gate packet format in
docs/agent-runs/README.md, for my ratification at the next gate..
```

### Earlier P07/P08 approvals

> for P7-B5 i agress with that as well,

> Start my decisions above now.

> P07-B1 i approve what you say,

> for P08-B1 - B3 i approve like to do those things,

### Nov 23 Track 2 approvals (verbatim excerpts)

```text
P09-B2: Confirm the root-cause approach. Run the one focused attempt. so go ahead with it.
P10-B3: Accept the reviewed local scope and finish real packaged startup in Phase 10.
But for now i have routed it to the track 1 orchestrator just confirm that is what was needed.
for p12-b4, point 4 i approve your recommendation as long as the phase 14 stuff is not done right now and like just kept as a like thing for when we do phase 14.
I approve the exact Track 2 Phase 10 local, Phase 12 offline, and offline ledger checkpoints for merge.
P10-B1: Accept trace IDs for application-generated errors and document the native parser boundary.
P12-B3: Finish source review and wiring. Keep execution parked. I will resolve the source-read guard or review the draft myself.
Yes, save this brief to the stated Obsidian path
```

### Serial handoff

Track 2 used Codex on `track-2` in `/Users/talha/dev/ScholarChain-t2`.
All roles and the orchestrator used `gpt-6.2-sol` high under C2.

- Phase 9 local closeout is reviewed at `2add92f`.
  The final graded question set, integrated evaluation and live bindings remain open.
  Scope the final evaluation after the runtime is ready. [Closeout][p09].
- P10-T8, rag-engineer: reviewed exact-node reading and 11 tests at `5512f0e`.
  Its files are `NeptuneGraphBrowser.scala` and `NeptuneGraphBrowserSuite.scala`.
  Plan the edge and neighborhood reads from the approved graph scope.
  Service-engineer owns graph route wiring and production query and worker bindings.
  Scope those follow-ons after the P10-T7 checkpoint clears review. [Node reader][p10-t8].
- P10-T7, service-engineer: draft checkpoint `572eae7a6f7e8428c35881eb0ea5dd3b96462666`.
  Files include `logback.xml`, `Main.scala`, `ServiceConfig.scala` and
  `ServiceRuntime.scala`.
  It also contains dispatcher, circuit, JSON, query, archive and read executor changes.
  The fixtures, `PackagedStartupSuite.scala` and four owner reports are included.
  The owner finished the reproduction and released the C20 lock. [Final report][p10-red].
  The focused suite recorded 11 passes and one failure on the checkpoint.
  The fourth authorized explain request got 504 and eight DynamoStore evidence reads.
  It expected 503 and six reads while interrupted retry cleanup held one of four workers.
  The prior source and test snapshot had 1,272 passes, six ignored and an assembly.
  [Prior report][p10-prior].
- P10-B1 is accepted: application errors carry trace IDs.
  Native JDK framing errors precede the application request exchange. [Boundary][p09].
- P08-B10 closed at `ea70a7d` on `main` with both Phase 7/8 gate records.
  `main` also contains C21 ratification `8b06f54`.
- Shared change: Track 2 [project memory](PROJECT_MEMORY.md#track-2), P09-M8 addendum.

After the human merges and integrates Track 2, start a fresh Codex session in
`/Users/talha/dev/ScholarChain-t1` and read the serial handoff in this file.

```sh
cd /Users/talha/dev/ScholarChain-t1
codex "Read the serial handoff in STATUS.md and resume P10-T7."
```

Check the integrated state and enumerate the transferred files before making changes.

```sh
git status --short
git show --format= --name-only 572eae7
git show --format= --name-only 5512f0e
```

Next work order for service-engineer: take P10-T7 from the final focused failure.
Count an already observed dependency timeout exactly once before the caller returns 504.
Keep cancellation alone neutral.
Stabilize the existing `QueryRoutesSuite.scala:718` queued-job expiry race.
The durable expiry can appear before the in-memory worker lease is released.
Under C20 and the pinned toolchain, run the focused suite and shared check with assembly.
Send the resulting diff to a fresh typed code-reviewer under C3. [C3 and C20][decisions].

```sh
source toolchain/env.sh
sbt -Dsbt.task.cpus=1 'services/testOnly *PackagedStartupSuite'
sbt -Dsbt.task.cpus=1 check 'services/assembly'
```

### Local files outside the handoff commits

- C21 drafts: `docs/agents.md` and `docs/agent-runs/README.md` remain locally modified.
  The untracked pair in the inbox is `20261124T012143Z-factory-engineer-C21.md` and
  `20261124T012143Z-factory-engineer-C21-diff.diff`.
  The fresh session uses the ratified version on `main`.
- P12-B3: `scripts/cleanup.sh` and `scripts/lib/phase12_parked_cleanup.py` remain
  untracked in Track 2.
  The human must resolve the guard or explicitly preserve both files before retiring
  the directory, then arrange source review and wiring. [Operations record][p12-ops].

The staging denial reads:

```text
Command blocked by PreToolUse hook: Blocked by guard-dangerous hook: running
scripts/cleanup.sh (human only). Agents never run this. If it is really needed, a human
runs it manually; the approved paths are in docs/agents.md section 6..
Command: git add -- scripts/cleanup.sh scripts/lib/phase12_parked_cleanup.py
```

### Parked

- P10-B3, human: packaged DynamoDB loopback denied before execution.
  Resolve the probe boundary before collecting packaged wire evidence. [Denial][p10-t7].
- P07-B5, storage-engineer: seal the CSV set and bind typed graph evidence before
  graph activation, then review the loader IAM and deployment wiring. [Ledger][ledger].
- P07-B1 and P08-B1/B2/B3, human: live checks require C13 approvals. [Details][p09].
- P08-B9, Track 1: offline Phase 6 v3 replay verified.
  The live S3 handoff still needs its approved run. [Details][p09].
- C21-B1, human: scratch brief write denied and abandoned. [Exact denial][ledger].
- P12-B1/B2, human: optional assertion and direct wrapper mode/help checks denied.
  [Denials][p12].
- P12-B3, human: preserve the local cleanup drafts and resolve their review guard.
  [Operations record][p12-ops].
- P12-B4, human: live Terraform plan and approval wait for Phase 14. [Gate][gate12].
- P12-B5, human: optional Git configuration query denied. [Review][p12-review].
- Phase 11 carries the recorded [Phase 10][p10-deferred] and [Phase 12][p12-deferred]
  minor follow-ups.

Due Nov 25 at 23:00 CST. [Deadline plan][deadline].

[ledger]: docs/agent-runs/phase-07/follow-up-p07-b5-2026-11-23.md
[p12]: docs/agent-runs/phase-12/foundation-local.md
[gate12]: docs/agent-runs/phase-12/gate-packet.md
[deadline]: docs/agent-runs/phase-08/deadline-plan.md
[gate]: docs/agent-runs/phase-10/gate-packet-corrected.md
[p09]: docs/agent-runs/phase-09/closeout-addendum.md
[p10-t7]: docs/agent-runs/inbox/20261124T023331Z-service-engineer-P10-T7.md
[decisions]: docs/agent-runs/human-decisions-2026-11-23.md
[p10-t8]: docs/agent-runs/inbox/20261124T031115Z-rag-engineer-P10-T8-addendum.md
[p10-red]: docs/agent-runs/inbox/20261124T033710Z-service-engineer-P10-T7.md
[p10-prior]: docs/agent-runs/inbox/20261124T032844Z-service-engineer-P10-T7.md
[p10-deferred]: docs/agent-runs/phase-10/deferred.md
[p12-ops]: docs/agent-runs/phase-12/operations-local.md
[p12-review]: docs/agent-runs/phase-12/gate-review.md
[p12-deferred]: docs/agent-runs/phase-12/deferred.md

[Corrected Phase 9/10 human gate][gate], checkpoint `6fe6a8a`.
[Phase 12 offline human gate][gate12].

### C24 serial switch (verbatim)

```text
C24 serial switch (C14 human decision, typed by me in chat). We are ending two-track
mode. A fresh Codex session in the Track 1 worktree takes over all remaining work, so
this worktree is retired. Stop gracefully now:
1. Start no new task. Let running agents finish their current step.
2. Commit reviewed work that passed its check, as usual.
3. Then commit the remaining drafts the next session needs (P10-T7 service wiring,
   NeptuneGraphBrowser, the parked cleanup drafts, their tests) in one commit with
   subject 'chore(track-2): checkpoint unreviewed drafts for serial handoff' and a
   body listing each file as UNREVIEWED. This is a C14 override of commit-after-
   review. Do not commit your own docs/agents.md and docs/agent-runs/README.md C21
   draft; Track 1's ratified version is already on main. Leave those two files as
   they are. Never commit secrets.
4. Have documentation-engineer update the Track 2 STATUS.md section as a handoff:
   each open task, its state, its files, and the exact next step. Commit it.
5. Give me one short command, under 5 lines, that merges track-2 into main, run from
   /Users/talha/dev/ScholarChain, and what I should see.
6. End with the line STOPPED FOR SERIAL SWITCH.
```
