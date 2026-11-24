package scholarchain.services.read

import java.time.{Clock, Duration}
import java.nio.charset.StandardCharsets.UTF_8
import scala.util.control.NonFatal
import scholarchain.core.ids.StableIds
import scholarchain.core.model.EvidenceBundle
import scholarchain.core.wire.StrictJson.{ReadWriter, read, write}
import scholarchain.services.http.{
  ApiError,
  DependencyCircuit,
  EvidenceRoutes,
  ExplainRoutes,
  RequestContext
}
import scholarchain.services.query.{
  QueryArtifactState,
  QueryExecution,
  QueryExecutionInput,
  QueryExecutionResult
}
import scholarchain.storage.dynamodb.{DynamoStore, StoredItem, TableKey, WriteResult}

private[read] final case class ArchivedQuery(
    owner: String,
    bundle: EvidenceBundle,
    explain: ujson.Obj
) derives ReadWriter

private final case class EvidenceDirectory(
    owner: String,
    evidenceId: String,
    published: Option[String],
    candidates: Vector[String]
) derives ReadWriter

private[services] final class QueryArchive(
    store: DynamoStore,
    circuit: Option[DependencyCircuit] = None
):
  import QueryArtifactState.*
  import ReadExecutor.retryDependency

  private val maxBytes = 320 * 1024
  private val maxCandidates = 16

  /** Stage an immutable snapshot and its candidate references before QueryService records the
    * terminal result. Readers use that single terminal write as the publication decision.
    */
  def publish(
      input: QueryExecutionInput,
      output: AuditedQueryResult,
      state: String => Either[ApiError, QueryArtifactState]
  ): Either[ApiError, QueryExecutionResult] =
    val bundle = output.evidence
    for
      owner <- ReadScope.owner(input.context.caller)
      _ <- Either.cond(
        ReadDocuments.validBundle(bundle) && bundle.queryId == input.queryId,
        (),
        ApiError.DownstreamFailure
      )
      explain <- ReadDocuments.explain(input, output)
      snapshot = ArchivedQuery(owner, bundle, explain)
      payload = write(snapshot)
      _ <- Either.cond(payload.getBytes(UTF_8).length <= maxBytes, (), ApiError.DownstreamFailure)
      _ <- create(bundleKey(input.queryId), payload).flatMap(result =>
        Either.cond(result != WriteResult.Conflict, (), ApiError.IncompatibleState)
      )
      _ <- bundle.items.foldLeft[Either[ApiError, Unit]](Right(())) { (result, item) =>
        result.flatMap(_ => index(item.evidenceId, owner, input.queryId, state))
      }
    yield output.result

  def query(queryId: String, owner: String): Either[ApiError, ArchivedQuery] =
    fetch[ArchivedQuery](bundleKey(queryId)).flatMap(_.toRight(ApiError.NotFound)).flatMap {
      case (record, row) =>
        Either.cond(
          row.revision == 1 && record.owner == owner && record.bundle.queryId == queryId &&
            record.explain.value.get("queryId").contains(ujson.Str(queryId)) &&
            ReadDocuments.validBundle(record.bundle),
          record,
          ApiError.DownstreamFailure
        )
    }

  def reference(
      evidenceId: String,
      owner: String,
      state: String => Either[ApiError, QueryArtifactState]
  ): Either[ApiError, String] =
    updateDirectory(evidenceId, owner) {
      case None                                    => Left(ApiError.NotFound)
      case Some(entry) if entry.published.nonEmpty => Right(entry)
      case Some(entry)                             =>
        resolve(entry, state).flatMap(value =>
          Either.cond(value.published.nonEmpty, value, ApiError.NotFound)
        )
    }.flatMap(_.published.toRight(ApiError.NotFound))

  private def index(
      evidenceId: String,
      owner: String,
      queryId: String,
      state: String => Either[ApiError, QueryArtifactState]
  ): Either[ApiError, Unit] =
    updateDirectory(evidenceId, owner) {
      case None => Right(EvidenceDirectory(owner, evidenceId, None, Vector(queryId)))
      case Some(entry) if entry.published.nonEmpty || entry.candidates.contains(queryId) =>
        Right(entry)
      case Some(entry) =>
        resolve(entry, state).flatMap { updated =>
          if updated.published.nonEmpty then Right(updated)
          else if updated.candidates.size < maxCandidates then
            Right(updated.copy(candidates = updated.candidates :+ queryId))
          else Left(ApiError.Unavailable)
        }
    }.map(_ => ())

  private def resolve(
      entry: EvidenceDirectory,
      state: String => Either[ApiError, QueryArtifactState]
  ): Either[ApiError, EvidenceDirectory] =
    def loop(rest: List[String], pending: Vector[String]): Either[ApiError, EvidenceDirectory] =
      rest match
        case Nil             => Right(entry.copy(candidates = pending))
        case queryId :: tail =>
          state(queryId) match
            case Right(Published) =>
              Right(entry.copy(published = Some(queryId), candidates = Vector.empty))
            case Right(Pending)                          => loop(tail, pending :+ queryId)
            case Right(Failed) | Left(ApiError.NotFound) => loop(tail, pending)
            case Left(error)                             => Left(error)
    loop(entry.candidates.toList, Vector.empty)

  private def updateDirectory(evidenceId: String, owner: String)(
      change: Option[EvidenceDirectory] => Either[ApiError, EvidenceDirectory]
  ): Either[ApiError, EvidenceDirectory] =
    val key = evidenceKey(evidenceId, owner)

    def attempt(remaining: Int): Either[ApiError, EvidenceDirectory] =
      fetch[EvidenceDirectory](key).flatMap { row =>
        val current = row.map(_._1)
        if current.exists(entry => !validDirectory(evidenceId, owner, entry)) then
          Left(ApiError.DownstreamFailure)
        else
          change(current).flatMap { next =>
            if current.contains(next) then Right(next)
            else
              val payload = write(next)
              val stored = row match
                case None           => create(key, payload)
                case Some((_, old)) =>
                  retryDependency(
                    store.replace(
                      old.copy(payload = payload, revision = old.revision + 1),
                      old.revision
                    ),
                    circuit
                  )
              stored.flatMap {
                case WriteResult.Conflict if remaining > 1 => attempt(remaining - 1)
                case WriteResult.Conflict                  => Left(ApiError.Unavailable)
                case _                                     => Right(next)
              }
          }
      }
    attempt(4)

  private def validDirectory(
      evidenceId: String,
      owner: String,
      directory: EvidenceDirectory
  ): Boolean =
    directory.owner == owner && directory.evidenceId == evidenceId &&
      directory.published.forall(
        StableIds.isQueryId
      ) && directory.candidates.size <= maxCandidates &&
      directory.candidates.distinct == directory.candidates &&
      directory.candidates.forall(StableIds.isQueryId) &&
      (directory.published.nonEmpty == directory.candidates.isEmpty)

  private def bundleKey(queryId: String): TableKey =
    TableKey.evidenceBundle(queryId, "service-query-read-v1")

  private def evidenceKey(evidenceId: String, owner: String): TableKey =
    TableKey.evidenceBundle(s"service-evidence:$owner:$evidenceId", "directory-v1")

  private def create(key: TableKey, payload: String): Either[ApiError, WriteResult] =
    val row = StoredItem(key, payload, 1L, None)
    retryDependency(store.create(row), circuit)

  private def fetch[A: ReadWriter](key: TableKey): Either[ApiError, Option[(A, StoredItem)]] =
    retryDependency(store.read(key), circuit).flatMap {
      case None      => Right(None)
      case Some(row) =>
        try
          require(row.key == key && row.revision >= 1 && row.expiresAt.isEmpty)
          require(row.payload.getBytes(UTF_8).length <= maxBytes)
          Right(Some((read[A](row.payload), row)))
        catch case NonFatal(_) => Left(ApiError.DownstreamFailure)
    }

