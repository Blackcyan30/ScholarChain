HARNESS: claude-code
MODEL: Opus 5.5 (claude-opus-5-5), high

I recommend APPROVE. All three ECS findings are closed. The repair caused two MINOR regressions, and the Luna infra has one MINOR finding. None blocks; all go to infra-engineer before the live plan.

**ECS findings**
- **F1: CLOSED.** The allowlist, exact-name checks and absence checks now cover the 3 scaling policies and the wake alarm (`scripts/lib/course_cleanup.py:41-43,289-291`, `scripts/lib/course_cleanup_cli.py:643,978-990`). The archive, KMS key and alias, KMS grant and state backend are still refused. The cleanup changes are additive only; no committed test was removed.
- **F2: CLOSED.** `ApiErrors` and the four `Vector*` names match `MetricSink.Names`, and both use the `ScholarChain` namespace with the `Environment` dimension. `query-errors` now uses Sum.
- **F3: CLOSED.** Wake sets exact capacity 1 with a 60 s cooldown and is gated on `enable_course_alarms`. It is absent when the configured worker max is 0. While the window is closed it still exists but cannot start a task, because its max renders as 0.
- **KMS grant:** `aws_kms_grant.emr_spot` stays protected. It does not block a full cleanup: it is a no-op under the same tfvars. It is left behind at no cost.

**Regressions**
- **R1 MINOR, `runtime.tf:452`.** Exact capacity can also scale in. Failure input: the worker runs 2 tasks with 500 messages waiting, and one minute of `RunningTaskCount` is missing or late. `FILL` turns it into 0, the alarm fires and the worker drops to 1 task under load. Fix: require 2 of 2 datapoints, or use a change of +1.
- **R2 MINOR, `runtime.tf:123`.** With alarms off (the default) and worker min 0, target tracking can drain the worker to 0 and nothing restarts it. Fix: add a precondition that an active worker with min 0 needs `enable_course_alarms`.

**Luna finding**
- **L1 NEW MINOR, `runtime_access.tf:177`.** Failure input: provider `bedrock-mantle`, model ID null, query in the components but inactive. The policy renders `"bedrock-mantle:Model": null`; plan passes and IAM refuses the policy at apply. Fix: also gate the count on the model ID being set.

**Luna checks**
- The IAM statement matches the AWS example exactly. I checked it against `bedrock-managed-agents-openai-security.html` and `list_bedrock-mantle.html`, fetched by HTTPS because no aws-docs tools were available here.
- The mantle model ID is accepted only with the mantle provider, Nova stays the default, and no secret value appears anywhere.

**Deferred (one line each)**
- `Resource "*"` follows AWS, but could narrow to `arn:aws:bedrock-mantle:us-east-2:<account>:project/*` once a smoke proves the ARN.
- AWS's managed mantle policy also grants `aws-marketplace:Subscribe` for third-party models, so first access may need a subscription; the first smoke will show it.
- Not checked: that a scaling policy's Terraform ID is its name, and the egress to bedrock-mantle.

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P15-B4-INFRA-R1 plus P14-FALLBACK-INFRA re-review
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: git diff; git diff HEAD on the cleanup files; unittest discover; terraform fmt, init -backend=false, validate, test; curl of public AWS docs pages
TEST RESULTS:
- SC_TERRAFORM=... SC_RUN_SPARK_REPLAY=0 python3 -B -m unittest discover -s scripts/tests - OK (415, skipped=3)
- terraform fmt -check -recursive infra/terraform - pass
- terraform validate - Success
- terraform test - 18 passed, 0 failed
VALIDATION RESULTS: APPROVE; F1-F3 CLOSED; R1, R2 and L1 MINOR, owner infra-engineer
ASSUMPTIONS: none
RISKS: emr.tf, workflow.tf and the services code were not reviewed
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: infra-engineer fixes R1, R2 and L1 before the live plan
