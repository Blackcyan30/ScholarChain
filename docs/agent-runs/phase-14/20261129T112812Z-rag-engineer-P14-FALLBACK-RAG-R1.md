HARNESS: claude-code
MODEL: claude-sonnet-5-5 (Sonnet), per work order P14-FALLBACK-RAG-R1

STATUS: COMPLETE
OWNER: rag-engineer
WORK ORDER: P14-FALLBACK-RAG-R1, findings 2-6 of review-P14-FALLBACK-RAG-R0
FILES CREATED: this report; `20261129T112811Z-rag-engineer-P14-FALLBACK-RAG-addendum.md` (finding 6, IAM note)
FILES MODIFIED: modules/rag/src/main/scala/scholarchain/rag/runtime/MantleAnswerModel.scala; tests/module-unit/rag/scholarchain/rag/runtime/MantleAnswerModelSuite.scala (19 to 25 tests); GroundedAnswerSuite.scala (32 to 33 tests)
COMMANDS RUN: `bash scripts/locked-check.sh check`; `bash scripts/locked-check.sh "rag/scalafmtCheck" "rag/Test/scalafmtCheck" "rag/test"`
TEST RESULTS:
- `locked-check.sh check` - FAIL: 5 errors compiling services tests (ApiDispatcherSuite:199, ReadRoutesSuite:537-543), from the uncommitted service-engineer edits; rag format and compile were clean in that run
- `rag/scalafmtCheck rag/Test/scalafmtCheck rag/test` - PASS, 161 total, 0 failed
VALIDATION RESULTS:
- 2: `reasoning_content` and `reasoning` (message, choice, top level, non-string shapes) are ignored, never promoted to text.
- 3: the planted-text test asserts the excerpt sits in the user data and not in the system message, then that no claim carries it.
- 4: tokens 1 and 8192 accepted; a body of exactly the limit accepted, limit+1 rejected (real stand-in server).
- 5: default `reasoning_effort=low`; `finish_reason=length` is the typed `Truncated`, one request, workflow abstains SynthesisUnavailable.
ASSUMPTIONS: AWS documents `reasoning_effort` only for GPT-6 Luna (none, low, medium, high, xhigh, max): https://docs.aws.amazon.com/bedrock/latest/userguide/model-card-openai-gpt-6-luna.html . The GPT-5.6 Luna card does not list it.
RISKS: if Mantle rejects `reasoning_effort` for 5.6 Luna, every call is a typed Rejected; the first live smoke must confirm. Finding 6: no AWS page shows Resource `"*"`; the docs say `project*`, see the addendum. Finding 2 and 4 tests guard existing behavior and passed on first run.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: service-engineer (services test compile, blocks a green full `sbt check`)
BLOCKED-ON EVIDENCE: ReadRoutesSuite.scala:537 `Found: (context : java.util.concurrent.atomic.AtomicBoolean => scholarchain.services.http.RequestContext) Required: scholarchain.services.http.RequestContext`
NEXT GATE: re-review; full `sbt check` once services compiles
