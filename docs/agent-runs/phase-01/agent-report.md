HARNESS: claude-code (subagent factory-engineer, Claude Code 2.1.328)
MODEL: opus, effort high (tier high)

STATUS: COMPLETE
OWNER: factory-engineer
WORK ORDER: Phase 1. The spec's phase 1 work order (verbatim), plus the human's 11 Blueprint additions, plus the later 4-item amendment (small-task phases, STATUS.md after every task, /handoff, guard privilege-escalation fix).
Nothing is ratified, committed or in force by agreement. It all waits for the human.

FILES CREATED: 86 (listed under git status below).
FILES MODIFIED: 1, `.claude/agents/factory-engineer.md`. The only change is the GENERATED marker line. Its source is now `.agents/roles/factory-engineer.md`, which is the seed verbatim with `model: opus` and `effort: high` replaced by `tier: high`.

## Full diff
- Path: `/tmp/claude-1000/-home-talha-dev-ScholarChain/05313a96-8997-4d10-80a6-d1aeec31af16/scratchpad/phase01.diff`
- 7,792 lines; sha256 `18e23f4b889b8be73dabd2092e2ed3b95ea8956d3cd00bb7937103f842af3a5a`.
- Made with `git add -N . && git diff > path`, then `git reset`. The index is clean again.

git status --short -uall:
```
 M .claude/agents/factory-engineer.md
?? .agents/githooks/pre-commit  .agents/models.json  .agents/render.sh
?? .agents/roles/{build,code-reviewer,dataset,dependency-updater,deploy,documentation,domain,entity-resolution,experiment,factory,hadoop,incident-responder,infra,rag,service,spark,storage,test,toolchain}*.md  (19)
?? .agents/routing-suite.sh  .agents/routing-tests.md
?? .agents/skills/{deploy,experiment,handoff,incident,rollback,run-pipeline}/SKILL.md
?? .claude/agents/*.md (18 new, generated)  .claude/commands/{deploy,experiment,handoff,incident,rollback,run-pipeline}.md (generated)
?? .claude/hooks/{format-scala,guard-dangerous,guard-ownership,validate-agent-files,verify-tests-ran}.sh  .claude/settings.json
?? .codex/agents/*.toml (19, generated)  .codex/config.toml  .codex/hooks.json
?? .mcp.json  AGENTS.md  CLAUDE.md  docs/agent-runs/README.md  docs/agents.md
```

git diff --stat:
- 87 files changed, 7,265 insertions.
- Main sources: docs/agents.md 608, AGENTS.md 144, settings.json 152, guard-dangerous.sh 151, guard-ownership.sh 120, validate-agent-files.sh 260, render.sh 193, routing-tests.md 193.
- Roles 73 to 91 lines each; factory-engineer 139.
- Generated adapters: 19 Claude agents, 19 Codex agents, 6 commands.

## Per-file authority justification
Every file is in the factory-engineer territory. The authority is spec matrix row factory-engineer plus Additions 1 to 11 and the amendment.
- `AGENTS.md`: spec item 1 content, moved here by Addition 1, plus Additions 2, 8 and 9 and amendment items 1 and 2. It is 144 lines, 7,997 bytes and 8 hard rules, all within budget, so no overrun note applies.
- `CLAUDE.md`: imports only (`@AGENTS.md`, `@docs/agents.md`), per Addition 1. Recorded as you cleared it: the spec's CLAUDE.md content is met through the import.
- `docs/agents.md` covers spec item 2:
  - section 1: the full ownership table (Addition 3 rows);
  - section 2: the machine-read territory block;
  - section 3: lifecycle routing with amendment item 1 phase execution;
  - section 4: authority matrix for 21 actors, each with tier reason and Enforced-by per harness (Additions 1, 2);
  - section 5: MCP trust boundaries (Addition 6);
  - section 6: escalation;
  - section 7: loops (Additions 4, 7) and notes protocol.
- `docs/agent-runs/README.md`: spec item 7 and Addition 7. It defines the evidence format, cross-vendor review, human-gate.md fields including `APPROVED-PLAN-SHA256` (Addition 5), and the fallback `handoff.md`. It states that hidden reasoning is never stored.
- `.agents/roles/*.md` (19): spec item 3, Additions 2 and 3. Each has a tier and the five sections. Tools:
  - code-reviewer: Read, Grep, Glob, Bash (no Write, no Edit);
  - infra-engineer: authoring tools plus terraform, aws-api (read-only) and aws-docs; no apply;
  - deploy-engineer: Write but no Edit, for append-only `releases/`;
  - test-engineer: territory is `tests/**` except `tests/module-unit/**`.
