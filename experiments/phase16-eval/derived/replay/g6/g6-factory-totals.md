# Group 6: agentic factory counts

Data class: **offline replay fixture**

OFFLINE REPLAY FIXTURE: synthetic rows that test the generator; not a measurement of the deployed system.

| Measure | Count |
| --- | --- |
| Reports (OWNER header) | 8 |
| BLOCKED-ON reports | 1 |
| FAILED reports | 1 |
| Denials (BLOCKED-ON reports naming a denial) | 1 |
| Reports mentioning an ownership violation or guard-ownership | 1 |
| Reports naming a hook or guard that stopped an action | 1 |
| Reviewer findings: BLOCKER or CRITICAL | 0 |
| Reviewer findings: MAJOR | 1 |
| Reviewer findings: MINOR | 2 |
| Reviewer findings: NIT | 1 |
| Repair rounds (sum over tasks of the highest -R number) | 3 |
| Manual interventions (MANUAL ACTION REQUIRED not none) | 1 |
| Artifacts needing substantial human rewrite | not derivable from reports |
| BLOCKED-ON owner: deploy-engineer | 1 |

- Counting rules are in the generator's docstring; a count of reports mentioning a word is an upper bound on events.
- Inputs: `/Users/talha/dev/ScholarChain-t1/experiments/phase16-eval/fixtures/replay/agent-runs`
