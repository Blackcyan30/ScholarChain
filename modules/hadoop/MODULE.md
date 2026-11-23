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

This section indexes the full contracts in the hadoop-engineer's [JOBS.md](JOBS.md).
Sources include the phase 4 reports for P04-T5, P04-T6, P04-T7, P04-T10a and P04-T8+T9.

Packages under `modules/hadoop/src/main/scala/scholarchain/hadoop/`:
- `common`: `RunContext`, `JobCounter`, `OutputLayout`, `JobSupport`, `JobArgs`,
  `HashKeyPartitioner`, `RejectFactory` (run context, spec counters, output paths,
  gzip, idempotent output directory, run manifest, reconcile rule).
- `dblp`: `DblpXmlInputFormat` (byte-range splits), `DblpXmlParser`, `DblpExtractor`,
  `DblpExtractJob`.
  Resource `dblp-entities.tsv` holds the 65 DTD entities.
- `source`: `SourceNormalizeJob`, `WholeFileInputFormat` and the Crossref, OpenAlex
  and ORCID normalizers.
- `team`: `TeamBuilder`, `PublicationTeamJob`, `CoauthorPairExpansionJob`.
- `link`: `ExactIdentifierIndexJob`, `ExactIdentifierJoinJob`, `BlockingKeyJob`,
  `CandidateJoinJob`, `LinkJobSupport` and `BlockingEntry`.

- J01 `dblp.DblpExtractJob` reads decompressed DBLP XML and writes `works/`,
  `mentions/`, `details/` and `rejects/`.
  Policy `dblp-extract-v2` refuses gzip content even under an .xml alias.
- J02 `source.SourceNormalizeJob` reads Crossref works, OpenAlex works and authors,
  and ORCID author profiles.
  Its mapper writes versioned gzip JSON lines for works, mentions, metadata,
  affiliations, authors, identifier assertions, institutions, topics and rejects.
  J02 uses zero reducers.
  The qualified path or glob replaces inherited inputs, enters the run ID and appears
  as `parameters.inputSelection` in the manifest.
  The same immutable selector can reuse completed output.
  See the [J02 contract][j02-contract].
- J03 `link.ExactIdentifierIndexJob` reads works and writes `index/` and `rejects/`.
- J04 `link.ExactIdentifierJoinJob` reads J03 `index/` and writes two stages below.
- J05 `link.BlockingKeyJob` reads works and writes `blocks/` and `rejects/`.
- J06 `link.CandidateJoinJob` reads J05 `blocks/` and writes `candidates/`,
  `oversize/` and `rejects/`.
- J07 `team.PublicationTeamJob` reads works and writes `authorship/`, `teams/` v2 and
  `rejects/`.
- J08 `team.CoauthorPairExpansionJob` reads teams and writes `pairs/` v3,
  `oversize-teams/` and `rejects/`.
- J09 `graphoutput.GraphCandidateExportJob` reads typed wire records and writes
  partitioned typed output and `rejects/`.

Each entry point above is under package `scholarchain.hadoop`.

- J01 and J03-J08 use `<output-base>/snapshot=<dataset>.<label>/run_id=<hex>/<job>/`.
  J09 uses `dblp` as its output snapshot namespace with the supplied export label.
  Outputs are gzip JSON lines.
  Reruns skip a directory only when `_SUCCESS`, counters and a validated manifest
  matching its job and run path exist.
  The manifest is published from a temporary file after counters are written.
- J01-J09 replace inherited Hadoop input paths with declared inputs.
- J01 scans each plain XML file once to align splits at top-level record starts.
  The scan has bounded record handling and does not support UTF-16.
- Counters: group `ScholarChain`; `INPUT_RECORDS = ACCEPTED_RECORDS + REJECTED_RECORDS`
  and `REJECTS_WRITTEN = REJECTED_RECORDS + FIELD_DROPS` (`JobSupport.reconcile`).
  The full lists are per job in JOBS.md: J01 adds REPEATED_AUTHORS, EDITORS_SKIPPED,
  WORKS_WRITTEN, MENTIONS_WRITTEN, DETAILS_WRITTEN; J07 adds AUTHORSHIP_WRITTEN,
  TEAMS_WRITTEN, COLLAPSED_AUTHORS; J08 adds EMITTED_PAIRS, OVERSIZE_AUTHOR_TEAMS,
  OVERSIZE_TEAMS_WRITTEN, TEAMS_WITHOUT_PAIRS.
- J08 streams pairs for every team of at least two distinct researchers.
  Teams above `--max-team-size` (default 500) are also reported in `oversize-teams/`.
  Every v3 pair carries the team size.

### In-process local jobs

