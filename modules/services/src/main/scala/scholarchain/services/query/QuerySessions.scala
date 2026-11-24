package scholarchain.services.query

import java.time.Instant
import scala.util.control.NonFatal
import scholarchain.core.ids.{ExportHashFields, IdHash, StableIds}
import scholarchain.core.model.InstantWire.given
import scholarchain.core.wire.StrictJson.{ReadWriter, read, write}
import scholarchain.services.http.{ApiError, Caller, DependencyCircuit, RequestContext}
import scholarchain.services.read.ReadExecutor.retryDependency
import scholarchain.storage.dynamodb.{DynamoStore, StoredItem, TableKey, WriteResult}

private[query] enum JobState(val stage: String) derives ReadWriter:
  case QUEUED extends JobState("QUEUED")
  case RUNNING extends JobState("QUERY_EXECUTION")
  case SUCCEEDED extends JobState("COMPLETE")
  case FAILED extends JobState("FAILED")

  def pending: Boolean = this == QUEUED || this == RUNNING

private[query] final case class QuerySession(
    queryId: String,
    scope: String,
    digest: String,
    mode: QueryMode,
    retrieval: QueryRetrieval,
    submissionToken: String,
    requestId: String,
    traceId: String,
    createdAt: Instant,
    updatedAt: Instant,
    deadline: Instant,
    state: JobState,
    admissionRejected: Boolean = false,
    errorCode: Option[String] = None,
    result: Option[ujson.Obj] = None
) derives ReadWriter:
  def jobId: String = s"job-${queryId.stripPrefix("query:")}"
  def statusUrl: String = s"/v1/jobs/$jobId"
  def error: ApiError =
    errorCode.flatMap(code => ApiError.values.find(_.code == code)).getOrElse(ApiError.Internal)

private[query] final case class SessionRow(session: QuerySession, revision: Long)

/** One conditional row binds the idempotency digest, owner, audit metadata and terminal result. */
private[query] final class QuerySessions(
    store: DynamoStore,
    readCircuit: Option[DependencyCircuit] = None
):
  def create(initial: QuerySession): Either[ApiError, Boolean] =
    val item = encode(SessionRow(initial, 1L))
    // The per-submission token makes a replay of this exact write ours after a lost reply.
    retryDependency(store.create(item)).map(_ != WriteResult.Conflict)

  def readRow(queryId: String): Either[ApiError, Option[SessionRow]] =
    retryDependency(store.read(key(queryId)), readCircuit).flatMap { stored =>
      try
        val decoded = stored.map { row =>
          val session = read[QuerySession](row.payload)
          require(row.key == key(queryId) && session.queryId == queryId && row.revision >= 1L)
          require((session.state == JobState.SUCCEEDED) == session.result.nonEmpty)
          require((session.state == JobState.FAILED) == session.errorCode.nonEmpty)
          require(!session.admissionRejected || session.state == JobState.FAILED)
          SessionRow(session, row.revision)
        }
        Right(decoded)
      catch case NonFatal(_) => Left(ApiError.Internal)
    }

  def ownedRow(queryId: String, owner: String): Either[ApiError, Option[SessionRow]] =
    readRow(queryId).flatMap(row =>
      Either.cond(row.forall(_.session.scope == owner), row, ApiError.NotFound)
    )

  def replace(current: SessionRow, next: QuerySession): Either[ApiError, Boolean] =
    val item = encode(SessionRow(next, current.revision + 1L))
    retryDependency(store.replace(item, current.revision)).map(_ != WriteResult.Conflict)

  private def key(queryId: String): TableKey = TableKey.querySession(queryId, "service-query-v1")

  private def encode(row: SessionRow): StoredItem =
    StoredItem(key(row.session.queryId), write(row.session), row.revision, None)

private[services] object QuerySessions:
  private[query] def scope(caller: Caller): Either[ApiError, String] =
    def valid(value: String): Boolean = value != null && value.length <= 1024 &&
      !value.isBlank && ExportHashFields.valid(value)
    if caller == null || !valid(caller.subject) || !valid(caller.tenant) then
      Left(ApiError.Unauthorized)
    else
      Right(
        IdHash.digest(
          "scholarchain/service-caller/v1",
          Seq(IdHash.sha256Hex(caller.tenant), IdHash.sha256Hex(caller.subject))
        )
      )

  private[query] def artifactState(row: SessionRow): QueryArtifactState = row.session.state match
    case JobState.SUCCEEDED                 => QueryArtifactState.Published
    case JobState.FAILED                    => QueryArtifactState.Failed
    case JobState.QUEUED | JobState.RUNNING => QueryArtifactState.Pending

  /** The evidence component observes durable query state without the query writer's IAM grants. */
  def readArtifactState(
      store: DynamoStore,
      circuit: DependencyCircuit
  ): (String, RequestContext) => Either[ApiError, QueryArtifactState] =
    val sessions = new QuerySessions(store, Some(circuit))
    (queryId, context) =>
      for
        owner <- scope(context.caller)
        _ <- Either.cond(StableIds.isQueryId(queryId), (), ApiError.NotFound)
        row <- sessions.ownedRow(queryId, owner).flatMap(_.toRight(ApiError.NotFound))
      yield artifactState(row)
