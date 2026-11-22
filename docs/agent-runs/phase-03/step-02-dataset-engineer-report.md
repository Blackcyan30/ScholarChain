<!-- captured by .claude/hooks/capture-report.sh: agent=dataset-engineer agent_id=a21f0961414894dc4 harness=claude-code captured=2026-11-21T04:43:47Z -->
HARNESS: claude-code
MODEL: opus, effort high (the work order raised it from the standard tier)

STATUS: COMPLETE
OWNER: dataset-engineer
WORK ORDER: P03-T2 (phase 03, task group A). Deliver the dataset manifest (DBLP plus DTD and three or more enrichments), bounded dry-run-by-default scripts, legal samples, schema notes and a validation command anyone can run.

FILES CREATED:
- /Users/talha/dev/ScholarChain/datasets/dataset-manifest.yaml
- /Users/talha/dev/ScholarChain/datasets/README.md
- /Users/talha/dev/ScholarChain/datasets/.gitignore (ignores `.work/`, `*.part`, `__pycache__/`)
- /Users/talha/dev/ScholarChain/datasets/scripts/common.sh
- /Users/talha/dev/ScholarChain/datasets/scripts/fetch-dblp.sh
- /Users/talha/dev/ScholarChain/datasets/scripts/fetch-openalex.sh
- /Users/talha/dev/ScholarChain/datasets/scripts/fetch-crossref.sh
- /Users/talha/dev/ScholarChain/datasets/scripts/fetch-orcid.sh
- /Users/talha/dev/ScholarChain/datasets/scripts/make-samples.sh
- /Users/talha/dev/ScholarChain/datasets/scripts/samples.py
- /Users/talha/dev/ScholarChain/datasets/scripts/linkage_keys.py (the normal forms as code)
- /Users/talha/dev/ScholarChain/datasets/scripts/validate_manifest.py
- /Users/talha/dev/ScholarChain/datasets/scripts/validate-manifest.sh
- /Users/talha/dev/ScholarChain/datasets/scripts/selftest-validate-manifest.sh
- /Users/talha/dev/ScholarChain/datasets/scripts/seeds/dblp-keys.txt
- /Users/talha/dev/ScholarChain/datasets/scripts/seeds/orcid-ids.txt
- /Users/talha/dev/ScholarChain/datasets/schemas/linkage-keys.md
- /Users/talha/dev/ScholarChain/datasets/schemas/dblp.md
- /Users/talha/dev/ScholarChain/datasets/schemas/openalex.md
- /Users/talha/dev/ScholarChain/datasets/schemas/crossref.md
- /Users/talha/dev/ScholarChain/datasets/schemas/orcid.md
- Samples, 10 files, 541,978 bytes in total:
  - /Users/talha/dev/ScholarChain/datasets/samples/dblp/dblp-sample.xml
  - /Users/talha/dev/ScholarChain/datasets/samples/dblp/dblp-2023-06-28.dtd
  - /Users/talha/dev/ScholarChain/datasets/samples/crossref/crossref-works.jsonl
  - /Users/talha/dev/ScholarChain/datasets/samples/openalex/openalex-works.jsonl
  - /Users/talha/dev/ScholarChain/datasets/samples/openalex/openalex-authors.jsonl
  - /Users/talha/dev/ScholarChain/datasets/samples/orcid/0000-0001-7348-5625.xml
  - /Users/talha/dev/ScholarChain/datasets/samples/orcid/0000-0002-0564-5719.xml
  - /Users/talha/dev/ScholarChain/datasets/samples/orcid/0000-0001-8274-9688.xml
  - /Users/talha/dev/ScholarChain/datasets/samples/linkage/crosswalk-works.tsv
  - /Users/talha/dev/ScholarChain/datasets/samples/linkage/crosswalk-authors.tsv

FILES MODIFIED:
- Deleted the tracked placeholders `datasets/samples/.gitkeep`, `datasets/schemas/.gitkeep` and `datasets/scripts/.gitkeep`, because those folders now have content.
- Nothing outside `datasets/` was touched.

