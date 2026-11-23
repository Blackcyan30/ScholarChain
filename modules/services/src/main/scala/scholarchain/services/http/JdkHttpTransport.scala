package scholarchain.services.http

import com.sun.net.httpserver.{HttpExchange, HttpServer}
import java.io.IOException
import java.net.{InetSocketAddress, SocketTimeoutException}
import java.util.concurrent.{
  ArrayBlockingQueue,
  ExecutionException,
  FutureTask,
  RejectedExecutionException,
  SynchronousQueue,
  ThreadPoolExecutor,
  TimeUnit,
  TimeoutException
}
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

final class JdkHttpTransport private (
    server: HttpServer,
    workers: ThreadPoolExecutor,
    readiness: BoundedReadiness
) extends AutoCloseable:
  def address: InetSocketAddress = server.getAddress

  override def close(): Unit =
    try server.stop(0)
    finally
      readiness.close()
      workers.shutdownNow()
      ()

object JdkHttpTransport:
  private val maxConnections = 128
  private val maxWorkerThreads = 32

  // The JDK reads these process-wide settings once when its HTTP server initializes.
  // Apply them before constructing the first server. Deployments may use lower limits.
  private lazy val configureJdk: Unit =
    capProperty("jdk.httpserver.maxConnections", maxConnections)
    capProperty("sun.net.httpserver.maxReqHeaders", 48)
    capProperty("sun.net.httpserver.maxReqHeaderSize", 24 * 1024)
    capProperty("sun.net.httpserver.maxReqTime", 6)
    capProperty("sun.net.httpserver.maxRspTime", 30)
    capProperty("sun.net.httpserver.timerMillis", 250)
    // A rejected request must never block while the server discards its unread body.
    System.setProperty("sun.net.httpserver.drainAmount", "0")
    ()

  private def capProperty(name: String, cap: Int): Unit =
    val value = Option(System.getProperty(name)).flatMap(_.toIntOption).filter(_ > 0)
    System.setProperty(name, value.fold(cap)(math.min(_, cap)).toString)
    ()

  def start(
      bind: InetSocketAddress,
      dispatcher: ApiDispatcher,
      workerCount: Int = 8
  ): JdkHttpTransport =
    require(workerCount > 0 && workerCount <= maxWorkerThreads, "invalid HTTP worker count")
    configureJdk
    val workers = new ThreadPoolExecutor(
      workerCount,
      workerCount,
      0,
      TimeUnit.MILLISECONDS,
      new ArrayBlockingQueue[Runnable](maxConnections)
    )
    val server =
      try HttpServer.create(bind, maxConnections)
      catch
        case NonFatal(error) =>
          workers.shutdownNow()
          throw error
    val readiness = new BoundedReadiness()
    val transport = new JdkHttpTransport(server, workers, readiness)
    try
      server.setExecutor(workers)
      server.createContext("/", exchange => handle(exchange, dispatcher, readiness))
      server.start()
      transport
    catch
      case NonFatal(error) =>
        transport.close()
        throw error

  private def handle(
      exchange: HttpExchange,
      dispatcher: ApiDispatcher,
      readiness: BoundedReadiness
  ): Unit =
    try
      val uri = exchange.getRequestURI
      val headers = exchange.getRequestHeaders.asScala.iterator.map { (key, values) =>
        key -> values.asScala.toVector
      }.toMap
      val response = dispatcher.dispatch(
        HttpRequest(
          exchange.getRequestMethod,
          uri.getRawPath,
          Option(uri.getRawQuery),
          headers,
          limit => readBody(exchange, limit)
        ),
        readiness.check
      )
      response.headers.foreach { (key, value) => exchange.getResponseHeaders.set(key, value) }
      exchange.getResponseHeaders.set("Connection", "close")
      if exchange.getRequestMethod == "HEAD" then exchange.sendResponseHeaders(response.status, -1)
      else
        exchange.sendResponseHeaders(response.status, response.body.length.toLong)
        exchange.getResponseBody.write(response.body)
    catch
      // Client disconnects and transport deadlines can close the connection before a response.
      case _: IOException => ()
    finally exchange.close()

  private def readBody(exchange: HttpExchange, limit: Int): Either[ApiError, Array[Byte]] =
    try
      val bytes = exchange.getRequestBody.readNBytes(limit + 1)
      Either.cond(bytes.length <= limit, bytes, ApiError.PayloadTooLarge)
    catch
      case _: SocketTimeoutException => Left(ApiError.Timeout)
      case _: IOException            => Left(ApiError.InvalidRequest)

/** A dependency probe can occupy one worker until it honors interruption or its own deadline. */
private[http] final class BoundedReadiness(timeoutMillis: Long = 250) extends AutoCloseable:
  require(timeoutMillis > 0)

  private val executor = new ThreadPoolExecutor(
    1,
    1,
    0,
    TimeUnit.MILLISECONDS,
    new SynchronousQueue[Runnable](),
    (task: Runnable) =>
      val worker = new Thread(task, "scholarchain-readiness")
      worker.setDaemon(true)
      worker
  )

  def check(probe: () => Boolean): Boolean =
    val pending = new FutureTask[Boolean](() => probe())
    try
      executor.execute(pending)
      pending.get(timeoutMillis, TimeUnit.MILLISECONDS)
    catch
      case _: InterruptedException =>
        Thread.currentThread().interrupt()
        false
      case _: TimeoutException | _: RejectedExecutionException | _: ExecutionException => false
    finally pending.cancel(true)

  override def close(): Unit =
    executor.shutdownNow()
    ()
