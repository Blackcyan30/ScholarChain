HARNESS: claude-code
MODEL: claude-opus-5-5 (Claude Code `opus`, effort per work order)

STATUS: COMPLETE
OWNER: deploy-engineer
WORK ORDER: P15-D-A3, A at X per the P15-T35 gate-a3 sheet.
FILES CREATED: in `target/deploy-engineer/p14/`: `hadoop-76b58b1-a3.json` (apply receipt),
`hadoop-stage-76b58b1.json` (staging receipt), and their `.log` files, plus
`hadoop-76b58b1-a3.nocolor.log`.
FILES MODIFIED: none
COMMANDS RUN: preflight (git, gate diff, shasum, sts, EMR, executions); `deploy.sh` A;
read-only Step Functions and IAM reads; the sheet section 3 staging command, verbatim.
TEST RESULTS: none
VALIDATION RESULTS:
- Preflight: REL clean at 76b58b1; 76b58b1 is an ancestor of main ac0804f; the gate equals
  sheet section 2. Plan 20b99a86...340c, tfvars 50d5aaeb...8fea and manifest 844ff3e0...e89a
  match. Account 762197749394; no active EMR and no running execution (p15-spark-100k-1
  FAILED).
- Apply: exit 0, `Apply complete! Resources: 0 added, 3 changed, 0 destroyed.`
  (`pipeline_emr[0]`, `bounded`, `pipeline_window_version[0]`).
- Apply receipt: `APPLIED 76b58b1... 20b99a86...340c`, no fence and no workflow block.
  SHA-256 975d110e...9200.
- Live workflow: unversioned and `:8` read `PipelineDisabled` (`Fail
  PipelineStartsDisabled`, the only state), timeout 9600. `:8` is the latest version.
  `DenyHistoricalWorkflowClusterStarts` is back and the window statements are gone.
- Staging: exit 0, `VERIFIED 76b58b1... p14-stage-11 844ff3e0...e89a`. Four objects `CREATED`,
  sample `EXISTING`; estimate 0.01, budget 22.66. SHA-256 7c605c94...aa36.
- After: REL HEAD 76b58b1, status empty; no active EMR.
ASSUMPTIONS: none
RISKS: Neptune and the NAT are still running (about $0.21 an hour, per the sheet).
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: infra-engineer plans B at X with both receipts, then the human signs B.
