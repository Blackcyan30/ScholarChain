HARNESS: claude-code
MODEL: claude-opus-5-5 (opus, high)

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P14-FALLBACK-RAG review (C22, one pass)
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: git status/diff (scope); reads of the JUnit XML; curl of 3 public AWS doc pages (model card, chat-completions, managed-agents security), no AWS API calls
TEST RESULTS:
- modules/rag/target/test-reports MantleAnswerModelSuite.xml - tests=19 failures=0 errors=0 (newer than the sources)
- GroundedAnswerSuite.xml - tests=32 failures=0 errors=0
VALIDATION RESULTS: REQUEST_CHANGES
Requirements:
- R1 PASS: Converse is the default, an unknown value is rejected, no fallback.
- R2 PASS: the claim gaps are below.
- R3 PASS: endpoint, path, model ID and us-east-2 match the model card.
- R4 PASS: QueryWorkflow.scala:233.
- R5 PASS: uPickle only.
- R6 PASS: the gaps are below.

Findings (all NEW):
1. MAJOR (process), owner orchestrator. Report line 2 of `docs/agent-runs/inbox/20261129T104500Z-rag-engineer-P14-FALLBACK-RAG.md` says the work ran on `claude-sonnet-5-5`. rag-engineer is high tier, and high is its floor (AGENTS.md). This needs a human waiver or an Opus re-pass.
2. MINOR. `MantleAnswerModel.scala:332`: no test sends `reasoning_content` or `reasoning`. An adapter that reads them would still pass.
3. MINOR. The GroundedAnswerSuite planted-instruction test never checks that the user message contains the planted text. It can pass without the excerpt ever being retrieved.
4. MINOR. Lines 261 and 234: the tests never show that 1 or 8192 tokens, or an exact-limit body, are accepted. An off-by-one would pass.
5. MINOR. Line 67: no reasoning effort is set, and the cap is 2048 (`runtime.tf:47`). Reasoning can use up the cap, so each query may truncate twice and abstain.
6. MINOR. The IAM resource `project/*` in the wiring file conflicts with the docs: `Resource "*"` with `bedrock-mantle:Model`.

The first live smoke must prove that Mantle accepts:
- `max_completion_tokens`
- the `reasoning_effort` values (`minimal` or `none`)
- the system role
- SigV4 name `bedrock-mantle` on Chat Completions
- the refusal, finish and usage fields
- egress
- the 20 s timeout

Also note for the human: AWS recommends bedrock-runtime, which serves `us.openai.gpt-5.6-luna` through Converse.
ASSUMPTIONS: none
RISKS: not reviewed: the uncommitted services wiring; the credential fetch, which falls outside the deadline. curl wrote luna.html in /private/tmp/claude-501/-Users-talha-dev-ScholarChain-t1/98259bbd-9679-4d44-a171-290d2c06673c/scratchpad/ (outside the repo).
MANUAL ACTION REQUIRED: human waiver for finding 1
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: orchestrator routes 1 to the human, 2-6 to rag-engineer
