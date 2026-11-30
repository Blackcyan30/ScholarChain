HARNESS: claude-code
MODEL: claude-opus-5-5 (opus), high tier

STATUS: COMPLETE
OWNER: factory-engineer
WORK ORDER: P17-T5, plus the coordinator's fifth preamble step and the human's C14
override (write to the inbox with a literal path, revert after save)
FILES CREATED: docs/agent-runs/inbox/20261130T104500Z-factory-engineer-P17-T5-diff.diff
(F1 plus T5 plus preamble step 5, against HEAD, 20 files, 424 lines)
FILES MODIFIED: none left in the tree; all edits live only in the diff file.
The diff changes CLAUDE.md (names ScholarChain and DBLP, imports `@docs/agents.md`).
It changes AGENTS.md (context map per harness, one fresh orchestrator session per phase).
It changes docs/agents.md (section 3 step 6, the orchestrator entry, the section 6 guard
note, and a fifth step in the section 7 preamble with the pinned Terraform PATH prefix).
It changes `.agents/roles/code-reviewer.md` (Bash is read-only) and its rendered adapters.
It changes guard-dangerous.sh (every AWS delete or terminate, Neptune delete or reset)
and test_guard_dangerous.py (new class GuardAwsDeleteTest).
It also carries the F1 preamble lines in 4 role files and their adapters.
COMMANDS RUN: .agents/render.sh; the checks below; `git diff HEAD -- <paths> > <diff>`;
`git apply --check --reverse <diff>`.
TEST RESULTS:
- `python3 -B -m unittest discover -s .claude/hooks -p 'test_guard_dangerous.py'` -
  Ran 14 tests, OK (the HEAD hook fails 17 subtests: red first)
- the same for `test_guard_ownership.py` - Ran 32 tests, OK
- the same for `test_verify_tests_ran.py` - Ran 3 tests, OK
VALIDATION RESULTS:
- `.claude/hooks/validate-agent-files.sh` - OK: 19 roles, 19 Claude, 19 Codex, 4 MCP
- `.agents/render.sh --check` - OK: 44 generated files match their sources
- `ROUTER=claude .agents/routing-suite.sh` - routing (claude, haiku) 158/158, exit 0
- `ROUTER=codex .agents/routing-suite.sh` - routing (codex, gpt-6.2-sol) 158/158, exit 0
- `grep -c '@docs/agents.md' CLAUDE.md` - 1
- bash -n, executable bit, JSON parse, TOML parse - OK
- `git apply --check --reverse` on the diff - OK
ASSUMPTIONS: The plan's done means ratify the fresh-session rule.
The blanket AWS delete block is intended: no script or run record relies on one.
RISKS: The token cost of `@docs/agents.md` is about 16K tokens (62,175 characters).
Claude Code's startup load goes from about 5K to 21K tokens per session and subagent.
Codex is not affected.
This reverses the ratified token-use amendment of commit 3c00e13.
No cheaper form satisfies R06, because the literal import loads the whole file.
Option B is to move section 2 and the section 4 role entries out, for about 8K tokens.
It touches the hooks and risks O01 and R08, so it is not advised before the tag.
Option C is to skip the import and explain R06 in the P17-T6 note, for 0 tokens.
The new patterns also match prose in heredocs, a known false positive.
The Terraform PATH points into track-2's `target/`, which `sbt clean` could remove.
MANUAL ACTION REQUIRED: At the Phase 15 restart, the human ratifies with these steps:
`git apply` this diff, then the checks above, then the commit.
After that, restart every harness, re-trust the Codex hooks and rerun R06, R03 and F03.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none (the earlier denial of a `$TS` path was resolved by C14)
NEXT GATE: Phase 15 restart: the human ratifies, then restarts every harness
