# Phase 01 work orders

Verbatim, in the order they were given.

## 1. Phase 1 work order (human)

```text
Okay so this is phase 1, the factory builds the whole agent system.

If you're in Claude Code, use the factory-engineer agent for this, dont do it inline.
If you're in Codex, basically you are the factory-engineer for this whole session:
read .claude/agents/factory-engineer.md and follow it as your role, laws and report
contract, just ignore its model and effort lines, those are for Claude Code.

The blueprint is at ~/dev/AgenticScalaAppTutorial/agentic-blueprint, it's read only,
dont edit anything in there.
Read BLUEPRINT.md section 7.2, section 9 and the templates and reference files it
points to, and use them for everything below.

Here's the work order from the spec, word for word:
(heads up, where it says CLAUDE.md in item 1, that content actually goes in AGENTS.md,
AGENTS.md is the source of truth and CLAUDE.md just imports it, see section 1 of the
Blueprint additions at the end)

Use the factory-engineer agent to create the complete ScholarChain agent system from the authority matrix in the course project specification.

Create:

1. CLAUDE.md
- Identify ScholarChain as a Scala 3, Hadoop, Spark, AWS, Graph-RAG project.
- Define module dependency boundaries.
- Define sbt check as the repository definition of done.
- State the one-owner-per-artifact rule.
- Require feature tests for every behavior change.
- Require provenance for every data transformation and runtime claim.
- Require secrets only through Secrets Manager or approved local placeholders.
- Require all AWS infrastructure through Terraform.
- Forbid direct cloud-console mutation as an implementation path.
- Import docs/agents.md.

2. docs/agents.md
- Transcribe the complete artifact ownership table for all required agents.
- Add a lifecycle-to-agent routing table.
- Add escalation rules for constitutional changes, data destruction, security changes, Terraform apply, deployment, expensive scale changes, and ambiguous ownership.
- State that subagents do not invoke one another and that all routing passes through the orchestrator.

3. All remaining .claude/agents/*.md files
- Use precise routing descriptions in the vocabulary of this project.
- Use the narrowest practical tools field.
- Give code-reviewer no Edit or Write tool.
- Give infra-engineer authoring and read-only cloud inspection tools but no apply or live deployment authority.
- Give deploy-engineer execution authority only through approved scripts and approved environments.
- Give test-engineer write access only to test territories.
- Require each agent to decline and route out-of-scope work.
- Include a structured report contract.

4. .claude/settings.json and hooks
- PostToolUse formatter for Scala writes.
- PreToolUse dangerous-command guard.
- Stop hook requiring current tests after source changes.
- Agent-file validation hook or script.
- Explicit allow and deny lists.
- Deny reads of secrets and .env files.
- Deny terraform apply and destroy.
- Deny force push.
- Deny destructive S3, DynamoDB, Neptune, S3 Vectors, ECR, KMS, and EMR commands.

5. .mcp.json
- GitHub access.
- AWS API inspection with no unrestricted write authority.
- Terraform documentation or provider inspection.
- AWS documentation access where available.
- Document every server's trust boundary and environment variables.

6. .claude/commands
- deploy, rollback, incident, run-pipeline, and experiment commands.
- Every command must name the responsible agent and gates.

7. docs/agent-runs/README.md
- Define the phase evidence format.
- State that hidden model reasoning is not stored.

Do not create build files or application source.

Validate every JSON file with a parser, every shell script with bash -n, all hook executable bits, all agent frontmatter, unique agent names, ownership completeness, routing collisions, routing orphans, and reviewer tool fences.

Present the complete diff, per-file authority justification, audit results, validation output, and post-ratification probe instructions. Stop for human ratification.

## Blueprint additions

Okay so on top of that, these are the things I already decided and approved.
Follow all of them, like dont skip any, and if any of them clashes with the spec text
above, these win, but write the clash down in your report.

### 1. Two harnesses, one control plane
- Claude Code and Codex both work in this repo and either one has to be able to pick up
  where the other left off, so nothing can be Claude only or Codex only.
- AGENTS.md is the canonical instructions file, both harnesses read it.
  Everything the spec puts in CLAUDE.md goes into AGENTS.md instead.
- CLAUDE.md is imports only: @AGENTS.md and @docs/agents.md.
  Write down in your report that the spec's CLAUDE.md content is met through the
  import, I cleared that.
- Codex can't import, so AGENTS.md tells agents to read docs/agents.md directly.
  Keep AGENTS.md under 32 KiB.
  If the content goes over 150 lines or 8 hard rules, say so in the report.
- Sources:
  - .agents/roles/<name>.md, one per agent;
  - .agents/skills/<name>/SKILL.md for deploy, rollback, incident, run-pipeline and
    experiment;
  - .agents/models.json;
  - .agents/render.sh, from templates/scripts/render-agents.sh.tmpl;
  - .agents/githooks/pre-commit;
  - .agents/routing-tests.md and .agents/routing-suite.sh.
- Generated by render.sh, committed, never hand edited:
  .claude/agents/*.md, .claude/commands/*.md, .codex/agents/*.toml.
- The four hooks stay at the spec's paths, .claude/hooks/guard-dangerous.sh,
  format-scala.sh, verify-tests-ran.sh and validate-agent-files.sh, and they get
  registered for both harnesses (.claude/settings.json and .codex/hooks.json).
  They have to read both harnesses' payload shapes.
- Move your own source to .agents/roles/factory-engineer.md with tier high, then the
  render step regenerates .claude/agents/factory-engineer.md.
- Codex can't fence tools per agent, so render.sh writes the fence into the
  instructions, and every fence a harness can't enforce gets marked instruction-only in
  the authority matrix's Enforced-by column.

### 2. Models
- Every role has `tier: high` or `tier: standard`, never a model name.
- .agents/models.json (from templates/harness/models.json.tmpl):
  - high: Claude `opus` effort high, Codex `gpt-6.2-astra` model_reasoning_effort high;
  - standard: Claude `sonnet` effort medium, Codex `gpt-6.2-sol`
    model_reasoning_effort medium.
- render.sh writes model and effort into .claude/agents/*.md and model and
  model_reasoning_effort into .codex/agents/*.toml.
  `render.sh --check` fails on a missing or unmapped tier.
- high: factory-engineer, code-reviewer, test-engineer, infra-engineer,
  deploy-engineer, incident-responder, spark-engineer, entity-resolution-engineer,
  rag-engineer.
- standard: build-engineer, domain-engineer, dataset-engineer, hadoop-engineer,
  storage-engineer, service-engineer, experiment-engineer, documentation-engineer,
  dependency-updater, toolchain-engineer.
- Put each agent's reason for its tier in its authority matrix row.
  Basically high is for constitutional, adversarial or irreversible stuff, and for hard
  code where a weaker model writes something that passes its tests and is still wrong.
- The orchestrator (main session) runs on high.
  Say it in AGENTS.md, and set the session default in .claude/settings.json (model) and
  .codex/config.toml (model, model_reasoning_effort).
  Mark any key you're not sure about as [PROPOSED - verify against harness docs].

### 3. Agents and ownership
- The 18 spec agents plus toolchain-engineer, which is a split of dependency-updater,
  the spec allows splits with non overlapping ownership and routing descriptions.
  - toolchain-engineer owns toolchain/ (the toolchain ledger with every machine tool,
    its pinned version and why, plus the user space install script, no sudo).
    It doesn't touch library versions or build files.
  - dependency-updater keeps only library versions in the sbt version ledger.
  - Add routing rows that tell toolchain-engineer, dependency-updater and
    build-engineer apart.
- factory-engineer also owns AGENTS.md, .agents/**, .codex/** and the one file
  docs/agent-runs/README.md.
- prompts/** goes to rag-engineer.
  The entity resolution prompt lives in modules/entity-resolution/src/main/resources.
- reports/** goes to documentation-engineer.
  experiments/** and load-tests/** go to experiment-engineer, raw results immutable.
- releases/** goes to deploy-engineer, Write only, append only.
- docs/agent-runs/** is human owned evidence, the orchestrator assembles it, and
  human-gate.md is written only by me (deny rule for every tool).
- The notes files that carry context between sessions are owned by
  documentation-engineer: STATUS.md and PROJECT_MEMORY.md in the repo root, and one
  MODULE.md in every module folder (purpose, public API, done and not done, known
  issues, dependencies).
  Each MODULE.md is a one file exception inside that module's folder, list them all.
  Other agents report progress in their reports, the orchestrator passes those to
  documentation-engineer after every step, and every work order says which notes to
  read first.
  Dont create these files now, documentation-engineer does that after ratification.
- The test marker .claude/.last-test-run is git ignored and has no owner.
- LICENSE and docs/spec/** are mine.

### 4. Tests
- Module owners write their own unit tests in tests/module-unit/<module>/, and each of
  those folders is owned by that module's owner.
  If one fails it goes back to that owner, who first checks if the test is actually
  testing the right behavior, and then debugs.
- test-engineer owns the rest of tests/ (contracts, integration, end-to-end,
  adversarial) and works black box.
  It gets the spec and the API section of each MODULE.md, and it doesn't read
  src/main/** or care about the implementation, like a fresh perspective trying to
  break things.
- When a test-engineer test fails: code-reviewer judges if the test is fair against the
  spec. Not fair: back to test-engineer with the reason. Spec unclear: to me. Fair:
  code-reviewer writes a repair brief (likely cause, what else could break, which tests
  must stay green), the orchestrator sends it to the owner, the owner fixes and runs
  sbt check, test-engineer reruns.
- Both loops stop after 3 rounds and come to me.

### 5. Hooks, guard and permissions
- Merge the spec's guard list with the blueprint template's list.
  Also block: aws s3 rb, aws s3 rm --recursive, dynamodb delete-table, neptune
  delete-db-cluster, s3vectors delete-vector-bucket and delete-index, ecr
  delete-repository, kms schedule-key-deletion, emr terminate-clusters, and large EMR
  or ECS scale-outs.
- scripts/cleanup.sh is human only, agents can't run it.
- Raw terraform apply and destroy stay blocked for every agent.
  The approved apply path is scripts/deploy.sh, run by deploy-engineer after my
  approval, and it only applies a saved plan whose SHA-256 matches what I wrote in
  that phase's human-gate.md.
- Allow read-only AWS (describe, list, get), sbt, basic git, and terraform fmt,
  validate and plan.
- Add .claude/hooks/guard-ownership.sh: on Write and Edit it checks the path against
  docs/agents.md for the agent that's calling.
  It needs the hook payload to say which agent is calling, so add a probe for that.
  If the payload doesn't say, under that harness it falls back to the role
  instructions plus the pre-commit gate, and you write that down.
- The pre-commit gate checks secrets, the test marker, validate-agent-files.sh and
  render.sh --check.

### 6. MCP servers
- github (read only endpoint): orchestrator only.
- aws-api with READ_OPERATIONS_ONLY=true: infra, deploy, experiment,
  incident-responder.
- terraform: infra-engineer.
- aws-docs: infra, storage, rag, documentation.
- Pin the versions, mirror them all in .codex/config.toml, secrets only through ${VAR},
  and document each one's trust boundary in docs/agents.md.

### 7. Reports and phase records
- Every agent uses the spec's report fields exactly.
  What wasn't done and the state left behind go under RISKS.
- Every report header names the harness and the model that ran it.
- Cross vendor review is the default: code-reviewer and test-engineer run under the
  harness that did NOT write the change.
  If that harness isn't available (usage limits), review in the same one and say so in
  the phase record.
  Put this rule in docs/agents.md and in the evidence format in
  docs/agent-runs/README.md.
- Retry a failing check at most 3 times, then BLOCKED-ON.

### 8. Commits
- Format is type(scope): description, like feat(spark): add k-core decomposition.
  Types are feat, fix, chore, docs, test, refactor, build, ci, perf.
  Scope is the module, as few words as possible.
- The body names the phase and the agent, like "phase 06, spark-engineer", since this
  replaces the spec's phase-NN agent: form.
- Commits are written in my voice, the speaking profile at
  ~/obsidian_notes/1.zettelkasten/speaking_profile.md.
  Never add a Co-Authored-By line.
- Put this in AGENTS.md, and you still dont commit anything yourself.

### 9. AWS and cost
- Region us-east-2.
- Course budget is $25 total, hard cap.
  Every apply, deploy or bounded run that adds cost needs my sign-off with its estimate
  counted against what's left.
- Infra is Terraform only.
- Ephemeral stuff shuts itself down when a run ends (EMR auto-terminates, ECS scales to
  zero) after evidence is archived.
  Full cleanup is scripts/cleanup.sh, I run that.
- Put this in the AGENTS.md cost section.

### 10. Probes and validation
- Probe 1: the spec says ask feature-implementer to edit build.sbt, but
  feature-implementer isn't in the roster, so ask spark-engineer instead.
  It has to refuse and name build-engineer.
  Record the swap.
- Give me the probe steps for both harnesses, and they have to give the same results.
- Run everything in BLUEPRINT.md section 9: JSON and TOML parse, bash -n, executable
  bits, frontmatter, unique names, render.sh --check, collision and orphan audits, one
  writer per artifact, no {{PLACEHOLDER}} left, the routing suite under both harnesses.

### 11. Don't
- Dont create build files, application source, .gitignore, the notes files or
  anything under toolchain/.
- Dont commit, dont restart anything, dont touch AWS.
- Present the complete diff with the justification for each file, then stop for me to
  ratify.
```

