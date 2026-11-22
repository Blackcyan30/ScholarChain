<!-- extracted verbatim from the T3 domain-engineer SubagentHandback message in its transcript (agent_id aae98981f38d88009), because the inbox capture kept only one line; see step-04-domain-engineer-report.md -->
HARNESS: claude-code
MODEL: opus, effort high (high tier in .agents/models.json; raised from standard by the work order)

## Summary

P03-T3 is done except for the HOCON file parser.
- **What's built:** all 20 records plus a `RunManifest`, the stable ID functions, the six enums (plus three graph enums), the uPickle wire formats with a schema version per record, record validation, a config loader behind a parser interface, and 74 unit tests.
- **Frozen examples:** 21 golden JSON files.
- **Hash check:** the hash formulas were re-implemented in Python, and all 13 frozen IDs agree with the Scala output.
- **What's missing:** the HOCON parser. Per the work order I did not add a library; it is requested from build-engineer below.
- **Check result:** `sbt check` is green (74 tests passed, 0 failed).

## Report

STATUS: BLOCKED-ON

OWNER: domain-engineer

WORK ORDER: P03-T3 (phase 03, task group A): the core records, stable IDs, enums, wire formats, validation, config loader and unit tests in `modules/core`.

FILES CREATED:
- Main sources, all under `/Users/talha/dev/ScholarChain/modules/core/src/main/scala/scholarchain/core/`:
  - `model/Enums.scala`
  - `model/Records.scala`
  - `ids/IdHash.scala`
  - `ids/Normalization.scala`
  - `ids/ExternalIds.scala`
  - `ids/StableIds.scala`
  - `wire/Wire.scala`
  - `validation/Validation.scala`
  - `config/ScholarChainConfig.scala`
  - `config/ConfigLoader.scala`
- Base config file: `/Users/talha/dev/ScholarChain/modules/core/src/main/resources/scholarchain/scholarchain-v1.conf`
- Tests, all under `/Users/talha/dev/ScholarChain/tests/module-unit/core/scholarchain/core/`:
  - `Fixtures.scala`
  - `ids/ExternalIdsSuite.scala`
  - `ids/StableIdsSuite.scala`
  - `wire/WireSuite.scala`
  - `validation/ValidationSuite.scala`
  - `config/ConfigLoaderSuite.scala`
- Golden files: `/Users/talha/dev/ScholarChain/tests/module-unit/core/resources/wire/<RecordType>.v1.json`, 21 files, one per record type.

FILES MODIFIED:
- Deleted three `.gitkeep` placeholders, because the folders now have real content:
  - `modules/core/src/main/scala/.gitkeep`
  - `modules/core/src/main/resources/.gitkeep`
  - `tests/module-unit/core/.gitkeep`
- `modules/core/src/main/java/.gitkeep` is kept.

COMMANDS RUN (each after `source toolchain/env.sh`, from the repo root):
1. `sbt -batch core/compile`: success.
2. `sbt -batch "core/testOnly scholarchain.core.TmpGenerateGolden"`: 1 test passed. This was a temporary generator that wrote the golden files; I deleted it afterwards.
3. `sbt -batch core/test`: 72 of 73 passed, 1 failed. The failure was a real defect, fixed below.
4. `sbt -batch fmt`, then `sbt -batch check`: success, 73 tests passed, markTestRun ran.
5. Aligned three normal forms with dataset-engineer's notes, then `sbt -batch fmt` and `sbt -batch check`: success, 74 tests passed, 0 failed.
6. `python3` with hashlib: recomputed 13 stable IDs from the written formulas. All match the Scala output.

TEST RESULTS:
- Final `sbt check`: 74 tests passed, 0 failed, 0 errors.
  - ExternalIdsSuite: 14
  - StableIdsSuite: 14
  - WireSuite: 11
  - ValidationSuite: 19
  - ConfigLoaderSuite: 16
- `markTestRun: 10 project test runs passed`.
- Defect found and fixed: uPickle decodes a JSON `null` in a non-Option field (a String or a nested record) as a JVM null instead of failing.
  - `Wire` now walks every decoded record and rejects any null outside an Option, naming its path.
  - Example error: `authors[1].provenance.runId is null; only Option fields may be null`.

VALIDATION RESULTS: see the sections after this report: sample records, ID formulas, pair rule, config precedence, schema versions and normal forms.

ASSUMPTIONS:
- **Work IDs use the record's own source key** (`work:dblp:<key>` for DBLP), not the DOI.
  - DOIs get added or corrected in DBLP between snapshots, so a DOI-first ID would not be stable.
  - Records from different sources that are the same work are linked by `MatchDecision`.
- **Identity anchor for `sc1` researcher IDs:** entity resolution uses the cluster's DBLP person key when it has exactly one; otherwise the smallest mention ID.
- **"Every record has provenance" is applied literally,** to runtime records too (QueryPlan, AnswerClaim, AnswerResponse, EvidenceBundle). For those, `runId` is the run of the data release or runtime and `sourceRecordIds` holds query or evidence IDs.
- **`RunManifest` has no Provenance:** it is the record every run ID points back to.
- **Every provenance needs a policy version or a prompt version,** per AGENTS.md hard rule 3. Raw parsers use a parser version such as `dblp-parse-v1`.
- **`VerificationStatus` uses the spec's verifier outputs** (VERIFIED, PARTIALLY_SUPPORTED, UNSUPPORTED, CONFLICTING). Abstention is `AnswerResponse.abstained`.
- **`QueryOperation`** is the spec's phase 9 operation list plus RESOLVE_RESEARCHER.
- **ID shape differs from the REST examples:** IDs are `<kind>:<namespace>:<value>` (for example `work:doi:...`), not the spec's illustrative `doi:...`. The kind prefix keeps Neptune node IDs unique across classes and lets validation check the kind.
- **Fixture identifiers are made up.** The ORCID `0000-0002-1825-0097` is ORCID's own documented example iD.

RISKS:
- **Not done:**
  - The HOCON parser (blocked, below).
  - Contract tests in `tests/contracts` (test-engineer, T9).
  - `modules/core/MODULE.md` (documentation-engineer, T4).
  - Nothing in the manifest or datasets was touched.
