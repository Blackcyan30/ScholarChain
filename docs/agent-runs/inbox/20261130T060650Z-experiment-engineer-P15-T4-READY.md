HARNESS: claude-code
MODEL: claude-opus-5-5, effort per the work order (standard-tier role)

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-T4-READY
FILES CREATED:
- docs/agent-runs/inbox/20261130T060650Z-experiment-engineer-P15-T4-READY-assessment.md
- docs/agent-runs/inbox/20261130T060518Z-experiment-engineer-P15-T4-READY-assessment.md
  (superseded: same findings, lines over 90 characters; create-only, so not rewritten)
FILES MODIFIED: none
COMMANDS RUN:
- `python3 -B experiments/phase15-course/validate_drafts.py`
TEST RESULTS:
- `python3 -B experiments/phase15-course/validate_drafts.py` - pass: "Validated 7 DRAFT
  manifests, dataset, benchmark, cohort and generator pins, spec lines, and workload
  bounds."
VALIDATION RESULTS: none (no run; read-only assessment)
ASSUMPTIONS:
- The researcher count for 102,000 works is an estimate; only the Spark run measures it.
- Times follow the P14-T18 option 1 table with no refusals.
RISKS:
- B1: `S3NeptuneArtifactVerifier` caps typed graph rows at 100,000, so the loader
  refuses the integrated publication and both live smokes fail (storage-engineer).
- B2: the Spark export has no document cap, and the ingestion sends every shard, so
  about 10,000 chunks inside 4 h at 60 rpm is not assured (spark- or infra-engineer).
- F after the ingestion writes `[0, 0]`; run F first.
- Unattended: an expired session or DLQ ends the ingestion early, and nothing retires
  NAT, Neptune and the ALB (about $0.41 an hour) until the human returns.
- D, E and F fit only if the human is back by about 11:45 CST.
MANUAL ACTION REQUIRED: choose option 1 or 2 with B1 and B2 in view, before B''.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: option choice; S4-B plan, about 01:40 CST
