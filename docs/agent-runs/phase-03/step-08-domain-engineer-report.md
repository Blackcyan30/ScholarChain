HARNESS: claude-code
MODEL: sonnet (standard tier)
STATUS: COMPLETE
OWNER: domain-engineer
WORK ORDER: P03-T8 (group B)
FILES CREATED: modules/core/src/main/scala/scholarchain/core/config/HoconConfigFileParser.scala; tests/module-unit/core/scholarchain/core/config/HoconConfigFileParserSuite.scala
FILES MODIFIED: modules/core/.../config/ConfigLoader.scala; modules/core/.../ids/ExternalIds.scala; modules/core/.../ids/StableIds.scala; tests/module-unit/core/.../ids/ExternalIdsSuite.scala; tests/module-unit/core/.../ids/StableIdsSuite.scala
COMMANDS RUN: `source toolchain/env.sh; sbt fmt` ok; `sbt check` success (Total 82, Failed 0, Passed 82; markTestRun passed)
TEST RESULTS: 82 passed (was 74)
VALIDATION RESULTS: DBLP record key `^[a-z]+(/[^\s/]+)+$`, verbatim, not `homepages/`. ms/Ley2006, ms/Brown92, dblpnote/error, dblpnote/neverpublished are valid and have no stream. conf/kdd/SmithJ19 gives stream conf/kdd. HOCON parser: no resolve(), unquoted substitutions, lists and nulls are ParseFailure, quoted "${VAR}" stays literal. The bundled scholarchain-v1.conf and loadFromProcess with an injected env, overlay file, SCHOLARCHAIN__ override and missing variable are all tested.
ASSUMPTIONS: HOCON renders numbers normalized (0.50 reads as 0.5); harmless because the loader decodes types.
RISKS: HOCON `include` is not blocked (the base and overlays are trusted). FlatTestParser is kept in ConfigLoaderSuite. Wire examples unchanged. Public API changes for MODULE.md:
1. new `object HoconConfigFileParser extends ConfigFileParser`
2. `ConfigLoader.loadFromProcess(parser, env: Map[String,String] = sys.env)`
3. `ExternalIds.dblpStreamKeyOf(String): Either[IdError, Option[String]]` (was Either[IdError, String])
4. `ExternalIds.normalizeDblpRecordKey` now accepts 2 or more segments
5. new `StableIds.venueIdFromDblpRecordKey(String): Either[IdError, Option[String]]`
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: T9 test-engineer contract tests (the dblpStreamKeyOf return type changed; nothing in modules/ or tests/ outside core consumed it), T5a linkage-key alignment, T10 docs.