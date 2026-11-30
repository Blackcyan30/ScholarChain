HARNESS: claude-code
MODEL: claude-opus-5-5 (Claude Code `opus`, tier high, effort high)

STATUS: FAILED
OWNER: deploy-engineer
WORK ORDER: P14-S2-DEPLOY. Preflight and staging passed. The apply failed part way. Post-apply checks were not met. S3 was not started.
FILES CREATED (OUT = t1 `target/deploy-engineer/p14`): `stage-034d2af.json` (VERIFIED, ac1aa089...e0e4) and `.log`; `hadoop-034d2af.json` (APPLY_UNKNOWN, 43ea47bf...6279) and `.log` (2ac007f1...5074)
FILES MODIFIED: none
COMMANDS RUN: the preflight block from sheet section 5, with a gate diff against section 3; `run-bounded-pipeline.sh --stage --upload` and its receipt check; `deploy.sh`; read-only ec2, emr, kms, stepfunctions, neptune, elbv2 and ecs calls.
TEST RESULTS: none
VALIDATION RESULTS:
- REL HEAD 034d2afe5b1e0601ff294abe4d497c579b7909bd, clean before and after; gate on main 0cc2c6d is identical to section 3. Plan 7ca0cece...ab9bec5f, manifest 877f652d...c79b5f9, account 762197749394: PASS.
- Staging: exit 0, `VERIFIED UPLOAD 4 p14-stage-3 034d2af...`, with sample EXISTING and hadoopJar, publisher, ops and sparkJar CREATED: PASS.
- Apply (04:00:19Z to 04:02:21Z): exit 1, so there is no resource count line. 26 of 27 creates and 1 of 2 updates (`aws_iam_policy.data_emr`) finished. The error, verbatim: `Error: creating EMR Security Configuration (scholarchain-course-bounded-v1): ... StatusCode: 400, RequestID: 8ec8b875-2738-4e2a-bd0c-01c7426cfe4b, InvalidRequestException: Invalid security configuration; MinimumInstanceMetadataServiceVersion and HttpPutResponseHopLimit is required for Instance Metadata Service.` (`emr.tf` line 382). The `aws_sfn_state_machine.bounded` update never ran.
- Inventory:
  - NAT `nat-06116516f4523961f` is available, created 04:00:32Z.
  - EIP `eipalloc-07b89dd31b8e203e6` is associated.
  - The EMR EBS key `0e680ac8...` is Enabled. The aliases are exactly emr-ebs and evidence-archive.
  - There are no EMR security configurations and no active EMR clusters.
  - The state machine is ACTIVE, still StartAt `PipelineDisabled`, with 0 versions and 0 running executions.
  - There are no Neptune clusters, no load balancers and no ECS services.
- S3 needs `workflow.versionArn` and a WORKFLOW_VERIFIED receipt from the S2 apply. Neither exists.
ASSUMPTIONS: none
RISKS: The NAT gateway, its IPv4 address and the EBS key are billing about $0.05 an hour from 04:00Z. I did not run `rollback.sh`: it needs a gated rollback plan, and so does NAT-off. The saved plan is consumed. A new plan and gate are needed.
MANUAL ACTION REQUIRED: Human: decide between a NAT-off plan now and a fast fix plus re-plan.
BLOCKED-ON OWNER: infra-engineer (`aws_emr_security_configuration.bounded` IMDS fields)
BLOCKED-ON EVIDENCE: the error quoted above
NEXT GATE: an infra-engineer fix and a new S2 plan, then a new human gate
