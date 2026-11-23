package scholarchain.services.query

import java.net.SocketTimeoutException
import java.time.Instant
import java.util.concurrent.TimeoutException
import scala.util.control.NonFatal
import scholarchain.core.model.InstantWire.given
import scholarchain.core.wire.StrictJson.{ReadWriter, read, write}
import scholarchain.services.http.ApiError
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
private[query] final class QuerySessions(store: DynamoStore):
  def create(initial: QuerySession): Either[ApiError, Boolean] =
    val item = encode(SessionRow(initial, 1L))
    // The per-submission token makes a replay of this exact write ours after a lost reply.
    call(store.create(item)).map(_ != WriteResult.Conflict)

  def readRow(queryId: String): Either[ApiError, Option[SessionRow]] =
    call(store.read(key(queryId))).flatMap { stored =>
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

  def replace(current: SessionRow, next: QuerySession): Either[ApiError, Boolean] =
    val item = encode(SessionRow(next, current.revision + 1L))
    call(store.replace(item, current.revision)).map(_ != WriteResult.Conflict)

  private def key(queryId: String): TableKey = TableKey.querySession(queryId, "service-query-v1")

  private def encode(row: SessionRow): StoredItem =
    StoredItem(key(row.session.queryId), write(row.session), row.revision, None)

  // Retrying a read or an identical conditional write after an ambiguous timeout is safe.
  private def call[A](operation: => A): Either[ApiError, A] =
    def attempt(): Either[ApiError, A] =
      try Right(operation)
      catch
        case _: TimeoutException | _: SocketTimeoutException => Left(ApiError.Timeout)
        case _: InterruptedException                         =>
          Thread.currentThread().interrupt()
          Left(ApiError.Timeout)
        case NonFatal(_) => Left(ApiError.DownstreamFailure)
    attempt() match
      case Left(ApiError.Timeout) if !Thread.currentThread().isInterrupted => attempt()
      case other                                                           => other