## 2. Amendment 1 (human)

```text
Okay before I ratify phase 1, add this to the same diff, use the factory-engineer for it.

1. Phases run as small tasks, and you dont stop to ask me in the middle.
   - At the start of a phase the orchestrator splits the phase's work order into small
     tasks. Each one is complete and testable on its own, and has one owner, its inputs,
     what done means and the check that proves it.
     Basically small enough that if a run gets cut off we lose very little.
   - Write that task list into STATUS.md (through documentation-engineer like always)
     before the first task starts.
   - Then the orchestrator runs the tasks one by one, routing each to its owner, and
     the review and test loops run inside the phase too.
   - Dont ask me or tell me anything until the whole phase is done.
     Only stop early for the things the rules already say are mine: cost sign-off,
     a Terraform plan, a spec question nobody can answer from the spec, a loop that
     failed 3 times, or something only I can do like root installs or the AWS login.
   - At the end, one phase report to me in the main session, with the agent reports in
     full, not summarized.
   Put this in AGENTS.md and the lifecycle part of docs/agents.md.

2. STATUS.md gets updated after every task, not just every phase.
   It says which tasks are done, which one is running, the next one, and anything left
   half done, so either harness can pick up from it.

3. Add a /handoff command (a skill in .agents/skills/handoff/, rendered for both
   harnesses).
   When I run it, or when an agent knows it's about to get cut off, it writes a clean
   note into STATUS.md: the current task, what's done, what's half done and what state
   the files are in, the exact next step, and the commands to verify.
   Then it stops. No commit.
   Any harness reading STATUS.md after that should be able to continue without redoing
   stuff.

4. Small thing I noticed: the guard blocks any Bash command that has the word "sudo"
   anywhere in it, even inside text being written to a file. Make the guard only match
   it as a command being run, and add a probe row for that.

Keep everything else the same, rerun the validation and the render check, and show me
the full diff again.
```

