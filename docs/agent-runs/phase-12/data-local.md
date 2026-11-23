# Phase 12 storage checkpoint

P12-G2 completed under Codex with `gpt-6.2-sol` high.
Track 2 committed the reviewed storage scope at `043e2a5`.
The foundation docs checkpoint is `e3a18cc` and the corrected Phase 9/10 gate is
`6fe6a8a`. [Foundation evidence][foundation], [corrected Phase 9/10 gate][gate].

## Approved storage scope

- Seven private, encrypted, versioned S3 buckets cover raw, curated, graph, RAG,
  artifact, log and report data. [Committed source][data].
- Five encrypted on-demand DynamoDB tables use string `pk` and `sk` keys.
  Query sessions use `expiresAt` for TTL and persistent tables have point-in-time
  recovery. [Committed source][data].
- The five S3 Vectors indexes use the pinned AWS provider, with `prevent_destroy`
  on their persistent Terraform addresses. [Committed source][data].
- Private Neptune defaults off.
  When enabled, it uses an encrypted serverless writer, IAM authentication and a
  separate bulk-load role. [Committed source][data], [access policies][access].
- EMR can mutate curated `pipeline-work/` objects only within per-run Hadoop and
  Spark paths.
  It reads bounded raw inputs and packaged job artifacts.
  Curated pipeline work expires noncurrent versions after one day and retains
  current evidence. [Access policies][access], [lifecycle follow-up][followup].
- The raw staging rules cover two pinned DBLP keys, 12 pinned ORCID keys and up to
  100 explicitly approved additional keys. [First repair receipt][repair].

The final storage re-review also closed the cross-group bootstrap finding.
The source belongs to P12-T3, where the workflow and its role refer to the exact
configured release bootstrap object. [Final re-review below][final-review].

## Local check evidence

- The original file-presence check exited 1 before authoring.
  Recursive format verification and course-root validation each exited 0 on the
  then-current scope. [Initial receipt][initial].
- The Hadoop rename and retry, raw staging expiry, and persistent index protection
  assertions failed 3/3 before the first repair and passed 3/3 afterward.
  `terraform fmt -check -diff` over both data files exited 0.
  Shared validation during P12-T3 authoring exited 1 with unfinished SQS and
  CloudWatch references. [First repair receipt][repair].
- The targeted curated lifecycle assertion exited 1 before the follow-up, then
  exited 0 with the exact prefix and behavior checked.
  `terraform fmt -check` on `data.tf` exited 0. [Lifecycle follow-up][followup].
- The assembled course root later passed `terraform validate -no-color` with exit 0
  and no warnings before the next P12-T3 repairs.
  The final frozen-root result remains a separate check. [P12-T3 receipt][runtime].

