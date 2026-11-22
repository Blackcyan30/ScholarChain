# Phase 03 versions

- Claude Code with the orchestrator on Opus at high effort and the role agents on the
  models named per step in [the run log](run-log.md).
  Models and efforts per tier are in `.agents/models.json`.
- The phase ran on the Mac (darwin arm64), the build host by the human's decision of
  2026-11-21.
  The toolchain report is [step-02-toolchain-engineer-report.md](
  step-02-toolchain-engineer-report.md) (T0a).
- Amazon Corretto 17.0.21.1.2, sbt 1.13.1, scalafmt 3.11.5 and terraform-mcp-server
  1.4.1, installed in user space by `toolchain/install.sh` with published checksums.
- Scala 3.3.9, with Java 17 as the compiler target.
- uPickle 4.4.3, Typesafe Config 1.4.10 (added in phase 03, T7, `core` only), MUnit 1.3.6.
  Source: `project/Versions.scala`.
- Existing Mac installations that differ from the toolchain pins (verify-only drift,
  a warning on macOS and a failure on Linux):
  - uv and uvx 0.9.14 against pinned 0.13.5.
  - AWS CLI 2.32.21 against pinned 2.34.0.
  - Claude Code 2.1.323 against pinned 2.1.329.
  - Codex 0.171.0, matches the pin.
  [Toolchain ledger](../../../toolchain/LEDGER.md)