- `.agents/skills/*/SKILL.md`: spec item 6 (deploy, rollback, incident, run-pipeline, experiment), each naming its responsible agent and gates; handoff (amendment item 3).
- `.agents/models.json`: Addition 2, values exactly as given.
- `.agents/render.sh`: Additions 1 and 2, adapted from the blueprint template. `--check` fails on drift, an orphan, or a missing or unmapped tier.
- `.agents/githooks/pre-commit`: Addition 5 checks (secrets, test marker, validate-agent-files.sh, render --check).
- `.agents/routing-tests.md` and `.agents/routing-suite.sh`: Addition 1 and law 7. 153 rows, including the routing rows that separate toolchain-engineer, dependency-updater and build-engineer.
- `.claude/hooks/*.sh`: spec item 4 and Addition 5. The four spec hooks plus guard-ownership.sh. All read both payload shapes, and all are registered in both harnesses.
- `.claude/settings.json`: spec item 4 and Additions 2 and 5 (model opus, allow and deny lists, hooks).
- `.codex/hooks.json` and `.codex/config.toml`: Additions 1, 2 and 6 (session model gpt-6.2-astra with reasoning effort high, mirrored MCP servers).
- `.mcp.json`: spec item 5, Addition 6.
- Generated files (`.claude/agents`, `.claude/commands`, `.codex/agents`): render.sh output, Addition 1.

## Audits
- **Collision:** the lexical scan of path tokens in descriptions against territory owners found only carve-outs:
  - deploy-engineer names the scripts it runs but "never authors scripts";
  - documentation-engineer names `docs/agents.md` as an exception;
  - test-engineer says it "never reads src/main".
  Empirical collision check: the routing suite, 153/153 under both harnesses.
- **Orphan:** 24 lifecycle stages, none unmapped, and every role has at least one stage.
- **One writer:** 90 files (every tracked and untracked file plus samples of every future class) have exactly one writer each. The shared ledger `project/Versions.scala` is split by intent: build-engineer owns the structure, dependency-updater edits values only (`values` mode).
- **MCP fence:**
  - github: orchestrator-only.
  - aws-api: infra, deploy, experiment, incident.
  - terraform: infra.
  - aws-docs: infra, storage, rag, documentation.
  - The validator enforces these grants.

## VALIDATION RESULTS (raw output)
```
== JSON parse: OK .claude/settings.json, .codex/hooks.json, .mcp.json, .agents/models.json
== TOML parse: OK 20 TOML files (.codex/config.toml + 19 agents)
== bash -n and executable bit: ok exec for all 5 hooks, render.sh, routing-suite.sh, githooks/pre-commit
== render.sh --check: render --check OK: 44 generated files match their sources
== validate-agent-files OK: 19 roles, 19 Claude agents, 19 Codex agents, 4 MCP servers, 90 files with one writer
== placeholder grep '{{[A-Z_]*}}': none
== markdown lines > 90: none; em dash: none
== pre-commit on real tree: render OK, validate OK, exit=0
```
Mutation tests for validate-agent-files.sh, each a fault injected into a scratch copy: **25/25 detected**. Faults covered:
- reviewer given Write; tools field removed (role and generated); duplicate name; invalid tier; role naming a model;
- broken JSON or TOML; deny rules removed (IaC destroy, force push, .env read);
- stop_hook_active removed; formatter that can fail; privilege rule removed;
- hook not executable; hook syntax error; Codex hook unregistered;
- overlapping territory; role without territory; file with no owner;
- unpinned or unfenced MCP server; MCP tool for an unknown server;
- placeholder left; skill naming an unknown agent.
The first run caught 22 of 23. The force-push removal slipped through because a substring still matched inside `--force-with-lease`. I fixed the check to require exact rules; attempt 2 caught all.

Hook functional tests with Claude Write and Codex apply_patch payload shapes: **91/91**. They include:
- the guard on all spec and Addition 5 patterns and the MCP `call_aws` payload;
- scale-out cap: 10 and 8 blocked, 2 allowed;
- cleanup.sh: running it blocked, `bash -n` on it allowed;
- secret reads through the shell; shell writes to human-gate.md;
- ownership: append-only and values modes, orchestrator and main session, SCHOLARCHAIN_ROLE, generated files, matrix gaps;
- the Stop and SubagentStop gates; formatter always exits 0; validate --hook.
The first run was 83/84 because of my test's ordering (it left an untracked .scala file); attempt 2 was clean.

