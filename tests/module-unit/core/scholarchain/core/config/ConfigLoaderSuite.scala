package scholarchain.core.config

import munit.FunSuite

/** Test-only parser for the flat HOCON subset used by the bundled base file: one `path = value` per
  * line, value a double-quoted string without escapes or a bare scalar, `#` and `//` comments. It
  * stands in for the production HOCON parser until that library is wired.
  */
object FlatTestParser extends ConfigFileParser:
  private val Line = "^([A-Za-z][A-Za-z0-9]*(?:\\.[A-Za-z][A-Za-z0-9]*)*)\\s*=\\s*(.*)$".r
  private val Quoted = "^\"([^\"\\\\]*)\"$".r
  private val Bare = "^[A-Za-z0-9._:/-]+$".r

  def parse(file: ConfigFile): Either[ConfigError, Map[String, String]] =
    val entries = file.text.linesIterator.zipWithIndex
      .map((l, i) => (l.trim, i + 1))
      .filterNot((l, _) => l.isEmpty || l.startsWith("#") || l.startsWith("//"))
      .map { (l, n) =>
        l match
          case Line(k, Quoted(v))            => Right(k -> v)
          case Line(k, v) if Bare.matches(v) => Right(k -> v)
          case _ => Left(ConfigError.ParseFailure(file.origin, s"line $n: '$l'"))
      }
      .toVector
    entries.collectFirst { case Left(e) => e } match
      case Some(e) => Left(e)
      case None    =>
        val kvs = entries.collect { case Right(kv) => kv }
        val dup = kvs.groupBy(_._1).collectFirst { case (k, vs) if vs.size > 1 => k }
        dup match
          case Some(k) => Left(ConfigError.ParseFailure(file.origin, s"duplicate key $k"))
          case None    => Right(kvs.toMap)

