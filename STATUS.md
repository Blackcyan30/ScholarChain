# ScholarChain status

Full history of this file is in git (the 58K version before this prune is at
`git log -p -- STATUS.md`).
Human decisions:
[human-decisions-2026-11-23.md](docs/agent-runs/human-decisions-2026-11-23.md)
(read C14 section 1 to 4 for the Claude Code session of 2026-11-29; not copied here).

## Current state (2026-11-29)

- Mode: one orchestrator in Claude Code, serial, on `track-1` in `~/dev/ScholarChain-t1`.
- Deadline: Monday 2026-11-30, 23:00 CST.
  If the paid release cannot be made ready, the verified offline submission is the
  fallback ([offline release](docs/agent-runs/phase-13/offline-release-rehearsal.md)).
- `track-1` HEAD: `211b7d983d818654b2ea12b6a9e67d35d119aa24`.
  `main`: `81c05d62a6667b2cea6ea40a4a1bc1be559ab0de`.
  `git merge-tree main track-1` is clean.
- All reviewed work is committed.
  The final `bash scripts/locked-check.sh check` passed at 05:50 CST (every project
  green, 0 failures).
- Commits this session: c8dddfb (cleanup, Phase 11), e2ecdd0 (shutdown, Phase 13),
  6f40a96, e2bdd6b (dataset subset producer), 70b16cf (Spark bounds), 3d7b37c (Hadoop
  bound), 89d64a8 (EMR launcher), b95c45f and f5fb8f9 (ECS scaling, Luna settings),
  49e6caf (Luna fallback), 4d2f4b7 (plan tests), 211b7d9 (experiment drafts).
- Gate packets for the human:
  [Phase 11](docs/agent-runs/phase-11/gate-packet-c14.md) and
  [Phase 13](docs/agent-runs/phase-13/gate-packet-c14.md).
- Phase records: reviews and reports are filed in `docs/agent-runs/phase-11`, `phase-13`,
  `phase-14` and `phase-15`; each has a `deferred.md`.
- Hook diff awaiting ratification (not live, not committed), in `docs/agent-runs/phase-13`:
  `20261129T112138Z-factory-engineer-C14-FACTORY-HOOKS-R3-minimal.diff`, sha256 `4904c94139bc5bdfe777a29d21a71e1231b35eb7e10449fbf2db425b9f2078db`.

## Next step

1. The human merges `track-1` into `main` and pushes, ratifies the hook diff, and
   records the Phase 11 and 13 gates.
2. Phase 14 runs in a fresh session from `main`, using
   [the priced plan](docs/agent-runs/phase-14/plan-c14-2026-11-29.md).
   Nothing runs on AWS before the human approves the exact plan and its cost.
3. Phase 15 (bounded integrated run and experiments) follows only if budget and the
   EMR policy question below allow it.
   Its reviewed work is in `docs/agent-runs/phase-15`.

## AWS setup values (non-secret, from C14 section 4)

- Account `762197749394`, region `us-east-2`.
- State bucket `scholarchain-tfstate-762197749394-use2`.
- API config secret ARN:
  `arn:aws:secretsmanager:us-east-2:762197749394:secret:scholarchain/course/api-config-8Z2h5N`.
- Smoke token secret ARN:
  `arn:aws:secretsmanager:us-east-2:762197749394:secret:scholarchain/course/smoke-token-McG0UF`.
- Certificate ARN:
  `arn:aws:acm:us-east-2:762197749394:certificate/0a583ed6-6b83-4d1d-9283-c64a1122630f`.
- Operator CIDR `71.57.88.27/32`: recheck right before the Phase 14 apply.
- Read-only profile `scholarchain-readonly`; operating profile `scholarchain-project`
  (also needed for Service Quotas reads).
- The smoke token and key stay in `~/.scholarchain`.

## Parked

- Bedrock per-model quotas for Titan V2 and Nova Lite are 0 in `us-east-2`; a request
  is pending.
  Luna is built behind a switch and Nova Lite stays the default.
- EMR API calls with `scholarchain-readonly` are denied by an AWS Organizations service
  control policy (org `712814647962`, policy `p-n8zuvdsu`).
  The human's `scholarchain-project` test is pending and decides whether EMR runs at all.
  Fallbacks, not chosen: lift the policy, or instructor approval for a non-EMR path.
- The Spot service-linked role is a human step before the burst run.
- Rule 9 record (`phase-13/rule-9-events.md`) and the P14-FALLBACK-SVC correction note
  are not written; the classifier denied the write and they wait for the human.
- Model tier: reviewers flagged high-tier roles run on Sonnet per the kickoff
  (P14-D1, P15-D2); a human waiver is requested in the Phase 13 packet.
- F9: whether a Spot task group may start at count 0 is unproven; the Phase 15 gate
  decides to start at 1 node ($0 extra, [P15-D1](docs/agent-runs/phase-15/deferred.md)).
- Deferred sweep (C22 rule 8, `ca5a664`) ran for Phases 11 and 13 only; Phases 14 and 15
  still have open items in their `deferred.md`.
- Constitutional hook items not delivered: JAVA_HOME and Terraform allow rules (P13-D9).

## Standing rules (C14, C21 to C24)

- Two builders at most at a time; every sbt run goes through `scripts/locked-check.sh`.
- Docker Desktop stays closed except for an image build the human opens.
- Do not wait for the human except for AWS spend, a live AWS change or a
  constitutional change: park it, keep going.
- Briefs follow C21 and its amendment; commit each reviewed task when its check passes.
- Budget: $25 hard cap; prior course spend is unverified.
- Local data stays at samples scale; bounded corpora go straight into S3.

## Open blockers

- BLOCKED-ON: none for the repository.
  Live work waits on the human items above.
