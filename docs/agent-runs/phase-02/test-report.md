HARNESS: claude-code
MODEL: opus, effort high (high tier per .agents/models.json)

STATUS: COMPLETE
OWNER: test-engineer
WORK ORDER: phase 02, review finding 9. Add an automated black-box test of the build's own contract under tests/**, and delete the stale tests/contracts/target and tests/adversarial/target folders.

FILES CREATED:
- /home/talha/dev/ScholarChain/tests/build/check-contract.sh (executable, bash, `set -Eeuo pipefail`)
- /home/talha/dev/ScholarChain/tests/build/README.md (how and when to run it)

FILES MODIFIED: none.
Deleted (git-ignored, in my territory): /home/talha/dev/ScholarChain/tests/contracts/target and /home/talha/dev/ScholarChain/tests/adversarial/target.

COMMANDS RUN (I saw successful output for each):
- `bash -n tests/build/check-contract.sh`: OK. shellcheck is not installed on this machine, so it was not run.
- `TMPDIR=<scratchpad> tests/build/check-contract.sh` in the repo, final version: EXIT=0. Output, verbatim apart from the long temp-path lines:
```
build-contract: scenarios: pass fail-contract fail-unit fail-format
== scenario pass
  sbt exit code 0; marker mtime before 978307200, after 1795173739
  ok:   no tool touched a resources/ .scala file
  ok:   no tool touched a stale target/ source
  ok:   no tool touched a module base-folder source
  ok:   sbt check exited 0
  ok:   marker touched by this run
  ok:   top-level contracts suite ran once (BCT-RAN-contracts-top seen 1 times)
  ok:   top-level adversarial suite ran once (BCT-RAN-adversarial-top seen 1 times)
  ok:   module unit suite ran once (BCT-RAN-core-unit seen 1 times)
  ok:   markTestRun ran once (markTestRun: seen 1 times)
  ok:   no test failed
  PASS pass
== scenario fail-contract
  sbt exit code 1; marker mtime before 978307200, after 978307200
  ok:   (the 3 never-compiled checks)
  ok:   sbt check failed (exit 1)
  ok:   marker mtime unchanged
  ok:   the failing test ran exactly once (BCT-RAN-failing-contract seen 1 times)
  ok:   sbt reported a test failure, not a compile error
  ok:   sbt raised TestsFailedException
  ok:   markTestRun body did not run
  PASS fail-contract
== scenario fail-unit
  (same assertions as fail-contract, all ok; BCT-RAN-failing-unit seen 1 times)
  PASS fail-unit
== scenario fail-format
  sbt exit code 1; marker mtime before 978307200, after 978307200
  ok:   (the 3 never-compiled checks)
  ok:   sbt check failed (exit 1)
  ok:   marker mtime unchanged
  ok:   the format check names the badly formatted file
  ok:   no test ran after the format failure (BCT-RAN- seen 0 times)
  ok:   markTestRun body did not run
  PASS fail-format
build-contract: 4 passed (pass fail-contract fail-unit fail-format), 0 failed (none)
EXIT=0
```
  - Afterwards, `ls <scratchpad>/scholarchain-build-contract.*` found nothing, so cleanup works.
  - Wall time for the 4 scenarios is about 1 minute with a warm coursier cache.
- Mutation check, to show the test catches regressions. I made 4 copies of the repo in the scratchpad, mutated `build.sbt` in each and ran the script from each copy. Every mutant failed, as it should:
  - m1, `test` put back in the `check` alias (finding 3 regression): "expected 'BCT-RAN-contracts-top' 1 times, saw 2", and the same for the adversarial and core suites. Exit 1, confirmed under bash.
  - m2, `sourcesInBase := false` removed (finding 1 regression): 'BctStrayInBase.scala' is in the sbt output, sbt exit 1, marker not touched, no suite ran.
  - m3, `markTestRun` no longer depends on Test/test and the alias runs `test` after it: "marker touched on a failing test" in both fail-unit and fail-contract.
  - m4, `resources/` dropped from the source exclude filter: '/resources/BctNotCompiled.scala' is in the sbt output, and check fails.
  - The mutant copies were deleted afterwards.