COMMANDS RUN (all outputs observed):
- `bash datasets/scripts/fetch-dblp.sh` (dry run, exit 0):
  ```
  DRY RUN: nothing is downloaded. Pass --sample or --full to fetch.
  DBLP monthly release 2026-11-01 (DOI 10.4230/dblp.xml.2026-11-01, CC0 1.0)
    release  https://drops.dagstuhl.de/storage/artifacts/dblp/xml/2026/dblp-2026-11-01.xml.gz
             1116142729 bytes (1.04 GiB), md5 18ad5db59592406ec74289975c4b44cb
    dtd      https://drops.dagstuhl.de/storage/artifacts/dblp/xml/2023/dblp-2023-06-28.dtd
             13134 bytes (12.83 KiB), md5 96e4283e71886dec2173718957293648
    --sample would fetch: DTD plus the first 8388608 bytes (8.00 MiB) of the release
    --full would fetch:   1.04 GiB in total
  ```
- `bash datasets/scripts/fetch-openalex.sh` (dry run, exit 0):
  ```
  DRY RUN: nothing is downloaded. Pass --sample or --full --entity E to fetch.
  OpenAlex JSONL snapshot 2026-10-14 (CC0 1.0), whole snapshot 703.63 GiB
    manifest https://openalex.s3.amazonaws.com/data/jsonl/manifest.json (671964 bytes)
    works          464765485 records  1898 parts   628.92 GiB
    authors        101066311 records   517 parts    69.03 GiB
    institutions      143455 records    83 parts   191.16 MiB
    sources           268629 records   136 parts   347.45 MiB
    topics              4516 records     6 parts     6.80 MiB
    --sample would fetch: about 18 single-entity API calls, under 1 MiB in total
  ```
  - That was the run before a text fix. The sample line now reads "1 call per sample DOI + 1 per seed ORCID (24 now)".
- `bash datasets/scripts/fetch-crossref.sh` (dry run, exit 0):
  ```
  DRY RUN: nothing is downloaded. Pass --sample or --full to fetch.
  Crossref public data file 2026-03 (DOI 10.13003/nggf-vt1j)
    torrent  https://academictorrents.com/download/b5ee0e102689b3e67023dd024694c0f5f124646f.torrent (3697773 bytes, sha256 05c50d80d51b5b8f26bbd9b48a2f3de74df4621a978c0fd3b555ec6a00e90f1f)
    payload  35909 files, 223053729528 bytes (207.73 GiB), infohash b5ee0e102689b3e67023dd024694c0f5f124646f
  ```
  - The sample line now reads "1 REST call per sample DOI (21 with the current seeds)". It said 15 before the same text fix.
- `bash datasets/scripts/fetch-orcid.sh` (dry run, exit 0):
  - It lists 12 archives with their sizes and MD5s, for example `ORCID_2026_10_summaries.tar.gz 53.36 GiB md5 a55a16fe0b292bda03cc6016546c8984`.
  - It ends with `--full would fetch: 270.98 GiB (290958772512 bytes)`.
- `bash datasets/scripts/make-samples.sh` (dry run):
  - Prints the seeds (17 DBLP keys, 3 ORCID iDs) and the plan: an 8 MiB DBLP range plus the DTD, and one API call per DOI and per ORCID.
  - Then runs all four fetch dry runs. Nothing is fetched.
- `--check-remote` on all four scripts. These are small fetches only: HEAD requests, the 672 KB OpenAlex manifest, the 3.5 MiB torrent metainfo and the figshare JSON. Live values match the manifest:
  - DBLP: release 1116142729 bytes, DTD 13134 bytes.
  - OpenAlex: manifest sha256 2b3d611b…453f, date 2026-10-14.
  - Crossref: torrent metainfo sha256 matches.
  - ORCID: figshare reports CC0, 12 files, 290958772512 bytes.
- `bash datasets/scripts/make-samples.sh --run`, the only real fetch:
  - One 8 MiB DBLP range request and the 13 KB DTD.
  - 21 Crossref, 24 OpenAlex and 3 ORCID API calls.
  - A rerun from the cache made 0 fetches and gave byte-identical files.