Each job object exposes `run(spec, conf)` with an `org.apache.hadoop.conf.Configuration`.
J01, J02, J03, J07, J08 and J09 each define their own nested `Spec` and `Result` types.
J04, J05 and J06 accept `LinkJobSupport.Spec` and return `LinkJobSupport.Result`.
Each `Result` contains `runId`, Hadoop `jobDir`, `skipped` and `counters`.
The `counters` field is `Vector[(String, Long)]` and is empty for a skipped run.
`_counters.json` is a JSON object from counter names to numeric values.
It contains the `ScholarChain`, `ScholarChain.RecordTypes` and
`ScholarChain.TeamSizes` groups exposed by `JobCounter.snapshot`.
Job-specific counters outside these groups remain available from Hadoop job counters.
The `main` methods parse CLI arguments and print results.
Tests running within a JVM can call `run` with a local configuration directly.

J01's `Spec` takes `input`, `outputBase`, `datasetId`, `snapshotLabel`, `codeVersion`,
`configVersion` and `configDigest`, followed by optional `attempt`, `reducers`,
`charset`, `maxRecordBytes` and `maxSplitBytes`.
J02's `Spec` takes `input`, `outputBase`, `source`, `mode`, `snapshotLabel`,
`codeVersion`, `configVersion` and `configDigest`.
Optional fields are `attempt` and `maxFileBytes`.
J03 has the same seven required fields as J01, followed by optional `inputRunIds`,
`attempt` and `inputFingerprint`.
J07 adds optional `inputRunIds`, `attempt` and `reducers` to the first seven fields.
J08 adds optional `inputRunIds`, `attempt` and `maxTeamSize` to those fields.
The path fields are Hadoop `Path` values.

`LinkJobSupport.Spec` takes `input`, `outputBase`, `datasetId`, `snapshotLabel`,
`codeVersion`, `configVersion` and `configDigest`.
Its optional fields are `inputRunIds`, `attempt`, `reducers`, `maxBlockSize` and
`inputFingerprint`.
J03-J06 require a `sha256:<64 lowercase hex>` fingerprint of the selected immutable
input; callers must supply it even though the constructor has a default.
J04 runs `J04-subject-conflicts`, then `J04-exact-identifier-join`.
Its optional `ExactIdentifierJoinJob.AuthorWorks` selection takes normalized
`WorkRecord` paths from committed producer outputs, a SHA-256 fingerprint, and
producer run and snapshot ID pairs.
The work mapper validates the author slot and source-native publication identity.
The bounded subject reducer promotes only matching author assertions.
J04 preserves legacy unbound author keys in `deferred/` with their provenance.
Hadoop lists concrete files by input role before the cache check and uses those
same inventories to generate splits at submission.
Overlaps across or within roles are refused for author-work selections.
The second stage reads all committed clean parts from the first stage.
See the [owner contract][j01-j04-contract] and [inventory check][j01-j04-closeout].
The first stage writes `clean/`, `conflicts/`, `unresolved/`, `deferred/` and
`rejects/` under its own run directory.
The second stage writes `matches/`, `conflicts/`, `unresolved/`, `oversize/` and
`rejects/` under its own run directory.
`ExactIdentifierJoinJob.run` returns the second-stage result.
The first-stage run directory and `_counters.json` remain separate.
For Crossref and arXiv, J04 binds work assertions to the source-native identifier.
Contradictory assertions for one work are retained as conflicts, and a lone non-native
assertion is unresolved.

J05 writes `BlockingEntry` schema v1 JSON lines to `blocks/`.
Its public fields are `blockKey`, `blockSource`, `subjectId`, `work: WorkRecord`,
`mention: Option[AuthorMention]` and `coauthors: Vector[String]`.
The embedded work has an empty authors vector; the selected mention is separate.
J06 validates each entry and emits `MatchCandidate` v1 for bounded groups.
When a block exceeds `maxBlockSize`, J06 writes every entry in that group to
`oversize/` and emits zero candidates for that block key.
For example, a three-entry group with `maxBlockSize = 2` produces three review
entries and no candidates for that key.
The source-pair fallback is bounded, and skewed groups can still go to review.

J09's `Spec` takes `inputs: Vector[Path]`, `outputBase`, `snapshotLabel`,
`codeVersion`, `configDigest`, `inputRunIds`, `fingerprint` and `inputSnapshotIds`.
Optional fields are `reducers` and `attempt`.
It replaces inherited input paths with the paths declared in `inputs`.
The caller supplies the fingerprint of the selected immutable inputs.
J09 writes typed partitions for works, mentions, authorship, teams, pairs, topics,
institutions, metadata, affiliations and decisions.
The pair input is schema v3.
The [standalone J09 contract](J09.md) gives the CLI, path and validation details.

### Local bounded driver

