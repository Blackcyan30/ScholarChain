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
| `gate-packet.md` | documentation-engineer | internal two-track gate record, below |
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

## gate-packet.md

The packet remains the internal two-track evidence record.
Start with numbered decisions, one per line, then the exact human commands and what
the orchestrator starts next.
Put the reviewed scope, verified report links, open and parked items, and supporting
details below that list.
The orchestrator delivers the C21 brief in chat alongside the gate.
The human can act from the chat without opening the packet.

### C21 human brief

Use [the recorded human decision](human-decisions-2026-11-23.md#c21-human-decision)
at every gate, when nothing unparked remains, before a cut-off, and whenever the
human asks for progress or what to do.
Keep the chat complete, with short plain sentences and supporting citations.

Sweep the live files first:

- Cover the current phase or phases of the active track by default.
  Cover every phase and both tracks for a whole-project request.
  Otherwise read the other track only where its open items block or change your work.
- Read the active phases' parked items, reports, `deferred.md` and gate packets.
  Search earlier reports for actual actions or risks in `MANUAL ACTION REQUIRED` and
  `RISKS` relevant to the active phase, its modules or its later AWS run.
  Open only the matching carry-forward material.
- Compare the active scope to the spec and rubric.
  Flag missing graded evidence, runtime or version mismatches, output that never
  reaches S3, and missing production wiring.
  Check `git status` and quantify uncommitted work that could be lost.
- Mark material items open or resolved, citing the evidence for each resolution.
  Cover all open risks to marks, the deadline, money or finished work.
  Leave nits out or give them one parked line without starting new work on them.

Write the brief in this order:

1. **What you need to do.** Number every human action and point to its section.
2. **Bottom line.** Give full `main` and track SHAs, fast-forward status, committed
   and uncommitted work, hours to the submission deadline in CST, phases done and
   left, whether the work is on track, and time lost awaiting human action.
3. **Problem and decision sections.** Rank by risk to marks or the deadline.
   Use `## N. <plain title> · <ID> · <Decide | Approve | Run | FYI>`.
   Explain each ID and technical term in plain language.
   State what is wrong, with concrete facts, evidence and unproven inferences.
   Explain the rubric or spec impact, deadlines, money, lost work and dependencies.
   Give the simplest and cheapest correct options checked and their tradeoffs.
   For AWS choices, verify current managed offerings and releases in AWS docs.
   Include the recommendation, steps after approval, related gaps and a ready reply
   line for the exact human action needed.
4. **Commands for me, in order.** Give folder, branch, exact commands with full
   SHAs, expected output, and what to do if the result differs.
5. **What you do next without me, in order.** List the authorized next work.
6. **Parked and not needing me now.** Give one plain line per item.
7. **Not checked.** List what could not be verified.
8. **One reply.** Give a single copyable block of the recommended decisions.

Before sending, give the draft and its sweep sources to a fresh typed, read-only
code-reviewer.
Ask what is missing, understated or weak enough to cost marks, time, money or work.
Revise the brief to address the findings.

Save the exact same brief as a new copy under
`~/obsidian_notes/Prompts/ScholarChain/ScholarChain - Brief YYYY-MM-DD HHMM.md`
using CST time, one sentence per line, at most 90 characters per line and no em dashes.
Never overwrite a prior brief.
If the write is denied, report it in chat and follow the existing denial rule.
The chat message is the human brief and the saved file is its copy.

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