private[services] final class QueryReadService(
    archive: QueryArchive,
    artifactState: (String, RequestContext) => Either[ApiError, QueryArtifactState],
    reads: ReadExecutor,
    timeoutMs: Long
) extends EvidenceRoutes,
      ExplainRoutes:
  override def evidence(id: String, context: RequestContext): Either[ApiError, ujson.Obj] =
    if !StableIds.isEvidenceId(id) then Left(ApiError.NotFound)
    else
      ReadScope.owner(context.caller).flatMap { owner =>
        reads.call(timeoutMs) {
          for
            reference <- archive.reference(id, owner, artifactState(_, context))
            record <- load(reference, owner, context)
            item <- record.bundle.items.find(_.evidenceId == id).toRight(ApiError.DownstreamFailure)
          yield ReadDocuments.evidence(item)
        }
      }

  override def queryEvidence(id: String, context: RequestContext): Either[ApiError, ujson.Obj] =
    readQuery(id, context).map { record =>
      val bundle = record.bundle
      ujson.Obj(
        "queryId" -> bundle.queryId,
        "bundleId" -> bundle.bundleId,
        "items" -> ujson.Arr.from(bundle.items.map(ReadDocuments.evidence)),
        "provenance" -> ReadDocuments.provenance(bundle.provenance)
      )
    }

  override def explain(id: String, context: RequestContext): Either[ApiError, ujson.Obj] =
    readQuery(id, context).map(_.explain)

  private def readQuery(id: String, context: RequestContext): Either[ApiError, ArchivedQuery] =
    for
      owner <- ReadScope.owner(context.caller)
      _ <- Either.cond(StableIds.isQueryId(id), (), ApiError.NotFound)
      record <- reads.call(timeoutMs)(load(id, owner, context))
    yield record

  private def load(
      id: String,
      owner: String,
      context: RequestContext
  ): Either[ApiError, ArchivedQuery] =
    for
      state <- artifactState(id, context)
      _ <- Either.cond(state == QueryArtifactState.Published, (), ApiError.NotFound)
      result <- archive.query(id, owner)
    yield result

private[services] final class PublishingQueryExecution(
    underlying: AuditedQueryExecution,
    archive: QueryArchive,
    writes: ReadExecutor,
    timeoutMs: Long,
    state: (String, RequestContext) => Either[ApiError, QueryArtifactState],
    clock: Clock = Clock.systemUTC()
) extends QueryExecution:
  override def execute(input: QueryExecutionInput): Either[ApiError, QueryExecutionResult] =
    underlying.execute(input).flatMap { output =>
      val remaining = Duration.between(clock.instant(), input.deadline).toMillis
      writes.call(math.min(remaining, timeoutMs)) {
        archive.publish(input, output, state(_, input.context))
      }
    }
