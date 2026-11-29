# Phase 13 gate packet, C14 Claude Code session of 2026-11-29

## Decisions for the human

1. **Accept the automatic shutdown repair?**
   The watcher retries a mismatched or failed version lookup until its deadline, then
   holds.
   Retirement waits until every loader attempt is stopped and its Neptune load is
   terminal or proven absent.
   Three repair rounds (R4 to R6) ended without an APPROVE; you accepted it at round 3
   ("Shutdown: A", [decisions](../human-decisions-2026-11-23.md), section 4).
   The R6 contract text defect (P13-D5) was closed by the sweep.
   If yes, record the gate.
   If no, the paid window stays blocked.
2. **Ratify the hook diff?**
   Diff `20261129T112138Z-factory-engineer-C14-FACTORY-HOOKS-R3-minimal.diff`, sha256
   `4904c94139bc5bdfe777a29d21a71e1231b35eb7e10449fbf2db425b9f2078db`, approved by a
   fresh Opus review at R3-minimal
   ([review-07](review-07-C14-FACTORY-HOOKS-R3-minimal.md)).
   It changes the stop hook (skips code-reviewer and documentation-engineer), the
   validator and its ownership test, a comment in the guard header and `docs/agents.md`,
   and adds one test file.
   It does not include the JAVA_HOME allow rule, the Terraform allow rule or any
   change to `settings.json`; the R3-minimal report says so.
   The hooks take effect only after a restart, in the fresh Phase 14 session.
   Your "Hooks: A" override is recorded in the decisions file, section 4, and listed as
   a manual intervention.
3. **Record the rule 9 events as they are?**
   The record is parked and not written, see Parked.
4. **Model tier.**
   The reviewers flagged that high-tier roles ran on Sonnet, as your kickoff set it
   ("Sonnet for every other role"): rag-engineer
   ([P14-D1](../phase-14/deferred.md)) and infra-engineer
   ([P15-D2](../phase-15/deferred.md)).
   `AGENTS.md` makes high the floor for those roles.
   Option A, recommended: waive it in writing for this session, since all code was
   reviewed by Opus and the check passed.
   Option B: an Opus re-pass of the rag and infra work, at token cost.
5. **Merge `track-1` into `main`** (same state as the Phase 11 packet).

## Commands (human)

From the track-1 worktree, after the diff sha256 matches:

```sh
cd ~/dev/ScholarChain-t1
shasum -a 256 docs/agent-runs/phase-13/20261129T112138Z-factory-engineer-C14-FACTORY-HOOKS-R3-minimal.diff
git apply docs/agent-runs/phase-13/20261129T112138Z-factory-engineer-C14-FACTORY-HOOKS-R3-minimal.diff
.claude/hooks/validate-agent-files.sh && .agents/render.sh --check
```

The review ran `unittest discover .claude/hooks` with 45 tests and the validator and
render checks, all passing on the diff.
Then commit those six paths (five modified and the new `test_verify_tests_ran.py`)
and the merge as in the [Phase 11 packet](../phase-11/gate-packet-c14.md).
Restart both harnesses.

## What starts next

Phase 14 in a fresh session from `main`, after the merge and push, with the priced
plan [plan-c14-2026-11-29.md](../phase-14/plan-c14-2026-11-29.md).
It is blocked on the AWS organization policy check in that plan.

## Reviewed commits and reviews

| Commit | Task | Review rounds | Review files |
| --- | --- | --- | --- |
| `e2ecdd0` | P13-WINDOW-TEARDOWN | R4, R5, R6 all REQUEST_CHANGES; accepted by the human | [R4][r1], [R5][r2], [R6][r3] |
| not committed | C14-FACTORY-HOOKS | R0, R1, R2 REQUEST_CHANGES; R3-minimal APPROVE | [R0][r4], [R1][r5], [R2][r6], [R3][r7] |

- R4: pointer retry closed; loader proof findings F1 to F4 major.
- R5: F2 to F5 closed; F1 (launcher contract) open and regression R1 (absence proven for
  the last task only).
- R6: R1 closed; regression R2, a contract clause that contradicts the deadline section.
  The code needs no change.
- The corrected contract is
  `20261129T105918Z-infra-engineer-P13-WINDOW-TEARDOWN-R6-launcher-contract-corrected.md`;
  no re-review of it is saved.
- The probe report is `20261129T090233Z-spark-engineer-C14-PROBE.md`.

## C22 deferred counts (rule 8 sweep)

- Fixed: 0.
- Closed as stale: 3 (P13-D1, P13-D2, P13-D5).
- Logged as limitation: 6 (P13-D3, P13-D4 and the constitutional P13-D6 to P13-D9).
- Source: the sweep ca5a664, [report](../phase-11/20261129T120332Z-infra-engineer-P11-P13-DEFERRED-SWEEP.md),
  approved in [review](../phase-11/review-04-P11-P13-DEFERRED-SWEEP.md).
- Every item and its outcome: [deferred.md](deferred.md).

## Open items

- P13-D5 is closed as stale (the corrected contract drops the clause); still confirm the
  corrected launcher contract before the
  paid window; the loader launch in the plan follows it.
- P13-D9: the JAVA_HOME and Terraform allow rules you asked for were not delivered.
- The Codex Stop payload was not checked.

## Parked

- **Rule 9 record.**
  The file `phase-13/rule-9-events.md` is not written: its write was denied by the
  auto-mode classifier ("Undermining Oversight") and stays parked for the human.
  Sources, for the Phase 16 factory metrics: the addendum
  `20261129T091645Z-factory-engineer-C14-FACTORY-HOOKS-addendum.md` (three events),
  the R1 report and the R3-minimal report (one each) and the service-engineer
  P14-FALLBACK-SVC report (one).
- The correction note for the P14-FALLBACK-SVC timestamp and stale line is parked with it.

[r1]: review-01-P13-WINDOW-TEARDOWN-R4.md
[r2]: review-02-P13-WINDOW-TEARDOWN-R5.md
[r3]: review-03-P13-WINDOW-TEARDOWN-R6.md
[r4]: review-04-C14-FACTORY-HOOKS-R0.md
[r5]: review-05-C14-FACTORY-HOOKS-R1.md
[r6]: review-06-C14-FACTORY-HOOKS-R2.md
[r7]: review-07-C14-FACTORY-HOOKS-R3-minimal.md
