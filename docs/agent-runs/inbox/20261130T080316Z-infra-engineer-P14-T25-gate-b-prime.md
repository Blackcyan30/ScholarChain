# P14-T25 gate B' sheet: 100k binding under the fence (infra-engineer)

Report: `20261130T080316Z-infra-engineer-P14-T25.md`.
INCOMPLETE: there is no signable B' plan.
The truthful binding fails Terraform validation, so no `.tfplan` exists and nothing here
has written to AWS.
Never sign this block until a new addendum gives the plan SHA-256.
`IN` is `/Users/talha/dev/ScholarChain-t1/target/infra-engineer/p14`.

## 1. The blocker

- The producer manifest of `p15-fetch-100k-1` (`result.json` VERIFIED, 102,000 works,
  sha `5696daa8...e1b34b`) records `source_sha256` as
  `"UNVERIFIED: not published for the release"`.
  That is the dataset contract (`datasets/dataset-manifest.yaml:4`: anything not observed is
  a string starting with "UNVERIFIED").
- `infra/terraform/environments/course/emr.tf:115` requires
  `input_manifest.source_sha256` to match `^[a-f0-9]{64}$`.
- Verbatim, `plan.sh` with the true manifest values:
  `Error: Invalid value for variable` ... `This was checked by the validation rule at
  emr.tf:98,3-13.` ... `==> plan failed: terraform failed with exit 1`.
- Isolation probe: the same tfvars with only that field set to a 64-hex placeholder passed
  validation (`Plan: 0 to add, 3 to change, 0 to destroy.`, `emrDataFence: true`).
  That probe used placeholder values, lived in the scratchpad only, and was deleted.
- Writing any hex value here would be false provenance, so the field is left as recorded.

## 2. Fix (cheapest correct), for the orchestrator to route

1. infra-engineer: `emr.tf:115` accepts a 64-hex digest or the dataset contract's
   `UNVERIFIED: ...` text (no control characters, bounded length), with a
   `terraform test` case for both and a refusal case.
   The field is provenance only: no runtime path reads it (the workflow and Hadoop use
   `hadoop_graph.source_sha256`, which is the verified subset sha).
2. code-reviewer on that diff; the human merges track-1 into main (this also puts the
   release commit on main, see section 5).
3. REL moves to the fix commit `X`; staging dry run, then upload, attempt `p14-stage-7`
   ($0.01), because the revision must equal the clean HEAD (`phase12_ops.py:1035`).
4. B' plan at `X`. A' stays valid: it is applied, and starts are off.

## 3. B' values, ready except two items

