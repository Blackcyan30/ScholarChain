HARNESS: claude-code
MODEL: opus, effort high (high tier per .agents/models.json)

**Verdict: REQUEST_CHANGES.** There are 3 MINOR findings and no MAJOR or CRITICAL ones.
- All 9 round-1 findings are closed, and I verified each with my own runs.
- The spec gate holds: no application logic, `Test/compile` green, `check` stable and green, an acyclic graph, and one ledger.
- What remains is documentation. The "complete" environment input surface leaves out inputs that I showed can change the build. That conflicts with the spec principle "Build behavior may depend only on explicitly documented environment variables", and the phase report must state that surface completely.
- Each finding is a small text fix. Or the human can accept them at the gate instead of running another round.

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: phase 02, T8 round 2. Fresh review of the whole phase 2 working tree against HEAD 0008aeb.
FILES CREATED: none
FILES MODIFIED: none

COMMANDS RUN:
- `git status --short -uall` and `git diff HEAD --stat`: only `.gitignore` changed among tracked files, and 86 untracked files.
- I read every new non-evidence file in full.
- `source toolchain/env.sh && sbt -batch Test/compile` in the repo: exit 0, on Corretto 17.0.21.1.
- `sbt -batch check` in the repo: exit 0, "markTestRun: 10 project test runs passed". The marker went from 05:25:03.824 to 05:29:12.103.
- `TMPDIR=<scratchpad>/r2rev tests/build/check-contract.sh`:
  - EXIT_CONTRACT=0, "4 passed (pass fail-contract fail-unit fail-format), 0 failed". All assertions passed.
  - It left no temp copies, and the repo's `git status --porcelain -uall` was identical before and after.
- `.claude/hooks/validate-agent-files.sh`: "OK: 19 roles, 19 Claude agents, 19 Codex agents, 4 MCP servers, 204 files with one writer", exit 0.
- `.agents/render.sh --check`: "OK: 44 generated files match their sources", exit 0.
- Release-flag probes in a scratch copy (`<scratchpad>/rv2`), with `jvmRelease` set to "11" and run on JDK 17:
  - `show` printed `-release 11` in `core/Compile/scalacOptions`, and `--release 11` in `hadoop/Compile/compile/javacOptions` and `Test/compile/javacOptions`.
  - A Scala call to `Stream.toList()` (a Java 16 API) failed with "value toList is not a member of java.util.stream.Stream[Integer]".
  - A main Java class and a Java test class (in `tests/module-unit/hadoop/`) both compiled to class file version 55.
- Fail-fast check in the scratch copy: sbt on the system OpenJDK 25 (no JAVA_HOME) exited 1 with "JDK 25 at /usr/lib/jvm/java-25-openjdk-amd64 cannot enforce --release ... (too old, or no lib/ct.sym); run `source toolchain/env.sh`...". That JDK is a JRE: its `bin/` holds only java, jpackage, keytool and rmiregistry, with no javac.
- `javac --release 17 --release 17`: exit 0, class file version 61.
- `packageJobs services/assembly` in the scratch copy with the ledger restored:
  - hadoop, entityResolution and sparkAnalytics jars of 8726382, 8726389 and 8726390 bytes.
  - services jar of 9660557 bytes, with 725 logback entries.
  - Every jar has 0 `org/apache/spark`, 0 `org/apache/hadoop` and 0 munit entries. Sizes match `repair-01.md` exactly.
- `SBT_OPTS="-Dsbt.version=0.0.0-envprobe" sbt -batch about` in the scratch copy: the launcher printed "getting org.scala-sbt sbt 0.0.0-envprobe" and then failed to resolve it.
- A grep of the launcher `~/.local/share/scholarchain-tools/sbt-1.13.1/bin/sbt` shows it reads JAVA_OPTS, JAVA_TOOL_OPTIONS, SBT_OPTS and SBT_NATIVE_CLIENT (lines 304, 424-427, 941-944).
- `git check-ignore -v .claude/settings.local.json`: exit 1, so it is not ignored. Its last commit is 6919c8f and it has no working-tree change.
- Em-dash and line-length scans:
  - No em dash in any changed or untracked file.
  - No markdown line over 90 characters outside `docs/agent-runs/`.
  - Code lines over 100 characters are only the Dockerfile FROM digest, `install.sh` line 82 and the `versions.env` URL.
