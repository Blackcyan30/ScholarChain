HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: COMPLETE
OWNER: toolchain-engineer
WORK ORDER: P12-T0
FILES CREATED:
- `target/phase-12-tools/terraform_1.17.2_darwin_arm64.zip` (ignored)
- `target/phase-12-tools/terraform` (ignored)
FILES MODIFIED: none
COMMANDS RUN: `uname -sm`, `curl`, `shasum -a 256 -c -`, `unzip -n`, `cmp`,
`file`, `stat`, `du -sh`, `terraform fmt -check -`, `git check-ignore`.
TEST RESULTS: `terraform fmt -check -` passed the formatted fixture with exit 0 and
identified the unformatted fixture with exit 3.
VALIDATION RESULTS: `uname -sm` reported `Darwin arm64`.
`shasum -a 256 -c -` reported `OK` against the [HashiCorp checksums][sha].
Archive SHA-256 is `da0c7ef278a911347862758e7573a5907365e66485c2637cf5c217c5e227992e`.
`unzip -p ... terraform | cmp - target/phase-12-tools/terraform` matched exactly.
`file` identified an arm64 Mach-O 64-bit executable.
`du -sh target/phase-12-tools` reported 152 MiB.
`git check-ignore` confirmed both artifacts are ignored.
ASSUMPTIONS: C19 limits this pin to Track 2's Phase 12 local validation.
RISKS: Linux execution and integration with the repository-wide installer are pending.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Run the offline checks with `target/phase-12-tools/terraform`.

[sha]:
  https://releases.hashicorp.com/terraform/1.17.2/terraform_1.17.2_SHA256SUMS
