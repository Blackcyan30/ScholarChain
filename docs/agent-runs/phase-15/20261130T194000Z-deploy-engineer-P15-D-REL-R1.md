HARNESS: claude-code
MODEL: claude-opus-5-5 (Claude Code `opus`, effort per work order)

STATUS: BLOCKED-ON
OWNER: deploy-engineer
WORK ORDER: P15-D-REL rerun with the C14 `CURL_CA_BUNDLE` path prefix.
FILES CREATED: none (the denied command never ran; no log or receipt).
FILES MODIFIED: none
COMMANDS RUN: re-preflight (git, shasum, ECS); the deploy command was denied before it ran.
TEST RESULTS: none
VALIDATION RESULTS:
- Re-preflight: REL clean at c964343, main 481a418; plan SHA-256 15881536...23a2; no ECS
  services.
- The `deploy.sh` command carrying the C14 override path as a literal `CURL_CA_BUNDLE`
  prefix was denied by a hook before it ran.
- Nothing was applied and the plan is still unspent. REL status is empty.
- READY: not reached. There are no loader task definition or cluster ARN and no receipt.
ASSUMPTIONS: none
RISKS: none from this attempt. Neptune and the NAT are still running.
MANUAL ACTION REQUIRED: the human decides how deploy.sh gets the bundle path past the hook.
Options are a hook change by factory-engineer, the human running this one command, or a
documented variable the hook allows. I did not retry in any form.
BLOCKED-ON OWNER: factory-engineer (guard-dangerous hook), or the human.
BLOCKED-ON EVIDENCE: `PreToolUse:Bash hook error: ["$CLAUDE_PROJECT_DIR"/.claude/hooks/guard-dangerous.sh]: Blocked by guard-dangerous hook: the command touches a secret file ('alb-cert.pem'). Agents never read secrets; use the documented environment variable names instead, or ask a human.`
NEXT GATE: the human's decision on the hook; then the same release command reruns.
