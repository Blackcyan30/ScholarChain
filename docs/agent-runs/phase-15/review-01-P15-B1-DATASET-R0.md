HARNESS: claude-code
MODEL: opus (claude-opus-5-5), effort high

I recommend REQUEST_CHANGES. The producer itself is correct and deterministic on the sample and on synthetic streams. Two MAJOR findings block it: the 100,000-work bound has no margin, and the shell script has no test.

| Req | Verdict | Why |
|---|---|---|
| D1 | FAIL | No margin over the 100,000 floor (F1). |
| D2 | PASS | Two runs, plain and gzip, give the same sha256, `60070d17...`, equal to the committed sample. |
| D3 | PASS | Streams with early exit. Truncated XML and truncated gzip drop the last record. Output parses. DOCTYPE and entities are kept verbatim, which fits the Hadoop parser (it skips the DOCTYPE, resolves entities from its own table, needs plain XML). |
| D4 | PASS (F4) | Exactly the nine fields, in order, with the right values. |
| D5 | PASS (F3, F5) | Strict mode comes from `common.sh`. `PIPESTATUS` handling is correct: my simulated pipeline gave reader 1 (broken pipe), producer 0, sink 0. |
| D6 | FAIL | `fetch-dblp-subset.sh` has no test (F2). |

Findings, all NEW, all owned by dataset-engineer:

- **F1 MAJOR** `datasets/scripts/dblp_subset.py:37`, `datasets/dataset-manifest.yaml:154`
  - Input: one work whose `<title>?</title>` normalizes to empty is counted as a work. `DblpExtractor.scala` then rejects it as MissingRequiredField, so only 99,999 works are accepted, under the floor of spec line 461.
  - Hadoop also rejects for parse errors or unknown entities, a missing or invalid key, an empty author name, a failed WorkRecord check and duplicate keys.
  - The only observed reject rate is 0 of 24, on the sample.
  - Fix brief: add a recorded margin, plus a gate after Hadoop that ACCEPTED_RECORDS is at least 100,000. This conflicts with `maximum_dblp_works=100000` in `experiments/phase15-course/validate_drafts.py:55`, so experiment-engineer needs to agree, routed by you.
- **F2 MAJOR** `datasets/scripts/fetch-dblp-subset.sh:71-85`
  - `grep -rl fetch-dblp-subset tests scripts/tests` finds nothing.
  - So the refusals, the ignored reader exit, removal of the staging object and the manifest-last order are all unverified.
  - These can be tested offline with stub `curl` and `aws` commands on PATH.
- **F3 MINOR** `fetch-dblp-subset.sh:13,86`
  - The script claims the XML is "complete and verified", but nothing checks the upload.
  - `head-object` cannot show a whole-file sha256.
- **F4 MINOR** `fetch-dblp-subset.sh:28,42`
  - Any https URL is accepted, but the label and key stay `2026-11-01`.
  - An s3:// copy is never checked against the pinned release.
- **F5 MINOR** `fetch-dblp-subset.sh:69`
  - curl has no `--speed-limit` or `--max-time`, so a stalled stream hangs a job that costs money.
  - Also, line 63 (`:=`) needs Python 3.8 or newer.
- **F6 MINOR** `dataset-manifest.yaml:232` and `fetch-dblp-subset.sh:78`
  - The manifest says "reject fewer works", which is wrong, and the reject causes it names are incomplete.
  - The comment's "aws s3 cp (141)" is wrong, because the upload is the last stage.
- **F7 MINOR** `test_dblp_subset.py:148`: no test asserts the sample comes back byte for byte.

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P15-B1-DATASET
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: unittest, validate-manifest.sh, bash -n, offline producer probes in scratchpad
TEST RESULTS: python3 -B -m unittest discover -s tests/module-unit/datasets - OK (32 tests)
VALIDATION RESULTS: REQUEST_CHANGES. F1, F2 MAJOR; F3 to F7 MINOR. bash datasets/scripts/validate-manifest.sh - PASS (183 passed, 0 failed). bash -n fetch-dblp-subset.sh - PASS
ASSUMPTIONS: `datasets/validate-manifest.sh` does not exist; I ran `datasets/scripts/validate-manifest.sh`
RISKS: Not reviewed: no cloud or real-stream run, and the Hadoop input path. If the input is the whole bound prefix, Hadoop would also read `.manifest.json` and `.staging`.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: dataset-engineer repair, then re-review
