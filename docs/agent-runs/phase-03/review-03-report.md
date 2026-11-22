HARNESS: claude-code
MODEL: claude-opus-5-5, effort high (high-tier default)

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P03-T11c
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: selftest-validate-manifest.sh; prefix_stats.py; sbt validateDatasets; sbt check; jshell against core classpath; python3 -I against linkage_keys.py; bash trap simulation
TEST RESULTS:
- selftest: `SELFTEST: PASS (13 cases)`
- validateDatasets: `RESULT: PASS (183 passed, 0 failed)`
- sbt check: `Passed: Total 314, Failed 0`, markTestRun touched
VALIDATION RESULTS: REQUEST_CHANGES
- F2 CLOSED: lines 219-224, 388-391 and 683-686 now use the S3 path only (MD5 checked in `cloud_stream` before promotion, then head-object or ls size checks). prefix_stats prints `record keys: 85637`. `http://openalex.org/` is at linkage-keys.md:82. Traps chain `rm -f "$RUN_MARK"`. In my simulation the script's own tmp dir and RUN_MARK were both removed on `die`.
- F5 CLOSED: all 6 listed inputs, plus U+0085/U+202F/U+3000 and `%C2%A0`, give the same result in core and Python.
- N1 MINOR, ExternalIds.scala:22,74,113,152: `regionMatches(true,...)` folds non-ASCII case, which contradicts line 14 ("ASCII case-insensitive"). `https://do\u0131.org/10.1234/ab`, `https://orc\u0131d.org/0000-0002-1825-0097` and `http\u017F://doi.org/...` are accepted (Right) by core and rejected by Python. Core then accepts a malformed host as an ID. Owner: domain-engineer.
- N2 MINOR, dataset-manifest.yaml:542-543: `gzip -t <dir>/*/*.jsonl.gz` checks files that are already gone, because fetch-crossref.sh:78 deletes the scratch dir on exit after the sync. Owner: dataset-engineer.
- N3 MINOR, dataset-manifest.yaml:390: the claim "fetch-openalex.sh --full checks this per part" is not backed by code. It passes MD5 `-`, and `--expected-size` only sizes the multipart upload, it checks nothing. Owner: dataset-engineer.
ASSUMPTIONS: MINOR findings block approval, as they did in earlier rounds.
RISKS: I reviewed only F2 and F5. I did not run the cloud paths. The rest of the diff and the control plane are not reviewed.
MANUAL ACTION REQUIRED: the human decides whether to fix or defer N1-N3 (round 3 limit).
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: human decision on N1-N3