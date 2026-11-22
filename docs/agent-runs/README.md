# Phase evidence format

<!-- Owner of this file: factory-engineer (constitutional). Everything else under
docs/agent-runs/ is the phase evidence record kept by documentation-engineer, except
each phase folder's human-gate.md (human only) and prompt.md and emergency handoff.md
(orchestrator), and each role's own new files in inbox/. docs/agents.md section 1,
list E. -->

Every phase leaves one folder, `docs/agent-runs/phase-NN/`, with two-digit `NN`.
The folder lets a grader replay the phase and see who did what, under which harness and
model, and what the human decided.

## How reports arrive

Each role agent writes its full report as a new file
`docs/agent-runs/inbox/<UTC timestamp>-<role>-<task id>.md` (format in `AGENTS.md`,
Reports), with any long attachment next to it as `<report name>-<topic>.md`, and ends
with a digest of at most 8 lines whose `REPORT:` line names the report.
Inbox files are create-only: the ownership guard lets each role create only files named
for it, and a deny rule blocks Edit in the inbox.

No hook captures reports.
The orchestrator checks that the file each digest names exists and is not empty, and
resumes that same agent to write it when it is not.
code-reviewer stays read-only with no write tool, so its final message is its report.
It reports its findings to the orchestrator, who decides the routing or escalates to the
human; documentation-engineer saves that report unchanged as `review-NN-report.md` when
the orchestrator asks.

At each milestone (the end of a task group, the end of the phase, before a cut-off)
documentation-engineer moves each inbox file with `mv` (untracked, or committed by a
two-track checkpoint), unchanged, to its name below and leaves the inbox empty; it is
the only agent that moves inbox files.
The orchestrator never writes or re-types a report.

## Files in every phase folder

| File | Written by | Content |
|---|---|---|
| `prompt.md` | orchestrator | the exact work order, verbatim |
| `run-log.md` | documentation-engineer | one row per step (format below) |
| `step-NN-<agent>-report.md` | the agent | each agent's report file, as written |
| `step-NN-<agent>-<topic>.md` | the agent | a long attachment the report names |
| `review-NN-report.md` | documentation-engineer | code-reviewer report, verbatim |
| `test-report.md` | the agent | test-engineer report, when tests ran |
| `repair-NN.md` | documentation-engineer | one per repair round (format below) |
| `versions.md` | documentation-engineer | harness, model and tool versions used |
| `status-history.md` | documentation-engineer | content pruned from `STATUS.md` |
| `phase-report.md` | documentation-engineer | index of every report, with its file |
| `handoff.md` | orchestrator | only when a cut-off left no time for `/handoff` |
| `gate-packet.md` | documentation-engineer | two-track gate: reports, parked, decisions |
| `human-gate.md` | human only | the decision (format below) |
| `commit.txt` | human | the accepted commit hash |

"The agent" means the text is that agent's inbox file, unchanged, filed and renamed by
documentation-engineer.
Deterministic command output that a report cites (validation, test counts, plan
summaries) is pasted verbatim inside the report or stored next to it as
`output-<name>.txt`.

## run-log.md

One table row per step: step number, agent, harness (`claude-code` or `codex`), model
and effort, start and end time, report file and STATUS, taken from the report header
and the report file name (its UTC timestamp).
When the work order ran a role off its default tier, the model cell says so with the
reason, for example `haiku (low, step-down: one-line bump)`.
A harness switch happens only between task groups, after the group's reports are filed
here and `STATUS.md` is updated.

## repair-NN.md

The finding or failing test that started the round, the owner it was routed to, the
repair brief (for test-engineer failures: code-reviewer's fairness verdict, likely
cause, what else could break, which tests must stay green), links to the fix's report
and the rerun evidence.
A loop stops after 3 rounds (5 in two-track mode) and goes to the human; the last
repair file says so, and in two-track mode the item is parked into the gate packet.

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
A batched two-track gate (phases 4 and 5, or 7 and 8) still leaves one in each phase
folder; the later phase folder holds the gate packet.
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
