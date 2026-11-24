# P10-M2 query jobs and packaged prompt assets

P10-T2 landed at `c7a5097` and P10-T4 landed at `3c1504b` on `track-2`.
Both received scoped approval on Codex with `gpt-6.2-sol`, high effort.
P10-T3 owns final services assembly and startup during integration.
[Work order](prompt.md), [query review][query-review], [packaging review][asset-review].

## P10-T2 durable query jobs

At 09:35:18 CST the gate-first baseline failed four of the five checks.
The dispatcher returned 503 for synchronous submission, asynchronous submission,
the unsupported-constraint case and synchronous replay, which expected 200, 202,
422 and 200.
Authentication passed.
The retained owner report and addendum precede the later C3 repairs.
[Baseline rollout][query-baseline], [owner report][query-owner], [addendum][query-add].

The repairs bounded datastore calls and made admission and terminal outcomes durable
under concurrent requests.
Normalized request intent replays across rollout configuration changes.
The service checks caller and claim scope, reconciles an interrupted lost-create
acknowledgement, expires jobs independently, and uses revision-checked writes for
pending results.
Researcher metrics require supported claim IDs.
The final regression failed one of one before the repair because cancellation before
enqueue retained an admission permit while another worker was occupied.
After the repair, 35 of 35 services tests passed, comprising 24 query and 11 transport
tests.
The fresh scoped reviewer marked assignment lines 1593-1603, 1628 and 1630 as passing
in the P10-T2 scope.
Deadline finalization flushes the outcome, and the cancel-before-enqueue path cannot
release the same admission permit twice.
[Retained regression][query-suite], [scoped review][query-review], [C20 output][c20-log].

The running service reconciles query deadlines independently of HTTP polling.
After loss of the process, a keyed poll reconciles an expired persisted row without
restarting model work.
The service API documents job states, replay, timeouts and ownership checks.
[Service API][services], [query service][query-source].

## P10-T4 prompt asset packaging

The RAG thin jar contains the exact canonical bytes at these three classpath paths.

- `prompts/runtime/answer-synthesis-v1.txt`
- `prompts/schemas/answer-claims-v1.json`
- `prompts/schemas/semantic-context-v1.json`

Scoped verification checked byte updates with an unchanged source modification time
and rejection of missing or invalid required files.
When both synthesis assets are absent, the compatibility baseline requires and
packages only the semantic context schema.
When either synthesis asset is present, all three assets are mandatory.
The additive shared changes are `build.sbt` and `project/check-packaged-prompts.jsh`.
[Build][build], [classpath probe][probe], [owner report][asset-owner],
[repair rollout][asset-owner-run], [scoped review][asset-review].

### P10-B2

The original combined verification stopped before launch when the shell denied the
temporary cleanup command with this message.

```text
rm -f style commands are not permitted. Use a safer approach
```

The temporary cleanup remains parked.
The subsequent independent verification omitted the cleanup step and passed.
The record contains no cleanup approval request.
[Denial][asset-owner], [independent verification][asset-owner-run].

## Combined C20 check

The orchestrator's serialized `sbt -Dsbt.task.cpus=1 check` exited 0 at 10:24:56 CST
on November 23, 2026.
The run covered 10 projects with 1,215 passed, six ignored and zero failures or errors.
The orchestrator observed the test marker and lock release.
[Raw check output][c20-log], [orchestrator receipts][c20-run], [C20][decisions].

The eight nonempty test summaries and final success line read as follows.

```text
[info] Passed: Total 125, Failed 0, Errors 0, Passed 125
[info] Passed: Total 73, Failed 0, Errors 0, Passed 73, Ignored 1
[info] Passed: Total 34, Failed 0, Errors 0, Passed 34, Ignored 1
[info] Passed: Total 98, Failed 0, Errors 0, Passed 98
[info] Passed: Total 757, Failed 0, Errors 0, Passed 757, Ignored 2
[info] Passed: Total 35, Failed 0, Errors 0, Passed 35
[info] Passed: Total 14, Failed 0, Errors 0, Passed 14
[info] Passed: Total 79, Failed 0, Errors 0, Passed 79, Ignored 2
[success] Total time: 25 s, completed Nov 23, 2026, 10:24:56 AM
```

P10-T3 proceeds with evidence, graph and explain access and runtime composition.
The P09-B2 planner issue still requires a human exception before its next repair.
P10-T5 follows with black-box HTTP contract and query lifecycle tests.
[Track 2 status][status], [Phase 9 park](../phase-09/run-log.md#p09-b2).

## Codex receipts

Each rollout below is `rollout-<local start>-<session ID>.jsonl` in the
[November 23 session directory][sessions].
Read `response_item` entries for the cited command output and final review messages.

### Query baseline

- Start `2026-11-23T09-33-31`, session `01a2090a-79bd-7853-bb63-8e0881d70e2b`.
- Baseline output `call_a8b8d4c4e9be4433a0e036443521455a`.

### Query review

- Start `2026-11-23T10-24-22`, session `01a20939-07a2-76b2-bc03-6c87557918de`.
- Regression and repaired services run `call_f4b0fa5ac0ac4585aa9b045ced97c685`.
- Final APPROVE at `2026-11-23T16:26:14.874Z`.

### Packaging repair

- Start `2026-11-23T10-20-32`, session `01a20935-87db-73e3-b1d0-3229be77353a`.
- Scoped repair digest at `2026-11-23T16:23:53.364Z`.

### Packaging review

- Start `2026-11-23T10-23-38`, session `01a20938-5bc3-7090-958a-702f32d377b6`.
- Final APPROVE at `2026-11-23T16:25:32.315Z`.

### C20 receipts

- The [query review][query-review] rollout contains the orchestrator check readback
  `call_5f6cf11999724776825af9d4a289f7cf` and test marker readback
  `call_5c271c7464174e7485a5744c37828f2e`.

[query-owner]: ../inbox/20261123T154635Z-service-engineer-P10-T2.md
[query-add]: ../inbox/20261123T154744Z-service-engineer-P10-T2-addendum.md
[asset-owner]: ../inbox/20261123T160347Z-build-engineer-P10-T4.md
[services]: ../../../modules/services/MODULE.md#query-and-job-api
[query-source]:
  ../../../modules/services/src/main/scala/scholarchain/services/query/QueryService.scala
[query-suite]:
  ../../../tests/module-unit/services/scholarchain/services/query/QueryRoutesSuite.scala
[build]: ../../../build.sbt
[probe]: ../../../project/check-packaged-prompts.jsh
[c20-log]: /tmp/scholarchain-p10-t2-t4-c20.pgYbNg
[decisions]: ../human-decisions-2026-11-23.md
[status]: ../../../STATUS.md#track-2
[sessions]: /Users/talha/.codex/sessions/2026/11/23/
[query-baseline]: #query-baseline
[query-review]: #query-review
[asset-owner-run]: #packaging-repair
[asset-review]: #packaging-review
[c20-run]: #c20-receipts
