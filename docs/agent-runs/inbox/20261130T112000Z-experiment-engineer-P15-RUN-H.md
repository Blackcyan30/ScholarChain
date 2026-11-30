HARNESS: claude-code
MODEL: Sonnet 5.5, effort low (work order)

STATUS: BLOCKED-ON
OWNER: experiment-engineer
WORK ORDER: P15-RUN-H, run p15-hadoop-100k-1 from REL
FILES CREATED: none (no run evidence directory was created)
FILES MODIFIED: none in the repo; REL gained an untracked scripts/lib/__pycache__/ (see RISKS)
COMMANDS RUN:
- python3 scripts/lib/course_experiment.py --help (in REL; no -B flag)
- scripts/run-experiment.sh --course --manifest <main>/docs/agent-runs/phase-15/approved/p15-hadoop-100k-1.json --execute --run-gate <main>/docs/agent-runs/phase-14/human-gate.md --plan <t1>/target/infra-engineer/p14/course-hadoop-afba930-c.tfplan --deployment-receipt <t1>/target/deploy-engineer/p14/hadoop-afba930-c.json
- git status, shasum -a 256 (receipt, plan), read-only listings
TEST RESULTS: none
VALIDATION RESULTS:
- shasum receipt = 657733cb1fefeaa93fad4dcaf93ee37150ce2db4c0e0b33e365ba5e222438a3f - PASS (matches manifest)
- shasum plan = 9fa24fa2fe64dca047ac5600954cb352033506e7f2ceeda17fee48034d294267 - PASS (matches manifest)
- run-experiment.sh --execute - FAIL, exit 1, verbatim: "==> experiment failed: dirty working tree"
- REL HEAD afba930; git status shows only "?? scripts/lib/__pycache__/"
- No cluster, no AWS call, no cost, no counters, no output prefix.
ASSUMPTIONS: plan and receipt paths taken from the C' gate sheet and the S2C-PRIME deploy report.
RISKS: The dirty tree is my own doing. My --help call ran python3 without -B inside REL and wrote scripts/lib/__pycache__/. I did not remove it (work order: do not change REL; a refused check is a stop). The launcher did refuse before any evidence directory, so nothing is half done and no retry state exists.
MANUAL ACTION REQUIRED: Human removes the untracked directory, `rm -r /Users/talha/dev/ScholarChain-release/scripts/lib/__pycache__`, confirms `git status` clean, then re-run P15-RUN-H. Use python3 -B or the run-experiment.sh wrapper only.
BLOCKED-ON OWNER: human (REL cleanup; REL is outside my territory)
BLOCKED-ON EVIDENCE: "==> experiment failed: dirty working tree"
NEXT GATE: re-run of P15-RUN-H after REL is clean
