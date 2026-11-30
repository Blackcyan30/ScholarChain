HARNESS: claude-code
MODEL: Sonnet 5.5 (work order default effort)

STATUS: COMPLETE
OWNER: documentation-engineer
WORK ORDER: P15-T46, demo-script A10 and A21 with p15-spark-100k-2 evidence
FILES CREATED: none
FILES MODIFIED: docs/demo-script.md (A10 and A21 only); Obsidian copy refreshed
COMMANDS RUN: reads of the S2 report, steps.json, cluster-summary.json, s3-graph files,
s3-listing.txt, the S and T24 reports; python edit of the two sections; awk line check;
git show --stat 76b58b1; cp and cmp to the Obsidian note
TEST RESULTS: none (docs only, no sbt)
VALIDATION RESULTS:
- cp then cmp of docs/demo-script.md against the Obsidian note - PASS, cmp exit 0
- em dash count in docs/demo-script.md - 0
- lines over 90 chars: 5; table rows and code-block commands only (several are old ones)
ASSUMPTIONS: the step Name, executors, timeline and counters were read from raw files.
RISKS: the cap fix "commit Z" had no hash given and none exists in git log, so A10
says "not yet made, hash to add"; fill it in once committed. The 4 MiB cap came from the
work order, not from a file I read. The A10 python one-liner and the A21 git show
command were not replayed in full (git show was). Phase 14 example kept as the optional
second example, its commands unchanged from the old text.
MANUAL ACTION REQUIRED: add the cap-fix commit hash to A10 when it exists.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: none
