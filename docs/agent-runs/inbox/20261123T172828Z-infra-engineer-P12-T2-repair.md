HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: BLOCKED-ON
OWNER: infra-engineer
WORK ORDER: P12-T2 first repair
FILES CREATED: none
FILES MODIFIED:
- `infra/terraform/environments/course/data.tf`
- `infra/terraform/environments/course/data_access.tf`
COMMANDS RUN: Scoped source assertions, Terraform format check and shared validation.
TEST RESULTS:
- Local Python source assertions failed 3/3 before edits and passed 3/3 after edits.
  Assertions covered Hadoop rename/retry, raw staging expiry and persistent protection.
- `terraform fmt -check -diff` over both data files exited 0.
VALIDATION RESULTS:
- `terraform validate -no-color` exited 1 during P12-T3 authoring.
  It identified unfinished SQS and CloudWatch resource references in the runtime.
- EMR deletes are confined to mutable per-run Hadoop and Spark work prefixes.
  Immutable bounded raw inputs and packaged job artifacts have read-only access.
- Raw expiry covers 2 DBLP and 12 ORCID staging keys plus up to 100 approved keys.
  The persistent vector index address variants set literal `prevent_destroy`.
- AWS calls and spend: zero. Plan counts, replacements and SHA-256 remain unmeasured.
ASSUMPTIONS: Approved manifests reserve the `.staging` suffix for transient bytes.
RISKS: Unenumerated full-corpus staging needs a future dedicated prefix.
MANUAL ACTION REQUIRED: Review and sign the later live plan before applying.
BLOCKED-ON OWNER: infra-engineer
BLOCKED-ON EVIDENCE: Scoped re-review found curated `pipeline-work/` noncurrent
versions retained after rewrite or deletion. Shared validation awaits P12-T3.
NEXT GATE: Curated lifecycle follow-up and one combined offline validation.
