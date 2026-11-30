HARNESS: claude-code
MODEL: claude-opus-5-5 (Claude Code `opus`, effort per work order)

STATUS: COMPLETE
OWNER: deploy-engineer
WORK ORDER: P14-S2C, gate C apply per P14-T20 sheet section 6 (no image push).
FILES CREATED: `target/deploy-engineer/p14/hadoop-bcafbc8-c.json` (receipt),
`hadoop-bcafbc8-c.log`, `hadoop-bcafbc8-c.nocolor.log` (same folder).
FILES MODIFIED: none
COMMANDS RUN: section 6 preflight; `scripts/deploy.sh` step C in REL at bcafbc8;
section 6 post-apply checks; `git status` on REL after the apply.
TEST RESULTS: none
VALIDATION RESULTS:
- Preflight: REL HEAD bcafbc8, status empty, main f242395; both gates match section 4
  (24 fields, no image lines; phase 15 budget 24.01); ancestor exit 0; account 762197749394;
  no executions.
- Plan SHA-256 45d9de24fadd4cfc14053e7e8c594a432be894e2d8c466ff169767ce3f82f3dd.
- `deploy.sh` exit 0: `Apply complete! Resources: 4 added, 2 changed, 0 destroyed.`
- Receipt: `WORKFLOW_VERIFIED bcafbc85a4f7... 45d9de24... False`.
- versionArn `arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline:2`.
- definition 0cda874b...68ef35d2, binding revision bcafbc8.
- Receipt SHA-256 7c608b3b3e7b1b1c4b35488ed2c608e89580eedfaad787c5d5571cb7fb65a77d.
- Versions exactly `:1` and `:2`; Sids lack `DenyHistoricalWorkflowClusterStarts`.
- Security configuration only `scholarchain-course-bounded-v1 2026-11-29T22:52:28.580000-06:00`.
- `scholarchain-course-corpus-fetch 75 15 1 ARM_CONTAINER`; log group retention 7.
- NAT one `available` (nat-06116516f4523961f); no active EMR clusters.
- REL clean after the apply; nothing complained about `REL/scripts/target`.
ASSUMPTIONS: `sbt check` not rerun in REL, to leave the concurrent package build alone.
RISKS: the `corpus_fetch_job` output has `expiresAt` 2026-11-30T18:00:00Z, so the fetch must
start before then. The NAT gateway is still running and costs money until the window ends.
MANUAL ACTION REQUIRED: the human signs the section 7 S3 lines with the version ARN and
receipt SHA above.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: section 7 human S3 lines, then section 8 (S3 run and fetch), and the image lines.
