# Phase 5 acceptance addendum

The local Phase 5 scope is accepted at `feba542af497204a8ad32aeafbb5d4bc9dbce322`.
See the [accepted gate][gate] for the C14 approval, commit order and limits.
The [aggregate addendum][aggregate] records the earlier failing service gate.

## Landing evidence

- The exact P10-only candidate passed the queued check with 1,398 passes, three
  ignored and zero failures. Service assembly succeeded.
  Assembly SHA-256 was
  `3d0a80dc814b4a77f796c1cacd127a429dac265f9a90a19b361061198c2131f5`.
  [Timeout][timeout], [queue expiry][expiry] and [half-open probe][half] owner reports.
- On the combined P05/P10 source tree, the orchestrator observed a passing
  `scripts/locked-check.sh check 'services/assembly'`.
  It passed 1,398, ignored three and refreshed the shared marker at 04:55 CST.
  Assembly SHA-256 was
  `ae3969e24cb7ca6e700b40907c7a1fa0df16a842f92831b26cf35751b4dd94a6`.
  [Entity-resolution audit][audit] and [half-open probe][half] owner reports.
- A later queued check on the wider worktree passed 1,400 with three ignored.
  It included pending Hadoop changes outside the accepted source scope.

## Gold replay

`cmp` confirmed byte equality for both the 200-pair cohort and the 72 predictions.
`shasum -a 256` returned the following replay digests.

- Cohort JSONL `401ae56cb5191a53c591f54e8ba99bd6a9f453e1bf5eeae8ea27d51c7046fafe`.
- Predictions JSONL
  `c3dfc6844d76c999c94fdcb22263f6a27d6492268f009536a3cb19fc9ea51896`.
- Summary JSON `06c8b544983d716805768a7f543fa9a0fb15603942dc04876f9cd5031da17325`.

Raw JUnit reports and replay artifacts were checked in the local worktree.
The committed [gold evaluation][gold] records the cohort provenance and measures.

[gate]: gate-packet-c24-accepted.md
[timeout]: ../inbox/20261124T104121Z-service-engineer-P10-T7.md
[expiry]: ../inbox/20261124T104540Z-service-engineer-P10-T7.md
[half]: ../inbox/20261124T105200Z-service-engineer-P10-T7.md
[audit]: ../inbox/20261124T101124Z-entity-resolution-engineer-P05-B4-audit.md
[aggregate]: ../inbox/20261124T101519Z-entity-resolution-engineer-P05-B4-audit-addendum.md
[gold]: ../../../modules/entity-resolution/evaluation/p05-b5-reviewed-evaluation.md
