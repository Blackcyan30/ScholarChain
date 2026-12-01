HARNESS: claude-code
MODEL: claude-haiku-5-5 (mechanical task, standard tier)

STATUS: FAILED
OWNER: experiment-engineer
WORK ORDER: P15-RUN-I (launch of the approved p15-ingest-100k-1, once)

FILES CREATED: experiments/p15-ingest-100k-1/raw/{attempt,result,manifest}.json,
experiments/p15-ingest-100k-1/raw/{enqueue,queue,workers}.jsonl (copies, mode 444)
FILES MODIFIED: none

COMMANDS RUN:
- Preflight: git rev-parse, show main:docs/agent-runs/phase-15/approved/p15-ingest-100k-1.json
  (SHA 540a5a8e...a1 matches), main gate lines (BUDGET 15.22, MANIFEST-SHA, COST 1.95),
  release checkout HEAD 8aa7b9e, status empty.
- Launch (once, background): cd ScholarChain-release; source toolchain/env.sh;
  PATH="ScholarChain-t2/target/phase-12-tools:$PATH" bash scripts/run-experiment.sh --course
  --manifest /Users/talha/dev/ScholarChain/docs/agent-runs/phase-15/approved/p15-ingest-100k-1.json
  --execute --deployment-receipt /Users/talha/dev/ScholarChain-t1/target/deploy-engineer/p14/release-8aa7b9e.json
  Exit 1: "experiment failed: window experiment did not succeed (DEADLINE)".
- Read-only: python3 -B summaries of workers.jsonl and queue.jsonl; git status (release).

TEST RESULTS: none.

VALIDATION RESULTS:
- Run ID p15-ingest-100k-1, manifest SHA 540a5a8e...a1, commit 8aa7b9e, approval d4b48d9.
- Start 2026-11-30T20:20:15Z; end 2026-11-30T22:09:49Z (6574 s of the 6600 s cap).
- Status DEADLINE: not drained. Enqueue: 16 messages, 10500 chunks at 20:20:26Z.
- Vectors: 6760 written (firstWrites 6760; 2266 community, 2231 path, 2263 researcher,
  0 paper, 0 topic). Overall 1.03 vectors/s. 3740 chunks not written.
- Queue at end: visible 8, in-flight 4 (12 of 16 not deleted). DLQ max 0.
- Workers: 205 samples, max 4 running (scale-out 20:24:10 to 4 at 20:27:55); a
  scale-in to 0 at 21:54:09 for about 30 s, then back to 4 at 21:55:13.
- Rejects, duplicates, throttling, per-region attempts and query latency: NOT recorded by
  the runner (no counters in the evidence). Not reported as zero.
- Cost: no metered cost in the evidence. The approved limit is 1.95 USD; actual not measured.
- REL status (release checkout): 0 lines.

ASSUMPTIONS:
- DEADLINE means the 6600 s cap ended the run before the drain, not a fault in the data.
- No run was relaunched (per the rule: no retry, never twice).

RISKS:
- The run did not complete: 3740 chunks are not in the index. A second attempt needs a new
  manifest, a new run ID and a new sign-off (the same run ID is spent).
- The runtime is still up: the workers were at 4 and the queue held 12 messages at 22:09Z.
  Check whether the runtime scales to zero before the 00:00Z stop.
- The scale-in to 0 at 21:54 is unexplained by the evidence.

MANUAL ACTION REQUIRED: Human decides the next step (a new manifest and sign-off for the
remaining 3740 chunks, or accept the partial result). Human decides the runtime stop.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Human decision on the partial run.
