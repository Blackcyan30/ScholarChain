Saved by the orchestrator unchanged from the code-reviewer final message (P14-T2-R1 re-review).

VALIDATION RESULTS: REQUEST_CHANGES (one small minor fix)
Spec gate: no critical alarm active PASS (by design, offline). Deployment report archived PASS (by design).
1. CLOSED (major). The watcher archives a VERIFIED query smoke or a READY release receipt. A missing or rejected receipt goes into `companion-status.json` and does not hold retirement.
2. CLOSED (major). Only `emr_ebs[0]` key and alias, the security configuration and the two policies are deletable. Archive and backend stay refused; no other key matches.
3. CLOSED. `alarm_states` fails the smoke on any active critical alarm.
4. OPEN, CARRIED (minor). `neptune_loader_launch.py:256` and `:231` catch only `AwsCommandError`. A connect error, read timeout or CLI exit 255 after RunTask raises `OperationError`, which `main` (`:444-446`) turns into exit 1 "refused". The R1 runbook defines exit 1 as "refused before any launch". Repro: describe-tasks raises `ops.OperationError("aws failed with exit 255")` and `finish` propagates it. No second RunTask: a rerun resumes. Owner: infra-engineer.
5. CLOSED. 6. CLOSED.
Probes that held: no second RunTask on any resume; status path cannot be signed; the 7-day window is enforced; delete-only stays intact with the fixed name; a forged status file is overwritten; hostile JSON is rejected, not raised.
Deferred (NEW, not blocking):
- `course_cleanup.py:354`: the apply-side check compares ARNs, but a key's physical ID is its UUID. The plan side (`_protected_touch`) covers this.
- `:261`: a stopped task that has aged out of DescribeTasks shows as MISSING forever, so the launcher keeps saying rerun.
- `window_teardown.py:1234`: `write_bytes` follows a symlink planted in staging.
- `workflow.tf:211`: the dependency on the security configuration is gone; add it to `depends_on`.
NEXT GATE: infra-engineer fixes 4 (treat `OperationError` after RunTask as transient), then re-review.

Orchestrator routing (C22 rule 4): finding 4 is a minor the re-review found incomplete, so it is
deferred and does not open a round; operators treat launcher exit 1 after a recorded RunTask as
"rerun to resume". Accepted for commit.
