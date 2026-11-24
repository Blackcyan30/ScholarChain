HARNESS: codex
MODEL: gpt-6.2-sol high
STATUS: BLOCKED-ON
OWNER: infra-engineer
WORK ORDER: P12-RUNTIME-DASHBOARDS-R1
FILES CREATED: scripts/tests/test_runtime_dashboards.py
FILES MODIFIED: infra/terraform/environments/course/data_access.tf, observability.tf,
runtime.tf, runtime_access.tf, runtime_variables.tf
COMMANDS RUN: Provider-free Terraform renderer, scoped Terraform format, Git diff.
TEST RESULTS: `python3 -B -m unittest discover -s scripts/tests -p
test_runtime_dashboards.py` with pinned `SC_TERRAFORM`: ten passed.
The regression tests failed before repair for missing series and permissions,
unverified loader pins, and implicit dashboard removal.
VALIDATION RESULTS: Scoped `terraform fmt -check` and `git diff --check` passed.
No AWS plan or stateful replacement was examined in this repair.
Manual preparation drops the bulk submission grant before Neptune removal.
Automatic retirement leaves the full loader policy byte-identical.
Loader listings permit only configured dedicated CSV prefixes in the graph bucket.
Only approved query publication prefixes allow `_run-manifest.json` reads.
Service, pipeline and elasticity dashboards render 31, 13 and 29 metrics respectively.
ASSUMPTIONS: Retain the verified Neptune pin and graph views in the retirement plan.
RISKS: Neptune duration and errors require the separately owned application emitter.
Full provider validation and an exact AWS plan are pending.
MANUAL ACTION REQUIRED: Separate approval for the real deployment and cost.
BLOCKED-ON OWNER: orchestrator
BLOCKED-ON EVIDENCE: Prior provider validation denial is reproduced verbatim in
`20261124T223116Z-infra-engineer-P12-RUNTIME-DASHBOARDS.md`.
NEXT GATE: Fresh scoped review and the orchestrator's coordinated repository check.
