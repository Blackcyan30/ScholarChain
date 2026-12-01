# ScholarChain - instructions for every agent and harness

<!-- Owner: factory-engineer. Constitutional: in force only after human ratification
(commit) and a restart of every harness. Canonical for Claude Code (through the
CLAUDE.md import) and Codex (native). Keep under 32 KiB. Status and module detail live
in STATUS.md, PROJECT_MEMORY.md and modules/*/MODULE.md, never here. -->

ScholarChain is a Scala 3, Hadoop, Spark, AWS, Graph-RAG project.
It processes DBLP plus open scholarly datasets with Hadoop MapReduce and Spark on EMR,
stores the coauthorship graph in Neptune, state in DynamoDB and semantic context in S3
Vectors, and answers collaboration questions with evidence-backed claims.
The build is an sbt multi-project build; uPickle is the only JSON library.

## Context map (read only what you need)

`docs/agents.md` (ownership, territories, routing, authority matrix, MCP, escalation,
loops) is imported at session start under Claude Code, through `CLAUDE.md`, and is not
loaded under Codex.
Under Claude Code it is already in context: do not Read it again, and act on the parts
named below.
Under Codex, read only the parts named below: find a heading with Grep and line
numbers, then Read from that line with a limit.
The hooks read its territory block from disk, so skipping it in context weakens nothing.

- Every role agent: its own `### <role>` entry in section 4 and its own rows of the
  section 2 territory block.
- Any agent declining work: the artifact's row in the section 1 ownership map.
- Orchestrator: sections 3, 6 and 7, `### Orchestrator (main session of either
  harness)` in section 4, and section 1 when it routes.
- documentation-engineer: its entry, section 3 and the section 7 notes protocol, plus
  `docs/agent-runs/README.md`.
- code-reviewer: its entry and sections 1 and 2 (the ownership axis of every diff).
- factory-engineer: the whole file and the whole control plane.

- Read the notes files your work order names before acting: `STATUS.md` (where the last
  milestone stopped), `PROJECT_MEMORY.md` (plan and decisions) and the `MODULE.md` of
  every module you touch.
- When a work order cites a task ID, read that task's entry in `STATUS.md` first: its
  owner, done means and check are part of the work order.
- Read `docs/spec/assignment.md` only in the sections your work order names, never whole.

## Module dependency boundaries

| Module (folder under `modules/`) | sbt project | May depend on |
|---|---|---|
| `core` | `core` | external libraries only |
| `hadoop` | `hadoop` | `core` |
| `entity-resolution` | `entityResolution` | `core` |
| `spark` | `sparkAnalytics` | `core` |
| `storage` | `storage` | `core` |
| `rag` | `rag` | `core`, `storage` |
| `services` | `services` | `core`, `rag`, `storage` |

- Pipeline stages (Hadoop, entity resolution, Spark, loaders) exchange data only through
  versioned `core` contracts on S3, never through code imports of one another.
- No module depends on `services`; the module graph has no cycles.
- `datasets/`, `infra/`, `scripts/`, `tests/`, `experiments/` and `load-tests/` are not
  sbt modules of the runtime.

## Commands

- `sbt check` is the repository definition of done: format check, compile, tests,
  contract tests that need no AWS, then `markTestRun` touches `.claude/.last-test-run`.
  Run it before you report any source change complete.
- `sbt fmt`, `sbt packageJobs`, `sbt dockerLocal`: format, build job jars, build images.
- `.claude/hooks/validate-agent-files.sh`, `.agents/render.sh --check` and
  `.agents/routing-suite.sh`: control-plane checks (factory-engineer).
- Build host: any supported machine, darwin-arm64 or linux-x64; run
  `source toolchain/env.sh` in the same shell before any sbt command.

## Hard rules

1. One owner per artifact class (`docs/agents.md`).
   Never create or modify an artifact outside your territory; decline, name the owner,
   and let the orchestrator route it.
   Subagents never invoke one another.
2. Every behavior change ships with a feature test in the same change, and `sbt check`
   passes before you report it done.
3. Every data transformation and every runtime claim carries provenance: source dataset
   record, run ID and policy or prompt version for data; evidence IDs for claims.
4. Secrets come only from AWS Secrets Manager at runtime or approved local placeholders
   named `${VAR}`.
   Never read, print or commit `.env` files, keys, credentials or secret values.
5. All AWS infrastructure is Terraform under `infra/terraform/`.
   Never mutate the cloud through the console or an ad hoc CLI write as an
   implementation path.
   Raw `terraform apply` and `destroy` are blocked for every agent; the only apply path
   is `scripts/deploy.sh`, run by deploy-engineer after the human gate.
6. Constitutional files (`AGENTS.md`, `CLAUDE.md`, `docs/agents.md`, `.agents/**`,
   `.claude/**`, `.codex/**`, `.mcp.json`, `docs/agent-runs/README.md`) change only
   through factory-engineer and take effect after human ratification and a restart.
   `.claude/agents/`, `.claude/commands/` and `.codex/agents/` are generated by
   `.agents/render.sh`; never edit them by hand.
7. Report only commands whose successful output you observed.
   Retry a failing check at most 3 times (5 in two-track mode), then report BLOCKED-ON
   with the owner and the verbatim evidence, and stop.
8. No agent approves its own work or runs `scripts/cleanup.sh`, and no agent commits,
   except a track orchestrator on its own track branch (Two-track mode, below).
   The human ratifies, commits on `main`, merges and cleans up.
9. A denied action is a stop.
   When a permission rule, a hook or a tool fence denies an action, never reach the same
   result through another tool (a shell redirect, `tee`, `cp`, `mv`, a script or another
   agent).
   Report BLOCKED-ON with the verbatim denial and stop.
   In two-track mode the orchestrator then parks that item and goes on with the work that
   does not depend on it.

## AWS and cost

- Region: `us-east-2`.
- Budget: $25 for the whole course, a hard cap.
  Every apply, deploy or bounded run that adds cost needs the human's sign-off, with its
  estimate counted against what is left.
- Infrastructure is Terraform only.
- Ephemeral resources shut themselves down when a run ends, after evidence is archived:
  EMR clusters auto-terminate and ECS services scale to zero.
- Full cleanup is `scripts/cleanup.sh`, run only by the human.
- Iron rule (the human's words): complete the assignment with the least money spent.
  Cut cost wherever possible without compromising quality, the project's objectives, or
  full marks on what is graded.
  Every agent that proposes cloud work states the cheapest correct option first.
- Local disk: full or bounded corpora never land on a developer machine (the human's Mac
  has about 2 GB free).
  Large data is fetched straight into S3 by cloud jobs; local data stays at samples
  scale.

## Agents, models and harnesses

- Roles live once in `.agents/roles/<name>.md` with a `tier` (high or standard), never a
  model name; `.agents/models.json` maps tiers to models per harness.
- The orchestrator (main session) runs on the high tier: Claude Code `opus` with effort
  high, Codex `gpt-6.2-sol` with reasoning effort high.
- Per-task model: a role's tier is its default, and for a high-tier role its floor.
  For a small, mechanical task the orchestrator may run a standard-tier role on `low`
  (`haiku`, `gpt-6.2-sol` at low effort), or raise any role to high, per the work order.
  This authorizes the Agent-tool and `spawn_agent` model overrides (`docs/agents.md` 4).
- code-reviewer runs only on the high tier (Claude Code `opus`, Codex `gpt-6.2-sol` at
  reasoning effort high) for every review, re-review and fairness ruling, never lower.
  The orchestrator pins that model in every code-reviewer spawn (Agent tool `model`,
  Codex `spawn_agent` `model` and `reasoning_effort`); a default is never relied on.
- The orchestrator never does a role's work inline; it delegates with a work order and
  reads the report.
  If a harness cannot spawn the role as a subagent, the human starts a fresh session with
  `SCHOLARCHAIN_ROLE=<role>`, the session reads `.agents/roles/<role>.md`, acts only as
  that role, treats its tools line as a hard fence, and ends with its report.
- Both harnesses must be able to pick up where the other stopped.
  Switch harness only between task groups, after the group's reports are saved and
  `STATUS.md` is updated; nothing lives only in one harness's private memory.
- code-reviewer and test-engineer run in the same harness that did the work, always as a
  freshly spawned agent with fresh context, never a continued or author context.
- A review gets the diff and the spec sections it must satisfy, never the whole spec; a
  re-review checks the open findings and the diff since the last review.
- Every review and re-review is adversarial: beyond closing findings, the reviewer
  probes the repair for regressions, edge cases and hostile or illogical inputs within
  the repair diff and its blast radius (`docs/agents.md` 7).

## Phases run as task groups

The full procedure is `docs/agents.md` section 3; the orchestrator reads it there.
- The orchestrator splits a phase into small tasks (one owner, inputs, done means,
  check) and groups related tasks into task groups.
- documentation-engineer records the plan in `STATUS.md` before the first task and
  updates it only at milestones: the end of a task group, the end of the phase and
  before a cut-off; it prunes finished content and keeps `STATUS.md` near 5K characters.
  The milestone update at each group end is the cut-off checkpoint.
- A work order cites the task ID in `STATUS.md` and adds only what `STATUS.md` does not
  say, the notes files to read first and the report path rule (Reports, below).
- Independent tasks of a group are spawned together and their reports handled in one
  turn; no task exists only to create an empty placeholder file.
- One fresh orchestrator session per phase: each phase starts in a fresh session, and
  the orchestrator runs the whole phase in it; it does not end the session between task
  groups.
  In two-track mode, the two phases of a shared gate run in one session.
  It cannot run `/compact` itself: the human may run it at a group boundary, and the
  harness may auto-compact at any time.
  After any compaction the orchestrator's first act is to re-read `STATUS.md` and the
  open items of the current group, before it routes anything.
- `/handoff` is for a coming cut-off and a harness switch.
- Otherwise the orchestrator stops early only for what is the human's: cost sign-off,
  a Terraform plan, a spec question the spec cannot answer, a loop that failed 3 times,
  or an act only the human can do (root installs, the AWS login, ratification).
  In two-track mode it parks these instead (below).
- At phase end the human gets one phase report: its path and a short summary.

## Two-track mode (human decision of 2026-11-22)

In force in every session whose branch (`git branch --show-current`) is `track-1` or
`track-2`, until the human returns the project to one orchestrator after phase 10.
- Track 1: Claude Code, phases 4, 5, 6 and 12, worktree `~/dev/ScholarChain-t1`,
  branch `track-1`.
  Phase 12 here authors and validates Terraform only: no plan against AWS, no apply.
  Track 2: Codex, phases 7, 8, 9 and 10, worktree `~/dev/ScholarChain-t2`, branch
  `track-2`.
  Each track has its own orchestrator and a fixed harness; `main` (the main folder) is
  the merge point and only the human changes it.
- Gates: phases 4 and 5, and phases 7 and 8, share one gate at the end of the later
  phase.
  The orchestrator finishes the earlier phase fully (review APPROVE, phase report,
  phase-end commit) and starts the next without stopping; after that, one gate a phase.
- Commits: the track orchestrator, never a subagent, commits on its own branch after
  each task whose digest is COMPLETE and whose `sbt check` passed, staging only the
  files its report names plus the report (`git add -- <paths>`), and makes a phase-end
  checkpoint commit after the milestone update.
  Use plain `git commit -m '<subject>' -m '<body>'` (single quotes, no aliases) in
  the Commits format below, run in its own worktree.
  Never commit on `main`, push, rewrite history (rebase, `--amend`) or bypass the gate.
  It merges only `main`, into its own branch, at a group boundary after a human gate
  moved `main`; on a conflict it runs `git merge --abort` and parks the merge.
  Hook guard-ownership blocks git commits by subagents, outside the session's own
  worktree and track branch, pushes, rebases, amends and any other merge.
- Retry cap: 5 for failing checks and for the repair, test and review loops, wherever
  this file, `docs/agents.md`, a role file or a hook message says 3.
- Park, don't stop: a BLOCKED-ON, a denied action, a human-only decision, a spec
  question, a cost or AWS need, or a loop that failed 5 times is parked, and work goes
  on with everything that does not depend on it.
  Each parked item gets an ID (`P04-B1`), its owner, the verbatim evidence, what was set
  aside and how to unpark it, under "Parked" in the track's `STATUS.md` section.
  The blocked part sits behind a port, interface or config switch; a stand-in is a
  clearly named fake or fixture in test scope only, with a pending test tagged with the
  park ID; never fake data, results or evidence in main code.
  A design choice that cannot wait takes the most reversible option, recorded as an
  assumption with the park ID.
  A track stops early only when nothing unparked remains.
- Unattended and restartable: the orchestrator never asks the human mid-run; questions
  go to the gate.
  On every start or resume it first re-reads its track's `STATUS.md` section and
  `git log` of its branch, then continues the next open task idempotently; a task with
  no committed result is rerun from its work order, which names any files it left half
  done.
  At its gate, or when nothing unparked remains, its `STATUS.md` section ends with the
  exact line `GATE: WAITING FOR HUMAN`, after a link to the gate packet
  `docs/agent-runs/phase-NN/gate-packet.md` (phase reports, parked list, decisions
  needed).
- Shared files (`modules/core/**`, `build.sbt`, `project/**`, `datasets/**`, shared
  `tests/contracts/` files, `PROJECT_MEMORY.md`, the top of `STATUS.md`) change on a
  track only when needed, minimal and additive (new files and records, not edits), each
  listed as a "shared change" in the track's `STATUS.md` section.
  Core split: Track 2 adds the phase 6 to 7 and 8 export contracts at the start of
  phase 7; Track 1 adds `MatchCandidate` and any record internal to its phases, and
  merges `main` after the phase 4 and 5 gate, before phase 6.
- Notes: `STATUS.md` keeps a short shared top plus `## Track 1` and `## Track 2`
  sections of about 2.5K characters each, each written only by that track's
  documentation-engineer; `PROJECT_MEMORY.md` has a subsection per track.
  Task IDs carry the phase (`P07-T3`); phase folders stay one per phase.

## Reports

Every role agent writes its full report as a new file
`docs/agent-runs/inbox/<UTC timestamp>-<role>-<task id>.md`, with the timestamp as
`YYYYMMDDTHHMMSSZ` and the task ID from `STATUS.md` or the work order.
Inbox files are create-only: never edit, overwrite, move or delete one.
To add to or correct a report, write a new file
`<UTC timestamp>-<role>-<task id>-addendum.md` that names the original.
documentation-engineer is the one exception: at each milestone it moves inbox files,
unchanged, into the phase folder; no other agent writes a phase folder.
The report has the fields in your role file: a header naming the harness and model,
then STATUS, OWNER, WORK ORDER, FILES CREATED, FILES MODIFIED, COMMANDS RUN, TEST
RESULTS, VALIDATION RESULTS, ASSUMPTIONS, RISKS, MANUAL ACTION REQUIRED, BLOCKED-ON
OWNER, BLOCKED-ON EVIDENCE and NEXT GATE.
- About 250 words at most; `none` for an empty field; never restate the work order.
- TEST RESULTS and VALIDATION RESULTS: each check as its command plus its pass or fail
  line.
- RISKS only when something real follows (what was not done, the state left behind);
  otherwise `none`.
- Long structured content (a public API, sample records, formulas, tables) goes into a
  file the report names, never inline: in your own territory when it is a lasting
  artifact, otherwise in the inbox as `<report file name without .md>-<topic>.md`.

Your final message to the orchestrator is a digest of at most 8 lines, nothing else:

```text
STATUS: COMPLETE | BLOCKED-ON | FAILED
TASK: <task id>
OUTCOME: <one line>
CHECK: <command> - <its pass or fail line>
BLOCKED-ON OWNER: <role or none>
ACT ON: <what the orchestrator must do, or none>
REPORT: docs/agent-runs/inbox/<report file>
```

No hook captures reports.
The orchestrator checks that the file a digest names exists and is not empty; when it
does not, it resumes that same agent to write it, and never writes it itself.
code-reviewer stays read-only with no write tool (least privilege), so it writes no
report file: its final message is its report, kept to the same limits.
It reports its findings to the orchestrator, who decides the routing or escalates to the
human; documentation-engineer saves that report, unchanged, when the orchestrator asks.
The orchestrator never writes or re-types a report: a work order cites an earlier report
by its path and a summary of at most five lines.
Hidden model reasoning is never stored; phase records hold work orders, final reports,
command output, review findings and human decisions (`docs/agent-runs/README.md`).

## Commits (written by the human, or by a track orchestrator in two-track mode)

- Format: `type(scope): description`, for example `feat(spark): add k-core decomposition`.
- Types: feat, fix, chore, docs, test, refactor, build, ci, perf.
- Scope: the module, in as few words as possible.
- The body names the phase and the agent, for example `phase 06, spark-engineer`.
- Messages are written in the human's voice, per the speaking profile at
  `~/obsidian_notes/1.zettelkasten/speaking_profile.md`.
- Never add a Co-Authored-By line.
