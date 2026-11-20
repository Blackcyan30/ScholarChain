# Phase 02 repair round 2

## What started the round

The fresh round 2 code-reviewer (`review-02-report.md`) closed all nine round 1 findings
and returned REQUEST_CHANGES with three MINOR findings.

## Routing (orchestrator, 2026-11-20 05:35 CST)

| Finding | Owner | Repair brief |
|---|---|---|
| 1 build.sbt header env surface called complete but missing tool-layer inputs | build-engineer; documentation-engineer mirrors it | reviewer's brief, verbatim in `review-02-report.md` |
| 2 SCHOLARCHAIN_TOOLS undocumented | toolchain-engineer | same |
| 3 stale STATUS.md lines 85 and 342-344 | documentation-engineer | same |

## Fix reports

### toolchain-engineer (finding 2)

Full report: `step-20-toolchain-engineer-report.md`.
STATUS: COMPLETE.

### build-engineer (finding 1 and the optional line 40 cleanup)

Report, verbatim:

```text
HARNESS: claude-code
MODEL: sonnet (standard tier)

STATUS: COMPLETE
OWNER: build-engineer
WORK ORDER: phase 02 repair round 2, review finding 1 (header env surface) plus optional duplicate javacOptions cleanup, build.sbt only
FILES CREATED: none
FILES MODIFIED: /home/talha/dev/ScholarChain/build.sbt
COMMANDS RUN: sbt -batch "show hadoop/Test/compile/javacOptions" (after removal); sbt -batch check (twice); tests/build/check-contract.sh with TMPDIR in scratchpad
TEST RESULTS: sbt check green, "markTestRun: 10 project test runs passed"; check-contract.sh "4 passed (pass fail-contract fail-unit fail-format), 0 failed". Marker mtime before 05:29:12.103, after first check 05:35:36.734; the second check after the final wrap edit also touched it (not re-stat'd).
VALIDATION RESULTS: Removed the duplicate line `ThisBuild / Test / compile / javacOptions ++= ...`. `show hadoop/Test/compile/javacOptions` still shows `--release` `17` exactly once. Final header text (lines 3-15):
// Environment input surface. The build definition itself reads no environment variable.
// The tool layer around it does; a new input needs build-engineer approval and a line
// here:
//   - JAVA_HOME and PATH, which pick the JDK sbt runs on. toolchain/env.sh sets both (and
//     honours SCHOLARCHAIN_TOOLS for the tool directory). The bytecode level and Java API
//     are pinned by Versions.jvmRelease (-release), so the JDK cannot change the output;
//     a JDK that cannot enforce it fails the load.
//   - The sbt launcher's SBT_OPTS, JAVA_OPTS, JAVA_TOOL_OPTIONS and SBT_NATIVE_CLIENT.
//     They can override the pinned sbt version, resolvers and JVM flags; a reproducible
//     build needs them unset.
//   - dockerLocal only: the docker CLI's DOCKER_* variables (DOCKER_HOST, DOCKER_CONTEXT,
//     DOCKER_DEFAULT_PLATFORM and the rest).
// The build holds no secrets, cloud endpoints, bucket names, account IDs or deployment
// steps. Procedures belong in scripts/.
Header comment lines are all within 90 chars; no em dashes. Versions ledger, module graph and plugins unchanged.
ASSUMPTIONS: none
RISKS: Nothing unset in build or toolchain, as ordered. Pre-existing code lines longer than 90 chars (jdkCheck message, unitTestRoot) left as is.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code-reviewer round 3 / human ratification
```

### documentation-engineer (finding 3 and the mirror of finding 1)

See `step-21-documentation-engineer-report.md` once saved.

## Rerun evidence (orchestrator)

- 2026-11-20 05:37 CST, `source toolchain/env.sh && sbt -batch check`: no error lines,
  `[info] markTestRun: 10 project test runs passed, touched .../.claude/.last-test-run`,
  marker mtime `2026-11-20 05:37:05`.

## Loop state

This is repair round 2 of at most 3.
The next fresh code-reviewer is round 3; a REQUEST_CHANGES there goes to the human.
