# Phase 02 follow-up after round 3

The human decided which items from the third review to carry or repair.
[Round 3 review](review-03-report.md)

| Round 3 finding | Human decision | Owner |
|---|---|---|
| 1. Terraform MCP version comparison | Leave as-is | Toolchain |
| 2. Historical model assignment | Approve the model amendment | Factory |
| 3. Toolchain PATH | Leave as-is after reviewing the reproduced shell setup | Toolchain |
| 4. JVM environment documentation | Document the two inputs | Build, toolchain, docs |
| 5. Zero-check success | Repair and verify | Test |

The model amendment is reviewed and remains uncommitted.
[Model amendment review](sol-policy-review-report.md)

## Reproduction

`env BUILD_CONTRACT_SCENARIOS='   ' tests/build/check-contract.sh`
exited 0 and printed `0 passed (none), 0 failed (none)`.
The script split the selection into words and got an empty list.
The test owner will add an entry point regression and reject the empty selection.

With `/usr/bin:/bin:$JAVA_HOME/bin` as input PATH, the setup left that order intact.
The shell chose `/usr/bin/java` and could find neither `sbt` nor `scalafmt`.
The intended order puts the pinned JDK and `~/.local/bin` before the system entries.

The human reviewed the reproduction and accepted the current setup behavior for
Phase 02.
The separate shell deliberately omitted the directory containing `sbt`.
On the normal PATH, the orchestrator independently replayed
`source toolchain/env.sh && sbt -batch 'show core / scalaVersion' check`.
It exited 0 at 11:41:23 CST with Java 17, sbt 1.13.1, Scala 3.3.9 and
`markTestRun: 10 project test runs passed`.

## Owner reports

The following reports are preserved verbatim.

### Scenario selection

HARNESS: codex  
MODEL: gpt-6.2-sol, high

STATUS: COMPLETE  
OWNER: test-engineer  
WORK ORDER: Phase 02, review round 3, finding 5.  
FILES CREATED: `tests/build/check-scenario-selection.sh`  
FILES MODIFIED: `tests/build/check-contract.sh`, `tests/build/README.md`  
COMMANDS RUN: Direct whitespace-only reproduction, standalone regression, `bash -n`
on both scripts, and bounded entry-point probes.  
TEST RESULTS: Before the fix, 0 passed and 1 failed. Whitespace-only selection exited 0
after running zero checks. After the fix, 1 passed and 0 failed. The script exited 2 with
a setup error that named `BUILD_CONTRACT_SCENARIOS` and requested a scenario name.  
VALIDATION RESULTS: Two additional whitespace inputs exited 2 before temporary-directory
creation. Unset and empty values accepted four names. A valid subset accepted two.
Both scripts passed Bash syntax checks.  
ASSUMPTIONS: The work order defines whitespace-only values as setup errors.  
RISKS: The bounded probes cover selection validation. Full scenario execution and
`sbt check` are pending centralized verification.  
MANUAL ACTION REQUIRED: None.  
BLOCKED-ON OWNER: None.  
BLOCKED-ON EVIDENCE: None.  
NEXT GATE: Orchestrator runs the regression, the full build contract, and `sbt check`.

### Build environment comment

HARNESS: codex  
MODEL: gpt-6.1-terra, medium

STATUS: BLOCKED-ON  
OWNER: build-engineer  
WORK ORDER: Document inherited JVM options in `build.sbt` and run the hook-required check.  
FILES CREATED: None.  
FILES MODIFIED: [build.sbt](/home/talha/dev/ScholarChain/build.sbt:10).  
COMMANDS RUN: 3 successful read-only shell commands; 1 successful patch.  
TEST RESULTS: `sbt check` did not start because the launcher could not write its boot lock.  
VALIDATION RESULTS: The comment includes `JDK_JAVA_OPTIONS` and `_JAVA_OPTIONS` in the
unset-for-reproducibility guidance. The prior report records the version ledger, module
graph, environment surface, plugins and Spark compatibility risk.  
ASSUMPTIONS: The orchestrator can run verification in an environment with a writable sbt
boot directory.  
RISKS: The requested fresh test marker was not produced; build behavior was not changed.  
MANUAL ACTION REQUIRED: Run `source toolchain/env.sh && sbt check` with a writable sbt
boot directory.  
BLOCKED-ON OWNER: Orchestrator.  
BLOCKED-ON EVIDENCE: `java.io.FileNotFoundException: /home/talha/.sbt/boot/sbt.boot.lock
(Read-only file system)`  
NEXT GATE: Successful `sbt check` and review.

### Toolchain ledger

