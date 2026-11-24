package scholarchain.services.read

import java.net.SocketTimeoutException
import java.time.{Clock, Instant, ZoneOffset}
import java.util.concurrent.{CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.AtomicInteger
import munit.FunSuite
import scala.util.Using
import scholarchain.services.http.{ApiError, DependencyCircuit}

class ReadExecutorSuite extends FunSuite:
  private val clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)

  for (outcome, lateResult) <- Seq(
      "success" -> (() => 42),
      "failure" -> (() => throw new IllegalStateException("fixture outage"))
    )
  do
    test(s"late retry $outcome cannot resettle a dependency timeout") {
      val circuit = new DependencyCircuit(2, 30000, clock)
      val calls = new AtomicInteger()
      val waitForCancellation = new CountDownLatch(1)
      val interrupted = new CountDownLatch(1)
      val release = new CountDownLatch(1)
      val released = new CountDownLatch(1)

      Using.resource(new ReadExecutor(1, 1, "late-retry")) { executor =>
        try
          val result = executor.call(700) {
            ReadExecutor.retryDependency(
              {
                if calls.incrementAndGet() == 1 then throw new SocketTimeoutException()
                try
                  waitForCancellation.await(5, TimeUnit.SECONDS)
                  throw new AssertionError("retry did not receive cancellation")
                catch
                  case _: InterruptedException =>
                    interrupted.countDown()
                    if !release.await(5, TimeUnit.SECONDS) then
                      throw new AssertionError("retry cleanup was not released")
                    released.countDown()
                    lateResult()
              },
              Some(circuit)
            )
          }
          assertEquals(result, Left(ApiError.Timeout))
          val retryWasInterrupted = interrupted.await(2, TimeUnit.SECONDS)
          assert(retryWasInterrupted)
        finally release.countDown()

        // A second task on the sole worker runs after the timed-out task leaves the executor.
        assertEquals(executor.call(2000)(Right(())), Right(()))
        assertEquals(released.getCount, 0L)
        assertEquals(calls.get(), 2)
        assert(!circuit.coolingDown)
        assertEquals(exhaustRetry(circuit), Left(ApiError.Timeout))
        assert(circuit.coolingDown)
      }
    }

  test("a successful retry within the deadline clears prior dependency failures") {
    val circuit = new DependencyCircuit(2, 30000, clock)
    val calls = new AtomicInteger()
    Using.resource(new ReadExecutor(1, 1, "successful-retry")) { executor =>
      assertEquals(exhaustRetry(circuit), Left(ApiError.Timeout))
      val result = executor.call(2000) {
        ReadExecutor.retryDependency(
          {
            if calls.incrementAndGet() == 1 then throw new SocketTimeoutException()
            42
          },
          Some(circuit)
        )
      }
      assertEquals(result, Right(42))
      assertEquals(calls.get(), 2)
      assertEquals(exhaustRetry(circuit), Left(ApiError.Timeout))
      assert(!circuit.coolingDown)
    }
  }

  private def exhaustRetry(circuit: DependencyCircuit): Either[ApiError, Int] =
    ReadExecutor.retryDependency(throw new SocketTimeoutException(), Some(circuit))
