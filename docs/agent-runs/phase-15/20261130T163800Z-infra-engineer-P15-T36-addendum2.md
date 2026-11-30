HARNESS: claude-code
MODEL: claude-opus-5-5, effort per work order

Addendum 2 to `20261130T163000Z-infra-engineer-P15-T36.md` (option 1 taken).

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P15-T36, option 1 (runtime_stop_at 22:00Z, ingestion workflowSeconds 6600)
FILES CREATED: none
FILES MODIFIED: none (B has no runtime; the value goes in the release tfvars at Y)
COMMANDS RUN: none
TEST RESULTS: none
VALIDATION RESULTS:
- runtime_stop_at 22:00Z is not a B variable: B carries no runtime component.
  It goes into the release file at Y; the B plan is unchanged.
- Rules hold: latest ingestion launch 13:20 CST (16:00 - 110 - 5 - 45 min); E by 14:40,
  D by 14:25; loader by 13:57; retire plan started by 13:55; release plan between 08:00 and 14:00.
- One Region down: 2 x 52 = 104 rpm. 10,500 chunks take about 101 min plus the 7 to 12 min ramp,
  108 to 113 min, at or just over the 110 min cap. 10,000 (the minimum) take about 96 + ramp,
  103 to 108 min, which just fits.
  So the claim holds only for the 10,000 floor and only if the worker drops the failed Region
  at once.
ASSUMPTIONS: The worker re-spreads calls across the two remaining Regions without delay (storage P15-T31).
RISKS: With a lost Region and 10,500 chunks, the run may end at about 10,000 to 10,400 vectors, or
hit the cap.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: "A applied", then the B plan.
