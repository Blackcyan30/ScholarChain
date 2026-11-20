HARNESS: claude-code
MODEL: sonnet 5.5 (standard tier, default effort)

STATUS: COMPLETE
OWNER: toolchain-engineer
WORK ORDER: phase 02, task T2 - create toolchain/ (ledger, pins, idempotent user-space installer).

FILES CREATED:
- /home/talha/dev/ScholarChain/toolchain/LEDGER.md
- /home/talha/dev/ScholarChain/toolchain/versions.env (single source of pins and checksums)
- /home/talha/dev/ScholarChain/toolchain/install.sh (executable)
- /home/talha/dev/ScholarChain/toolchain/env.sh (source it; sets JAVA_HOME and PATH, no rc edits)
Installed outside the repo, under $HOME: ~/.local/share/scholarchain-tools/{jdk-17.0.21.1.2,sbt-1.13.1,scalafmt-3.11.5}, symlinks ~/.local/bin/sbt and ~/.local/bin/scalafmt.

FILES MODIFIED: none.

COMMANDS RUN (all succeeded):
- bash -n toolchain/install.sh
- bash toolchain/install.sh (first run installed; second run printed "already installed, skipping" for all three)
- bash and zsh: source toolchain/env.sh, then java -version, sbt --script-version, which sbt scalafmt, scalafmt --version
- the version command of each pre-installed tool
- curl against the GitHub, Corretto and EMR docs pages for versions and checksums

TEST RESULTS: no sbt tests apply to this task.

VALIDATION RESULTS:
- JDK Amazon Corretto 17.0.21.1.2: `openjdk version "17.0.21.1" 2026-11-17 LTS`. sha256 d8a350b5988f58e6186ddc1db584af170e9d56862816d4a578e9570d85307e2c matches the checksum on Amazon's release page and the script verifies it. Why 17: EMR 7.14 ships Corretto 17 as the default for Spark and Hadoop; Spark 3.5 and Hadoop 3.4 (the EMR 7.x versions) and Spark 4.x all support 17.
- sbt launcher 1.13.1: `sbt --script-version` gives `1.13.1`. sha256 4a20e36c1642b6d5be34ef641d2ed6c8c0d464e6145283730d5566716e4083be matches the release's published .sha256 file. I chose the newest 1.x over sbt 2.1.0 because 2.x is a new major line and plugin support is not proven.
- scalafmt CLI 3.11.5 (native scalafmt-linux-glibc): `scalafmt 3.11.5`. sha256 4a29c3651f64fbaf9adcca01c6ac2ba0e8281a3d20e08c12b152582139fae290 is GitHub's asset digest, verified by the script (the project publishes no separate checksum file). I chose the native binary because it needs no JVM and no coursier install.
- uv 0.13.5: `uv 0.13.5 (x86_64-unknown-linux-gnu)`. Verify-only, no vendor checksum checked.
- uvx 0.13.5: `uvx 0.13.5 (x86_64-unknown-linux-gnu)`. Verify-only.
- terraform-mcp-server 1.4.1: `Version: 1.4.1` from `--version`. Verify-only.
- AWS CLI 2.34.0: `aws-cli/2.34.0 Python/3.13.11 Linux/7.0.0-38-generic exe/x86_64.ubuntu.26`. Verify-only.
- Claude Code 2.1.329: `2.1.329 (Claude Code)`. Verify-only.
- Codex 0.171.0: `codex-cli 0.171.0`. Verify-only. Note this is newer than the 0.170.0 named in the probe record in docs/agents.md; it is not a pin conflict.
- Terraform: not installed. Listed as pinned-but-deferred to phase 12.
- MUST MATCH (build-engineer): `project/build.properties` must state `sbt.version=1.13.1` and `.scalafmt.conf` must state `version = "3.11.5"`. Neither file exists yet, so no mismatch.
- Other files checked: no other file states a machine tool version that differs from the ledger. docs/agents.md section 5 states terraform-mcp-server 1.4.1, which matches.

ASSUMPTIONS:
- Linux x86_64 only, as on this machine.
- The sbt launcher version is the pin; build-engineer may set a different project sbt version in build.properties and the launcher will fetch it. The ledger asks for 1.13.1 to keep them aligned.

RISKS:
- Terraform is not installed.
- The pre-installed tools are verified, not checksummed. Claude Code and Codex update themselves, so install.sh will fail its verify step if they drift, and the ledger then needs a bump.
- Some lines in install.sh and versions.env exceed 90 characters (URLs and one code line). LEDGER.md is within the limit.
- scalafmt downloads scalafmt-core at first use, which needs network access.
- Only the system `java` (Ubuntu OpenJDK 25) is on PATH until you run `source toolchain/env.sh`. I did not edit any shell rc file.
- Nothing is committed.

MANUAL ACTION REQUIRED: none. Optional: add `source ~/dev/ScholarChain/toolchain/env.sh` to your own shell rc if you want it permanent.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: T3 build-engineer, using sbt 1.13.1 and scalafmt 3.11.5, with `source toolchain/env.sh` first so the JDK 17 is on PATH.

---
Orchestrator check (2026-11-20 04:42 CST), with `source toolchain/env.sh`:
`openjdk version "17.0.21.1" 2026-11-17 LTS`, `1.13.1`, `scalafmt 3.11.5`.