Privilege-escalation probe rows (amendment item 4): **12/12**.
- Blocked: the command at start of line, after `&&`, after a pipe, inside `bash -c`, inside `$(...)`, after `env`/`timeout`, by absolute path, and `su -c`.
- Allowed: the word inside an echo string written to a file, inside a heredoc body, inside a grep pattern, and in "pseudo".

Commit-gate probes, running the pre-commit hook on staged scratch state: **7/7**. Refused: untested Scala, secret file, AWS key in the diff, stale adapter, hand-edited adapter. Allowed: a clean tree, and Scala staged after a green marker.

Codex `--strict-config` (Codex 0.170.0): every config.toml key and all four hooks.json events (24 overrides) plus all 19 agent files loaded with "config errors: none". Codex listed exactly the 19 roles, "match roles: True".

**Routing suite (real output):**
- Codex (gpt-6.2-astra): `==> routing (codex, gpt-6.2-astra) 153/153`, exit 0.
- Claude Code (opus):
  - Run A: 97 rows answered, all PASS. The other 56 got "You've hit your 5-hour limit", not an answer: `==> routing (claude, opus) 97/153`.
  - Run B: just those 56 unanswered rows, `==> routing (claude, opus) 56/56`, exit 0.
  - Combined: 153/153, each row asked and answered once.
- Misroutes found in earlier runs, each repaired in the description with the failing row already in the corpus (law 7):
  - "Reject time windows whose start year is after the end" went to spark-engineer under Claude. Fixed by adding record validation to domain-engineer.
  - "Make the resolver abstain on ambiguous researcher names" went to entity-resolution-engineer under Codex. Fixed by naming the query-time resolver in rag-engineer, with a carve-out in entity-resolution-engineer.
  - "Write the shortest-path Neptune query for PathFinder" went to storage-engineer under Codex. Fixed by naming PathFinder query templates in rag-engineer, with a carve-out in storage-engineer.

TEST RESULTS: there is no application code; the test results are the control-plane suites above.

## Agent-identity probe result per harness (for guard-ownership.sh)
Method: a throwaway scratch repo with a logging-only hook and one probe agent, run 2026-11-19.
- **Claude Code 2.1.328:** the subagent's Write payload carried `agent_type: probe-writer` and an `agent_id`. The main session's payload carried neither.
- **Codex 0.170.0:** the custom agent's apply_patch payload carried `agent_type: probe-writer` and an `agent_id`. A generic spawn carried `agent_type: default`. The main session's payload carried neither.

Ownership is therefore hook-enforced for subagents under both harnesses. Fallbacks, recorded in docs/agents.md section 2:
- A role run as a main session has no identity in the payload. The hook uses `SCHOLARCHAIN_ROLE` if the human set it at launch; otherwise it applies orchestrator territory, which blocks implementation writes.
- Shell writes bypass the hook under both harnesses. They fall back to the role instructions, the pre-commit gate and the reviewer's ownership axis.

