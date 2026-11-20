HARNESS: claude-code
MODEL: haiku (claude-haiku-5-5), low tier per the work order; the role's default tier is standard

STATUS: COMPLETE
OWNER: toolchain-engineer
WORK ORDER: phase 02, repair loop round 2, review-02 finding 2: document SCHOLARCHAIN_TOOLS in toolchain/LEDGER.md "Use" and list the toolchain's environment inputs.
FILES CREATED: none
FILES MODIFIED: /home/talha/dev/ScholarChain/toolchain/LEDGER.md (added "### The `SCHOLARCHAIN_TOOLS` override" and "### Environment inputs" under "## Use"; no other text changed)
COMMANDS RUN:
- sed -n on toolchain/env.sh and toolchain/install.sh, and grep -noE of every $VAR and ${VAR} reference in both scripts and in toolchain/versions.env.
- grep -n 'SCHOLARCHAIN_TOOLS:-' toolchain/env.sh toolchain/install.sh: both print the default `$HOME/.local/share/scholarchain-tools` (env.sh line 6, install.sh line 10).
- bash -n toolchain/env.sh and bash -n toolchain/install.sh: both exit 0.
- awk 'length($0)>90' toolchain/LEDGER.md: no output (no line over 90 characters).
- grep -c of an em dash in toolchain/LEDGER.md: 0.
- grep of the installed sbt launcher for SBT_OPTS, JAVA_OPTS, JAVA_TOOL_OPTIONS and SBT_NATIVE_CLIENT: lines 304, 315-322, 412-415.
- printenv check: SCHOLARCHAIN_TOOLS is unset in this shell.
TEST RESULTS: not applicable (documentation-only change; bash -n passed on both scripts).
VALIDATION RESULTS:
- Default agreement: env.sh and install.sh both use ${SCHOLARCHAIN_TOOLS:-$HOME/.local/share/scholarchain-tools}. They agree, so no behaviour discrepancy was found.
- Direct reads by env.sh and install.sh: SCHOLARCHAIN_TOOLS, HOME, PATH. Documented in LEDGER.md.
- Indirect reads by tools the scripts run: sbt launcher reads SBT_OPTS, JAVA_OPTS, JAVA_TOOL_OPTIONS, SBT_NATIVE_CLIENT (observed in the launcher source). Documented in LEDGER.md with the note that SBT_OPTS can override the sbt version pin.
- curl may read proxy and CA variables; documented as not checked here.
- env.sh and install.sh and versions.env were not changed.
- Mismatches with other files: none found by this round's grep; the LEDGER "Mismatches" section is unchanged.
ASSUMPTIONS:
- The sbt-version override via SBT_OPTS is the reviewer's observation (review-02-report.md, finding 1). I cited the launcher source lines, but I did not re-run the override probe.
- The curl variables are named from general knowledge, not checked against curl's docs or binary, and are labelled as unverified in the ledger.
- The reviewer's suggestion to have build-engineer reference SCHOLARCHAIN_TOOLS in the build.sbt header is build-engineer's (finding 1 / build.sbt), not done here.
RISKS:
- Deliberately not done: no change to env.sh or install.sh behaviour, per the work order. Nothing was installed or run.
- The ledger now says to unset SBT_OPTS and the other sbt variables for a reproducible build. Enforcing that is not in this round's scope; it stays with build-engineer and the reviewer's finding 1.
- Left state: toolchain/LEDGER.md edited, not committed. The toolchain/ directory is untracked in git as of the session start, so git diff shows nothing for it.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: the code-reviewer's round 3 verdict on finding 2 (fresh reviewer, fresh context); documentation-engineer mirrors this in STATUS.md if the review passes.
