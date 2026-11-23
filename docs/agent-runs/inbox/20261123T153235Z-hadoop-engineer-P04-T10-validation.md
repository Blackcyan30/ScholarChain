# P04-T10 bounded Hadoop evidence

## Reproduction

The driver ran on the checked-in DBLP, OpenAlex, Crossref and ORCID samples.
The paths below identify the two fresh output roots on the validation machine.
The first root was also supplied for cache replay.

```bash
source toolchain/env.sh
pipeline_root=$(mktemp -d /private/tmp/scholarchain-p04-t10.XXXXXX)
pipeline_main='hadoop/Test/runMain scholarchain.hadoop.graphoutput.LocalBoundedPipeline'
pipeline_args='--input datasets/samples/dblp/dblp-sample.xml'
pipeline_args+=' --openalex-works datasets/samples/openalex/openalex-works.jsonl'
pipeline_args+=' --openalex-authors datasets/samples/openalex/openalex-authors.jsonl'
pipeline_args+=' --crossref-works datasets/samples/crossref/crossref-works.jsonl'
pipeline_args+=' --orcid-profiles datasets/samples/orcid'
sbt -Dsbt.task.cpus=1 \
  "$pipeline_main $pipeline_args --output-base $pipeline_root/a" \
  "$pipeline_main $pipeline_args --output-base $pipeline_root/a" \
  "$pipeline_main $pipeline_args --output-base $pipeline_root/b"
```

The observed `$pipeline_root` was `/private/tmp/scholarchain-p04-t10.QmFDtk`.
The sbt invocations returned success at 12 s, 5 s and 10 s, respectively.
After output publication, sbt's in-process Hadoop shutdown hook reported a missing
temporary `target/bg-jobs` Hadoop JAR on JVM teardown with exit status zero.

## Job graph and partitioning

J01 and J02 work outputs go to per-source J03 and shared J05.
J03 indexes and their normalized work producers go to J04 subject and identifier.
J05 goes to J06, while DBLP J01 works go to J07 and then J08.
J01 works and mentions, J07 and J08 outputs, and supported J02 partitions go to J09.
All line-based mapper inputs are byte offset and `Text`.
J01 uses aligned XML bytes and ORCID J02 uses one complete profile per split.
Reducers use the full mapper key for hash partitioning and write typed gzip JSON lines.
See the per-stage [job contracts](../../../modules/hadoop/JOBS.md).

| MapReduce stage | Mapper key and value | Reducer output | Reducers |
| --- | --- | --- | ---: |
| J01 DBLP | tagged work or reject ID, extraction or reject JSON | typed rows | 2 |
| J02 each source | null, typed normalized or reject JSON | none | 0 |
| J03 each work source | null, exact index or reject JSON | none | 0 |
| J04 subject | subject ID, exact assertion or author binding | clean and review | 2 |
| J04 identifier | identifier kind and value, clean subject JSON | candidates, review | 2 |
| J05 blocks | null, blocking entry or reject JSON | none | 0 |
| J06 candidates | blocking key, blocking entry JSON | candidates, review | 2 |
| J07 teams | tagged work or reject ID, work or reject JSON | authorship, teams | 2 |
| J08 pairs | null, pair, oversize team or reject JSON | none | 0 |
| J09 export | record type and stable key, original or reject JSON | typed rows | 2 |

## Local run counts and timings

The second invocation reused 15 of 15 stage paths and printed the persisted counters.
Both fresh invocations produced equal counters and equivalent sorted named output rows.
Only the generated J04 candidate `provenance.runId` was normalized for comparison because
the J04 inventory includes absolute file locations under the different output bases.
J09 typed rows, including their provenance, matched without normalization.
The input and accepted counts reconcile throughout both fresh executions.

