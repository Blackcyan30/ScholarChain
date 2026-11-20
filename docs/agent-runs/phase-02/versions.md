# Phase 02 versions

- Claude Code 2.1.329 for the original phase work. Codex 0.171.0 for the resume.
- Models and efforts for each task are in [the run log](run-log.md).
  The Codex orchestrator ran `gpt-6.2-sol` with effort unavailable.
- Amazon Corretto 17.0.21.1.2, sbt 1.13.1, scalafmt CLI and core 3.11.5.
- Scala 3.3.9, with Java 17 as the compiler target.
- sbt-scalafmt 2.6.2 and sbt-assembly 2.5.0.
- uPickle 4.4.3, MUnit 1.3.6, Hadoop client API 3.4.1, Spark SQL 3.5.9,
  SLF4J API 2.0.20 and Logback Classic 1.5.38.
- The toolchain report records uv and uvx 0.13.5, terraform-mcp-server 1.4.1 and
  AWS CLI 2.34.0 as existing installations.
  Terraform CLI is deferred to phase 12.
  [Toolchain ledger](../../../toolchain/LEDGER.md)
- The service image uses `amazoncorretto:17.0.21-al2023-headless`.
  [Dockerfile with the pinned digest](../../../docker/services/Dockerfile)
