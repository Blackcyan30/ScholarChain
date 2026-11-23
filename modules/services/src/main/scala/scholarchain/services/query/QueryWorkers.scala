package scholarchain.services.query

import java.time.{Clock, Instant}
import java.util.concurrent.{
  ArrayBlockingQueue,
  Future,
  FutureTask,
  RejectedExecutionException,
  ScheduledFuture,
  ScheduledThreadPoolExecutor,
  Semaphore,
  ThreadFactory,
  ThreadPoolExecutor,
  TimeUnit,
  TimeoutException,
  CancellationException,
  ExecutionException
}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger, AtomicReference}
import scala.jdk.CollectionConverters.*
import scholarchain.services.http.ApiError

final case class QuerySettings(
    requestLimits: QueryRequestLimits = QueryRequestLimits(),
    synchronousDeadlineMs: Long = 15000L,
    asynchronousDeadlineMs: Long = 60000L,
    workerCount: Int = 4,
    queueCapacity: Int = 16,
    circuitFailureThreshold: Int = 3,
    circuitResetMs: Long = 30000L,
    storageTimeoutMs: Long = 2000L,
    storageWorkerCount: Int = 4,
    storageQueueCapacity: Int = 16
):
  require(synchronousDeadlineMs >= 1 && synchronousDeadlineMs <= 120000L)
  require(asynchronousDeadlineMs >= 1 && asynchronousDeadlineMs <= 900000L)
  require(workerCount >= 1 && workerCount <= 64)
  require(queueCapacity >= 1 && queueCapacity <= 1024)
  require(circuitFailureThreshold >= 1 && circuitFailureThreshold <= 100)
  require(circuitResetMs >= 1 && circuitResetMs <= 900000L)
  require(storageTimeoutMs >= 1 && storageTimeoutMs <= 30000L)
  require(storageWorkerCount >= 1 && storageWorkerCount <= 32)
  require(storageQueueCapacity >= 1 && storageQueueCapacity <= 256)

private[query] object QueryTime:
  def after(ms: Long): Long = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms)
  def remaining(deadline: Long): Long = deadline - System.nanoTime()

private[query] object QueryThreads:
  private val threadNumber = new AtomicInteger()
  def factory(purpose: String): ThreadFactory = runnable =>
    val thread =
      new Thread(runnable, s"scholarchain-query-$purpose-${threadNumber.incrementAndGet()}")
    thread.setDaemon(true)
    thread

  def bounded(workers: Int, capacity: Int, purpose: String): ThreadPoolExecutor =
    new ThreadPoolExecutor(
      workers,
      workers,
      0L,
      TimeUnit.MILLISECONDS,
      new ArrayBlockingQueue[Runnable](capacity),
      factory(purpose)
    )

private[query] final class QueryLease(permits: Semaphore):
  private val released = new AtomicBoolean(false)

  def release(): Unit = if released.compareAndSet(false, true) then permits.release()

/** Arbitrates the response when a synchronous deadline races a terminal conditional write. */
private[query] final class QueryPublication(deadline: Long):
  private var stopped = false
  private var publishing = false

  def begin(): Boolean = synchronized {
    if stopped || QueryTime.remaining(deadline) <= 0 then false
    else
      publishing = true
      true
  }

  def stop(): Boolean = synchronized {
    stopped = true
    publishing
  }

