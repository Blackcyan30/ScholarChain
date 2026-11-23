package scholarchain.contracts

import scala.util.control.NonFatal

private[contracts] object AwsStorageIntegrationGuards {
  def phase15Profile(optIn: Option[String], namedProfile: => Option[String]): Option[String] =
    if (optIn.contains("phase15")) namedProfile.map(_.trim).filter(_.nonEmpty)
    else None

  def cleanupVectorAndSource(vector: String, source: String)(deleteVector: => Unit)(
      deleteSource: => Unit
  ): Unit = {
    try deleteVector
    catch {
      case NonFatal(error) =>
        val message = s"Unresolved vector cleanup for $vector. Preserved source $source"
        Console.err.println(message)
        throw new IllegalStateException(message, error)
    }
    deleteSource
  }
}
