# Proposed human-owned files for phases 14 to 17

Written by documentation-engineer on 2026-11-30.
These are proposals only.
The human reviews each text, edits it, and runs the heredocs on main from the repository
root.
No agent wrote `human-gate.md` or `commit.txt`.

Commit SHAs come from `git log` of track-1 at the time of writing:

| Phase | SHA used | Why this commit |
| --- | --- | --- |
| 14 | `947525d6ef66f9ebac4498e6fda07a03255bef0a` | last `docs(phase-14)` commit, the phase report and gate packet |
| 15 | `8aa7b9e9c6c8fc7b1c893b5961eb7958c3ed3f1a` | the Z3 release commit the ingestion ran at |
| 16 | `ef0d9f159c407487079f048a99242b3e36cb6153` | last `docs(phase-16)` commit, the live ingestion slots |
| 17 | `0c882240eae857ccfbe0622c0a8d1bb1886a381b` | last `docs(phase-17)` commit at the time of writing |

Replace the phase 17 SHA with the phase-end commit if the orchestrator makes one after
this report; run `git rev-parse HEAD` on the accepted commit to get it.

## commit.txt for phases 14 to 17

```sh
cd /Users/talha/dev/ScholarChain
printf '%s\n' 947525d6ef66f9ebac4498e6fda07a03255bef0a \
  > docs/agent-runs/phase-14/commit.txt
printf '%s\n' 8aa7b9e9c6c8fc7b1c893b5961eb7958c3ed3f1a \
  > docs/agent-runs/phase-15/commit.txt
printf '%s\n' ef0d9f159c407487079f048a99242b3e36cb6153 \
  > docs/agent-runs/phase-16/commit.txt
printf '%s\n' 0c882240eae857ccfbe0622c0a8d1bb1886a381b \
  > docs/agent-runs/phase-17/commit.txt
```

## human-gate.md for phase 16

```sh
cat > docs/agent-runs/phase-16/human-gate.md <<'EOF'
# Phase 16 human gate

Accepted commit: ef0d9f159c407487079f048a99242b3e36cb6153

Reviewed: the evaluation generators and their tests (commit 8c51c39), the offline
replay tables under experiments/phase16-eval/derived/replay, the live ingestion table
and slots under experiments/phase16-eval/derived/live, and docs/evaluation.md.
Accepted: the generators, the offline replay tables, and the ingestion and Spark
baseline results, each as labelled in its table.
Rejected or not accepted as results: any table built from fixtures as a measurement of
the deployed system; those are labelled offline replay fixture.
Not run today: experiment D (query load) and experiment E (retrieval modes) were not
run, by my decision for lack of time; B and F stayed cut.
Not measured: cost per run. Cost Explorer returned a value that is not usable, and the
report states only the signed limits as a ceiling (1.95 + 0.54 USD for ingestion).
Manual changes: none to the evaluation files by me.
Remaining risk: entity resolution and graph correctness checks on the 100k export are
still marked TODO(live); the g6 seal is redone at the freeze.
EOF
```

## human-gate.md for phase 17

```sh
cat > docs/agent-runs/phase-17/human-gate.md <<'EOF'
# Phase 17 human gate

Accepted commit: 0c882240eae857ccfbe0622c0a8d1bb1886a381b

Reviewed: README, the docs folder, reports/final-report.md, the demonstration script,
the claims index and the phase 15 to 17 evidence folders.
Accepted: the documentation as written, with every live result either sourced from a
filed report or left as a marked slot.
Manual changes: the human ran the Z2 release, recovered the interrupted state,
untainted the load balancer, added the graph cursor key to the secret, cleared the
Unknown Neptune claim by a conditional delete, forced a new worker deployment, and
ruled on the pipeline binding. They are listed in the final report section "Manual
interventions and rulings".
Accepted as known limitations: the Neptune load did not complete (3 s submit timeout,
unknown-claim handling, 200 ms readiness probe); the live query serves metric
questions only, with paths and communities shown from the Spark export in S3;
experiments D and E were not run; B and F were cut.
Open autograder V1 items: K01, E06, C03, C01, C02, F03, O02, A01, R03 and R06
(the factory diff awaits ratification and a restart), as listed in the P17-G1 report.
Remaining risk: resources left billable after 18:00 CST until the human's cleanup
(NAT, Neptune, ALB, about 0.24 USD per hour by the infra-engineer estimate).
EOF
```
