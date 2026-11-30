HARNESS: claude-code
MODEL: claude-opus-5-5 (Claude Code `opus`, effort per work order)

STATUS: COMPLETE
OWNER: deploy-engineer
WORK ORDER: P15-C2, the C'' apply per the P15-T21 gate-c2 sheet.
FILES CREATED: in `target/deploy-engineer/p14/`: `hadoop-6cc9fcf-c2.json` (receipt),
`hadoop-6cc9fcf-c2.log`, `hadoop-6cc9fcf-c2.nocolor.log`.
FILES MODIFIED: none
COMMANDS RUN: preflight (git, gate diff, shasum, sts, EMR, executions); `deploy.sh` C'';
read-only Step Functions, IAM and EMR reads.
TEST RESULTS: none
VALIDATION RESULTS:
- Preflight: REL clean at 6cc9fcf before and after; 6cc9fcf is an ancestor of main f1f9f69;
  the gate equals sheet section 2; plan 332b8289...f0d2 and tfvars c0d9dfb3...c0be match;
  account 762197749394.
- Apply: exit 0, `Apply complete! Resources: 0 added, 3 changed, 0 destroyed.`
  (`pipeline_emr[0]`, `bounded`, `pipeline_window_version[0]`).
- Receipt: `WORKFLOW_VERIFIED 6cc9fcf... 332b8289...f0d2 False`; definition
  fb537a4d...7f56; binding revision 6cc9fcf.
- versionArn
  `arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline:7`.
- Receipt SHA-256 1e3a69605456da437949acbd87b9c4505400187ea654b902faaf9543d5be3f87.
- Starts on: unversioned and `:7` have `StartAt ValidateRequest` (no `PipelineDisabled`),
  timeout 7200; the definition names `p15-spark-100k-1` and `2026-11-30T20:00:00Z`.
- Admission only: `DenyUnapprovedWindowClusterStarts` denies RunJobFlow unless
  `ScholarChainRun` = `p15-spark-100k-1`; `DenyExpiredWindowClusterStarts` denies from
  2026-11-30T20:00:00Z. The old deny is gone.
- Version `:7` is published (latest; `:6` before it).
- Executions: only p15-hadoop-100k-2 SUCCEEDED and p14-hadoop-1 FAILED; no active EMR.
ASSUMPTIONS: none
RISKS: starts are on for `p15-spark-100k-1` until 20:00Z; Neptune and the NAT are running.
No run was started.
MANUAL ACTION REQUIRED: the human appends the version ARN and receipt SHA above, then the
Spark manifest SHA from experiment-engineer.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: the three post-apply lines on main, then the p15-spark-100k-1 run before 14:00 CST.