`graphoutput.LocalBoundedPipeline` orchestrates real local Hadoop stages over DBLP
and optional OpenAlex, Crossref and ORCID sources or typed extra inputs.
It inventories and hashes selected local files and locks the output base.
For each stage, it atomically writes a version 1 `_local-output-receipt.json` with
the run path and SHA-256 digests of named parts and completion metadata.
Replay validates every receipt before reuse, including unused named outputs.
It reconciles consumed partitions with saved counters and validates final J09 wire
envelopes and counts before reporting success.
Counter and output identifiers are locale-neutral.
Use a fresh output base for pre-receipt outputs or a failed receipt check.
ORCID author profiles and work assertions stay in J02 evidence. The bounded export
can carry supported ORCID institution records. J09 has no entity decisions in this run.
See the [driver contract][driver-contract] and [Phase 4 review evidence][phase4-closeout].

## Done

- The sbt project compiles (phase 2); the Hadoop test runtime is in place (P04-T2).
- J01 DblpExtractJob (P04-T5): split-safe XML reader, entity table, XXE off, duplicate
  and reject handling.
  Q-DBLP-4 answered: seven element names are retained as works, the rest rejected.
- J02 normalization (P04-T7/P04-B2) passed fresh review and is committed at `d0478cf`.
  The owner reported 25 focused J02 tests passed and a locked aggregate retry with
  1,130 passed, 6 ignored and zero failures.
  Both bounded DBLP sample runs emitted 264 accepted J09 rows each.
  [J02 check and review evidence][j02-closeout].
- J07 publication teams use schema v2 with typed mention IDs and positions.
  J08 emits schema v3 pairs with team size; a 501-author fixture emitted 125,250 pairs.
- J03-J06 implement the supported work-link and bounded-candidate paths (P04-T8+T9).
- P04-B12 and P04-B8 closed together at `0fd2128`.
  The locked full check recorded 1,135 passed, 4 ignored and zero failures.
  [J01/J04 review and check evidence][j01-j04-closeout].
- Standalone J09 exports validated typed records under `graph-export-v2` (P04-T10).
- `ec75da8` adds the bounded driver, receipt validation and locale repair.
  The bounded fixture ran 15 real MapReduce stages and emitted 747 J09 rows with
  107 pairs. An ordinary and Turkish replay reused all 15 stages with equal output.
  [Phase 4 closeout][phase4-closeout].
- The P04-T12 supported repair is committed at `12b40d4`.
  J07 `publication-team-v2` keeps distinct DBLP homonym suffixes while collapsing
  equivalent Unicode names.
  J08 validates mention IDs against the DBLP work and positions.
  Review 17 approved this supported scope.
- Hadoop tests are fast and stable (P04-T6d): the local test configuration sets
  `mapreduce.client.completion.pollinterval` to 50 ms (the default 5 s made each tiny
  job last whole multiples of 5 s) and per-job temp and staging dirs.
- 55 hadoop tests in 6 suites (`tests/module-unit/hadoop/`: DblpXmlRecordReaderSuite,
  DblpXmlParserSuite, DblpExtractorSuite, CommonJobPlumbingSuite, DblpExtractJobSuite,
  TeamJobsSuite); `sbt check` green three times at P04-T6d.
  The J01 split-size test uses 1500 and 301 byte splits; tiny splits are covered by the
  record reader suite.

## Not done

- Human ratification of the approved bounded local Phase 4 scope is pending.
- No `www` person record reader in J01 (Q-DBLP-2).
- Nothing ran on EMR; reducer counts for the full release are tuned at the EMR gate.

## Known issues

- The full DBLP file must be decompressed before J01.
- J04 assumes the selected inputs and committed intermediate parts are immutable.
  The new file inventory changes J04 run IDs and prevents reuse of earlier output.
- J01's preliminary sequential scan has not been measured at full DBLP scale.
- P04-B11 is parked at the diagnosis cap.
  Capture the underlying LocalJobRunner exception on the next J01 recurrence.
  [Diagnosis evidence][j01-j04-closeout].
- J02 assumes selected files and glob membership stay immutable within a snapshot.
  Adding the qualified selector changes the run ID for existing J02 inputs.
  ORCID reads one UTF-8 XML profile per plain or gzip file, with a 16 MiB default and
  64 MiB maximum for decompressed bytes.
  Malformed UTF-8 produces a versioned reject without a text excerpt.
  See the [J02 contract][j02-contract] and [review][j02-review].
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

[j02-contract]: JOBS.md#j02-sourcenormalizejob-scholarchainhadoopsourcesourcenormalizejob
[j02-closeout]: ../../docs/agent-runs/phase-04/run-log-codex-j02-closeout.md
[j02-review]: ../../docs/agent-runs/phase-04/review-25-report.md
[j01-j04-contract]:
 ../../docs/agent-runs/inbox/20261123T142447Z-hadoop-engineer-P04-B12+B11+B8-contract.md
[j01-j04-closeout]: ../../docs/agent-runs/phase-04/run-log-codex-j01-j04-closeout.md
[driver-contract]: JOBS.md
[phase4-closeout]: ../../docs/agent-runs/phase-04/phase-report-codex.md
