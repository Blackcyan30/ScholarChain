package scholarchain.storage.dynamodb

import java.nio.charset.StandardCharsets
import java.util.Base64
import scala.util.control.NonFatal

import scholarchain.core.ids.ExportHashFields
import scholarchain.core.wire.StrictJson.{ReadWriter, read as readJson, write}

enum Table:
  case RunLedger, EntityLinkCache, QuerySession, EvidenceBundle, ArtifactRegistry

final case class TableKey private (table: Table, partition: String, sort: String)

object TableKey:
  private def key(table: Table, partition: String, sort: String): TableKey =
    require(
      partition != null && partition.trim.nonEmpty && ExportHashFields.valid(partition),
      "partition must be nonblank UTF-16"
    )
    require(
      sort != null && sort.trim.nonEmpty && ExportHashFields.valid(sort),
      "sort key must be nonblank UTF-16"
    )
    TableKey(table, partition, sort)

  def runLedger(runId: String, entryId: String): TableKey = key(Table.RunLedger, runId, entryId)
  def entityLink(sourceId: String, policyVersion: String): TableKey =
    key(Table.EntityLinkCache, sourceId, policyVersion)
  def querySession(queryId: String, entryId: String): TableKey =
    key(Table.QuerySession, queryId, entryId)
  def evidenceBundle(queryId: String, bundleId: String): TableKey =
    key(Table.EvidenceBundle, queryId, bundleId)
  def artifact(artifactId: String, version: String): TableKey =
    key(Table.ArtifactRegistry, artifactId, version)

  private[dynamodb] def decode(table: Table, partition: String, sort: String): TableKey =
    key(table, partition, sort)

final case class StoredItem(key: TableKey, payload: String, revision: Long, expiresAt: Option[Long])

enum WriteResult:
  case Written, Replayed, Conflict

trait DynamoPort:
  def get(key: TableKey): Option[StoredItem]
  def putIfAbsent(item: StoredItem): Boolean
  def putIfRevision(item: StoredItem, expected: Long): Boolean

final case class EmbeddingAttempt(
    runId: String,
    vectorKey: String,
    textHash: String,
    modelVersion: String,
    attempt: Int,
    status: String,
    failure: Option[String],
    sourcePointers: Vector[String],
    portAttempts: Int = 0,
    storedVectorKey: String = "",
    selectors: Map[String, String] = Map.empty,
    embeddingAttempts: Int = 0
) derives ReadWriter