- `BUILD_CONTRACT_SCENARIOS=bogus` gives "SETUP ERROR: unknown scenario 'bogus' ...", exit 2.
- Stale folders:
  - `git check-ignore -v` showed both ignored by `.gitignore:20:target/`.
  - `rm -rf` removed both, and `ls` now reports "No such file or directory".
  - `git status --porcelain -uall` before and after is identical: "GIT-STATUS-UNCHANGED".
- Repo: `source toolchain/env.sh && sbt -batch check` exited 0 with "markTestRun: 10 project test runs passed".
  - Marker mtime went from 2026-11-20 05:16:35.035 to 05:25:03.824.
  - The stale target folders were not recreated.

TEST RESULTS:
- tests/build/check-contract.sh: 4 scenarios, 4 passed, 0 failed (36 assertions, all ok).
- Repo `sbt check`: green, 0 test cases (no test sources exist yet).
- No failing test, so there is nothing for a fairness verdict.

VALIDATION RESULTS (what is protected now):
1. Pass path (spec "markTestRun updates the marker only after tests pass"): scenario `pass`.
   - `check` exits 0, and the marker preset to 2001-01-01 is newer than the run start afterwards.
2. Failing MUnit test: scenarios `fail-contract` (tests/contracts) and `fail-unit` (tests/module-unit/core).
   - `check` fails with a TestsFailedException and "Failed: Total", not a compile error.
   - The marker mtime is exactly unchanged.
   - The markTestRun body never logs.
3. Layout (review finding 1), all in scenario `pass`:
   - A non-Scala `.scala` file under resources/ of contracts, adversarial and module-unit/core is never compiled or format-checked.
   - The contracts copy is on the test classpath as a resource; the suite asserts this.
   - Top-level suites directly in tests/contracts/ and tests/adversarial/ compile and run.
   - Also covered: a stale tests/<folder>/target/ source and a stray .scala file in modules/core/ (sourcesInBase) are never compiled.
4. Each test runs exactly once per `check` (review finding 3): checked with a runtime token per suite, counted in the sbt output.
   - This holds in the failing scenarios too.
   - `markTestRun:` is logged exactly once.
5. Extra, from the spec clause "check must run format checking": scenario `fail-format`.
   - A badly formatted test source makes `check` fail at scalafmtCheck, before any test runs, and the marker is unchanged.
6. Isolation:
   - Each scenario gets a fresh copy built from git's file list (tracked plus untracked-not-ignored), so there is no .git, no target/ and no .env.
   - The script refuses a temp dir inside the repo.
   - It warns if the real marker or `git status` changed during the run.

ASSUMPTIONS:
- The test should check behaviour documented in build.sbt comments, as well as the spec: sourcesInBase, stale target/ exclusion and resources/ being copied as resources. These are the build's stated public contract.
- If the real tree changes during the run (a concurrent human edit or sbt run), the script prints a WARNING rather than failing. It never writes the real tree by construction, and a hard fail would be flaky under concurrent work.
- Linux (GNU stat and touch) is the target platform, as the README says.

RISKS:
- Not wired into anything. build-engineer could later add it as a separate alias or CI step if the human wants that. It must stay out of `sbt check`, because it runs sbt recursively.
- shellcheck was not available, so only `bash -n` was run.
- Not covered: packageJobs, dockerLocal, the JDK fail-fast at load, and `--release 17` enforcement on a newer JDK.
- The first run exposed a defect in my own script, not in the build: grep's no-match exit code under pipefail killed the script silently in fail-format. I fixed it and added an ERR trap that prints "INTERNAL ERROR at line N" and exits 2. The final reruns shown above use the fixed script.
- State left behind:
  - The repo marker was touched by `sbt check` at 05:25:03, and git-ignored target/ output was refreshed.
  - The tests/contracts/target and tests/adversarial/target folders are gone.
  - My scratchpad copies are deleted.
  - Other scratchpad folders from earlier agents (a, r, r2, repo, proof, launcher, V.bak) were left untouched.

MANUAL ACTION REQUIRED: none. Optional: the human can decide whether build-engineer should add an alias or CI hook for tests/build/check-contract.sh.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: the orchestrator passes this report to documentation-engineer for STATUS.md, then a fresh code-reviewer re-review of phase 2, including tests/build/.
