# Module `hadoop`

## Purpose

MapReduce ingestion over DBLP and enrichment data.
It covers parsing, normalization, author-mention preparation, blocking, joining and
coauthor-pair generation.

## Owner and paths

- Owner: hadoop-engineer (documentation-engineer owns only this file).
- sbt project: `hadoop`; folder: `modules/hadoop`.
- Source roots (`.gitkeep` placeholders remain; `java` is still empty):
  - `modules/hadoop/src/main/scala`
  - `modules/hadoop/src/main/java`
  - `modules/hadoop/src/main/resources`
- Unit-test root: `tests/module-unit/hadoop/` (never `src/test`).

## Public API

Full contracts (inputs, outputs, counters, policies, arguments) are in
[JOBS.md](JOBS.md), owned by hadoop-engineer; this section is the index.
Source: reports P04-T5, P04-T6, P04-T6b and P04-T6d in `docs/agent-runs/phase-04/`.

Packages under `modules/hadoop/src/main/scala/scholarchain/hadoop/`:
- `common`: `RunContext`, `JobCounter`, `OutputLayout`, `JobSupport`, `JobArgs`,
  `HashKeyPartitioner`, `RejectFactory` (run context, spec counters, output paths,
  gzip, idempotent output directory, run manifest, reconcile rule).
- `dblp`: `DblpXmlInputFormat` (byte-range splits), `DblpXmlParser`, `DblpExtractor`,
  `DblpExtractJob`.
  Resource `dblp-entities.tsv` holds the 65 DTD entities.
- `team`: `TeamBuilder`, `PublicationTeamJob`, `CoauthorPairExpansionJob`.

| Job | Entry point (`main`) | Reads | Writes |
|---|---|---|---|
| J01 `J01-dblp-extract` | `scholarchain.hadoop.dblp.DblpExtractJob` | DBLP XML, decompressed | `works/`, `mentions/`, `details/`, `rejects/` |
| J07 `J07-publication-team` | `scholarchain.hadoop.team.PublicationTeamJob` | J01 `works/` | `authorship/`, `teams/` (v2), `rejects/` |
| J08 `J08-coauthor-pair-expansion` | `scholarchain.hadoop.team.CoauthorPairExpansionJob` | J07 `teams/` | `pairs/` (v2), `oversize-teams/`, `rejects/` |

- Output path: `<output-base>/snapshot=dblp.<label>/run_id=<hex>/<job>/`, gzip JSON
  lines; a directory with `_SUCCESS` and `_run-manifest.json` is skipped on rerun.
- Counters: group `ScholarChain`; `INPUT_RECORDS = ACCEPTED_RECORDS + REJECTED_RECORDS`
  and `REJECTS_WRITTEN = REJECTED_RECORDS + FIELD_DROPS` (`JobSupport.reconcile`).
  The full lists are per job in JOBS.md: J01 adds REPEATED_AUTHORS, EDITORS_SKIPPED,
  WORKS_WRITTEN, MENTIONS_WRITTEN, DETAILS_WRITTEN; J07 adds AUTHORSHIP_WRITTEN,
  TEAMS_WRITTEN, COLLAPSED_AUTHORS; J08 adds EMITTED_PAIRS, OVERSIZE_AUTHOR_TEAMS,
  PAIRS_SKIPPED_OVERSIZE, TEAMS_WITHOUT_PAIRS.
- J08 is map-only; teams above `--max-team-size` (default 500) are routed to
  `oversize-teams/`, not expanded.

## Done

- The sbt project compiles (phase 2); the Hadoop test runtime is in place (P04-T2).
- J01 DblpExtractJob (P04-T5): split-safe XML reader, entity table, XXE off, duplicate
  and reject handling.
  Q-DBLP-4 answered: seven element names are retained as works, the rest rejected.
- J07 PublicationTeamJob and J08 CoauthorPairExpansionJob (P04-T6), moved to core schema
  v2 with typed mention IDs and positions (P04-T6b).
- Hadoop tests are fast and stable (P04-T6d): the local test configuration sets
  `mapreduce.client.completion.pollinterval` to 50 ms (the default 5 s made each tiny
  job last whole multiples of 5 s) and per-job temp and staging dirs.
- 55 hadoop tests in 6 suites (`tests/module-unit/hadoop/`: DblpXmlRecordReaderSuite,
  DblpXmlParserSuite, DblpExtractorSuite, CommonJobPlumbingSuite, DblpExtractJobSuite,
  TeamJobsSuite); `sbt check` green three times at P04-T6d.
  The J01 split-size test uses 1500 and 301 byte splits; tiny splits are covered by the
  record reader suite.

## Not done

- J02 to J06 and J09 (phase 4, group 4C), the local driver, and the adversarial tests
  and review (group 4D).
- No `www` person record reader in J01 (Q-DBLP-2).
- Nothing ran on EMR; reducer counts for the full release are tuned at the EMR gate.

## Known issues

- The full DBLP file must be decompressed before J01: a `.gz` input is refused because
  it is not splittable.
- slf4j NOP warning on the test classpath hides task logs; failures still surface as
  exceptions and counters.
- Without ORCID, each author is its own provisional researcher on each paper until
  entity resolution (phase 5).

## Dependencies

- Project: `core`.
- Library: `hadoop-client-api` 3.4.1, Provided (EMR supplies it).
- Library: `hadoop-client-runtime` 3.4.1, Test scope only (local MapReduce tests;
  the job jar has no Hadoop classes).
- Packaged by `packageJobs` into `target/jobs/`.

Allowed by the boundary table in `AGENTS.md`; no module depends on `services`.
