HARNESS: claude-code
MODEL: claude-opus-5-5 (high tier, per the work order)

**Requirements**
| R | Verdict | Why |
|---|---|---|
| R1 | PASS | The deletion allowlist (`course_cleanup.py:27-41`) excludes all S3 and KMS resources. Protected IDs are refused. Archive, keys and state are re-read before and after. |
| R2 | PASS | Plan, delete list, before inventory, archive and backend are each bound by SHA-256 to the gate on `main`. The plan must equal the reviewed list exactly. |
| R3 | PASS | Before and after inventories are stored and deletions are printed before apply. See F2 and F6. |
| R4 | FAIL | F1, F5 |
| R5 | PASS | Minor issue F8. |
| R6 | FAIL | F2, F3, F4, F7 |

**Findings (all NEW, owner infra-engineer)**
- F1 major, `course_cleanup_cli.py:816-832`: an agent can run the dispatcher directly. The hook only matches the string `cleanup.sh` (`guard-dangerous.sh:305,486`), and the code never checks `CLAUDECODE` or `SCHOLARCHAIN_ROLE`. Repro: I piped `python3 -B scripts/lib/course_cleanup_cli.py --account 111122223333` into guard-dangerous.sh and it exited 0. Test to add: with `CLAUDECODE=1` set, the provider factory is never called. The hook side belongs to factory-engineer.
- F2 major, `cli:296-336,816-822`: nothing produces `reviewed-deletions.json` or the before inventory. There is no list or inventory mode, and `plan.sh` refuses cleanup plans. The before file must match `observe()` byte for byte (`name/TableId`, `arn@creationTime`), so a human cannot write it by hand. Test to add: a read-only mode writes both files and never applies.
- F3 major, `course_cleanup.py:21`: the address pattern rejects for_each keys that contain `.` or `/`. When the public ALB exists, state holds `aws_vpc_security_group_ingress_rule.ingress_https["203.0.113.4/32"]`, so `observe()` fails with "invalid resource identity". I reproduced this, and it means cleanup can never run while the ALB exists.
- F4 major, `cli:712`: `timeout=900`. `subprocess.run` SIGKILLs Terraform on timeout, and Neptune instance plus cluster deletion with a final snapshot can take longer. The `.tflock` is then left in the protected backend. Test to add: the apply deadline stops Terraform with SIGINT, not SIGKILL.
- F5 minor: the `--confirm` value and the 12 gate fields are not documented anywhere.
- F6 minor, `cli:423,397`: when the observed inventory drifts, the run reports "mismatched human approval" and the observed inventory is discarded.
- F7 minor, `cli:425`: a receipt path inside the repo makes the tree dirty, so the run refuses after observing.
- F8 nit, `cli:826`: the failure line has no `==>` marker.

**Verdict:** REQUEST_CHANGES

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P11-CLEANUP full C22 review
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: unittest (below); `bash -n scripts/cleanup.sh`; guard hook probe
TEST RESULTS: `SC_RUN_SPARK_REPLAY=0 python3 -B -m unittest scripts.tests.test_course_cleanup scripts.tests.test_course_cleanup_cli` - Ran 34 tests, OK; `bash -n scripts/cleanup.sh` - pass
VALIDATION RESULTS: REQUEST_CHANGES, F1-F8 above
ASSUMPTIONS: none
RISKS: Not reviewed: whether Terraform can produce a delete-only cleanup plan (the Neptune unlock and workflow update are prep steps), whether the S3 Vectors creation-time formats match live AWS, and the window-teardown files.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: infra-engineer repair, then re-review
