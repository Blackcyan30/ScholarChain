package scholarchain.contracts

import java.nio.charset.StandardCharsets
import java.nio.file.Files

import scholarchain.contracts.ContractSupport.*
import scholarchain.core.config.*
import scholarchain.core.ids.IdHash

/** Configuration contract (spec "Phase 3": environment variables plus versioned HOCON, nothing
  * hardcoded; MODULE.md "Configuration precedence"), using the bundled base file and the real HOCON
  * parser through the public API only.
  */
class ConfigContractSuite extends munit.FunSuite {

  private val parser = HoconConfigFileParser

  /** A value for every placeholder variable the base file uses (MODULE.md list, 37). */
  private val fullEnv: Map[String, String] = Map(
    "RAW_BUCKET" -> "contract-raw",
    "CURATED_BUCKET" -> "contract-curated",
    "GRAPH_BUCKET" -> "contract-graph",
    "RAG_BUCKET" -> "contract-rag",
    "NEPTUNE_ENDPOINT" -> "neptune.contract.invalid",
    "VECTOR_BUCKET" -> "contract-vectors",
    "EMBEDDING_MODEL_ID" -> "contract-embedding-model",
    "SYNTHESIS_MODEL_ID" -> "contract-synthesis-model",
    "VERIFICATION_MODEL_ID" -> "contract-verification-model",
    "SCHOLARCHAIN_ENVIRONMENT" -> "test",
    "AWS_REGION" -> "us-east-2",
    "NEPTUNE_PORT" -> "8182",
    "NEPTUNE_QUERY_TIMEOUT_MS" -> "30000",
    "VECTOR_INDEX_RESEARCHERS" -> "researchers",
    "VECTOR_INDEX_COMMUNITIES" -> "communities",
    "VECTOR_INDEX_ABSTRACTS" -> "abstracts",
    "VECTOR_INDEX_PATHS" -> "paths",
    "VECTOR_INDEX_TOPIC_INSTITUTIONS" -> "topic-institutions",
    "ER_POLICY_VERSION" -> "er-v1",
    "ER_ACCEPT_THRESHOLD" -> "0.9",
    "ER_REJECT_THRESHOLD" -> "0.2",
    "ER_LLM_BAND_MIN" -> "0.4",
    "ER_LLM_BAND_MAX" -> "0.8",
    "GRAPH_POLICY_VERSION" -> "graph-v1",
    "GRAPH_WINDOW_START_YEAR" -> "2010",
    "GRAPH_WINDOW_END_YEAR" -> "2024",
    "BRIDGE_ALGORITHM" -> "sampled-betweenness",
    "BRIDGE_SAMPLE_SIZE" -> "100",
    "BRIDGE_RANDOM_SEED" -> "42",
    "RETRIEVAL_GRAPH_LIMIT" -> "50",
    "RETRIEVAL_VECTOR_LIMIT" -> "20",
    "RETRIEVAL_CONTEXT_TOKEN_BUDGET" -> "4000",
    "RETRIEVAL_MAX_PATH_DEPTH" -> "4",
    "FUSION_POLICY_VERSION" -> "fusion-v1",
    "SYNC_DEADLINE_MS" -> "25000",
    "MAX_WORKFLOW_RETRIES" -> "3",
    "MAX_CONCURRENT_LLM_CALLS" -> "4"
  )

  private val AcceptKey = "entityResolution.acceptThreshold"
  private val AcceptEnv = "SCHOLARCHAIN__ENTITY_RESOLUTION__ACCEPT_THRESHOLD"

  private lazy val base: ConfigFile = ConfigLoader.readResource(ConfigLoader.BaseResource) match {
    case Right(f)  => f
    case Left(err) => fail(s"base resource unreadable: $err")
  }

  private def overlay(origin: String, body: String): ConfigFile = ConfigFile(origin, body)

  private def load(
      overlays: Seq[ConfigFile] = Seq.empty,
      env: Map[String, String] = fullEnv,
      baseFile: ConfigFile = base
  ) = ConfigLoader.load(baseFile, overlays.toList, env, parser)

  private def resolve(overlays: Seq[ConfigFile] = Seq.empty, env: Map[String, String] = fullEnv) =
    ConfigLoader.resolve(base, overlays.toList, env, parser)

