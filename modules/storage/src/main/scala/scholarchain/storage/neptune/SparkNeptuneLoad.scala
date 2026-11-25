package scholarchain.storage.neptune

import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.LoadManifest
import scholarchain.storage.dynamodb.DynamoStore
import software.amazon.awssdk.core.document.Document
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.neptunedata.model.{GetLoaderJobStatusRequest, Mode}
import software.amazon.awssdk.services.s3.S3Client

/** The caller supplies pins from the independently approved Spark publication receipt. */
final case class SparkNeptuneLoadApproval(
    runId: String,
    exportUri: String,
    publicationIndexHash: String,
    loadManifestsHash: String
):
  require(runId != null && StableIds.isRunId(runId), "invalid approved Spark run ID")
  require(exportUri != null && exportUri.nonEmpty, "missing approved Spark export URI")
  require(
    Vector(publicationIndexHash, loadManifestsHash).forall(hash =>
      hash != null && IdHash.TextHashPattern.matches(hash)
    ),
    "invalid Spark publication approval hash"
  )

final case class NeptuneLoadCounters(
    totalRecords: Long,
    totalDuplicates: Long,
    parsingErrors: Long,
    datatypeMismatchErrors: Long,
    insertErrors: Long
)

enum SparkNeptuneLoadResult:
  case Held(claim: SubmitOutcome)
  case Pending(loadId: String, status: String)
  case Rejected(loadId: String, status: String, counters: Option[NeptuneLoadCounters])
  case Verified(
      loadId: String,
      sourceUri: String,
      approvedRows: Long,
      counters: NeptuneLoadCounters
  )

/** One bounded advance for an approved, dedicated, frozen Spark export. The caller owns client
  * timeouts, polling deadlines, verification of the signed pins, and the cluster-scoped ledger.
  */
final class SparkNeptuneLoad(
    neptune: NeptunedataClient,
    s3: S3Client,
    store: DynamoStore,
    config: LoaderConfig
):
  import SparkNeptuneLoad.*
  import SparkNeptuneLoadResult.*

  require(config != null, "missing Neptune loader configuration")
  private val adapter = LoadCoordinator.sparkLoader(neptune)
  private val ledger = DynamoSubmissionLedger(store)

  def advance(approval: SparkNeptuneLoadApproval): SparkNeptuneLoadResult =
    val verifier =
      S3NeptuneArtifactVerifier(s3, approval.exportUri, approval.publicationIndexHash)
    val (manifest, artifact) = verifier.verifyApproved(approval.runId, approval.loadManifestsHash)
    val submit = LoadCoordinator(adapter, verifier, ledger)
    submit.submitVerified(manifest, artifact, config, Mode.NEW) match
      case SubmitOutcome.Submitted | SubmitOutcome.AlreadySubmitted =>
        val loadId = ledger.submittedLoadId(manifest)
        readStatus(loadId, manifest) match
          case verified: Verified =>
            artifact.source.foreach(_.confirmCurrent())
            verified
          case other => other
      case held => Held(held)

  private def readStatus(loadId: String, manifest: LoadManifest): SparkNeptuneLoadResult =
    val request = GetLoaderJobStatusRequest.builder().loadId(loadId).build()
    val response = neptune.getLoaderJobStatus(request)
    require(response.status() == "200 OK", "Neptune did not confirm loader status")
    val overall = field(response.payload(), "overallStatus")
    val sourceUri = string(overall, "fullUri")
    require(sourceUri == manifest.artifactUri, "Neptune loader status refers to a different source")
    val status = string(overall, "status")
    if PendingStates.contains(status) then Pending(loadId, status)
    else if status == "LOAD_COMPLETED" then
      val counters = NeptuneLoadCounters(
        count(overall, "totalRecords"),
        count(overall, "totalDuplicates"),
        count(overall, "parsingErrors"),
        count(overall, "datatypeMismatchErrors"),
        count(overall, "insertErrors")
      )
      // Neptune counts CSV labels and properties as records, so its count is not a row count.
      if counters.totalRecords >= manifest.recordCount && counters.totalDuplicates == 0 &&
        counters.parsingErrors == 0 && counters.datatypeMismatchErrors == 0 &&
        counters.insertErrors == 0
      then Verified(loadId, sourceUri, manifest.recordCount, counters)
      else Rejected(loadId, status, Some(counters))
    else
      require(FailedStates.contains(status), "unrecognized Neptune loader status")
      Rejected(loadId, status, None)

private object SparkNeptuneLoad:
  private val PendingStates = Set("LOAD_NOT_STARTED", "LOAD_IN_QUEUE", "LOAD_IN_PROGRESS")
  private val FailedStates = Set(
    "LOAD_CANCELLED_BY_USER",
    "LOAD_CANCELLED_DUE_TO_ERRORS",
    "LOAD_UNEXPECTED_ERROR",
    "LOAD_FAILED",
    "LOAD_S3_READ_ERROR",
    "LOAD_S3_ACCESS_DENIED_ERROR",
    "LOAD_COMMITTED_W_WRITE_CONFLICTS",
    "LOAD_DATA_DEADLOCK",
    "LOAD_DATA_FAILED_DUE_TO_FEED_MODIFIED_OR_DELETED",
    "LOAD_FAILED_BECAUSE_DEPENDENCY_NOT_SATISFIED",
    "LOAD_FAILED_INVALID_REQUEST"
  )

  private def field(value: Document, name: String): Document =
    require(value != null && value.isMap(), "invalid Neptune loader status object")
    Option(value.asMap().get(name)).getOrElse {
      throw IllegalArgumentException(s"missing Neptune loader status field: $name")
    }

  private def string(value: Document, name: String): String =
    val entry = field(value, name)
    require(entry.isString(), s"invalid Neptune loader status field: $name")
    entry.asString()

  private def count(value: Document, name: String): Long =
    val entry = field(value, name)
    require(entry.isNumber(), s"invalid Neptune loader counter: $name")
    val number = entry.asNumber().bigDecimalValue().longValueExact()
    require(number >= 0, s"invalid Neptune loader counter: $name")
    number
