package scholarchain.services.runtime

import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets.US_ASCII
import java.time.Duration
import java.util.logging.LogManager
import scala.util.control.NonFatal
import scholarchain.services.http.Operations
import scholarchain.storage.dynamodb.{AwsDynamoPort, DynamoStore, TableKey}
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration
import software.amazon.awssdk.retries.StandardRetryStrategy
import software.amazon.awssdk.services.dynamodb.DynamoDbClient

/** Container entry point. Component configuration is injected by the deployment. */
object Main:
  configureTransportLogging()

  def main(args: Array[String]): Unit =
    ServiceConfig.read(sys.env).flatMap(start) match
      case Left(issue) =>
        System.err.println(issue.message)
        System.exit(1)
      case Right(_) => ()

  private def configureTransportLogging(): Unit =
    // Set the JUL property for the JDK's system logger as well as application loggers.
    val settings = new ByteArrayInputStream("com.sun.net.httpserver.level=OFF\n".getBytes(US_ASCII))
    LogManager.getLogManager.updateConfiguration(
      settings,
      _ => (current, required) => if required == null then current else required
    )

  private def start(config: ServiceConfig): Either[StartupIssue, Unit] =
    try
      val sdkSettings = ClientOverrideConfiguration
        .builder()
        .apiCallTimeout(Duration.ofMillis(1000))
        .apiCallAttemptTimeout(Duration.ofMillis(900))
        .retryStrategy(StandardRetryStrategy.builder().maxAttempts(1).build())
        .build()
      val client = DynamoDbClient
        .builder()
        .region(config.region)
        .overrideConfiguration(sdkSettings)
        .build()
      try
        val store = new DynamoStore(new AwsDynamoPort(client, config.dynamoTables))
        val readiness = Operations(() =>
          store.read(TableKey.querySession("service-readiness", "probe"))
          store.read(TableKey.evidenceBundle("service-readiness", "probe"))
          true
        )
        val settings = ServiceRuntimeSettings(components = Set(ServiceComponent.EvidenceAndExplain))
        val runtime = ServiceRuntime.bindApplication(
          config.bind,
          ServiceRuntime.evidenceApplication(store, config.authorization, readiness, settings),
          settings.httpWorkers
        )
        try
          Runtime.getRuntime.addShutdownHook(
            new Thread(
              () =>
                try runtime.close()
                finally client.close(),
              "scholarchain-service-shutdown"
            )
          )
          Right(())
        catch
          case NonFatal(error) =>
            runtime.close()
            throw error
      catch
        case NonFatal(_) =>
          client.close()
          Left(StartupIssue.StartupFailed)
    catch case NonFatal(_) => Left(StartupIssue.StartupFailed)