  private def loaded(
      overlays: Seq[ConfigFile] = Seq.empty,
      env: Map[String, String] = fullEnv
  ): ScholarChainConfig = load(overlays, env) match {
    case Right(c)   => c
    case Left(errs) => fail(errs.map(_.message).mkString("; "))
  }

  private def errorsOf(r: Either[Vector[ConfigError], ?]): Vector[ConfigError] = r match {
    case Left(errs) => errs
    case Right(v)   => fail(s"expected config errors, got $v")
  }

  // The base file -------------------------------------------------------------------

  test("the documented key table has 37 keys") {
    assertEquals(ConfigLoader.Keys.size, 37)
    assertEquals(ConfigLoader.Keys.map(_._1).distinct.size, 37)
  }

  test("the bundled base file declares every key, each value a quoted ${VAR} placeholder") {
    val values = parser.parse(base) match {
      case Right(m)  => m
      case Left(err) => fail(err.message)
    }
    val keys = ConfigLoader.Keys.map(_._1).toSet
    assertEquals(values.keySet - ConfigLoader.ConfigVersionKey, keys)
    assertEquals(values.get(ConfigLoader.ConfigVersionKey), Some("1"))
    val placeholder = "^\\$\\{[A-Z_][A-Z0-9_]*\\}$".r
    (values - ConfigLoader.ConfigVersionKey).foreach { (k, v) =>
      assert(placeholder.matches(v), s"$k = $v is not a placeholder")
    }
    val vars = (values - ConfigLoader.ConfigVersionKey).values.map(_.drop(2).dropRight(1)).toSet
    assertEquals(vars, fullEnv.keySet)
  }

  test("the base file plus the environment loads") {
    val c = loaded()
    assertEquals(c.storage.rawBucket, "contract-raw")
    assertEquals(c.neptune.port, 8182)
    assertEquals(c.entityResolution.acceptThreshold, 0.9)
    assertEquals(c.graph.windowStartYear, 2010)
    assertEquals(c.graph.bridge.randomSeed, 42L)
    assertEquals(c.s3Vectors.indexes.topicInstitutions, "topic-institutions")
  }

  // Precedence ----------------------------------------------------------------------

  private val overlay95 =
    overlay("overlay-a.conf", "configVersion = 1\nentityResolution { acceptThreshold = 0.95 }")
  private val overlay97 =
    overlay("overlay-b.conf", "configVersion = 1\nentityResolution.acceptThreshold = 0.97")

  test("precedence: overlay over base") {
    assertEquals(loaded(Seq(overlay95)).entityResolution.acceptThreshold, 0.95)
  }

  test("precedence: a later overlay over an earlier one") {
    assertEquals(loaded(Seq(overlay95, overlay97)).entityResolution.acceptThreshold, 0.97)
    assertEquals(loaded(Seq(overlay97, overlay95)).entityResolution.acceptThreshold, 0.95)
  }

  test("precedence: an environment override over every overlay") {
    assertEquals(ConfigLoader.envVarFor(AcceptKey), AcceptEnv)
    val env = fullEnv + (AcceptEnv -> "0.99")
    assertEquals(loaded(Seq(overlay95, overlay97), env).entityResolution.acceptThreshold, 0.99)
    assertEquals(loaded(Seq.empty, env).entityResolution.acceptThreshold, 0.99)
  }

  test("precedence: origins record where each winning value came from") {
    val rc =
      resolve(Seq(overlay95), fullEnv + ("SCHOLARCHAIN__STORAGE__RAW_BUCKET" -> "env-raw")) match {
        case Right(r)   => r
        case Left(errs) => fail(errs.map(_.message).mkString("; "))
      }
    assertEquals(rc.values(AcceptKey), "0.95")
    assertEquals(rc.origins(AcceptKey), "overlay-a.conf")
    assertEquals(rc.values("storage.rawBucket"), "env-raw")
    // MODULE.md does not say which: the generic origin or the variable's own name.
    val envOrigins = Set(ConfigLoader.EnvironmentOrigin, "SCHOLARCHAIN__STORAGE__RAW_BUCKET")
    assert(envOrigins.contains(rc.origins("storage.rawBucket")), rc.origins("storage.rawBucket"))
  }

  test("an environment override is literal: no placeholder expansion") {
    val env = fullEnv + ("SCHOLARCHAIN__GRAPH__POLICY_VERSION" -> "${GRAPH_POLICY_VERSION}")
    assertEquals(loaded(Seq.empty, env).graph.policyVersion, "${GRAPH_POLICY_VERSION}")
  }