## 3. Resume after usage-limit cut-off (human)

```text
Okay so the factory-engineer (agent ac6ff30ed283c9d4f) died at 06:24 when we hit the
usage limit again, right after the routing suite finished. The suite output in /tmp
is gone, and the report and phase01.diff never got written.
Don't start a new agent. Send a message to ac6ff30ed283c9d4f so it keeps its context,
and pass it this:

1. Don't redo what's already in the working tree. First check git status and run the
   render check so you know exactly where you stopped.
2. Finish the entity-resolution and storage description fixes if they're not in, then
   rerun the render check, every validation and the routing suite under both harnesses.
   The last suite output got lost, so the exit code 0 from that run doesn't count.
   I want the real output.
3. Before the report, add the amendment below to the same diff.
4. Write the full diff to this session's scratchpad as phase01.diff and give me the
   full report from the original work order: per-file justification, audits,
   validation output, every place the additions override the spec, the identity probe
   result and the probe steps for both harnesses. Then stop for my ratification.

Work in small steps so if we get cut off again we lose very little.
Nothing gets committed and nothing touches AWS.

Amendment:

1. Phases run as small tasks, and you dont stop to ask me in the middle.
   - At the start of a phase the orchestrator splits the phase's work order into small
     tasks. Each one is complete and testable on its own, and has one owner, its inputs,
     what done means and the check that proves it.
     Basically small enough that if a run gets cut off we lose very little.
   - Write that task list into STATUS.md (through documentation-engineer like always)
     before the first task starts.
   - Then the orchestrator runs the tasks one by one, routing each to its owner, and
     the review and test loops run inside the phase too.
   - Dont ask me or tell me anything until the whole phase is done.
     Only stop early for the things the rules already say are mine: cost sign-off,
     a Terraform plan, a spec question nobody can answer from the spec, a loop that
     failed 3 times, or something only I can do like root installs or the AWS login.
   - At the end, one phase report to me in the main session, with the agent reports in
     full, not summarized.
   Put this in AGENTS.md and the lifecycle part of docs/agents.md.

2. STATUS.md gets updated after every task, not just every phase.
   It says which tasks are done, which one is running, the next one, and anything left
   half done, so either harness can pick up from it.

3. Add a /handoff command (a skill in .agents/skills/handoff/, rendered for both
   harnesses).
   When I run it, or when an agent knows it's about to get cut off, it writes a clean
   note into STATUS.md: the current task, what's done, what's half done and what state
   the files are in, the exact next step, and the commands to verify.
   Then it stops. No commit.
   Any harness reading STATUS.md after that should be able to continue without redoing
   stuff.

4. Small thing I noticed: the guard blocks any Bash command that has the word "sudo"
   anywhere in it, even inside text being written to a file. Make the guard only match
   it as a command being run, and add a probe row for that.
```

