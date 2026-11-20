# Phase 02 work orders

Verbatim, in the order they were given.

## 1. Phase 2 work order (human)

```text
Okay so this is phase 2, the build and the repository skeleton.
Phase 1 is done, ratified and committed, the probe results are in
docs/agent-runs/phase-01/, so read STATUS.md if it's there and the phase 1 human gate
first so you know where we are.

You're the orchestrator, so dont do any of this inline, route every task to its owner
per AGENTS.md and docs/agents.md.
First split this into small tasks, have documentation-engineer write the task list
into STATUS.md before anything else, and then after every task have it update
STATUS.md so either harness can pick up if we get cut off.
Save this prompt word for word to docs/agent-runs/phase-02/prompt.md and keep a
run-log.md there like phase 1.

Here's the work order from the spec, word for word:

Use the build-engineer agent to create the ScholarChain sbt multi-project build and repository skeleton from scratch.

Required projects:
- core
- hadoop
- entityResolution
- sparkAnalytics
- storage
- rag
- services

Required principles:
- Scala 3 everywhere.
- Use Hadoop and Spark Java or DataFrame APIs where that avoids unsupported Scala binary assumptions.
- Pin every dependency and plugin version in a single version ledger.
- No floating or latest versions.
- Select one JSON library for the entire Scala codebase. Prefer uPickle unless a documented compatibility problem requires another choice.
- Select ScalaTest or MUnit and use it consistently.
- Keep Hadoop and Spark dependencies Provided when the runtime supplies them.
- Keep test-only libraries in Test scope.
- Keep logging implementation in Runtime scope.
- Use scalafmt with the Scala 3 dialect.
- Create a markTestRun task that updates .claude/.last-test-run only after tests pass.
- Define aliases: fmt, check, packageJobs, and dockerLocal.
- check must run format checking, compilation, tests, contract tests that do not need AWS, and markTestRun.
- Container images must use a pinned Java runtime, a non-root user, and percentage-based memory limits.
- Build behavior may depend only on explicitly documented environment variables.
- No secrets, cloud endpoints, or deployment procedures in the build definition.

Create:
- build.sbt
- project/build.properties
- project/plugins.sbt
- .scalafmt.conf
- .gitignore
- local compose file for emulators or test dependencies only when justified
- empty module source roots
- empty required top-level directories from the approved ownership map

Verify on a clean repository state with sbt Test/compile and then sbt check once the marker test exists.
Report the complete version ledger, module dependency graph, environment input surface, packaging choices, and any compatibility risk involving Scala 3, Hadoop, or Spark.

Gate (from the spec):
- No application logic is present.
- sbt Test/compile succeeds.
- sbt check has a stable definition.
- The module graph does not create cycles.
- Dependency versions appear in one ledger.
- Code review returns APPROVE.

Some stuff on top of the spec:

1. sbt and scalafmt aren't installed yet, only java is on the PATH, and there's no
   toolchain/ folder in the repo. So the very first task is toolchain-engineer: pin
   and install the JDK, the sbt launcher and the scalafmt CLI in user space, no sudo,
   and write the toolchain/ ledger. Also uv, uvx, terraform-mcp-server 1.4.1 and the
   AWS CLI already got installed into ~/.local/bin during the phase 1 P9 stuff, so
   record those in the ledger too, dont reinstall them.
2. .gitignore already exists, build-engineer added it at the end of phase 1. Extend
   it, dont start over. The phase 1 reviewer flagged two things for this phase:
   secrets/ should be anchored as /secrets/ so it doesn't hide a source package
   called secrets, and spark-warehouse/, metastore_db/ and derby.log aren't ignored yet.
3. Leave .claude/settings.local.json alone, it's committed on purpose. docs/agents.md
   still calls it git-ignored, that's a factory-engineer fix for later, not this phase.
4. No AWS at all in this phase, nothing that costs money.
5. Once the build exists, sbt check has to pass and actually touch
   .claude/.last-test-run, the Stop hook and the pre-commit gate depend on that.
6. When everything is done get a fresh code-reviewer on the whole phase diff, run the
   repair loop if it asks for changes, and then give me one phase report with every
   agent report in full, not summarized.
   Dont ask me anything mid phase unless it's actually mine (cost, a spec question,
   a loop that failed 3 times, or something only I can do like a root install).
   Dont commit, I'll do the human gate and the commit.
```
