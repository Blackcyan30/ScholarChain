HARNESS: claude-code
MODEL: claude-opus-5-5, effort per work order

Addendum to `20261130T163000Z-infra-engineer-P15-T36.md` (window recheck for STOP 22:00Z and
ingestion workflowSeconds 9000). B is still not planned; I am waiting for "A applied".

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P15-T36, the coordinator's window decision
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none beyond the reads in the original report
TEST RESULTS: none
VALIDATION RESULTS:
- No rule refuses runtime_stop_at 2026-11-30T22:00:00Z (16:00 CST). The arithmetic changes the slip room:
  - Ingestion: launch + 9000 s + 5 min + 45 min <= STOP (`course_window.py:255-258`,
    `WINDOW_MARGIN` and `RECORDING_WINDOW` at :59, :62). That is 200 min, so the latest launch
    is 12:40 CST, not about 13:20: 15 min of slip after 12:25.
  - E (30 min): latest launch 14:40 CST. D (45 min): latest launch 14:25 CST.
  - Loader: at least 3 min before launch_by, so by 13:57 CST. Its lease ends 20:15Z, and
    STOP >= launch_by + 15 min holds.
  - Release plan: at or after 08:00 CST (STOP - 8 h) and before 14:00; 12:15 fits.
  - Retire plan: after the last apply (release and loader, about 12:25) and started by 13:55 CST.
    The hard limit is plan start before 20:00:00Z.
  - Capture: `<B2-TIME> < 20:00Z <= 22:00Z`, under 24 h. The teardown captures and starts
    once now > 22:00Z and RECORDING-DONE-UTC has passed, so about 16:00.
  - C at X: launch_by is within plan + 8 h for any C plan after 12:00Z; the Spark run
    p15-spark-100k-2 must start before 14:00 CST.
- For a 13:20 latest ingestion launch, pick one (both are legal):
  - Keep STOP 22:00Z and set workflowSeconds to 6600 (110 min, about 30 min over the 72 to 80
    min estimate).
  - Keep 9000 and set STOP to 2026-11-30T22:40:00Z (teardown about 16:40 to 17:25).
ASSUMPTIONS: D and E use their mode maxima (45 and 30 min); shorter signed limits allow later launches.
RISKS: With 9000 and 22:00Z, a Spark or release slip past 12:40 refuses the ingestion launch until a
new release plan with a later STOP.
MANUAL ACTION REQUIRED: choose workflowSeconds 6600 or STOP 22:40Z if 13:20 slip room is wanted.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: "A applied", then the B plan.
