HARNESS: claude-code
MODEL: claude-opus-5-5 (Claude Code `opus`, effort per work order)

STATUS: BLOCKED-ON
OWNER: deploy-engineer
WORK ORDER: P15-D-REL, the release at Z per the P15-T56 gate-sign2 sheet.
FILES CREATED: `target/deploy-engineer/p14/release-c964343.log` and `.nocolor.log` (one
line each). No receipt was written.
FILES MODIFIED: none
COMMANDS RUN: preflight (git, gate diff, shasum, plan receipt read, sts, ECS);
`deploy.sh` (refused at once); read-only ECS and ELB reads.
TEST RESULTS: none
VALIDATION RESULTS:
- Preflight: REL clean at c964343, an ancestor of main 481a418. The gate equals the sheet
  block. Plan SHA-256 15881536...23a2 matches. The plan receipt shows 65 create, 6 update and
  0 delete, with image sha256:a58dd0e1...32dc. Account 762197749394.
- `deploy.sh`: exit 1 before Terraform, so nothing was applied and the plan is still unspent.
- After: no ECS services and no load balancers; REL at c964343, status empty.
- READY state: not reached. There are no release outputs (loader task definition and
  cluster ARN).
ASSUMPTIONS: none
RISKS: none from this attempt. Neptune and the NAT are still running.
MANUAL ACTION REQUIRED: the human (or the orchestrator) names the approved CA bundle path
for `CURL_CA_BUNDLE`. I did not search for it or guess, under the earlier limit never to
print the CA bundle.
BLOCKED-ON OWNER: orchestrator (work order input), with infra-engineer for the bundle path.
BLOCKED-ON EVIDENCE: `==> deploy failed: set CURL_CA_BUNDLE to the PEM certificate file of the course ALB certificate; TLS verification is never skipped`
NEXT GATE: rerun the same command with `CURL_CA_BUNDLE=<approved path>` as a literal prefix.
