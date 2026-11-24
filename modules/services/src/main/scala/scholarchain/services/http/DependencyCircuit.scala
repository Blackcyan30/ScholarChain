package scholarchain.services.http

import java.time.{Clock, Instant}

private[services] final class DependencyCircuit(failureThreshold: Int, resetMs: Long, clock: Clock):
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

  def coolingDown: Boolean = synchronized {
    retryAt.exists(clock.instant().isBefore)
  }

  def protect[A](operation: => Option[Either[ApiError, A]]): Either[ApiError, A] =
    acquire().flatMap { permit =>
      operation match
        case Some(result) =>
          val failed = result match
            case Left(ApiError.Timeout | ApiError.DownstreamFailure | ApiError.Unavailable) => true
            case _                                                                          => false
          complete(permit, failed)
          result
        case None =>
          abandon(permit)
          Left(ApiError.Timeout)
    }

  private def abandon(permit: Long): Unit = synchronized {
    if permit == generation then probing = false
  }

  def complete(permit: Long, failed: Boolean): Unit = synchronized {
    if permit == generation then
      if failed then
        failures += 1
        if probing || failures >= failureThreshold then
          retryAt = Some(clock.instant().plusMillis(resetMs))
          probing = false
          generation += 1
      else
        if probing then generation += 1
        failures = 0
        probing = false
        retryAt = None
  }
