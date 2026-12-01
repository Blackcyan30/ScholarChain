# STATUS.md history (pruned 2026-11-30 at the Phase 17 milestone)

This is the previous STATUS.md, moved here unchanged by documentation-engineer.
It describes the state on 2026-11-29 and is stale.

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

- Phase 14 live session in Claude Code, `track-1`, `~/dev/ScholarChain-t1`, serial.
- Release candidate `0f323772d18261eefa75730dbc4d7c4b36f706d1`: `2c310d6` deploy gaps,
  `82f3dd5` archive key, `433742a` and `0f32377` the deferred sweep.
- Staging manifest SHA-256
  `aaf23ac4e512a9c986eeecc266b940c81f7801f42202271b8f83d79ea4f20264`.
- 7 signing sittings S1 to S7; the S1 sheet is
  [phase-14/20261129T212054Z-infra-engineer-P14-T6-s1-sheet.md](docs/agent-runs/phase-14/20261129T212054Z-infra-engineer-P14-T6-s1-sheet.md).
- G1 (offline release preparation, P14-T0 to T6 and the sweep) is done; reports and
  reviews are filed in `docs/agent-runs/phase-14/`, open items in its `deferred.md`.
- Deadline: Monday 2026-11-30, 23:00 CST.
  Fallback: the verified offline submission
  ([offline release](docs/agent-runs/phase-13/offline-release-rehearsal.md)).

## Next step

1. Human: `aws login`.
2. Human: move the release folder to `0f32377`.
3. Foundation plan in the release folder (infra-engineer), then the S1 signature.
4. Later sittings per the S1 sheet; Phase 15 only if budget allows.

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

- P14-B1: the operator AWS session expired ("Your session has expired. Please
  reauthenticate using 'aws login'."), so the foundation plan is not made.
- P14-B2: the service-engineer report write was denied by guard-ownership (path given as
  a shell variable); the orchestrator copy is
  `phase-14/digest-P14-SWEEP-SVC-orchestrator-copy.md`.
- P14-B3: infra-engineer's `bash -n` check of the sheet's shell blocks was denied by a
  hook (see the P14-T6 report), so those blocks are not syntax-checked.
- Sweep: Phase 14 D3, D4, D5 not swept; D8 partly fixed and open (D10).
- EMR RunJobFlow unproven until the first launch; the Spot service-linked role is a
  human step before the burst run.
- Rule 9 record (`phase-13/rule-9-events.md`) and the P14-FALLBACK-SVC correction note
  are not written; the classifier denied the write.
- F9: Spot task group at count 0 unproven; Phase 15 gate decides
  ([P15-D1](docs/agent-runs/phase-15/deferred.md)).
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
