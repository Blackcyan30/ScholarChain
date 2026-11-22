package scholarchain.core.config

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}

import scala.util.Try

import scholarchain.core.ids.IdHash

/** Why configuration could not be loaded. */
enum ConfigError:
  case Unreadable(origin: String, detail: String)
  case ParseFailure(origin: String, detail: String)
  case UnsupportedConfigVersion(origin: String, found: Option[String], supported: Set[Int])
  case UnknownKey(origin: String, key: String)
  case MissingKey(key: String)
  case MalformedPlaceholder(key: String, value: String)
  case UnresolvedPlaceholder(key: String, variable: String)
  case InvalidValue(key: String, value: String, expected: String)
  case ConstraintViolation(key: String, detail: String)

  def message: String = this match
    case Unreadable(o, d)                  => s"cannot read $o: $d"
    case ParseFailure(o, d)                => s"cannot parse $o: $d"
    case UnsupportedConfigVersion(o, f, s) =>
      s"$o declares configVersion ${f.getOrElse("<missing>")}; supported: ${s.mkString(", ")}"
    case UnknownKey(o, k)            => s"unknown configuration key '$k' in $o"
    case MissingKey(k)               => s"missing configuration key '$k'"
    case MalformedPlaceholder(k, v)  => s"$k: malformed placeholder in '$v'; use $${VAR}"
    case UnresolvedPlaceholder(k, v) => s"$k: environment variable $v is not set"
    case InvalidValue(k, v, e)       => s"$k: '$v' is not $e"
    case ConstraintViolation(k, d)   => s"$k: $d"

/** One configuration file's text and where it came from (a path or classpath resource). */
final case class ConfigFile(origin: String, text: String)

/** The one seam to a file format. parse returns the file's leaves as a flat map from dotted key
  * path (for example `entityResolution.acceptThreshold`) to the scalar's text, unresolved: a quoted
  * `"${VAR}"` comes back as the literal text `${VAR}`. A parser must not perform its own
  * substitution or read the environment, and must fail on lists or format-level substitutions.
  */
trait ConfigFileParser:
  def parse(file: ConfigFile): Either[ConfigError, Map[String, String]]

/** Merged, placeholder-resolved values with the origin of each value. */
final case class ResolvedConfig(values: Map[String, String], origins: Map[String, String]):

  /** Canonical text: `key=value` lines sorted by key, joined with `\n`. */
  def canonicalText: String = values.toSeq.sortBy(_._1).map((k, v) => s"$k=$v").mkString("\n")

  /** The RunManifest.configDigest of this configuration: IdHash.textHash(canonicalText). */
  def digest: String = IdHash.textHash(canonicalText)

/** Loads [[ScholarChainConfig]] from versioned files plus environment variables.
  *
  * Precedence, highest first:
  *   1. Environment override variable of the key: `SCHOLARCHAIN__` + the key's segments in
  *      UPPER_SNAKE case joined by `__`, for example `entityResolution.acceptThreshold` ->
  *      `SCHOLARCHAIN__ENTITY_RESOLUTION__ACCEPT_THRESHOLD`. Taken literally (no placeholders).
  *   2. Overlay files in the order listed in `SCHOLARCHAIN_CONFIG_FILES` (comma-separated paths); a
  *      later file overrides an earlier one.
  *   3. The base file bundled in core, classpath resource `scholarchain/scholarchain-v1.conf`.
  *
  * After merging, each file-sourced value has its `${VAR}` placeholders (VAR matching
  * `[A-Z_][A-Z0-9_]*`) replaced with environment variable VAR; an unset variable is an error.
  * Placeholders of a value that a higher layer overrode are never resolved. Every file must declare
  * a supported `configVersion`; a key unknown to the schema, in a file or as a `SCHOLARCHAIN__`
  * variable, is an error. No value has a default in code.
  */
