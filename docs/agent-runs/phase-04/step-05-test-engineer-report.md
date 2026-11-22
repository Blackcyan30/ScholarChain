HARNESS: claude-code
MODEL: claude-opus-5-5 (high tier)

STATUS: COMPLETE
OWNER: test-engineer
WORK ORDER: P04-T4 (docs/agent-runs/phase-04/prompt.md, group 4B)
FILES CREATED:
- tests/contracts/scholarchain/contracts/NormalizerAgreementContractSuite.scala
- tests/contracts/python/normalizer_oracle.py
FILES MODIFIED: none
COMMANDS RUN:
- sbt "contractTests/testOnly scholarchain.contracts.NormalizerAgreementContractSuite"
- python3 -I -B tests/contracts/python/normalizer_oracle.py (direct probe)
- source toolchain/env.sh && sbt check
TEST RESULTS:
- NormalizerAgreementContractSuite - Passed: Total 312, Failed 0
- sbt check - contractTests Passed: Total 626, Failed 0; markTestRun 10 project runs passed
- Fault injection (oracle temporarily broken, then restored byte-identical): agreement tests went red
VALIDATION RESULTS:
- Mechanism: one live `python3 -I -B` call per run, not a committed fixture. Edits to
  linkage_keys.py get compared right away, with no fixture to regenerate. Fixed inputs,
  stdlib only, no network. A missing python3 fails with a named message.
- Agreement covered for DOI (75 inputs), ORCID (33), OpenAlex W, A and any-letter (69),
  DBLP key (27), names and titles (82 inputs across text, title, name and label).
  Inputs include NFC vs NFD, dotted and dotless i, sharp s, full-width forms, non-Latin
  scripts, NBSP, NEL, U+001F, BOM and percent-encoding. 30 anchors are hand-derived.
- No disagreement found.
ASSUMPTIONS:
- linkage_keys.py has no name or title normalizer, so names and titles are checked
  against a Python reference of the documented rule in MODULE.md.
- MODULE.md gives one rule for text, title, name and label.
RISKS:
- Names and titles are not checked against a dataset-side implementation.
- The python3-absent path was not run. Unicode is 15.1 in Python 3.13 vs 13 in Java 17.
  A guard test catches version skew for the code points used.
- The rm of my scratch dir /tmp/p04t4probe was denied, verbatim: "Blocked by
  guard-dangerous hook: the command matches forbidden pattern 'rm -rf /'". Left in place.
MANUAL ACTION REQUIRED: human may delete /tmp/p04t4probe (3 scratch files, no secrets)
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: P04-T5
