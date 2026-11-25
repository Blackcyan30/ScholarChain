package scholarchain.services.runtime

import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets.US_ASCII
import java.util.logging.LogManager

/** Container entry point. Component configuration is injected by the deployment. */
object Main:
  configureTransportLogging()

  def main(args: Array[String]): Unit =
    if args.headOption.contains("neptune-load") then
      val result = NeptuneLoadCommand.run(args.length == 1, sys.env)
      println(ujson.write(result.document))
      if result.exitCode != 0 then System.exit(result.exitCode)
    else startService()

  private def startService(): Unit =
    ServiceConfig.read(sys.env).flatMap(ProductionRuntime.start) match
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
