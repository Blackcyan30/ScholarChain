# Track 1 run log continuation, 2026-11-23

## Restart and work order

Track 1 resumed in Codex at `d500ea9`, which matched `main` at this milestone.
Claude Code ran the early phases and reached its usage limit during Track 1 work.
Codex handled the earlier repairs under D1 and is now primary under C1.
Claude Code remains a backup at group boundaries.
Apply [C1-C20](../human-decisions-2026-11-23.md) on every resume.
C3-C4 supersede D4's repeated-finding parking rule for correctness and spec gates.
C9 preserves earlier evidence and prohibits following an actual denial with a retry.
Phase 12 authorship and offline validation transferred to Track 2 under C19.
Converge to one orchestrator after Track 1 Phase 6 and Track 2 Phase 12 finish.
The old shared status text is checkpoint context.
C19 supplies the current phase order.

Step P04-M-CODEX records the restart checkpoint and deadline plan.
Owner and model are documentation-engineer, Codex gpt-6.2-sol medium under C2.
The [milestone report][restart-report] records the verification.

1. **J02, P04-B13/P04-B2** (hadoop-engineer).
   Use C10 to dispatch the permitted redo in plain data-processing terms.
   Start with the failing corrupt and oversized input regressions and verify
   versioned rejects while genuine storage failures still surface.
   The existing draft and two new failed tests remain the starting point.
   Use [P04-T7](prompt.md) for Phase 4 task acceptance and the
   [prior analysis](run-log.md#reopened-phase-4-analysis) for evidence.
2. **J01/J04, P04-B12/B11/B8** (hadoop-engineer).
   Reproduce the compressed input alias, collect the intermittent LocalJobRunner
   setup exception, and validate source-work and author-mention binding.
   Use the parked detail below for exact review evidence and affected paths.
3. **P04-T8+T9/T10** (domain-engineer for `ExactLinkRecords`, hadoop-engineer
   for `LocalBoundedPipeline` and GraphExport).
   Settle the uncommitted core source-binding and Hadoop driver/export drafts,
   including their focused regressions and independent reviews.
   Bind fallback evidence to an authoritative native key and verify the local
   bounded driver's actual file inventory and cache checks.
   Preserve separate J02 and J09 changes in `modules/hadoop/JOBS.md`.
   Run the local bounded Hadoop pipeline with typed normalized source inputs.
4. **P05-B3/B7 and gold evaluation** (entity-resolution-engineer).
   Fix validated same-publication researcher binding and complete bare J06
   job-directory input, then run the [Phase 5 evaluation](../phase-05/prompt.md).
   Use the reviewed 200-label cohort and provenance in
   `~/Documents/ScholarChain-review`.
   The reviewed paper subset has no positive same-paper labels.
   Keep the 11-pair supplement separate until the human provides labels.
   Generate predictions from typed inputs and report the measured limitations.
5. **Joint Phase 4/5 gate, then Phase 6** (orchestrator and spark-engineer).
   Prepare the joint gate from new checks and independent findings.
   The [historical packet](../phase-05/gate-packet.md) predates this restart.
   Under C18, issue the gate packet and start Phase 6 in order while the human
   reviews the packet.
   Carry forward production gates for real distributed Spark transformations and
   hand-checkable path, component, community, bridge and k-core tests.
6. **Phase 6 producer / P08-B9** (spark-engineer, Track 2 consumer review, human).
   Track 1 owns producing a tiny real Spark export from bounded inputs.
   Compare its Parquet mappings, IDs, provenance and manifest with the Track 2
   schema-v1 export contracts and consumer loading behavior.
   Verify exact `jointPublicationCount` and separate per-paper `1/(n-1)`
   weighting for communities and bridges against a hand-checked graph.
   Record compatibility before the human integration decision.
   [Track 2 consumer evidence](../phase-08/gate-packet.md#cross-track-decision).

## Deadline plan

The deadline is Wed 2026-11-25 at 23:00 CST.
These are working estimates and handoff targets from the Monday restart.
Elapsed time depends on the shared-Mac build queue, review turnaround and approvals.
The rubric awards points by category.
Phase mappings below identify supporting evidence for a category, with no extra
points assigned to overlapping work.
[Assignment logistics and rubric](../../spec/assignment.md#submission-logistics).

| Work left | Hours | Rubric categories supported |
|---|---:|---|
| Track 1 Phase 4 repair and bounded Hadoop path | 6-9 | Hadoop 2.0, datasets 1.0 |
| Track 1 Phase 5 repair, gold-set run, joint gate | 3-5 | Entity resolution 1.5 |
| Track 1 Phase 6 producer, analytics, P08-B9 | 10-14 | Spark 3.0, storage 1.5 |
| Track 2 Phase 9 runtime, Phase 10 API | 10-15 combined | Runtime 2.0, API 1.0 |
| Track 2 Phase 12 Terraform author and validate | 5-8 | Terraform 1.5 |
| Shared Phase 11 test and review | 2-4 | Factory 3.0 and code categories |
| Shared Phase 13 reproducibility automation | 3-5 | Automation 0.5 |
| Shared Phases 14-15 live runs | 5-8 | IaC, storage, pipeline, elasticity 1.0 |
| Shared Phase 16 evaluation | 3-5 | Evaluation 1.0 |
| Shared Phase 17 release, report and demo | 4-6 | Documentation/demo 1.0, factory 3.0 |

Start offline review, report drafting, demo preparation and replay instructions
as their evidence becomes available.
The late integration and cloud work sit on the critical path.
Run full sbt checks one at a time across the two tracks under the C20 lock.
Expect the overlap with Phase 12 and upstream work to make the schedule tight.
Use only C13-approved, minimum-sized cloud runs with an itemized estimate,
time bounds, evidence capture, approved profile and cleanup.
The tiny producer fixture supports local compatibility and testing.
Bounded EMR and live storage/runtime evidence remain separate rubric requirements.

| Human action | Latest safe CST target |
|---|---|
| Verify instructor and assigned TA have private-repo access | Tue Nov 24, 12:00 |
| Review the joint Phase 4/5 gate and record accepted commit hashes | Tue Nov 24, 12:00 |
| Review Phases 6, 9, 10 and 12 gates and P08-B9 integration | Tue Nov 24, 23:00 |
| Approve itemized AWS steps and signed plan hash as applicable | Wed Nov 25, 07:00 |
| Final live gate and evidence handoff for report/demo | Wed Nov 25, 15:00 |
| Final report reviewed and linked | Wed Nov 25, 19:00 |
| Narrated demo uploaded and link verified | Wed Nov 25, 20:00 |
| Merge accepted work, create final tag, verify SHA, submit | Wed Nov 25, 21:30 |

Request each AWS approval at the earliest evidence-ready group end so the human
can respond by the target.
Cost cap is $25 for the whole course.
The submission includes the private repo URL, tag and SHA, demo and report links,
archived experiments, resource inventory and cleanup date.
Include a deployment link when available.
[Git logistics](../../spec/assignment.md#git-logistics) and
[submission checklist](../../spec/assignment.md#submission-logistics).

Cut first: optional OpenSearch and other extensions, optional CI polish,
and effective-diameter estimation when infeasible.
Keep the required time windows and temporal analytics.
Use the smallest scientific and operational runs that still prove required
features, elasticity and recovery.
If the estimate slips, bring any proposed points-losing cut to the human at the
group end.
No points-losing cut is proposed at this milestone.
[Optional extensions](../../spec/assignment.md#optional-extensions),
[baseline acceptance](../../spec/assignment.md#minimum-acceptance-criteria) and
[demonstration requirements](../../spec/assignment.md#demonstration-requirements).

## Historical Track 1 status at d500ea9

The checkpoint below preserves the pre-restart record and its unresolved dependencies.
Treat its older recommendations in the context of C1-C20 and the ordered work above.
The original is retrievable with `git show d500ea9:STATUS.md`.
Quoted terminal output below is line-wrapped for display.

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
  The [P04-T7 report](run-log.md#reopened-phase-4-analysis)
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
  [Review 19](review-19-report.md) requested changes.
  P04-B13 blocks the requested owner repair pending authorized resolution of a denial.
  Restart next step: read this checkpoint, the new human rules and the filed reviews,
  then determine the permitted next work while preserving all uncommitted drafts.
  Once the denial is resolved, route P04-B2 repair and a fresh scoped review.
  Commit only after approval, with the J02-only JOBS.md hunk.
  Source binding and the local pipeline remain under P04-T8+T9/T10.
  JOBS.md also contains an unrelated parked J09/driver hunk and needs selective staging.
  The [reopened analysis](run-log.md#reopened-phase-4-analysis)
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
  [phase 4](prompt.md) (section 3) and
  [phase 5](../phase-05/prompt.md) (section 2).
- Groups 4A and 4B are done ([run log](run-log.md)).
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
    [its report](20261122T114831Z-hadoop-engineer-P04-T7.md).
    P04-T10a H1 is complete at `e9344bc`: 501 authors yielded 125,250 pairs.
    P04-T8+T9 supported work-link and candidate paths are committed at `71b00e3`.
    Standalone J09 is committed at `33a6ea2`.
    The uncommitted local driver and its end-to-end test path are parked under
    P04-B9 and P04-B10.
    Two sample comparisons remain in
    [P04-T10 evidence](20261122T125741Z-hadoop-engineer-P04-T10-evidence.md).
    The J02-dependent full pipeline run is parked.
  - 4D: T11 build prerequisite `698f85a` and adversarial tests `f84fc59` are committed.
    T12's supported repair `12b40d4` was approved in
    [review 17](review-17-report.md).
    The [phase report](phase-report.md) records remaining parks.
    The full Phase 4 gate remains incomplete.
- Phase 5:
  - 5A supported scope is done: P05-T1 `e3b8cbd`, P05-T2+T3 `ac0c387`.
    See the [run log](../phase-05/run-log.md) and parks below.
    Spark's analysis is a recommendation pending runtime proof.
  - 5B supported scope is done at `56be269`, approved in
    [review 06](../phase-05/review-06-report.md).
  - 5C supported scope is approved in [review 10](../phase-05/review-10-report.md)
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

- Earlier groups: see [status history](status-history.md).
- P04-T5a (86d055a): `datasets/` manifest, Q-DBLP-4 moved to resolved.
- P04-T6a (be44900): `modules/core` records `CoauthorPairCandidate` and
  `PublicationTeam` at schema v2, plus a version-aware fixture lookup in
  `tests/contracts`.
- Source observation and affiliation contracts: `da3c4ae`, `e6ed5ba`, `63953f5`.
- Pair-candidate v3 with team size: `2a7e626`.
- P04-T11 Test-only Hadoop client API and runtime dependencies in `build.sbt`:
  `698f85a`; [build report](20261122T133007Z-build-engineer-P04-T11.md).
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
  Agent errored: This content was flagged for possible cybersecurity risk. If this seems
  wrong, try rephrasing your request. If you’re doing authorized security work that
  requires more cyber permissive safeguards, apply for Daybreak access via
  https://platform.openai.com/settings/organization/status-and-access before retrying.
  ```
- P05-B7, entity-resolution-engineer: bare J06 job-directory input is set aside.
  The repeated CLI data-drop risk is in
  [review 09](../phase-05/review-09-report.md).
  Validated `/candidates` directories and explicit files remain supported.
  Isolation rejects bare directories in both CLIs, as [review
  10](../phase-05/review-10-report.md)
  records.
  Unpark after implementing complete job-directory input and independent review.
- P05-B6, factory-engineer: the historical report edit was denied and remains untouched.
  Source and checkpoint evidence are separate; unpark through authorized guard review.
  Verbatim denial:
  ```text
  ../inbox/20261122T152405Z-documentation-engineer-P05-M5B.md is append-only for
  documentation-engineer: write a new file, never edit or delete an existing one.
  ```
- P05-B4, entity-resolution-engineer: live model adapter and validation are pending.
  Local batch made zero model calls; unpark after live-model authorization and setup.
  Evidence: [review 06](../phase-05/review-06-report.md).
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
  [API report](../phase-05/20261122T143241Z-entity-resolution-engineer-P05-T2+T3-api.md).
- P05-B2, factory-engineer: an optional Spark review diagnostic was denied.
  The diagnostic is set aside with no retry or workaround.
  Unpark through an authorized factory review of the guard.
  Verbatim denial:
  ```text
  Blocked by guard-ownership hook: this command cannot be checked (a command word from a
  variable or substitution, a shell alias, xargs or unparsable quoting); run the plain
  command in your own worktree (AGENTS.md, hard rule 8 and Two-track mode; docs/agents.md
  section 4, two-track amendment). A denied action is a stop (AGENTS.md, Hard rules):
  report BLOCKED-ON with this message verbatim and stop; never reach the same result
  through another tool (a shell redirect, tee, cp, mv, a script or another agent).
  ```
- P05-B3, entity-resolution-engineer: the probabilistic researcher false merge
  recurred in [review 02](../phase-05/review-02-report.md).
  Feature-only researcher acceptance and adjudication are set aside; scores and exact
  identity paths remain supported, per the
  [isolation
  report](../phase-05/20261122T144620Z-entity-resolution-engineer-P05-T2+T3.md).
  Unpark after validated same-publication binding and a fresh review.
- P04-B1, factory-engineer: the optional read-only active Git hook-path diagnostic
  was denied; normal checks and commits are not set aside.
  Unpark if needed by human inspection or ratification of a read-only guard distinction.
  Verbatim denial:
  ```text
  Command blocked by PreToolUse hook: Blocked by guard-dangerous hook: the command matches
  forbidden pattern 'core.hooksPath'. Agents never run this. If it is really needed, a
  human runs it manually; the approved paths are in docs/agents.md section 6..
  ```
- P04-B2, hadoop-engineer: compressed ORCID input is parked under D4.
  Plain one-file-per-profile XML remains usable.
  Unpark after a verified versioned reject regression for a corrupt CRC and a check
  that distinguishes storage I/O failures.
  Verbatim evidence from [review 02](review-02-report.md):
  "Flip one bit in an ORCID gzip trailer CRC.
  Hadoop 3.4.1’s built-in decoder throws plain `IOException`
  (`gzip stream CRC failure`).
  That exception escapes reader initialization and can fail the batch before a
  versioned reject is written."
- P04-B3, factory-engineer: an in-place source-report correction was denied.
  The source report and its companion evidence remain at:
  - `docs/agent-runs/phase-04/20261122T113825Z-hadoop-engineer-P04-T7.md`
  - `docs/agent-runs/phase-04/20261122T113825Z-hadoop-engineer-P04-T7-samples.md`
  Verbatim denial: `is append-only for hadoop-engineer: write a new file, never edit or
  delete an existing one.`
  Unpark through authorized evidence recording without editing the denied file.
- P04-B4, hadoop-engineer: the P04-T7 review loop reached its five-round cap.
  Supported sample runs passed, but J02 remains unapproved and uncommitted.
  The open finding is recorded verbatim in
  [review 05](review-05-report.md):
  "With `--max-file-bytes 2147483647`, a 2147483648-byte plain profile requires an
  unrepresentable Java byte array before the reader sets its oversize flag.
  The task fails before emitting a reject."
  Unpark by isolating the huge-file limit through bounded streaming or configuration,
  then run a fresh review.
- P04-B5, factory-engineer: the reviewer diagnostic was denied.
  The complete verbatim denial and command are in
  [review 05](review-05-report.md).
  The denied diagnostic is set aside with no retry.
  Unpark through human review or an authorized read-only invocation.
- P04-B6, domain-engineer: inconsistent provenance can bypass ORCID relationship
  validation, as shown in [review 07](review-07-report.md).
  The finding repeated under D4.
- P04-B7, domain-engineer: an assertion can retain its ID under another profile key,
  as shown in [review 07](review-07-report.md).
  The finding repeated under D4.
  P04-B6 and P04-B7 set aside the unapproved exact-evidence contract for profile
  and assertion subjects and its advanced integration.
  The untouched draft paths are in
  [domain report](20261122T120952Z-domain-engineer-P04-T8-T9.md).
  Unpark after correcting source binding and obtaining a fresh review.
- P04-B8, hadoop-engineer: J04 can attribute a mention to the wrong publication.
  The repeated finding and concrete input are in
  [review 09](review-09-report.md).
  Author-mention exact linking is set aside under D4.
  Supported work exact links and bounded probabilistic candidates continue.
  Unpark after verifying source-work and mention binding and obtaining a fresh review.
- P04-B9, hadoop-engineer: directory symlinks can be omitted from the input hash
  while Hadoop follows them, allowing stale cached results.
  The isolation also failed for a glob-expanded symlinked input in
  [review 12](review-12-report.md).
  The uncommitted `LocalBoundedPipeline` and its end-to-end test path are set aside.
  Unpark after hashing consistently with the traversed inputs and fresh review.
- P04-B10, hadoop-engineer: cached J05 `blocks/` can retain its directory and
  completion markers after its part files are removed.
  J06 then consumes zero blocks despite a positive persisted count.
  The finding is in [review 12](review-12-report.md).
  The local driver and its end-to-end test path are set aside.
  Unpark after checking positive completion counts against consumed part files and
  obtaining a fresh review.
- P04-B11, hadoop-engineer: J01 LocalJobRunner setup fails intermittently.
  The [test report](20261122T134049Z-test-engineer-P04-T11.md)
  records `J01-dblp-extract failed for run
  run:e93bc4a2da345836a64b1dbac0c2f063; see the job log`.
  Four instrumented aggregate checks passed without reproducing the cause, per the
  [diagnostic](20261122T134540Z-hadoop-engineer-P04-T11.md).
  The [stock retry](20261122T134725Z-test-engineer-P04-T11-addendum.md)
  passed.
  The cause remains unresolved; collect the underlying LocalJobRunner exception
  before further repair.

- P04-B12, hadoop-engineer: J01 can report false empty success when gzip-compressed
  bytes use an `.xml` alias, as in [review 16](review-16-report.md).
  This repeated finding is parked under D4.
  Raw uncompressed XML remains in scope; compressed bytes under aliases and the full
  phase gate are parked pending content validation and a real reader regression.

[Phase 4 and 5 gate packet](../phase-05/gate-packet.md)
Phase 4 and 5 work is active.
The shared gate will be presented again when ready.

[p05-data]: ../inbox/20261123T110031Z-dataset-engineer-P05-B5.md
[p05-workbook]: ../inbox/20261123T110336Z-entity-resolution-engineer-P05-B5.md
[p04-domain-new]:
  ../inbox/20261123T111320Z-domain-engineer-P04-T8+T9-addendum.md
[p04-driver-new]: ../inbox/20261123T111230Z-hadoop-engineer-P04-T10.md
[review20]: review-20-report.md
[review21]: review-21-report.md
[review22]: review-22-report.md
[review23]: review-23-report.md
[review24]: review-24-report.md

[restart-report]:
  ../inbox/20261123T130746Z-documentation-engineer-P04-M-CODEX.md
