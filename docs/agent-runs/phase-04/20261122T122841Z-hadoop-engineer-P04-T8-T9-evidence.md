# P04-T8+T9 local evidence

The detailed mapper, reducer, key, counter and path contracts are in
`modules/hadoop/JOBS.md` under J03 through J06.
The tested graph is J01 -> J03, a separate v1 fixture -> J04, and J01 -> J05 -> J06.

- J03 sample: 24 accepted works, 55 keys and zero rejects, with zero reducers.
- J04 fixture subject stage: 8 accepted assertions, 2 conflicting records, zero rejects.
- J04 fixture identifier stage: 6 accepted entries, 1 conflict and 1 exact candidate.
- J05 sample: 24 accepted works, 427 block entries and zero rejects, with zero reducers.
- J06 sample: 427 accepted entries, 161 candidates and zero rejects, with two reducers.
- The J06 sample has 339 keys and a largest key group of 9 entries.
- J06 oversize fixture: 3 accepted, 1 malformed reject, 1 oversize group and 0 candidates.
- The sample in `TeamJobsSuite` has maximum team 8 and maximum pair expansion 28.
- The J06 sample candidates were identical with one and two reducers.

The fixture run IDs are:

- J04 subject stage: `be4d88698fea80b111e2290c147f4321`.
- J04 identifier stage: `a7f47d11891ff5098762c786644bb9e7`.
- J05 sample: `6975f665870af389805e6a412f50df4c`.
- J06 sample: `f8b91f97ffe27ab85f0361d0b578aa57`.
- J06 oversize fixture: `6b0032c62cb282614341d398477c163e`.

The local temporary sample base is `/var/folders/1p/66_lm1qx521922k5jxzhb0500000gn/T/`
followed by `candidate-jobs16925491849820482307/out/`.
Each output is under `snapshot=dblp.sample/run_id=<id>/<job>/`.
Temporary files may be removed by the operating system.
