# Phase 12 operational script evidence

P12-G4 approved five independent Bash entry points at `7ffcf02`.
The reviewed package binds the saved plan and image digest to the protected-main
approval and rejects a wrong origin before making a request.
The run receipt separates the AWS terminal status from local result validation.
Standalone smoke uses public health and readiness GETs.
Release-embedded smoke reuses a deterministic query key under its exact plan approval.
[First repair][t4-r1], [final receipt][t4-r2].

The five reviewed Bash entry points are `plan.sh`, `deploy.sh`, `rollback.sh`,
`smoke-test.sh`, and `run-bounded-pipeline.sh` under `scripts/`.
The intended invocation is `bash` with the selected wrapper path and its approved
arguments. Direct execution mode and help remain unverified under P12-B2.
Local Bash syntax checks passed in the initial receipt.
The final `python3 -B -m unittest scripts.tests.test_phase12_ops` passed 22 local mocks.
No live wrapper, Terraform plan, apply, or AWS API call ran in this scope.
[Initial receipt][t4], [final receipt][t4-r2].

The human-only cleanup source review stopped before returning the requested source.
The draft wrapper and isolated Python companion remain untracked and excluded.
The reviewed helper has no cleanup dispatch or destroy-plan mode.
Human review and wiring are required for the parked drafts.
[P12-B2/B3 evidence](foundation-local.md#parked), [final receipt][t4-r2].

## Repair evidence

- The initial scoped rerun followed eight failing cases and added checks for saved-plan
  aging, rollback isolation and missing run output evidence. The repaired suite had
  18 passing mocks. [First repair receipt][t4-r1].
- The final reproduction observed six POSTs across two standalone calls reusing a
  release approval. Standalone became read-only, and embedded release smoke retained
  exact plan approval and a stable query key. [Final receipt][t4-r2].

## Independent reviews

Reviewer reports follow verbatim in review order.

### Initial blocked review

```text
HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: BLOCKED-ON
OWNER: code-reviewer
WORK ORDER: P12-T4
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: Read-only Git status and scoped source and specification reads.
TEST RESULTS: No tests or operational scripts ran.
VALIDATION RESULTS: Review stopped before a verdict. The denied batch requested source line numbers with `nl -ba`.
ASSUMPTIONS: none
RISKS: Cleanup approval, inventory, and saved-plan handling remain unreviewed.
MANUAL ACTION REQUIRED: Human resolution of the read denial.
BLOCKED-ON OWNER: human
BLOCKED-ON EVIDENCE: “Blocked by guard-dangerous hook: running scripts/cleanup.sh (human only). Agents never run this. If it is really needed, a human runs it manually; the approved paths are in docs/agents.md section 6.”
NEXT GATE: Resume review after the denial is resolved. No retry or alternate read was attempted.
```

### Independent five-wrapper review

```text
HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P12-T4 five permitted wrappers
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: Read-only `git status`, `git diff --check`, `rg`, `nl`, `sed`.
TEST RESULTS: No scripts, tests, or AWS calls executed.

VALIDATION RESULTS: **REQUEST_CHANGES.** All findings are MAJOR and owned by infra-engineer.

- `phase12_ops.py:477–498,560–563` submits paid work without verifying one-step human approval or the approved spend limit. The positive fixture supplies neither.
- `phase12_ops.py:22,479` and `test_phase12_ops.py:199–215` accept `bounded_1`, which T3 rejects. Align validation and fixtures with the T3 run ID contract.
- `phase12_ops.py:507–524` writes a `SUCCEEDED` receipt when Step Functions reports success but returns a different run ID. Record workflow status separately from validated results.
- `phase12_ops.py:238–253,378–395` accepts a two-service plan with one matching image digest and one different digest. The mismatch surfaces only after apply. Validate every active service image beforehand.
- `phase12_ops.py:369–398,418–446` accepts another compatible stack’s HTTPS origin, forwards the bearer there, and can mark the deployed stack `READY` using the other stack’s response. Bind smoke to an approved origin.

PASS 1841–1845, 1849–1853, 1856. ECR tag publication is upstream and verified on release. FAIL 1854, 1855, 1871. The saved-plan approval guard is present, but billed pipeline approval fails C13. IAM is outside scope. Source inspection passed 1869. Live plan and human-only wrapper remain parked.

ASSUMPTIONS: T3 run ID contract supplied by orchestrator.
RISKS: Mock results preceded the final rollback edit.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Repair, rerun mocked fixtures, and obtain scoped re-review.
```

### First repair re-review

```text
HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P12-T4 operations re-review
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: Scoped `git status`, `git diff --check`, `rg`, `nl`, and `sed`.
TEST RESULTS: Owner reported 18/18 final mock tests. No reviewer rerun.
VALIDATION RESULTS: **REQUEST_CHANGES.**

- **CLOSED:** Protected-main pipeline approval binds run, commit, environment, account, profile, machine and cost. Run-ID and manifest validation reject malformed input and false success receipts. Release checks every planned ECS image. Smoke rejects unapproved origins before any request. Stop-time checks cover aged release and rollback plans while allowing zero-task foundation plans.
- **MAJOR, infra-engineer:** [phase12_ops.py](/Users/talha/dev/ScholarChain-t2/scripts/lib/phase12_ops.py:535) lets standalone smoke reuse an old deployment gate. Invoke it twice with the same approved origin and question. Each call generates a fresh key and submits a new writing query at [line 583](/Users/talha/dev/ScholarChain-t2/scripts/lib/phase12_ops.py:583). Require a separate bounded approval for standalone query checks or keep unapproved standalone checks read-only. FAIL C13, 1855 and 1871. Scoped PASS 1849–1854 and 1856.
ASSUMPTIONS: none
RISKS: Review covered five allowed wrappers and the corresponding helper and mocks. Excluding the denied wrapper still leaves its unreviewed operation and direct dispatch in the shared helper. IAM, live plan output and actual approval remain outside this verdict.
MANUAL ACTION REQUIRED: Human-only review remains parked.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Repair standalone approval and separate the commit boundary before re-review.
```

### Final re-review

```text
HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P12-T4 final operations re-review
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: Scoped Git and source inspection. `git diff --check` passed.
TEST RESULTS: Owner reported 22/22 offline fixture tests passed. No reviewer rerun.
VALIDATION RESULTS: **APPROVE.** The standalone replay finding is closed. Reusing a release gate reaches only unauthenticated liveness and readiness GETs. Embedded smoke checks the approved HTTPS origin and exact plan digest before requests, and reuses a release-derived query key. Wrong origins and digests fail before curl. The shared helper rejects the unsupported destructive action. Scoped PASS for the five wrappers, C13, gate 1869 source review, and gate 1871.
ASSUMPTIONS: none
RISKS: Live checks, executable mode, and human-only cleanup remain parked.
MANUAL ACTION REQUIRED: none for the approved scope
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Checkpoint the five wrappers, shared helper, fixture suite, and owner receipts.
```

[t4]: ../inbox/20261123T172248Z-infra-engineer-P12-T4.md
[t4-r1]: ../inbox/20261123T173442Z-infra-engineer-P12-T4-repair.md
[t4-r2]: ../inbox/20261123T174144Z-infra-engineer-P12-T4-smoke-repair.md
