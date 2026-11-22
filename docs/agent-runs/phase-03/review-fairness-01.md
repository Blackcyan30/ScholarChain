HARNESS: claude-code
MODEL: claude-opus-5-5, high tier (role default)

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P03-T9r
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: `sbt -batch "contractTests/testOnly ...RejectionContractSuite ...WireContractSuite"`; `sbt core/console` uPickle Long probe
TEST RESULTS: contractTests testOnly: `Failed: Total 255, Failed 11, Passed 244`. These are the same 11 failures, now reproduced.
VALIDATION RESULTS: REQUEST_CHANGES

| # | Input | Verdict |
|---|---|---|
| 1-3 | null position, matchConfidence, abstained | FAIR (MODULE.md:229 null rule; spec Phase 3 "nullability") |
| 4-7 | 2019.5, 2^31, 0.5, 1.5 | FAIR (silent truncation or clamping changes the value of a documented Int or Long) |
| 8-10 | "2019", "1", "false" | SPEC UNCLEAR |
| 11 | integer 2^53+1 | FAIR (a Long field read as a neighbouring value is data corruption) |

SPEC UNCLEAR, 8-10: Phase 3 "Why" names "JSON representation", but neither the spec nor MODULE.md "Schema versions" says whether strings may stand in for numbers. uPickle itself writes a Long above 2^53 as a string. I saw `write(9007199254740993L)` give `"9007199254740993"`. If every string were rejected, the big-Long round trip at WireContractSuite:117 would break. The human has to pick a rule. My suggestion: a JSON integer up to 2^53, and a decimal string only above that.

Repair brief for domain-engineer (1-7, 11):
- Cause, 1-3: uPickle's primitive readers turn a null into 0, 0.0 or false. `Wire.firstNull` (Wire.scala:99-117) only sees reference nulls. A null Long and a null teamSize are rejected today only because a validator happens to catch them.
- Cause, 4-7: uPickle's Int and Long readers truncate or clamp floats.
- Cause, 11: `Wire.parse` (Wire.scala:147) and `fromJson` go through `ujson.Value`, which holds numbers as Double. `read[Long]` straight from the text is exact.
- Fix: a project uPickle Api with strict Int, Long, Double and Boolean readers, used by every `derives ReadWriter` in Records.scala. Also reject a JSON-number Long whose magnitude is at or above 2^53.
- Could break: the big-Long round trip; `Option[Int]` null must still read as None; values in `features: Map[String, Double]`; the Instant and WireEnum readers; the envelope's `schemaVersion`; the frozen fixtures.
- Must stay green: all of WireContractSuite, RejectionContractSuite, StableIdContractSuite, ConfigContractSuite, and the 82 core unit tests.

MODULE.md gaps for documentation-engineer:
- Enum Scala case names differ from their wire names (`SourceType.Dblp` is "DBLP", Enums.scala:33).
- `ResolvedConfig.origins` holds the environment variable name for an override and the file origin otherwise (ConfigLoader.scala:184).
- Provenance needs a non-blank policyVersion or promptVersion (Validation.scala:149).
- The number representation rule, once the human decides it.

ASSUMPTIONS: The cause of 8-10 (uPickle's lenient string parsing) is inferred from the observed results, not read in the uPickle source.
RISKS: I did not review StableIdContractSuite, ConfigContractSuite, ContractSupport, the validators beyond the provenance rule, or the full core diff.
MANUAL ACTION REQUIRED: Human ruling on the number and boolean representation rule (8-10).
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: The orchestrator routes the repair brief to domain-engineer, the gaps to documentation-engineer and 8-10 to the human. Then a re-review of the diff.