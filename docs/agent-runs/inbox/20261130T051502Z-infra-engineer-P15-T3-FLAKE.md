HARNESS: claude-code
MODEL: claude-opus-5-5 (high tier default for infra-engineer, effort per work order)

STATUS: BLOCKED-ON
OWNER: infra-engineer
WORK ORDER: P15-T3-FLAKE
FILES CREATED: none in the repository; scratch timing harness only (session scratchpad)
FILES MODIFIED: none
COMMANDS RUN:
- `python3 -B -m unittest scripts/tests/test_bounded_hadoop_publication.py -v` (idle, load avg about 7 on 8 CPUs from other sessions): 15 tests OK in 65.553s, 1:05.64 wall.
- Scratch harness counting fake calls per publisher run: a sample publish spawns 154 fake `aws`/`hadoop` processes in 6.5s (about 42 ms each); verify 58-65 calls in 2.3-2.9s; replay test 154+122+58+79 calls.
- `python3 -X importtime` on the fake's imports: bare start about 22 ms, imports about 12 ms more.
TEST RESULTS: none
VALIDATION RESULTS: none; the loaded reproduction did not run and no fix was made.
ASSUMPTIONS: I read the cause as about 42 ms of interpreter start-up per fake call (sh plus a full Python start), about 150 calls per publish; scripts/lib was not changed.
RISKS: The flake is still there. Nothing was changed in the repository.
MANUAL ACTION REQUIRED: Decide whether a guard-ownership denial for a command word taken from a shell variable may be retried with literal paths.
BLOCKED-ON OWNER: human (hook policy) or factory-engineer (guard-ownership.sh)
BLOCKED-ON EVIDENCE: A scratch benchmark of the fake launcher variants used `"$PY" -ISB -c ...` and was denied:
"PreToolUse:Bash hook error: ["$CLAUDE_PROJECT_DIR"/.claude/hooks/guard-ownership.sh]: Blocked by guard-ownership hook: this command cannot be checked (a command word from a variable or substitution, a shell alias, xargs or unparsable quoting); run the plain command in your own worktree (AGENTS.md, hard rule 8 and Two-track mode; docs/agents.md section 4, two-track amendment). A denied action is a stop (AGENTS.md, Hard rules): report BLOCKED-ON with this message verbatim and stop; never reach the same result through another tool (a shell redirect, tee, cp, mv, a script or another agent)."
NEXT GATE: Resume P15-T3-FLAKE once retrying with literal command words is allowed. The planned fix is a faster fake (direct `#!python -ISB` launcher, lazy imports) plus shared class fixtures for the sealed sample run.