class ConfigLoaderSuite extends FunSuite:
  import ConfigLoader.*

  /** One value per key: an overlay file that defines every key, as an environment file would. */
  private val fullValues: Map[String, String] = Map(
    "application.environment" -> "dev",
    "application.region" -> "test-region-1",
    "storage.rawBucket" -> "raw-bucket",
    "storage.curatedBucket" -> "curated-bucket",
    "storage.graphBucket" -> "graph-bucket",
    "storage.ragBucket" -> "rag-bucket",
    "neptune.endpoint" -> "graph.example.invalid",
    "neptune.port" -> "8182",
    "neptune.queryTimeoutMs" -> "5000",
    "s3Vectors.vectorBucket" -> "vector-bucket",
    "s3Vectors.indexes.researchers" -> "researcher-profile-v1",
    "s3Vectors.indexes.communities" -> "collaboration-community-v1",
    "s3Vectors.indexes.abstracts" -> "paper-abstract-v1",
    "s3Vectors.indexes.paths" -> "collaboration-path-v1",
    "s3Vectors.indexes.topicInstitutions" -> "topic-institution-summary-v1",
    "entityResolution.policyVersion" -> "er-v1",
    "entityResolution.acceptThreshold" -> "0.93",
    "entityResolution.rejectThreshold" -> "0.35",
    "entityResolution.llmBandMin" -> "0.65",
    "entityResolution.llmBandMax" -> "0.93",
    "graph.policyVersion" -> "graph-v1",
    "graph.windowStartYear" -> "2015",
    "graph.windowEndYear" -> "2026",
    "graph.bridge.algorithm" -> "sampled-betweenness",
    "graph.bridge.sampleSize" -> "256",
    "graph.bridge.randomSeed" -> "42",
    "retrieval.graphLimit" -> "100",
    "retrieval.vectorLimit" -> "50",
    "retrieval.contextTokenBudget" -> "12000",
    "retrieval.maxPathDepth" -> "6",
    "retrieval.fusionPolicyVersion" -> "fusion-v1",
    "models.embeddingModel" -> "embedding-model-x",
    "models.synthesisModel" -> "synthesis-model-x",
    "models.verificationModel" -> "verification-model-x",
    "operations.synchronousDeadlineMs" -> "15000",
    "operations.maxWorkflowRetries" -> "2",
    "operations.maxConcurrentLlmCalls" -> "8"
  )

  private def file(origin: String, kv: Map[String, String], version: String = "1") =
    ConfigFile(
      origin,
      (s"configVersion = $version" +: kv.toSeq.sorted.map((k, v) => s"""$k = "$v""""))
        .mkString("\n")
    )

  private val baseFile: ConfigFile =
    readResource(BaseResource).fold(e => sys.error(e.message), identity)

  private val overlay = file("dev.conf", fullValues)

  private def loadWith(
      overlays: Seq[ConfigFile],
      env: Map[String, String]
  ): Either[Vector[ConfigError], ScholarChainConfig] =
    load(baseFile, overlays, env, FlatTestParser)

  test("the bundled base file declares every key with a placeholder and nothing else") {
    val parsed = FlatTestParser.parse(baseFile).fold(e => fail(e.message), identity)
    assertEquals(parsed.get(ConfigVersionKey), Some("1"))
    assertEquals((parsed - ConfigVersionKey).keySet, Keys.map(_._1).toSet)
    (parsed - ConfigVersionKey).foreach((k, v) =>
      assert(v.matches("^\\$\\{[A-Z_][A-Z0-9_]*\\}$"), s"$k must be a lone placeholder, got '$v'")
    )
  }

  test("an overlay that sets every key loads with no environment at all") {
    val cfg = loadWith(Seq(overlay), Map.empty).fold(e => fail(e.map(_.message).toString), identity)
    assertEquals(cfg.configVersion, 1)
    assertEquals(cfg.entityResolution.acceptThreshold, 0.93)
    assertEquals(cfg.graph.windowStartYear, 2015)
    assertEquals(cfg.graph.bridge, BridgeConfig("sampled-betweenness", 256, 42L))
    assertEquals(cfg.neptune.port, 8182)
    assertEquals(cfg.s3Vectors.indexes.topicInstitutions, "topic-institution-summary-v1")
  }

  test("base placeholders resolve from the environment when no overlay sets the key") {
    val partial = file("partial.conf", fullValues - "storage.rawBucket" - "models.embeddingModel")
    val env = Map("RAW_BUCKET" -> "raw-from-env", "EMBEDDING_MODEL_ID" -> "emb-from-env")
    val cfg = loadWith(Seq(partial), env).fold(e => fail(e.toString), identity)
    assertEquals(cfg.storage.rawBucket, "raw-from-env")
    assertEquals(cfg.models.embeddingModel, "emb-from-env")
  }

  test("an unset placeholder variable is an error naming the variable") {
    val partial = file("partial.conf", fullValues - "storage.rawBucket")
    assertEquals(
      loadWith(Seq(partial), Map.empty),
      Left(Vector(ConfigError.UnresolvedPlaceholder("storage.rawBucket", "RAW_BUCKET")))
    )
  }

  test("precedence: environment override > later overlay > earlier overlay > base") {
    val later = file("experiment.conf", Map("entityResolution.acceptThreshold" -> "0.95"))
    val cfg1 = loadWith(Seq(overlay, later), Map.empty).fold(e => fail(e.toString), identity)
    assertEquals(cfg1.entityResolution.acceptThreshold, 0.95)
    val cfg0 = loadWith(Seq(later, overlay), Map.empty).fold(e => fail(e.toString), identity)
    assertEquals(cfg0.entityResolution.acceptThreshold, 0.93, "order of overlays matters")
    val env = Map(envVarFor("entityResolution.acceptThreshold") -> "0.97")
    val cfg2 = loadWith(Seq(overlay, later), env).fold(e => fail(e.toString), identity)
    assertEquals(cfg2.entityResolution.acceptThreshold, 0.97)
    val rc = resolve(baseFile, Seq(overlay, later), env, FlatTestParser).toOption.get
    assertEquals(
      rc.origins("entityResolution.acceptThreshold"),
      envVarFor("entityResolution.acceptThreshold")
    )
    assertEquals(rc.origins("storage.rawBucket"), "dev.conf")
  }

  test("environment override names are UPPER_SNAKE segments joined by __") {
    assertEquals(
      envVarFor("entityResolution.acceptThreshold"),
      "SCHOLARCHAIN__ENTITY_RESOLUTION__ACCEPT_THRESHOLD"
    )
    assertEquals(
      envVarFor("s3Vectors.indexes.topicInstitutions"),
      "SCHOLARCHAIN__S3_VECTORS__INDEXES__TOPIC_INSTITUTIONS"
    )
    assertEquals(envVarFor("graph.bridge.sampleSize"), "SCHOLARCHAIN__GRAPH__BRIDGE__SAMPLE_SIZE")
    assertEquals(Keys.map((k, _) => envVarFor(k)).distinct.size, Keys.size)
  }

  test("environment overrides are literal: no placeholder expansion") {
    val env = Map(envVarFor("storage.rawBucket") -> "${NOT_EXPANDED}")
    val cfg = loadWith(Seq(overlay), env).fold(e => fail(e.toString), identity)
    assertEquals(cfg.storage.rawBucket, "${NOT_EXPANDED}")
  }

  test("unknown keys are rejected, in files and as SCHOLARCHAIN__ variables") {
    val typo = file("typo.conf", fullValues + ("entityResolution.acceptTreshold" -> "0.9"))
    assertEquals(
      loadWith(Seq(typo), Map.empty),
      Left(Vector(ConfigError.UnknownKey("typo.conf", "entityResolution.acceptTreshold")))
    )
    assertEquals(
      loadWith(Seq(overlay), Map("SCHOLARCHAIN__NOPE" -> "1")),
      Left(Vector(ConfigError.UnknownKey(EnvironmentOrigin, "SCHOLARCHAIN__NOPE")))
    )
    assert(loadWith(Seq(overlay), Map(OverlayFilesEnvVar -> "a.conf")).isRight, "not an override")
  }

  test("every file must declare a supported configVersion") {
    assertEquals(
      loadWith(Seq(file("v2.conf", fullValues, version = "2")), Map.empty),
      Left(Vector(ConfigError.UnsupportedConfigVersion("v2.conf", Some("2"), Set(1))))
    )
    val noVersion = ConfigFile("nov.conf", "storage.rawBucket = \"x\"")
    assertEquals(
      loadWith(Seq(noVersion), Map.empty),
      Left(Vector(ConfigError.UnsupportedConfigVersion("nov.conf", None, Set(1))))
    )
  }

  test("parse failures are reported with their origin") {
    val bad = ConfigFile("bad.conf", "configVersion = 1\nstorage { rawBucket = x }")
    assert(loadWith(Seq(bad), Map.empty).left.exists(_.head.isInstanceOf[ConfigError.ParseFailure]))
  }

  test("placeholder grammar") {
    val env = Map("A" -> "x", "B_2" -> "y")
    assertEquals(resolvePlaceholders("k", "${A}-${B_2}", env), Right("x-y"))
    assertEquals(resolvePlaceholders("k", "plain $ text", env), Right("plain $ text"))
    assertEquals(
      resolvePlaceholders("k", "${a}", env),
      Left(ConfigError.MalformedPlaceholder("k", "${a}"))
    )
    assertEquals(
      resolvePlaceholders("k", "${A", env),
      Left(ConfigError.MalformedPlaceholder("k", "${A"))
    )
    assertEquals(
      resolvePlaceholders("k", "${A:-d}", env),
      Left(ConfigError.MalformedPlaceholder("k", "${A:-d}"))
    )
    assertEquals(
      resolvePlaceholders("k", "${C}", env),
      Left(ConfigError.UnresolvedPlaceholder("k", "C"))
    )
    assertEquals(resolvePlaceholders("k", "${A}", Map("A" -> "$1\\x")), Right("$1\\x"))
  }

  test("typed decoding rejects ill-typed and out-of-range values") {
    def withValue(k: String, v: String) =
      loadWith(Seq(file("x.conf", fullValues.updated(k, v))), Map.empty)
    assertEquals(
      withValue("neptune.port", "eighty"),
      Left(Vector(ConfigError.InvalidValue("neptune.port", "eighty", "an integer in [1, 65535]")))
    )
    assert(withValue("neptune.port", "70000").isLeft)
    assert(withValue("entityResolution.acceptThreshold", "1.2").isLeft)
    assert(withValue("entityResolution.acceptThreshold", "NaN").isLeft)
    assert(withValue("retrieval.graphLimit", "0").isLeft)
    assert(withValue("graph.bridge.sampleSize", "-1").isLeft)
    assert(withValue("operations.maxWorkflowRetries", "0").isRight)
    assert(withValue("application.region", " ").isLeft)
  }

  test("graph window: start year after end year is rejected") {
    val inverted = fullValues.updated("graph.windowStartYear", "2027")
    assertEquals(
      loadWith(Seq(file("x.conf", inverted)), Map.empty),
      Left(
        Vector(
          ConfigError.ConstraintViolation(
            "graph.windowStartYear",
            "start year 2027 exceeds end year 2026"
          )
        )
      )
    )
    assert(
      loadWith(
        Seq(file("x.conf", fullValues.updated("graph.windowStartYear", "2026"))),
        Map.empty
      ).isRight
    )
  }

  test("entity-resolution bands must be ordered") {
    val bad = fullValues.updated("entityResolution.llmBandMin", "0.30")
    assertEquals(
      loadWith(Seq(file("x.conf", bad)), Map.empty).left.map(_.map(_.productPrefix)),
      Left(Vector("ConstraintViolation"))
    )
    val crossed = fullValues.updated("entityResolution.llmBandMax", "0.99")
    assert(loadWith(Seq(file("x.conf", crossed)), Map.empty).isLeft)
  }

  test("config digest is deterministic and order-independent") {
    val a = resolve(baseFile, Seq(overlay), Map.empty, FlatTestParser).toOption.get
    val b = resolve(
      baseFile,
      Seq(file("other-origin.conf", fullValues)),
      Map.empty,
      FlatTestParser
    ).toOption.get
    assertEquals(a.digest, b.digest, "origins do not enter the digest")
    assert(a.digest.startsWith("sha256:"))
    val c = resolve(
      baseFile,
      Seq(file("x.conf", fullValues.updated("graph.windowEndYear", "2025"))),
      Map.empty,
      FlatTestParser
    ).toOption.get
    assertNotEquals(a.digest, c.digest)
  }

  test("readFile reports an unreadable path") {
    assert(readFile(java.nio.file.Path.of("/nonexistent/scholarchain.conf")).isLeft)
    assert(readResource("scholarchain/missing.conf").isLeft)
  }
