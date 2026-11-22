# Toolchain ledger

Machine tools only.
Library versions live in `project/Versions.scala`, MCP server versions in `.mcp.json`.
The pins are stated once in `versions.env`; this file gives the reason for each.
Platforms: linux-x64 and darwin-arm64 (macOS), user space only, no sudo, no system
package manager.
Linux x86_64 was the only platform until 2026-11-20.
The human then said the Linux server blackpanther is out of service for the foreseeable
future and that the project must build and run on their Mac too, "that was never the
intention", so the toolchain now also supports macOS arm64.
`install.sh` picks the platform from `uname -s` and `uname -m` and stops on any other.

## Use

- `bash toolchain/install.sh` installs or verifies everything and is safe to rerun.
- `source toolchain/env.sh` sets `JAVA_HOME` and `PATH` for the current shell.
  No shell rc file is edited; add that line to your own rc if you want it permanent.
- On macOS the Corretto tarball keeps the JDK under `Contents/Home`, so `JAVA_HOME` ends
  in `jdk-17.0.21.1.2/Contents/Home` there; `env.sh` handles it.
- Tools live under `~/.local/share/scholarchain-tools/`.
  `sbt` and `scalafmt` are symlinked into `~/.local/bin`.

### The `SCHOLARCHAIN_TOOLS` override

`SCHOLARCHAIN_TOOLS` overrides the tool install directory.
Its default is `$HOME/.local/share/scholarchain-tools`, written the same way in
`install.sh` and `env.sh`.
Leave it unset: the unset default is the reproducible install, and the paths in this
ledger assume it.

- It moves `jdk-17.0.21.1.2/`, `sbt-1.13.1/` and `scalafmt-3.11.5` under the new
  directory.
- `env.sh` sets `JAVA_HOME` from it and puts `$JAVA_HOME/bin` first on `PATH`, so sbt
  runs on the JDK in that directory.
- The `sbt` and `scalafmt` links in `~/.local/bin` point into that directory.
  Each `install.sh` run repoints them, so the last run wins.
- Set it in the same shell for `install.sh` and `env.sh`; a mismatch leaves
  `JAVA_HOME` on a JDK that was never installed.

### Environment inputs

The two scripts read these variables directly:

- `SCHOLARCHAIN_TOOLS`: the override above.
- `HOME`: the default tool directory and `~/.local/bin`.
- `PATH`: `env.sh` prepends `$JAVA_HOME/bin` and `~/.local/bin`; `install.sh` puts the
  installed JDK's `bin` first on `PATH` only for its sbt version check.

The tools the scripts run read more variables, which these scripts do not read:

- sbt launcher and JVM: `SBT_OPTS`, `JAVA_OPTS`, `JAVA_TOOL_OPTIONS`,
  `JDK_JAVA_OPTIONS`, `_JAVA_OPTIONS` and `SBT_NATIVE_CLIENT`.
  `SBT_OPTS` can override the sbt version pinned in `project/build.properties`.
- curl (fetches the pinned downloads) may read proxy and CA variables such as
  `https_proxy`, `no_proxy` and `CURL_CA_BUNDLE`; this was not checked here.

For a reproducible install and build, unset these in the shell that runs the tools.

## Installed and pinned by this repository

| Tool | Pin | Checksum (sha256) | Observed version command |
|---|---|---|---|
| JDK, Amazon Corretto | 17.0.21.1.2 | `d8a350b5...5307e2c` | `java -version` |
| sbt launcher | 1.13.1 | `4a20e36c...4083be` | `sbt --script-version` |
| scalafmt CLI (native) | 3.11.5 | `4a29c365...fae290` | `scalafmt --version` |

Full checksums are in `versions.env`, one per platform where the download differs.
The table shows the linux-x64 checksums; the darwin-arm64 ones follow.

| Tool | darwin-arm64 asset | Checksum (sha256) |
|---|---|---|
| JDK, Amazon Corretto | `amazon-corretto-17.0.21.1.2-macosx-aarch64.tar.gz` | `111f7438...d855b60` |
| scalafmt CLI (native) | `scalafmt-aarch64-apple-darwin.zip` | `8ccd72f8...0483d5d` |
| terraform-mcp-server | `terraform-mcp-server_1.4.1_darwin_arm64.zip` | `10e6d49e...c17f1b` |

- macOS checksums: Corretto's is the SHA-256 on the Corretto 17 GitHub release notes for
  17.0.21.1.2 (the tarball row, not the pkg); the download matched it.
  scalafmt's is the digest GitHub publishes for the release asset, and the download
  matched it.
  HashiCorp's is from the published `terraform-mcp-server_1.4.1_SHA256SUMS`, and the
  download matched it.
  No checksum was computed from a download alone.
