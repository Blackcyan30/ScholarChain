HARNESS: claude-code
MODEL: claude-opus-5-5 (Claude Code `opus`, effort per work order)

STATUS: COMPLETE
OWNER: deploy-engineer
WORK ORDER: P14-S2C-PRIME, the C' apply per the P14-T28 gate C' sheet.
FILES CREATED: in `target/deploy-engineer/p14/`: `hadoop-afba930-c.json` (receipt),
`hadoop-afba930-c.log`, `hadoop-afba930-c.nocolor.log`.
FILES MODIFIED: none
COMMANDS RUN: preflight (git, gate diff, shasum, sts, list-executions, EMR); `deploy.sh`
C'; read-only Step Functions, IAM Sid, EMR and NAT reads.
TEST RESULTS: none
VALIDATION RESULTS:
- Preflight: REL clean at afba930 before and after; afba930 is an ancestor of main 5b8e5f7;
  the gate equals sheet section 3; the plan SHA-256 is 9fa24fa2...4267 and the tfvars hash
  matches; account 762197749394.
- Apply: exit 0, `Apply complete! Resources: 0 added, 2 changed, 0 destroyed.`
- Receipt: `WORKFLOW_VERIFIED afba930... 9fa24fa2...4267 False`.
- versionArn
  `arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline:5`.
- Definition dbfd22a6...71cf, binding revision afba930.
- Receipt SHA-256 657733cb1fefeaa93fad4dcaf93ee37150ce2db4c0e0b33e365ba5e222438a3f.
- Starts on: unversioned and `:5` have `StartAt ValidateRequest`, timeout 7200. The versions
  are `:1` to `:5`.
- The Sids lack `DenyHistoricalWorkflowClusterStarts`.
- Executions: only p14-hadoop-1 FAILED; no active EMR clusters; NAT one `available`.
- I did not retry the B' IAM data readback.
ASSUMPTIONS: none
RISKS: starts are on and the NAT is running, but no run has started.
MANUAL ACTION REQUIRED: the human appends the sheet section 4 lines with the versionArn and
receipt SHA above; experiment-engineer writes the p15-hadoop-100k-1 manifest.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: sheet section 4 lines and the phase 15 experiment manifest, then the run.