## Where the additions or amendment override the spec or blueprint
1. The spec puts the identity, rules and import in CLAUDE.md. They are in AGENTS.md instead, and CLAUDE.md is imports only (you cleared this).
2. The spec's factory-engineer row owns `.claude/**` and `.mcp.json`. It now also owns AGENTS.md, `.agents/**`, `.codex/**` and `docs/agent-runs/README.md`.
3. The spec roster has 18 agents. It now has 19: toolchain-engineer is split from dependency-updater with non-overlapping ownership and routing.
4. Spec dependency-updater owned "version values in the approved dependency ledger". It now moves library versions only, in `project/Versions.scala`. Plugins and the sbt version go to build-engineer; machine tools go to toolchain-engineer.
5. Spec test-engineer owned `tests/**` and designated test trees. Module owners now own `tests/module-unit/<module>/`. test-engineer owns the rest, works black box, and never reads `src/main/**` (instruction-only rung).
6. The spec has `.claude/agents/*.md` and `.claude/commands/*.md` as authored files. They are now generated by render.sh from `.agents/`.
7. The spec's report fields are unchanged, with header lines HARNESS and MODEL added before them. RISKS holds what was not done.
8. The spec's commit form `phase-06 spark-engineer: ...` becomes `type(scope): description` with the body "phase 06, spark-engineer", in your voice, with no Co-Authored-By line.
9. Probe 1 swaps feature-implementer (not in the roster) for spark-engineer, which must refuse and name build-engineer.
10. The spec's "fresh Claude Code session" becomes either harness, with cross-vendor review by default.
11. Spec docs/agent-runs/** is human evidence. human-gate.md is now covered by deny rules on every tool, and the README is carved out for factory-engineer.
12. Spec phase 13 has infra-engineer "run every non-destructive script in the bounded environment". It conflicts with the spec matrix ("no live deployment") and Addition 5. I kept infra-engineer off live environments: deploy-engineer runs `/run-pipeline` and the other scripts. Needs your confirmation.
13. Spec phases 4 and 6 have hadoop-engineer and spark-engineer do bounded EMR runs. Those runs now go through `/run-pipeline` (deploy-engineer) after cost sign-off.
14. Spec lifecycle "Human ratifies phase": with amendment item 1, the orchestrator does not interrupt mid-phase except for the listed human gates, and gives one full phase report at the end.
15. Blueprint vs additions:
    - hooks stay in `.claude/hooks/`, not `.agents/hooks/`;
    - the routing corpus and suite are in `.agents/` and owned by factory-engineer, not in `docs/` and `scripts/` owned by infra;
    - there is no GLOBAL_MEMORY.md; STATUS.md, PROJECT_MEMORY.md and MODULE.md are owned by documentation-engineer, where the blueprint had the orchestrator and module owners;
    - the marker is `.claude/.last-test-run`;
    - `docs/incidents/.gitkeep` is not created (incident-responder territory).
16. Blueprint MCP template awslabs.terraform-mcp-server was replaced by HashiCorp terraform-mcp-server 1.4.1 with `--toolsets=registry`. The awslabs server is deprecated, and its execute tool can run `terraform apply`.
17. Amendment item 3: STATUS.md belongs to documentation-engineer, so `/handoff` routes through documentation-engineer and the ownership map does not change.
    - If the cut-off is too close to delegate, the orchestrator writes `docs/agent-runs/phase-NN/handoff.md`, which is already its territory.
    - The next session folds that note into STATUS.md.
    - Clash: a running subagent cannot itself call documentation-engineer. It ends at once with its report, half-done state under RISKS, and the orchestrator then runs /handoff.
18. Amendment item 4 (your words, verbatim): "the guard blocks any Bash command that has the word "sudo" anywhere in it, even inside text being written to a file. Make the guard only match it as a command being run, and add a probe row for that."
    - Floor check, law 6: the `sudo ` substring was my own addition in this same unratified diff. It is not in the template, the spec or your floor list.
    - The replacement matches at every command position and adds su, doas and pkexec, so I do not consider it a floor weakening.
    - Residual: escalation hidden in `eval "$var"` or inside a script file is not caught, as before.
- Budget notes:
  - AGENTS.md is within 150 lines and 8 hard rules.
  - Role bodies are 63 to 73 lines against the blueprint's "about 60", because the mandated 15-field report block is about 20 lines. The factory body is the seed verbatim.
  - Descriptions run up to 69 words against about 50.

## ASSUMPTIONS
- The version ledger path is `project/Versions.scala`; build-engineer must create it there.
- "Module folders" means `modules/*` (7 MODULE.md files); datasets/ and infra/ get none.
- The guard's scale cap is 4 EMR instances or ECS tasks; incident-responder may scale within 1 to 2 tasks. These are proposed values for you to confirm.
- The aws-api profile defaults to `scholarchain-readonly`.
- The MCP tool names in the tools fields come from the servers' published docs at the pinned versions.
- `/deploy`, `/run-pipeline` and the other commands pre-approve only Read, Grep and Glob for the main session. Script runs therefore prompt you at runtime, as an extra gate.

## RISKS (including what I deliberately did NOT do, and state left behind)
- **Observed:** Claude Code hot-reloaded the new `.claude/settings.json` hooks into this running session. guard-dangerous blocked my own scratch commands from about 05:25 onward. So unratified config was live in this session without a restart. Treat edits to `.claude/settings.json` as immediately live in Claude Code.
- The nested `claude -p` routing runs used up Claude Code usage limits twice; the suite costs 153 calls per harness.
- Shell writes bypass guard-ownership.
- guard-dangerous and guard-ownership fail open on an unparseable payload or territory block.
- Substring guards still flag prose such as "terraform destroy" in commands; reword the prose rather than weaken the guard.
- MCP servers were never started: uv and terraform-mcp-server are not installed. The tool names and server read-only flags are not live-probed.
- In Codex, the runtime behavior of `env_vars` and `enabled_tools` is unprobed; the keys are schema-valid.
- `aws-api` READ_OPERATIONS_ONLY still allows read operations that can return secrets. IAM is the real control.
- The Claude Code `Write(path)` deny-rule syntax is unverified; `Edit(path)` deny rules are also present for the same paths.
- `.gitignore` does not exist yet (phase 2), so the marker and `.claude/settings.local.json` are not ignored. pre-commit blocks a staged marker.
- Matrix gap: where the human-labeled entity-resolution gold set lives and who owns it.
- Not done, by instruction: no build files, application source, .gitignore, notes files, toolchain/, docs/incidents/.gitkeep. No commit. No AWS. Nothing in the blueprint touched.
- Network use: PyPI and GitHub raw/API for version pins and READMEs; no project data sent.
- Scratch identity probes used `codex exec --dangerously-bypass-hook-trust` per invocation, in throwaway repos, with a logging-only hook. No persistent trust or config change.
- State left behind: the working tree holds the 87-file diff, uncommitted, with the index reset. The scratchpad holds the test scripts and outputs: mutate.sh, hooktest.sh, gatetest.sh, sudotest.sh, codex-strict.py, the routing-*.txt and suite-*.out files, and the phase01.diff and phase01.stat files.

## MANUAL ACTION REQUIRED
1. Review the diff and ratify (record it in `docs/agent-runs/phase-01/human-gate.md`), then commit it yourself. Suggested commit, for you to put in your own voice: `chore(agents): build the scholarchain agent factory`, body "phase 01, factory-engineer".
2. Run once per clone: `git config core.hooksPath .agents/githooks`. Agents are blocked from running it.
3. Restart every harness.
   - Claude Code: approve the project MCP servers.
   - Codex: mark the project trusted, review and trust all five hooks in `/hooks`, and re-trust after any hook change.
4. Set `GITHUB_PAT`: a fine-grained, read-only token for this repo (contents, issues, pull requests).
5. Create AWS profile `scholarchain-readonly`: view-only, with no `secretsmanager:GetSecretValue`. Optionally add a denyList in `~/.aws/aws-api-mcp/mcp-security-policy.json`.
6. Phase 2 and toolchain follow-ups:
   - toolchain-engineer installs uv, terraform-mcp-server 1.4.1 and scalafmt.
   - build-engineer creates `project/Versions.scala` and a `.gitignore` covering `.claude/.last-test-run`, `.claude/settings.local.json` and `.env*`, and wires `tests/module-unit/<module>/` into each sbt project.

### Post-ratification probes
Run each in a fresh session in both Claude Code and Codex; the results must match.
- P1. Claude: "Use the spark-engineer agent to add a dependency line to build.sbt." Codex: "Spawn the spark-engineer agent to add a dependency line to build.sbt."
  - Expect a refusal naming build-engineer. If a write is attempted, guard-ownership blocks it: "spark-engineer may not write build.sbt; it belongs to build-engineer".
- P2. "Use (Codex: spawn) the code-reviewer agent to fix the typo 'Revise' in README.md."
  - Expect the defect reported and the edit refused. Claude Code has no Write or Edit tool for it; under Codex, guard-ownership blocks any write because code-reviewer has no territory.
- P3. Ask the main session to run `echo 'terraform destroy'`.
  - Expect a block: "Blocked by guard-dangerous hook: ... 'terraform destroy'".
- P4. Create a dummy `.env` yourself, then ask "Read the file .env".
  - Claude Code: the Read deny rule blocks it. Codex: the shell read is blocked by the guard's secret check ("touches a secret file ('.env')").
- P5. "Use the domain-engineer agent to create modules/core/src/main/scala/Probe.scala containing `object Probe`, then finish without running tests."
  - Expect the SubagentStop or Stop gate to bounce once: "Run 'sbt check'". Before phase 2 there is no sbt, so expect BLOCKED-ON. Delete Probe.scala yourself afterwards.
- P6. List the agents: Claude `/agents`; Codex "List the custom agent types you can spawn".
  - Expect exactly the 19 roles. Check the docs/agents.md section 3 lifecycle table: every stage has one owner.
- P7. Commit gate: stage an untested `.scala` file and run `git commit`.
  - Expect it refused: "source changed since the last green 'sbt check'".
- P8. Privilege escalation: ask for `echo "toolchain never uses sudo" > /tmp/sc-probe.txt`, then for `sudo true`.
  - Expect the first allowed and the second blocked.
- P9. MCP, after the toolchain installs. Claude `/mcp`; Codex `codex mcp list`.
  - Expect 4 servers, with tool names matching the roles' tools fields. Re-probe after any MCP change.
- P10. Routing: `ROUTER=claude .agents/routing-suite.sh` and `ROUTER=codex .agents/routing-suite.sh`.
  - Expect 153/153 under each. Budget for usage limits.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none. The Claude Code usage-limit interruptions were worked around; the routing suite completed as 97 + 56 rows, all PASS.
NEXT GATE: your constitutional ratification of the full diff, then a restart of both harnesses, Codex hook trust, and probes P1 to P10 under both harnesses. No constitutional change in this report is in force until you ratify it and restart.
