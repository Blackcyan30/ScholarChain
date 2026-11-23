package scholarchain.rag.semantic

import java.text.Normalizer
import java.util.regex.Pattern

import scholarchain.core.ids.{ExportHashFields, IdHash}
import scholarchain.core.model.{DocumentType, Provenance, SemanticDocument}
import scholarchain.core.validation.Validation

/** Changing the model, resolved revision or output dimensions changes the stored identity. */
final case class EmbeddingModelVersion(modelId: String, revision: String, dimensions: Int):
  private val token = "[A-Za-z0-9][A-Za-z0-9._:/-]*"
  require(modelId != null && modelId.matches(token), "invalid model ID")
  require(revision != null && revision.matches(token), "invalid model revision")
  require(dimensions > 0, "dimensions must be positive")

  def wire: String = s"$modelId@$revision#$dimensions"

final case class YearWindow(start: Int, end: Int):
  require(start <= end, "inverted year window")

  def contains(year: Int): Boolean = start <= year && year <= end

/** Split NFC text at code point boundaries without dropping or duplicating characters. */
final case class ChunkPolicy(maxCodePoints: Int, maxChunks: Int):
  require(maxCodePoints > 0 && maxChunks > 0, "chunk limits must be positive")

  def split(text: String): Vector[String] =
    val normalized = SemanticText.normalize(text)
    val length = normalized.codePointCount(0, normalized.length)
    require(length.toLong <= maxCodePoints.toLong * maxChunks, "text exceeds total chunk budget")
    val chunks = Vector.newBuilder[String]
    var start = 0
    var remaining = length
    while remaining > 0 do
      val count = math.min(remaining, maxCodePoints)
      val end = normalized.offsetByCodePoints(start, count)
      chunks += normalized.substring(start, end)
      start = end
      remaining -= count
    chunks.result()

private[semantic] object SemanticText:
  private val whiteSpace = Pattern.compile("\\p{IsWhite_Space}*")

  def isBlank(text: String): Boolean = whiteSpace.matcher(text).matches()

  def normalize(text: String): String =
    require(text != null && !isBlank(text) && ExportHashFields.valid(text), "invalid semantic text")
    Normalizer.normalize(text, Normalizer.Form.NFC)

final case class RenderedDocument private[semantic] (
    documentType: DocumentType,
    entityId: String,
    window: YearWindow,
    templateVersion: String,
    text: String,
    sourcePointers: Vector[String]
):
  def chunks(policy: ChunkPolicy): Vector[RenderedChunk] =
    policy.split(text).zipWithIndex.collect {
      case (part, ordinal) if !SemanticText.isBlank(part) =>
        RenderedChunk(
          documentType,
          entityId,
          window,
          templateVersion,
          policy.maxCodePoints,
          ordinal,
          part,
          sourcePointers
        )
    }

/** The caller writes `text` as NFC UTF-8 to ordinary S3 before using this reference. */
final case class RenderedChunk private[semantic] (
    documentType: DocumentType,
    entityId: String,
    window: YearWindow,
    templateVersion: String,
    chunkCodePoints: Int,
    ordinal: Int,
    text: String,
    sourcePointers: Vector[String]
):
  def textHash: String = IdHash.textHash(text)

  def sourceVersion(upstreamVersion: String): String =
    require(
      upstreamVersion != null && !upstreamVersion.isBlank && ExportHashFields.valid(
        upstreamVersion
      ),
      "invalid upstream source version"
    )
    s"$templateVersion/chunk-v1-$chunkCodePoints/window-v1/${window.start}/${window.end}/$upstreamVersion"

  def documentId(upstreamVersion: String): String =
    SemanticDocument.stableId(
      entityId,
      sourceVersion(upstreamVersion),
      documentType,
      Some(ordinal),
      textHash
    )

  def document(
      upstreamVersion: String,
      textS3Uri: String,
      provenance: Provenance
  ): SemanticDocument =
    val value = SemanticDocument(
      documentId(upstreamVersion),
      documentType,
      entityId,
      sourceVersion(upstreamVersion),
      Some(ordinal),
      window.start,
      window.end,
      textHash,
      textS3Uri,
      sourcePointers,
      provenance
    )
    require(Validation.errors(value).isEmpty, "invalid semantic document")
    value
