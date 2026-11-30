HARNESS: claude-code
MODEL: claude-opus-5-5 (standard-tier role, run as the work order spawned it)

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-T2
FILES CREATED: load-tests/phase15-query-load/{loadgen.py, derive.py, d-query-cohort.json, README.md, tests/fake_query_server.py, tests/test_loadgen.py, tests/test_derive.py}
FILES MODIFIED: experiments/phase15-course/{integrated, a-baseline, b-burst, c-embedding-backlog, d-query-load, e-retrieval-modes, f-recovery}.json, validate_drafts.py, test_validate_drafts.py, README.md
COMMANDS RUN: the three checks below; a loopback rehearsal of the real D and E manifests (scratchpad only)
TEST RESULTS:
- `python3 -B -m unittest discover -s load-tests/phase15-query-load/tests` - Ran 25 tests, OK
- `python3 -B -m unittest discover -s experiments/phase15-course` - Ran 23 tests, OK
VALIDATION RESULTS:
- `python3 -B experiments/phase15-course/validate_drafts.py` - "Validated 7 DRAFT manifests ..."; Plan A $5.20 expected, $8.79 limit, plus the $0.55 / $1.36 shared window
- Rehearsal against a fake server: D sent 300 POSTs with overlap 1/10/50/100, every level complete; E sent 90 POSTs and 270 evidence reads; two derive runs were identical; the token was not in any raw or derived file
- No live run, so there are no scale events, latencies or cost
ASSUMPTIONS: C uses 25 chunks per message, 400 messages (storage-engineer must confirm). The secret value is the plain token. A is $0 only if every baseline control holds; otherwise its $1.50 fallback needs its own sign-off.
RISKS: `run-experiment.sh` does not dispatch D or E yet; the interface I expect is in load-tests/phase15-query-load/README.md (last section). Clock skew is checked only to 1 s, the resolution of the `Date` header. Latency includes TLS setup. Recall and MRR are left to Phase 16. I made no sbt change. No AWS calls, nothing left running.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code-reviewer on this diff; infra-engineer adds the D and E runner dispatch