  test("a winning override means the shadowed base placeholder need not be set") {
    val env = (fullEnv - "RAW_BUCKET") + ("SCHOLARCHAIN__STORAGE__RAW_BUCKET" -> "env-raw")
    assertEquals(loaded(Seq.empty, env).storage.rawBucket, "env-raw")
  }

  // Placeholders --------------------------------------------------------------------

  test("an unset ${VAR} fails with UnresolvedPlaceholder naming key and variable") {
    val errs = errorsOf(load(env = fullEnv - "RAW_BUCKET"))
    assert(
      errs.contains(ConfigError.UnresolvedPlaceholder("storage.rawBucket", "RAW_BUCKET")),
      errs.map(_.message).mkString("; ")
    )
  }

  test("an unset ${VAR} in an overlay fails too") {
    val o =
      overlay("o.conf", "configVersion = 1\nstorage { rawBucket = \"${CONTRACT_UNSET_VAR}\" }")
    val errs = errorsOf(load(Seq(o)))
    assert(
      errs.contains(ConfigError.UnresolvedPlaceholder("storage.rawBucket", "CONTRACT_UNSET_VAR")),
      errs.map(_.message).mkString("; ")
    )
  }

  test("a malformed placeholder or default syntax is rejected") {
    Seq("${lower}", "${RAW_BUCKET:-fallback}", "${}", "${RAW BUCKET}").foreach { v =>
      val o = overlay("o.conf", s"configVersion = 1\nstorage { rawBucket = \"$v\" }")
      val errs = errorsOf(load(Seq(o)))
      assert(errs.nonEmpty, v)
      assert(errs.exists(_.message.contains("storage.rawBucket")), s"$v: ${errs.map(_.message)}")
    }
  }

  test("an empty base and no overlays: every key is MissingKey (nothing has a code default)") {
    val empty = ConfigFile("empty-base.conf", "configVersion = 1")
    val errs = errorsOf(ConfigLoader.load(empty, Nil, fullEnv, parser))
    val missing = errs.collect { case ConfigError.MissingKey(k) => k }.toSet
    assertEquals(missing, ConfigLoader.Keys.map(_._1).toSet)
  }

  test("no typed config class has a default parameter value") {
    val classes = Seq(
      "ScholarChainConfig",
      "ApplicationConfig",
      "StorageConfig",
      "NeptuneConfig",
      "S3VectorsConfig",
      "VectorIndexesConfig",
      "EntityResolutionConfig",
      "GraphConfig",
      "BridgeConfig",
      "RetrievalConfig",
      "ModelsConfig",
      "OperationsConfig"
    )
    classes.foreach { c =>
      val companion = Class.forName(s"scholarchain.core.config.$c$$")
      val defaults = companion.getMethods.map(_.getName).filter(_.contains("default"))
      assert(defaults.isEmpty, s"$c has code defaults: ${defaults.mkString(", ")}")
    }
  }

  // Unknown keys and versions -------------------------------------------------------

  test("an unknown key in an overlay is UnknownKey") {
    val o = overlay("typo.conf", "configVersion = 1\nstorage { coldBucket = \"x\" }")
    val errs = errorsOf(load(Seq(o)))
    assert(errs.contains(ConfigError.UnknownKey("typo.conf", "storage.coldBucket")), errs.toString)
    val o2 = overlay("typo2.conf", "configVersion = 1\nentityResolutoin.acceptThreshold = 0.9")
    val errs2 = errorsOf(load(Seq(o2)))
    assert(
      errs2.exists {
        case ConfigError.UnknownKey(_, k) => k == "entityResolutoin.acceptThreshold"
        case _                            => false
      },
      errs2.toString
    )
  }

  test("an unknown SCHOLARCHAIN__ environment variable is an error") {
    val errs = errorsOf(load(env = fullEnv + ("SCHOLARCHAIN__STORAGE__COLD_BUCKET" -> "x")))
    assert(errs.exists(_.isInstanceOf[ConfigError.UnknownKey]), errs.toString)
  }

