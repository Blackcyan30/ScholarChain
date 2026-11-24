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
  * conditional create permits submission. A claim stranded by process loss requires reconciliation.
  */
final class DynamoSubmissionLedger(store: DynamoStore) extends SubmissionLedger:
  import DynamoSubmissionLedger.*

  require(store != null, "Dynamo store is required")

  override def claim(manifest: LoadManifest): Claim =
    val key = validatedKey(manifest)
    val initial = Submission(manifest, State.Claimed, None)
    store.create(item(key, initial)) match
      case WriteResult.Written                         => Claim.Acquired
      case WriteResult.Replayed | WriteResult.Conflict =>
        val current = load(key)
        if current.manifest != manifest then Claim.Conflict
        else
          current.state match
            case State.Claimed   => Claim.InProgress
            case State.Submitted => Claim.Submitted
            case State.Unknown   => Claim.Unknown

  override def submitted(manifest: LoadManifest, response: Map[String, String]): Unit =
    val loadId = Option(response).flatMap(_.get("loadId")).filter(validLoadId)
    require(loadId.nonEmpty, "a valid Neptune load ID is required")
    settle(Submission(manifest, State.Submitted, loadId))

  override def unknown(manifest: LoadManifest): Unit =
    settle(Submission(manifest, State.Unknown, None))

  private def settle(next: Submission): Unit =
    val key = validatedKey(next.manifest)

    def needsWrite(current: Submission): Boolean =
      if current.manifest != next.manifest then
        throw new IllegalStateException("Neptune submission manifest conflicts with its claim")
      if current == next || (current.state == State.Submitted && next.state == State.Unknown)
      then false
      else if current.state == State.Claimed then true
      else throw new IllegalStateException("Neptune submission is already settled")

    if needsWrite(load(key)) then
      val result = store.replace(item(key, next), expectedRevision = 1)
      if result == WriteResult.Conflict && needsWrite(load(key)) then
        throw new IllegalStateException("Neptune submission claim changed unexpectedly")

  private def load(key: TableKey): Submission =
    val row = store.read(key).getOrElse(throw new IllegalStateException("missing Neptune claim"))
    val payload = row.payload
    if row.key != key || row.expiresAt != None || payload == null ||
      payload.getBytes(UTF_8).length > MaxPayloadBytes
    then throw new IllegalStateException("invalid Neptune submission row")
    val record = try read[Submission](payload)
    catch case NonFatal(e) => throw new IllegalStateException("invalid Neptune submission row", e)
    try
      require(record != null && record.state != null && record.loadId != null)
      require(row.revision == record.state.revision && validatedKey(record.manifest) == key)
      require(record.loadId.forall(validLoadId))
      require(record.loadId.nonEmpty == (record.state == State.Submitted))
      record
    catch case NonFatal(e) => throw new IllegalStateException("invalid Neptune submission row", e)

private object DynamoSubmissionLedger:
  private val KeyVersion = "neptune-load-submission-v1"
  // Leave room for the key and other item attributes under DynamoDB's 400 KiB item limit.
  private val MaxPayloadBytes = 384 * 1024

  private enum State(val revision: Long) derives ReadWriter:
    case Claimed extends State(1)
    case Submitted extends State(2)
    case Unknown extends State(2)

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

  private def item(key: TableKey, record: Submission): StoredItem =
    val payload = write(record)
    require(payload.getBytes(UTF_8).length <= MaxPayloadBytes, "Neptune submission is too large")
    StoredItem(key, payload, record.state.revision, expiresAt = None)