- The 37 `.gitkeep` files are all 0 bytes. The only code files are `build.sbt`, `project/*.scala` and `*.sbt`, `tests/build/check-contract.sh` and the toolchain scripts.

TEST RESULTS:
- Repo `check`: green with 0 test cases, 10 project test runs, and the marker touched.
- `tests/build/check-contract.sh`: 4 of 4 scenarios passed.
- No test-engineer test fails, so no FAIR, NOT FAIR or SPEC UNCLEAR verdict applies.

VALIDATION RESULTS: REQUEST_CHANGES

Round 1 findings, all closed:
1. **Black-box base-folder sources and target/: closed.**
   - `sourcesInBase := false` is in `testRootSettings` (build.sbt 55), and black-box output goes to `target/tests/<folder>` (232).
   - Scenario `pass` proves top-level suites run, and that a stale `target/` source and a `modules/core/*.scala` stray are never compiled.
2. **No target JVM pin: closed.**
   - scalac `-release` (38) and javac `--release` (39-40) take the ledger value. I proved they reach both compilers by changing the value to 11, which gave a compile error and class version 55 for main and test Java.
   - The JDK 25 fail-fast is correct, not just strict. That JDK is a JRE with no javac and no ct.sym, so it could compile neither Java sources nor against the Java 17 API.
   - Not proven: enforcement on a full JDK newer than 17, because none is on this machine. Since the flags reach both compilers, the rest is the compilers' own behaviour.
3. **`check` ran tests twice: closed.** The alias is at 280-283, and every suite ran once in the contract run.
4. **app.jar writable by the runtime user: closed in text** (Dockerfile 14, root-owned, 0644). Not built, because docker is absent.
5. **`MergeStrategy.first` fallback: closed.** It now falls back to the plugin default (97, 106), and the jars are clean.
6. **Stale LEDGER.md and STATUS.md text: closed.** LEDGER 64-81 and STATUS 56-57 now say "Deferred, not pinned", and the version matches are correct.
7. **STATUS.md packageJobs text: closed** (123-126, 207-213). The services jar now goes to `target/services/` (90, 209).
8. **Docker pin missing from the Versions.scala header: closed** (Versions.scala 10).
9. **No automated build test: closed** by `tests/build/check-contract.sh`, which I reran green. Its assertions match the spec clauses for markTestRun and check.

New findings, ranked:

**1. MINOR. `build.sbt` 3-9: the environment input surface is labelled "the complete list" but is not complete. Owner: build-engineer. documentation-engineer mirrors the fix in `STATUS.md` 264-268 and 371-373 and `PROJECT_MEMORY.md` 78-79.**
- The sbt launcher reads SBT_OPTS, JAVA_OPTS, JAVA_TOOL_OPTIONS and SBT_NATIVE_CLIENT, and these change what the build does.
- Failure input: `SBT_OPTS="-Dsbt.version=0.0.0-envprobe" sbt about` overrides the pinned `project/build.properties` sbt version. I observed this.
- The same route can redirect resolvers (`-Dsbt.repository.config`) or change JVM flags.
- For `dockerLocal`, the docker CLI reads more than DOCKER_HOST and DOCKER_CONTEXT. For example, DOCKER_DEFAULT_PLATFORM sets the image architecture. That comes from the Docker CLI docs; I did not observe it, because docker is absent.
- None of these variables is set on this machine (checked).
- Repair brief:
  - List the tool-layer inputs in the header: the sbt launcher's SBT_OPTS, JAVA_OPTS, JAVA_TOOL_OPTIONS and SBT_NATIVE_CLIENT, and the docker CLI's DOCKER_* variables for `dockerLocal`.
  - State that a reproducible build needs them unset, or have toolchain-engineer's `env.sh` unset them. That is the owner's choice.
  - Optionally pass an explicit `--platform` in `dockerLocalBuild` once infra picks the target architecture.
  - Must stay green: `sbt check` and `tests/build/check-contract.sh`.

**2. MINOR. `toolchain/env.sh` 6 and `install.sh` 10: undocumented override. Owner: toolchain-engineer.**
- `SCHOLARCHAIN_TOOLS` overrides the tool directory, and with it the JAVA_HOME that sbt runs on.
- It is not mentioned in `toolchain/LEDGER.md`. The "Use" section names only the default path.
- Repair: document the variable and its default in LEDGER.md "Use", and have build-engineer reference it in the finding 1 header text.

