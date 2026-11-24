# Phase 12 foundation checkpoint

P12-G1 finished under Codex with `gpt-6.2-sol` high.
Track 2 committed the reviewed foundation at `9834ee1`.
The earlier Phase 9/10 checkpoint is `6fe6a8a`.
[Phase 12 prompt](prompt.md), [corrected Phase 9/10 gate][gate].

## Offline foundation

The course root is `infra/terraform/environments/course` in `us-east-2`.
It defines encrypted S3 remote state with locking for an approved existing backend.
The network spans two Availability Zones with private application and data subnets.
Public ingress, a single NAT gateway and the $25 Budget alert are optional.
Paid networking and the Budget alert default to off.
Phase 12 spend is $0 at this checkpoint, with zero live AWS calls.
[State and network design][infra], [P12-T1 receipt][t1].

- P12-T0 verified Terraform `1.17.2` for Darwin arm64 at
  `target/phase-12-tools/terraform`, with a 152 MiB ignored tool directory.
  The formatted stdin fixture exited 0 and the unformatted fixture exited 3.
  Published archive SHA-256
  `da0c7ef278a911347862758e7573a5907365e66485c2637cf5c217c5e227992e`.
  Extracted binary SHA-256
  `eeaa5652e0ccb6426360655725d3bafe8bbc2081fb42b2cd531733588039b347`.
  [Provisioning receipt and checksum source][t0].
- P12-T1 recorded exit 0 for recursive `terraform fmt -check -diff`,
  `terraform init -backend=false -input=false`, and `terraform validate -no-color`.
  Init installed signed AWS provider `6.73.0` in the ignored provider directory.
  The owner observed 731 MiB for that directory, and the milestone readback was 729M.
  Validation covered the foundation and the data snapshot at the time of that check.
  The final assembled root has its own offline acceptance check. [P12-T1 receipt][t1].

## Foundation review

The P12-T1 section of the independent foundation and data review reads:

> **P12-T1 APPROVE.** PASS 1763–1776, 1835–1836, 1838, 2753–2754. Exact provider
> lock, documented encrypted remote state, two AZs, private routes, role-chained
> security groups, and paid networking disabled by default.

The approval covers the foundation diff and its applicable offline requirements.
Live plan counts, stateful replacements and human sign-off remain under P12-B4.
[Phase 12 assignment][spec], [final offline acceptance](prompt.md#local-acceptance).

## Parked

- P12-B1, human. The optional P12-T2 assertion stopped before execution.
  The denial applies to that assertion command. Independent source repairs continue.
  The recorded assertion stays parked under C9. [Verbatim denial][t2].
- P12-B2, human. The combined executable-mode and wrapper help check was denied.
  Executable-mode and direct help verification remain open for human resolution.
  Independent source review and local fixtures continue. [Verbatim denial][t4].
- P12-B3, human. The reviewer received this denial on a read-only line-number batch.

  > Blocked by guard-dangerous hook: running scripts/cleanup.sh (human only).
  > Agents never run this. If it is really needed, a human runs it manually; the
  > approved paths are in docs/agents.md section 6.

  The batch returned no source, and no script ran.
  The human owns resolution of the blocked cleanup review.
- P12-B4, human. C19 holds the live Terraform plan and apply sign-off.
  State replacement and live plan evidence require a later approved plan and review.
  [C19 and C20](../human-decisions-2026-11-23.md).

[gate]: ../phase-10/gate-packet-corrected.md
[infra]: ../../../infra/terraform/README.md
[spec]: ../../spec/assignment.md#phase-12-create-the-aws-infrastructure-in-terraform
[t0]: ../inbox/20261123T171206Z-toolchain-engineer-P12-T0.md
[t1]: ../inbox/20261123T171804Z-infra-engineer-P12-T1.md
[t2]: ../inbox/20261123T171836Z-infra-engineer-P12-T2.md
[t4]: ../inbox/20261123T172248Z-infra-engineer-P12-T4.md
