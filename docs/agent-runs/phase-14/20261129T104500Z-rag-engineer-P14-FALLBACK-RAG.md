HARNESS: claude-code
MODEL: claude-sonnet-5-5 (Sonnet), effort per work order

STATUS: COMPLETE
OWNER: rag-engineer
WORK ORDER: P14-FALLBACK-RAG - GPT-5.6 Luna answer adapter on bedrock-mantle behind a switch.
FILES CREATED:
- modules/rag/src/main/scala/scholarchain/rag/runtime/MantleAnswerModel.scala
- tests/module-unit/rag/scholarchain/rag/runtime/MantleAnswerModelSuite.scala
- docs/agent-runs/inbox/20261129T104500Z-rag-engineer-P14-FALLBACK-RAG-wiring.md
FILES MODIFIED:
- tests/module-unit/rag/scholarchain/rag/runtime/GroundedAnswerSuite.scala (7 tests)
COMMANDS RUN:
- bash scripts/locked-check.sh "rag/testOnly ...MantleAnswerModelSuite ...GroundedAnswerSuite"
- bash scripts/locked-check.sh "rag/Test/scalafmt"
- bash scripts/locked-check.sh check
TEST RESULTS:
- rag/testOnly (2 suites) - pass, 51 total (19 Mantle suite, 32 GroundedAnswer).
- sbt check - pass (final [success] 654 s; rag 772 tests, 0 failed, 2 pre-existing ignored).
VALIDATION RESULTS:
- Versions unchanged: prompt answer-synthesis-v1, schema answer-claims-v1; no schema edit.
- Docs cited (bedrock user guide, docs.aws.amazon.com/bedrock/latest/userguide/):
  model-card-openai-gpt-56-luna.html, inference-chat-completions.html, endpoints.html,
  bedrock-managed-agents-openai-security.html, scaling-throughput-best-practices.html.
- Endpoint: https://bedrock-mantle.us-east-2.api.aws/openai/v1/chat/completions.
- API: Chat Completions (Responses also supported; not used).
- Auth: SigV4 name `bedrock-mantle` + Region, or Bedrock API key as Bearer.
- Model ID: `openai.gpt-5.6-luna`.
- Provider switch `AnswerProvider`: default bedrock-converse (Nova); unknown value rejected.
- Verification unchanged: a forged claim from Luna is dropped (test).
ASSUMPTIONS:
- `max_completion_tokens` is accepted by Mantle (configurable to `max_tokens`).
- Temperature is omitted; SigV4 name is from the Managed Agents page, not the Chat Completions page.
RISKS:
- Tests were written after the adapter, not before.
- Nothing ran against AWS; field names, reasoning-token use and SigV4 name are unproven.
- No new dependency; JDK HttpClient and SDK signer are on the classpath.
- GOAL 4: yes, a graph-only query still answers with Titan quota 0, provided the answer model works.
  Path: QueryWorkflow.retrieve runs the Semantic stage only if `semantic.nonEmpty || SemanticExplanation`
  (QueryWorkflow.scala:233); a failed embed is a Left, so evidence still builds.
  Only the Synthesis stage (line 499) fails if the model is down.
  Tests: GroundedAnswerSuite "graph-only ... no embedding client" and "... quota is zero".
- MODULE.md note: new public types AnswerProvider, MantleAnswerModel and related.
MANUAL ACTION REQUIRED: none (live smoke needs fresh human approval and cost sign-off).
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: service-engineer and infra-engineer wiring per the companion file; then an approved live smoke.