HARNESS: codex  
MODEL: gpt-6.1-terra, medium

STATUS: BLOCKED-ON  
OWNER: toolchain-engineer  
WORK ORDER: Phase 02 round 3 finding 4, ledger documentation.  
FILES CREATED: None.  
FILES MODIFIED: [toolchain/LEDGER.md](/home/talha/dev/ScholarChain/toolchain/LEDGER.md:44).  
COMMANDS RUN: `cat` for instructions, notes, model mapping and ledger; `rg` for the
review finding and updated ledger text.  
TEST RESULTS: `sbt check` was not run because the work order prohibits invoking sbt.  
VALIDATION RESULTS: The ledger lists both `JDK_JAVA_OPTIONS` and `_JAVA_OPTIONS`
under the existing reproducibility advice. Tool versions and checksums were not
revalidated.  
ASSUMPTIONS: The orchestrator will handle the repository-wide check.  
RISKS: The stop hook’s test requirement remains unresolved.  
MANUAL ACTION REQUIRED: Resolve the conflicting instructions or run the required
check through the orchestrator.  
BLOCKED-ON OWNER: orchestrator.  
BLOCKED-ON EVIDENCE: “Source files changed but the tests have not passed since the newest
change (.claude/.last-test-run is missing or older). Run 'sbt check' and fix every
failure before you finish; report BLOCKED-ON after 3 failed attempts.”  
NEXT GATE: Orchestrator runs or routes `sbt check`.

## Verification

The orchestrator resolved the sbt blocker using write access to the sbt cache.
`source toolchain/env.sh && sbt -batch check` exited 0 at 11:20:15 CST.
The output reported `markTestRun: 10 project test runs passed` and touched the marker.
`bash tests/build/check-scenario-selection.sh` exited 0.
The output was `PASS whitespace-only scenario selection`.
`tests/build/check-contract.sh` exited 0 on the full replay.
The output was `4 passed (pass fail-contract fail-unit fail-format), 0 failed (none)`.

## Scoped review

HARNESS: codex  
MODEL: gpt-6.2-sol, high

STATUS: COMPLETE  
OWNER: code-reviewer  
WORK ORDER: Review Phase 02 round 3 findings 4 and 5.  
FILES CREATED: none  
FILES MODIFIED: none  
COMMANDS RUN: Git status, staged and unstaged diffs, baseline comparisons,
`git diff --check`, Bash syntax checks, the standalone regression, read-only
Bash and JVM probes, and `stat` on the test marker.  
TEST RESULTS: The standalone regression passed. The selection probes confirmed
four scenarios for unset and empty values, the requested names for a valid subset,
and exit 2 for three whitespace-only inputs. The orchestrator reported exit 0
for `sbt -batch check` and all four contract scenarios. I verified the real marker
mtime was 11:20:15 CST.

VALIDATION RESULTS: REQUEST_CHANGES

1. **MINOR. The notes still give incomplete reproducibility instructions.**
   `STATUS.md` lists four variables to unset in its current environment checklist.
   `PROJECT_MEMORY.md` repeats that instruction and mentions the two extra inputs
   separately. With the four listed variables unset, I verified the pinned JVM
   still accepts `-Dsbt.global.base` through either `JDK_JAVA_OPTIONS` or
   `_JAVA_OPTIONS`. Add both variables to the current unset guidance.
   Owner: documentation-engineer.
   [STATUS.md](/home/talha/dev/ScholarChain/STATUS.md:417) ·
   [PROJECT_MEMORY.md](/home/talha/dev/ScholarChain/PROJECT_MEMORY.md:83)

The `build.sbt` and toolchain ledger changes close their parts of finding 4.
Finding 5 is closed. The guard rejects whitespace before any scratch directory
is created, and the regression exercises the normal script entry point.

ASSUMPTIONS: The two notes mirrors named in finding 4 are part of its closure.  
RISKS: The review covers findings 4 and 5. PATH, Terraform version comparison,
the model amendment, packaging, and AWS were outside scope.  
MANUAL ACTION REQUIRED: none  
BLOCKED-ON OWNER: none  
BLOCKED-ON EVIDENCE: none  
NEXT GATE: Documentation-engineer updates the two mirrors, followed by a scoped
review of those edits.

## Notes update

HARNESS: codex  
MODEL: gpt-6.1-terra, medium

