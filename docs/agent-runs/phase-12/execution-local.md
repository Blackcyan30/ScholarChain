# Phase 12 execution and monitoring evidence

P12-G3 closed at `9e144fb` after an independent drain-switch re-review.
The reviewed scope includes EMR, ECR and ECS, Step Functions, SQS and CloudWatch.
The bootstrapping role reads the exact configured release object.
EMR launch uses the required global resource scope and exact request tags.
Cluster actions retain tagged resource scope.
Release artifacts and raw fixtures use separate write-once S3 paths.
ECS starts at zero tasks, and EMR capacity is opt-in with a four-node ceiling.
The dashboard uses table-level DynamoDB throttle events and lists application metrics
whose emitters still need live verification.
[Execution design](../../../infra/terraform/execution.md), [initial receipt][t3].

## Repair evidence

- Round 1 closed metric tuple shape, EMR launch IAM and immutable input findings.
  Offline fixtures checked 27 metric arrays and ten protected-input policy cases.
  [Round 1 receipt][t3-r1].
- Round 2 used the published DynamoDB table-level throttle dimensions and rejected a
  configured pipeline in cleanup mode. Two offline regressions passed.
  [Round 2 receipt][t3-r2].
- Round 3 separated new run admission from the IAM roles active executions need to
  terminate. Two tests passed across six configurations. [Round 3 receipt][t3-r3].

An approved starts-only change retains bounded inputs, EMR roles and S3 protections.
The runbook requires propagation and archived zero-running evidence before a separate
cleanup plan can remove pipeline configuration or relax deletion protections.
These are offline design and fixture results. Live propagation is still unverified.
[Drain runbook](../../../infra/terraform/execution.md), [phase report](phase-report.md).

## Independent reviews

Reviewer reports follow verbatim in review order.

### Initial execution review

```text
HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P12-T3 execution
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: Scoped `git status`, `git log`, `git diff --check`, source reads, and public documentation reads.
TEST RESULTS: No rerun. Owner recorded offline formatting and validation passes.

VALIDATION RESULTS: **REQUEST_CHANGES.** Three MAJOR findings, all owned by infra-engineer.

- `workflow_access.tf:47`: Enabling `bounded_pipeline` reaches `RunJobFlow`, which requires `Resource: "*"`. The cluster ARN grant cannot authorize launch. Preserve the request-tag conditions and scope `AddTags` separately. [AWS authorization reference](https://docs.aws.amazon.com/service-authorization/latest/reference/list_amazonelasticmapreduce.html#list_emr-action-RunJobFlow)
- `observability.tf:93–108`: Recursive `flatten` produces flat string lists for ECS and DynamoDB widget metrics. CloudWatch requires one array per metric. [CloudWatch dashboard format](https://docs.aws.amazon.com/AmazonCloudWatch/latest/APIReference/CloudWatch-Dashboard-Body-Structure.html#CloudWatch-Dashboard-Properties-Metrics-Array-Format)
- `workflow.tf:111–116,160–163,227–230` and `runtime_access.tf:213–216`: Republishing the same revision key changes the bytes the approved workflow executes. Raw input also has an ETag check followed by an unversioned read. Enforce immutable keys or bind execution to verified versions.

FAIL 1779, 1831–1832, 1866, 1871. Scoped PASS on private discovery, bounded defaults, digest-based ECS, queues, and source-only 1867–1869. PARKED 1870, live execution, Spark ABI, and emitted application metrics.

ASSUMPTIONS: none
RISKS: AWS behavior remains untested.
MANUAL ACTION REQUIRED: Later live gate.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Repair and scoped re-review.
```

### First repair re-review

