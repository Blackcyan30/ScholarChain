HARNESS: claude-code
MODEL: claude-sonnet-5-5 (standard tier, default effort)

STATUS: COMPLETE
OWNER: dataset-engineer
WORK ORDER: P04-T3 (docs/agent-runs/phase-04/prompt.md, group 4A)
FILES CREATED: tests/module-unit/datasets/test_linkage_keys.py
FILES MODIFIED: datasets/dataset-manifest.yaml, datasets/scripts/linkage_keys.py
COMMANDS RUN: python3 -I tests/module-unit/datasets/test_linkage_keys.py; datasets/scripts/validate-manifest.sh; datasets/scripts/selftest-validate-manifest.sh; bash -n datasets/scripts/*.sh
TEST RESULTS:
- python3 -I tests/module-unit/datasets/test_linkage_keys.py - pass (10 tests OK)
- sbt not run (build-engineer holds sbt)
VALIDATION RESULTS:
- validate-manifest.sh - PASS (183 passed, 0 failed)
- selftest-validate-manifest.sh - PASS (15 cases)
- bash -n datasets/scripts/*.sh - pass
- Key rules: manifest and linkage_keys.py DBLP regex ^(?!homepages/)[a-z]+(/[^\s/]+)+$ and OpenAlex ^[WASIPFGT][1-9][0-9]*$ (leading zero rejected, not stripped) match core; no change needed.
- Item 1: no line-count check exists anywhere; only fetch-openalex.sh size check against content_length. Manifest integrity.method now says so and that record_count is the publisher's unverified figure.
- Item 2: prefix folds now ASCII-only (_fold, _upper_first), matching core startsWithAsciiCi/asciiUpper. str.lower/upper previously let U+212A, U+017F, U+0131 and U+0130 match ASCII prefixes or letters. DOI fold was already ASCII-only.
ASSUMPTIONS: Core also accepts https://dblp.org/rec/ URLs and arXiv; the Python script stays bare-key only (it is a sample-time checker), left as is.
RISKS: none
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: P04-T4 cross-language test (test-engineer) can use linkage_keys.py as is.
