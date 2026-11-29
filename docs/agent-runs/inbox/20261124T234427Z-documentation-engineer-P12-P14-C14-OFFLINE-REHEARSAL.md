HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: documentation-engineer
WORK ORDER: P12-P14-C14-OFFLINE-REHEARSAL
FILES CREATED:
- `docs/agent-runs/phase-12/runtime-retirement-c14-checkpoint.md`.
- `docs/agent-runs/phase-13/offline-release-rehearsal.md`.
- `docs/agent-runs/phase-13/output-offline-release-rehearsal.txt` and this report.
FILES MODIFIED:
- `STATUS.md`, active Track 1 checkpoint only.
- `README.md`, `reports/final-report.md` and `docs/agent-runs/phase-14/offline-handoff.md`.
COMMANDS RUN: Scoped Git and Python checks, wrapper help, Docker image inspection,
archive verification, experiment validator tests and the local sample receiver.
TEST RESULTS:
- `python3 -B -m unittest discover -s experiments/phase15-course`: nine passed.
- `tests/integration/known_answer_sample.py` with the retained v4 source, pinned Java
  and exact local JAR exited 0, returning all eight evidence IDs and seven coauthors.
VALIDATION RESULTS:
- `bash scripts/archive-evidence.sh verify` with the original exact manifest SHA-256
  exited 0, and a Python check independently matched all four JAR hashes and sizes.
- Python checked the captured output and 86 repository links with the root-owned
  Phase 13 prompt included in the bundle.
- Scoped `git diff --check` and Markdown formatting passed.
  Both C14 blocks, Track 2 and the historical text remain verbatim.
ASSUMPTIONS: none.
RISKS: The later provider validation, automatic retirement and live proof are open.
MANUAL ACTION REQUIRED: none for this documentation checkpoint.
BLOCKED-ON OWNER: none.
BLOCKED-ON EVIDENCE: none for documentation.
NEXT GATE: Independent checkpoint review.