STATUS: COMPLETE  
OWNER: documentation-engineer  
WORK ORDER: Record the Phase 02 round 3 dispositions and verification in the notes.  
FILES CREATED: None.  
FILES MODIFIED: [STATUS.md](/home/talha/dev/ScholarChain/STATUS.md) and
[PROJECT_MEMORY.md](/home/talha/dev/ScholarChain/PROJECT_MEMORY.md).  
COMMANDS RUN: `cat`, `rg`, `git diff --check`, `git status --short`, and Python
line-length and evidence-path checks.  
TEST RESULTS: No tests run; this was a documentation update.  
VALIDATION RESULTS: The line-length and evidence-path checks exited 0.
Both notes record the dispositions and centralized verification from
[repair 03](/home/talha/dev/ScholarChain/docs/agent-runs/phase-02/repair-03.md).
The current environment lists include both JVM variables.  
ASSUMPTIONS: The human's chat approval and pending scoped review were provided in the
work order.  
RISKS: The scoped review verdict is not asserted.
Central verification was reported from the phase evidence, not rerun by this agent.
Existing uncommitted work remains.  
MANUAL ACTION REQUIRED: Human decision on PATH, Phase 02 gate, commit, and restart.  
BLOCKED-ON OWNER: None.  
BLOCKED-ON EVIDENCE: None.  
NEXT GATE: Fresh review of the two notes, followed by the Phase 02 human gate.

## Notes review

HARNESS: codex  
MODEL: gpt-6.2-sol, high

STATUS: COMPLETE  
OWNER: code-reviewer  
WORK ORDER: Verify the Phase 02 repair for the sbt launcher guidance in both notes.  
FILES CREATED: none  
FILES MODIFIED: none  
COMMANDS RUN: `cat`, `sed`, `rg`, `git status`, `git diff`, and `python3 -B`.  
TEST RESULTS: The read-only comparison passed for all five guidance blocks.  
VALIDATION RESULTS: APPROVE. Both current lists in `STATUS.md` and the list in
`PROJECT_MEMORY.md` explicitly instruct readers to unset `JDK_JAVA_OPTIONS` and
`_JAVA_OPTIONS`, along with the four existing variables. The lists match the sbt
launcher and JVM guidance in the build header and toolchain ledger. Finding 4 is closed.

[STATUS.md](/home/talha/dev/ScholarChain/STATUS.md:429) ·
[Earlier STATUS entry](/home/talha/dev/ScholarChain/STATUS.md:307) ·
[PROJECT_MEMORY.md](/home/talha/dev/ScholarChain/PROJECT_MEMORY.md:93) ·
[build.sbt](/home/talha/dev/ScholarChain/build.sbt:10) ·
[LEDGER.md](/home/talha/dev/ScholarChain/toolchain/LEDGER.md:44)

ASSUMPTIONS: The scoped repair in `repair-03.md` defines the acceptance criteria.  
RISKS: Runtime behavior, AWS, and the rest of Phase 02 were outside this review.  
MANUAL ACTION REQUIRED: none  
BLOCKED-ON OWNER: none  
BLOCKED-ON EVIDENCE: none  
NEXT GATE: Orchestrator records finding 4 as closed.

## Gate status

The authorized repairs for findings 4 and 5 passed their checks and scoped reviews.
The human accepted findings 1 and 3 as-is and approved the model amendment for
finding 2.
Phase 02 awaits the human gate record and commit.

### Gate checkpoint report

HARNESS: codex  
MODEL: gpt-6.1-terra, medium

STATUS: COMPLETE  
OWNER: documentation-engineer  
WORK ORDER: Record the Phase 02 technical disposition and next gate.  
FILES CREATED: None.  
FILES MODIFIED: [STATUS.md](/home/talha/dev/ScholarChain/STATUS.md) and
[PROJECT_MEMORY.md](/home/talha/dev/ScholarChain/PROJECT_MEMORY.md).  
COMMANDS RUN: `cat`, `rg`, `sed`, `git diff --check`, `git status --short`, and
a Python line-length and evidence-path check.  
TEST RESULTS: No tests run; this was a notes update.  
VALIDATION RESULTS: `git diff --check` and the Python check exited 0.
Both notes have no lines over 90 characters.
The linked [repair record](/home/talha/dev/ScholarChain/docs/agent-runs/phase-02/repair-03.md)
exists and supports the disposition and verification update.
No commands were added to the notes.  
ASSUMPTIONS: The human direction supplied in the work order is authoritative.  
RISKS: The 11:41 verification was recorded from the repair evidence, not rerun.
Existing uncommitted work remains; no AWS action or commit was made.  
MANUAL ACTION REQUIRED: Record the Phase 02 human gate and commit.  
BLOCKED-ON OWNER: None.  
BLOCKED-ON EVIDENCE: None.  
NEXT GATE: Human gate record and commit, followed by the Phase 03 startup prompt.
