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
- P14-D2 | MINOR | `modules/services/.../runtime/ServiceConfig.scala:249` and
  `AnswerModels.scala:45` | Luna reasoning-effort wiring: with
  `SCHOLARCHAIN_MANTLE_REASONING_EFFORT` unset (Terraform default, `runtime.tf:64`) the
  field is omitted, so the new `low` default never runs, and nothing can turn it off once
  wired as the rag addendum says; the cap is 2048 tokens (`runtime.tf:47`), so reasoning
  can use it up and a query may be cut off twice and abstain.
  Fix: an explicit config value that omits the field.
  Owners: service-engineer and infra-engineer (the Terraform list allows neither `none`
  nor an omit value). [Review][r2]
- P14-D3 | MINOR | `modules/rag/.../MantleAnswerModel.scala:346` | Truncation usage: a
  cut-off call bills up to 2048 output tokens but the failure carries no usage, so the
  audit records none (regression of the R1 repair).
  Owner: rag-engineer. [Review][r2]
- P14-D4 | MINOR | `modules/rag/.../MantleAnswerModel.scala:n/a` | `minimal` is accepted
  as a reasoning effort but is not documented for Luna. [Review][r2]
- P14-D5 | MINOR | `modules/storage/.../VectorStore.scala:257-284,360` | VectorStore
  rejection hook: `VectorRejected` misses rejections made inside the final class, which
  has no metrics hook, so the services decorator cannot count them.
  Owner: storage-engineer (named in the P14-FALLBACK-SVC-R1 report). [Review][r3]
- P14-D6 | MINOR | `modules/services/.../runtime/MeteredVectorPort.scala:38,65` |
  `VectorRetries` counts a put repeating a just-failed batch and never fires today
  (maxAttempts=1); this is the part of review finding F2 left after the R1 repair.
  Owner: service-engineer. [Review][r3]
- P14-D7 | MINOR | live smoke, `infra/terraform/environments/course/runtime_access.tf` |
  The first approved live smoke must prove that Mantle accepts `max_completion_tokens`,
  the `reasoning_effort` values (`minimal` or `none`), the system role, SigV4 name
  `bedrock-mantle` on Chat Completions, the refusal, finish and usage fields, egress and
  the 20 s timeout (the SVC repair set 12 s).
  The IAM `Resource "*"` form follows the AWS page, but the service reference lists
  `project*`; settle it at the smoke.
  AWS recommends bedrock-runtime, which serves `us.openai.gpt-5.6-luna` through
  Converse, a note for the human. [Review][r1]

- P14-D8 | MINOR (regression) | `.../query/QueryService.scala:179,228-232,411-413`
  | The SVC sync-deadline counting regression: a sync query whose result write starts
  just before the deadline returns 202, the row is written FAILED but not counted
  because it is sync, and `GET /result` then marks it stored, so 0 counts where R0
  counted it on fetch.
  Owner: service-engineer. [Review][r4]
- P14-D9 | MINOR | `modules/services/.../runtime/ProductionRuntime.scala:n/a` | No test
  covers the ProductionRuntime metric sink wiring, and the defaults fall back to Noop.
  [Review][r4]

[r1]: review-01-P14-FALLBACK-RAG-R0.md
[r2]: review-02-P14-FALLBACK-RAG-R1.md
[r3]: review-03-P14-FALLBACK-SVC-R0.md
[r4]: review-04-P14-FALLBACK-SVC-R1.md
