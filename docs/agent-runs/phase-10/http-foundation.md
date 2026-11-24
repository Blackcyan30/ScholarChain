# P10-T1 HTTP foundation milestone

Service-engineer completed P10-T1 on Codex with `gpt-6.2-sol`, high effort.
The orchestrator committed it on `track-2` as `5933f83` on November 23, 2026.
The HTTP package and its tests can run independently of the pending Phase 9 drafts.
[Committed transport][transport], [work order](prompt.md), [owner report][owner].
The original reports and [kickoff](run-log.md) remain in place under [C9][decisions].
The route and status tables are in the [owner validation record][validation].

## Readiness repair

The initial review requested changes because a stalled readiness callback could hold
the only HTTP worker after the socket deadline, leaving liveness unable to respond.
In the failing one-worker loopback probe, `/readyz` reached EOF and `/healthz` closed
or timed out while the callback was still blocked.
The repair uses one daemon probe worker, a maximum 250 ms wait and no queue.
A busy probe slot returns not-ready, and a timed-out callback receives an interrupt.
Liveness bypasses readiness and both public endpoints expose coarse states.
The repaired loopback probe passed 9 of 9 assertions.
It received a typed 503 from `/readyz` and a 200 from `/healthz` before release,
then verified readiness recovery as well as interruption and rejection of queued work.
The temporary loopback driver was removed, and the retained regression tests the
interruption-resistant callback, typed error, busy slot and liveness.
[Transport][transport], [retained regression][suite], [console receipts](#receipts).

## Scoped review

The fresh Codex reviewer issued **APPROVE** for the readiness repair.
The reviewer found the original worker starvation issue closed and no new C3 finding.
The separate scope ruling for pre-dispatch responses remains **SPEC UNCLEAR**.
[Review receipts](#receipts), [assignment][spec].

| Assignment line | Verdict | Scope |
| --- | --- | --- |
| 1630 | PASS | Readiness deadline only. |
| 1645 | PASS | Liveness responds while readiness fails. |
| 1654 | PASS | Thin dispatch to typed ports. |
| 1655 | PASS | Application errors have correlated request and trace IDs. |
| 1656 | PASS | Health responses disclose coarse state only. |
| 1657 | Pending | P10-T5 verifies published contract examples. |

[Transport][transport], [dispatcher][dispatch], [retained suite][suite].

### P10-B1

The pinned JDK 17 rejects duplicate or conflicting HTTP framing before creating an
`HttpExchange` and emits a native 400 without an application trace ID.
Invalid request content that reaches the dispatcher returns a correlated typed error.
The separate review found that lines 1655 and 2557 leave parser-generated errors
implicit.
The human decides at the combined gate whether line 1655 covers these responses.
Read `ServerImpl.java` in the pinned JDK `lib/src.zip`, lines 809-815, or the upstream
`share/classes/sun/net/httpserver/ServerImpl.java`, lines 811-817 at review readback.
[JDK pin][jdk-pin], [OpenJDK HTTP server source][jdk], [assignment][spec].

## Full check

The orchestrator ran `sbt -Dsbt.task.cpus=1 check` using the pinned toolchain under
the shared C20 lock.
The November 23 run exited 0 and touched the marker at 09:29:20 CST.
It completed 10 project test runs with 1,191 passed, six skipped and zero failures
or errors.
The services suite accounted for 11 passes, with zero failures or skips.
The owner report's earlier 1,190-pass run predates the readiness repair.
The marker and test outputs in the workspace can be replaced by later checks.
The services report is `TEST-scholarchain.services.http.ApiDispatcherSuite.xml`.
[C20][decisions], [marker][marker], [task stream][stream], [JUnit output][xml].

## Receipts

These IDs identify the Codex final reports and command outputs observed locally.
Session IDs refer to Codex rollouts under `~/.codex/sessions/2026/11/23/`.

| Evidence | Session or output ID | Result |
| --- | --- | --- |
| Initial review | `01a208fe-9bd4-7972-b2b0-59be8d1116a2` | REQUEST_CHANGES |
| Parser ruling | `01a20904-fcc4-72c2-94ad-4db865d4e3cf` | SPEC UNCLEAR |
| Readiness re-review | `01a20907-28d6-7101-838b-56629b1f0b6a` | APPROVE |
| Readiness reproduction | `d1c726` | Exit 1, no liveness response |
| Repaired readiness probe and focused suite | `cf9dc5` | Exit 0, 11 unit passes |
| Full C20 check | `fbc9f3` | Exit 0, 1,191 passes |
| Marker readback | `a5f139` | 09:29:20 CST |

Command output IDs are from session `01a208f4-c8da-7240-957d-46ce5435457c`.
[Original report][owner], [marker stream][stream], [retained suite][suite].

Next is P10-T2, durable query jobs and idempotency.
[Phase 10 work order](prompt.md), [Track 2 status][status].

[owner]: ../inbox/20261123T151820Z-service-engineer-P10-T1.md
[validation]: ../inbox/20261123T151820Z-service-engineer-P10-T1-validation.md
[decisions]: ../human-decisions-2026-11-23.md
[status]: ../../../STATUS.md#track-2
[spec]: ../../spec/assignment.md
[jdk-pin]: ../../../toolchain/versions.env
[jdk]: https://github.com/openjdk/jdk17u/tree/master/src/jdk.httpserver
[marker]: ../../../.claude/.last-test-run
[stream]: ../../../target/streams/_global/markTestRun/_global/streams/out
[xml]: ../../../modules/services/target/test-reports/
[dispatch]:
  ../../../modules/services/src/main/scala/scholarchain/services/http/ApiDispatcher.scala
[transport]:
../../../modules/services/src/main/scala/scholarchain/services/http/JdkHttpTransport.scala
[suite]:
  ../../../tests/module-unit/services/scholarchain/services/http/ApiDispatcherSuite.scala
