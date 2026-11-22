HARNESS: claude-code
MODEL: sonnet (per work order)
STATUS: COMPLETE
OWNER: domain-engineer
WORK ORDER: P03-T9d black-box loop, repair round 1
FILES CREATED: modules/core/src/main/scala/scholarchain/core/wire/StrictJson.scala; tests/module-unit/core/scholarchain/core/wire/StrictJsonSuite.scala
FILES MODIFIED: modules/core/.../model/Records.scala and model/Enums.scala (import StrictJson ReadWriter); wire/Wire.scala (same import); tests/module-unit/core/.../wire/WireSuite.scala (the old "Long beyond 2^53 round trips" test now asserts the strict rule: 2^53-1 round-trips, larger throws on write and toJson)
COMMANDS RUN: source toolchain/env.sh; sbt fmt check (3 runs in total)
TEST RESULTS:
- core unit tests (incl. 6 new StrictJsonSuite): Total 88, Failed 0
- contract tests: Total 314, Failed 0 (Wire 96, Rejection 161, StableId 36, Config 21)
VALIDATION RESULTS: all 11 earlier failures pass. No fixture or tests/contracts edits. Option[Int] null reads as None, Map[String, Double], Instant, WireEnum and the envelope schemaVersion are unaffected; golden fixtures green.
ASSUMPTIONS: A Long of magnitude 2^53 or more cannot reach the reader through ujson.Value unchanged. A Double rounds up to at least 2^53, so the magnitude check rejects it. Reads of raw text (not via ujson.Value) parse plain digits exactly.
RISKS: Double writer also throws for NaN or Infinity (stricter than asked). Failures from the readers surface as upickle Abort. Note for MODULE.md: every record ReadWriter now comes from the new object StrictJson, not upickle.default.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: re-review by code-reviewer
Public API change: new `scholarchain.core.wire.StrictJson` (a uPickle Api object; MaxSafeLong, strict Int/Long/Double/Boolean readers, Long/Double writers). Downstream code that derives or uses ReadWriter for core records must import it from there, not from upickle.default.