# P04-T8+T9 review 08 repair evidence

Job contracts and output paths are in the J03-J06 sections of `modules/hadoop/JOBS.md`.
The sample tests run J01 -> J03 -> J04 and J01 -> J05 -> J06 with LocalJobRunner.
J03 and J05 are map-only; J04 uses two reducers per stage and J06 uses two reducers.

- J03 reads the actual J01 sample work `conf/dac/1989`; its empty `index/` feeds J04.
- Crossref and arXiv work fixtures each emit the expected native ID as one v1 exact key.
- J04 emits correct native source IDs for the matching fixture endpoints.
- J04 retains mismatched and multiple-ID source assertions in `unresolved/`.
- Two J05 selections from the same upstream run use distinct input fingerprints and IDs.
- The 51 DBLP and 50 OpenAlex fixture emits 3,535 J05 block entries.
- J06 accepts all 3,535 entries, counts 3 oversize blocks and rejects zero entries.
- Source fallback emits all 2,550 distinct cross-source mention pairs in this fixture.
- The largest fixture block has 101 entries; each fixture team has one author and zero pairs.
- The existing `TeamJobsSuite` sample reports maximum team 8 and largest pair expansion 28.

The local fixture output prefix is the temporary directory named
`source-fallback14469647060968980355/out/` under the system temporary directory.
The J05 run ID is `7b48468e6604966828a52258431a065b`.
The J06 run ID is `e5eb160fcca05e38ef48ecdbfeb60da2`.
Both paths use `snapshot=dblp.sample/run_id=<id>/<job>/`.
The operating system may remove temporary fixture output.