- **Readers ignore unknown JSON fields** (uPickle default), so a producer that adds a field without bumping the version is caught only by the golden tests.
- **JSON output is not byte-canonical:** Map keys come out in Scala Map order. The golden comparison is structural. If records ever need content hashing, add a sorted-key writer.
- **Number formats consumers must accept:**
  - Whole Doubles are written as integers (`1`, not `1.0`).
  - Longs above 2^53 round-trip (tested), but I did not check the JSON form uPickle uses for them.
- **The null guard has a cost:** it walks every decoded record. That is fine for services; Spark bulk decode may want a faster path later.
- **Researcher IDs change when an ORCID link is found later.** This follows from the spec's own ID rule. Entity resolution will need an alias or RESOLVES_TO mapping, which is not built.
- **`AuthorMention.normalizedName` is only checked for normal form,** not against `rawName`, because DBLP adds homonym suffixes like ` 0001` to names.
- **`ConfigLoader.loadFromProcess` is untested end to end** until the real parser exists.
- **Notes for MODULE.md:**
  - Public API: as listed below.
  - Done: records, IDs, enums, wire, validation, loader logic and tests.
  - Not done: the HOCON parser.
  - Known issues: the items in this list.

MANUAL ACTION REQUIRED: None.

BLOCKED-ON OWNER: build-engineer (wire the library), then dependency-updater (pin it in `project/Versions.scala`).

BLOCKED-ON EVIDENCE:
- **Library request:** `"com.typesafe" % "config" % <pin>`, a plain Java artifact with no Scala cross-version and no transitive dependencies. Compile scope, project `core` only. 1.4.3 is the newest version I know of; dependency-updater should pin the current release.
- **Why it's needed:** the spec requires versioned HOCON or YAML files. Nothing on the classpath parses either.
  - uPickle/ujson reads only JSON. That would break HOCON comments and the path-expression keys in the base file.
  - A home-made partial HOCON parser would be a maintenance liability, so I did not write one.
- **What exists now:**
  - The loader is isolated behind `trait ConfigFileParser { def parse(file: ConfigFile): Either[ConfigError, Map[String, String]] }`.
  - Merging, precedence, placeholders, version checks, unknown-key checks, typed decoding, constraints and the digest are implemented and tested, using a test-only parser for the flat HOCON subset (`FlatTestParser` in `ConfigLoaderSuite`).
  - That test parser also loads the real bundled base file.
- **T8 follow-up:** add a `HoconConfigFileParser` that:
  - calls `ConfigFactory.parseString(text, ConfigParseOptions.defaults().setOriginDescription(origin))` with no `resolve()`;
  - fails if `!config.isResolved` (an unquoted HOCON substitution);
  - fails on list values;
  - flattens `entrySet` to `key -> unwrapped.toString`.
  
  Then add tests that load `scholarchain-v1.conf` through it.

NEXT GATE:
1. T5: the orchestrator cross-checks the normal forms below against `datasets/schemas/linkage-keys.md` and the manifest.
2. T6 and T7: wire and pin Typesafe Config.
3. T8: domain-engineer finishes the HOCON parser.

## Sample serialized records (from the golden files)

WorkRecord, shortened here; the full file has both authors with full provenance:
`{"recordType":"WorkRecord","schemaVersion":1,"workId":"work:dblp:conf/example/DoeR19","source":"DBLP","sourceRecordId":"conf/example/DoeR19","title":"Graph-Processing at Scale: An Example!","normalizedTitle":"graph processing at scale an example","year":2019,"venueId":"venue:dblp:conf/example","doi":"10.1234/example.2019.001","arxivId":null,"authors":[{"mentionId":"mention:4693acc9ea2ae0ff3ee3016c57851853","workId":"work:dblp:conf/example/DoeR19","position":0,"rawName":"Josiah Carberry","normalizedName":"josiah carberry","orcid":"0000-0002-1825-0097","dblpPersonKey":null,"openAlexAuthorId":null,"institutionIds":["institution:ror:05abcde12"],"provenance":{...}}, ...],"abstractTextRef":null,"provenance":{"sourceType":"DBLP","sourceRecordIds":["conf/example/DoeR19"],"snapshotId":"snapshot:dblp:2026-11-01","runId":"run:866b57475e14f1b8ca5dec038a049749","policyVersion":"dblp-parse-v1","promptVersion":null}}`

CanonicalResearcher:
`{"recordType":"CanonicalResearcher","schemaVersion":1,"researcherId":"researcher:orcid:0000-0002-1825-0097","displayName":"Josiah Carberry","normalizedName":"josiah carberry","orcid":"0000-0002-1825-0097","dblpPersonKeys":[],"openAlexAuthorIds":["A1000000001"],"mentionIds":["mention:4693acc9ea2ae0ff3ee3016c57851853"],"institutionIds":["institution:ror:05abcde12"],"provenance":{"sourceType":"SCHOLARCHAIN","sourceRecordIds":["mention:4693acc9ea2ae0ff3ee3016c57851853"],"snapshotId":null,"runId":"run:866b57475e14f1b8ca5dec038a049749","policyVersion":"er-v1","promptVersion":null}}`

CoauthorEdge:
`{"recordType":"CoauthorEdge","schemaVersion":1,"edgeId":"coauthor:6bd61c0e955965379cc1d40a2a7be586","researcherA":"researcher:orcid:0000-0002-1825-0097","researcherB":"researcher:sc1:780ed6f4b0f3df6b9390e18ed5f98b4a","jointPublicationCount":2,"firstCollaborationYear":2019,"lastCollaborationYear":2021,"representativeWorkIds":["work:dblp:conf/example/DoeR19","work:dblp:journals/example/RoeD21"],"windowStartYear":2015,"windowEndYear":2026,"provenance":{"sourceType":"SCHOLARCHAIN","sourceRecordIds":["work:dblp:conf/example/DoeR19","work:dblp:journals/example/RoeD21"],"snapshotId":null,"runId":"run:866b57475e14f1b8ca5dec038a049749","policyVersion":"graph-v1","promptVersion":null}}`