- The sbt tgz is platform independent; one URL and checksum serve both platforms.
- scalafmt on macOS is the native arm64 zip holding one binary; the pin stays 3.11.5.
- terraform-mcp-server is installed by `install.sh` on darwin-arm64 into
  `~/.local/bin`, because the terraform MCP server in `.mcp.json` failed there with
  ENOENT.
  On linux-x64 it stays verify-only (phase 1 install).

- JDK: the Corretto checksum is the one Amazon publishes on its release page; the
  download matched it.
  Java 17 is the Amazon Corretto default for EMR 7.x (checked on the 7.14.0 release
  notes), and Spark 3.5 and Hadoop 3.4 on EMR 7.x run on it.
  Spark 4.x supports Java 17 and 21, so 17 is also the safe floor if EMR 8 is ever used.
  Corretto matches the EMR runtime vendor, so local test behavior matches the cluster.
  The system Java 25 is newer than anything the EMR stack supports and is not used.
- sbt launcher: 1.13.1 is the newest 1.x release.
  sbt 2.x (2.1.0) exists but is a new major line, and the plugin set this build needs
  (assembly, scalafmt, Scala 3 tooling) is proven on 1.x.
  The checksum is the `.sha256` file published with the release.
  build-engineer must set `sbt.version=1.13.1` in `project/build.properties`.
- scalafmt: the native `scalafmt-linux-glibc` binary starts in milliseconds and needs no
  JVM, unlike a coursier-launched jar, and it avoids installing coursier as one more
  tool.
  It downloads the `scalafmt-core` named in `.scalafmt.conf` on demand.
  The checksum is the SHA-256 digest GitHub publishes for the release asset; the
  scalafmt project publishes no separate checksum file.
  build-engineer must set `version = "3.11.5"` in `.scalafmt.conf`.

## Recorded only, installed in phase 1 and never reinstalled here

| Tool | Version | Observed version command and output |
|---|---|---|
| uv | 0.13.5 | `uv --version`: `uv 0.13.5 (x86_64-unknown-linux-gnu)` |
| uvx | 0.13.5 | `uvx --version`: `uvx 0.13.5 (x86_64-unknown-linux-gnu)` |
| terraform-mcp-server | 1.4.1 | `terraform-mcp-server --version`: `Version: 1.4.1` |
| AWS CLI | 2.34.0 | `aws --version`: `aws-cli/2.34.0 Python/3.13.11 Linux/...` |
| Claude Code | 2.1.329 | `claude --version`: `2.1.329 (Claude Code)` |
| Codex | 0.171.0 | `codex --version`: `codex-cli 0.171.0` |

- On macOS the uv, uvx, AWS CLI, Claude Code and Codex copies come from the user's own
  installs (Homebrew and vendor installers), not from this repository.
  Version drift there is a warning in `install.sh`, not a failure.
  Observed on 2026-11-20: uv and uvx 0.9.14 (Homebrew), AWS CLI 2.32.21, Claude Code
  2.1.323, Codex 0.171.0 (matches).
  The human decides whether to align them; this role does not upgrade them.
- uv and uvx start the `aws-api` and `aws-docs` MCP servers.
- terraform-mcp-server is pinned to 1.4.1 by `docs/agents.md` section 5.
- The AWS CLI is for the human and for the gated deploy scripts.
- Claude Code and Codex are the two harnesses.
  They update themselves, so a drift is reported, not repaired; `install.sh` fails its
  verify step on a mismatch and the ledger is then updated by this role.

## Deferred, not pinned

| Tool | Needed from | Note |
|---|---|---|
| Terraform | phase 12 | not installed; no version or checksum is chosen yet |

Terraform has no pin and no checksum yet.
Both are chosen and recorded in this ledger in phase 12, when the tool is needed.

## Verification

Each row records one platform's observed output.

| Platform | Date | Command | Output |
|---|---|---|---|
| linux-x64 | phase 1 and 2 | history | rows were recorded in the phase 1 and 2 reports |
| darwin-arm64 | 2026-11-20 | `java -version` | `openjdk version "17.0.21.1" 2026-11-17 LTS` |
| darwin-arm64 | 2026-11-20 | `sbt --version` | `sbt version in this project: 1.13.1`, `sbt runner version: 1.13.1` |
| darwin-arm64 | 2026-11-20 | `scalafmt --version` | `scalafmt 3.11.5` |
| darwin-arm64 | 2026-11-20 | `terraform-mcp-server --version` | `Version: 1.4.1` |

The darwin-arm64 rows ran in one zsh shell after `source toolchain/env.sh`, with `sbt`
run from the repository root.
The linux-x64 install path was edited and not rerun in this change.

## Mismatches with other files

Checked on 2026-11-20 with grep:

- `project/build.properties` states `sbt.version=1.13.1`, which matches the sbt pin.
- `.scalafmt.conf` states `version = "3.11.5"`, which matches the scalafmt pin.

No mismatch is open.
A later change to either file is reported to build-engineer, the file's owner.
