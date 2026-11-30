HARNESS: claude-code
MODEL: claude-opus-5-5 (Claude Code `opus`, effort per work order)

STATUS: FAILED
OWNER: deploy-engineer
WORK ORDER: P15-B2, the P15-T17 gate B'' sheet section 3 order, variant 10500.
FILES CREATED: in `target/deploy-engineer/p14/`: `hadoop-stage-67ea8b9.json` (staging
receipt), `hadoop-67ea8b9-b2.json` (apply receipt, `APPLY_UNKNOWN`), and their `.log`
files, plus `hadoop-67ea8b9-b2.nocolor.log`. No image receipt.
FILES MODIFIED: none
COMMANDS RUN: preflight (git, gate diff, shasum, sts, executions, EMR, Neptune);
`run-bounded-pipeline.sh --stage --upload`; `deploy.sh` B'' (exit 1); read-only Step
Functions, IAM, Neptune and SSM reads.
TEST RESULTS: none
VALIDATION RESULTS:
- Preflight: REL clean at 67ea8b9 before and after; 67ea8b9 is an ancestor of main b444b4c;
  the gate equals the 10500 variant; manifest 64b3f67c...a02e and plan ba4f7b59...f7f9 match.
- Staging: `VERIFIED 67ea8b9... p14-stage-9 64b3f67c...a02e`. Four objects `CREATED`; SHA-256
  e4552aef...3d5c.
- Apply: exit 1, verbatim: `Error: modifying Neptune Cluster Parameter Group
  (scholarchain-course-graph): operation error Neptune: ModifyDBClusterParameterGroup, https
  response error StatusCode: 400, RequestID: 05bc05e2-9ad6-4b5f-9f2e-132b9e795909, api error
  InvalidParameterCombination` (data.tf:353; its one parameter is `neptune_query_timeout`
  30000 `immediate`).
- Receipt: `APPLY_UNKNOWN`, `emrDataFence` revisionId 63e8766f-ae85-4cde-9e76-d74cafda54e2.
  SHA-256 a01652c6...3f1f.
- Live: starts off (`PipelineDisabled`, latest `:6`); deny Sid present; no Neptune cluster
  (no endpoint); no EMR cluster.
ASSUMPTIONS: none
RISKS: partial apply. Landed: both IAM updates (now the Spark grants), the bulk-read role and
policy, the subnet group, the SSM parameter, and the parameter group without its parameter.
All are free. The signed plan is spent. Not done: Neptune, the image push and `rollback.sh`
(it needs a signed rollback plan, and none exists). NAT running.
MANUAL ACTION REQUIRED: the human decides on a re-plan and a new B'' gate.
BLOCKED-ON OWNER: incident-responder, then infra-engineer.
BLOCKED-ON EVIDENCE: the verbatim error above.
NEXT GATE: a new B'' plan and gate; the window times in sheet section 4 are at risk.
