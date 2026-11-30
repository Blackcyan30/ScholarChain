HARNESS: claude-code
MODEL: opus, effort per work order (standard-tier role default)

Addendum to `20261130T042902Z-documentation-engineer-P17-T-DEMO-2.md`.

STATUS: COMPLETE
OWNER: documentation-engineer
WORK ORDER: P17-T-DEMO-2, demo-script part (decisions record parked as P17-B1)
FILES CREATED: none
FILES MODIFIED: docs/demo-script.md
COMMANDS RUN:
- `awk 'length>90{print FNR": "length}' docs/demo-script.md`
TEST RESULTS:
- B16 test command: observed in the original report (exit 0, 6 s warm, Passed 1).
VALIDATION RESULTS:
- line scan: one line over 90 characters (line 541), which is the exact testOnly command,
  kept on one line as ordered.
- `grep -c` for the em dash and the certificate file suffix: 0 and 0.
- Every cited file exists, and these lines were checked with `sed`: ClaimVerificationAgent
  116, ReadDocuments 290, QueryWorkflow 605, phase12_ops 917, NeptuneGraphBrowser 146-150
  and 190-208.
- Updated: B0 warm-up, B11 (templates, S7 `loader.json` status), B16 (explain, forged test,
  `audit-v1` `claimStatuses`, no CloudWatch metric), minute budget (B11 5, B16 5, slack
  7), table rows 11 and 16, G3 closed, G4 narrowed.
  Source: the findings attachment of the original report.
ASSUMPTIONS:
- The S7 evidence file is `target/deploy-engineer/p14/loader.json`, as the P14-T3 runbook
  S7 lines 361 to 385 name it.
RISKS:
- None of the AWS commands in B11 and B16 have been run, including the `loader.json`
  reader and the explain parser; `loader.json` does not exist until S7.
- The decisions subsection is not written (P17-B1).
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: P17-B1 ruling, then record decision 11
