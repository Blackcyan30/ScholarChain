HARNESS: codex
MODEL: gpt-6.2-sol high (self-reported)

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P12-T2, curated work versions
FILES CREATED: this report
FILES MODIFIED: `infra/terraform/environments/course/data.tf`
COMMANDS RUN: `python3 -` and repo-local `terraform fmt -check` on `data.tf`.
TEST RESULTS:
- `python3 -` scoped policy assertion, before: exit 1, missing curated work rule.
- `python3 -` same assertion, after: exit 0, retained current evidence.
- The assertion derived the work prefix from `data_access.tf`.
  It covered pending manifest and partial Hadoop output keys, the curated bucket gate,
  the exact prefix boundary, noncurrent expiry, and absence of current expiry.
VALIDATION RESULTS: `terraform fmt -check` on `data.tf`, exit 0.
ASSUMPTIONS: One day of old versions suffices for staging, with current evidence retained.
RISKS: Assembled root validation awaits the final P12-T3 configuration.
MANUAL ACTION REQUIRED: Review and sign any later AWS plan before apply.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Scoped review and coordinated offline validation of the assembled root.