Same as `IN/course-hadoop-bd2e574-a.tfvars` (A'), with `bounded_pipeline` replaced:

| Field | Value |
|---|---|
| `mode` | `hadoop-j09` |
| `run_size` | `integrated` (instance type default `m6g.xlarge`) |
| `revision` | the fix commit `X` (bd2e574 if the human rules otherwise) |
| `source_key`, `input_manifest.s3_key` | `dblp-subset/snapshot_date=2026-11-01/integrated-100k/dblp-2026-11-01.integrated-100k.xml` |
| `source_etag` | OPEN: needs one read-only `head-object` on that key; my earlier `head-object` was refused by the tool policy |
| `snapshot_label`, `input_manifest.snapshot_label` | `2026-11-01` |
| `hadoop_jar` | `hadoop-0.1.0-SNAPSHOT.jar` |
| `hadoop_graph.source_sha256`, `input_manifest.sha256` | `5696daa8b0a29fb687ec9f9ee8d7f293ffdaed6c7d7cb27d854c133bb2e1b34b` |
| JAR, publisher, ops checksums | the values in A' (they equal the bd2e574 staging manifest); rechecked against `X`'s staging manifest |
| `input_max_bytes` | `104857600` (100 MiB; the subset is 71,036,857 bytes; ceiling 512 MiB) |
| `input_manifest.source_uri` | `https://drops.dagstuhl.de/storage/artifacts/dblp/xml/2026/dblp-2026-11-01.xml.gz` |
| `input_manifest.source_sha256` | OPEN: `UNVERIFIED: not published for the release`, after the fix |
| `subset_rule`, `works`, `records`, `bytes` | `integrated-100k`, 102000, 132631, 71036857 |
| `course_corpus_fetch` | unchanged |
| `pipeline_accepts_new_runs` | `false` |

Expected plan, from the probe: `0 to add, 3 to change, 0 to destroy`, with updates to
`aws_iam_policy.data_emr`, `aws_iam_role_policy.pipeline_emr[0]` and
`aws_sfn_state_machine.bounded`; `emrDataFence` true; nothing stateful.

## 4. B' gate block (template; the plan SHA and the commit are not known yet)

Cost: $0.05 (NAT and IPv4 about one hour; IAM and workflow updates are free).
Budget: 24.65 now; staging at `X` takes 0.01 more.

```text
# Phase 14 human gate

## S2 step B' of three: the 100,000-work binding under the fence, starts off

A' landed: starts off on version :3, the EMR trust is the documented scope and staging
p14-stage-6 is VERIFIED. Step B' moves the revision and binds the verified 100k subset
p15-fetch-100k-1 under the EMR data fence; step C' enables starts.

APPROVED-COMMIT: <X>
APPROVED-ENVIRONMENT: course
APPROVED-PLAN-SHA256: <B' planSha256 from the addendum>
COST-ESTIMATE-USD: 0.05
BUDGET-REMAINING-USD: 24.64
APPROVED-STAGING-OPERATION: hadoop-j09-stage
APPROVED-STAGING-COMMIT: <X>
APPROVED-STAGING-ENVIRONMENT: course
APPROVED-STAGING-AWS-ACCOUNT: 762197749394
APPROVED-STAGING-AWS-PROFILE: scholarchain-project
APPROVED-STAGING-MANIFEST-SHA256: <X staging manifest SHA-256>
APPROVED-STAGING-ATTEMPT-ID: p14-stage-7
APPROVED-STAGING-PUT-OBJECTS: hadoopJar,publisher,ops,sparkJar
STAGING-COST-ESTIMATE-USD: 0.01
APPROVED-STAGING-LIMIT-USD: 0.01
STAGING-BUDGET-REMAINING-USD: 24.65
APPROVED-ARCHIVE-PREFLIGHT-KEY: windows/preflight/43410296af148b364a8bb6b25bc6bef1de355f4f/s1-archive-key-probe.txt
ARCHIVE-PREFLIGHT-COST-ESTIMATE-USD: 0.00
ARCHIVE-KEY-RETIREMENT-DATE: 2026-12-28
```

The staging lines can be signed first, alone with the carried A' lines, so the upload runs
before the B' plan; B' then needs only the three plan lines.
The B' apply runs under the fence: deploy-engineer reads the live disabled workflow
(`emrDataFence` drain observation); A' already disabled it.

## 5. C' and the integrated Hadoop run

Sign with C' (known before its apply):
- The C' plan lines: `APPROVED-COMMIT`, `APPROVED-ENVIRONMENT`, `APPROVED-PLAN-SHA256`,
  `COST-ESTIMATE-USD`, `BUDGET-REMAINING-USD`.
  C' cost carries the Hadoop stage, as C carried S3: the run check needs
  `COST-ESTIMATE-USD <= APPROVED-RUN-LIMIT-USD <= BUDGET-REMAINING-USD`.
- The constant run lines: `APPROVED-RUN-ID` (a new ID, never `p14-hadoop-1`),
  `APPROVED-AWS-ACCOUNT`, `APPROVED-AWS-PROFILE`, `APPROVED-STATE-MACHINE-ARN`,
  `APPROVED-RUN-LIMIT-USD` (at most the experiment manifest's `maxCostUsd`).

Sign only after the C' apply:
- `APPROVED-DEPLOYMENT-RECEIPT-SHA256` and `APPROVED-STATE-MACHINE-VERSION-ARN` (the
  published version, from the C' deploy receipt).
- The integrated Hadoop experiment manifest (experiment-engineer): it pins the C' plan and
  deploy receipt SHAs, is committed on main under `docs/agent-runs/phase-15/approved/`,
  and its SHA goes in the phase 15 gate as `APPROVED-EXPERIMENT-MANIFEST-SHA256`.

Does the release commit being off main matter?
- Plans, applies, staging and a plain `run-bounded-pipeline.sh` run: no; they read the gate
  from main and need only the clean REL HEAD.
- The integrated run through `run-experiment.sh`: yes.
  `course_experiment.py:164-166` requires the manifest commit to be an ancestor of main,
  and `bd2e574` is not (checked: `merge-base --is-ancestor` fails; bcafbc8 is on main).
  So the human merges track-1, with `X`, into main before the integrated run; the fix
  route in section 2 does this anyway.
