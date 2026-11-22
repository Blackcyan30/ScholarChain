package scholarchain.core.config

import java.nio.file.Files

import munit.FunSuite

class HoconConfigFileParserSuite extends FunSuite:
  import ConfigLoader.*

  private def parse(text: String) = HoconConfigFileParser.parse(ConfigFile("t.conf", text))

  private val baseFile = readResource(BaseResource).fold(e => sys.error(e.message), identity)

  /** Environment that satisfies every placeholder of the bundled base file. */
  private val baseEnv: Map[String, String] =
    val parsed = HoconConfigFileParser.parse(baseFile).fold(e => sys.error(e.message), identity)
    val values = Map(
      "application.environment" -> "dev",
      "application.region" -> "us-east-2",
      "neptune.port" -> "8182",
      "neptune.queryTimeoutMs" -> "5000",
      "entityResolution.acceptThreshold" -> "0.93",
      "entityResolution.rejectThreshold" -> "0.35",
      "entityResolution.llmBandMin" -> "0.65",
      "entityResolution.llmBandMax" -> "0.93",
      "graph.windowStartYear" -> "2015",
      "graph.windowEndYear" -> "2026",
      "graph.bridge.sampleSize" -> "256",
      "graph.bridge.randomSeed" -> "42",
      "retrieval.graphLimit" -> "100",
      "retrieval.vectorLimit" -> "50",
      "retrieval.contextTokenBudget" -> "12000",
      "retrieval.maxPathDepth" -> "6",
      "operations.synchronousDeadlineMs" -> "15000",
      "operations.maxWorkflowRetries" -> "2",
      "operations.maxConcurrentLlmCalls" -> "8"
    )
    (parsed - ConfigVersionKey).map { (k, v) =>
      val name = v.stripPrefix("${").stripSuffix("}")
      name -> values.getOrElse(k, s"$k-value")
    }

  test("flattens objects and dotted paths to key -> text, numbers use HOCON text") {
    val r = parse("""a.b = x
                    |c { d = 1, e = 0.5, f = true, g { h = "q" } }
                    |""".stripMargin)
    assertEquals(
      r,
      Right(Map("a.b" -> "x", "c.d" -> "1", "c.e" -> "0.5", "c.f" -> "true", "c.g.h" -> "q"))
    )
  }

  test("a quoted placeholder stays literal text") {
    assertEquals(parse("""k = "${RAW_BUCKET}" """), Right(Map("k" -> "${RAW_BUCKET}")))
  }

  test("an unquoted substitution is rejected, even when the variable is set") {
    assert(parse("k = ${RAW_BUCKET}").left.exists(_.isInstanceOf[ConfigError.ParseFailure]))
    assert(parse("a = 1\nk = ${a}").left.exists(_.isInstanceOf[ConfigError.ParseFailure]))
  }

  test("lists, nulls and syntax errors are rejected with the file origin") {
    for text <- Seq("k = [1, 2]", "o { k = [] }", "k = null", "k = = 1", "k = \"open") do
      parse(text) match
        case Left(ConfigError.ParseFailure("t.conf", _)) => ()
        case other => fail(s"expected ParseFailure for '$text', got $other")
  }

  test("the bundled scholarchain-v1.conf parses: version 1 plus only placeholders") {
    val parsed = HoconConfigFileParser.parse(baseFile).fold(e => fail(e.message), identity)
    assertEquals(parsed.get(ConfigVersionKey), Some("1"))
    assertEquals((parsed - ConfigVersionKey).keySet, Keys.map(_._1).toSet)
    (parsed - ConfigVersionKey).foreach((k, v) =>
      assert(v.matches("^\\$\\{[A-Z_][A-Z0-9_]*\\}$"), s"$k: '$v'")
    )
  }

  test("loadFromProcess: base file plus environment placeholders, injected environment") {
    val cfg = loadFromProcess(HoconConfigFileParser, baseEnv)
      .fold(e => fail(e.map(_.message).toString), identity)
    assertEquals(cfg.application.region, "us-east-2")
    assertEquals(cfg.entityResolution.acceptThreshold, 0.93)
    assertEquals(cfg.graph.windowStartYear, 2015)
    assertEquals(cfg.neptune.port, 8182)
  }

  test("loadFromProcess: overlay file then SCHOLARCHAIN__ override, and a missing variable") {
    val dir = Files.createTempDirectory("scholarchain-config")
    val overlay = dir.resolve("prod.conf")
    Files.writeString(overlay, "configVersion = 1\ngraph.windowStartYear = 2018\n")
    val env = baseEnv +
      (OverlayFilesEnvVar -> overlay.toString) +
      ("SCHOLARCHAIN__GRAPH__WINDOW_END_YEAR" -> "2024")
    val cfg = loadFromProcess(HoconConfigFileParser, env)
      .fold(e => fail(e.map(_.message).toString), identity)
    assertEquals(cfg.graph.windowStartYear, 2018)
    assertEquals(cfg.graph.windowEndYear, 2024)

    assertEquals(
      loadFromProcess(HoconConfigFileParser, baseEnv - "RAW_BUCKET"),
      Left(Vector(ConfigError.UnresolvedPlaceholder("storage.rawBucket", "RAW_BUCKET")))
    )
    val missing =
      loadFromProcess(HoconConfigFileParser, baseEnv + (OverlayFilesEnvVar -> "/no/such.conf"))
    assert(missing.left.exists(_.head.isInstanceOf[ConfigError.Unreadable]))
  }
