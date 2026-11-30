HARNESS: claude-code
MODEL: claude-opus-5-5 (Claude Code `opus`, tier high, effort high)

STATUS: FAILED
OWNER: deploy-engineer
WORK ORDER: P14-S1-DEPLOY, step 1 of 5 (foundation apply); steps 2 to 5 not run.
FILES CREATED: target/deploy-engineer/p14/foundation.json, foundation.log,
foundation.nocolor.log (evidence, under the t1 worktree)
FILES MODIFIED: none
COMMANDS RUN: REL `git rev-parse HEAD`, `git status --porcelain --untracked-files=all`
(before and after); `git show refs/heads/main:docs/agent-runs/phase-14/human-gate.md`;
`shasum -a 256` of the saved plan; section 5 `scripts/deploy.sh` as written (exit 1).
TEST RESULTS: none
VALIDATION RESULTS:
- Preconditions: REL HEAD 0f323772d18261eefa75730dbc4d7c4b36f706d1, clean; gate main
  ac8469d; plan SHA-256 acdf777d...fc36d2 equals the gate and receipt: PASS.
- Account 762197749394, us-east-2, environment course.
- `scripts/deploy.sh` - FAIL, `==> deploy failed: terraform failed with exit 1`;
  receipt `OUT/foundation.json` status `APPLY_UNKNOWN`.
- No `Apply complete! Resources:` line; the log shows 153 of 154 `Creation complete`.
- Error, verbatim: `aws_cloudwatch_dashboard.course["service-health"]`, observability.tf
  line 319: `PutDashboard ... InvalidParameterInput: ... "dataPath":
  "/variables/0/label", "message": "Should NOT be longer than 30 characters"`.
- Created and live: KMS key 35048336-a90f-4ef0-beaf-0f1e492ae0f5, alias
  `alias/scholarchain-course-evidence-archive`
  (`arn:aws:kms:us-east-2:762197749394:key/35048336-a90f-4ef0-beaf-0f1e492ae0f5`, from the
  apply log, not describe-key); sfn `scholarchain-course-bounded-pipeline`; ECS cluster
  (no services); 5 DynamoDB tables; dashboards pipeline and elasticity.
- Stage, KMS describe-key, preflight, inventory: not run.
ASSUMPTIONS: `sbt check` was not re-run in REL, so REL stays clean.
RISKS: I did not run `rollback.sh`: a foundation has no previous revision to go back to,
and the work order says stop. The state is partial (153/154), and the saved plan is now
stale. Cost left running: the KMS key at $1.00 a month (already in the estimate). The
other resources have no idle cost. This is failed deploy 1 of 0f32377.
MANUAL ACTION REQUIRED: Human: decide the route. The fix is in observability.tf, so it
needs a new commit, a new plan and a new gate.
BLOCKED-ON OWNER: infra-engineer (dashboard variable label over 30 characters)
BLOCKED-ON EVIDENCE: `"dataPath": "/variables/0/label", "message": "Should NOT be longer
than 30 characters"`
NEXT GATE: new S1 gate after the infra fix and a new foundation plan
