HARNESS: claude-code
MODEL: claude-opus-5-5 (high tier)

**Findings F1-F8**
- F1 CLOSED (code half). The agent-session check runs first in `dispatch`, before any provider exists, in both modes. The hook half belongs to factory-engineer.
- F2 OPEN, CARRIED, MAJOR, owner infra-engineer. The inventory half is closed: `--inventory` writes both drafts, never applies, and a test feeds the drafts into a VERIFIED run. The plan half is not closed. No source-controlled script makes the delete-only `.tfplan`. The runbook names only two variables, but `aws_account_id`, `owner` and `expiration_date` have no default (`foundation_variables.tf`). Every other live setting must also match state, or the plan carries non-delete changes.
  - Repro: follow runbook step 1 as written. The plan has extra changes or fails on the missing variables, and the dispatcher refuses.
  - Impact: it fails closed, so nothing is lost. But spec line 166 ("scripts that reproduce ... cleanup") is unmet, so it is not acceptable as a documented command.
  - Repair: add a `cleanup` operation to `plan.sh`, with a test. `scripts/**` is infra-engineer's territory under docs/agents.md section 2.
- F3 CLOSED. The deletion allowlist is unchanged, and a test shows an ingress-rule deletion is refused.
- F4 CLOSED. Apply sends SIGINT, never SIGKILL, and runs the same terraform command and env as `Target.tf`.
- F5 through F8 CLOSED.

R1-R3 and R5 still pass. The new drift check runs before `_authorize` and takes nothing away from it.

**Probes (all held)**
- An empty marker variable is ignored.
- Hostile addresses: quote, backslash, newline, `]`, and keys over 256 characters.
- A relative receipt path or a symlinked `--out`.
- Overwriting an existing draft, and a bad `--apply-deadline-seconds`.
- Ctrl-C during apply, and slots left empty after a drift refusal.

**Deferred, MINOR, NEW:** `--inventory` does not check the `.tfplan` suffix.

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P11-CLEANUP-R1 re-review
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: unittest discover (below); `bash -n scripts/cleanup.sh`
TEST RESULTS: `SC_TERRAFORM=... SC_RUN_SPARK_REPLAY=0 python3 -B -m unittest discover -s scripts/tests -p 'test_course_cleanup*.py'` - Ran 49 tests, OK; `bash -n scripts/cleanup.sh` - pass
VALIDATION RESULTS: REQUEST_CHANGES (F2)
ASSUMPTIONS: none
RISKS: Not reviewed: real Terraform SIGINT behavior and the Neptune preparation apply path.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: infra-engineer repairs F2, then re-review
