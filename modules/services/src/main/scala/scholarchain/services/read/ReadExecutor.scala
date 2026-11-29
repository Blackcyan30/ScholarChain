package scholarchain.services.read

import java.net.SocketTimeoutException
import java.net.http.HttpTimeoutException
import java.util.concurrent.{
  ArrayBlockingQueue,
  CancellationException,
  ExecutionException,
  FutureTask,
  RejectedExecutionException,
  ThreadPoolExecutor,
  TimeUnit,
  TimeoutException
}
import java.util.concurrent.atomic.AtomicInteger
import scala.util.control.NonFatal
import scholarchain.services.http.{ApiError, DependencyCircuit}
import software.amazon.awssdk.core.exception.{
  ApiCallAttemptTimeoutException,
  ApiCallTimeoutException
}

private[services] final class ReadExecutor(workers: Int, capacity: Int, name: String)
    extends AutoCloseable:
  import ReadExecutor.ReadCall

  private val ids = new AtomicInteger()
  private val executor = new ThreadPoolExecutor(
    workers,
    workers,
    0L,
    TimeUnit.MILLISECONDS,
    new ArrayBlockingQueue[Runnable](capacity),
    runnable => {
      val thread = new Thread(runnable, s"scholarchain-read-$name-${ids.incrementAndGet()}")
      thread.setDaemon(true)
      thread
    }
  )

  def call[A](timeoutMs: Long)(read: => Either[ApiError, A]): Either[ApiError, A] =
    if timeoutMs <= 0 then Left(ApiError.Timeout)
    else
      val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
      val call = new ReadCall(Some(deadline))
      val task = new FutureTask[Either[ApiError, A]](() => call.run(read))
      try
        executor.execute(task)
        task.get(math.max(0L, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)
      catch
        case _: RejectedExecutionException                  => Left(ApiError.Unavailable)
        case _: TimeoutException | _: CancellationException => Left(ApiError.Timeout)
        case _: InterruptedException                        =>
          Thread.currentThread().interrupt()
          Left(ApiError.Timeout)
        case _: ExecutionException => Left(ApiError.Internal)
      finally
        call.cancel()
        if task.cancel(true) then executor.remove(task)

  override def close(): Unit =
    executor.shutdownNow().forEach {
      case task: FutureTask[?] => task.cancel(false)
      case _                   => ()
    }

private[services] object ReadExecutor:
  private val currentCall = new ThreadLocal[ReadCall]()

  // The caller and worker share settlement for the worker's current synchronous dependency.
  private final class ReadCall(deadline: Option[Long]):
    private var cancelled = false
    private var pending: Option[(DependencyCircuit, Long)] = None
    private var observedTimeout = false

    def run[A](read: => Either[ApiError, A]): Either[ApiError, A] =
      currentCall.set(this)
      try dependency(read).flatten
      finally currentCall.remove()

    def protect[A](breaker: DependencyCircuit)(
        read: => Option[Either[ApiError, A]]
    ): Either[ApiError, A] =
      val acquired = synchronized {
        if expired || Thread.currentThread().isInterrupted then Left(ApiError.Timeout)
        else breaker.acquire().map(permit => pending = Some((breaker, permit)))
      }
      acquired.flatMap { _ =>
        try
          val outcome = read
          synchronized {
            if expired then Left(ApiError.Timeout)
            else
              settle(outcome)
              outcome.getOrElse(Left(ApiError.Timeout))
          }
        finally synchronized { settleCancellation() }
      }

    def rememberTimeout(): Boolean = synchronized {
      if expired then false
      else
        observedTimeout = true
        true
    }

    def cancel(): Unit = synchronized {
      cancelled = true
      // A neutral cancellation leaves the permit with the worker until its dependency unwinds.
      if observedTimeout then settleCancellation()
    }

    private def expired: Boolean = cancelled || deadline.exists(_ - System.nanoTime() <= 0)

    private def settleCancellation(): Unit =
      settle(Option.when(observedTimeout)(Left(ApiError.Timeout)))

    private def settle[A](outcome: Option[Either[ApiError, A]]): Unit =
      val dependency = pending
      pending = None
      observedTimeout = false
      dependency.foreach((breaker, permit) => breaker.settle(permit, outcome))

  /** Repeating a read or the same conditional write is safe after an ambiguous timeout. */
  def retryDependency[A](
      operation: => A,
      circuit: Option[DependencyCircuit] = None
  ): Either[ApiError, A] =
    def attempt: Option[Either[ApiError, A]] =
      if Thread.currentThread().isInterrupted then None
      else
        val result = dependency(operation)
        Option.unless(circuit.nonEmpty && Thread.currentThread().isInterrupted)(result)

    def retry(canRetry: () => Boolean): Option[Either[ApiError, A]] =
      val first = attempt
      first match
        // A cancelled retry leaves the first dependency outcome in effect.
        case Some(Left(ApiError.Timeout)) if canRetry() => attempt.orElse(first)
        case _                                          => first

    circuit match
      case Some(breaker) =>
        val call = Option(currentCall.get()).getOrElse(new ReadCall(None))
        call.protect(breaker)(retry(() => call.rememberTimeout()))
      case None => retry(() => true).getOrElse(Left(ApiError.Timeout))

  def dependency[A](operation: => A): Either[ApiError, A] =
    try Right(operation)
    catch
      case _: TimeoutException | _: SocketTimeoutException | _: HttpTimeoutException |
          _: ApiCallTimeoutException | _: ApiCallAttemptTimeoutException =>
        Left(ApiError.Timeout)
      case _: InterruptedException =>
        Thread.currentThread().interrupt()
        Left(ApiError.Timeout)
      case NonFatal(_) => Left(ApiError.DownstreamFailure)
