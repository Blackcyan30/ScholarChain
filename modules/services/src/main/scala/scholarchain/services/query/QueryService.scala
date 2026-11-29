package scholarchain.services.query

import java.net.SocketTimeoutException
import java.time.Clock
import java.util.UUID
import java.util.concurrent.{
  CancellationException,
  ExecutionException,
  Future,
  TimeUnit,
  TimeoutException
}
import scala.util.control.NonFatal
import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.services.http.{
  ApiError,
  ApiSuccess,
  DependencyCircuit,
  Metric,
  MetricSink,
  QueryRoutes,
  QuerySubmission,
  RequestContext
}
import scholarchain.storage.dynamodb.DynamoStore

private[services] enum QueryArtifactState:
  case Pending, Published, Failed

final class QueryService private[query] (
    execution: QueryExecution,
    store: DynamoStore,
    settings: QuerySettings,
    clock: Clock,
    workers: QueryWorkers,
    metrics: MetricSink
) extends QueryRoutes,
      AutoCloseable:
  def this(
      execution: QueryExecution,
      store: DynamoStore,
      settings: QuerySettings = QuerySettings(),
      clock: Clock = Clock.systemUTC(),
      metrics: MetricSink = MetricSink.Noop
  ) = this(execution, store, settings, clock, new QueryWorkers(settings), metrics)

  import QuerySessions.scope
  private val sessions = new QuerySessions(store)
  private val control = new QueryControl(settings)
  private val circuit =
    new DependencyCircuit(settings.circuitFailureThreshold, settings.circuitResetMs, clock)

  override def close(): Unit =
    workers.close()
    control.close()

  override def submit(
      request: QuerySubmission,
      context: RequestContext
  ): Either[ApiError, ApiSuccess] =
    for
      owner <- scope(context.caller)
      intent <- QueryRequest.decode(request.document)
      queryId = StableIds.queryId(
        IdHash.digest(
          "scholarchain/service-query/v1",
          Seq(
            owner,
            request.idempotencyKey.fold("request")(_ => "idempotency"),
            request.idempotencyKey.getOrElse(context.requestId)
          )
        )
      )
      timeoutMs = intent.mode match
        case QueryMode.Synchronous  => settings.synchronousDeadlineMs
        case QueryMode.Asynchronous => settings.asynchronousDeadlineMs
      deadline = QueryTime.after(timeoutMs)
      now = clock.instant()
      digest = intent.digest
      existing <- control.call(control.limit(deadline))(lookup(queryId, owner, Some(digest)))
      response <- existing match
        case Some(row) => replay(row.session, context, stored = true)
        case None      =>
          intent.resolve(settings.requestLimits).flatMap { query =>
            val input = QueryExecutionInput(queryId, query, context, now.plusMillis(timeoutMs))
            admit(input, now, owner, digest, deadline)
          }
    yield response

  private def admit(
      input: QueryExecutionInput,
      now: java.time.Instant,
      owner: String,
      digest: String,
      deadline: Long
  ): Either[ApiError, ApiSuccess] =
    val candidate = QuerySession(
      input.queryId,
      owner,
      digest,
      input.request.mode,
      input.request.retrieval,
      UUID.randomUUID().toString,
      input.context.requestId,
      input.context.traceId,
      now,
      now,
      input.deadline,
      JobState.QUEUED
    )
    def expire(): Unit =
      lookup(
        candidate.queryId,
        candidate.scope,
        forceExpiration = true,
        submissionToken = Some(candidate.submissionToken)
      )
      ()

    val admission = workers.reserve().flatMap { lease =>
      control.watch(deadline)(expire()) match
        case Right(watch) => Right((lease, watch))
        case Left(error)  =>
          lease.release()
          Left(error)
    }
    // The first write already records the local admission decision. Another replica may
    // read it as soon as DynamoDB commits the conditional put, before it returns here.
    val initial = admission match
      case Right(_)    => candidate
      case Left(error) => terminalSession(candidate.copy(admissionRejected = true), Left(error))
    val row = SessionRow(initial, 1L)
    val created = control.call(control.limit(deadline)) {
      val result = sessions.create(initial)
      // A bounded caller may have left before the write reached storage. A watch that
      // already saw a missing row must have a second chance after this write returns.
      if initial.state.pending && QueryTime.remaining(deadline) <= 0 && result != Right(false) then
        control.expire(expire())
      result
    }

    def readAdmission(): Either[ApiError, Option[SessionRow]] =
      control.call(control.limit(deadline))(lookup(input.queryId, owner, Some(digest)))

    val recorded = created match
      case Right(true)  => Right(row)
      case Right(false) => requireRow(readAdmission())
      case Left(error)  =>
        // Confirm the committed decision with an independent read after an ambiguous reply.
        readAdmission().flatMap(_.toRight(error))

    recorded match
      case Right(saved)
          if saved.session.submissionToken == initial.submissionToken &&
            saved.session.state == JobState.QUEUED =>
        admission.flatMap((lease, watch) => start(saved, input, deadline, lease, watch))
      case Right(saved) =>
        admission.foreach { (lease, watch) =>
          lease.release()
          watch.close()
        }
        // Our own rejected admission is a new failure; another request's row is a replay.
        replay(
          saved.session,
          input.context,
          stored = saved.session.submissionToken != initial.submissionToken
        )
      case Left(error) =>
        // Keep reconciling a possible durable admission even after giving up the worker slot.
        admission.foreach(_._1.release())
        Left(error)

  override def job(id: String, context: RequestContext): Either[ApiError, ujson.Obj] =
    findJob(id, context).map(row => QueryResponses.status(row.session))

  override def result(id: String, context: RequestContext): Either[ApiError, ujson.Obj] =
    findJob(id, context).flatMap { row =>
      val outcome = completed(row.session)
      if row.session.state == JobState.FAILED then context.storedFailure.set(true)
      outcome
    }

  /** Ownership check for evidence and explain routes using the same durable query identity. */
  def authorizeQuery(queryId: String, context: RequestContext): Either[ApiError, Unit] =
    ownedQuery(queryId, context).map(_ => ())

  /** Query artifacts become visible only with the successful terminal result. */
  private[services] def artifactState(
      queryId: String,
      context: RequestContext
  ): Either[ApiError, QueryArtifactState] =
    ownedQuery(queryId, context).map(QuerySessions.artifactState)

  private def ownedQuery(queryId: String, context: RequestContext): Either[ApiError, SessionRow] =
    scope(context.caller).flatMap { owner =>
      if StableIds.isQueryId(queryId) then load(queryId, owner)
      else Left(ApiError.NotFound)
    }

  private def start(
      initial: SessionRow,
      input: QueryExecutionInput,
      deadline: Long,
      lease: QueryLease,
      watch: AutoCloseable
  ): Either[ApiError, ApiSuccess] =
    val publication = new QueryPublication(deadline)
    val execution = workers.submit(lease, deadline) {
      val outcome = run(initial, input, deadline, publication)
      if outcome.exists(row => !row.session.state.pending) then watch.close()
      outcome
    } {
      publication.stop()
      ()
    }
    execution match
      case Left(error) =>
        lease.release()
        control.call(control.limit(deadline))(finish(initial, Left(error)))
        if input.request.mode == QueryMode.Asynchronous then
          Right(ApiSuccess.Accepted(QueryResponses.accepted(initial.session)))
        else Left(error)
      case Right(_) if input.request.mode == QueryMode.Asynchronous =>
        Right(ApiSuccess.Accepted(QueryResponses.accepted(initial.session)))
      case Right(task) =>
        await(task, deadline) match
          case Right(row)                    => replay(row.session, input.context, stored = false)
          case Left(_) if publication.stop() =>
            // RUNNING was acknowledged before the result write began. Only storage can
            // decide whether that write or deadline expiration will win the revision.
            val pending = initial.session.copy(state = JobState.RUNNING)
            if publication.detached() then record()
            Right(ApiSuccess.Accepted(QueryResponses.accepted(pending)))
          case Left(error) => Left(error)

  private def run(
      initial: SessionRow,
      input: QueryExecutionInput,
      deadline: Long,
      publication: QueryPublication
  ): Either[ApiError, SessionRow] =
    def expired: Boolean =
      QueryTime.remaining(deadline) <= 0 || Thread.currentThread().isInterrupted ||
        !clock.instant().isBefore(input.deadline)

    if expired then Left(ApiError.Timeout)
    else
      val session = initial.session
      val running = session.copy(state = JobState.RUNNING, updatedAt = timestamp(session))
      control.call(control.limit(deadline))(sessions.replace(initial, running)).flatMap {
        case false =>
          control.call(control.limit(deadline))(requireRow(lookup(input.queryId, session.scope)))
        case true =>
          val active = SessionRow(running, initial.revision + 1L)
          val result = if expired then Left(ApiError.Timeout) else execute(input, () => expired)
          if expired then Left(ApiError.Timeout)
          else
            control.call(control.limit(deadline)) {
              if publication.begin() then finish(active, result, Some(publication))
              else Left(ApiError.Timeout)
            }
      }

  private def execute(
      input: QueryExecutionInput,
      expired: () => Boolean
  ): Either[ApiError, ujson.Obj] =
    circuit.acquire().flatMap { permit =>
      val result =
        try
          val answer = execution.execute(input)
          if expired() then Left(ApiError.Timeout)
          else answer.flatMap(QueryResponses.answer(input, _))
        catch
          case _: TimeoutException | _: SocketTimeoutException => Left(ApiError.Timeout)
          case _: InterruptedException                         =>
            Thread.currentThread().interrupt()
            Left(ApiError.Timeout)
          case NonFatal(_) => Left(ApiError.DownstreamFailure)
      val bounded = if expired() then Left(ApiError.Timeout) else result
      circuit.complete(
        permit,
        bounded match
          case Left(ApiError.Timeout | ApiError.DownstreamFailure | ApiError.Unavailable) => true
          case _                                                                          => false
      )
      bounded
    }

  private def await(
      task: Future[Either[ApiError, SessionRow]],
      deadline: Long
  ): Either[ApiError, SessionRow] =
    try task.get(math.max(0L, QueryTime.remaining(deadline)), TimeUnit.NANOSECONDS)
    catch
      case _: CancellationException | _: TimeoutException =>
        task.cancel(true)
        Left(ApiError.Timeout)
      case _: ExecutionException   => Left(ApiError.Internal)
      case _: InterruptedException =>
        Thread.currentThread().interrupt()
        Left(ApiError.Timeout)

  private def findJob(id: String, context: RequestContext): Either[ApiError, SessionRow] =
    scope(context.caller).flatMap { owner =>
      id.stripPrefix("job-") match
        case digest if id.startsWith("job-") && IdHash.isHex32(digest) =>
          load(s"query:$digest", owner)
        case _ => Left(ApiError.NotFound)
    }

  private def load(queryId: String, owner: String): Either[ApiError, SessionRow] =
    control.call(QueryTime.after(settings.storageTimeoutMs))(requireRow(lookup(queryId, owner)))

  private def requireRow(
      result: Either[ApiError, Option[SessionRow]]
  ): Either[ApiError, SessionRow] =
    result.flatMap(_.toRight(ApiError.NotFound))

  private def lookup(
      queryId: String,
      owner: String,
      expectedDigest: Option[String] = None,
      forceExpiration: Boolean = false,
      attemptsRemaining: Int = 3,
      submissionToken: Option[String] = None
  ): Either[ApiError, Option[SessionRow]] =
    sessions.ownedRow(queryId, owner).flatMap {
      case None      => Right(None)
      case Some(row) =>
        val session = row.session
        if expectedDigest.exists(_ != session.digest) then Left(ApiError.IdempotencyConflict)
        else if submissionToken.forall(_ == session.submissionToken) &&
          session.state.pending && (forceExpiration || !clock.instant().isBefore(session.deadline))
        then
          val terminal = terminalSession(session, Left(ApiError.Timeout))
          sessions.replace(row, terminal).flatMap {
            case true =>
              recordAsynchronous(terminal)
              Right(Some(SessionRow(terminal, row.revision + 1L)))
            case false if attemptsRemaining > 1 =>
              lookup(
                queryId,
                owner,
                expectedDigest,
                forceExpiration,
                attemptsRemaining - 1,
                submissionToken
              )
            case false => Left(ApiError.Unavailable)
          }
        else Right(Some(row))
    }

  private def finish(
      row: SessionRow,
      result: Either[ApiError, ujson.Obj],
      publication: Option[QueryPublication] = None
  ): Either[ApiError, SessionRow] =
    val terminal = terminalSession(row.session, result)
    sessions.replace(row, terminal).flatMap {
      case true =>
        recordAsynchronous(terminal)
        if terminal.mode == QueryMode.Synchronous && isCountable(terminal) &&
          publication.exists(_.failureStored())
        then record()
        Right(SessionRow(terminal, row.revision + 1L))
      case false => requireRow(lookup(row.session.queryId, row.session.scope))
    }

  private def terminalSession(
      current: QuerySession,
      outcome: Either[ApiError, ujson.Obj]
  ): QuerySession =
    val now = timestamp(current)
    outcome match
      case Left(error) =>
        current.copy(state = JobState.FAILED, updatedAt = now, errorCode = Some(error.code))
      case Right(_) if !now.isBefore(current.deadline) =>
        current.copy(
          state = JobState.FAILED,
          updatedAt = now,
          errorCode = Some(ApiError.Timeout.code)
        )
      case Right(result) =>
        current.copy(state = JobState.SUCCEEDED, updatedAt = now, result = Some(result))

  private def timestamp(row: QuerySession): java.time.Instant =
    val now = clock.instant()
    if now.isBefore(row.updatedAt) then row.updatedAt else now

  private def completed(row: QuerySession): Either[ApiError, ujson.Obj] = row.state match
    case JobState.SUCCEEDED                 => row.result.toRight(ApiError.Internal)
    case JobState.FAILED                    => Left(row.error)
    case JobState.QUEUED | JobState.RUNNING => Left(ApiError.IncompatibleState)

  /** A failure the caller reads from a stored row is flagged, so the dispatcher counts it once, in
    * the request that caused it, and never again for a replay of the same idempotency key.
    */
  private def replay(
      row: QuerySession,
      context: RequestContext,
      stored: Boolean
  ): Either[ApiError, ApiSuccess] =
    val outcome =
      if row.admissionRejected then Left(row.error)
      else if row.mode == QueryMode.Asynchronous || row.state.pending then
        Right(ApiSuccess.Accepted(QueryResponses.accepted(row)))
      else completed(row).map(ApiSuccess.Ok(_))
    if stored && outcome.isLeft then context.storedFailure.set(true)
    outcome

  /** An asynchronous failure reaches no response, so it is counted when its terminal row is
    * written. A synchronous failure is counted by the dispatcher in the response that carries it.
    */
  private def recordAsynchronous(row: QuerySession): Unit =
    if row.mode == QueryMode.Asynchronous && isCountable(row) then record()

  private def isCountable(row: QuerySession): Boolean =
    row.state == JobState.FAILED && row.error.status >= 500

  private def record(): Unit =
    try metrics.record(Vector(Metric(MetricSink.Names.ApiErrors, 1, "Count")))
    catch case NonFatal(_) => ()
