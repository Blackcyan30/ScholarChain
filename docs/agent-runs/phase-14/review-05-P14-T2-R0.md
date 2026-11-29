Saved by the orchestrator unchanged from the code-reviewer final message (P14-T2 first review).

HARNESS: claude-code
MODEL: opus (claude-opus-5-5), effort high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P14-T2 first review (C22)
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: git diff/status; focused unittest discover runs; two read-only Python repro snippets (scratchpad)
TEST RESULTS:
- `unittest discover -p test_neptune_loader_launch.py` - Ran 14, OK
- `-p test_image_push.py` - Ran 6, OK
- `-p test_release_window_smoke.py` - Ran 12, OK
VALIDATION RESULTS: REQUEST_CHANGES
Spec gate: services healthy and ready PASS. Image digests match the commit PASS. Evidence-backed smoke on loaded data PASS (by design). No critical alarm FAIL. Report archived FAIL. Rule 3 PASS. Rule 5 PASS. $25 cap PASS.
1. NEW major: the archive cannot take the smoke evidence. `window_teardown.py:821-840` `_companion_evidence` still needs a `release`/`READY` receipt with `smoke.evidenceId`. After this diff, `phase12_ops.py:732` writes only health fields, and the query-smoke receipt (`:918-927`) is `query-smoke`/`VERIFIED`. Repro: feed both shapes to `_companion_evidence(req, "succeeded", root)`. Both are refused ("no verified collaboration..." and "does not attest the READY approved deployment"). With EXTRA-EVIDENCE signed, the watcher raises at capture (`:962`) before retirement, so NAT and Neptune keep billing. With `none`, the smoke evidence never reaches the archive. Owner: infra-engineer.
2. NEW major: no scripted path removes the new key. `emr_storage_key.tf:1-6,15` says cleanup never names it. In fact `course_cleanup_plan.py:30,99` refuses any `aws_kms_*` deletion (repro: `_protected_touch` returns `aws_kms_key.emr_ebs[0]`), and `plan.sh` refuses the deletion too (`phase12_ops.py:385`). The reused tfvars keep `bounded_pipeline`, so the key outlives cleanup at $1 per month with no Terraform removal path. Owner: infra-engineer.
3. NEW minor: nothing reads alarm state. There is no `describe-alarms` in deploy or query-smoke, and no receipt records alarms. Owner: infra-engineer.
4. NEW minor: `neptune_loader_launch.py:251-254,422-424`. A `describe-tasks` MISSING right after RunTask (eventual consistency), or a throttle with `AWS_MAX_ATTEMPTS=1`, gives exit 4, or exit 1 "refused before any launch", while the task runs. A rerun resumes it, but the runbook says stop on non-zero. Repro: a fake that returns `{"tasks":[],"failures":[{"reason":"MISSING"}]}` once.
5. NEW nit: `ca_bundle` (`phase12_ops.py:778`) calls the file "signed" but checks only `is_file`. A wrong file fails closed, but only after apply.
6. NEW nit: `verified_load` (`:883`) does not tie the loader receipt's runId, Neptune ID or task ARN to the gate; only its hash is recorded.
Probes that held: client token is 64 hex; network-config JSON matches the API shape; task ARN regex; awslogs stream name; ECR manifest is hashed and the immutable tag is re-verified read-only; create-only uploads; key policy delegates to account IAM, plus the Spot grant; profile IDs refused; no TLS skip (`--cacert`, `--disable`).
ASSUMPTIONS: AWS behavior is judged from documentation, not from live calls.
RISKS: not reviewed: the `test_hadoop_staging` and `test_phase12_ops` diffs in detail, operator IAM, and whether the Spark JAR size fits the limit.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: infra-engineer repairs 1 and 2 (3 and 4 recommended), then re-review.
