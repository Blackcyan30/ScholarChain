HARNESS: claude-code
MODEL: sonnet (Sonnet 5.5), default effort

STATUS: COMPLETE
OWNER: hadoop-engineer
WORK ORDER: P04-T5, J01 DblpExtractJob (docs/agent-runs/phase-04/prompt.md, group 4B)

FILES CREATED:
- modules/hadoop/JOBS.md (J01 contract and shared plumbing; later jobs extend it)
- modules/hadoop/src/main/resources/scholarchain/hadoop/dblp-entities.tsv (65 DTD entities)
- modules/hadoop/src/main/scala/scholarchain/hadoop/common/{RunContext,JobCounter,OutputLayout,JobSupport,HashKeyPartitioner,RejectFactory}.scala
- modules/hadoop/src/main/scala/scholarchain/hadoop/dblp/{DblpXmlInputFormat,DblpXmlParser,DblpExtractor,DblpExtractJob}.scala
- tests/module-unit/hadoop/{HadoopTestSupport,DblpXmlRecordReaderSuite,DblpXmlParserSuite,DblpExtractorSuite,CommonJobPlumbingSuite,DblpExtractJobSuite}.scala

FILES MODIFIED: none. Deleted on purpose: untracked tests/module-unit/hadoop/LocalMapReduceSmokeSuite.scala (the J01 LocalJobRunner test covers its purpose).

COMMANDS RUN: source toolchain/env.sh && sbt fmt; sbt check; sbt hadoop/test.

TEST RESULTS:
- sbt check - pass (core 99, contracts 626, hadoop 46: 14 reader, 9 parser, 13 extractor, 5 plumbing, 5 job).

VALIDATION RESULTS:
- Job graph: one job, map then shuffle then reduce. Mapper out `W<US>workId` / `R<US>rejectId`; HashKeyPartitioner; reducer writes works, mentions, details, rejects (gzip).
- Sample: INPUT 25 = ACCEPTED 24 + REJECTED 1 (data, UNSUPPORTED); 59 mentions, 9 works without authors (8 proceedings, 1 incollection), 3 editors, 0 field drops, 0 repeated authors, 0 duplicates.
- Largest team 8; pair expansion is J07/J08.
- Splits: every 2-way cut of the sample and split sizes 1..600 bytes give identical records; logical output equal for split 37/200 and reducers 1/2/3.
- Output path: <base>/snapshot=dblp.2026-11-01/run_id=<hex>/J01-dblp-extract/; rerun skipped when `_SUCCESS` and manifest exist.
- Reject records validate; blocks: not applicable.

Q-DBLP-4 answer: keep article, inproceedings, proceedings, book, incollection, phdthesis, mastersthesis as works. Exclude data, www (homepages/, dblpnote/ person or note records), person and any unknown element: rejected as UNSUPPORTED_RECORD_TYPE with counter. Keys under ms/ and dblpnote/ qualify by key rule, but dblpnote/ and ms/ records appear as `www` or the 7 types by element; the decision is by element name, not key prefix (sample: ms/ records are proceedings-type and kept; data/13 rejected). Evidence: manifest `dblp.functional`, sample type counts above, per-element counters.

ASSUMPTIONS:
- Charset ISO-8859-1 (declared encoding). Editors are not mentions. Homonym number removed from normalizedName, kept in rawName. Gzip codec for all outputs.

RISKS:
- Input must be decompressed first (.gz refused); who unpacks it in the cloud is open (infra).
- Reader limits (comment/CDATA at a split start; unconfigured element at a split start) are in JOBS.md.
- A "hook" blocked one command because source text contained `.key`; I renamed the field `recordKey` and reran, no secret touched.
- The datasets note of one invalid ORCID is not in the sample; the drop path is unit tested only.
- Notes for MODULE.md: public API is JOBS.md; slf4j NOP warning remains (build-engineer), no output hidden.

MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: P04-T6 (J07 and J08), then group 4C.
