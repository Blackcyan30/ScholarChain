# Phase 10 harness and toolchain

- Codex CLI `0.171.0` on Darwin arm64. [Toolchain pins][pins].
- Reports identify `gpt-6.2-sol` high under final C2. Model floor `3888f54`
  merged into `track-2` at `4807b86`. [Track 2 status][status], [model registry][models].
- The assembly log observed sbt `1.13.1` and Amazon Corretto Java `17.0.21.1`.
  The distribution pin is `17.0.21.1.2`.
  The build pins Scala `3.3.9` and the scalafmt plugin `2.6.2`.
  The formatter CLI pin is `3.11.5`. The JDK supplies `javap` and `jshell`.
  [Build receipt][assembly], [toolchain pins][pins], [version ledger][lib].
- The JAR assembles the metadata resources of ten Netty `4.1.138.Final` modules.
  [Packaging verification][assembly], [group evidence][group].

[pins]: ../../../toolchain/versions.env
[status]: ../../../STATUS.md#track-2
[models]: ../../../.agents/models.json
[lib]: ../../../project/Versions.scala
[assembly]: ../inbox/20261123T170425Z-build-engineer-P10-T6.md
[group]: read-routes-and-lifecycle.md#final-c20-and-artifact-readback
