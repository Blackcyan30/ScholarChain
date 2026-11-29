HARNESS: claude-code
MODEL: claude-opus-5-5 (opus, high)

**Verdict: REQUEST_CHANGES.** The rag code is sound, but the fix for finding 5 never takes effect in the deployed service.

**Findings 2-6**
- **2 CLOSED.** `reasoning_content` and `reasoning` are ignored at the message, choice and top level, string or not (`MantleAnswerModelSuite` lines 185-212).
- **3 CLOSED.** The test now asserts that `untrustedExcerpt` equals the planted text and sits only in the user message.
- **4 CLOSED.** Limits 1 and 8192 are accepted, and so is a body of exactly the response limit; one byte more is rejected.
- **5 OPEN in production, closed in the adapter.**
  - When `SCHOLARCHAIN_MANTLE_REASONING_EFFORT` is unset (Terraform's default, `runtime.tf:64`), `ServiceConfig.scala:249` returns `None`, and `AnswerModels.scala:45` passes that `None` straight through.
  - So the field is omitted, the new `low` default never runs, and the addendum's "absent env means low" is false.
  - If Mantle rejects the field, the call fails cleanly as `Rejected` (400) and the query abstains.
  - Leaving the env var unset turns the field off today, but only because the wiring ignores the new default. Wired the way the addendum says, nothing could turn it off: `none` still sends the field.
  - Fix: add an explicit config value that omits the field. Owners: service-engineer, plus infra-engineer, because the Terraform list allows neither `none` nor an omit value.
- **6 CLOSED.** The policy agrees with the AWS page, which I fetched: `Resource "*"` with a `bedrock-mantle:Model` condition. The addendum's "no AWS page shows `*`" is wrong.

**Regression (MINOR, rag-engineer):** a truncated call bills up to 2048 output tokens, but `MantleAnswerModel.scala:346` returns a failure that carries no usage, so the audit now records none.

Probes that held: a refusal combined with `length`, a reply missing its finish reason, and the semaphore release on failure.

Deferred: `minimal` is accepted but not documented for Luna.

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P14-FALLBACK-RAG-R1
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: git status/diff; grep of the rag, services and Terraform files; read the JUnit XML; curl of the AWS page bedrock-managed-agents-openai-security.html
TEST RESULTS: MantleAnswerModelSuite.xml tests=25 failures=0 errors=0; GroundedAnswerSuite.xml tests=33 failures=0 errors=0
VALIDATION RESULTS: REQUEST_CHANGES (finding 5 open in production; one MINOR regression)
ASSUMPTIONS: none
RISKS: I did not run the services tests.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: orchestrator routes finding 5 to service-engineer and infra-engineer, and the regression to rag-engineer