private[query] final class QueryControl(settings: QuerySettings) extends AutoCloseable:
  private val watchCapacity =
    settings.workerCount + settings.queueCapacity + settings.storageWorkerCount +
      settings.storageQueueCapacity
  private val requests =
    QueryThreads.bounded(settings.storageWorkerCount, settings.storageQueueCapacity, "storage")
  private val expirations =
    QueryThreads.bounded(2, watchCapacity, "expiry")
  private val timers = new ScheduledThreadPoolExecutor(1, QueryThreads.factory("reconciliation"))
  timers.setRemoveOnCancelPolicy(true)
  private val watchSlots = new Semaphore(watchCapacity)

  def limit(deadline: Long): Long =
    val storageDeadline = QueryTime.after(settings.storageTimeoutMs)
    if deadline - storageDeadline <= 0 then deadline else storageDeadline

  def call[A](deadline: Long)(operation: => Either[ApiError, A]): Either[ApiError, A] =
    val task = new FutureTask[Either[ApiError, A]](() => operation)
    def cancel(): Unit =
      task.cancel(true)
      requests.remove(task)
      ()

    if QueryTime.remaining(deadline) <= 0 then Left(ApiError.Timeout)
    else
      try
        requests.execute(task)
        task.get(math.max(0L, QueryTime.remaining(deadline)), TimeUnit.NANOSECONDS)
      catch
        case _: TimeoutException | _: CancellationException =>
          cancel()
          Left(ApiError.Timeout)
        case _: InterruptedException =>
          cancel()
          Thread.currentThread().interrupt()
          Left(ApiError.Timeout)
        case _: RejectedExecutionException =>
          Left(if requests.isShutdown then ApiError.Unavailable else ApiError.RateLimited)
        case _: ExecutionException => Left(ApiError.Internal)

  /** Reserve a deadline watch before making the admission visible to any replica. */
  def watch(deadline: Long)(operation: => Unit): Either[ApiError, AutoCloseable] =
    if !watchSlots.tryAcquire() then Left(ApiError.RateLimited)
    else
      val open = new AtomicBoolean(true)
      def claim(): Boolean =
        if open.compareAndSet(true, false) then
          watchSlots.release()
          true
        else false

      val fire: Runnable = () => if claim() then expire(operation)
      try
        val timer = timers.schedule(fire, QueryTime.remaining(deadline), TimeUnit.NANOSECONDS)
        Right(() => if claim() then timer.cancel(false))
      catch
        case _: RejectedExecutionException =>
          claim()
          Left(ApiError.Unavailable)

  /** An unresponsive persistence call occupies only its bounded expiry I/O thread. */
  def expire(operation: => Unit): Unit =
    val timer = new AtomicReference[ScheduledFuture[?]]()
    val task = new FutureTask[Unit](() => operation):
      override def done(): Unit =
        Option(timer.get()).foreach(_.cancel(false))
    val cancel: Runnable = () =>
      task.cancel(true)
      expirations.remove(task)
      ()

    try
      expirations.execute(task)
      timer.set(
        timers.schedule(cancel, settings.storageTimeoutMs, TimeUnit.MILLISECONDS)
      )
      if task.isDone then timer.get().cancel(false)
    catch case _: RejectedExecutionException => cancel.run()

  override def close(): Unit =
    requests.shutdownNow().asScala.foreach {
      case task: Future[?] => task.cancel(false)
      case _               => ()
    }
    expirations.shutdownNow()
    timers.shutdownNow()
    ()

private[query] final class QueryWorkers(
    settings: QuerySettings,
    deadlines: ScheduledThreadPoolExecutor =
      new ScheduledThreadPoolExecutor(1, QueryThreads.factory("deadline"))
) extends AutoCloseable:
  private trait ScheduledRun extends Runnable:
    def stop(): Unit

  private val capacity = settings.workerCount + settings.queueCapacity
  private val permits = new Semaphore(capacity)
  private val workers = QueryThreads.bounded(settings.workerCount, capacity, "workflow")
  deadlines.setRemoveOnCancelPolicy(true)

  def reserve(): Either[ApiError, QueryLease] = synchronized {
    if workers.isShutdown then Left(ApiError.Unavailable)
    else if permits.tryAcquire() then Right(new QueryLease(permits))
    else Left(ApiError.RateLimited)
  }

  def submit(lease: QueryLease, deadline: Long)(work: => Either[ApiError, SessionRow])(
      onDeadline: => Unit
  ): Either[ApiError, Future[Either[ApiError, SessionRow]]] =
    synchronized {
      if workers.isShutdown then Left(ApiError.Unavailable)
      else
        val timer = new AtomicReference[ScheduledFuture[?]]()
        val task = new FutureTask[Either[ApiError, SessionRow]](() => work)
        val runner = new ScheduledRun:
          override def run(): Unit =
            try task.run()
            finally
              timer.get().cancel(false)
              lease.release()

          override def stop(): Unit =
            task.cancel(false)
            lease.release()

        val cancelExpired: Runnable = () =>
          onDeadline
          task.cancel(true)
          if workers.remove(runner) then lease.release()
        timer.set(
          deadlines.schedule(cancelExpired, QueryTime.remaining(deadline), TimeUnit.NANOSECONDS)
        )
        workers.execute(runner)
        // The deadline may fire before the runner is in the executor queue.
        if task.isCancelled && workers.remove(runner) then lease.release()
        Right(task)
    }

  override def close(): Unit = synchronized {
    workers.shutdownNow().asScala.foreach {
      case task: ScheduledRun => task.stop()
      case _                  => ()
    }
    deadlines.shutdownNow()
    ()
  }

/** Per-process breaker. Once open, only one probe can enter after the cooldown. */
private[query] final class QueryCircuit(settings: QuerySettings, clock: Clock):
  private var generation = 0L
  private var failures = 0
  private var retryAt: Option[Instant] = None
  private var probing = false

  def acquire(): Either[ApiError, Long] = synchronized {
    retryAt match
      case None                                                      => Right(generation)
      case Some(next) if !probing && !clock.instant().isBefore(next) =>
        probing = true
        Right(generation)
      case _ => Left(ApiError.Unavailable)
  }

  def complete(permit: Long, failed: Boolean): Unit = synchronized {
    if permit == generation then
      if failed then
        failures += 1
        if probing || failures >= settings.circuitFailureThreshold then
          retryAt = Some(clock.instant().plusMillis(settings.circuitResetMs))
          probing = false
          generation += 1
      else
        if probing then generation += 1
        failures = 0
        probing = false
        retryAt = None
  }
