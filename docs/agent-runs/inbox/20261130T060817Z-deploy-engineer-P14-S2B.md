HARNESS: claude-code
MODEL: claude-opus-5-5 (Claude Code `opus`, tier high, effort high)

STATUS: COMPLETE
OWNER: deploy-engineer
WORK ORDER: P14-S2B-DEPLOY (gate B sheet `20261130T054941Z-infra-engineer-P14-T17-gate-b.md`
section 7).
FILES CREATED (OUT = t1 `target/deploy-engineer/p14`): `stage-bcafbc8.json` (c2121817...
48a946aa); `hadoop-bcafbc8-b.json` (962aefe4...3daddc72).
FILES MODIFIED: none
COMMANDS RUN: section 7 preflight plus a gate diff against section 5; `run-bounded-pipeline.sh
--stage --upload` and its receipt check; `deploy.sh`; the section 7 post-apply block;
read-only stepfunctions, ec2, kms, neptune, elbv2, ecs, s3api calls.
TEST RESULTS: none
VALIDATION RESULTS:
- REL HEAD bcafbc85a4f7fab10bf097dd268b4425a64b0c6f, clean before and after; gate on main
  cd423bb `diff` IDENTICAL to section 5; plan 39ebe2f2...98be87; manifest 1852d60c...1f2b96c;
  account 762197749394, us-east-2: PASS.
- Staging: exit 0, `VERIFIED UPLOAD 4 p14-stage-5 bcafbc8...`, sample EXISTING, four CREATED;
  four keys under `releases/bcafbc8.../jobs/` (ops 137709 bytes): PASS.
- Apply 06:06:43Z to 06:07:17Z: exit 0, no DRAIN line, `Apply complete! Resources: 1 added,
  2 changed, 0 destroyed.`; receipt `APPLIED bcafbc8... 39ebe2f2... True`: PASS.
- Security configuration NOT replaced: only `scholarchain-course-bounded-v1`, created
  `2026-11-29T22:52:28.580000-06:00` (04:52:28Z), same as preflight: PASS.
- Intent record created, id `34597af8-5a43-834c-8357-fe6fc0e5334f` (apply output): PASS.
- IAM: both `grep -c` 3; Sids keep `DenyHistoricalWorkflowClusterStarts`; default `v3`: PASS.
- State machine: versions only `:1`; one `PipelineDisabled` Fail, `PipelineStartsDisabled`;
  0 running; revisionId 133035ad...cbd equals fence proof: PASS.
- Inventory: NAT `nat-06116516f4523961f` available; EIP `eipalloc-07b89dd31b8e203e6`
  associated; aliases emr-ebs (0e680ac8), evidence-archive (35048336); no EMR, Neptune,
  load balancer or ECS service.
- For plan C: tfvars C 4b825486...9f61fc16 matches sheet section 8; binding revision bcafbc8;
  C version will be `:2`; gate C budget 24.71.
ASSUMPTIONS: none
RISKS: NAT, its IPv4 address and the EBS key bill about $0.05 an hour until NAT-off. C not
planned or applied; no EMR run started.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: infra-engineer plan C (sheet section 8), then gate C.