The optional assertion in P12-B1 stays parked under C9.
Its exact denial remains in the [initial receipt][initial].
The local work observed zero live AWS calls and $0 spend.
Live plan counts, stateful replacements and human approval remain under P12-B4.
[Foundation parks][foundation], [phase scope](prompt.md#local-acceptance).

## Foundation and data review

```text
HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P12-T1 foundation and P12-T2 data
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: `git status`, `git diff --check`, scoped source and reference reads.
TEST RESULTS: Owner receipts record pinned `init -backend=false`, `fmt -check` and `validate` exit 0. Reviewer reran none.

VALIDATION RESULTS:

**P12-T1 APPROVE.** PASS 1763–1776, 1835–1836, 1838, 2753–2754. Exact provider lock, documented encrypted remote state, two AZs, private routes, role-chained security groups, and paid networking disabled by default.

**P12-T2 REQUEST_CHANGES.** All findings MAJOR, infra-engineer.

- [data_access.tf](/Users/talha/dev/ScholarChain-t2/infra/terraform/environments/course/data_access.tf:115): A curated S3A run cannot delete `_run-manifest.json.pending` during rename. Retry also cannot remove partial output. Scope permissions to the run output or stage outside S3. [JobSupport.scala](/Users/talha/dev/ScholarChain-t2/modules/hadoop/src/main/scala/scholarchain/hadoop/common/JobSupport.scala:34)
- [data.tf](/Users/talha/dev/ScholarChain-t2/infra/terraform/environments/course/data.tf:104): Normal raw `.staging` promotion leaves the entire noncurrent version indefinitely. Expire dedicated staging objects while preserving snapshots. [Fetch script](/Users/talha/dev/ScholarChain-t2/datasets/scripts/common.sh:66) · [S3 version deletion](https://docs.aws.amazon.com/AmazonS3/latest/userguide/DeletingObjectVersions.html)
- [data.tf](/Users/talha/dev/ScholarChain-t2/infra/terraform/environments/course/data.tf:192): Changing persistent `vector_dimension` from 1024 to 512 replaces all five indexes without deletion protection. [Pinned provider](https://raw.githubusercontent.com/hashicorp/terraform-provider-aws/v6.73.0/website/docs/r/s3vectors_index.html.markdown)

PASS scoped 1781–1782, 1785–1786, 1797–1812, 2295–2326, 2749. FAIL 1779, 1787 lifecycle, 1837, 2748. Gates 1867–1868 PASS, 1866 FAIL, 1869 source PASS, 1871 T1 PASS/T2 FAIL. Live 1865, 1869 plan and 1870 PARKED.

ASSUMPTIONS: Approved remote backend supplied separately.
RISKS: Execution and scripts outside scope.
MANUAL ACTION REQUIRED: Later live plan approval.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: T2 repair and independent re-review. The denied optional assertion was untouched.
```

## First data re-review

```text
HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P12-T2 storage re-review
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: `git status`, `rg`, `nl`, and `sed` for read-only evidence.
TEST RESULTS: No rerun. Owner recorded three failing checks followed by three passes.

VALIDATION RESULTS: **REQUEST_CHANGES.**

- **CLOSED:** Hadoop rename and retry have write and delete access within the curated work lane. Immutable inputs remain read-only. Raw staging rules match the committed DBLP and ORCID staging names and bounded custom keys. Persistent vector indexes have `prevent_destroy`.
- **MAJOR, infra-engineer.** [data.tf](/Users/talha/dev/ScholarChain-t2/infra/terraform/environments/course/data.tf:136) has no noncurrent expiration for curated pipeline work. A Hadoop manifest rename or partial-output retry leaves obsolete versions indefinitely. Expire noncurrent versions only within that lane, preserving current evidence. FAIL 2748.
- **MAJOR, infra-engineer.** [data_access.tf](/Users/talha/dev/ScholarChain-t2/infra/terraform/environments/course/data_access.tf:14) covers released job JARs. An approved `bootstrap=setup.sh` points to `releases/<revision>/bootstrap/setup.sh`, which the EMR instance role cannot read. Grant access to the configured object. FAIL 1779 and 1866. [Workflow reference](/Users/talha/dev/ScholarChain-t2/infra/terraform/environments/course/workflow.tf:111)

ASSUMPTIONS: Raw staging names follow the committed suffix convention.
RISKS: Live plan and execution remain unverified under C19.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Repair both findings and re-review before 1871 approval.
```

## Final lifecycle and bootstrap re-review

```text
HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P12-T2 final lifecycle and bootstrap re-review
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: `git diff --check` passed. Scoped source inspection completed.
TEST RESULTS: Owner observed the lifecycle regression fail before the fix and pass afterward. No reviewer rerun.

VALIDATION RESULTS: **APPROVE** for the scoped changes.

- **CLOSED:** The curated `pipeline-work/` rule expires only noncurrent versions after one day. It covers Hadoop manifest promotion and partial-output retries while preserving current evidence, raw snapshots, and sibling prefixes. [data.tf](/Users/talha/dev/ScholarChain-t2/infra/terraform/environments/course/data.tf:175)
- **CLOSED:** EMR receives `s3:GetObject` on the exact configured bootstrap object. Validated filenames exclude traversal and wildcards. The workflow uses the same key and depends on its policy. A null bootstrap creates neither the grant nor the action. [emr.tf](/Users/talha/dev/ScholarChain-t2/infra/terraform/environments/course/emr.tf:114) · [workflow.tf](/Users/talha/dev/ScholarChain-t2/infra/terraform/environments/course/workflow.tf:258)
- Earlier raw staging and persistent vector repairs remain intact. Scoped PASS 1779, 1787, 1866–1869, 1871 and 2748.

ASSUMPTIONS: Released objects follow the approved revision publication process.
RISKS: Live AWS policy evaluation and execution remain unverified under C19.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Integrated offline validation after P12-T3 freezes. P12-B1 remains parked.
```

## Foundation documentation follow-up

P12-M1 review approved the foundation documentation with one minor style finding:

```text
MINOR, orchestrator, `docs/agent-runs/phase-12/prompt.md:5`: the assignment link occupies 95 columns against the 90-column style rule.
```

[Phase 11 follow-up](deferred.md).

[foundation]: foundation-local.md
[gate]: ../phase-10/gate-packet-corrected.md
[data]: ../../../infra/terraform/environments/course/data.tf
[access]: ../../../infra/terraform/environments/course/data_access.tf
[final-review]: #final-lifecycle-and-bootstrap-re-review
[initial]: ../inbox/20261123T171836Z-infra-engineer-P12-T2.md
[repair]: ../inbox/20261123T172828Z-infra-engineer-P12-T2-repair.md
[followup]: ../inbox/20261123T173033Z-infra-engineer-P12-T2-curated-lifecycle.md
[runtime]: ../inbox/20261123T173454Z-infra-engineer-P12-T3.md
