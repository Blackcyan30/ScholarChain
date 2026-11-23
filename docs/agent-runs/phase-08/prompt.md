Okay so this is Track 2 of the two-track run: phase 7 (storage adapters and loading)
and then phase 8 (embeddings and S3 Vectors), running unattended overnight in Codex
while I sleep.
Phase 3 is ratified (docs/agent-runs/phase-03/human-gate.md) and the two-track
amendment P04-F1 is ratified and committed on main.
Read the two-track rules in AGENTS.md, then STATUS.md and PROJECT_MEMORY.md first.
You are in the worktree ~/dev/ScholarChain-t2 on branch track-2.
Never touch main, the main folder or the Track 1 worktree.

You're the orchestrator, so route every task to its owner, nothing inline.
First task: documentation-engineer writes the Track 2 plan into the Track 2 section of
STATUS.md (phase 7 and phase 8 task lists with P07-Tn and P08-Tn IDs), saves this
prompt word for word to docs/agent-runs/phase-07/prompt.md, and starts run-log.md in
phase-07 (and phase-08 when it begins).

The work orders are the spec sections, word for word, in docs/spec/assignment.md:
"Phase 7: implement storage adapters and loading" for phase 7, and "Phase 8: create
embeddings and populate S3 Vectors" plus "S3 Vectors design" for phase 8.
Read only those sections.

On top of the spec:
1. Before any loader work, domain-engineer adds the export contracts core lacks, which
   phase 6 Spark will produce and phases 7 and 8 consume: community membership, size
   and cross-community edges; path evidence; the semantic summary or profile document
   (document type, entity ID, window, text hash, source pointers); load manifests for
   Neptune, DynamoDB, S3 Vectors and ordinary S3; and the Parquet column mapping of the
   records. Additive only, schema version 1, golden JSON, documented with field
   meanings in modules/core/MODULE.md, listed as a shared change. test-engineer adds
   the contract tests. Also put one small shared fixture set of these records under
   test resources so both tracks test against the same samples.
2. Don't stop for me at the end of phase 7. Finish it fully (code-reviewer APPROVE on
   gpt-6.2-sol at reasoning effort high, adversarial, phase report, phase-end commit),
   then start phase 8. I review and ratify both together at the end of phase 8.
3. Commit on track-2 after every complete unit of work and at each phase end, per the
   AGENTS.md rules. Never on main, never push or rewrite history. Each commit body
   names the phase, task ID, agent and report file, for example
   'phase 07, P07-T3, storage-engineer, docs/agent-runs/inbox/<file>.md'.
4. Retry cap is 5. Anything blocking gets parked per the two-track rules and you keep
   going around it, set aside so fixing it later is local and easy.
   Don't ask me anything, it's night. Approvals are off, so a denied command is
   parked with its verbatim error, never worked around.
5. Never end your turn while a spawned agent is still running; wait for every agent's
   result first. If you get resumed after a stop, re-read the Track 2 section of
   STATUS.md and git log, then continue.
6. No AWS and nothing that costs money. The bounded AWS integration suite and the
   10,000 vector ingestion are parked to phase 15 with ready commands. AWS integration
   tests sit behind an explicit profile and are never run tonight. Docker is not
   installed, so use in-memory fakes or local stubs for Neptune, DynamoDB and
   S3 Vectors.
7. Phase 8 embeddings: the embedding model call sits behind a port, with a
   deterministic fake embedder in test scope; live Bedrock calls are parked. The
   storage-engineer and rag-engineer work orders stay separate, as the spec says.
8. Service limits come from current AWS documentation, cited, never from memory.
9. New libraries go through build-engineer and dependency-updater, minimal, in the
   storage and rag project blocks only.
10. Keep local test suites small and run sbt check after source toolchain/env.sh.
11. At the end of phase 8: final code review, both phase reports, one gate packet
    (both reports, the parked list, the decisions I need to make), then end the
    Track 2 section of STATUS.md with the line GATE: WAITING FOR HUMAN.