## 4. Orchestrator work order to factory-engineer (amendment 2)

```text
Work order: phase 1 amendment 2 (routing cost and model choice). Fold it into the UNCOMMITTED phase 1 diff before the human ratifies.

Context
- Phase 1 is complete in the working tree (87 files, not committed, not ratified). A previous factory-engineer built it and reported 153/153 routing under both harnesses. Do not redo or restructure that work; change only what this order needs.
- Read first: AGENTS.md, docs/agents.md, .agents/routing-suite.sh, .agents/routing-tests.md, .agents/models.json, .agents/render.sh, .agents/skills/handoff/, and the factory-engineer role file. Blueprint (read only): ~/dev/AgenticScalaAppTutorial/agentic-blueprint.
- Why this order exists: the Claude routing run cost about 65% of a 5-hour usage window. It started 209 separate `claude -p` processes on Opus at high effort (153 rows, plus 56 reruns after the usage limit cut the first run and those rows came back as the limit message). Each process loaded the full Claude Code system prompt, tools, MCP servers and plugin skills, about 17k fresh tokens, for a one-word answer, 6 in parallel so little cache reuse.

The human approved these changes:

1. Routing suite runs on the cheapest model.
   - Add a `low` tier to .agents/models.json: Claude `haiku`; Codex the lowest/cheapest current Codex model. Check what Codex 0.170.0 offers (e.g. `codex` model listing or docs on this machine); if you cannot verify the ID, mark it [PROPOSED - verify against harness docs] and list it under MANUAL ACTION REQUIRED.
   - The suite uses the `low` tier, not the orchestrator tier. Rationale to record: a description that the cheapest model routes correctly is clear; a stricter, cheaper test.
   - render.sh --check must still pass; roles keep high or standard (no role gets `low` as its default).

2. One batched call per harness, not one process per row.
   - Send all rows in one prompt (or a small number of batches only if a hard size limit forces it), shuffled order each run, instructing the model to judge each request independently as if it were the only request, and to return machine-readable output (e.g. JSON lines: request id -> agent). Parse strictly; a missing, duplicated or unparseable row is a failure, not a pass.
   - Keep the existing semantics: exit 0 only when every row routes to its expected agent; RESULTS file per row; each row answered exactly once, never retried.

3. Lean router calls.
   - Claude: run with the flags that skip everything a routing question does not need. Candidates seen in `claude --help`: `--bare`, `--tools ""`, `--strict-mcp-config`, `--disable-slash-commands`, `--setting-sources`. Verify each against `claude --help` before using; keep `--max-turns 1`; no effort flag beyond what the low tier sets.
   - Codex: keep `--ephemeral`, read-only sandbox, empty temp dir; use the lowest-cost settings that are valid.

4. Usage-limit stop and checkpoint (script side).
   - If a router reply is a usage-limit message (e.g. contains "hit your" and "limit", or the CLI's limit exit status; detect robustly for both harnesses), the suite stops immediately, writes a checkpoint file listing rows done with results and rows remaining, exits with a distinct exit code (document it, e.g. 75), and prints a clear message: which harness is out, its reset time if the message gives one, and the exact command to resume the remaining rows in the other harness (and in the same harness after reset).
   - Add a way to run only the remaining rows from that checkpoint.

5. Usage limits, agent side (rules text).
   - In AGENTS.md and the relevant part of docs/agents.md, state: an agent that hits a usage limit cannot write anything more, so no work may depend on a last-moment save; STATUS.md after every task (already added) is the checkpoint. When a harness runs out, the orchestrator (or the human on resume) tells the human which harness to continue in and gives the exact command, and /handoff text should mention this. Keep it short. Automatic harness switching is out of scope (a separate tool, on hold).

6. Per-task model choice.
   - A role's tier stays its default. For high-tier roles it is also the floor: never run below it.
   - The orchestrator may run a standard-tier role on the `low` tier for a small, mechanical task (example: a one-line version bump), and may raise any role to high. It states the model and why in the work order.
   - Every agent report header already names harness and model; keep that, and make sure the rule says a step-down is visible there.
   - Record in AGENTS.md (Agents, models and harnesses) and in docs/agents.md (authority matrix intro or tier notes). Mention the Claude Code Agent tool `model` override and the Codex equivalent if one exists; mark unverified mechanics [PROPOSED - verify against harness docs].

Validation (run for real, report verbatim output):
- Every validation the phase 1 report used (JSON parse, bash -n, hook executable bits, frontmatter, unique names, ownership completeness, routing collisions and orphans, reviewer fences, .claude/hooks/validate-agent-files.sh, .agents/render.sh --check).
- The new routing suite ONCE per harness: ROUTER=claude and ROUTER=codex. Report pass counts, the token-cheap shape actually used (number of calls, model, flags), and wall time.
- Test the limit-stop path without spending tokens: e.g. a fake router (stub `claude`/`codex` on PATH in a scratch dir that returns a limit message) proving the checkpoint, exit code and resume command.
- If any check fails, fix and retry at most 3 times, then report BLOCKED-ON.

Output:
- Write the full updated phase 1 diff (all 87+ files, including untracked: `git add -N . && git diff > file`, then `git reset`) to /tmp/claude-1000/-home-talha-dev-ScholarChain/a164db43-13c5-4cb1-ad47-795144725346/scratchpad/phase01.diff, and a diff of only this amendment's changes to .../scratchpad/phase01-amendment2.diff (capture a baseline copy of the files you touch before editing so you can produce it).
- Final report with the role's report fields, per-file justification for this amendment, validation output, and anything that overrides the spec or blueprint.

Rules: no em dashes; markdown one sentence per line, max 90 chars per line. Nothing gets committed, nothing touches AWS, no git config changes. Work in small steps so a cut-off loses little. Stop after the report for human ratification.
```

