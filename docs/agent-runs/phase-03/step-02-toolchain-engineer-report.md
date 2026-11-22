HARNESS: claude-code
MODEL: Sonnet 5.5 (standard tier default)

STATUS: COMPLETE
OWNER: toolchain-engineer
WORK ORDER: P03-T0a, make the toolchain support darwin-arm64 alongside linux-x64

FILES CREATED: none
FILES MODIFIED:
- /Users/talha/dev/ScholarChain/toolchain/versions.env
- /Users/talha/dev/ScholarChain/toolchain/install.sh
- /Users/talha/dev/ScholarChain/toolchain/env.sh
- /Users/talha/dev/ScholarChain/toolchain/LEDGER.md

COMMANDS RUN (successful output observed):
- `bash -n` on install.sh and env.sh: ok.
- `bash toolchain/install.sh` twice on the Mac. First run downloaded and verified checksums. Second run skipped every tool ("already installed, skipping"), so it is idempotent.
- `zsh -c 'source toolchain/env.sh; java -version; sbt --version; scalafmt --version; terraform-mcp-server --version'` from the repo root.

TEST RESULTS: none (no `sbt check`, per the work order).

VALIDATION RESULTS (darwin-arm64, 2026-11-20, one zsh shell after `source toolchain/env.sh`):
- JAVA_HOME=/Users/talha/.local/share/scholarchain-tools/jdk-17.0.21.1.2/Contents/Home
- `java -version`: `openjdk version "17.0.21.1" 2026-11-17 LTS` / `OpenJDK Runtime Environment Corretto-17.0.21.1.2 (build 17.0.21.1+2-LTS)`. Ledger 17.0.21.1.2. Match.
- `sbt --version`: `sbt version in this project: 1.13.1` / `sbt runner version: 1.13.1`. Ledger 1.13.1. Match.
- `scalafmt --version`: `scalafmt 3.11.5`. Ledger 3.11.5. Match.
- `terraform-mcp-server --version`: `Terraform MCP Server` / `Version: 1.4.1`. Ledger 1.4.1. Match. The binary is at ~/.local/bin, so the `.mcp.json` command should resolve once `~/.local/bin` is on PATH, which `env.sh` does. The MCP server was not started inside a harness.
- Checksums, all published and all matched, none computed from a download alone:
  - Corretto macOS aarch64 tar.gz: 111f7438...d855b60, from the SHA-256 in the corretto-17 GitHub release notes for 17.0.21.1.2.
  - scalafmt `scalafmt-aarch64-apple-darwin.zip` (native, contains one binary): 8ccd72f8...0483d5d, from the GitHub asset digest.
  - terraform-mcp-server darwin_arm64.zip: 10e6d49e...c17f1b, from HashiCorp's `terraform-mcp-server_1.4.1_SHA256SUMS`.
  - sbt tgz: unchanged and platform independent.
- Mismatches with other files: none. I did not re-grep `project/build.properties` or `.scalafmt.conf` in this change.

Verify-only drift on the Mac. These are the user's own Homebrew and vendor installs. They are warnings on macOS and remain failures on Linux:
- uv and uvx: 0.9.14 against pinned 0.13.5.
- AWS CLI: 2.32.21 against pinned 2.34.0.
- Claude Code: 2.1.323 against pinned 2.1.329.
- Codex: 0.171.0, matches.

Design changes:
- `versions.env` now has `*_URL_LINUX_X64` / `*_SHA256_LINUX_X64` and `*_URL_DARWIN_ARM64` / `*_SHA256_DARWIN_ARM64` variables.
- `install.sh` picks the platform from `uname -s` and `uname -m`, and exits on any other platform.
- It uses `shasum -a 256` when `sha256sum` is absent.
- It unzips the macOS scalafmt and terraform-mcp-server zips.
- It installs terraform-mcp-server on darwin only. Linux stays verify-only.
- `env.sh` appends `/Contents/Home` to JAVA_HOME on Darwin.
- Terraform itself was not installed, since it is still deferred in the ledger.
- `LEDGER.md` has a new Platforms line giving the reason (the human's 2026-11-20 instruction), a darwin-arm64 asset and checksum table, macOS notes, and a new Verification section. The ledger had no verification table before, so I added one with a linux-x64 history row that points to the phase 1 and 2 reports.

ASSUMPTIONS:
- The ledger owns terraform-mcp-server because it records and pins it, so I added the darwin install.
- macOS drift in uv, aws, claude and codex is a warning, not a failure, because the repository does not install them there.

RISKS:
- The linux-x64 code path was edited (variable renames, `pv` helper, `sha_cmd`) and not run on Linux, since blackpanther is out of service. It is syntax-checked only. Re-run `bash toolchain/install.sh` there if it returns.
- Four rows in LEDGER.md tables exceed 90 characters. Table rows cannot be wrapped.
- The `sbt` first run downloaded its launcher deps into the user's cache. `sbt check` and build files were not touched.
- terraform-mcp-server carries a macOS `com.apple.provenance` xattr and ran fine. No Gatekeeper prompt was seen.
- Nothing was committed.

MANUAL ACTION REQUIRED: Decide whether to align the Mac's uv, aws and claude with the pins. Until then the drift is warned about and not blocking. Restart the harness so the terraform MCP server picks up `~/.local/bin` (or `source toolchain/env.sh` before launching).

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: build-engineer verifies `sbt check` on the Mac after `source toolchain/env.sh`.