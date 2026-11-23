# P10-M3 gate review and merge selector correction

## Original reviewer report

```text
HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P10-M3 combined gate review
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: Read-only `git diff --check`, `git log`, `git merge-base`, `shasum`, `unzip`, and link inspection.
TEST RESULTS: Retained C20 log confirms 1,240 passed, six ignored, zero failures or errors, and ten project runs. All ten HTTP loopback tests passed. Assembly SHA-256 matched and the manifest lacks `Main-Class`.
VALIDATION RESULTS: **REQUEST_CHANGES. MAJOR, C3, documentation-engineer.** `docs/agent-runs/phase-10/gate-packet.md:17–21` searches the entire commit message for a substring. A later Phase 12 commit body quoting the gate subject would pass the ancestry guard and be merged. Verified body matching against `584cb1e`, whose subject lacks the search term `phase 10, P10-T3`. Use the exact gate SHA or require one exact subject match with sole parent `36f7372`. Scoped evidence supports 1648–1654 and 1656–1658, with 1655 passing for application errors and native framing held under P10-B1. P09 scoped gates 1568–1573 are documented. Overall approval remains held.
ASSUMPTIONS: none
RISKS: Historical Phase 9 links to held sources and generated receipts are workspace-only. Deployed binding remains P10-B3.
MANUAL ACTION REQUIRED: Decisions in the gate packet after correction.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Correct the merge selector. Continue offline Phase 12.
```

## Reproduction and correction evidence

Before the correction, the following read-only command selected `584cb1e`.

```sh
git log -1 --format='%h %s' --fixed-strings --grep='phase 10, P10-T3' track-2
```

```text
584cb1e feat(services): add evidence graph and explain routes
```

The match appeared in the commit body, while the subject lacked the search phrase.
The corrected packet compares `%s` and the entire `%P` field on first-parent history.
The owner replayed that exact selection logic against the existing commit and its
sole parent, `16d68ba`, and ran three negative checks.

```text
Exact subject and sole parent: 584cb1e1770561259da094990f135314f066e24a
Body-only match rejected
Wrong parent rejected
Pending gate checkpoint returns no match
```

The gate lookup requires the eventual checkpoint's sole parent to resolve to
`36f7372bfb1ce6fa49208d61a21dc5935ee59857`.
The published shell block passed `zsh -n`.
With the final merge command replaced by SHA printing, the current pending gate
exited 1 with no output, and the positive fixture printed exactly the expected SHA.
The historical Phase 10 packet and original P10-M3 inbox report stayed byte-identical.
The human merge is pending. [Corrected packet](gate-packet-corrected.md).
