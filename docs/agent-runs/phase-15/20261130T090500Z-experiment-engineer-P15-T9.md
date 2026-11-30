HARNESS: claude-code
MODEL: Sonnet 5.5, effort low (work order)

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-T9, integrated Hadoop run manifest, no run, no AWS call
FILES CREATED: experiments/phase15-course/approved-draft/p15-hadoop-100k-1.json
FILES MODIFIED: none
COMMANDS RUN: python3 -B scripts/lib/course_experiment.py --manifest <file> --validate-only; shasum -a 256 <file>; python3 -B experiments/phase15-course/validate_drafts.py; read-only greps and shasum of the C' receipt
TEST RESULTS: none (no code changed)
VALIDATION RESULTS:
- course_experiment.py --validate-only - PASS: "experiment manifest shape verified, human approval unchecked, SHA-256 6a423c69cc498ba7795e809d6f0a0dfe38da3379ca0b8cc0ef95345bdc34b2c7"
- shasum -a 256 manifest: 6a423c69cc498ba7795e809d6f0a0dfe38da3379ca0b8cc0ef95345bdc34b2c7
- validate_drafts.py - PASS (7 DRAFT manifests unchanged; it does not read approved-draft/)
- C' receipt shasum 657733cb... matches; status WORKFLOW_VERIFIED; versionArn :5; planSha256 and sourceSha256 5696daa8...e1b34b match the receipt binding.
ASSUMPTIONS: The loader needs a different schema from integrated.json (schemaVersion, state APPROVED, mode hadoop-j09, no cost fields). Values not in the work order:
- experimentId integrated; profile scholarchain-project (named in earlier P14 reports);
- instanceType m6g.xlarge (tfvars: the integrated profile);
- workflowSeconds 7200 (receipt binding executionSeconds), pollSeconds 7680 (+480 readback, the loader maximum for that window).
RISKS: --validate-only checks shape only. Gate, main-commit and workflow checks run at execute. The definition TimeoutSeconds must be <= 7200; the receipt shows only its hash.
MANUAL ACTION REQUIRED: Copy the file to main as docs/agent-runs/phase-15/approved/p15-hadoop-100k-1.json byte for byte, commit it, then add the gate lines.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Phase 15 human-gate.md (docs/agent-runs/phase-15/human-gate.md), lines:
APPROVED-EXPERIMENT-MANIFEST-SHA256: 6a423c69cc498ba7795e809d6f0a0dfe38da3379ca0b8cc0ef95345bdc34b2c7
Per the C' sheet section 4 (the gate the loader reads for EMR stages; not read by me from course_experiment.py), also:
APPROVED-STATE-MACHINE-VERSION-ARN: arn:aws:states:us-east-2:762197749394:stateMachine:scholarchain-course-bounded-pipeline:5
APPROVED-DEPLOYMENT-RECEIPT-SHA256: 657733cb1fefeaa93fad4dcaf93ee37150ce2db4c0e0b33e365ba5e222438a3f
APPROVED-RUN-LIMIT-USD: 1.05 (and COST-ESTIMATE-USD, BUDGET-REMAINING-USD per the run check; values 1.05 and 24.60 per the sheet, to confirm at gate time).
