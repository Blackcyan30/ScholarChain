# Phase evidence format

<!-- Owner of this file: factory-engineer (constitutional). Everything else under
docs/agent-runs/ is the phase evidence record kept by documentation-engineer, except
each phase folder's human-gate.md (human only) and prompt.md and emergency handoff.md
(orchestrator). docs/agents.md section 1, list E. -->

Every phase leaves one folder, `docs/agent-runs/phase-NN/`, with two-digit `NN`.
The folder lets a grader replay the phase and see who did what, under which harness and
model, and what the human decided.

## How reports arrive

`.claude/hooks/capture-report.sh` runs when a role subagent stops, under both harnesses.
It saves the agent's final message verbatim to
`docs/agent-runs/inbox/<UTC time>-<agent>-<agent id>.md`, with one comment line naming
the agent, agent ID, harness and capture time.
No agent edits a captured report; a deny rule blocks Write and Edit in the inbox.
At each milestone (the end of a task group, the end of the phase, before a cut-off)
documentation-engineer moves each inbox file with `mv` (the files are untracked) to its
name below and leaves the inbox empty.
The orchestrator never writes or re-types a report; when a report is missing from the
inbox, it pastes that one report into the documentation-engineer work order and says so.

## Files in every phase folder

| File | Written by | Content |
|---|---|---|
| `prompt.md` | orchestrator | the exact work order, verbatim |
| `run-log.md` | documentation-engineer | one row per step (format below) |
| `step-NN-<agent>-report.md` | capture hook | each agent's final report, verbatim |
| `review-NN-report.md` | capture hook | code-reviewer report, one per round |
| `test-report.md` | capture hook | test-engineer report, when tests ran |
| `repair-NN.md` | documentation-engineer | one per repair round (format below) |
| `versions.md` | documentation-engineer | harness, model and tool versions used |
| `status-history.md` | documentation-engineer | content pruned from `STATUS.md` |
| `phase-report.md` | documentation-engineer | index of every report, with its file |
| `handoff.md` | orchestrator | only when a cut-off left no time for `/handoff` |
| `human-gate.md` | human only | the decision (format below) |
| `commit.txt` | human | the accepted commit hash |

"Capture hook" means the text is the hook's verbatim capture, filed and renamed by
documentation-engineer.
Deterministic command output that a report cites (validation, test counts, plan
summaries) is pasted verbatim inside the report or stored next to it as
`output-<name>.txt`.

## run-log.md

One table row per step: step number, agent, harness (`claude-code` or `codex`), model
and effort, start and end time, report file and STATUS, taken from the report header
and the capture line.
When the work order ran a role off its default tier, the model cell says so with the
reason, for example `haiku (low, step-down: one-line bump)`.
A harness switch happens only between task groups, after the group's reports are filed
here and `STATUS.md` is updated.

## repair-NN.md

The finding or failing test that started the round, the owner it was routed to, the
repair brief (for test-engineer failures: code-reviewer's fairness verdict, likely
cause, what else could break, which tests must stay green), links to the fix's report
and the rerun evidence.
A loop stops after 3 rounds and goes to the human; the third repair file says so.

## versions.md

Claude Code and Codex versions, the models and efforts from `.agents/models.json`, JVM,
sbt, Scala, Terraform, AWS CLI and every other tool from the `toolchain/` ledger that
the phase used.

## phase-report.md

The phase outcome in a few lines, then every report of the phase in step order, each
with its agent, STATUS and file link.
Reports are linked, never re-typed; the orchestrator gives the human this path and a
short summary.

## human-gate.md

Written only by the human; a deny rule blocks every agent tool from writing it.
It states:
- what was reviewed;
- what was accepted or rejected;
- any manual change, disclosed;
- any remaining risk;
- the accepted commit hash.

When the phase applies, deploys or runs anything that adds cost, it also states these
lines, which the scripts and agents read exactly:

```text
APPROVED-COMMIT: <40-hex commit SHA>
APPROVED-ENVIRONMENT: <environment name>
APPROVED-PLAN-SHA256: <64-hex SHA-256 of the saved Terraform plan file>
COST-ESTIMATE-USD: <estimate for this action>
BUDGET-REMAINING-USD: <the $25 course budget left before this action>
```

`scripts/deploy.sh` applies a saved plan only when its SHA-256 equals
`APPROVED-PLAN-SHA256` in that phase's `human-gate.md`.

## What is never stored

Hidden model reasoning is never stored, requested or reconstructed.
The record holds the work order, each agent's final report, deterministic command
output, review findings and the human's decision.
No secret value, token or credential appears in any file here; name the environment
variable instead.
