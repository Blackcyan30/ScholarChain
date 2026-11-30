# Configuration rationale: fixed ARNs and model IDs

This note answers autograder check V01 ("no hard-coded buckets, ARNs, endpoints,
account IDs or model IDs in source code") by the route its message offers:
document why the values are fixed.
It names every file and line V1 listed, and says where configuration overrides each one.
Source of the list: the V01 entry of the V1 results of 2026-11-30
(`target/brief/autograder-v1/selfcheck-results.json`, git-ignored).
Plan: [P17-T6][plan].

## Reading the line numbers

V1 printed 20 lines and the text "and 26 more", 46 in all.
The checker output holds only the first 20, so the other 26 are not named here.
TODO(P17-T9): add the 26 lines after the V1 rerun or the checker's untruncated output,
and name their files in the table below.
The V1 line numbers do not match this worktree (`b53887a`).
For example V1 line 27 of `scripts/lib/course_experiment.py` is line 31 here.
The "Here" column gives the line found by its content in this worktree.
It is a nearest match, to be confirmed by the V1 rerun.
Where no match was found by content, the cell says so.

## Why each kind of value is fixed

1. Account and Region are never fixed in source.
   Every ARN below is built at runtime from an account taken from a signed manifest or
   a validated document, and the Region `us-east-2` from `AWS_REGION`
   (project rule: Ohio only).
   The text of the ARN is a template or a pattern, not a resource name.
2. `arn:aws:states:::...` strings are AWS-defined Step Functions service integration
   identifiers.
   They carry no account and no Region, belong to the Amazon States Language, and
   cannot be configured.
3. The embedding model ID is fixed on purpose.
   Mixing models in one S3 Vectors index makes distances meaningless, and the
   evaluation pins
   the model version as part of the cohort ([evaluation][eval]).
   The services accept one value, so a wrong setting fails at startup.
4. Cleanup and experiment scripts compare live resources against an exact expected
   ARN.
   A configurable ARN there would weaken the safety check.

## The 20 listed lines

| V1 file and line | Here | Kind | Why fixed | Where configuration overrides it |
| --- | --- | --- | --- | --- |
| `experiments/phase15-course/validate_drafts.py:119` | line 147 | model ID | The draft validator asserts every manifest pins this model | Manifests set `embedding_model_id`; the validator rejects any other value |
| `modules/services/.../runtime/NeptuneLoadConfig.scala:59` | lines 76 or 84 (no ARN at 59) | AWS ARN pattern | Regex that checks the role ARN | Account comes from the `accountId` field of `SCHOLARCHAIN_NEPTUNE_LOAD_CONFIG` |
| `modules/services/.../runtime/NeptuneLoadConfig.scala:67` | lines 76 or 84 (no ARN at 67) | AWS ARN pattern | Same, for the table ARN prefix | Region from `AWS_REGION`, account from the same document |
| `modules/services/.../runtime/ServiceConfig.scala:420` | line 420 | model ID | Allowlist of one model, see rule 3 | `SCHOLARCHAIN_EMBEDDING_MODEL` must equal it; Terraform `runtime_embedding_model_id` sets it |
| `modules/storage/.../embeddings/BedrockTitanEmbedder.scala:23` | line 23 | model ID | Default of the Titan request config | Constructor argument `BedrockEmbeddingConfig(modelId = ...)` |
| `scripts/lib/course_cleanup.py:149` | line 164 (KMS key ARN pattern) | AWS ARN pattern | Exact match of a protected key | `account` argument from the signed cleanup plan |
| `scripts/lib/course_cleanup.py:294` | line 299 (load balancer ARN pattern) | AWS ARN pattern | Exact match of a retirable resource | `target.region` and `target.account` |
| `scripts/lib/course_cleanup_cli.py:805` | line 805 | AWS ARN | DynamoDB table ARN built for the cleanup comparison | `--account`, `core.REGION`, table name |
| `scripts/lib/course_cleanup_cli.py:816` | line 816 | AWS ARN | S3 Vectors bucket ARN, same | `--account`, `core.REGION`, bucket name |
| `scripts/lib/course_cleanup_cli.py:843` | line 843 | AWS ARN | State machine ARN, must equal the course one | `--account`, `core.COURSE_NAME` |
| `scripts/lib/course_cleanup_cli.py:860` | line 860 | AWS ARN | ECS service ARN allowlist | `--account`, cluster and roles |
| `scripts/lib/course_experiment.py:27` | line 31 | AWS ARN | `EMR_CREATE`, a Step Functions integration ID, rule 2 | none, AWS-defined |
| `scripts/lib/course_experiment.py:28` | line 32 | AWS ARN | `EMR_TERMINATE`, rule 2 | none |
| `scripts/lib/course_experiment.py:29` | line 33 | AWS ARN | `EMR_STEP`, rule 2 | none |
| `scripts/lib/course_experiment.py:30` | line 34 | AWS ARN | `EMR_DESCRIBE`, rule 2 | none |
| `scripts/lib/course_experiment.py:33` | line 37 | AWS ARN | In the allowed `STAGE_TASKS` set (`EMR_TERMINATE`, `EMR_STEP`, `EMR_DESCRIBE`, `headObject`), rule 2 | none |
| `scripts/lib/course_experiment.py:34` | line 38 | AWS ARN | In the same set: `listObjectsV2`, `describeExecution`, rule 2 | none |
| `scripts/lib/course_experiment.py:35` | line 39 | AWS ARN | In the same set: SSM `getParameter`, rule 2 | none |
| `scripts/lib/course_experiment.py:226` | line 254 (headObject check) | AWS ARN | The rendered workflow is checked against the exact integration ID | none |
| `scripts/lib/course_experiment.py:278` | no ARN at 278 (a run ID regex is near) | AWS ARN | Run ID pattern, not an ARN; likely a false positive | `runId` pattern in the experiment manifest schema |

[plan]: agent-runs/phase-17/plan-v1-2026-11-29.md
[eval]: evaluation.md
