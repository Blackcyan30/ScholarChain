package scholarchain.services.http

import java.util.concurrent.{CountDownLatch, TimeUnit}
import scala.util.Using

object BoundedReadinessFixture:
  def dispatch(dispatcher: ApiDispatcher): HttpResponse =
    Using.resource(new BoundedReadiness()) { readiness =>
      val finished = new CountDownLatch(1)
      val response = dispatcher.dispatch(
        HttpRequest("GET", "/readyz", None, Map.empty, _ => Right(Array.empty[Byte])),
        probe =>
          readiness.check(() =>
            try probe()
            finally finished.countDown()
          )
      )
      require(finished.await(5, TimeUnit.SECONDS), "readiness probe did not exit")
      response
    }
