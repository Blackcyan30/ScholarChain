HARNESS: claude-code
MODEL: sonnet (standard tier, effort per .agents/models.json)

STATUS: BLOCKED-ON (items 1, 3 and 4 done; item 2 not adopted)
OWNER: dataset-engineer
WORK ORDER: P03-T5a
FILES CREATED: none
FILES MODIFIED: datasets/dataset-manifest.yaml, datasets/scripts/linkage_keys.py, datasets/scripts/validate_manifest.py, datasets/schemas/linkage-keys.md
COMMANDS RUN: DBLP key scan (python3 -I) on datasets/.work/dblp/dblp-2026-11-01.head-8388608.xml; validate-manifest.sh; selftest-validate-manifest.sh
TEST RESULTS: bash datasets/scripts/selftest-validate-manifest.sh: SELFTEST: PASS (7 cases)
VALIDATION RESULTS:
- bash datasets/scripts/validate-manifest.sh: RESULT: PASS (162 passed, 0 failed)
- Item 1: OpenAlex regex is now `^[WASIPFGT][1-9][0-9]*$` in linkage_keys.py and linkage-keys.md. The manifest work regex is `^W[1-9][0-9]*$`.
- Item 3: every `${SCHOLARCHAIN_RAW_BUCKET}` is now `${RAW_BUCKET}`. Q-INFRA-1 is removed (closed).
- Item 4: each dataset's `snapshot` now has `dataset_id`, `label` and `core_id`.
  - dblp: `snapshot:dblp:2026-11-01`
  - openalex: `snapshot:openalex:2026-10-14`
  - crossref: `snapshot:crossref:public-data-file-2026-03`
  - orcid: `snapshot:orcid:ORCID_2026_10`
  - The validator requires those fields, checks both core patterns, requires dataset_id to equal the datasets key, and checks that core_id is composed from the two.
- Item 2 scan (8 MiB prefix): 85,637 keys. The minimum segment count is 2. Outside `[A-Za-z0-9-]` only `/` appears.
- 9 keys break core's `{2,}` rule (fewer than 3 segments):
  - ms/Klaas2007, ms/Ley2006, ms/Yurek97, ms/Hoffmann2008, ms/Vollmer2006, ms/Brown92 (`<mastersthesis>`)
  - dblpnote/neverpublished, dblpnote/error, dblpnote/ellipsis (`<article publtype="informal">`)
- I did not change the DBLP regex.
ASSUMPTIONS: The crossref label is the existing snapshot id minus its prefix.
RISKS: The scan covers only the 8 MiB prefix. DBLP person key remains UNVERIFIED.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: domain-engineer
BLOCKED-ON EVIDENCE: The keys listed above are 2-segment real DBLP record keys, which `^[a-z]+(/[^\s/]+){2,}$` rejects. Core must either accept 2 segments or state that these records are dropped, with `dblpnote/` treated like `homepages/`.
NEXT GATE: domain-engineer decision on the DBLP key rule, then dataset-engineer aligns the regex.