**3. MINOR. `STATUS.md` 85 and 342-344: stale statements. Owner: documentation-engineer.**
- Line 85, in the T3 result, still says "The build reads zero environment variables." It has no correction note, unlike the T4 result.
- Lines 342-344 list `tests/*/target/` as current git-ignored output. Those folders were removed and the build no longer creates them: `ls` finds none after my `check`, and the output is in `target/tests/{contracts,adversarial}`.
- Repair: add a correction note at 85, change 343 to `target/tests/<folder>`, and update the T8 and T9 rows after this round.

Not a finding (optional cleanup for build-engineer): `build.sbt` 40 repeats the setting from line 39, because Test delegates to Compile. So Test javac gets `--release 17` twice. javac accepts this (exit 0, class version 61).

Checked and found correct:
- **Ownership:** every new file is in its owner's territory, and the validate script passes. There is no control-plane diff; the only tracked change is `.gitignore`. Library version values are the same as in the T4 report.
- **Spec principles:**
  - Scala 3.3.9 everywhere, and one ledger with exact pins and nothing floating.
  - uPickle is the only JSON library and MUnit the only test framework, in Test scope.
  - Hadoop and Spark are Provided; logback is Runtime scope in services only.
  - scalafmt uses the scala3 dialect, pinned at 3.11.5, matching the toolchain.
  - The fmt, check, packageJobs and dockerLocal aliases exist. `check` runs format check, compile, the contract and adversarial tests and markTestRun.
  - The Dockerfile uses a pinned tag and digest, UID 10001 and RAM percentages.
  - The build definition has no secrets, endpoints or deploy steps.
- **The human's extra items:**
  - `/secrets/` anchored (from the diff; guard-dangerous blocks a `check-ignore` probe of that path).
  - The spark-warehouse, metastore_db and derby.log ignores are present.
  - `.claude/settings.local.json` is untouched and not ignored.
  - No AWS was used.
- **Open items stated accurately:**
  - The Scala 3 vs EMR 7.x Spark 2.12 decision: build.sbt 178-189, STATUS, PROJECT_MEMORY and spark MODULE.md.
  - Docker not installed and dockerLocal unverified.
  - The check-contract.sh wiring question.
  - The factory-engineer follow-ups.
- **MODULE.md stubs:** the dependency and packaging claims match build.sbt.

ASSUMPTIONS:
- Files under `docs/agent-runs/phase-02/` are orchestrator evidence and were not reviewed for style.
- The 90-character rule applies to markdown, not to code lines.
- Touching the repo marker and refreshing the git-ignored `target/` is expected from the `check` run the work order asks for.
- I judged the three findings MINOR because the default environment is clean and the fixes are text only. The verdict is REQUEST_CHANGES because the spec asks for a complete environment input surface in the phase report.

RISKS (not reviewed or not verifiable):
- Not verified:
  - `--release` enforcement on a full JDK newer than 17.
  - The `dockerLocal` success path, whether `COPY --chmod` works on the builder the human will use, the Dockerfile digest, and the "nothing writable except /tmp" claim inside the image.
  - The download checksums against vendor pages.
  - The EMR 7.x Java, Spark and Hadoop versions in LEDGER.md and Versions.scala.
  - The Versions.scala claim that it is the LTS line that keeps the Scala 2.13 library ABI.
  - Codex-harness behaviour.
  - shellcheck on `check-contract.sh`, which is not installed.
- I did not review the evidence in the phase-02 step reports beyond the claims STATUS.md and PROJECT_MEMORY.md take from them.
- State left:
  - Repo marker mtime is 2026-11-20 05:29:12, and git-ignored `target/` output was refreshed.
  - The tracked and untracked file set is unchanged (checked against the pre-run snapshot).
  - Scratch copies and logs remain under `/tmp/claude-1000/-home-talha-dev-ScholarChain/21fb69bc-424d-4cfa-bddc-83fa4efc5c53/scratchpad/` (`rv2`, `r2rev` and `jv`).

MANUAL ACTION REQUIRED: none from this review. The open Scala and Spark runtime decision stays the human's before phase 6.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: repair round 2.
- build-engineer fixes finding 1, with the optional line 40 cleanup, and runs `sbt check` and `tests/build/check-contract.sh`.
- toolchain-engineer fixes finding 2.
- documentation-engineer fixes finding 3 and mirrors finding 1 in STATUS.md and PROJECT_MEMORY.md.
- Then a fresh code-reviewer does round 3, the last before the loop escalates to the human. Or the human accepts these MINOR items at the gate.
