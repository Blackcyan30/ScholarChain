HARNESS: claude-code
MODEL: claude-opus-5-5 (Claude Code `opus`, effort per work order)

STATUS: COMPLETE
OWNER: deploy-engineer
WORK ORDER: P15-D-C3, C at X per the P15-T37 gate-c3 sheet.
FILES CREATED: in `target/deploy-engineer/p14/`: `hadoop-76b58b1-c3.json` (receipt),
`hadoop-76b58b1-c3.log`, `hadoop-76b58b1-c3.nocolor.log`.
FILES MODIFIED: none
COMMANDS RUN: preflight (git, gate diff, shasum, sts, EMR, executions); `deploy.sh` C;
read-only Step Functions, IAM and EMR reads.
TEST RESULTS: none
VALIDATION RESULTS:
- Preflight: REL clean at 76b58b1; main ee5027e; the gate equals sheet section 2. Plan
  4e9c92ad...1f60 and tfvars 9e0b781b...5cb0 match. Account 762197749394; no active EMR or
  running execution.
- Apply: exit 0, `Apply complete! Resources: 0 added, 3 changed, 0 destroyed.`
  (`pipeline_emr[0]`, `bounded`, `pipeline_window_version[0]`).
- Receipt: `WORKFLOW_VERIFIED 76b58b1... 4e9c92ad...1f60 False`; definition
  07297dce...a8a0 (equal to the sheet); binding revision 76b58b1.
- versionArn
  `arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline:9`.
- Receipt SHA-256 fd6e625aee1cc9f6d04f6d1769ab85007845370f2ef95e96a168552d9cc084a2.
- Live: `:9` is the latest version: `StartAt ValidateRequest`, timeout 9600; it names
  p15-spark-100k-2 and not p15-spark-100k-1.
- IAM: `DenyUnapprovedWindowClusterStarts` (ScholarChainRun must be p15-spark-100k-2) and
  `DenyExpiredWindowClusterStarts` (from 2026-11-30T20:00:00Z).
- No active EMR. REL HEAD 76b58b1, status empty.
ASSUMPTIONS: none
RISKS: starts are on for p15-spark-100k-2 until 20:00Z; Neptune and the NAT are running. No
run was started.
MANUAL ACTION REQUIRED: the human appends the version ARN and receipt SHA above, then the
p15-spark-100k-2 manifest SHA from experiment-engineer.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: the three post-apply lines on main, then the p15-spark-100k-2 run before 14:00 CST.
