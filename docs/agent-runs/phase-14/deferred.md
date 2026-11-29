# Phase 14 findings deferred

Format: ID, severity, file:line, one sentence, review path.
"n/a" means the review gives no line.
Sources: P14-FALLBACK-RAG R0 and R1, P14-FALLBACK-SVC R0, saved as `review-NN-*.md` here.
P14-FALLBACK-SVC R1 is saved as review-04 (APPROVE).
No review of the rag repair after R1 is saved; recheck each item at the sweep.

- P14-D1 | MAJOR (process) | `inbox/20261129T104500Z-rag-engineer-P14-FALLBACK-RAG.md:2`
  | The rag work ran on `claude-sonnet-5-5`; rag-engineer is high tier and high is its
  floor, so it needs a human waiver or an Opus re-pass.
  Owner: orchestrator, then the human. [Review][r1]
- P14-D2 [CLOSED, not applicable: Luna off, human decision 2026-11-29] | MINOR |
  `modules/services/.../runtime/ServiceConfig.scala:249` and
  `AnswerModels.scala:45` | Luna reasoning-effort wiring: with
  `SCHOLARCHAIN_MANTLE_REASONING_EFFORT` unset (Terraform default, `runtime.tf:64`) the
  field is omitted, so the new `low` default never runs, and nothing can turn it off once
  wired as the rag addendum says; the cap is 2048 tokens (`runtime.tf:47`), so reasoning
  can use it up and a query may be cut off twice and abstain.
  Fix: an explicit config value that omits the field.
  Owners: service-engineer and infra-engineer (the Terraform list allows neither `none`
  nor an omit value). [Review][r2]
- P14-D3 [NOT SWEPT YET] | MINOR | `modules/rag/.../MantleAnswerModel.scala:346` |
  Truncation usage: a
  cut-off call bills up to 2048 output tokens but the failure carries no usage, so the
  audit records none (regression of the R1 repair).
  Owner: rag-engineer. [Review][r2]
- P14-D4 [NOT SWEPT YET] | MINOR | `modules/rag/.../MantleAnswerModel.scala:n/a` |
  `minimal` is accepted
  as a reasoning effort but is not documented for Luna. [Review][r2]
- P14-D5 [NOT SWEPT YET] | MINOR | `modules/storage/.../VectorStore.scala:257-284,360` |
  VectorStore
  rejection hook: `VectorRejected` misses rejections made inside the final class, which
  has no metrics hook, so the services decorator cannot count them.
  Owner: storage-engineer (named in the P14-FALLBACK-SVC-R1 report). [Review][r3]
- P14-D6 [KNOWN LIMITATION: accepted as is] | MINOR |
  `modules/services/.../runtime/MeteredVectorPort.scala:38,65` |
  `VectorRetries` counts a put repeating a just-failed batch and never fires today
  (maxAttempts=1); this is the part of review finding F2 left after the R1 repair.
  Owner: service-engineer. [Review][r3]
- P14-D7 [CLOSED, not applicable: Luna off, human decision 2026-11-29] | MINOR | live
  smoke, `infra/terraform/environments/course/runtime_access.tf` |
  The first approved live smoke must prove that Mantle accepts `max_completion_tokens`,
  the `reasoning_effort` values (`minimal` or `none`), the system role, SigV4 name
  `bedrock-mantle` on Chat Completions, the refusal, finish and usage fields, egress and
  the 20 s timeout (the SVC repair set 12 s).
  The IAM `Resource "*"` form follows the AWS page, but the service reference lists
  `project*`; settle it at the smoke.
  AWS recommends bedrock-runtime, which serves `us.openai.gpt-5.6-luna` through
  Converse, a note for the human. [Review][r1]

- P14-D8 [PARTLY FIXED, STILL OPEN: sweep review item 1, see P14-D10] | MINOR
  (regression) | `.../query/QueryService.scala:179,228-232,411-413`
  | The SVC sync-deadline counting regression: a sync query whose result write starts
  just before the deadline returns 202, the row is written FAILED but not counted
  because it is sync, and `GET /result` then marks it stored, so 0 counts where R0
  counted it on fetch.
  Owner: service-engineer. [Review][r4]