| Stage | Input | Accepted | Rejects | Fresh A ms | Replay ms | Fresh B ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| J01 | 25 | 24 | 1 | 1347 | 258 | 1187 |
| J02 OpenAlex work | 20 | 20 | 0 | 889 | 3 | 448 |
| J02 OpenAlex author | 3 | 3 | 0 | 467 | 1 | 349 |
| J02 Crossref work | 20 | 20 | 0 | 415 | 1 | 350 |
| J02 ORCID author | 3 | 3 | 0 | 508 | 1 | 416 |
| J03 DBLP | 24 | 24 | 0 | 359 | 3 | 326 |
| J03 OpenAlex | 20 | 20 | 0 | 293 | 2 | 353 |
| J03 Crossref | 20 | 20 | 0 | 343 | 1 | 301 |
| J04 subject | 301 | 301 | 0 | 838 | 86 | 929 |
| J04 identifier | 237 | 237 | 0 | 468 | 7 | 439 |
| J05 | 64 | 64 | 0 | 712 | 5 | 508 |
| J06 | 7,348 | 7,348 | 0 | 1,909 | 5 | 1,985 |
| J07 | 24 | 24 | 0 | 519 | 2 | 549 |
| J08 | 15 | 15 | 0 | 371 | 2 | 301 |
| J09 | 747 | 747 | 0 | 1,594 | 4 | 1,528 |

J01's single reject was an `UNSUPPORTED_RECORD_TYPE` DBLP `RejectRecord` v1.
J03 emitted 55 DBLP, 154 OpenAlex and 28 Crossref index keys.
J04's `inputInventoryVersion=2` and `authorWorkInventoryVersion=1` manifest parameters
identify the selected J03 index files and the three normalized work producers.
J04 verified 158 mention assertions and wrote 237 clean assertions and 382 exact
candidates, including 222 cross-source candidates (52 work and 170 researcher).
J05 wrote 7,348 entries across 5,569 distinct keys and J06 emitted 3,309 candidates.
The largest J05 group contained 28 entries, and the largest J04 identifier group had 19.
J07 wrote 59 authorships and 15 teams, and J08 wrote 107 pairs.
The largest team had eight authors and expanded to 28 pairs.

ORCID contributed three normalized author profiles, 38 work assertions and two
institution rows.
ORCID profiles and work assertions remain J02 evidence.
The two institution rows went into J09 along with supported OpenAlex and Crossref rows.
J09's manifest declared all four input snapshots and seven producer runs.
Its work rows retained their dataset, native record ID, producer run, snapshot and policy.
The export had 64 works, 186 mentions, 59 authorships, 15 teams, 107 pairs, 75 topics,
140 institutions, 40 work metadata rows, 61 affiliations, zero decisions and zero rejects.
Each of the nine populated typed partitions had two gzip part files.

## Fresh A output paths

The table gives each `snapshot=<source>.sample/run_id=<id>/<job>/` suffix under
`/private/tmp/scholarchain-p04-t10.QmFDtk/a/`.
Fresh B uses the same suffixes except the J04 subject run is
`35ed8c506ff09f8758df863b6d7184f9` and the identifier run is
`b9d5411e123c19aa153af1c8bd2ce688`.

```text
dblp       460653122ed6f4459053acd86cda4eea J01-dblp-extract
openalex   58147dd8c8d5a7193c8aa80864ea2662 J02-source-normalize (work)
openalex   c8a224bb44a3dbd1cff05998583a892a J02-source-normalize (author)
crossref   bef50c3940070f46561e4be0c44b29e4 J02-source-normalize (work)
orcid      5845e5b779ea23945a29ff70b9bf23d3 J02-source-normalize (author)
dblp       da8d957bc23ec5b0e8ae8e922321ba8f J03-exact-identifier-index
openalex   3f2b8612bc2246d6c70a3c35eeb475a5 J03-exact-identifier-index
crossref   47be10f20af2fc395f84c428ed497733 J03-exact-identifier-index
dblp       b8a2f95b0a7cdd2e1306c2946f5b489f J04-subject-conflicts
dblp       9cbc32776f34e063b308ff662329625f J04-exact-identifier-join
dblp       22936bbf36366a44b017b7e78c75ef01 J05-blocking-key
dblp       61f4732f173d4a1a23f647dc41c5bb24 J06-candidate-join
dblp       20a1bcd95e3ccea118b53e7ddc58ec7a J07-publication-team
dblp       28350ed63c76b65edd078e51163ad542 J08-coauthor-pair-expansion
dblp       2979037511d601c02ee1a8b5521afa39 J09-graph-candidate-export
```
