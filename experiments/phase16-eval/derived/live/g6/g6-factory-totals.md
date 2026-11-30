# Group 6: agentic factory counts

Data class: **LIVE**

Live measurement from frozen raw inputs.

| Measure | Count |
| --- | --- |
| Reports (OWNER header) | 976 |
| BLOCKED-ON reports | 192 |
| FAILED reports | 14 |
| Denials (BLOCKED-ON reports naming a denial) | 62 |
| Reports mentioning an ownership violation or guard-ownership | 50 |
| Reports naming a hook or guard that stopped an action | 99 |
| Reviewer findings: BLOCKER or CRITICAL | 0 |
| Reviewer findings: MAJOR | 23 |
| Reviewer findings: MINOR | 22 |
| Reviewer findings: NIT | 0 |
| Repair rounds (sum over tasks of the highest -R number) | 82 |
| Manual interventions (MANUAL ACTION REQUIRED not none) | 423 |
| Artifacts needing substantial human rewrite | not derivable from reports |
| BLOCKED-ON owner: build-engineer | 1 |
| BLOCKED-ON owner: build-engineer (wire the library), then dependency-updater (pin it in `project/versions.scala`) | 1 |
| BLOCKED-ON owner: code-reviewer | 4 |
| BLOCKED-ON owner: deploy-engineer (the release ready receipt hash), or the coordinator to supply it | 1 |
| BLOCKED-ON owner: domain-engineer | 7 |
| BLOCKED-ON owner: entity-resolution-engineer | 1 |
| BLOCKED-ON owner: factory-engineer | 3 |
| BLOCKED-ON owner: factory-engineer (guard-dangerous hook) or the human | 1 |
| BLOCKED-ON owner: factory-engineer (guard-dangerous hook), or the human | 1 |
| BLOCKED-ON owner: factory-engineer (guard-ownership hook) | 1 |
| BLOCKED-ON owner: factory-engineer (guard-ownership hook), or the human runs section 6 | 1 |
| BLOCKED-ON owner: factory-engineer (the hook) | 1 |
| BLOCKED-ON owner: hadoop-engineer | 14 |
| BLOCKED-ON owner: hadoop-engineer (orcid normalizer work order) | 1 |
| BLOCKED-ON owner: hadoop-engineer, pending code-reviewer fairness verdict | 1 |
| BLOCKED-ON owner: human | 24 |
| BLOCKED-ON owner: human (aws login) | 2 |
| BLOCKED-ON owner: human (decision), then infra-engineer (sheet amendment or terraform) | 1 |
| BLOCKED-ON owner: human (docker desktop is not running) | 2 |
| BLOCKED-ON owner: human (guard-dangerous hook, factory-engineer for any rule change) | 1 |
| BLOCKED-ON owner: human (guard-dangerous hook; factory-engineer for any rule change) | 1 |
| BLOCKED-ON owner: human (guard-dangerous) | 1 |
| BLOCKED-ON owner: human (harness tool policy on waiting) | 1 |
| BLOCKED-ON owner: human (hook guard-dangerous; factory-engineer if the pattern needs a change) | 1 |
| BLOCKED-ON owner: human (hook policy) or factory-engineer (guard-ownership.sh) | 1 |
| BLOCKED-ON owner: human (organization scp) | 1 |
| BLOCKED-ON owner: human (path decision) | 1 |
| BLOCKED-ON owner: human (permission for bash mv in docs/agent-runs/inbox) | 2 |
| BLOCKED-ON owner: human (permission rule) | 1 |
| BLOCKED-ON owner: human (plan.sh refuses replacements) | 1 |
| BLOCKED-ON owner: human (ratify as is, or route a follow-up to add the two blank lines) | 1 |
| BLOCKED-ON owner: human (rel cleanup; rel is outside my territory) | 1 |
| BLOCKED-ON owner: human (router model and effort for the routing suite) | 1 |
| BLOCKED-ON owner: human (secret); service-engineer (query reason logging) | 1 |
| BLOCKED-ON owner: human (shell permission gate) | 1 |
| BLOCKED-ON owner: human (spec decision), via the orchestrator | 1 |
| BLOCKED-ON owner: human (the permission rule) | 1 |
| BLOCKED-ON owner: human and track 1 orchestrator | 1 |
| BLOCKED-ON owner: human, or orchestrator routing | 1 |
| BLOCKED-ON owner: infra-engineer | 1 |
| BLOCKED-ON owner: infra-engineer (emr.tf:115 fix and test), routed by orchestrator; then | 1 |
| BLOCKED-ON owner: infra-engineer (owner of scripts/lib/course_window.py; to confirm | 1 |
| BLOCKED-ON owner: infra-engineer (source fix to `workflow.tf` and a tftest, then review); | 1 |
| BLOCKED-ON owner: infra-engineer (terraform fix work order, then code-reviewer) | 1 |
| BLOCKED-ON owner: infra-engineer, runtime data access work order | 1 |
| BLOCKED-ON owner: orchestrator | 60 |
| BLOCKED-ON owner: orchestrator (bash -n check of the sheet blocks; hook false positive on | 1 |
| BLOCKED-ON owner: orchestrator (decide whether an addendum may correct bullet 3) | 1 |
| BLOCKED-ON owner: orchestrator (decide whether the doc touch-up above is wanted) | 1 |
| BLOCKED-ON owner: orchestrator (route the draft edit) | 1 |
| BLOCKED-ON owner: orchestrator (run the checks after committing these hunks alone) | 1 |
| BLOCKED-ON owner: orchestrator (target/ scratch owner) or human | 1 |
| BLOCKED-ON owner: orchestrator (whether an addendum is wanted) | 1 |
| BLOCKED-ON owner: orchestrator (work order input), with infra-engineer for the bundle path | 1 |
| BLOCKED-ON owner: orchestrator, after service integration and independent review | 1 |
| BLOCKED-ON owner: rag-engineer | 1 |
| BLOCKED-ON owner: service-engineer | 6 |
| BLOCKED-ON owner: service-engineer (reason logging and the s3 timeout for the startup load); human (loader status, ledger row) | 1 |
| BLOCKED-ON owner: service-engineer for the shared check failure | 1 |
| BLOCKED-ON owner: service-engineer, fresh c2 context | 1 |
| BLOCKED-ON owner: storage-engineer | 4 |
| BLOCKED-ON owner: test-engineer | 2 |
| BLOCKED-ON owner: test-engineer and orchestrator | 1 |
| BLOCKED-ON owner: toolchain-engineer (or the human, if a root install is needed) | 1 |
| BLOCKED-ON owner: track 1 orchestrator | 6 |
| BLOCKED-ON owner: track 2 orchestrator | 2 |
| BLOCKED-ON owner: track orchestrator | 1 |
| BLOCKED-ON owner: track-1 orchestrator | 1 |

- Counting rules are in the generator's docstring; a count of reports mentioning a word is an upper bound on events.
- Inputs: `/Users/talha/dev/ScholarChain-t1/docs/agent-runs`