ResearcherMetrics:
`{"recordType":"ResearcherMetrics","schemaVersion":1,"researcherId":"researcher:orcid:0000-0002-1825-0097","publicationCount":2,"distinctCoauthorCount":1,"totalCoauthorOccurrences":2,"averageCoauthorsPerPaper":1,"maximumCoauthorsOnOnePaper":1,"maximumTeamWorkIds":["work:dblp:conf/example/DoeR19","work:dblp:journals/example/RoeD21"],"weightedDegree":2,"componentId":"cc-1","componentSize":2,"communityId":"community-17","bridgeScore":0.25,"coreness":1,"windowStartYear":2015,"windowEndYear":2026,"provenance":{"sourceType":"SCHOLARCHAIN","sourceRecordIds":["coauthor:6bd61c0e955965379cc1d40a2a7be586"],"snapshotId":null,"runId":"run:866b57475e14f1b8ca5dec038a049749","policyVersion":"graph-v1","promptVersion":null}}`

MatchDecision:
`{"recordType":"MatchDecision","schemaVersion":1,"sourceId":"mention:d1825ca15076170f1c93c253e4521eda","targetId":"researcher:sc1:780ed6f4b0f3df6b9390e18ed5f98b4a","features":{"nameSimilarity":0.91,"coauthorOverlap":0.5},"rulesFired":["dblp-person-key-exact"],"decision":"ACCEPTED","confidence":0.99,"reasonCodes":["EXACT_DBLP_PERSON_KEY"],"modelId":null,"decidedAt":"2026-11-20T12:00:00Z","provenance":{"sourceType":"SCHOLARCHAIN","sourceRecordIds":["mention:d1825ca15076170f1c93c253e4521eda"],"snapshotId":null,"runId":"run:866b57475e14f1b8ca5dec038a049749","policyVersion":"er-v1","promptVersion":null}}`

GraphEdge:
`{"recordType":"GraphEdge","schemaVersion":1,"edgeId":"edge:e952ba63df4f141bd8b6b48f45718c6d","fromId":"researcher:orcid:0000-0002-1825-0097","edgeType":"COAUTHORED_WITH","toId":"researcher:sc1:780ed6f4b0f3df6b9390e18ed5f98b4a","properties":{"jointPublicationCount":"2","firstCollaborationYear":"2019","lastCollaborationYear":"2021","coauthorEdgeId":"coauthor:6bd61c0e955965379cc1d40a2a7be586"},"provenance":{"sourceType":"SCHOLARCHAIN","sourceRecordIds":["coauthor:6bd61c0e955965379cc1d40a2a7be586"],"snapshotId":null,"runId":"run:866b57475e14f1b8ca5dec038a049749","policyVersion":"graph-v1","promptVersion":null}}`

EvidenceItem:
`{"recordType":"EvidenceItem","schemaVersion":1,"evidenceId":"evidence:4dfafd79585fb48cfa69375d82a72601","evidenceType":"GRAPH_PATH","workId":null,"subjectIds":["researcher:orcid:0000-0002-1825-0097","researcher:sc1:780ed6f4b0f3df6b9390e18ed5f98b4a"],"sourceUri":"neptune://graph/coauthored-with","chunkId":null,"graphPath":["researcher:orcid:0000-0002-1825-0097","researcher:sc1:780ed6f4b0f3df6b9390e18ed5f98b4a"],"score":0.842,"text":"Josiah Carberry coauthored 2 works with Renee Doe between 2019 and 2021.","provenance":{"sourceType":"SCHOLARCHAIN","sourceRecordIds":["edge:e952ba63df4f141bd8b6b48f45718c6d"],"snapshotId":null,"runId":"run:866b57475e14f1b8ca5dec038a049749","policyVersion":"fusion-v1","promptVersion":null}}`

QueryPlan:
`{"recordType":"QueryPlan","schemaVersion":1,"queryId":"query:c52c59df8f4391dfc6c11ba7275a8e1f","question":"Who are the direct coauthors of Josiah Carberry since 2015?","operations":["RESOLVE_RESEARCHER","DIRECT_COAUTHORS"],"seedEntityIds":["researcher:orcid:0000-0002-1825-0097"],"rankingMetric":null,"windowStartYear":2015,"windowEndYear":2026,"parameters":{"limit":"10"},"provenance":{"sourceType":"SCHOLARCHAIN","sourceRecordIds":["query:c52c59df8f4391dfc6c11ba7275a8e1f"],"snapshotId":null,"runId":"run:866b57475e14f1b8ca5dec038a049749","policyVersion":null,"promptVersion":"planner-prompt-v1"}}`

AnswerClaim:
`{"recordType":"AnswerClaim","schemaVersion":1,"claimId":"claim:80f181a8b2138e16d05f00b53a9988a9","text":"Josiah Carberry has 1 distinct coauthor in the 2015 to 2026 window.","evidenceIds":["evidence:4dfafd79585fb48cfa69375d82a72601"],"verificationStatus":"VERIFIED","uncertainty":"Depends on the er-v1 identity resolution policy.","provenance":{"sourceType":"SCHOLARCHAIN","sourceRecordIds":["evidence:4dfafd79585fb48cfa69375d82a72601"],"snapshotId":null,"runId":"run:866b57475e14f1b8ca5dec038a049749","policyVersion":"verify-v1","promptVersion":"verifier-prompt-v1"}}`

RunManifest:
`{"recordType":"RunManifest","schemaVersion":1,"runId":"run:866b57475e14f1b8ca5dec038a049749","jobName":"hadoop-parse-dblp","codeVersion":"git:3c00e13","configVersion":1,"configDigest":"sha256:fc97427692c441cb47c16a4c52ed9ea1aa9f4160ee2e852a3a6bf9d922b5099a","attempt":1,"inputSnapshotIds":["snapshot:dblp:2026-11-01"],"inputRunIds":[],"parameters":{"subset":"sample"}}`

## Stable ID formulas

