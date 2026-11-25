package scholarchain.storage.neptune

import java.net.URI
import java.nio.charset.StandardCharsets.UTF_8
import scala.util.control.NonFatal
import scholarchain.core.ids.{ExportHashFields, IdHash}
import scholarchain.core.model.LoadManifest
import scholarchain.core.validation.Validation
import scholarchain.core.wire.StrictJson.{ReadWriter, read, write}
import scholarchain.storage.dynamodb.{DynamoStore, StoredItem, TableKey, WriteResult}

/** Keeps one permanent submission record per immutable Neptune source URI. Only an acknowledged
  * reservation permits submission. An attempt can release its own claim before it sends a request.
  * A claim stranded by process loss requires reconciliation.
  */
final class DynamoSubmissionLedger(store: DynamoStore) extends SubmissionLedger:
  import DynamoSubmissionLedger.*

  require(store != null, "Dynamo store is required")

  override def claim(manifest: LoadManifest): Claim =
    acquire(manifest).fold(identity, _ => Claim.Acquired)

  override private[neptune] def reserve(manifest: LoadManifest): Either[Claim, SubmissionAttempt] =
    acquire(manifest).map { revision =>
      new SubmissionAttempt:
        def submitted(response: Map[String, String]): Unit =
          settle(success(manifest, response), Some(revision))
        def unknown(): Unit = settle(Submission(manifest, State.Unknown, None), Some(revision))
        def releaseUnsent(): Unit =
          settle(Submission(manifest, State.Unsent, None), Some(revision))
    }

  private def acquire(manifest: LoadManifest): Either[Claim, Long] =
    val key = validatedKey(manifest)
    val initial = Submission(manifest, State.Claimed, None)
    store.create(item(key, initial, 1L)) match
      case WriteResult.Written                         => Right(1L)
      case WriteResult.Replayed | WriteResult.Conflict =>
        val (current, revision) = load(key)
        if current.manifest == manifest && current.state == State.Unsent then
          val next = Math.addExact(revision, 1L)
          store.replace(item(key, initial, next), revision) match
            case WriteResult.Written                         => Right(next)
            case WriteResult.Replayed | WriteResult.Conflict =>
              Left(claimState(manifest, load(key)._1))
        else Left(claimState(manifest, current))

  private def claimState(manifest: LoadManifest, current: Submission): Claim =
    if current.manifest != manifest then Claim.Conflict
    else
      current.state match
        case State.Submitted              => Claim.Submitted
        case State.Unknown                => Claim.Unknown
        case State.Claimed | State.Unsent => Claim.InProgress

  override def submitted(manifest: LoadManifest, response: Map[String, String]): Unit =
    settle(success(manifest, response), None)

  private[neptune] def submittedLoadId(manifest: LoadManifest): String =
    val (record, _) = load(validatedKey(manifest))
    require(
      record.manifest == manifest && record.state == State.Submitted,
      "Neptune load ID is absent from the submission ledger"
    )
    record.loadId.get

  private def success(manifest: LoadManifest, response: Map[String, String]): Submission =
    val loadId = Option(response).flatMap(_.get("loadId")).filter(validLoadId)
    require(loadId.nonEmpty, "a valid Neptune load ID is required")
    Submission(manifest, State.Submitted, loadId)

  override def unknown(manifest: LoadManifest): Unit =
    settle(Submission(manifest, State.Unknown, None), None)

  private def settle(next: Submission, reservation: Option[Long]): Unit =
    val key = validatedKey(next.manifest)

    def needsWrite(observed: (Submission, Long)): Boolean =
      val (current, revision) = observed
      if current.manifest != next.manifest then
        throw new IllegalStateException("Neptune submission manifest conflicts with its claim")
      if !reservation.forall(r => revision == r || revision - 1L == r) then
        throw new IllegalStateException("Neptune submission reservation is no longer current")
      if current == next || (current.state == State.Submitted && next.state == State.Unknown)
      then false
      else if current.state == State.Claimed && reservation.forall(_ == revision) then true
      else throw new IllegalStateException("Neptune submission is already settled")

    val observed = load(key)
    if needsWrite(observed) then
      val revision = observed._2
      val result = store.replace(item(key, next, Math.addExact(revision, 1L)), revision)
      if result == WriteResult.Conflict && needsWrite(load(key)) then
        throw new IllegalStateException("Neptune submission claim changed unexpectedly")

  private def load(key: TableKey): (Submission, Long) =
    val row = store.read(key).getOrElse(throw new IllegalStateException("missing Neptune claim"))
    val payload = row.payload
    if row.key != key || row.expiresAt != None || payload == null ||
      payload.getBytes(UTF_8).length > MaxPayloadBytes
    then throw new IllegalStateException("invalid Neptune submission row")
    val record = try read[Submission](payload)
    catch case NonFatal(e) => throw new IllegalStateException("invalid Neptune submission row", e)
    try
      require(record != null && record.state != null && record.loadId != null)
      val claimRevision = row.revision > 0 && row.revision % 2L == 1L
      require(row.revision > 0 && claimRevision == (record.state == State.Claimed))
      require(validatedKey(record.manifest) == key)
      require(record.loadId.forall(validLoadId))
      require(record.loadId.nonEmpty == (record.state == State.Submitted))
      record -> row.revision
    catch case NonFatal(e) => throw new IllegalStateException("invalid Neptune submission row", e)

private object DynamoSubmissionLedger:
  private val KeyVersion = "neptune-load-submission-v1"
  // Leave room for the key and other item attributes under DynamoDB's 400 KiB item limit.
  private val MaxPayloadBytes = 384 * 1024

  // Odd revisions own a claim. Even revisions carry a terminal or known-unsent receipt.
  private enum State derives ReadWriter:
    case Claimed, Submitted, Unknown, Unsent

  private final case class Submission(
      manifest: LoadManifest,
      state: State,
      loadId: Option[String]
  ) derives ReadWriter

  private def validatedKey(manifest: LoadManifest): TableKey =
    require(
      manifest != null && manifest.destination == "NEPTUNE" &&
        Validation.errors(manifest).isEmpty,
      "invalid Neptune load manifest"
    )
    val uri = URI.create(manifest.artifactUri)
    val digest = IdHash.sha256Hex(uri.getHost + uri.getPath)
    TableKey.artifact(s"neptune:$digest", KeyVersion)

  private def validLoadId(id: String): Boolean =
    id != null && id.nonEmpty && ExportHashFields.valid(id) &&
      !id.exists(c => c.isWhitespace || Character.isISOControl(c))

  private def item(key: TableKey, record: Submission, revision: Long): StoredItem =
    val payload = write(record)
    require(payload.getBytes(UTF_8).length <= MaxPayloadBytes, "Neptune submission is too large")
    StoredItem(key, payload, revision, expiresAt = None)