  test("an overlay without configVersion, or with an unsupported one, is rejected") {
    val none = overlay("noversion.conf", "entityResolution.acceptThreshold = 0.95")
    assert(errorsOf(load(Seq(none))).exists {
      case ConfigError.UnsupportedConfigVersion("noversion.conf", None, _) => true
      case _                                                               => false
    })
    val two = overlay("v2.conf", "configVersion = 2\nentityResolution.acceptThreshold = 0.95")
    assert(errorsOf(load(Seq(two))).exists {
      case ConfigError.UnsupportedConfigVersion("v2.conf", Some("2"), _) => true
      case _                                                             => false
    })
    assertEquals(ConfigLoader.SupportedConfigVersions, Set(1))
  }

  // Typed values and constraints ----------------------------------------------------

  test("a non-numeric value for a numeric key is InvalidValue") {
    val errs = errorsOf(load(env = fullEnv + ("NEPTUNE_PORT" -> "eighty")))
    assert(errs.exists(_.isInstanceOf[ConfigError.InvalidValue]), errs.toString)
  }

  test("threshold ordering, window order, port range and limits are enforced") {
    val cases = Seq(
      "ER_REJECT_THRESHOLD" -> "0.95", // reject above accept
      "ER_LLM_BAND_MIN" -> "0.85", // band min above band max
      "ER_ACCEPT_THRESHOLD" -> "1.5",
      "ER_REJECT_THRESHOLD" -> "-0.1",
      "GRAPH_WINDOW_START_YEAR" -> "2025",
      "NEPTUNE_PORT" -> "0",
      "NEPTUNE_PORT" -> "65536",
      "RETRIEVAL_GRAPH_LIMIT" -> "0",
      "BRIDGE_SAMPLE_SIZE" -> "0",
      "MAX_WORKFLOW_RETRIES" -> "-1"
    )
    cases.foreach { (k, v) =>
      val r = load(env = fullEnv + (k -> v))
      assert(r.isLeft, s"$k=$v was accepted")
    }
    assert(load(env = fullEnv + ("MAX_WORKFLOW_RETRIES" -> "0")).isRight, "retries 0 is allowed")
    assert(load(env = fullEnv + ("GRAPH_WINDOW_START_YEAR" -> "2024")).isRight, "one-year window")
  }

  // Digest and process loading -----------------------------------------------------

  test("the digest is deterministic, textHash of the sorted canonical text, and value sensitive") {
    def rc(env: Map[String, String]) = resolve(Seq.empty, env).toOption.get
    val a = rc(fullEnv)
    val b = rc(scala.collection.immutable.ListMap(fullEnv.toSeq.reverse*).toMap)
    assertEquals(a.digest, b.digest)
    assertEquals(a.digest, IdHash.textHash(a.canonicalText))
    assertEquals(a.digest, textHashOf(a.canonicalText))
    val lines = a.canonicalText.linesIterator.filter(_.nonEmpty).toVector
    assertEquals(lines, lines.sorted)
    assert(lines.contains("storage.rawBucket=contract-raw"), lines.mkString("\n"))
    assertNotEquals(rc(fullEnv + ("RAW_BUCKET" -> "other")).digest, a.digest)
  }

  test("loadFromProcess reads overlays from SCHOLARCHAIN_CONFIG_FILES, later file winning") {
    val dir = Files.createTempDirectory("sc-contract-config")
    val f1 = dir.resolve("one.conf")
    val f2 = dir.resolve("two.conf")
    Files.writeString(
      f1,
      "configVersion = 1\nentityResolution.acceptThreshold = 0.95\n",
      StandardCharsets.UTF_8
    )
    Files.writeString(
      f2,
      "configVersion = 1\nentityResolution.acceptThreshold = 0.97\n",
      StandardCharsets.UTF_8
    )
    try {
      val env = fullEnv + (ConfigLoader.OverlayFilesEnvVar -> s"$f1,$f2")
      assertEquals(ConfigLoader.OverlayFilesEnvVar, "SCHOLARCHAIN_CONFIG_FILES")
      ConfigLoader.loadFromProcess(parser, env) match {
        case Right(c)   => assertEquals(c.entityResolution.acceptThreshold, 0.97)
        case Left(errs) => fail(errs.toString)
      }
      val missing =
        fullEnv + (ConfigLoader.OverlayFilesEnvVar -> dir.resolve("absent.conf").toString)
      assert(ConfigLoader.loadFromProcess(parser, missing).isLeft, "a missing overlay file loaded")
    } finally {
      Files.deleteIfExists(f1); Files.deleteIfExists(f2); Files.deleteIfExists(dir)
    }
  }
}