```text
HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P12-T3 first repair re-review
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: `git diff --check` passed. Scoped source and primary AWS documentation reads completed.
TEST RESULTS: None rerun.
VALIDATION RESULTS: **REQUEST_CHANGES.** Both findings are MAJOR, infra-engineer.

- **CLOSED:** RunJobFlow uses the required global resource with exact request tags. ECS and DynamoDB metric rows preserve their array shape. [EMR authorization reference](https://docs.aws.amazon.com/service-authorization/latest/reference/list_amazonelasticmapreduce.html#list_emr-action-RunJobFlow)
- [observability.tf:103](/Users/talha/dev/ScholarChain-t2/infra/terraform/environments/course/observability.tf:103) supplies only `TableName` for `ThrottledRequests`. A throttled `GetItem` cannot appear in that series. Use table-level throttle events or add the operation dimension. [DynamoDB metric dimensions](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/metrics-dimensions.html#ThrottledRequests)
- **OPEN:** [data.tf:152](/Users/talha/dev/ScholarChain-t2/infra/terraform/environments/course/data.tf:152) removes deletion protection in ephemeral cleanup mode, while [workflow.tf:266](/Users/talha/dev/ScholarChain-t2/infra/terraform/environments/course/workflow.tf:266) still admits an active bounded pipeline. An authorized delete marker permits conditional recreation of an approved key before the unversioned read. Make cleanup and enabled execution mutually exclusive and require active runs to finish before relaxing protection. Ordinary mode covers the fixture, job, and bootstrap lanes with multipart setup exempted. [S3 conditional writes](https://docs.aws.amazon.com/AmazonS3/latest/userguide/conditional-writes.html)

PASS 1779, 1831, 1866–1869 scoped source. FAIL 1787, 1832, 2693, 1871. PARKED 1865, 1870, live 2704 verification.
ASSUMPTIONS: None.
RISKS: Live policy and dashboard behavior remain unverified.
MANUAL ACTION REQUIRED: Later live gate.
BLOCKED-ON OWNER: None.
BLOCKED-ON EVIDENCE: None.
NEXT GATE: Repair both regressions and re-review.
```

### Second repair re-review

```text
HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P12-T3 second-repair re-review
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: Scoped Git, source, and official AWS documentation reads. `git diff --check -- infra/terraform` passed.
TEST RESULTS: Owner reported two offline regressions passing and successful Terraform format and validation. No reviewer rerun.
VALIDATION RESULTS: **REQUEST_CHANGES.**

- **CLOSED:** DynamoDB throttle events use `TableName` and `Sum`. Cleanup rejects a configured pipeline and selects the disabled entry point. Normal starts depend on both S3 protection policies. [AWS metric dimensions](https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/metrics-dimensions.html#ReadThrottleEvents)
- **MAJOR, infra-engineer.** [execution.md](/Users/talha/dev/ScholarChain-t2/infra/terraform/execution.md:68) instructs operators to unset `bounded_pipeline` before draining. That removes the EMR roles and the Step Functions role’s only `TerminateJobFlows` grant. An execution already polling EMR can lose permission to finish or terminate its cluster. Add a starts-only switch that preserves the approved configuration and IAM through the drain. Remove them in the later cleanup plan. [Execution IAM](/Users/talha/dev/ScholarChain-t2/infra/terraform/environments/course/workflow_access.tf:44) · [AWS update behavior](https://docs.aws.amazon.com/step-functions/latest/apireference/API_UpdateStateMachine.html)

PASS 1787, 1831–1832, 1866–1869 and 2693 within scope. FAIL 1837–1838 and 1871 on the documented drain. PARKED 1865, 1870 and live 2704 evidence.
ASSUMPTIONS: none
RISKS: Live policy and execution remain unverified.
MANUAL ACTION REQUIRED: Later live gate.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Repair the drain transition and obtain scoped re-review.
```

### Drain switch re-review

```text
HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P12-T3 drain switch re-review
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: Scoped Git and source reads, `git diff --check -- infra/terraform`, and a read-only Python source check.
TEST RESULTS: Structural check passed four allowed configurations and rejected configured cleanup. Terraform and AWS checks were outside scope.
VALIDATION RESULTS: **APPROVE.** Prior drain finding CLOSED. Setting `pipeline_accepts_new_runs = false` selects the disabled entry while retaining the bounded inputs, EMR roles, `TerminateJobFlows` permission, and S3 deletion protections. Probes confirmed ordinary admission remains enabled by default, an unconfigured workflow stays disabled, and configured cleanup is rejected even when starts are off. The runbook requires separate approval to disable starts, verification of propagation, and archived evidence of zero active executions and remaining EMR clusters before a later cleanup plan. Scoped PASS for 1779, 1837–1838, 1866 and 1871. [Workflow](/Users/talha/dev/ScholarChain-t2/infra/terraform/environments/course/workflow.tf:1) · [Drain runbook](/Users/talha/dev/ScholarChain-t2/infra/terraform/execution.md:68)
ASSUMPTIONS: none
RISKS: Live propagation and plan behavior remain unverified.
MANUAL ACTION REQUIRED: Later live plan approval under C19.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Checkpoint the reviewed repair and keep the live gate parked.
```

[t3]: ../inbox/20261123T173454Z-infra-engineer-P12-T3.md
[t3-r1]: ../inbox/20261123T174138Z-infra-engineer-P12-T3-repair.md
[t3-r2]: ../inbox/20261123T174739Z-infra-engineer-P12-T3-cleanup-metrics.md
[t3-r3]: ../inbox/20261123T175148Z-infra-engineer-P12-T3-drain-switch.md
