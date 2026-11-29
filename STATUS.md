# ScholarChain status

Full history of this file is in git (the 58K version before this prune is at
`git log -p -- STATUS.md`).
Human decisions:
[human-decisions-2026-11-23.md](docs/agent-runs/human-decisions-2026-11-23.md);
the newest is
[C14 decisions of 2026-11-29, Phase 14 Claude Code session](docs/agent-runs/human-decisions-2026-11-23.md#c14-decisions-of-2026-11-29-phase-14-claude-code-session)
(sections 1 to 4):

- EMR allowed: the first cluster launch is the proof; a denial is parked.
- Tier A: project tiers from `.agents/models.json` (ends the Sonnet-only waiver
  question P14-D1 and P15-D2).
- Rule 9 strict: a denial is a stop and a park line, no other tool.
- Two builders at most.
- Nova Lite is the answer model, Luna stays off.
- Bedrock quotas: Nova Lite 200 rpm and 8M tpm; Titan V2 60 rpm and 300K tpm (a request
  for 600 is pending).
- Spend so far: $0.00 of $25 (human statement).

## Current state (2026-11-29)

- Phase 14 live session started 2026-11-29 12:23 CST in Claude Code, on `track-1` in
  `~/dev/ScholarChain-t1`, one orchestrator, serial.
- HEAD `c0deb12` (`main` == `track-1`).
  Phases 1 to 13 have gate records.
- Deadline: Monday 2026-11-30, 23:00 CST.
  Fallback: the verified offline submission
  ([offline release](docs/agent-runs/phase-13/offline-release-rehearsal.md)).
- Phase records: `docs/agent-runs/phase-11`, `phase-13`, `phase-14`, `phase-15`;
  each has a `deferred.md`.

## Next step

Phase 14 task group G1 (offline), per
[the priced plan](docs/agent-runs/phase-14/plan-c14-2026-11-29.md):

1. P14-T1, infra-engineer: prepare the release inputs and the first saved plan with its
   approval runbook.
2. The human approves the exact plan, its SHA-256 and its cost.
3. deploy-engineer applies, smokes, archives and tears down.

Phase 15 (bounded integrated run and experiments) follows only if budget allows.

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

- EMR RunJobFlow unproven until the first launch.
- The Spot service-linked role is a human step before the burst run.
- Rule 9 record (`phase-13/rule-9-events.md`) and the P14-FALLBACK-SVC correction note
  are not written; the classifier denied the write and they wait for the human.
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
- Budget: $25 hard cap; spend so far $0.00 (human statement).
- Local data stays at samples scale; bounded corpora go straight into S3.

## Open blockers

- BLOCKED-ON: none.
  Live AWS work waits on the human approval of the exact saved plan.
