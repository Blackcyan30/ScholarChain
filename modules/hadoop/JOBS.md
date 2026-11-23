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
  `prepareOutput` skips a directory with `_SUCCESS`, `_counters.json` and a validated
  `_run-manifest.json` matching its job and run path.
  Other partial directories are deleted and rerun.
  The validated manifest is published from a temporary file after counters are written.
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
| Input format | `DblpXmlInputFormat`: record-aligned byte ranges. |
| Input | DBLP XML file or directory, decompressed (a `.gz` file is not splittable and is refused). Charset `--charset`, default ISO-8859-1 (the release's declared encoding). |
| Input key, value | key `LongWritable` byte offset of the record's `<`; value `Text` raw record bytes `<name ...>...</name>`. |
| Record rule | A preliminary sequential scan aligns splits at top-level record starts. |
| Malformed input | Oversize and malformed records are sent to the mapper as rejects. |
| Known limits | The scan reads each input once before map tasks; UTF-16 is unsupported. |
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

Inputs must contain plain decompressed XML.
Codec detection uses filename-based Hadoop detection and does not protect against a
compressed file with a misleading name; P04-B12 tracks this limitation.

## J02 SourceNormalizeJob (`scholarchain.hadoop.source.SourceNormalizeJob`)

Job name `J02-source-normalize`, policy `source-normalize-v1`.

- `TextInputFormat` delivers byte offsets and JSON lines for Crossref and OpenAlex.
- `WholeFileInputFormat` delivers offset zero and one complete UTF-8 ORCID XML profile per
  plain or gzip input file.
  It reads concatenated gzip members in order and applies `--max-file-bytes` to their
  total decompressed size (default 16 MiB, maximum 64 MiB).
  Reader keys `-1`, `-2`, `-3`, `-4` and `-5` signal oversize, unsupported compression,
  damaged gzip, a failed storage read and malformed UTF-8, respectively.
  A reader failure uses offset zero in the reject location.
- The mapper writes `(NullWritable, Text)` as versioned gzip JSON lines in `works/`,
  `mentions/`, `metadata/`, `affiliations/`, `authors/`, `assertions/`,
  `institutions/`, `topics/` and `rejects/`.
  There is no combiner or partitioner and the job uses zero reducers.
- Rejects carry input path and offset for malformed or unsupported records, missing
  fields, invalid identifiers, schema failures, damaged gzip and storage read failures.
  Malformed UTF-8 is rejected before XML parsing without a text excerpt.
- Counters include `INPUT_RECORDS`, `ACCEPTED_RECORDS`, `REJECTED_RECORDS`,
  `MALFORMED_RECORDS`, `UNSUPPORTED_RECORDS`, `MISSING_FIELD_RECORDS`,
  `INVALID_IDENTIFIER_RECORDS` and `SCHEMA_FAILURE_RECORDS`.
  Each output directory has a matching uppercase `_WRITTEN` counter.
- The declared input path or Hadoop glob selects files in the snapshot and replaces any
  inherited Hadoop input paths.
  Outputs use `<output-base>/snapshot=<source>.<label>/run_id=<hex>/J02-source-normalize/`.
  Infrastructure supplies S3 prefixes.
  The manifest records the qualified path or glob as `parameters.inputSelection`.
  That selector, source, mode, byte limit and policy all contribute to the run ID.
  Selected files and glob membership are immutable within a snapshot.
  Repeating a completed run with the same selector skips the output directory.
- Required arguments are `--input`, `--output-base`, `--source`, `--mode`,
  `--snapshot-label`, `--code-version`, `--config-version` and `--config-digest`.
  `--attempt` and `--max-file-bytes` are optional.
  Source and mode pairs are `crossref/work`, `openalex/work`, `openalex/author` and
  `orcid/author`.
- J03 reads work records, which include nested author mentions.
  J09 can consume the normalized work, mention, topic, institution, metadata and
  affiliation outputs.
  OpenAlex affiliations retain strings and author positions.
  ORCID employment ROR IDs are institution IDs, and other employer IDs use
  `organization:<source>` in the author observation.
  Crossref alternative IDs keep the `alternative-id` kind.
- `SourceNormalizeJobSuite` runs each supported source and mode on checked-in samples
  and tests distinct selections and replays under one snapshot.
  Its ORCID cases cover truncated members, storage read failures, CRC failures,
  30,000 empty members, the exact decompressed byte limit and malformed UTF-8.

## J03 ExactIdentifierIndexJob

`scholarchain.hadoop.link.ExactIdentifierIndexJob` reads `WorkRecord` v1 JSON lines,
including nested mentions, and emits `ExactIdentifierKey` v1 gzip JSON lines in `index/`.
It emits DOI, arXiv, OpenAlex work and Semantic Scholar work IDs, plus mention ORCID,
DBLP person and OpenAlex author IDs when present.
Crossref and arXiv native work identifiers supply DOI and arXiv keys when optional fields
are empty.
When a native and an optional identifier disagree, both assertions are emitted for J04.
It preserves the original subject and provenance.
Malformed and invalid work lines go to `rejects/`.
The map-only job has no combiner, partitioner or reducer.
Its counters include `INPUT_RECORDS`, `ACCEPTED_RECORDS`, `REJECTED_RECORDS`,
`MALFORMED_RECORDS`, `SCHEMA_FAILURE_RECORDS`, `REJECTS_WRITTEN` and
`INDEX_KEYS_WRITTEN`.
The output is `<base>/snapshot=<dataset>.<label>/run_id=<hex>/J03-exact-identifier-index/`.
It uses `JobSupport` gzip, run manifests and completed-run skipping.
Inputs are caller-supplied paths; infrastructure has not fixed S3 prefixes.
The sample LocalJobRunner fixture reads J01 works; no cloud job was run.
The mapper checks the work source against the configured dataset.
Mention and work source identifiers absent from the v1 WorkRecord cannot be emitted.
The `index/` directory exists even when no work has an exact identifier.
`--input-fingerprint` is required as described below for J04-J06.

## J04 ExactIdentifierJoinJob

Entry point `scholarchain.hadoop.link.ExactIdentifierJoinJob` runs two Hadoop jobs.
Both stages use policy `exact-join-v3`, which changes their run IDs.
The input is J03 `index/`, gzip JSON lines of `ExactIdentifierKey` v1.
The first mapper keys work assertions by subject ID; the reducer groups those assertions.
Under P04-B8, every author-mention assertion is copied unchanged to the first stage's
`deferred/` output and counted as `DEFERRED_MENTION_ASSERTIONS`.
No author-mention exact assertion enters the second stage or produces an exact candidate.
The second mapper also rejects an author assertion if one appears in its input.
Duplicate identical assertions are counted, and distinct provenance assertions are retained.
If one identifier family has conflicting values, the original keys go to `conflicts/`.
If source provenance has multiple native IDs, an invalid native ID, or a work ID that
disagrees with its source ID, the original keys go to `unresolved/` without matching.
Distinct assertions for a bound subject remain conflicts even when one differs from its
native identifier; a lone non-native assertion is unresolved.
The v1 mention key does not carry an author position to verify its work association.
Other subjects produce versioned `SubjectIndexEntry` v1 in `clean/`.
The second mapper keys the clean records by identifier family and normalized value.
The reducer compares the subjects' other asserted identifiers before producing a match.
Conflicting subjects go to `ExactPairConflict` v1 in `conflicts/`, preserving both sides.
Equal work identifiers with no contradictory shared family produce `MatchCandidate` v1 in
`matches/` with `EXACT_IDENTIFIER` and feature `exactIdentifier=1`.
These are evidence candidates, not merge decisions.
Contradictions unavailable in the v1 inputs cannot be detected.
Both reducers stream groups above `--max-block-size` to review output without expansion.
The subject stage uses `conflicts/` for an oversized group and increments `OVERSIZE_BLOCKS`.
The identifier stage uses `oversize/` for that case.
Both use hash partitioning on the complete key, no combiner, and `--reducers` (default 2).
Both write versioned rejects for invalid wire input and reconcile accepted and rejected counts.
Counters include `INPUT_RECORDS`, `ACCEPTED_RECORDS`, `REJECTED_RECORDS`,
`SCHEMA_FAILURE_RECORDS`, `REJECTS_WRITTEN`, `DUPLICATE_RECORDS`, `CONFLICT_RECORDS`,
`OVERSIZE_BLOCKS`, `DEFERRED_MENTION_ASSERTIONS` in the first stage, and
`EXACT_MATCHES_WRITTEN` in the second stage.
Each job has its own snapshot, run ID, gzip outputs, counters, manifest and completion marker.
Its output base and run parameters follow the J03 layout; S3 prefixes are not yet fixed.
`LinkJobsSuite` tests local subject conflicts, cross-subject conflicts and exact candidates.

## J05 BlockingKeyJob

Entry point `scholarchain.hadoop.link.BlockingKeyJob` consumes supplied WorkRecord v1 lines.
The caller chooses which records to block; this job does not subtract exact matches.
Its mapper emits versioned `BlockingEntry` v1 records to `blocks/` and rejects invalid input.
The entry carries compact work metadata, the applicable mention and source provenance.
It emits title-token, title-year, venue-year, full-name, name-initial, coauthor and
affiliation keys.
Keys hash their normalized terms and include the rule name.
Name-initial fallback keys include a source pair and eight deterministic subject buckets.
Each subject participates in every opposite-source bucket for its own bucket.
The reducer emits only cross-source pairs from these fallback keys.
This retains each cross-source pair once when its fallback group is within the limit.
Skewed fallback groups may still overflow and are retained whole for review.
Each mention uses at most eight distinct coauthor names in lexical order.
These bounds are part of `blocking-v2`; they can reduce recall for large teams.
This job is map-only, with no combiner, partitioner or reducers.
Counters are the standard input, accepted, rejected, malformed, schema and reject counts,
plus `BLOCK_ENTRIES_WRITTEN`.
Paths, gzip, idempotency and input arguments follow the shared plumbing; S3 is not fixed.
The sample fixture reads J01 output; `LinkJobsSuite` checks block keys and local execution.

J03-J06 require `--input-fingerprint sha256:<64 lowercase hex>`.
The caller must provide a digest identifying the exact selected immutable input, including
its content or an equivalent immutable upstream run and output selection.
It participates in the run ID and manifest; the job does not independently rehash input.
J04 derives its second-stage fingerprint from the first-stage run and `clean/` selection.
The source-pair bucket fallback can amplify each author into up to 32 additional entries.

## J06 CandidateJoinJob

Entry point `scholarchain.hadoop.link.CandidateJoinJob` reads J05 `blocks/` JSON lines.
The mapper validates the wire record and recomputes the key, then shuffles by block key.
Malformed or inconsistent entries go to `rejects/` with derived input-location provenance.
The reducer keeps at most `--max-block-size` entries (default 100).
An oversized group is written whole to `oversize/`, counted and never partly expanded.
Other independently emitted keys serve as fallbacks; they do not guarantee full recall.
Within a bounded group, subjects are deduplicated deterministically and paired in ID order.
`candidates/` contains `MatchCandidate` v1 with sorted binary name, title, year, venue,
source, coauthor and affiliation features and derived run provenance.
There is no combiner; the whole key is hash partitioned across `--reducers` (default 2).
Counters are the standard input, accepted, rejected, schema and reject counts, plus
`OVERSIZE_BLOCKS` and `CANDIDATES_WRITTEN`.
Paths, gzip, idempotency and input arguments follow shared plumbing; S3 is not fixed.
`LinkJobsSuite` tests local J01-J05-J06 execution, an oversize block, and a malformed line.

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
without either, the same normalized raw name collapse to the first mention (lowest position).
Distinct DBLP homonym suffixes in raw names therefore remain distinct team members.
All mentions keep an AuthorshipRecord pointing at the collapsed researcher; the team has
distinct researchers, so a self-pair cannot appear.
Positions and mention IDs are typed fields of the core v2 `PublicationTeam` and v3
`CoauthorPairCandidate`.
J08 verifies each mention ID against its DBLP work and position before expanding the team.
Teams with a mismatch or non-DBLP work provenance are rejected.

## J07 PublicationTeamJob (`scholarchain.hadoop.team.PublicationTeamJob`)

Job name `J07-publication-team`, policy version `publication-team-v2`.
Pure logic: `TeamBuilder`.

| Item | Contract |
|---|---|
| Input | J01 `works/` directory (gzip JSON lines of `WorkRecord`), `TextInputFormat`; one run per snapshot. |
| Mapper output | key `W<US>work:dblp:<key>` value `<file>@<offset><US>WorkRecord JSON`; key `R<US>reject:<hex>` value `RejectRecord` JSON for a line that is not a valid `WorkRecord` (MALFORMED_RECORD for bad JSON, CONTRACT_VIOLATION for a wrong or invalid record). |
| Combiner | none. |
| Partitioner | `HashKeyPartitioner` on the whole key. |
| Reducer input | all values of one shuffle key; a `W` key several times means a duplicate work: the smallest JSON text wins, each other is a DUPLICATE_RECORDS reject (CONTRACT_VIOLATION). |
| Reducer output | MultipleOutputs, gzip JSON lines: `authorship/` `AuthorshipRecord` (one per mention: researcherId, workId, mentionId, position, year, matchConfidence, provenance `[workId, mentionId]`); `teams/` `PublicationTeam` v2 (researchers in first-mention order, distinct; `mentionIds` and `positions` parallel, naming each researcher's first mention, positions ascending; teamSize; none for a work without authors); `rejects/`. |
| Team provenance | sourceType DBLP, `sourceRecordIds = [workId]`, policy `publication-team-v2`. |
| Reject conditions | not a valid WorkRecord, malformed JSON, duplicate work, a mention that cannot be keyed (INVALID_IDENTIFIER). |
| Counters | INPUT_RECORDS, ACCEPTED_RECORDS, REJECTED_RECORDS, DUPLICATE_RECORDS, MALFORMED_RECORDS, SCHEMA_FAILURE_RECORDS, INVALID_IDENTIFIER_RECORDS, AUTHORSHIP_WRITTEN, TEAMS_WRITTEN, COLLAPSED_AUTHORS, WORKS_WITHOUT_AUTHORS, REJECTS_WRITTEN; histogram group `ScholarChain.TeamSizes` (`le_0001`, `le_0002`, `le_0004` ... `le_1024`, `gt_1024`). A work without authors is accepted (no team). |
| Reducers | `--reducers`, default 4; sample 1 to 2. |
| Paths | in: the J01 `works/` path; out `<output-base>/snapshot=dblp.<label>/run_id=<hex>/J07-publication-team/`. |
| Codec | gzip for map output and outputs. |
| Idempotency | run ID from job, code and config version, digest, attempt, snapshot, input run IDs (`--input-run-id`, comma separated) and the policy version; a complete directory is skipped, a partial one deleted and rerun; logical output is equal for any reducer count (tested). |
| Fixtures | tests build 8 DBLP papers (1, 2, 3, 5 authors, a repeated author, 6 authors, an ORCID author, none) and the 25 record sample. |
| Arguments | `--input --output-base --snapshot-label --code-version --config-version --config-digest` required; `--dataset-id --attempt --reducers --input-run-id` optional. |

## J08 CoauthorPairExpansionJob (`scholarchain.hadoop.team.CoauthorPairExpansionJob`)

Job name `J08-coauthor-pair-expansion`, policy version `coauthor-pair-expansion-v3`.
A map-only job (0 reducers): a team expands inside one map call as a stream, so no reducer
group or memory grows with a team and the quadratic cost is only output volume.

| Item | Contract |
|---|---|
| Input | J07 `teams/` directory, `TextInputFormat`; the gzip part files of J07 are the splits. |
| Mapper input, output | key byte offset, value one `PublicationTeam` JSON line; named outputs below, no shuffle. |
| Combiner, partitioner, reducer | none (map-only). |
| Expansion | team of n researchers gives n * (n - 1) / 2 pairs, i < j in team order; endpoints through core `canonicalPair` (researcherA < researcherB); `mentionIdA`, `positionA` follow researcherA and `mentionIdB`, `positionB` follow researcherB (they swap with the endpoints, never follow author order); `workId`, `year` from the team; provenance sourceType DBLP, this run, snapshot, policy, `sourceRecordIds = [workId]`. |
| Outputs (gzip JSON lines) | `pairs/` `CoauthorPairCandidate` v3 includes team size; `oversize-teams/` the complete `PublicationTeam` (named output `oversize`); `rejects/` `RejectRecord`. |
| Oversize policy | The threshold controls reporting only; every team is expanded. |
| Reject conditions | malformed JSON, invalid `PublicationTeam` including misaligned mention or position vectors (CONTRACT_VIOLATION). |
| Counters | INPUT_RECORDS, ACCEPTED_RECORDS, REJECTED_RECORDS, MALFORMED_RECORDS, SCHEMA_FAILURE_RECORDS, EMITTED_PAIRS, TEAMS_WITHOUT_PAIRS (size 1), OVERSIZE_AUTHOR_TEAMS, OVERSIZE_TEAMS_WRITTEN, REJECTS_WRITTEN, histogram `ScholarChain.TeamSizes`. Maximum team size is not a counter (counters sum): read it from J07 `teams/` or the histogram. |
| Reducers | 0. Mappers = number of J07 part files. |
| Paths | out `<output-base>/snapshot=dblp.<label>/run_id=<hex>/J08-coauthor-pair-expansion/`. |
| Codec, idempotency | as J07; logical output equal for any J07 reducer count (tested). |
| Fixtures | as J07; sample result: 15 teams, largest team 8 (28 pairs), 107 pairs. |
| Arguments | `--input --output-base --snapshot-label --code-version --config-version --config-digest` required; `--dataset-id --attempt --max-team-size --input-run-id` optional. |
| Tests | `tests/module-unit/hadoop/TeamJobsSuite`. |

The `--max-team-size` threshold defaults to 500.
Teams above it are counted and copied to `oversize-teams/` as well as expanded.
The threshold and policy both contribute to the run ID.
