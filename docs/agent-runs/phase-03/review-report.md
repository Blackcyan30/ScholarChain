HARNESS: claude-code
MODEL: claude-opus-5-5, high tier (role default)

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P03-T11
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: `source toolchain/env.sh && sbt check`; `sbt validateDatasets`; `bash datasets/scripts/selftest-validate-manifest.sh`; `validate-agent-files.sh`; `render.sh --check`; `routing-suite.sh`. I also sent read-only `curl` requests to the DBLP/DROPS, OpenAlex, Crossref, academictorrents, figshare and ORCID policy URLs. For the cap demo I called `enforce_local_cap` on a scratch directory.
TEST RESULTS:
- `sbt check` - Passed 88/88 core and 314/314 contract tests, `[success]`
- `sbt validateDatasets` - `RESULT: PASS (179 passed, 0 failed)`
- `bash datasets/scripts/selftest-validate-manifest.sh` - `SELFTEST: PASS (10 cases)`
VALIDATION RESULTS: REQUEST_CHANGES
Every gate item holds. All 20 records carry a Provenance; RunManifest is the anchor and has none by design. Samples total 552K.
No license, date or checksum was invented. Each of these matched its cited source:
- DBLP: size 1116142729, both MD5s, DTD SHA-256 equal to the sample's, CC0 statement, publication date 2026-11-01.
- OpenAlex: manifest SHA-256, date, counts and sizes, CC0.
- Crossref: torrent SHA-256, infohash, 35909 files totalling 223053729528 bytes, creation date, blog facts, licensing quote, DOI target.
- ORCID: all 12 MD5s and sizes, DOI, dates, CC0.
The config loader and base config hold no hard-coded values. All changed files are in their owners' territories. The control plane is consistent and keeps every security floor.
1. MAJOR, `datasets/scripts/common.sh:67-75`, dataset-engineer. If the output directory holds more than 100 MiB in total, including files already there, `enforce_local_cap` runs `rm -rf` on the whole directory.
   - Input: `fetch-dblp.sh --sample --out ~/Downloads` (line 83), or `SCHOLARCHAIN_DATASET_WORK=~/data make-samples.sh --run` (line 55).
   - I reproduced it on a scratch directory: a pre-existing notes file was deleted along with everything else.
   - Fix: count and delete only the files the run wrote.
2. MINOR, `datasets/dataset-manifest.yaml:113-114, 215, 218, 383, 605-606, 676`, dataset-engineer. The corpus commands call `--full --out <dir>`, which every script refuses (`fetch-dblp.sh:87`). The manifest also says `--full` writes a `.sha256` file, but `cloud_stream` never writes one.
3. MINOR, `common.sh:58-63`, dataset-engineer. On an MD5 mismatch, `cloud_stream` exits after `aws s3 cp` has already written the object, so a corrupt release stays in the raw prefix. The MD5 is also read from a process substitution that the script never waits for.
4. MINOR, `dataset-manifest.yaml:344`, dataset-engineer. The `openalex_author` regex `^A[0-9]+$` accepts `A0123`. Core (`ExternalIds.scala:141`) and `linkage-keys.md` reject it.
5. MINOR, `datasets/scripts/linkage_keys.py:44-52, 99`, dataset-engineer. The Python normalizer disagrees with core on these inputs:
   - `https://doi.org/10.1234/a%zz`: Python accepts, core rejects.
   - `https://doi.org/10.1234/abc%0A`: Python returns the DOI with a trailing newline (its `$` matches before `\n`), core rejects.
   - `http://openalex.org/W123`: Python rejects, core accepts.
   - Fix: use `re.fullmatch` and strict percent-decoding.
6. MINOR, `ExternalIds.scala:15`, domain-engineer. The doc comment says no function percent-decodes, but `normalizeDoi` does (line 74).
7. MINOR, `dataset-manifest.yaml:106` against lines 26 and 200-204, dataset-engineer. The manifest says only an 8 MiB prefix was read, yet it cites statistics from the first 96 MiB. No recorded command produced that scan.
ASSUMPTIONS: none
RISKS: Not reviewed:
- `samples.py`, `validate_manifest.py`, the fixture generator, and the test suites beyond the pair and window tests.
- `modules/core/MODULE.md`, the phase-03 records, and the toolchain checksums.
- The ORCID sample pruning, beyond the validator's grep.
- The `.agents/**` role diffs, beyond the consistency checks.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: a repair loop on findings 1-7 (dataset-engineer, domain-engineer), then a re-review of that diff only.