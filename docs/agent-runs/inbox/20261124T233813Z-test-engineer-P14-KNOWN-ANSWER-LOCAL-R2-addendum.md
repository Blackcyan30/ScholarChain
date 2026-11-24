HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: test-engineer
WORK ORDER: P14-KNOWN-ANSWER-LOCAL, C22 R2
FILES CREATED: This addendum to
`20261124T232450Z-test-engineer-P14-KNOWN-ANSWER-LOCAL.md`.
FILES MODIFIED: `tests/integration/known_answer_sample.py`.
COMMANDS RUN: Original receiver CLI on retained v4 and exact 6bca8e service JAR,
inline `python3 -B` loopback response mutations, and whitespace scan.
TEST RESULTS: The compound red replay was accepted by R1. R2 positive replay
exited 0 with eight verified claims and all citations retrieved in both roles.
A second positive accepted explicit null snapshot and prompt provenance.
Six isolated probes rejected contradictory structured count 99, invented row
snapshot, invented prompt version, an extra provenance key, a foreign explain
query ID, and the wrong 1900-2000 explain window.
VALIDATION RESULTS: The public answer cannot introduce a competing structured
ranking. All metric provenance matches the sealed row plus the public schema
version, with null and absent equivalent for unset snapshot and prompt version.
Explain response and plan identify the same query and exact 1989-2026 scope.
Whitespace scan passed.
ASSUMPTIONS: This graph-only sample publishes the ranking in verified claims
and has an empty structured researcher array.
RISKS: Loopback only. No AWS, sbt or second producer replay.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Fresh scoped re-review of the harness.
