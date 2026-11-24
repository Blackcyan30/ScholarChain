# Phase 9 harness and toolchain

- Harness used was Codex on Darwin arm64, with local CLI `0.171.0`.
  [Routing history](routing-history-2026-11-23.md), [toolchain pins][pins].
- Reports identify `gpt-6.2-sol` high effort under final C2 and model floor `3888f54`.
  [Track 2 status](../../../STATUS.md#track-2), [model registry][models].
- Final test XML identifies Amazon Corretto JVM `17.0.21.1`.
  The toolchain distribution pin is `17.0.21.1.2`.
  [Final check](final-check.md), [toolchain pins][pins].
- Build and formatting pins are sbt `1.13.1`, Scala `3.3.9`, scalafmt CLI `3.11.5`
  and the sbt scalafmt plugin `2.6.2`.
  [sbt build properties][sbt], [version ledger][versions], [toolchain pins][pins].

[pins]: ../../../toolchain/versions.env
[models]: ../../../.agents/models.json
[sbt]: ../../../project/build.properties
[versions]: ../../../project/Versions.scala