**The hash, `H(domain, fields)`:**
1. Build the input: `domain + U+001F + fields.mkString(U+001F)`.
2. Encode it as UTF-8 and take SHA-256.
3. Write the digest as lowercase hex and keep the first 32 characters (128 bits).

Encoding rules:
- No field may contain U+001F.
- A missing optional field is `""`, so a present optional value is never empty.
- A list is written as its element count, then the elements.
- `textHash(t)` = `"sha256:" + 64 lowercase hex of SHA-256(UTF-8(NFC(t)))`.

**ID shape:**
- Namespaced IDs: `<kind>:<namespace>:<normal form>`.
- Hashed IDs: `<kind>:<32 hex>`.
- Versioned identity IDs: `<kind>:sc1:<32 hex>`.

**Work (namespace plus the source's own ID):**

| Source | Work ID |
|---|---|
| DBLP | `work:dblp:<DBLP record key>` |
| OPENALEX | `work:openalex:<W id>` |
| CROSSREF | `work:doi:<DOI>` |
| ARXIV | `work:arxiv:<arXiv id>` |
| SEMANTIC_SCHOLAR | `work:s2:<40 hex>` |
| No source ID (fallback) | `work:sc1:` + H("scholarchain/work/v1", [normalizedTitle, year or "", firstAuthorNormalizedName or ""]) |

ORCID and SCHOLARCHAIN have no work namespace.

**Researcher:**
- With a validated ORCID: `researcher:orcid:<ORCID>`.
- Otherwise: `researcher:sc1:` + H("scholarchain/researcher/v1", [anchor]). The anchor is one of:
  - `dblp-person:<person key>`
  - `openalex-author:<A id>`
  - `s2-author:<digits>`
  - a mention ID

**Hashed IDs:**

| ID | Formula |
|---|---|
| Mention | `mention:` + H("scholarchain/mention/v1", [sourceType wire, normal-form sourceRecordId, position from 0]) |
| Coauthor edge | `coauthor:` + H("scholarchain/coauthor-edge/v1", [a, b, windowStartYear, windowEndYear, policyVersion]), (a, b) the canonical pair; the inputs may come in either order |
| Chunk or profile | `chunk:` + H("scholarchain/chunk/v1", [entityId, sourceVersion, documentType wire, ordinal or "", textHash(text)]) |
| Graph edge | `edge:` + H("scholarchain/graph-edge/v1", [edgeType wire, from, to, policyVersion, n, e1..en]); (from, to) is the canonical pair for COAUTHORED_WITH, unchanged otherwise; e = provenance.sourceRecordIds, distinct and sorted |
| Evidence | `evidence:` + H("scholarchain/evidence/v1", [evidenceType wire, workId or "", sourceUri, chunkId or "", n, path nodes in order]) |
| Evidence bundle | `bundle:` + H("scholarchain/evidence-bundle/v1", [queryId, n, evidence IDs distinct and sorted]) |
| Query | `query:` + H("scholarchain/query/v1", [requestKey]), requestKey the Idempotency-Key or a request UUID generated once |
| Claim | `claim:` + H("scholarchain/claim/v1", [queryId, ordinal, textHash(text)]) |
| Run | `run:` + H("scholarchain/run/v1", [jobName, codeVersion, configVersion, configDigest, attempt, n, snapshot IDs sorted, m, input run IDs sorted, p, k1, v1, ..., kp, vp with keys sorted]) |

The run ID uses no clock value; a deliberate rerun of the same inputs increments `attempt`.

**Other namespaced IDs:**

| Kind | Forms |
|---|---|
| Venue | `venue:dblp:<stream key>`, `venue:openalex:<S id>` |
| Institution | `institution:ror:<ROR>`, `institution:openalex:<I id>`, `institution:sc1:` + H("scholarchain/institution/v1", [normalizedName, ISO alpha-2 country code or ""]) |
| Topic | `topic:openalex:<T id>`, `topic:sc1:` + H("scholarchain/topic/v1", [normalizedLabel]) |
| Snapshot | `snapshot:<datasetId>:<label>`; datasetId `^[a-z0-9]+(-[a-z0-9]+)*$`, label `^[A-Za-z0-9][A-Za-z0-9._-]*$` |

**Text normalization:** NFKD, remove `\p{M}`, lowercase with Locale.ROOT, replace each run of `[^\p{L}\p{N}]` with one space, trim.

## Pair canonicalization rule

- An undirected pair is two distinct IDs sorted ascending by `String.compareTo` (UTF-16 code units, which equals byte order for these ASCII IDs).
- The smaller ID goes in researcherA or fromId.
- Valid means `first.compareTo(second) < 0`. A self-pair or a reversed pair fails with `Rule.PairOrder`.
- This applies to CoauthorPairCandidate, CoauthorEdge and COAUTHORED_WITH GraphEdge.
- COAUTHORED_WITH is the only undirected edge class. Every other edge class keeps its direction.

## Configuration precedence

Highest first:
1. An environment override for the key: `SCHOLARCHAIN__` plus the key's segments in UPPER_SNAKE, joined by `__`. Example: `entityResolution.acceptThreshold` becomes `SCHOLARCHAIN__ENTITY_RESOLUTION__ACCEPT_THRESHOLD`. The value is taken literally, with no placeholder expansion.
2. Overlay files listed in `SCHOLARCHAIN_CONFIG_FILES` (comma-separated). A later file wins.
3. The bundled base file, classpath `scholarchain/scholarchain-v1.conf`. Every one of its values is a quoted `${VAR}` placeholder.

Rules applied after the merge:
- **Placeholders:** `${VAR}` in a value that came from a file is resolved from the environment. VAR must match `[A-Z_][A-Z0-9_]*`; no default syntax. An unset VAR is an error.
- **Versions:** every file must declare `configVersion` in {1}.
- **Unknown keys:** an unknown key in a file, or an unknown `SCHOLARCHAIN__` variable, is an error.
- **No code defaults:** nothing has a default value in code.

Constraints:
- `0 <= rejectThreshold <= llmBandMin <= llmBandMax <= acceptThreshold <= 1`.
- `graph.windowStartYear <= graph.windowEndYear`.
- Port in [1, 65535].
- Limits and sizes >= 1; retries >= 0.

`ResolvedConfig.digest` = `textHash` of the sorted `key=value` lines. This is `RunManifest.configDigest`.

## Schema versions

- All 21 record types are at schema version 1, and readers accept {1}.
- The top-level JSON is one flat object. It starts with `"recordType"` (string) and `"schemaVersion"` (integer), followed by the fields in declaration order.
- Nested records (an AuthorMention inside a WorkRecord, every Provenance) carry no envelope. Their shape is part of the parent's version, so a nested change bumps every parent.
- Option fields are always present: null for None. An absent key is a decode error.
- Enums are written as their wire names. Instants are ISO-8601 UTC with `Z`.
- Configuration schema version is 1 (`configVersion`).

## External identifier normal forms

Three forms are now aligned with `datasets/schemas/linkage-keys.md`: DOI, ORCID and OpenAlex.

**DOI**
- Steps:
  1. Trim.
  2. If it starts with one of `https://doi.org/`, `http://doi.org/`, `https://dx.doi.org/` or `http://dx.doi.org/` (case-insensitive), remove it and percent-decode the rest as UTF-8. A `+` stays a `+`; a malformed escape is rejected.
  3. Otherwise remove one leading `doi:` (case-insensitive), without decoding.
  4. Lowercase ASCII A-Z only.
  5. Require `^10\.[0-9]{4,9}(\.[0-9]+)*/\S+$`.
- Example: `https://doi.org/10.1109/DAC18072.2020.9218722` becomes `10.1109/dac18072.2020.9218722`.

**ORCID**
- Steps:
  1. Trim.
  2. Remove one `https://orcid.org/` or `http://orcid.org/` (case-insensitive).
  3. Require `^[0-9]{4}-[0-9]{4}-[0-9]{4}-[0-9]{3}[0-9Xx]$`.
  4. Uppercase a final x.
  5. Require a valid ISO 7064 MOD 11-2 check character (a value of 10 is written X).
- Input without hyphens is rejected, not repaired.

**OpenAlex**
- Steps:
  1. Trim.
  2. Remove `https://openalex.org/` or `http://openalex.org/` (case-insensitive), then one optional entity path (`works/`, `authors/`, `sources/`, `institutions/`, `publishers/`, `funders/`, `awards/`, `topics/`).
  3. Uppercase the first letter.
  4. Require `^[WASIPFGT][1-9][0-9]*$` and the letter the field expects.
- Letters per use:

  | Use | Letter |
  |---|---|
  | Works | W |
  | Author anchors | A |
  | Venues | S |
  | Institutions | I |
  | Topics | T |

- **Deliberate difference:** core rejects a leading zero after the letter, so each ID has one spelling. The manifest allows `[0-9]+`.

**DBLP record key**
- The `key` attribute, verbatim and case-sensitive.
- Matches `^[a-z]+(/[^\s/]+){2,}$` (type/stream/id, at least 3 segments) and does not start with `homepages/`.
- Also accepts `https://dblp.org/rec/<key>` or `http://`, optionally ending in `.html`, `.xml` or `.bib`.
- **Differs from the manifest** (`^[a-z]+(/[A-Za-z0-9-]+)+$`: at least 2 segments, letters, digits and hyphen only). Needs one agreed rule at T5.

**DBLP person key**
- `^homepages(/[^\s/]+){2,}$`, case-sensitive. The PID URL `https://dblp.org/pid/<pid>` maps to `homepages/<pid>`; a bare PID is rejected.
- Both sides mark this UNVERIFIED. My PID mapping comes from prior knowledge, not checked in this phase.

**DBLP stream key**
- `^[a-z]+/[^\s/]+$`: the first 2 segments of a record key.

**arXiv**
- Remove `arXiv:`, `https://arxiv.org/abs/` or `http://arxiv.org/abs/`, and any `vN` suffix.
- New scheme `^[0-9]{4}\.[0-9]{4,5}$`; old scheme `^[a-z]+(-[a-z]+)*(\.[A-Z]{2})?/[0-9]{7}$`, case kept.
- No manifest dataset uses it.

**Semantic Scholar**
- Paper ID: 40 hex, lowercased. Author ID: `^[1-9][0-9]*$`.
- No manifest dataset uses them.

**ROR**
- Remove `https://ror.org/`, `http://ror.org/` or `ror.org/`, then lowercase.
- Require `^0[0-9a-hjkmnp-tv-z]{6}[0-9]{2}$`. The checksum digits are not verified.
- The manifest carries ROR as an attribute only and calls its form unverified.

**Snapshot dataset IDs** must match the manifest's dataset ids in lowercase kebab case. T5 should check this.

## Public API summary

Wire field names are the Scala field names shown.

**`scholarchain.core.model`**
- `trait WireEnum { def wire: String }`
- `object WireEnum`:
  - `readWriter[E <: WireEnum](typeName: String, values: Array[E]): ReadWriter[E]`
  - `fromWire[E <: WireEnum](values: Array[E], s: String): Option[E]`
- Enums, all `(val wire: String) extends WireEnum`, each with a given ReadWriter:

| Enum | Wire values |
|---|---|
| `SourceType` | DBLP, OPENALEX, ORCID, CROSSREF, SEMANTIC_SCHOLAR, ARXIV, SCHOLARCHAIN |
| `MatchOutcome` | ACCEPTED, REJECTED, UNRESOLVED, CONFLICT |
| `EvidenceType` | PUBLICATION, AUTHORSHIP, COAUTHOR_EDGE, GRAPH_PATH, METRIC, TEXT_CHUNK, MATCH_DECISION |
| `CollaborationMetric` | PUBLICATION_COUNT, DISTINCT_COAUTHOR_COUNT, TOTAL_COAUTHOR_OCCURRENCES, AVERAGE_COAUTHORS_PER_PAPER, MAXIMUM_COAUTHORS_ON_ONE_PAPER, WEIGHTED_DEGREE, JOINT_PUBLICATION_COUNT, COMPONENT_SIZE, BRIDGE_SCORE, CORENESS |
| `QueryOperation` | RESOLVE_RESEARCHER, RESEARCHER_RANKING, MAXIMUM_TEAM_SIZE, DIRECT_COAUTHORS, SHORTEST_PATH, COMPONENT_LOOKUP, COMMUNITY_COMPARISON, BRIDGE_RANKING, TEMPORAL_COMPARISON, TOPIC_FILTER, INSTITUTION_FILTER, SEMANTIC_EXPLANATION |
| `VerificationStatus` | VERIFIED, PARTIALLY_SUPPORTED, UNSUPPORTED, CONFLICTING |
| `NodeClass(wire, idKind)` | Researcher/researcher, AuthorMention/mention, Work/work, Venue/venue, Institution/institution, Topic/topic, TextChunk/chunk, DatasetSnapshot/snapshot |
| `EdgeClass(wire, undirected)` | AUTHORED, RESOLVES_TO, COAUTHORED_WITH (undirected), PUBLISHED_IN, AFFILIATED_WITH, HAS_TOPIC, DERIVED_FROM, SUPPORTED_BY |
| `DocumentType` | RESEARCHER_PROFILE, COMMUNITY_SUMMARY, PAPER_ABSTRACT, COLLABORATION_PATH, TOPIC_INSTITUTION_SUMMARY |

- `object InstantWire { given ReadWriter[java.time.Instant] }`: ISO-8601 strings.
- Records, all `final case class ... derives ReadWriter`:
  - `Provenance(sourceType: SourceType, sourceRecordIds: Vector[String], snapshotId: Option[String], runId: String, policyVersion: Option[String], promptVersion: Option[String])`
  - `AuthorMention(mentionId, workId, position: Int, rawName, normalizedName, orcid: Option[String], dblpPersonKey: Option[String], openAlexAuthorId: Option[String], institutionIds: Vector[String], provenance)`
  - `WorkRecord(workId, source: SourceType, sourceRecordId, title, normalizedTitle, year: Option[Int], venueId: Option[String], doi: Option[String], arxivId: Option[String], authors: Vector[AuthorMention], abstractTextRef: Option[String], provenance)`
  - `CanonicalResearcher(researcherId, displayName, normalizedName, orcid: Option[String], dblpPersonKeys: Vector[String], openAlexAuthorIds: Vector[String], mentionIds: Vector[String], institutionIds: Vector[String], provenance)`
  - `AuthorshipRecord(researcherId, workId, mentionId, position: Int, year: Option[Int], matchConfidence: Double, provenance)`
  - `PublicationTeam(workId, year: Option[Int], researcherIds: Vector[String], teamSize: Int, provenance)`
  - `CoauthorPairCandidate(researcherA, researcherB, workId, year: Option[Int], provenance)`
  - `CoauthorEdge(edgeId, researcherA, researcherB, jointPublicationCount: Long, firstCollaborationYear: Int, lastCollaborationYear: Int, representativeWorkIds: Vector[String], windowStartYear: Int, windowEndYear: Int, provenance)`
  - `ResearcherMetrics(researcherId, publicationCount: Long, distinctCoauthorCount: Long, totalCoauthorOccurrences: Long, averageCoauthorsPerPaper: Double, maximumCoauthorsOnOnePaper: Long, maximumTeamWorkIds: Vector[String], weightedDegree: Double, componentId: String, componentSize: Long, communityId: Option[String], bridgeScore: Option[Double], coreness: Option[Int], windowStartYear: Int, windowEndYear: Int, provenance)`
  - `Venue(venueId, name, acronym: Option[String], provenance)`
  - `Institution(institutionId, name, rorId: Option[String], countryCode: Option[String], provenance)`
  - `Topic(topicId, label, normalizedLabel, parentTopicId: Option[String], provenance)`
  - `MatchDecision(sourceId, targetId, features: Map[String, Double], rulesFired: Vector[String], decision: MatchOutcome, confidence: Double, reasonCodes: Vector[String], modelId: Option[String], decidedAt: Instant, provenance)`
  - `GraphNode(nodeId, nodeClass: NodeClass, label, properties: Map[String, String], provenance)`
  - `GraphEdge(edgeId, fromId, edgeType: EdgeClass, toId, properties: Map[String, String], provenance)`
  - `EvidenceItem(evidenceId, evidenceType: EvidenceType, workId: Option[String], subjectIds: Vector[String], sourceUri, chunkId: Option[String], graphPath: Option[Vector[String]], score: Double, text: Option[String], provenance)`
  - `EvidenceBundle(bundleId, queryId, items: Vector[EvidenceItem], provenance)`
  - `QueryPlan(queryId, question, operations: Vector[QueryOperation], seedEntityIds: Vector[String], rankingMetric: Option[CollaborationMetric], windowStartYear: Option[Int], windowEndYear: Option[Int], parameters: Map[String, String], provenance)`
  - `AnswerClaim(claimId, text, evidenceIds: Vector[String], verificationStatus: VerificationStatus, uncertainty: Option[String], provenance)`
  - `AnswerResponse(queryId, answer, claims: Vector[AnswerClaim], evidenceIds: Vector[String], abstained: Boolean, uncertainty: Option[String], provenance)`
  - `RunManifest(runId, jobName, codeVersion, configVersion: Int, configDigest, attempt: Int, inputSnapshotIds: Vector[String], inputRunIds: Vector[String], parameters: Map[String, String])`
- Unlisted field types are String; `provenance` is `Provenance`.

**`scholarchain.core.ids`**
- `IdError(idType: String, input: String, reason: String)`, with `message`.
- `object IdHash`:
  - `Separator`, `HexLength = 32`, `TextHashPattern`
  - `digest(domain: String, fields: Seq[String]): String`
  - `sha256Hex(s: String): String`
  - `textHash(text: String): String`
  - `isHex32(s: String): Boolean`
- `object Normalization`: `text`, `title`, `name`, `label`, each `(s: String): String`.
- `object ExternalIds`:
  - `normalizeDoi`, `isDoi`
  - `orcidCheckCharacter(first15: String): Char`, `normalizeOrcid`, `isOrcid`
  - Letter constants: `OpenAlexWork`, `OpenAlexAuthor`, `OpenAlexSource`, `OpenAlexInstitution`, `OpenAlexPublisher`, `OpenAlexFunder`, `OpenAlexAward`, `OpenAlexTopic`
  - `normalizeOpenAlex(raw, allowed: Set[Char])`, `isOpenAlex(s, allowed)`
  - `normalizeArxiv`, `isArxiv`
  - `normalizeDblpRecordKey`, `isDblpRecordKey`
  - `normalizeDblpPersonKey`, `isDblpPersonKey`
  - `normalizeDblpStreamKey`, `isDblpStreamKey`, `dblpStreamKeyOf(recordKey)`
  - `normalizeS2PaperId`, `isS2PaperId`, `normalizeS2AuthorId`, `isS2AuthorId`
  - `normalizeRor`, `isRor`
  - Every `normalizeX` returns `Either[IdError, String]`; every `isX` returns `Boolean`.
- `object StableIds`:
  - Kind constants: `Work`, `Researcher`, `Mention`, `Venue`, `Institution`, `Topic`, `Snapshot`, `Coauthor`, `Chunk`, `Edge`, `Evidence`, `Bundle`, `Claim`, `Query`, `Run`; plus `HashedKinds` and `ScholarChainNamespace = "sc1"`.
  - Builders that return `Either[IdError, String]`:
    - `workId(source: SourceType, sourceRecordId: String)`
    - `normalizeWorkSourceId(source, raw)`
    - `researcherIdFromOrcid(raw)`
    - `scholarChainResearcherId(anchor)`
    - `venueIdFromDblpStream`, `venueIdFromOpenAlex`
    - `institutionIdFromRor`, `institutionIdFromOpenAlex`
    - `topicIdFromOpenAlex`
    - `snapshotId(datasetId, snapshotLabel)`
  - `workNamespace(source): Option[String]`
  - `object Anchor`: `dblpPerson`, `openAlexAuthor`, `s2Author`, `mention` (each returns `Either[IdError, String]`), and `isValid(anchor): Boolean`.
  - Builders that return String and throw IllegalArgumentException on a broken precondition:
    - `scholarChainWorkId(normalizedTitle: String, year: Option[Int], firstAuthorNormalizedName: Option[String])`
    - `mentionId(source: SourceType, sourceRecordId: String, position: Int)`
    - `scholarChainInstitutionId(normalizedName: String, countryCode: Option[String])`
    - `scholarChainTopicId(normalizedLabel: String)`
    - `coauthorEdgeId(researcherX: String, researcherY: String, windowStartYear: Int, windowEndYear: Int, policyVersion: String)`
    - `chunkId(entityId: String, sourceVersion: String, documentType: DocumentType, ordinal: Option[Int], textHash: String)`
    - `graphEdgeId(edgeType: EdgeClass, fromId: String, toId: String, policyVersion: String, sourceEvidence: Seq[String])`
    - `evidenceId(evidenceType: EvidenceType, workId: Option[String], sourceUri: String, chunkId: Option[String], graphPath: Option[Vector[String]])`
    - `evidenceBundleId(queryId: String, evidenceIds: Seq[String])`
    - `queryId(requestKey: String)`
    - `claimId(queryId: String, ordinal: Int, text: String)`
    - `runId(jobName: String, codeVersion: String, configVersion: Int, configDigest: String, attempt: Int, inputSnapshotIds: Seq[String], inputRunIds: Seq[String], parameters: Map[String, String])`
  - Pair helpers:
    - `canonicalPair(x, y): (String, String)` (throws on a self-pair)
    - `isCanonicalPair(first, second): Boolean`
    - `canonicalEndpoints(edgeType, fromId, toId): (String, String)`
  - Recognizers, each returning Boolean:
    - `split(id): Option[(String, String)]`
    - `isWorkId`, `isResearcherId`, `isVenueId`, `isInstitutionId`, `isTopicId`, `isSnapshotId`, `isMentionId`
    - `isCoauthorEdgeId`, `isChunkId`, `isGraphEdgeId`, `isEvidenceId`, `isBundleId`, `isClaimId`, `isQueryId`, `isRunId`
    - `isNodeIdOf(nodeClass, id)`, `nodeClassOf(id): Option[NodeClass]`, `isNodeId`, `isStableId`

**`scholarchain.core.wire`**
- `final case class RecordCodec[T](recordType: String, schemaVersion: Int, supportedVersions: Set[Int])(using val rw: ReadWriter[T])`.
  - Its companion object holds the 21 givens, found without imports.
  - `RecordCodec.V1 = Set(1)`.
- `enum WireError`, with `message`:
  - `MalformedJson(detail)`
  - `NotAnObject`
  - `MissingEnvelopeField(field)`
  - `WrongRecordType(expected, actual)`
  - `UnsupportedSchemaVersion(recordType, version, supported)`
  - `UndecodableRecord(recordType, detail)`
  - `InvalidRecord(recordType, errors: Vector[ValidationError])`
- `object Wire`:
  - `RecordTypeField = "recordType"`, `SchemaVersionField = "schemaVersion"`
  - `toJson[T: RecordCodec](t): ujson.Obj`
  - `write[T: RecordCodec](t): String`
  - `fromJson[T: RecordCodec](json: ujson.Value): Either[WireError, T]`
  - `read[T: RecordCodec](text: String): Either[WireError, T]`
  - `readValidated[T](text)(using RecordCodec[T], Validator[T]): Either[WireError, T]`
  - `fromJsonValidated[T](json)(using RecordCodec[T], Validator[T]): Either[WireError, T]`

**`scholarchain.core.validation`**
- `enum Rule`: MissingProvenance, ConfidenceOutOfRange, MalformedId, IdMismatch, PairOrder, TimeWindow, Required, Range, Consistency.
- `final case class ValidationError(path: String, rule: Rule, message: String)`, with `render`. Example path: `authors[1].provenance.runId`.
- `trait Validator[T] { def validate(t: T): Vector[ValidationError] }`.
  - Its companion object holds named givens for all 21 types: `provenance`, `authorMention`, `workRecord`, `canonicalResearcher`, `authorshipRecord`, `publicationTeam`, `coauthorPairCandidate`, `coauthorEdge`, `researcherMetrics`, `venue`, `institution`, `topic`, `matchDecision`, `graphNode`, `graphEdge`, `evidenceItem`, `evidenceBundle`, `queryPlan`, `answerClaim`, `answerResponse`, `runManifest`.
  - Also `Validator.CoauthoredWithKeys`.
- `object Validation`:
  - `validate[T: Validator](t): Either[Vector[ValidationError], T]`
  - `errors[T: Validator](t): Vector[ValidationError]`
- `Checks`: a public helper for building validators.
- Validators recompute the edge, coauthor, evidence, bundle, run and work IDs and report `IdMismatch` when they differ.

**`scholarchain.core.config`**
- Typed config:
  - `ScholarChainConfig(configVersion, application, storage, neptune, s3Vectors, entityResolution, graph, retrieval, models, operations)`
  - `ApplicationConfig(environment, region)`
  - `StorageConfig(rawBucket, curatedBucket, graphBucket, ragBucket)`
  - `NeptuneConfig(endpoint, port: Int, queryTimeoutMs: Long)`
  - `S3VectorsConfig(vectorBucket, indexes: VectorIndexesConfig(researchers, communities, abstracts, paths, topicInstitutions))`
  - `EntityResolutionConfig(policyVersion, acceptThreshold, rejectThreshold, llmBandMin, llmBandMax: Double)`
  - `GraphConfig(policyVersion, windowStartYear: Int, windowEndYear: Int, bridge: BridgeConfig(algorithm, sampleSize: Int, randomSeed: Long))`
  - `RetrievalConfig(graphLimit, vectorLimit, contextTokenBudget, maxPathDepth: Int, fusionPolicyVersion)`
  - `ModelsConfig(embeddingModel, synthesisModel, verificationModel)`
  - `OperationsConfig(synchronousDeadlineMs: Long, maxWorkflowRetries: Int, maxConcurrentLlmCalls: Int)`
- `enum ConfigError`, with `message`:
  - `Unreadable(origin, detail)`
  - `ParseFailure(origin, detail)`
  - `UnsupportedConfigVersion(origin, found: Option[String], supported)`
  - `UnknownKey(origin, key)`
  - `MissingKey(key)`
  - `MalformedPlaceholder(key, value)`
  - `UnresolvedPlaceholder(key, variable)`
  - `InvalidValue(key, value, expected)`
  - `ConstraintViolation(key, detail)`
- `ConfigFile(origin: String, text: String)`.
- `trait ConfigFileParser { def parse(file: ConfigFile): Either[ConfigError, Map[String, String]] }`.
- `ResolvedConfig(values, origins)`, with `canonicalText` and `digest`.
- `object ConfigLoader`:
  - Constants: `SupportedConfigVersions`, `ConfigVersionKey`, `OverlayFilesEnvVar`, `OverrideEnvPrefix`, `BaseResource`, `EnvironmentOrigin`
  - `enum ValueKind`; `Keys: Vector[(String, ValueKind)]`, 37 keys
  - `envVarFor(key)`
  - `resolvePlaceholders(key, value, env)`
  - `resolve(base, overlays, env, parser): Either[Vector[ConfigError], ResolvedConfig]`
  - `load(base, overlays, env, parser): Either[Vector[ConfigError], ScholarChainConfig]`
  - `loadFromProcess(parser)`
  - `decode(rc)`
  - `readFile(path)`, `readResource(name)`
- Placeholder variables used by the base file:
  - Spec names: RAW_BUCKET, CURATED_BUCKET, GRAPH_BUCKET, RAG_BUCKET, NEPTUNE_ENDPOINT, VECTOR_BUCKET, EMBEDDING_MODEL_ID, SYNTHESIS_MODEL_ID, VERIFICATION_MODEL_ID.
  - Added: SCHOLARCHAIN_ENVIRONMENT, AWS_REGION, NEPTUNE_PORT, NEPTUNE_QUERY_TIMEOUT_MS, VECTOR_INDEX_RESEARCHERS, VECTOR_INDEX_COMMUNITIES, VECTOR_INDEX_ABSTRACTS, VECTOR_INDEX_PATHS, VECTOR_INDEX_TOPIC_INSTITUTIONS, ER_POLICY_VERSION, ER_ACCEPT_THRESHOLD, ER_REJECT_THRESHOLD, ER_LLM_BAND_MIN, ER_LLM_BAND_MAX, GRAPH_POLICY_VERSION, GRAPH_WINDOW_START_YEAR, GRAPH_WINDOW_END_YEAR, BRIDGE_ALGORITHM, BRIDGE_SAMPLE_SIZE, BRIDGE_RANDOM_SEED, RETRIEVAL_GRAPH_LIMIT, RETRIEVAL_VECTOR_LIMIT, RETRIEVAL_CONTEXT_TOKEN_BUDGET, RETRIEVAL_MAX_PATH_DEPTH, FUSION_POLICY_VERSION, SYNC_DEADLINE_MS, MAX_WORKFLOW_RETRIES, MAX_CONCURRENT_LLM_CALLS.

## Known unresolved dataset questions (from the core side)

1. **DBLP record key pattern:** core and manifest disagree on segment count and allowed characters. See the normal forms section.
2. **OpenAlex leading zero:** core rejects it, the manifest allows it.
3. **DBLP person key form and the PID URL mapping:** unverified on both sides. dataset-engineer lists this as Q-DBLP-2.
4. **ROR checksum:** not verified. ROR is carried as an attribute only.
5. **Non-ASCII DOI case folding:** core follows the manifest and lowercases ASCII only (Q-LINK-1).
6. **Unused normal forms:** arXiv and Semantic Scholar are defined in core but not used by any selected dataset. They are harmless and can be removed if never selected.