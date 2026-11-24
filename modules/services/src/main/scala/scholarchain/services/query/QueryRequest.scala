package scholarchain.services.query

import java.text.Normalizer
import java.time.Instant
import scholarchain.core.ids.{ExportHashFields, IdHash}
import scholarchain.core.model.{AnswerResponse, CollaborationMetric, ResearcherMetrics}
import scholarchain.core.wire.StrictJson.{ReadWriter, write}
import scholarchain.services.http.{ApiError, RequestContext}

enum QueryMode(val wire: String) derives ReadWriter:
  case Synchronous extends QueryMode("synchronous")
  case Asynchronous extends QueryMode("asynchronous")

enum QueryRetrievalMode(val wire: String) derives ReadWriter:
  case GraphOnly extends QueryRetrievalMode("graph-only")
  case VectorOnly extends QueryRetrievalMode("vector-only")
  case Fused extends QueryRetrievalMode("fused")
  case Hybrid extends QueryRetrievalMode("hybrid")

final case class QueryConstraints(
    yearFrom: Option[Int],
    yearTo: Option[Int],
    topics: Vector[String],
    institutions: Vector[String],
    venues: Vector[String]
) derives ReadWriter

final case class QueryAnalysis(
    rankingMetric: Option[CollaborationMetric],
    includeTeamSize: Boolean,
    includeBridgeMetrics: Boolean,
    includeCommunities: Boolean,
    includePaths: Boolean
) derives ReadWriter

final case class QueryRetrieval(
    mode: QueryRetrievalMode,
    graphLimit: Int,
    vectorLimit: Int,
    maxPathDepth: Int
) derives ReadWriter

final case class QueryOutput(
    includeEvidence: Boolean,
    includeScores: Boolean,
    includeUncertainty: Boolean
) derives ReadWriter

final case class QueryRequest(
    schemaVersion: Int,
    question: String,
    mode: QueryMode,
    constraints: QueryConstraints,
    analysis: QueryAnalysis,
    retrieval: QueryRetrieval,
    output: QueryOutput
) derives ReadWriter

private[query] final case class RequestedRetrieval(
    mode: QueryRetrievalMode,
    graphLimit: Option[Int],
    vectorLimit: Option[Int],
    maxPathDepth: Option[Int]
) derives ReadWriter:
  def resolve(limits: QueryRequestLimits): Either[ApiError, QueryRetrieval] =
    val graph = graphLimit.getOrElse(limits.graphLimit)
    val vector = vectorLimit.getOrElse(limits.vectorLimit)
    val depth = maxPathDepth.getOrElse(limits.maxPathDepth)
    if !limits.retrievalModes(mode) then Left(ApiError.UnsupportedRetrievalMode)
    else
      Either.cond(
        graph <= limits.graphLimit && vector <= limits.vectorLimit && depth <= limits.maxPathDepth,
        QueryRetrieval(mode, graph, vector, depth),
        ApiError.InvalidRequest
      )

private[query] final case class QueryIntent(
    schemaVersion: Int,
    question: String,
    mode: QueryMode,
    constraints: QueryConstraints,
    analysis: QueryAnalysis,
    retrieval: RequestedRetrieval,
    output: QueryOutput
) derives ReadWriter:
  def digest: String = IdHash.textHash(write(this))

  def resolve(limits: QueryRequestLimits): Either[ApiError, QueryRequest] =
    retrieval
      .resolve(limits)
      .map(QueryRequest(schemaVersion, question, mode, constraints, analysis, _, output))

final case class QueryRequestLimits(
    graphLimit: Int = 100,
    vectorLimit: Int = 50,
    maxPathDepth: Int = 6,
    retrievalModes: Set[QueryRetrievalMode] =
      Set(QueryRetrievalMode.GraphOnly, QueryRetrievalMode.VectorOnly, QueryRetrievalMode.Fused)
):
  require(graphLimit >= 1 && graphLimit <= 1000)
  require(vectorLimit >= 1 && vectorLimit <= 200)
  require(maxPathDepth >= 1 && maxPathDepth <= 12)
  require(retrievalModes.nonEmpty)

final case class QueryExecutionInput(
    queryId: String,
    request: QueryRequest,
    context: RequestContext,
    deadline: Instant
)

final case class QueryResearcher(
    displayName: String,
    metrics: ResearcherMetrics,
    claimIds: Vector[String]
)

final case class QueryExecutionResult(
    answer: AnswerResponse,
    researchers: Vector[QueryResearcher] = Vector.empty
)

/** Executes a query at most once per admitted session. Adapters must bound each dependency call by
  * the remaining time and respect interruption. Caller identity is already authenticated.
  */
trait QueryExecution:
  def execute(input: QueryExecutionInput): Either[ApiError, QueryExecutionResult]