object ConfigLoader:
  val SupportedConfigVersions: Set[Int] = Set(1)
  val ConfigVersionKey = "configVersion"
  val OverlayFilesEnvVar = "SCHOLARCHAIN_CONFIG_FILES"
  val OverrideEnvPrefix = "SCHOLARCHAIN__"
  val BaseResource = "scholarchain/scholarchain-v1.conf"
  val EnvironmentOrigin = "environment"

  enum ValueKind:
    case Text, IntNumber, LongNumber, DoubleNumber

  import ValueKind.*

  /** Every key of schema version 1 and its value kind. */
  val Keys: Vector[(String, ValueKind)] = Vector(
    "application.environment" -> Text,
    "application.region" -> Text,
    "storage.rawBucket" -> Text,
    "storage.curatedBucket" -> Text,
    "storage.graphBucket" -> Text,
    "storage.ragBucket" -> Text,
    "neptune.endpoint" -> Text,
    "neptune.port" -> IntNumber,
    "neptune.queryTimeoutMs" -> LongNumber,
    "s3Vectors.vectorBucket" -> Text,
    "s3Vectors.indexes.researchers" -> Text,
    "s3Vectors.indexes.communities" -> Text,
    "s3Vectors.indexes.abstracts" -> Text,
    "s3Vectors.indexes.paths" -> Text,
    "s3Vectors.indexes.topicInstitutions" -> Text,
    "entityResolution.policyVersion" -> Text,
    "entityResolution.acceptThreshold" -> DoubleNumber,
    "entityResolution.rejectThreshold" -> DoubleNumber,
    "entityResolution.llmBandMin" -> DoubleNumber,
    "entityResolution.llmBandMax" -> DoubleNumber,
    "graph.policyVersion" -> Text,
    "graph.windowStartYear" -> IntNumber,
    "graph.windowEndYear" -> IntNumber,
    "graph.bridge.algorithm" -> Text,
    "graph.bridge.sampleSize" -> IntNumber,
    "graph.bridge.randomSeed" -> LongNumber,
    "retrieval.graphLimit" -> IntNumber,
    "retrieval.vectorLimit" -> IntNumber,
    "retrieval.contextTokenBudget" -> IntNumber,
    "retrieval.maxPathDepth" -> IntNumber,
    "retrieval.fusionPolicyVersion" -> Text,
    "models.embeddingModel" -> Text,
    "models.synthesisModel" -> Text,
    "models.verificationModel" -> Text,
    "operations.synchronousDeadlineMs" -> LongNumber,
    "operations.maxWorkflowRetries" -> IntNumber,
    "operations.maxConcurrentLlmCalls" -> IntNumber
  )

  private val KeySet = Keys.map(_._1).toSet

  private def upperSnake(segment: String): String =
    segment.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toUpperCase(java.util.Locale.ROOT)

  /** Environment override variable name of a key. */
  def envVarFor(key: String): String =
    OverrideEnvPrefix + key.split('.').map(upperSnake).mkString("__")

  private lazy val KeyByEnvVar: Map[String, String] = Keys.map((k, _) => envVarFor(k) -> k).toMap

  private val Placeholder = "\\$\\{([^}]*)\\}".r
  private val VarName = "^[A-Z_][A-Z0-9_]*$".r

  /** Replaces `${VAR}` placeholders from env. A `${` without a closing brace, or a name outside
    * `[A-Z_][A-Z0-9_]*`, is malformed.
    */
  def resolvePlaceholders(
      key: String,
      value: String,
      env: Map[String, String]
  ): Either[ConfigError, String] =
    val names = Placeholder.findAllMatchIn(value).map(_.group(1)).toVector
    val stripped = Placeholder.replaceAllIn(value, "")
    if stripped.contains("${") || names.exists(n => !VarName.matches(n)) then
      Left(ConfigError.MalformedPlaceholder(key, value))
    else
      names.find(n => !env.contains(n)) match
        case Some(missing) => Left(ConfigError.UnresolvedPlaceholder(key, missing))
        case None          =>
          Right(
            Placeholder.replaceAllIn(
              value,
              m => scala.util.matching.Regex.quoteReplacement(env(m.group(1)))
            )
          )

  /** Parses, version-checks, merges and resolves; does not decode types. */
  def resolve(
      base: ConfigFile,
      overlays: Seq[ConfigFile],
      env: Map[String, String],
      parser: ConfigFileParser
  ): Either[Vector[ConfigError], ResolvedConfig] =
    val parsed = (base +: overlays).map(f => f -> parser.parse(f))
    val parseErrors = parsed.collect { case (_, Left(e)) => e }.toVector
    if parseErrors.nonEmpty then Left(parseErrors)
    else
      val files = parsed.collect { case (f, Right(m)) => f -> m }
      val fileErrors = files.flatMap((f, m) => checkFile(f, m)).toVector
      val envOverrides = env.filter((k, _) => k.startsWith(OverrideEnvPrefix))
      val envErrors = envOverrides.keys.toVector.sorted
        .filterNot(KeyByEnvVar.contains)
        .map(ConfigError.UnknownKey(EnvironmentOrigin, _))
      if fileErrors.nonEmpty || envErrors.nonEmpty then Left(fileErrors ++ envErrors)
      else
        // (value, origin, fromFile) with later layers overriding earlier ones.
        val fromFiles = files.foldLeft(Map.empty[String, (String, String, Boolean)]) {
          case (acc, (f, m)) =>
            acc ++ (m - ConfigVersionKey).map((k, v) => k -> (v, f.origin, true))
        }
        val merged = fromFiles ++ envOverrides.map((n, v) => KeyByEnvVar(n) -> (v, n, false))
        val missing = Keys.map(_._1).filterNot(merged.contains).map(ConfigError.MissingKey(_))
        val resolved = merged.toVector.sortBy(_._1).map { case (k, (v, origin, fromFile)) =>
          (if fromFile then resolvePlaceholders(k, v, env) else Right(v)).map(r => (k, r, origin))
        }
        val placeholderErrors = resolved.collect { case Left(e) => e }
        if missing.nonEmpty || placeholderErrors.nonEmpty then Left(missing ++ placeholderErrors)
        else
          val ok = resolved.collect { case Right(t) => t }
          Right(
            ResolvedConfig(ok.map(t => t._1 -> t._2).toMap, ok.map(t => t._1 -> t._3).toMap)
          )

  private def checkFile(f: ConfigFile, m: Map[String, String]): Vector[ConfigError] =
    val version = m.get(ConfigVersionKey)
    val versionError =
      if version.flatMap(_.trim.toIntOption).exists(SupportedConfigVersions.contains) then None
      else Some(ConfigError.UnsupportedConfigVersion(f.origin, version, SupportedConfigVersions))
    val unknown = (m.keySet - ConfigVersionKey).toVector.sorted
      .filterNot(KeySet.contains)
      .map(ConfigError.UnknownKey(f.origin, _))
    versionError.toVector ++ unknown

  /** Full load: [[resolve]], then typed decoding and constraint checks. */
  def load(
      base: ConfigFile,
      overlays: Seq[ConfigFile],
      env: Map[String, String],
      parser: ConfigFileParser
  ): Either[Vector[ConfigError], ScholarChainConfig] =
    resolve(base, overlays, env, parser).flatMap(decode)

  /** Load for a running process (`env` defaults to the process environment; tests inject one): base
    * file from the classpath, overlays from the files listed in SCHOLARCHAIN_CONFIG_FILES, and the
    * process environment.
    */
  def loadFromProcess(
      parser: ConfigFileParser,
      env: Map[String, String] = sys.env
  ): Either[Vector[ConfigError], ScholarChainConfig] =
    val overlayPaths = env
      .get(OverlayFilesEnvVar)
      .map(_.split(',').map(_.trim).filter(_.nonEmpty).toVector)
      .getOrElse(Vector.empty)
    val files = (readResource(BaseResource) +: overlayPaths.map(p => readFile(Path.of(p))))
    val errors = files.collect { case Left(e) => e }
    if errors.nonEmpty then Left(errors)
    else
      val ok = files.collect { case Right(f) => f }
      load(ok.head, ok.tail, env, parser)

  def readFile(path: Path): Either[ConfigError, ConfigFile] =
    Try(Files.readString(path, StandardCharsets.UTF_8)).toEither
      .map(ConfigFile(path.toString, _))
      .left
      .map(e => ConfigError.Unreadable(path.toString, e.toString))

  def readResource(name: String): Either[ConfigError, ConfigFile] =
    Option(getClass.getClassLoader.getResourceAsStream(name)) match
      case None     => Left(ConfigError.Unreadable(s"classpath:$name", "resource not found"))
      case Some(in) =>
        Try(try new String(in.readAllBytes(), StandardCharsets.UTF_8)
        finally in.close()).toEither
          .map(ConfigFile(s"classpath:$name", _))
          .left
          .map(e => ConfigError.Unreadable(s"classpath:$name", e.toString))

  // Typed decoding --------------------------------------------------------------------------

  /** Decodes resolved values into [[ScholarChainConfig]] and checks every constraint. */
  def decode(rc: ResolvedConfig): Either[Vector[ConfigError], ScholarChainConfig] =
    val d = Decoder(rc.values)
    val cfg = ScholarChainConfig(
      configVersion = 1,
      application =
        ApplicationConfig(d.text("application.environment"), d.text("application.region")),
      storage = StorageConfig(
        d.text("storage.rawBucket"),
        d.text("storage.curatedBucket"),
        d.text("storage.graphBucket"),
        d.text("storage.ragBucket")
      ),
      neptune = NeptuneConfig(
        d.text("neptune.endpoint"),
        d.int("neptune.port", 1, 65535),
        d.long("neptune.queryTimeoutMs", 1)
      ),
      s3Vectors = S3VectorsConfig(
        d.text("s3Vectors.vectorBucket"),
        VectorIndexesConfig(
          d.text("s3Vectors.indexes.researchers"),
          d.text("s3Vectors.indexes.communities"),
          d.text("s3Vectors.indexes.abstracts"),
          d.text("s3Vectors.indexes.paths"),
          d.text("s3Vectors.indexes.topicInstitutions")
        )
      ),
      entityResolution = EntityResolutionConfig(
        d.text("entityResolution.policyVersion"),
        d.unit("entityResolution.acceptThreshold"),
        d.unit("entityResolution.rejectThreshold"),
        d.unit("entityResolution.llmBandMin"),
        d.unit("entityResolution.llmBandMax")
      ),
      graph = GraphConfig(
        d.text("graph.policyVersion"),
        d.int("graph.windowStartYear", Int.MinValue, Int.MaxValue),
        d.int("graph.windowEndYear", Int.MinValue, Int.MaxValue),
        BridgeConfig(
          d.text("graph.bridge.algorithm"),
          d.int("graph.bridge.sampleSize", 1, Int.MaxValue),
          d.long("graph.bridge.randomSeed", Long.MinValue)
        )
      ),
      retrieval = RetrievalConfig(
        d.int("retrieval.graphLimit", 1, Int.MaxValue),
        d.int("retrieval.vectorLimit", 1, Int.MaxValue),
        d.int("retrieval.contextTokenBudget", 1, Int.MaxValue),
        d.int("retrieval.maxPathDepth", 1, Int.MaxValue),
        d.text("retrieval.fusionPolicyVersion")
      ),
      models = ModelsConfig(
        d.text("models.embeddingModel"),
        d.text("models.synthesisModel"),
        d.text("models.verificationModel")
      ),
      operations = OperationsConfig(
        d.long("operations.synchronousDeadlineMs", 1),
        d.int("operations.maxWorkflowRetries", 0, Int.MaxValue),
        d.int("operations.maxConcurrentLlmCalls", 1, Int.MaxValue)
      )
    )
    val errors = d.errors ++ (if d.errors.isEmpty then crossChecks(cfg) else Vector.empty)
    if errors.isEmpty then Right(cfg) else Left(errors)

  private def crossChecks(c: ScholarChainConfig): Vector[ConfigError] =
    val er = c.entityResolution
    val bands = Vector(
      "entityResolution.rejectThreshold" -> er.rejectThreshold,
      "entityResolution.llmBandMin" -> er.llmBandMin,
      "entityResolution.llmBandMax" -> er.llmBandMax,
      "entityResolution.acceptThreshold" -> er.acceptThreshold
    )
    val bandErrors = bands.sliding(2).collect {
      case Vector((k1, v1), (k2, v2)) if v1 > v2 =>
        ConfigError.ConstraintViolation(k1, s"$k1 ($v1) must be <= $k2 ($v2)")
    }
    val window =
      if c.graph.windowStartYear <= c.graph.windowEndYear then None
      else
        Some(
          ConfigError.ConstraintViolation(
            "graph.windowStartYear",
            s"start year ${c.graph.windowStartYear} exceeds end year ${c.graph.windowEndYear}"
          )
        )
    bandErrors.toVector ++ window

  /** Collects decode errors while producing placeholder values for failed fields. */
  private final class Decoder(values: Map[String, String]):
    private val buf = Vector.newBuilder[ConfigError]
    def errors: Vector[ConfigError] = buf.result()

    private def raw(key: String): Option[String] =
      val v = values.get(key)
      if v.isEmpty then buf += ConfigError.MissingKey(key)
      v

    def text(key: String): String =
      raw(key) match
        case Some(v) if v.trim.nonEmpty => v
        case Some(v)                    =>
          buf += ConfigError.InvalidValue(key, v, "a non-blank string")
          ""
        case None => ""

    def int(key: String, min: Int, max: Int): Int =
      raw(key).fold(0) { v =>
        v.trim.toIntOption.filter(n => n >= min && n <= max) match
          case Some(n) => n
          case None    =>
            buf += ConfigError.InvalidValue(key, v, s"an integer in [$min, $max]")
            0
      }

    def long(key: String, min: Long): Long =
      raw(key).fold(0L) { v =>
        v.trim.toLongOption.filter(_ >= min) match
          case Some(n) => n
          case None    =>
            buf += ConfigError.InvalidValue(key, v, s"an integer >= $min")
            0L
      }

    def unit(key: String): Double =
      raw(key).fold(0.0) { v =>
        v.trim.toDoubleOption.filter(d => !d.isNaN && d >= 0.0 && d <= 1.0) match
          case Some(d) => d
          case None    =>
            buf += ConfigError.InvalidValue(key, v, "a number in [0, 1]")
            0.0
      }
