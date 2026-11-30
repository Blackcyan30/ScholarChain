HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5)

STATUS: COMPLETE
OWNER: service-engineer
WORK ORDER: P15-T81, find why the offline packaged smoke fails at 950e631
FILES CREATED: none
FILES MODIFIED: tests/module-unit/services/packaged_smoke.py (uncommitted, t1)
COMMANDS RUN:
- python3 -B tests/module-unit/services/packaged_smoke.py --java <pinned JDK> --jar <950e631 services jar from imageZ2>, run from imageZ2 (before) and t1 (after)
TEST RESULTS: the harness run from t1 against the 950e631 jar reaches its last line ("foreign snapshot ... exited before listening") with no traceback.
VALIDATION RESULTS:
- Not the cursor key: the query, evidence and graph reads all pass.
- Cause 1 (harness stale): the graph role now also emits its own ApiErrors EMF metric (namespace ScholarChain) for the 503, and verify_neptune_metrics counted every _aws line. Fix: count only ScholarChain/Neptune lines and check the others are ApiErrors-shaped.
- Cause 2 (harness stale): since the embed retry and pacing change (ff95744, df85fa5) the injected Titan 500 is retried inside the call, so the first delivery completes and is deleted once as "work". The harness still injected a "work-retry" redelivery and expected its delete. Fix: no redelivery, delete expects "work", assert the failure was injected.
ASSUMPTIONS: the product behavior (in-call retry, ApiErrors metric) is intended; only the harness was out of date.
RISKS: the wrapper scripts/lib/release_smoke.py still discards harness stderr; scripts/** is infra-engineer's, so I did not change it. The unused `retried` field remains in the harness.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: rerun bash scripts/smoke-test.sh --offline; infra-engineer to surface harness stderr in the wrapper
