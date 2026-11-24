# Phase 11 work order: adversarial tests and repository review

Run on `track-1` in the current Codex session after the Step 9 local checkpoint.
Read the standing decisions and current checkpoint in [STATUS.md](../../../STATUS.md).
Use [assignment](../../spec/assignment.md) lines 1660-1746 and 3088-3109.
Use the applicable public contract and rubric sections for individual findings.
Apply C22 review discipline, the C23 build queue and serial routing under C24.
Park blockers with their evidence and continue independent work.
AWS spend and constitutional changes require the human's approval.

## P11-G1 Local evidence

- P11-T1, test-engineer. Map each assignment category and required test inventory
  item to an automated test that exercises the specified behavior.
  Add black-box tests for coverage gaps in owned test directories.
  Read public module contracts and test fixtures. Use checked-in bounded samples.
  Run the queued `scripts/locked-check.sh check` after test changes.
  Report exact passes, ignores, failures, coverage and residual cloud risks.
  Preserve failing tests for independent fairness review.
- P11-R1, code-reviewer. Review the current tree and scoped diffs against the Phase 11
  spec in its listed order, with a concrete reproduction and owner per finding.
  Judge any failing black-box test against its public contract.
  Check that evidence and package claims identify the exact tested paths and profiles.
  Return APPROVE or REQUEST_CHANGES with a severity and a C22 label per finding.

## P11-G2 Repair and gate

- P11-F, assigned artifact owner per finding. Batch first-round findings by owner.
  Reproduce verified failures before fixing. Run focused checks and the queued gate.
- P11-R, fresh code-reviewer. Re-review carried findings and the repair diff under C22.
  Send fair failures back to the owner and rerun relevant black-box tests.
  Commit each reviewed task on `track-1` when its required check passes.
- P11-D, documentation-engineer. Record coverage, findings, owners, reruns, and limits.
  Publish the phase report and gate packet, then prepare one itemized Ohio AWS proposal.
  Use the $25 course cap and account for retained resources and failure termination.
  Keep the live approval scope and offline verification status explicit.