- P14-D9 [FIXED in the sweep, 433742a and 0f32377] | MINOR |
  `modules/services/.../runtime/ProductionRuntime.scala:n/a` | No test
  covers the ProductionRuntime metric sink wiring, and the defaults fall back to Noop.
  [Review][r4]
- P14-D10 | MINOR | `QueryService.scala:259,361-366`, `QueryWorkers.scala:122-141`
  | Sweep review item 1 (D8 left open): a deadline interrupt after a committed DynamoDB
  PutItem makes the SDK throw AbortedException, so `replace` returns Left,
  `failureStored` never runs and 0 counts after the 202; the deadline watch (`expire`,
  `QueryService.scala:111-118`) can also win the revision.
  The test fake (`QueryRoutesSuite.scala:851-855`) swallows the interrupt.
  Owner: service-engineer. [Review][r8]
- P14-D11 | MINOR | `neptune_loader_launch.py:11-12,403-407` | Sweep review item 2:
  `verify_launch` runs outside the new handler, so an exit-255 CLI on a resume gives exit
  1 "refused"; no second RunTask is sent.
  Owner: infra-engineer. [Review][r8]
- P14-D12 | MINOR | `window_teardown.py:520-522` | Sweep review item 3: an aged-out
  stop writes no receipt, so DRAIN_RETRY continues until the watch ends and Neptune and
  NAT keep billing; no runbook step covers "settle by hand".
  Owner: infra-engineer. [Review][r8]
- P14-D13 | NIT | `ProductionWiringSuite` | Sweep review item 4: it tests only the
  settings builders, not `start()`. [Review][r8]
- P14-D14 | MINOR | `neptune_loader_launch.py:256,231` | P14-T2-R1 finding 4: only
  `AwsCommandError` was caught after RunTask; fixed in the sweep (`433742a`).
  [Review][r6]
- P14-D15 | MINOR | `course_cleanup.py:354` | P14-T2-R1 deferred: the apply-side check
  compares ARNs but a key's physical ID is its UUID; fixed in the sweep (`433742a`).
  [Review][r6]
- P14-D16 | MINOR | `course_cleanup.py:261` | P14-T2-R1 deferred: a stopped task aged
  out of DescribeTasks shows MISSING forever; fixed in the sweep (`433742a`).
  [Review][r6]
- P14-D17 | MINOR | `window_teardown.py:1234` | P14-T2-R1 deferred: `write_bytes`
  follows a symlink planted in staging; fixed in the sweep (`433742a`). [Review][r6]
- P14-D18 | MINOR | `workflow.tf:211` | P14-T2-R1 deferred: the dependency on the
  security configuration is gone from `depends_on`; fixed in the sweep (`433742a`).
  [Review][r6]
- P14-D19 | NIT | archive key | P14-T4 review item 2: the key is kept forever (cleanup
  and `prevent_destroy`) and bills $1 per month, but the runbook budget counts only $0.10
  to Dec 2; record a retirement date at the gate. Owner: infra-engineer, then the human.
  [Review][r7]
- P14-D20 | MINOR | runbook preflight | P14-T4 review item 1: nothing live proves the
  operator can write and read back under the archive key before S7; add a preflight after
  S1 (one create-only object under `windows/preflight/<commit>`, HeadObject, GetObject).
  Owner: infra-engineer. [Review][r7]

[r1]: review-01-P14-FALLBACK-RAG-R0.md
[r2]: review-02-P14-FALLBACK-RAG-R1.md
[r3]: review-03-P14-FALLBACK-SVC-R0.md
[r4]: review-04-P14-FALLBACK-SVC-R1.md
[r5]: review-05-P14-T2-R0.md
[r6]: review-06-P14-T2-R1.md
[r7]: review-07-P14-T4-R0.md
[r8]: review-08-P14-SWEEP.md