object QueryRequest:
  val Version = 1

  private[query] def decode(document: ujson.Obj): Either[ApiError, QueryIntent] =
    val fields = new Fields(document)
    for
      _ <- fields.allow(
        Set("schemaVersion", "question", "mode", "constraints", "analysis", "retrieval", "output")
      )
      version <- fields.int("schemaVersion", Version)
      _ <- Either.cond(version == Version, (), ApiError.UnsupportedConstraint)
      question <- fields.requiredText("question", 4096)
      mode <- fields.choice(
        "mode",
        QueryMode.values,
        _.wire,
        QueryMode.Synchronous,
        ApiError.InvalidRequest
      )
      constraints <- fields.section("constraints").flatMap(readConstraints)
      analysis <- fields.section("analysis").flatMap(readAnalysis)
      retrieval <- fields.section("retrieval").flatMap(readRetrieval)
      output <- fields.section("output").flatMap(readOutput)
    yield QueryIntent(version, question, mode, constraints, analysis, retrieval, output)

  private def readConstraints(fields: Fields): Either[ApiError, QueryConstraints] =
    for
      _ <- fields.allow(
        Set("yearFrom", "yearTo", "topics", "institutions", "venues"),
        ApiError.UnsupportedConstraint
      )
      from <- fields.optionalInt("yearFrom")
      to <- fields.optionalInt("yearTo")
      _ <- Either.cond(
        (from.toVector ++ to.toVector).forall(year => year >= 1000 && year <= 3000) &&
          from.forall(start => to.forall(_ >= start)),
        (),
        ApiError.InvalidRequest
      )
      topics <- fields.texts("topics")
      institutions <- fields.texts("institutions")
      venues <- fields.texts("venues")
    yield QueryConstraints(from, to, topics, institutions, venues)

  private def readAnalysis(fields: Fields): Either[ApiError, QueryAnalysis] =
    for
      _ <- fields.allow(
        Set(
          "rankingMetric",
          "includeTeamSize",
          "includeBridgeMetrics",
          "includeCommunities",
          "includePaths"
        )
      )
      metric <- fields.optionalText("rankingMetric", 64).flatMap {
        case None       => Right(None)
        case Some(wire) =>
          CollaborationMetric.values
            .find(_.wire == wire)
            .toRight(ApiError.UnsupportedConstraint)
            .map(Some(_))
      }
      teamSize <- fields.bool("includeTeamSize", false)
      bridge <- fields.bool("includeBridgeMetrics", false)
      communities <- fields.bool("includeCommunities", false)
      paths <- fields.bool("includePaths", false)
    yield QueryAnalysis(metric, teamSize, bridge, communities, paths)

  private def readRetrieval(fields: Fields): Either[ApiError, RequestedRetrieval] =
    for
      _ <- fields.allow(Set("mode", "graphLimit", "vectorLimit", "maxPathDepth"))
      mode <- fields.choice(
        "mode",
        QueryRetrievalMode.values,
        _.wire,
        QueryRetrievalMode.Fused,
        ApiError.UnsupportedRetrievalMode
      )
      graph <- fields.limit("graphLimit", 1000)
      vector <- fields.limit("vectorLimit", 200)
      depth <- fields.limit("maxPathDepth", 12)
    yield RequestedRetrieval(mode, graph, vector, depth)

  private def readOutput(fields: Fields): Either[ApiError, QueryOutput] =
    for
      _ <- fields.allow(Set("includeEvidence", "includeScores", "includeUncertainty"))
      evidence <- fields.bool("includeEvidence", true)
      scores <- fields.bool("includeScores", true)
      uncertainty <- fields.bool("includeUncertainty", true)
    yield QueryOutput(evidence, scores, uncertainty)

  private class Fields(document: ujson.Obj):
    def allow(
        names: Set[String],
        error: ApiError = ApiError.InvalidRequest
    ): Either[ApiError, Unit] =
      Either.cond(document.obj.keysIterator.forall(names), (), error)

    private def optional[A](name: String)(
        decode: PartialFunction[ujson.Value, A]
    ): Either[ApiError, Option[A]] =
      document.obj.get(name) match
        case None        => Right(None)
        case Some(value) => decode.lift(value).map(Some(_)).toRight(ApiError.InvalidRequest)

    def section(name: String): Either[ApiError, Fields] =
      optional(name) { case obj: ujson.Obj => new Fields(obj) }
        .map(_.getOrElse(new Fields(ujson.Obj())))

    def optionalInt(name: String): Either[ApiError, Option[Int]] =
      optional(name) { case ujson.Num(value) if value.isValidInt => value.toInt }

    def int(name: String, default: Int): Either[ApiError, Int] =
      optionalInt(name).map(_.getOrElse(default))

    def limit(name: String, max: Int): Either[ApiError, Option[Int]] =
      optionalInt(name).flatMap(value =>
        Either.cond(value.forall(v => v >= 1 && v <= max), value, ApiError.InvalidRequest)
      )

    def bool(name: String, default: Boolean): Either[ApiError, Boolean] =
      optional(name) { case ujson.Bool(value) => value }.map(_.getOrElse(default))

    def optionalText(name: String, limit: Int): Either[ApiError, Option[String]] =
      optional(name)(text(limit))

    def requiredText(name: String, limit: Int): Either[ApiError, String] =
      optionalText(name, limit).flatMap(_.toRight(ApiError.InvalidRequest))

    def texts(name: String): Either[ApiError, Vector[String]] =
      val decode = text(160)
      optional(name) {
        case ujson.Arr(values) if values.size <= 16 && values.forall(decode.isDefinedAt) =>
          values.iterator.map(decode).toVector.distinct.sorted
      }.map(_.getOrElse(Vector.empty))

    def choice[A](
        name: String,
        supported: Array[A],
        wire: A => String,
        default: A,
        error: ApiError
    ): Either[ApiError, A] =
      optionalText(name, 64).flatMap {
        case None        => Right(default)
        case Some(value) => supported.find(wire(_) == value).toRight(error)
      }

    private def text(limit: Int): PartialFunction[ujson.Value, String] =
      Function.unlift {
        case ujson.Str(value) if value.length <= limit && ExportHashFields.valid(value) =>
          val normalized = Normalizer.normalize(value.strip(), Normalizer.Form.NFC)
          Option.when(normalized.nonEmpty && normalized.length <= limit)(normalized)
        case _ => None
      }