- `bash -n` on all 8 scripts: all OK, under the macOS bash 3.2.
- `bash datasets/scripts/validate-manifest.sh`: `RESULT: PASS (150 passed, 0 failed)`. It also passes when run from another directory.
- `bash datasets/scripts/selftest-validate-manifest.sh`: `SELFTEST: PASS (7 cases)`. A clean copy passes, and each seeded defect fails as expected:
  - a missing required field
  - changed sample bytes
  - an UNVERIFIED value not listed as unresolved
  - an unlisted sample file
  - a script that no longer matches the manifest
  - an ORCID with a bad check digit
- `xmllint --noout --valid` on the DBLP sample: valid against the DTD.

TEST RESULTS:
- No sbt tests were written. sbt is not available on this Mac, and the work order keeps me inside `datasets/`.
- The validator self-test above serves as the test (7 of 7 pass).

VALIDATION RESULTS: everything below was observed on 2026-11-21 UTC.
- **DBLP (seed)**:
  - Source: the DROPS monthly release `dblp-2026-11-01.xml.gz`, DOI 10.4230/dblp.xml.2026-11-01.
  - License: CC0 1.0, with ODC-BY 1.0 as a secondary license (https://dblp.org/xml/README.txt).
  - Snapshot date: 2026-11-01.
  - Size: 1116142729 bytes (HTTP Content-Length; the page says 1.03 GB).
  - Checksum: MD5 18ad5db59592406ec74289975c4b44cb, published.
  - DTD `dblp-2023-06-28.dtd`: 13134 bytes, MD5 96e4283e71886dec2173718957293648 (published and matched), sha256 03ec35cb34a4227572a0e89da407b06b6e44a6cc23e19cabc3b49b702a5f897d (computed by me).
  - UNVERIFIED: release sha256, record count, and the person-key form and its example.
- **OpenAlex**:
  - Source: `s3://openalex/data/jsonl`, read anonymously over HTTPS. No AWS account is used.
  - License: CC0 (bucket `LICENSE.txt`).
  - Snapshot: 2026-10-14 (the date field in `manifest.json`).
  - Size: 755513952946 bytes and 586176148 records in total; works alone are 675298563638 bytes.
  - Checksum: none published. Integrity is the manifest's per-file size and record count, plus my sha256 of the manifest (2b3d611b…453f).
- **Crossref**:
  - Source: the March 2026 public data file, torrent infohash b5ee0e102689b3e67023dd024694c0f5f124646f (DOI 10.13003/nggf-vt1j).
  - Terms: "facts not subject to copyright"; Crossref-generated data is CC0; abstracts stay under publisher or author copyright (https://www.crossref.org/documentation/retrieve-metadata/).
  - Snapshot: 2026-03-17 (release blog post).
  - Size: 223053729528 bytes in 35909 files, from the torrent metainfo. This matches the blog's "208 GB" (it is 208 GiB).
  - Checksum: BitTorrent piece hashes; the metainfo sha256 is 05c50d80…0f1f.
  - UNVERIFIED: the exact content cutoff date.
- **ORCID**:
  - Source: the figshare article 34697766 (DOI 10.23640/07243.34697766.v1).
  - License: CC0 (figshare API and the Public Data File Use Policy).
  - Snapshot: ORCID_2026_10, published 2026-10-22.
  - Size: 290958772512 bytes in 12 archives.
  - Checksum: MD5 per archive, published, all recorded.
  - UNVERIFIED: record count and sha256.
- **Samples**: 17 DOIs are shared by DBLP, Crossref and OpenAlex; 16 by DBLP and ORCID; 3 ORCIDs by DBLP, OpenAlex and ORCID.
- **Redistribution basis** per file is in the manifest: CC0 for DBLP, OpenAlex and ORCID, and Crossref facts with abstracts removed.

**Linkage key normal forms** (executable in `linkage_keys.py`, written up in `schemas/linkage-keys.md`):
- **DOI** (DBLP `ee`, Crossref `DOI`, OpenAlex `doi` and `locations[].landing_page_url`, ORCID external-id):
  1. Trim whitespace.
  2. Remove one resolver prefix, case-insensitively: `https://doi.org/`, `http://doi.org/`, `https://dx.doi.org/` or `http://dx.doi.org/`.
  3. Percent-decode as UTF-8, only when step 2 removed a URL prefix.
  4. Otherwise remove a leading `doi:`.
  5. Lowercase ASCII A-Z only.
  6. The result must match `^10\.[0-9]{4,9}(\.[0-9]+)*/\S+$`.
  - Example: `10.1109/dac18072.2020.9218722`.
- **ORCID**: `0000-0000-0000-000X`.
  - Remove an `http(s)://orcid.org/` prefix and uppercase a final x.
  - Hyphens are required; input without them is rejected, not repaired.
  - The ISO 7064 MOD 11-2 check character must be valid.
- **OpenAlex**: the short ID, `W2064053341` or `A5062800747`.
  - Remove `https://openalex.org/` and an optional entity path such as `works/`, then uppercase the first letter.
  - Must match `^[WASIPFGT][0-9]+$` with the expected letter.
- **DBLP record key**: the `key` attribute verbatim and case-sensitive, matching `^[a-z]+(/[A-Za-z0-9-]+)+$`.
- **DBLP person key**: expected to be `homepages/…` verbatim. This is UNVERIFIED: no person record was observed.

ASSUMPTIONS:
- The chosen set is the spec's recommended minimum (OpenAlex, ORCID, Crossref). Crossref was picked over Semantic Scholar because it was reachable without credentials and its terms were read at the source. Semantic Scholar's terms were not checked, so nothing is claimed about them.
- S3 prefixes use the placeholder `s3://${SCHOLARCHAIN_RAW_BUCKET}/<dataset>/snapshot_date=<date>/`.
- OpenAlex `abstract_inverted_index` and Crossref `abstract` are removed from the samples as a precaution.
- ORCID samples come from the public API in the same record_3.0 XML as the bulk file. They are trimmed to reduce personal data, and each file's header comment records exactly what was removed.
- Manifest validation should join `sbt check`, if build-engineer decides so, by calling `bash datasets/scripts/validate-manifest.sh`. It needs uv (first run fetches the pinned `pyyaml==6.0.3`), xmllint and jq. The self-test is optional.

RISKS:
- **Not done**: no full corpus was downloaded, no AWS was used, and no sbt tests were added. `aria2c` is not installed, so the Crossref `--full` path has never run, and none of the `--full` paths has run end to end.
- **State left behind**: `datasets/.work/` holds about 50 MB of git-ignored fetch cache (the 8 MiB DBLP prefix, its decompressed copy and the API responses).
- **Entity-resolution trap**: DAC papers carry both ACM and IEEE DOIs, and OpenAlex keeps only one as the primary `doi`. A snapshot join on `doi` alone misses works such as `conf/dac/HoCCC05`, so `locations[].landing_page_url` has to be joined too.
- **Data quality**: one DBLP ORCID fails its check digit (`0000-0001-7476-2902`); one doi.org link is not a DOI; OpenAlex uses U+2010 in "Yao‐Wen Chang".
- **Needs the human**:
  - Q-DBLP-3: dblp.org record, search and person endpoints now show a bot challenge to scripts; only the bulk releases work.
  - Q-OA-1: whether reading `s3://openalex` from us-east-2 costs anything.
  - Q-OA-2: whether the functional run uses the OpenAlex API or snapshot parts.
  - Q-OA-4: whether phase 8 may embed abstracts.
  - Q-ORCID-1: anonymous use of the ORCID Public API versus registering a client.
  - Q-ORCID-3: ratifying three named researchers' trimmed ORCID records in git.
- **Needs the orchestrator**:
  - Q-LINK-1: DOI lowercasing must be ASCII-only in core; a Unicode-wide lowercase will give different IDs.
  - Q-INFRA-1: the bucket variable name must match the core config and Terraform.
- **dataset-engineer follow-ups**: Q-DBLP-1, Q-DBLP-2, Q-OA-3, Q-CR-1, Q-CR-2, Q-ORCID-2 and Q-LINK-2.

MANUAL ACTION REQUIRED:
- Decide Q-DBLP-3, Q-OA-1, Q-OA-2, Q-OA-4, Q-ORCID-1 and Q-ORCID-3.
- Ratify the deleted `.gitkeep` files.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: T5, the orchestrator cross-checks these normal forms against the core ID functions (watch the DOI ASCII-only lowercasing and the ORCID check digit). Then T6, build-engineer decides whether `bash datasets/scripts/validate-manifest.sh` joins `sbt check`.
