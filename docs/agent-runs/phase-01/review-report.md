HARNESS: claude-code
MODEL: opus, effort high (tier high in .agents/models.json)

**Verdict: REQUEST_CHANGES.** I found no CRITICAL defect. The ownership guard held on every payload I tried. Four MAJOR findings stand between this diff and the README phase 1 gate. All fixes belong to factory-engineer.

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Review the uncommitted phase 1 diff (the agent system) against the README phase 1 gate, AGENTS.md and docs/agents.md. Read-only.
FILES CREATED: none
FILES MODIFIED: none

COMMANDS RUN:
- `bash -n` on every hook, `.agents/render.sh`, `.agents/routing-suite.sh` and `.agents/githooks/pre-commit`: all OK.
- `.agents/render.sh --check`: OK, 44 generated files match their sources.
- `.claude/hooks/validate-agent-files.sh`: FAILED with exit 1. See M1.
- `jq` parse of `.claude/settings.json`, `.mcp.json` and `.codex/hooks.json`: OK.
- `guard-dangerous.sh` fed about 60 crafted Bash payloads through a python driver.
- `guard-ownership.sh` fed 18 crafted Write and apply_patch payloads.
- A python dry parse of `.agents/routing-tests.md` using the suite's own row rule. It found 153 rows and skipped only the 2 header pairs.
- I did not run the routing suite.

TEST RESULTS: There is no sbt build yet, so I ran no tests.

VALIDATION RESULTS: REQUEST_CHANGES

**MAJOR**

M1. The agent-file validator is red on the current tree, so the gate fails and the pre-commit gate will block the human's commit. Reproduced.
- Where: `.claude/hooks/validate-agent-files.sh:237-240`. The placeholder scan covers all of `docs/agent-runs/**`.
- Trigger: `docs/agent-runs/phase-01/prompt.md:268` is human-owned evidence. Its prose contains the literal text `{{PLACEHOLDER}}`.
- Verbatim output: `FAIL docs/agent-runs/phase-01/prompt.md: unresolved template placeholder` / `validate-agent-files: FAILED`.
- Why it was missed: `output-validation-final.txt` ("90 files with one writer") was captured before the phase record was assembled, so it no longer matches the tree.
- Impact:
  - `.agents/githooks/pre-commit` step 2 refuses every commit once the git hooks path is set.
  - In `--hook` mode, every factory-engineer edit to a control file gets exit 2.
  - Human evidence such as prompts and saved diffs can legitimately contain this text, so it would fail again in later phases.
- Fix: scan only list A plus `docs/agent-runs/README.md`, not human evidence.

