HARNESS: claude-code
MODEL: claude-opus-5-5 (Opus 5.5), effort per the work order

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-T0-CUTS
FILES CREATED: docs/agent-runs/inbox/20261130T022224Z-experiment-engineer-P15-T0-CUTS-list.md
FILES MODIFIED: none
COMMANDS RUN: read-only cat, sed, grep, awk, python3 json reads over the repo; date -u
TEST RESULTS: none (no code)
VALIDATION RESULTS:
- awk length check on the list - pass, 0 lines over 90 characters; em dash count 0
- No experiment ran, so no manifest, raw data, scaling events, latencies or costs exist.
- Plan totals (Phase 15 only, E = estimate): A $7.00 E / $13.00 worst, 8.2 h, 11
  sittings; B $5.20 / $9.25, 7.5 h, 7; C $6.40 / $12.08, 7.9 h, 9.
ASSUMPTIONS:
- Expected dollars, hours and sitting counts are estimates; each basis is in the list.
- The release at 0f32377 carries the B4 ECS scaling policies.
- The 10,000 chunks are enqueued as more than 200 messages; unverified.
- I fixed six source line numbers in the list with sed right after creating it, before
  this report; no content changed.
RISKS:
- No approved runner exists for C to F or ingestion (`course_experiment.py:89-90`), no
  load generator, no corpus fetch job; owners infra-, storage-, dataset- and
  experiment-engineer.
- C as drafted (20 messages, target 100) cannot scale out.
MANUAL ACTION REQUIRED: choose a plan; Spot service-linked role before any burst;
check the CloudWatch dashboard count read-only before signing.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Phase 15 gate; route the readiness gaps tonight.
