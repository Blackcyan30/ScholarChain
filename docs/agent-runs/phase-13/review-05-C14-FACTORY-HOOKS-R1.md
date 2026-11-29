HARNESS: claude-code
MODEL: Opus 5.5 (opus, high tier)

STATUS: BLOCKED-ON
OWNER: code-reviewer
WORK ORDER: C14-FACTORY-HOOKS-R1 re-review (C22)
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: shasum (diff 5435460d..., matches). Applied the diff in memory against HEAD; every hunk matched. Ran the patched hook tests and the validator body in memory. Probed the HEAD and patched guard-dangerous.sh through `bash -c`, with payloads built from fragments.
TEST RESULTS: patched tests: 51 ran, 0 failed (16 + 32 + 3). Validator: "validate-agent-files OK: 19 roles". `bash -n` passes on all 3 hooks.
VALIDATION RESULTS: REQUEST_CHANGES
- CRITICAL heredoc bypass: OPEN in a new form. All R0 probes now block (2), including `cat "<<'X'"`. This input passes the patched guard (0) but HEAD blocks it (2): `cat > x.py <<'E'OF` / `EOF` / `python3 -c "open('<S>')"` / `E`. The same holds for `<<'E'"OF"`, `<<"E"OF` and `<<\X'EOF'`. pure_write takes `E` as the delimiter, but the shell ends the heredoc at `EOF`, so the next line runs. Fix: only exempt when the closing quote is followed by whitespace or end of line. Owner: factory-engineer.
- NEW CRITICAL (weakens HEAD, carried over from R0 and missed there): the exclusion filter. These pass now and HEAD blocked them: `cat ':^a/../<S>'`, `cat :!a/../<S>`, `find . ! -name <S> -o -exec cat {} +`, `less -g '!a/../<S>'`. Fix: drop a value only after its own tool (git, rg, grep, find without -o or -exec), and never a value that holds `/`. Owner: factory-engineer.
- MINOR cleanup: CLOSED. The -m, PYTHONPATH and pipe forms block; the reads pass.
- MINOR settings: CLOSED.
- MINOR docs: CLOSED.
- Item 4 is intact. Terraform: partly unmet. The guard passes `<path>/terraform validate`, but no allow rule auto-runs it until toolchain-engineer pins a path.
- Deferred: `python3 -Bm course_cleanup_cli` and `__import__(...)` pass (HEAD also passed); an unquoted `git commit -m course_cleanup_x` is a false positive.
ASSUMPTIONS: Shells take the heredoc delimiter after quote removal (POSIX). I could not show it live because of the denial below.
RISKS: Not reviewed: the Codex Stop payload, an applied tree.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: factory-engineer (the hook)
BLOCKED-ON EVIDENCE: My harmless `bash -c`/`zsh -c` heredoc demo was denied verbatim: "Blocked by guard-ownership hook: this command cannot be checked (a command word from a variable or substitution, a shell alias, xargs or unparsable quoting)". I did not retry it.
NEXT GATE: factory-engineer repair, then re-review
