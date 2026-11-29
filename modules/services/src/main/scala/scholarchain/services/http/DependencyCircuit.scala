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

  def settle[A](permit: Long, outcome: Option[Either[ApiError, A]]): Unit =
    outcome match
      case Some(Left(ApiError.Timeout | ApiError.DownstreamFailure | ApiError.Unavailable)) =>
        complete(permit, failed = true)
      case Some(_) => complete(permit, failed = false)
      case None    => abandon(permit)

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
