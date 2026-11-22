# J02 sample evidence

Command: `source toolchain/env.sh && sbt check`.
All four executions passed their immediate repeat skip check.
Each used zero reducers, byte offset to source record input and named gzip JSON outputs.
The base directory was:
`/var/folders/1p/66_lm1qx521922k5jxzhb0500000gn/T/j02-review-samples7935976666231568006/`.
Each path below is relative to that directory and ends with `J02-source-normalize/`.
Reject paths are the `rejects/` child; none was created for these zero-reject samples.

| Source | Relative path prefix | Input | Accepted | Rejected | Additional output counters |
|---|---|---:|---:|---:|---|
| OpenAlex work | `snapshot=openalex.2026-03/run_id=7694ba48e2cc0a59d6b22545a84afdb8/` | 20 | 20 | 0 | works 20, mentions 61, metadata 20, affiliations 61, institutions 34, topics 60 |
| OpenAlex author | `snapshot=openalex.2026-03/run_id=36a9389db8aaa1d4e474d1db818a5d12/` | 3 | 3 | 0 | authors 3, institutions 78, topics 15 |
| ORCID author | `snapshot=orcid.2026-03/run_id=75a0cf0f66f37e96d80156ee62b03064/` | 3 | 3 | 0 | authors 3, assertions 38, institutions 2 |
| Crossref work | `snapshot=crossref.2026-03/run_id=e2812512093fa31335c88f06377c1357/` | 20 | 20 | 0 | works 20, mentions 66, metadata 20, institutions 26 |

All four had zero field drops and rejects written.
The truncated gzip fixture produced one versioned reject and the job completed.
The regression suite also checks that storage exceptions stay distinguishable.
Largest team and block are not measured by J02.
