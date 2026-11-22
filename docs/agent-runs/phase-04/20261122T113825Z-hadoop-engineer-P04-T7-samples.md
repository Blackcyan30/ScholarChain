# J02 sample outputs

Command: `source toolchain/env.sh && sbt check` - pass.
Base: `/var/folders/1p/66_lm1qx521922k5jxzhb0500000gn/T/`.
Append `j02-review-samples18346848858876868390/`, then a path below.
Each path ends in `J02-source-normalize/`; its `rejects/` child was absent for zero rejects.

| Source | Snapshot and run path | Accepted / input | Other output counts |
|---|---|---:|---|
| OpenAlex works | `snapshot=openalex.2026-03/run_id=7694ba48e2cc0a59d6b22545a84afdb8/` | 20 / 20 | works 20, mentions 61, metadata 20, affiliations 61, institutions 34, topics 60 |
| OpenAlex authors | `snapshot=openalex.2026-03/run_id=36a9389db8aaa1d4e474d1db818a5d12/` | 3 / 3 | authors 3, institutions 78, topics 15 |
| ORCID | `snapshot=orcid.2026-03/run_id=75a0cf0f66f37e96d80156ee62b03064/` | 3 / 3 | authors 3, assertions 38, institutions 2 |
| Crossref | `snapshot=crossref.2026-03/run_id=e2812512093fa31335c88f06377c1357/` | 20 / 20 | works 20, mentions 66, metadata 20, institutions 26 |

All four replay skip checks passed, with zero rejected records and field drops.
Each job was map-only with zero reducers and named gzip JSON output.
J02 does not calculate maximum team or block size.
