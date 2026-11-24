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
      val task = new FutureTask[Either[ApiError, A]](() => ReadExecutor.dependency(read).flatten)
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
      finally if task.cancel(true) then executor.remove(task)

  override def close(): Unit =
    executor.shutdownNow().forEach {
      case task: FutureTask[?] => task.cancel(false)
      case _                   => ()
    }

private[services] object ReadExecutor:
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

    def retry: Option[Either[ApiError, A]] =
      val first = attempt
      first match
        // A cancelled retry leaves the first dependency outcome in effect.
        case Some(Left(ApiError.Timeout)) => attempt.orElse(first)
        case _                            => first

    circuit match
      case Some(breaker) => breaker.protect(retry)
      case None          => retry.getOrElse(Left(ApiError.Timeout))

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
