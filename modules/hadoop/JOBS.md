# Hadoop job contracts

Owner: hadoop-engineer.
One section per job, in the shape the spec requires (`docs/spec/assignment.md`, "Detailed
Hadoop requirements").
Later jobs add their section and reuse the shared plumbing below.
`MODULE.md` stays with documentation-engineer.

## Shared plumbing (package `scholarchain.hadoop.common`)

- `RunContext(runId, snapshotId, policyVersion, stage)`: travels in the job configuration
  (`scholarchain.run.id`, `.snapshot.id`, `.policy.version`, `.stage`); tasks read it, never
  share state.
- `JobCounter` (enum, group `ScholarChain`): the spec counters INPUT_RECORDS,
  ACCEPTED_RECORDS, REJECTED_RECORDS, DUPLICATE_RECORDS, CONFLICT_RECORDS, OVERSIZE_BLOCKS,
  OVERSIZE_AUTHOR_TEAMS, EMITTED_PAIRS, MISSING_KEY_RECORDS, SCHEMA_FAILURE_RECORDS, plus
  MALFORMED_RECORDS, UNSUPPORTED_RECORDS, INVALID_IDENTIFIER_RECORDS, MISSING_FIELD_RECORDS,
  FIELD_DROPS, REJECTS_WRITTEN and job specific ones.
  Per element counters live in group `ScholarChain.RecordTypes`.
  Reconciliation rule enforced by `JobSupport.reconcile`: INPUT_RECORDS = ACCEPTED_RECORDS +
  REJECTED_RECORDS and REJECTS_WRITTEN = REJECTED_RECORDS + FIELD_DROPS.
  A duplicate counts as rejected.
- `OutputLayout`: `<base>/snapshot=<dataset>.<label>/run_id=<32 hex>/<job>/`; named
  outputs one level below.
  `:` of core IDs is not legal in a Hadoop path, hence `snapshot=dblp.2026-11-01` and
  `run_id=<hex>`.
- `JobSupport`: gzip for map output and job output (`GzipCodec`, no native library needed);
  `prepareOutput` (idempotency: a directory with `_SUCCESS` and `_run-manifest.json` is
  complete and the job is skipped; anything else is deleted and rerun); `_run-manifest.json`
  (core `RunManifest`, validated), `_counters.json`, `reconcile`.
  Files starting with `_` are ignored by `FileInputFormat`, so downstream jobs read the job
  directory's named outputs without them.
- `HashKeyPartitioner[V]`: MurmurHash3 of the Text key's UTF-8 bytes modulo reducers.
- `RejectFactory(run, source)`: versioned `RejectRecord` (core schema v1) with stable ID.
- Run ID: `StableIds.runId(job, codeVersion, configVersion, configDigest, attempt,
  [snapshot], [], parameters)`; parameters are logical ones only (reducer count and split size
  are layout and are left out).
- Local tests: `HadoopTestSupport.localConf` (LocalJobRunner, `file:///`).
  The slf4j NOP warning on the test classpath hides task logs; failures surface as
  exceptions and counters, so it does not hide anything the tests need.

## J01 DblpExtractJob (`scholarchain.hadoop.dblp.DblpExtractJob`)

Job name `J01-dblp-extract`, policy version `dblp-extract-v1`.

| Item | Contract |
|---|---|
| Input format | `DblpXmlInputFormat`: byte-range splits, `DblpXmlRecordReader` syncs on records. |
| Input | DBLP XML file or directory, decompressed (a `.gz` file is not splittable and is refused). Charset `--charset`, default ISO-8859-1 (the release's declared encoding). |
| Input key, value | key `LongWritable` byte offset of the record's `<`; value `Text` raw record bytes `<name ...>...</name>`. |
| Record rule | A record belongs to the split containing its first byte; the last one is read past the split end. Split at byte 0 accepts any top-level element but the root. Later splits scan to the first `<` of a configured record element (`scholarchain.dblp.record.elements`, default = the DTD `dblp` content model: article, inproceedings, proceedings, book, incollection, phdthesis, mastersthesis, www, person, data). |
| Malformed input | An unclosed record, a record start inside a record, a record over `scholarchain.dblp.max.record.bytes` (16 MiB) or a truncated file yields the bytes read so far; the mapper rejects it as MALFORMED_RECORD; reading resumes at the next record start. |
| Known limits | A split that starts inside a comment or CDATA of a record cannot know it (DBLP has none). An unconfigured top-level element name whose first byte follows a split start and precedes that split's first configured record is skipped silently; the default set equals the DTD, pinned by a test. UTF-16 unsupported. |
| Entities and XXE | The 65 DTD entities are replaced by numeric references from `dblp-entities.tsv` (pinned equal to the DTD by a test); no DTD, no network. SAX with DOCTYPE disallowed, external entities and DTD loading off, secure processing on. A record carrying DOCTYPE or ENTITY is malformed. |
| Mapper output | key `Text` `W<US>work:dblp:<key>` value JSON `DblpExtraction` (work, detail, input location); key `R<US>reject:<hex>` value `RejectRecord` JSON (record rejects and field drops). |
| Combiner | none. |
| Partitioner | `HashKeyPartitioner` on the whole key (kind prefix plus ID). |
| Reducer input | all values of one shuffle key. A `W` key: one extraction; several (duplicate key) means winner = greatest `mdate`, then smallest input location, each loser is a DUPLICATE_RECORDS reject (CONTRACT_VIOLATION). A `R` key: rejects, written as they are. |
| Reducer output | MultipleOutputs, one JSON per line, gzip: `works/` WorkRecord, `mentions/` AuthorMention, `details/` `DblpWorkDetail` (envelope `recordType` "DblpWorkDetail", `schemaVersion` 1; fields: workId, dblpKey, dblpElement, publtype, mdate, venueLabel, venueLabelField, streamKey, crossref, ees, url, editors, provenance), `rejects/` RejectRecord. Files `part-r-NNNNN.gz`. |
| Retained types | article, inproceedings, proceedings, book, incollection, phdthesis, mastersthesis (Q-DBLP-4). Others (data, www, person, unknown) are rejected as UNSUPPORTED_RECORD_TYPE. |
| Field rules | workId `work:dblp:<key>`; title whitespace collapsed, markup flattened, must normalize non-empty; year four digits else dropped with a field reject; venueId from the key's stream (`venue:dblp:<a>/<b>`, none for a 2-segment key); doi = first `ee` that normalizes, arXiv = first `arxiv.org/abs/` ee; authors in document order, mention ID by position, DBLP homonym number kept in rawName and removed for normalizedName; invalid ORCID dropped with a field reject; repeated names kept and counted (REPEATED_AUTHORS); editors not mentions (EDITORS_SKIPPED); a work without authors is kept (WORKS_WITHOUT_AUTHORS). |
| Reject conditions | not an element, unsupported type, malformed XML, missing key, invalid key, empty title, empty author name, WorkRecord validation failure, duplicate key. Location `<file name>@<byte offset>` (split independent); rawExcerpt up to 1000 chars. |
| Counters | INPUT_RECORDS, ACCEPTED_RECORDS, REJECTED_RECORDS, DUPLICATE_RECORDS, MALFORMED_RECORDS, UNSUPPORTED_RECORDS, MISSING_KEY_RECORDS, INVALID_IDENTIFIER_RECORDS, MISSING_FIELD_RECORDS, SCHEMA_FAILURE_RECORDS, FIELD_DROPS, REPEATED_AUTHORS, EDITORS_SKIPPED, WORKS_WRITTEN, MENTIONS_WRITTEN, DETAILS_WRITTEN, REJECTS_WRITTEN, WORKS_WITHOUT_AUTHORS, per element counters. |
| Reducers | `--reducers`, default 4; sample 1 to 3; full release about 1 per 256 MiB of output, tuned at the EMR gate. |
| Paths | in: any path; out: `<output-base>/snapshot=dblp.<label>/run_id=<hex>/J01-dblp-extract/`. S3 prefixes are fixed by infra (not this task). |
| Codec | gzip for map output and outputs. |
| Idempotency | same inputs and parameters give the same run ID and path; a complete directory is skipped; a partial one is deleted and rerun. Logical output is equal for any split size and reducer count (tested), file layout is not. |
| Fixture | `datasets/samples/dblp/dblp-sample.xml`: 25 records, 24 works, 1 `data` reject, 59 mentions, largest team 8, 9 works without authors, 3 editors. |
| Arguments | `--input --output-base --snapshot-label --code-version --config-version --config-digest` required; `--dataset-id --attempt --reducers --charset --max-record-bytes --max-split-bytes` optional. |
| Tests | `tests/module-unit/hadoop/`: `DblpXmlRecordReaderSuite`, `DblpXmlParserSuite`, `DblpExtractorSuite`, `CommonJobPlumbingSuite`, `DblpExtractJobSuite`. |

## Provisional researcher key (J07 and J08)

Before entity resolution there is no canonical researcher.
J07 keys each author mention with core `StableIds` only:

1. validated ORCID: `researcher:orcid:<ORCID>` (final), confidence 1.0;
2. else DBLP person key: `scholarChainResearcherId(Anchor.dblpPerson(key))`, confidence 1.0;
3. else the mention is the anchor: `scholarChainResearcherId(Anchor.mention(mentionId))`,
   confidence 0.0 (no match evidence yet).
   DBLP records carry no person key in J01, so this is the usual case: one researcher per
   mention.

Phase 5 and 6 replace the mention-anchored IDs by the canonical ones through the mention ID
that every AuthorshipRecord keeps (core's anchor rule keeps the provisional ID for a singleton
cluster).
The pair records J08 emits hold provisional IDs: Spark re-keys pairs by joining
`mentionIdA` and `mentionIdB` to the resolved authorship and then re-applies
`canonicalPair` (the order can change) and drops self-pairs.
Repeated author on one paper: mentions of one work with the same ORCID, DBLP person key or,
without either, the same normalized name collapse to the first mention (lowest position).
All mentions keep an AuthorshipRecord pointing at the collapsed researcher; the team has
distinct researchers, so a self-pair cannot appear.
Positions and mention IDs are typed fields of the core v2 `PublicationTeam` and `CoauthorPairCandidate`.

## J07 PublicationTeamJob (`scholarchain.hadoop.team.PublicationTeamJob`)

Job name `J07-publication-team`, policy version `publication-team-v1`.
Pure logic: `TeamBuilder`.

| Item | Contract |
|---|---|
| Input | J01 `works/` directory (gzip JSON lines of `WorkRecord`), `TextInputFormat`; one run per snapshot. |
| Mapper output | key `W<US>work:dblp:<key>` value `<file>@<offset><US>WorkRecord JSON`; key `R<US>reject:<hex>` value `RejectRecord` JSON for a line that is not a valid `WorkRecord` (MALFORMED_RECORD for bad JSON, CONTRACT_VIOLATION for a wrong or invalid record). |
| Combiner | none. |
| Partitioner | `HashKeyPartitioner` on the whole key. |
| Reducer input | all values of one shuffle key; a `W` key several times means a duplicate work: the smallest JSON text wins, each other is a DUPLICATE_RECORDS reject (CONTRACT_VIOLATION). |
| Reducer output | MultipleOutputs, gzip JSON lines: `authorship/` `AuthorshipRecord` (one per mention: researcherId, workId, mentionId, position, year, matchConfidence, provenance `[workId, mentionId]`); `teams/` `PublicationTeam` v2 (researchers in first-mention order, distinct; `mentionIds` and `positions` parallel, naming each researcher's first mention, positions ascending; teamSize; none for a work without authors); `rejects/`. |
| Team provenance | sourceType DBLP, `sourceRecordIds = [workId]`, policy `publication-team-v1`. |
| Reject conditions | not a valid WorkRecord, malformed JSON, duplicate work, a mention that cannot be keyed (INVALID_IDENTIFIER). |
| Counters | INPUT_RECORDS, ACCEPTED_RECORDS, REJECTED_RECORDS, DUPLICATE_RECORDS, MALFORMED_RECORDS, SCHEMA_FAILURE_RECORDS, INVALID_IDENTIFIER_RECORDS, AUTHORSHIP_WRITTEN, TEAMS_WRITTEN, COLLAPSED_AUTHORS, WORKS_WITHOUT_AUTHORS, REJECTS_WRITTEN; histogram group `ScholarChain.TeamSizes` (`le_0001`, `le_0002`, `le_0004` ... `le_1024`, `gt_1024`). A work without authors is accepted (no team). |
| Reducers | `--reducers`, default 4; sample 1 to 2. |
| Paths | in: the J01 `works/` path; out `<output-base>/snapshot=dblp.<label>/run_id=<hex>/J07-publication-team/`. |
| Codec | gzip for map output and outputs. |
| Idempotency | run ID from job, code and config version, digest, attempt, snapshot, input run IDs (`--input-run-id`, comma separated) and the policy version; a complete directory is skipped, a partial one deleted and rerun; logical output is equal for any reducer count (tested). |
| Fixtures | tests build 8 DBLP papers (1, 2, 3, 5 authors, a repeated author, 6 authors, an ORCID author, none) and the 25 record sample. |
| Arguments | `--input --output-base --snapshot-label --code-version --config-version --config-digest` required; `--dataset-id --attempt --reducers --input-run-id` optional. |

## J08 CoauthorPairExpansionJob (`scholarchain.hadoop.team.CoauthorPairExpansionJob`)

Job name `J08-coauthor-pair-expansion`, policy version `coauthor-pair-expansion-v1`.
A map-only job (0 reducers): a team expands inside one map call as a stream, so no reducer
group or memory grows with a team and the quadratic cost is only output volume.

| Item | Contract |
|---|---|
| Input | J07 `teams/` directory, `TextInputFormat`; the gzip part files of J07 are the splits. |
| Mapper input, output | key byte offset, value one `PublicationTeam` JSON line; named outputs below, no shuffle. |
| Combiner, partitioner, reducer | none (map-only). |
| Expansion | team of n researchers gives n * (n - 1) / 2 pairs, i < j in team order; endpoints through core `canonicalPair` (researcherA < researcherB); `mentionIdA`, `positionA` follow researcherA and `mentionIdB`, `positionB` follow researcherB (they swap with the endpoints, never follow author order); `workId`, `year` from the team; provenance sourceType DBLP, this run, snapshot, policy, `sourceRecordIds = [workId]`. |
| Outputs (gzip JSON lines) | `pairs/` `CoauthorPairCandidate` v2; `oversize-teams/` the `PublicationTeam` of an oversize team (named output `oversize`, Hadoop forbids `-` in names); `rejects/` `RejectRecord`. |
| Oversize policy | `--max-team-size` (`scholarchain.pairs.max.team.size`), default 500 (124,750 pairs). A team above it is counted (OVERSIZE_AUTHOR_TEAMS), routed whole to `oversize-teams/` and NOT expanded (PAIRS_SKIPPED_OVERSIZE holds the n * (n - 1) / 2 skipped); it is accepted, not rejected, and its team stays in J07 `teams/` so maximum team size metrics are unaffected. A consortium paper's pairs are weak collaboration evidence and would dominate edge counts. Raising the threshold changes the run ID. |
| Reject conditions | malformed JSON, invalid `PublicationTeam` including misaligned mention or position vectors (CONTRACT_VIOLATION). |
| Counters | INPUT_RECORDS, ACCEPTED_RECORDS, REJECTED_RECORDS, MALFORMED_RECORDS, SCHEMA_FAILURE_RECORDS, EMITTED_PAIRS, TEAMS_WITHOUT_PAIRS (size 1), OVERSIZE_AUTHOR_TEAMS, OVERSIZE_TEAMS_WRITTEN, PAIRS_SKIPPED_OVERSIZE, REJECTS_WRITTEN, histogram `ScholarChain.TeamSizes`. Maximum team size is not a counter (counters sum): read it from J07 `teams/` or the histogram. |
| Reducers | 0. Mappers = number of J07 part files. |
| Paths | out `<output-base>/snapshot=dblp.<label>/run_id=<hex>/J08-coauthor-pair-expansion/`. |
| Codec, idempotency | as J07; logical output equal for any J07 reducer count (tested). |
| Fixtures | as J07; sample result: 15 teams, largest team 8 (28 pairs), 107 pairs. |
| Arguments | `--input --output-base --snapshot-label --code-version --config-version --config-digest` required; `--dataset-id --attempt --max-team-size --input-run-id` optional. |
| Tests | `tests/module-unit/hadoop/TeamJobsSuite`. |