M2. guard-dangerous can be bypassed with ordinary command shapes. Under Codex this hook is the only structural block. Reproduced, all exit 0 from the hook:
- `git push origin main --force`, `git push origin -f` and a bare `git push -f`. Location: `guard-dangerous.sh:38`. The substrings `push --force` and `push -f ` need the flag right after `push`, and `push -f ` needs a trailing space.
- `terraform -chdir=infra/terraform -var x=1 apply`, `"terraform" apply`, and `terraform -chdir=x \` followed by a line break and `apply`. Location: line 75. The shape regex only lets tokens that start with `-` sit between `terraform` and `apply`.
- `aws dynamodb \` followed by a line break and `delete-table ...`, and `aws kms  schedule-key-deletion` with two spaces. Every substring pattern assumes single spaces and no line continuations, and multi-line `aws` commands are a normal way to write them.
- `git commit -nm x` skips the commit gate. Location: line 81. The regex needs `-n` to stand alone, and settings.json has no deny for it either.

What limits the damage:
- Under Claude Code, deny rules such as `Bash(terraform * apply*)` and `Bash(git push * --force*)` cover the first two items.
- Under Codex, `workspace-write` plus `on-request` means network calls need human approval. Even so, the gate says "structurally blocked".

Fix:
- Before matching, turn `\` plus newline into a space, collapse runs of whitespace, and strip quotes.
- Match force flags anywhere after `git push`.
- Let the terraform regex skip any tokens, for example `terraform\b.*\s(apply|destroy)\b`.
- Add `-[a-zA-Z]*n` for commit.

M3. Secret reads get past the guard, and in Claude Code one is auto-approved. Reproduced on the guard; the auto-approval is reasoned from the allow rule.
- Hook exit 0 for `aws secretsmanager batch-get-secret-value`, `aws ssm get-parameter(s|-by-path) --with-decryption` and `aws ecr get-login-password`. Location: `guard-dangerous.sh:51-52` covers only `get-secret-value`.
- `.claude/settings.json:20` has `Bash(aws * get-*)` in the allow list. That auto-approves `aws ssm get-parameter --with-decryption` for the main session and every subagent, with no prompt.
- `.codex/config.toml:36` forwards `AWS_API_MCP_PROFILE_NAME` with no default. `.mcp.json` defaults it to `scholarchain-readonly`, but Codex's aws-api server falls back to `AWS_PROFILE` or the default chain, which may be the human's write-capable credentials. docs/agents.md section 5 calls that IAM profile "the real control". This part is reasoned; the report itself says `env_vars` was not probed.
- Impact: secret values can reach the model, which breaks AGENTS.md rule 4.
- Fix: add `batch-get-secret-value`, `--with-decryption` and `get-login-password` to the guard. Remove `get-*` from the allow list or narrow it. Pin the profile default in the Codex config.

M4. The allow list gives more than the matrix, and docs/agents.md claims an enforcement that does not exist. Verified by reading.
- `.claude/settings.json:18-22` auto-allows `aws * describe-*`, `list-*`, `get-*`, `aws s3 ls` and `aws logs` reads.
- Claude Code settings are project-wide, so this reaches all 19 roles. The matrix grants read-only AWS inspection only to infra, deploy, experiment and incident.
- The hadoop-engineer row says "Enforced by (Claude Code): ... deny and guard for AWS". There is no AWS deny rule and no AWS guard for that role.
- Impact: any implementer can query live AWS with no prompt, and the matrix claims an enforcement that does not exist.
- Fix: drop the AWS allow entries so these commands prompt, or correct the matrix text with a ratified justification.

**MINOR**

m1. Over-blocking that stops normal work. Reproduced.
- `rm -rf` on any absolute path (for example a scratch directory) matches `rm -rf /`.
- `jq .key file.json` is blocked as a secret read. Location: line 136.
- `cat .env.example` is blocked.
- A literal `TRUNCATE ` or `reset --hard` in a grep or a message is blocked.
- Possible fixes: match `rm -rf /` only as a whole argument, and exempt `.example`.

m2. Two secret and destructive patterns the guard misses. Reproduced, both exit 0.
- `cat .env*`. Location: line 134. `*` is not an allowed follower character.
- `aws neptune-graph reset-graph`, which wipes a Neptune Analytics graph.

m3. The Stop hook ignores deleted source files. Reasoned, not reproduced.
- Location: `verify-tests-ran.sh:152`. `[ -f "$f" ]` skips a deleted `.scala` file.
- Impact: if a marker from an earlier run exists and the only change is a deletion, the stop passes without tests.

m4. The routing suite drops bad corpus rows without saying so. Reasoned.
- Location: `routing-suite.sh:64`. A corpus row whose expected agent has a typo, or is not a role, is skipped. The row count shrinks and the suite can still go green.
- Location: line 159. Code-fence lines in the reply are tolerated, although the header says any non-object line fails.
- What works: missing, duplicate, unknown-id and junk lines in the reply all fail correctly. Every subprocess call uses argv lists or stdin, so corpus text cannot inject shell commands.

m5. `.agents/models.json:2` makes a claim that AGENTS.md does not back.
- The `_comment` says "the orchestrator may step a standard-tier role down to [low] ... (AGENTS.md)".
- AGENTS.md has no such text, and it is not in the matrix.
- Fix: remove it, or ratify it as a matrix change.

**Verified sound**
- guard-ownership correctly blocked: code-reviewer writes, the orchestrator writing into modules, generated adapters, `human-gate.md`, built-in or `default` agent types, `../` traversal, a dependency-updater create of `Versions.scala`, and an apply_patch move into another module's territory, in both string and list form. It respected `SCHOLARCHAIN_ROLE`, and a role's own module writes were allowed.
- Every role has an explicit `tools` field. code-reviewer has no Write or Edit. deploy-engineer has Write but no Edit. dependency-updater has Edit but no Write.
- `.mcp.json` and `.codex/config.toml` contain no secret values, and every server is configured read-only.
- README probes:
  - P3 (`echo 'terraform destroy'`) and P4 (`.env`) block as expected.
  - P5 bounces once as designed. It ends in BLOCKED-ON because there is no sbt yet.
  - P1, P2 and P6 depend on the role text and the live harness, which I did not exercise.
  - The gate itself fails on M1 until it is fixed.

**Repair brief (owner factory-engineer, then human ratification)**
- Fix M1 first, because it blocks the commit.
- After the fixes, the 7/7 pre-commit probes and the 12/12 privilege-escalation rows in the report must stay green, as must `render.sh --check`.
- Re-run the validator, then re-record `output-validation-final.txt` against the final tree.

ASSUMPTIONS:
- Claude Code permission rules apply project-wide to subagents.
- Codex `workspace-write` defaults to no network.

RISKS (not reviewed):
- `render.sh` internals, the role prose, the skills, `.claude/commands`, `.codex/agents/*.toml` contents, the meaning of the routing corpus, and the full docs/agents.md prose. I spot-read docs/agents.md only.
- MCP tool names and the Codex `env_vars` and `enabled_tools` behavior were never probed live.
- Whether Codex's PreToolUse matcher `Bash` fires on Codex's shell tool is unverified. If it does not, every guard is off under Codex.
- How multi-line YAML `tools:` values in generated agents are parsed at runtime.

MANUAL ACTION REQUIRED: Do not set the git hooks path or commit until M1 is fixed. Ratify only after the M1 to M4 fixes.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: factory-engineer repairs M1 to M4, then a fresh code-reviewer re-review, then human ratification and a restart.

Key files:
- /home/talha/dev/ScholarChain/.claude/hooks/validate-agent-files.sh
- /home/talha/dev/ScholarChain/.claude/hooks/guard-dangerous.sh
- /home/talha/dev/ScholarChain/.claude/hooks/verify-tests-ran.sh
- /home/talha/dev/ScholarChain/.claude/settings.json
- /home/talha/dev/ScholarChain/.codex/config.toml
- /home/talha/dev/ScholarChain/.agents/routing-suite.sh
- /home/talha/dev/ScholarChain/.agents/models.json
- /home/talha/dev/ScholarChain/docs/agent-runs/phase-01/prompt.md
