# P15-T1-R1: Phase 15 run-sheet lines for D and E (infra-engineer)

Before each line:
- The phase-15 `human-gate.md` on main signs that manifest:
  `APPROVED-EXPERIMENT-MANIFEST-SHA256`, `APPROVED-EXPERIMENT-COST-LIMIT-USD` and
  `BUDGET-REMAINING-USD`.
- `SCHOLARCHAIN_SMOKE_BEARER_TOKEN` is exported in that shell from the approved smoke token
  secret, as for the Phase 14 smoke.
- The CA bundle reaches the generator only through `CURL_CA_BUNDLE`.
  The runner checks that the path is readable, then passes it on without opening it.

D:

```sh
CURL_CA_BUNDLE=<CA bundle path the operator gives> scripts/run-experiment.sh --course \
  --manifest docs/agent-runs/phase-15/approved/<D run ID>.json --execute \
  --deployment-receipt <Phase 15 window release receipt>
```

E (after D has ended):

```sh
CURL_CA_BUNDLE=<CA bundle path the operator gives> scripts/run-experiment.sh --course \
  --manifest docs/agent-runs/phase-15/approved/<E run ID>.json --execute \
  --deployment-receipt <Phase 15 window release receipt>
```

Each line refuses before any evidence folder or request when one of these fails:
- the path is unset or unreadable;
- the token is missing;
- query and graph do not each run a task;
- the run would end less than 50 minutes before `runtimeStopAt` (the 45-minute recording
  window plus 5 minutes).

Teardown after the recording: commit one line `RECORDING-DONE-UTC: <UTC time of "recording done">`
to the phase-15 `human-gate.md` on main.
Until then the window retirement refuses to start.
