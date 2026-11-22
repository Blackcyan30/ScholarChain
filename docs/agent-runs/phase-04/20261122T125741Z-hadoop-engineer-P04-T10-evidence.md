# P04-T10 local evidence

`GraphExportSuite` ran J01 -> J03 -> J04, J01 -> J05 -> J06, and J01 -> J07 -> J08.
J09 consumes works, mentions, authorship, teams and v3 pairs.
The selected run root is the temporary directory ending in
`bounded-two-runs4869222295983233740`, with `a` and `b` subdirectories.
Each path below is relative to either run root and `snapshot=dblp.sample`.

| Job | run_id | Input / accepted / rejected | Other counts |
|---|---|---|---|
| J01 | 855eb05440f8ea4f7ba1397e1f0375eb | 25 / 24 / 1 | 24 works, 59 mentions |
| J03 | 75f01a21f6da3dc965947fc7140b18e8 | 24 / 24 / 0 | 55 keys |
| J04 subject | 83d4cc3bc589077d190801485b36355f | 55 / 55 / 0 | 36 deferred |
| J04 join | e6c37e5c295e26071720a7009ae30733 | 19 / 19 / 0 | none |
| J05 | dad1d67288f3f3001424a59f26f093f5 | 24 / 24 / 0 | 2315 entries |
| J06 | 571098062fb3b46eae7f1383cc2b07ec | 2315 / 2315 / 0 | 161 candidates |
| J07 | 1e33a9582d4e947ec20bb107f9d9a36b | 24 / 24 / 0 | 15 teams |
| J08 | c18283920f263401054a419a88f19d87 | 15 / 15 / 0 | 107 pairs |
| J09 | 58c76003243af9f5865872a2f9d2fc5f | 264 / 264 / 0 | 264 typed outputs |

Paths add `run_id=<id>/<job-name>/` to the snapshot directory.
J01 writes one reject; all other listed jobs write zero rejects.
J01, J04 subject and join, J06, J07 and J09 use two reducers.
J03, J05 and J08 have zero reducers.
J09 maps `(offset, typed JSON)` to `(kind, stable ID) -> typed JSON` and the reducer
routes each value to its typed partition, preserving duplicate values.
See `modules/hadoop/JOBS.md` for the other key and value contracts.
The largest team is 8 and its pair expansion is 28; the largest block is 9.
Sorted gzip output comparison: 17 populated output groups and 3139 lines match.
The separate J09 malformed-input fixture produces 2 rejects from 2 inputs.
Full counters are in each job's `_counters.json` at the recorded local paths.
