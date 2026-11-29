# Phase 14 work order: offline deployment handoff

Verbatim from the November 24 C14 direction in Track 1 `STATUS.md`.
See the Phase 14 section of [the assignment](../../spec/assignment.md).

```text
3. Prepare the Phase 14 handoff offline. List what I must set up (which of my profiles
   default, scholarchain-project or scholarchain-readonly to use, the state bucket,
   the backend config). Once I confirm the profile, you may run read-only checks only:
   identity, EC2 and EMR vCPU quotas, Neptune and S3 Vectors availability in us-east-2,
   and Bedrock model access for the models we use. Propose a small deployed smoke test:
   load a known-answer sample (the 12.6 KB data is fine), ask the deployed API a
   collaboration question, and retrieve its evidence. The Hadoop-only run is an
   optional diagnostic. Price Phase 15's integrated run (at least 100,000 DBLP works)
   and the required experiments separately: dataset sizes, cheapest compatible
   instances (on-demand primary and core, spot only for extra task nodes), runtime, new
   versus retained costs and teardown, and the combined total against the $25 cap.
```

## Live Phase 14 kickoff, Claude Code session of 2026-11-29 12:23 CST

The human's chat kickoff, its one clarifying answer and the adopted Obsidian kickoff
text are recorded verbatim in `human-decisions-2026-11-23.md` (C14 decisions of
2026-11-29, Phase 14 session).
Work order in short: run Phase 14 (spec "Phase 14: apply and deploy through human
approval") from the priced plan `plan-c14-2026-11-29.md`; EMR allowed (first launch is
the proof); Tier A; no live AWS action before the human approves the exact saved plan,
its SHA-256 and its cost.
