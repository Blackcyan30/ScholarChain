HARNESS: claude-code
MODEL: claude-opus-5-5, code-reviewer tier default (fresh context)

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P03-T11b, re-review round 2
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: `bash datasets/scripts/selftest-validate-manifest.sh`; `sbt validateDatasets`; `sbt check`; a direct `enforce_local_cap` repro in the scratchpad; `prefix_stats.py`; jshell (core classes) and Python run on the same normalizer inputs
TEST RESULTS:
- selftest: `SELFTEST: PASS (13 cases)`
- `sbt validateDatasets`: `RESULT: PASS (183 passed, 0 failed)`
- `sbt check`: `Passed: Total 314, Failed 0`, `[success]`
VALIDATION RESULTS: REQUEST_CHANGES
1. CLOSED: kept a pre-existing file and a 200 MiB pre-existing file. Deleted only the new over-cap files. Directories kept.
2. OPEN, MINOR, `dataset-manifest.yaml:220-221,388,681`: the `--full` lines are fixed. But `gzip -t dblp-2026-11-01.xml.gz` and `tar -tzf ORCID_...` act on local files that `--full` never writes (it streams to S3), so they fail with "No such file". Owner: dataset-engineer.
3. CLOSED: uses a staging key, `wait "$pid"`, and the staging object is removed on mismatch. Selftest covers it.
4. CLOSED: regex `^A[1-9][0-9]*$`, plus a vector test.
5. CLOSED: core and Python now agree on all three inputs. New MINOR, `linkage_keys.py:27,43,85` against `ExternalIds.scala:33,72,103`:
   - `10.1234/ab `: core gives `10.1234/ab `, Python gives `10.1234/ab`.
   - `10.1234/a b`: core accepts, Python rejects.
   - `https://orcid.org/ 0000-0002-1825-0097`: core accepts, Python rejects.
   The cause is Java `\S`/`trim` being ASCII-only, against Python's Unicode `\S`/`strip`. Impact: one DOI can get different stable IDs. Owners: domain-engineer or dataset-engineer (the orchestrator picks the side). Also `linkage-keys.md:82` omits `http://openalex.org/`.
6. CLOSED: lines 14-16 match the code.
7. CLOSED: no 96 MiB claims are left. The output of `prefix_stats.py` matches 116,941/234,919, 42,141 and 3,788/83,373. Nit: "85,636 records" (`manifest:139`) is not printed by the command, which prints 85,637.
ASSUMPTIONS: the files are untracked, so `git diff 3c00e13` was empty. I reviewed the current files instead.
RISKS: not reviewed: `samples.py`, `fetch-*.sh` outside the cap and stream paths, `dblp.md`. A killed job leaves `*.staging` objects under the raw prefix. `RUN_MARK` temp files are never removed.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: dataset-engineer and domain-engineer repair, then round 3 limited to findings 2 and 5