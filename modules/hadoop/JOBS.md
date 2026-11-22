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
