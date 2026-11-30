# P14-T11 evidence: unique state names and live definition validation (infra-engineer)

Report: `20261130T032716Z-infra-engineer-P14-T11.md`.
No plan, no apply; the only AWS calls were `stepfunctions validate-state-machine-definition`.

## 1. Reproduction before the fix (test first)

New test `test_every_sitting_renders_a_machine_with_unique_state_names` in
`scripts/tests/test_bounded_workflow_render.py` renders the whole definition
(`definition = jsonencode({...})` lifted from `aws_sfn_state_machine.bounded`) for every
sitting and walks `States`, every Parallel `Branches[*]` and every Map `ItemProcessor`
or `Iterator`.

On the unfixed `workflow.tf`: `FAILED (failures=7)`, each
`['HeadAsset', 'InvalidAsset', 'VerifiedAsset', 'VerifyAsset'] != []`, for the sittings
Hadoop enable (S2, S3), Hadoop integrated, Hadoop burst, Spark window (S4, S5), Spark
burst window, release (S6) and window and teardown (S7).
Foundation idle, cleanup and legacy sample passed (no Parallel state).

The same S2 definition at the API, before the fix (verbatim, abridged to the codes):

```text
"result": "FAIL"
DUPLICATE_STATE_NAME  Duplicate State name: HeadAsset      /States/CheckReleaseArtifacts/Branches[1]/States/HeadAsset
DUPLICATE_STATE_NAME  Duplicate State name: InvalidAsset   /States/CheckReleaseArtifacts/Branches[1]/States/InvalidAsset
DUPLICATE_STATE_NAME  Duplicate State name: VerifiedAsset  /States/CheckReleaseArtifacts/Branches[1]/States/VerifiedAsset
DUPLICATE_STATE_NAME  Duplicate State name: VerifyAsset    /States/CheckReleaseArtifacts/Branches[1]/States/VerifyAsset
(the same four again at Branches[2]; 8 errors, as in the P14-T10 plan error)
```

## 2. Fix

`workflow.tf` `CheckReleaseArtifacts`: `for index, asset in local.pipeline_verified_assets`,
and branch `index` names its states `HeadAsset<index>`, `VerifyAsset<index>`,
`VerifiedAsset<index>` and `InvalidAsset<index>` (with matching `StartAt`, `Next` and
`Default`).
Resources, arguments, conditions, error names and branch order are unchanged.

## 3. After the fix: every sitting at the API

Command, per file, from the scratch render directory:

```sh
aws stepfunctions validate-state-machine-definition --definition file://<sitting>.json \
  --type STANDARD --severity WARNING --profile scholarchain-project --region us-east-2 \
  --no-cli-pager --output json
```

`--severity WARNING` returns warnings as well as errors.
Every call exited 0 with this exact body:

```json
{
    "result": "OK",
    "diagnostics": [],
    "truncated": false
}
```

| Sitting (fixture inputs) | Rendered SHA-256 (compact JSON) | Bytes | Result |
|---|---|---|---|
| foundation idle (S1) | `1b0f74ff...ed0a23` | 251 | OK, 0 diagnostics |
| Hadoop enable (S2, S3) | `50260f28...859ef7` | 14646 | OK, 0 diagnostics |
| Hadoop integrated (Phase 15) | `28684f5e...fc61fc1c` | 14866 | OK, 0 diagnostics |
| Hadoop burst (Phase 15) | `3f861791...7d740` | 14866 | OK, 0 diagnostics |
| Spark window (S4, S5) | `465565a0...f0cebb` | 10982 | OK, 0 diagnostics |
| Spark burst window (Phase 15) | `d9c7ea86...a1028` | 11514 | OK, 0 diagnostics |
| release (S6) | `465565a0...f0cebb` (same as S4) | 10982 | OK, 0 diagnostics |
| window and teardown (S7) | `465565a0...f0cebb` (same as S4) | 10982 | OK, 0 diagnostics |
| cleanup | `8a1dba2a...e3732b9` | 237 | OK, 0 diagnostics |
| legacy sample | `a74a9226...105dbf` | 6334 | OK, 0 diagnostics |

- S6 and S7 render the S4 machine: `workflow.tf` reads no runtime variable, and the S7
  retirement flags change no state.
- The fixture uses account `111122223333` and `fixture-*` buckets; the API checks syntax
  and semantics only, not that ARNs exist, so the real values cannot change this result.
- No other server-side definition error exists, so no second fix was needed.

## 4. Other readers of the names (scripts/** and infra/**)

Search for `HeadAsset|VerifyAsset|VerifiedAsset|InvalidAsset` found only:
- `scripts/lib/course_experiment.py` `check_assets` (fixed, per the orchestrator's update);
- `scripts/tests/test_course_experiment.py` `definition()` fixture (fixed);
- `scripts/tests/test_bounded_workflow_render.py` (fixed).
`workflow_access.tf` reads `local.pipeline_verified_assets` for bucket and key ARNs only.

## 5. My hunks against HEAD (for a commit of this task alone)

- `infra/terraform/environments/course/workflow.tf`: HEAD 397-427, one hunk (no P15-T1
  edit in this file).
- `scripts/tests/test_bounded_workflow_render.py`: whole diff is mine (no P15-T1 edit).
- `scripts/tests/test_course_experiment_assets.py`: new file.
- `scripts/lib/course_experiment.py`, `check_assets` only, HEAD lines 221-233
  (`git diff -U0` hunks `-221,3`, `-225`, `-228`, `-230,3`); P15-T1's nearest hunks are
  at HEAD 90 and 356, so none touches or sits next to mine.
- `scripts/tests/test_course_experiment.py`, `definition()` fixture only, HEAD lines 63-64,
  70-74 and 92 (hunks `-63,2`, `-70,5`, `-92`); P15-T1's only hunk is at HEAD 572.
