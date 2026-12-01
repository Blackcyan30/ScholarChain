HARNESS: claude-code
MODEL: claude-opus-5-5 (Claude Code `opus`, effort per work order)

STATUS: FAILED
OWNER: deploy-engineer
WORK ORDER: P15-D-SMOKE-OFF, an offline packaged query smoke at 950e631 in imageZ2.
FILES CREATED: in `target/deploy-engineer/p14/`: `offline-smoke-20261130.log` and
`-r2.log` (stderr markers), plus `offline-smoke-20261130.json` and `-r2.json`, which are
empty because the script printed no receipt. Nothing was written under
imageZ2 `scripts/target/smoke/`.
FILES MODIFIED: none
COMMANDS RUN: `smoke-test.sh --help` and `--offline --help`; a read of
`scripts/lib/release_smoke.py`, which makes no AWS calls; `smoke-test.sh --offline` twice;
read-only reads of earlier receipts and of the harness question.
TEST RESULTS:
- `bash scripts/smoke-test.sh --offline` (run 1): fail,
  `==> release: smoke failed: packaged smoke exited 1`.
- Same command (run 2, 19:33:45 to 19:33:51Z): fail, the same line. The failure is
  deterministic and takes about 6 s.
VALIDATION RESULTS:
- It passed the package and pinned-JDK checks and failed inside the harness
  `tests/module-unit/services/packaged_smoke.py`. The wrapper discards the harness's stderr,
  so the cause is not visible.
- The harness question is "Who has the most distinct coauthors?". At 950e631 there is no
  answer, no evidence ID and no claim verification.
- Fallback: four earlier passing receipts in REL `scripts/target/smoke/<commit>/offline-smoke.json`
  (aa55c88, 93d65e3, bc1dec4, d0fb346; Nov 24). All are `succeeded`,
  `offline-local-stand-ins`, evidence `evidence:062a161a574f8576fedd8979974e6129`, which the
  harness proves as a "verified claim, matching evidence, idempotent replay".
- imageZ2 at 950e631, status empty before and after. No AWS, secrets or CA bundle were used.
ASSUMPTIONS: none
RISKS: none
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: incident-responder (diagnosis), then service-engineer.
BLOCKED-ON EVIDENCE: `==> release: smoke failed: packaged smoke exited 1`
NEXT GATE: diagnosis of the harness failure; the Nov 24 receipts serve as the safety net.