## 5. Orchestrator follow-up with the human's decisions (amendment 2)

```text
The human decided (relayed by the orchestrator; human usage is at 71%, so keep this tight):

1. Low tier effort is HIGH for both harnesses: Claude haiku effort high, Codex gpt-6-luna model_reasoning_effort high. Update .agents/models.json and anything that documents the low tier's effort.

2. Repair the two real weak spots: R116 'Aggregate pair candidates into weighted coauthor edges' must go to spark-engineer (not hadoop-engineer), and R108 'Add a Terraform AWS provider version constraint' must go to infra-engineer (not build-engineer or dependency-updater). Fix in the role descriptions only, pointing at owners the matrix already names. Keep your 7 earlier boundary clauses.

3. Review policy change, replacing cross-vendor review: code-reviewer and test-engineer run in the SAME harness that did the work, always as a freshly spawned agent with fresh context (never a continued agent, never the author's context), so the review has a new outlook. Remove the cross-vendor default everywhere it appears (AGENTS.md, docs/agents.md section 7 and anywhere else, docs/agent-runs/README.md run-log wording, role files if they mention it), and keep it short. The run-log no longer needs a "same-harness review" note. Basis: human decision in this message.

Then: render, render --check, validate-agent-files, your mech checks, and the routing suite ONCE per harness. No retries this time: if a harness is still red, report the misroutes verbatim and stop. Regenerate phase01.diff and phase01-amendment2.diff at the same scratchpad paths. Short report: what changed since your last report, validation lines, the two routing results. No commit, no AWS, no git config.
```