/** Optimistic, strongly consistent record access. The caller provides validated payloads. */
final class DynamoStore(port: DynamoPort):
  private def validate(item: StoredItem): Unit =
    require(
      item != null && item.key != null && item.key.table != null && item.payload != null,
      "key and payload are required"
    )
    TableKey.decode(item.key.table, item.key.partition, item.key.sort)
    require(item.revision > 0, "revision must be positive")
    require(item.expiresAt != null && item.expiresAt.forall(_ > 0), "invalid expiry")
    require(
      item.key.table == Table.QuerySession || item.expiresAt.isEmpty,
      "only query sessions are disposable"
    )

  def read(key: TableKey): Option[StoredItem] = port.get(key)

  private def reserved(key: TableKey): Boolean =
    (key.table == Table.ArtifactRegistry && Set("embedding", "embedding-published").contains(
      key.sort
    )) ||
      (key.table == Table.RunLedger && key.sort.startsWith("embedding#"))

  private def createReserved(item: StoredItem): WriteResult =
    validate(item)
    require(item.revision == 1, "initial revision must be one")
    if port.putIfAbsent(item) then WriteResult.Written
    else if port.get(item.key).contains(item) then WriteResult.Replayed
    else WriteResult.Conflict

  def create(item: StoredItem): WriteResult =
    validate(item)
    require(!reserved(item.key), "embedding keys are reserved")
    createReserved(item)

  def replace(item: StoredItem, expectedRevision: Long): WriteResult =
    validate(item)
    require(!reserved(item.key), "embedding records are immutable")
    require(
      expectedRevision > 0 && expectedRevision < Long.MaxValue &&
        item.revision == expectedRevision + 1,
      "revision must advance by one"
    )
    if port.putIfRevision(item, expectedRevision) then WriteResult.Written
    else if port.get(item.key).contains(item) then WriteResult.Replayed
    else WriteResult.Conflict

  private def attemptKey(runId: String, vectorKey: String, attempt: Int): TableKey =
    require(
      vectorKey != null && vectorKey.trim.nonEmpty && ExportHashFields.valid(vectorKey) &&
        attempt > 0,
      "invalid attempt key"
    )
    val encoded = Base64.getUrlEncoder.withoutPadding.encodeToString(
      vectorKey.getBytes(StandardCharsets.UTF_8)
    )
    TableKey.runLedger(runId, s"embedding#$encoded#$attempt")

  private def validateAttempt(entry: EmbeddingAttempt): Unit =
    require(entry != null, "attempt required")
    require(
      entry.textHash != null && entry.textHash.matches("sha256:[0-9a-f]{64}"),
      "invalid text hash"
    )
    require(
      entry.modelVersion != null && entry.modelVersion.trim.nonEmpty &&
        ExportHashFields.valid(entry.modelVersion),
      "model required"
    )
    require(Set("SUCCEEDED", "FAILED", "UNKNOWN").contains(entry.status), "invalid status")
    require(entry.portAttempts >= 0, "invalid vector port attempt count")
    require(entry.embeddingAttempts >= 0, "invalid embedding attempt count")
    require(
      entry.storedVectorKey != null && ExportHashFields.valid(entry.storedVectorKey),
      "invalid stored vector key"
    )
    require(
      entry.selectors != null && entry.selectors.forall((key, value) =>
        key != null && key.nonEmpty && value != null && value.nonEmpty &&
          ExportHashFields.valid(key) && ExportHashFields.valid(value)
      ),
      "invalid selectors"
    )
    require(
      entry.failure != null && entry.failure.forall(s => s != null && s.trim.nonEmpty),
      "invalid failure"
    )
    require((entry.status != "SUCCEEDED") == entry.failure.nonEmpty, "failure must match status")
    require(
      entry.sourcePointers != null && entry.sourcePointers.nonEmpty &&
        entry.sourcePointers.forall(s => s != null && s.trim.nonEmpty) &&
        entry.sourcePointers.distinct.size == entry.sourcePointers.size,
      "source pointers required"
    )
    attemptKey(entry.runId, entry.vectorKey, entry.attempt)

  private def claimKey(vectorKey: String): TableKey = TableKey.artifact(vectorKey, "embedding")

  private def claimMatches(entry: EmbeddingAttempt): Boolean =
    port.get(claimKey(entry.vectorKey)).exists { item =>
      validateStored(item, claimKey(entry.vectorKey))
      val expected = write(Vector(entry.textHash, entry.modelVersion))
      item.payload == expected
    }

  private def validateStored(item: StoredItem, expected: TableKey): Unit =
    if item == null || item.key != expected || item.revision != 1 || item.expiresAt != None ||
      item.payload == null
    then throw new IllegalStateException("invalid immutable embedding row")

  private def decodeAttempt(item: StoredItem, expected: TableKey): EmbeddingAttempt =
    validateStored(item, expected)
    try
      val entry = readJson[EmbeddingAttempt](item.payload)
      validateAttempt(entry)
      if attemptKey(entry.runId, entry.vectorKey, entry.attempt) != expected || !claimMatches(entry)
      then throw new IllegalStateException("embedding attempt identity mismatch")
      entry
    catch
      case e: IllegalStateException => throw e
      case NonFatal(e) => throw new IllegalStateException("invalid embedding attempt", e)

  def recordEmbeddingAttempt(entry: EmbeddingAttempt): WriteResult =
    validateAttempt(entry)
    if !claimMatches(entry) then return WriteResult.Conflict
    val result = createReserved(
      StoredItem(attemptKey(entry.runId, entry.vectorKey, entry.attempt), write(entry), 1, None)
    )
    if result == WriteResult.Conflict &&
      embeddingAttempt(entry.runId, entry.vectorKey, entry.attempt).contains(entry)
    then WriteResult.Replayed
    else result

  def embeddingAttempt(runId: String, vectorKey: String, attempt: Int): Option[EmbeddingAttempt] =
    val key = attemptKey(runId, vectorKey, attempt)
    port.get(key).map(item => decodeAttempt(item, key))

  /** Atomically binds a vector key to its text hash and model version across runs. */
  def claimEmbedding(vectorKey: String, textHash: String, modelVersion: String): WriteResult =
    require(textHash != null && textHash.matches("sha256:[0-9a-f]{64}"), "invalid text hash")
    require(
      modelVersion != null && modelVersion.trim.nonEmpty && ExportHashFields.valid(modelVersion),
      "invalid model version"
    )
    require(
      vectorKey != null && vectorKey.trim.nonEmpty && ExportHashFields.valid(vectorKey),
      "invalid vector key"
    )
    createReserved(
      StoredItem(
        TableKey.artifact(vectorKey, "embedding"),
        write(Vector(textHash, modelVersion)),
        1,
        None
      )
    )

  /** Mark a verified successful attempt as published; the claim by itself is insufficient. */
  def markEmbeddingPublished(runId: String, vectorKey: String, attempt: Int): WriteResult =
    embeddingAttempt(runId, vectorKey, attempt) match
      case None                                       => WriteResult.Conflict
      case Some(entry) if entry.status != "SUCCEEDED" => WriteResult.Conflict
      case Some(entry)                                =>
        val key = TableKey.artifact(vectorKey, "embedding-published")
        val candidate = StoredItem(key, write(entry), 1, None)
        if port.putIfAbsent(candidate) then WriteResult.Written
        else
          publishedEmbedding(vectorKey) match
            case Some(existing)
                if existing.textHash == entry.textHash &&
                  existing.modelVersion == entry.modelVersion =>
              WriteResult.Replayed
            case _ => WriteResult.Conflict

  def publishedEmbedding(vectorKey: String): Option[EmbeddingAttempt] =
    val key = TableKey.artifact(vectorKey, "embedding-published")
    port.get(key).map { row =>
      validateStored(row, key)
      val entry = try readJson[EmbeddingAttempt](row.payload)
      catch case NonFatal(e) => throw new IllegalStateException("invalid publication", e)
      val attempt = try embeddingAttempt(entry.runId, vectorKey, entry.attempt)
      catch case NonFatal(e) => throw new IllegalStateException("invalid publication attempt", e)
      if entry.vectorKey != vectorKey || entry.status != "SUCCEEDED" || !attempt.contains(entry)
      then throw new IllegalStateException("publication has no matching successful attempt")
      entry
    }
