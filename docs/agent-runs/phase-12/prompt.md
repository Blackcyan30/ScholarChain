# Phase 12: create the AWS infrastructure in Terraform

Track 2 owns offline Terraform and operational script authoring under C19.
The [human decisions](../human-decisions-2026-11-23.md) and final C2 in STATUS apply.
Read [assignment](../../spec/assignment.md#phase-12-create-the-aws-infrastructure-in-terraform)
lines 1748–1871 and only the detailed sections named below.
The course region is `us-east-2` and the course spend cap is $25.
The phase spends $0 and makes zero live AWS calls.

## Shared contract

- The course root is `infra/terraform/environments/course`.
- Pin Terraform CLI `1.17.2` and `hashicorp/aws` `6.73.0` with official checksums.
- Use real committed storage contracts and existing packaging interfaces.
- Use `region`, `environment`, `artifact_bucket`, `runtime_repository_url`,
  `ecs_cluster_name`, `query_service_name`, and `pipeline_state_machine_arn` outputs
  for scripts where applicable.
- Keep the runtime at zero tasks by default and require a vetted immutable image.
- Live runtime depends on the Phase 9 and 10 gate and a real service entry point.
- Confirm Hadoop and Spark runner compatibility before any later bounded execution.
- Do not introduce OpenSearch. Keep generated providers and executables out of git.

## Work groups

### P12-G1 foundation, network and local validation

- P12-T0, toolchain-engineer. Verify a repo-local Terraform CLI from HashiCorp's
  published archive hash and expose its exact path for validation. See 1765–1766, 1859.
- P12-T1, infra-engineer. Own the course root provider/backend, state design,
  tags and budget, and network with isolated roles and controlled egress.
  Requirements 1763–1776, 1834–1838, 2741–2755. Gate 1866–1869, 1871.

### P12-G2 persistent data resources and access

- P12-T2, infra-engineer. Own the S3 lake, DynamoDB, Neptune and S3 Vectors with
  data access policies and encryption. Use `pk` and `sk`, five committed tables,
  query-session TTL capability, and five committed vector indexes.
  Requirements 1778–1788, 1797–1812, 2295–2326. Gate 1866–1869, 1871.

### P12-G3 runtime compute, workflow and observability

- P12-T3, infra-engineer. Own EMR, ECR/ECS, Step Functions/SQS and CloudWatch.
  Keep bounded temporary EMR capacity, capped workers, independent service groups
  where justified, exact role ARNs, and observable failure and termination paths.
  Requirements 1778–1783, 1790–1795, 1814–1832, 2684–2704. Gate 1866–1869, 1871.

### P12-G4 operational scripts

- P12-T4, infra-engineer. Own `plan.sh`, `deploy.sh`, `rollback.sh`, `smoke-test.sh`,
  `run-bounded-pipeline.sh`, and `cleanup.sh`, with local shell checks and safe
  failure-path tests using fixtures. Requirements 1840–1857. Gate 1866–1871.
- Require approved plan SHA-256 and release identity at deployment, and make
  cleanup an explicit human action with visible inventory and plan evidence.
- Shell tests must use local stubs or exercise preflight rejection paths.

## Local acceptance

Record unmet requirement evidence before edits and test the specific failure paths.
Use `terraform fmt -check -recursive`, `terraform init -backend=false -input=false`,
and `terraform validate`, plus shell syntax and offline checks scoped to the work.
Run the same final offline checks over the assembled course root and retain output.
The reviewer marks each cited requirement and gate PASS, FAIL, or BLOCKED with evidence.
The live plan and human sign-off in lines 1859–1860, 1865 and 1870 are held under C19.
Record IAM scopes, high-cost resource switches, deletion safeguards and exact open items.
Archive the source commit hashes and local evidence before handing control to the human.
