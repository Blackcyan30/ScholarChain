# Phase 12 harness and tool versions

| Item | Phase 12 evidence |
| --- | --- |
| Harness and model | Codex, `gpt-6.2-sol` high under final C2, self-reported. |
| Terraform CLI | `1.17.2`, verified repo-local Darwin arm64 binary. |
| Terraform AWS provider | `6.73.0`, signed installation with recorded lock digests. |
| Bash and Python | Local shell syntax checks and Python mocks. Versions unrecorded. |

The installed CLI is `target/phase-12-tools/terraform`.
The published archive and extracted binary digests are in the
[foundation evidence](foundation-local.md#offline-foundation).
The [provider lock](../../../infra/terraform/environments/course/.terraform.lock.hcl)
records provider package checksums for reproducible initialization.
The work receipts record no Codex binary version or Phase 12 AWS CLI, JVM, sbt or
Scala execution. [Run log](run-log.md), [Track 2 final C2](../../../STATUS.md#track-2).
