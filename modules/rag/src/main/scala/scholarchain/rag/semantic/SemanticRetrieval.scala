package scholarchain.rag.semantic

import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.{CodingErrorAction, StandardCharsets}
import scala.collection.mutable
import scala.util.control.NonFatal

import scholarchain.core.ids.{ExportHashFields, IdHash}
import scholarchain.core.wire.StrictJson.{ReadWriter, write}
import scholarchain.storage.embeddings.BoundedTextReader
import scholarchain.storage.s3.StoredObject
import scholarchain.storage.vectors.{VectorIndex, VectorMatch, VectorProvenance, VectorStore}

/** Resolve only objects in the configured ordinary S3 namespace. */
final case class TextScope(bucket: String, keyPrefix: String):
  require(bucket != null && bucket.nonEmpty, "text bucket is required")
  require(URI.create(s"s3://$bucket/").getHost == bucket, "invalid text bucket")
  require(
    keyPrefix != null && keyPrefix.endsWith("/") && safeKey(keyPrefix.dropRight(1)),
    "text prefix must be a nonempty object directory"
  )

  private def safeKey(key: String): Boolean =
    ExportHashFields.valid(key) && key.split("/", -1).forall { part =>
      part.nonEmpty && part != "." && part != ".." && !part.exists(c => c.isControl || c == '\\')
    }

  private[semantic] def resolve(pointer: String): String =
    val uri = URI.create(pointer)
    require(
      uri.getScheme == "s3" && uri.getRawAuthority == bucket && uri.getRawQuery == null &&
        uri.getRawFragment == null,
      "text URI is outside the configured bucket"
    )
    val key = Option(uri.getPath).getOrElse("").stripPrefix("/")
    require(safeKey(key) && key.startsWith(keyPrefix), "text URI is outside the configured prefix")
    key

/** Source pointer count and total UTF-8 source pointer bytes are bounded per passage. */
final case class ContextLimits(
    maxObjectBytes: Int,
    maxExcerptCodePoints: Int,
    maxSourcePointers: Int
):
  require(
    maxObjectBytes > 0 && maxExcerptCodePoints > 0 && maxSourcePointers > 0,
    "invalid context limits"
  )

/** Synthesis treats the excerpt as data. Semantic passages cannot establish exact graph facts. */
final case class SemanticPassage private[semantic] (
    vectorKey: String,
    documentId: String,
    documentType: String,
    entityId: String,
    windowStartYear: Int,
    windowEndYear: Int,
    textS3Uri: String,
    textHash: String,
    source: String,
    runId: String,
    policyVersion: Option[String],
    promptVersion: Option[String],
    sourcePointersHash: String,
    sourcePointers: Vector[String],
    excerpt: String,
    excerptTruncated: Boolean
) derives ReadWriter:
  private[rag] def compatibleChunk(other: SemanticPassage): Boolean =
    val sameSource = copy(
      vectorKey = other.vectorKey,
      excerpt = other.excerpt,
      excerptTruncated = other.excerptTruncated
    ) == other
    val sameExcerpt = excerpt == other.excerpt && excerptTruncated == other.excerptTruncated
    val shorterExcerpt = excerptTruncated && excerpt.length < other.excerpt.length &&
      other.excerpt.startsWith(excerpt)
    val longerExcerpt = other.excerptTruncated && other.excerpt.length < excerpt.length &&
      excerpt.startsWith(other.excerpt)
    sameSource && (sameExcerpt || shorterExcerpt || longerExcerpt)

final case class SemanticContext private[semantic] (
    schemaVersion: Int,
    evidenceScope: String,
    index: String,
    embeddingModel: String,
    passages: Vector[SemanticPassage],
    excludedHitCount: Int
) derives ReadWriter:
  def toJson: String = write(this)

/** Distance is an index-specific retrieval signal. It does not authorize a graph claim. */
final case class ScoredSemanticPassage private[semantic] (
    passage: SemanticPassage,
    distance: Option[Float]
) derives ReadWriter

final case class ScoredSemanticContext private[semantic] (
    index: String,
    embeddingModel: String,
    passages: Vector[ScoredSemanticPassage],
    excludedHitCount: Int
)

final class SemanticRetrieval(
    vectors: VectorStore,
    reader: BoundedTextReader,
    textScope: TextScope,
    limits: ContextLimits
):
  def retrieve(
      index: VectorIndex,
      embedding: Vector[Float],
      topK: Int,
      filters: Map[String, ujson.Value],
      model: EmbeddingModelVersion
  ): SemanticContext =
    val scored = readPassages(index, embedding, topK, filters, model, verifyFilters = false)
    SemanticContext(
      schemaVersion = 1,
      evidenceScope = "SEMANTIC_CONTEXT",
      index = scored.index,
      embeddingModel = scored.embeddingModel,
      passages = scored.passages.map(_.passage),
      excludedHitCount = scored.excludedHitCount
    )

  def retrieveScored(
      index: VectorIndex,
      embedding: Vector[Float],
      topK: Int,
      filters: Map[String, ujson.Value],
      model: EmbeddingModelVersion
  ): ScoredSemanticContext =
    readPassages(index, embedding, topK, filters, model, verifyFilters = true)

  private def readPassages(
      index: VectorIndex,
      embedding: Vector[Float],
      topK: Int,
      filters: Map[String, ujson.Value],
      model: EmbeddingModelVersion,
      verifyFilters: Boolean
  ): ScoredSemanticContext =
    require(embedding.size == model.dimensions, "query vector does not match model dimensions")
    val requiredFilters = Map(
      "embeddingModel" -> ujson.Str(model.wire),
      "vectorSchemaVersion" -> ujson.Str("2")
    )
    require(
      filters != null && requiredFilters.forall((field, value) =>
        filters.get(field).forall(_ == value)
      ),
      "query filters do not match the required embedding model or vector schema"
    )
    val queryFilters = filters ++ requiredFilters
    val response = vectors.query(index, embedding, topK, queryFilters)
    val checkedFilters = if verifyFilters then queryFilters else requiredFilters
    val seen = mutable.HashSet.empty[String]
    val passages = response.matches.take(topK).flatMap { hit =>
      val compatible =
        checkedFilters.forall((field, value) => hit.metadata.get(field).contains(value))
      if compatible && seen.add(hit.key) then
        resolve(hit).map(passage => ScoredSemanticPassage(passage, hit.distance))
      else None
    }
    ScoredSemanticContext(
      index = index.name,
      embeddingModel = model.wire,
      passages = passages,
      excludedHitCount = response.rejected.size + response.matches.size - passages.size
    )

  private def resolve(hit: VectorMatch): Option[SemanticPassage] =
    val metadata = hit.metadata
    try
      val pointer = metadata("textS3Uri").str
      val key = textScope.resolve(pointer)
      reader.get(textScope.bucket, key, limits.maxObjectBytes).flatMap { obj =>
        require(obj.bytes.size <= limits.maxObjectBytes, "text exceeds byte limit")
        val checked = StoredObject.checked(obj.bytes, obj.hash, obj.sourceReferences)
        val sources = checked.sourceReferences
        require(
          sources.size <= limits.maxSourcePointers && sources.forall(ExportHashFields.valid) &&
            sources.iterator
              .map(s => s.getBytes(StandardCharsets.UTF_8).length.toLong)
              .sum <= limits.maxObjectBytes,
          "source pointers exceed context limits"
        )
        val sourcesHash = metadata("sourcePointersHash").str
        require(
          VectorProvenance.sourcePointersHash(sources) == sourcesHash,
          "indexed provenance differs"
        )
        val decoded = StandardCharsets.UTF_8
          .newDecoder()
          .onMalformedInput(CodingErrorAction.REPORT)
          .onUnmappableCharacter(CodingErrorAction.REPORT)
          .decode(ByteBuffer.wrap(checked.bytes.toArray))
          .toString
        val text = SemanticText.normalize(decoded)
        val hash = metadata("textHash").str
        require(IdHash.textHash(text) == hash, "semantic text differs from the indexed hash")
        val length = text.codePointCount(0, text.length)
        val end = text.offsetByCodePoints(0, math.min(length, limits.maxExcerptCodePoints))
        val excerpt = text.substring(0, end)
        Option.when(SemanticExcerpt.hasContent(excerpt))(
          SemanticPassage(
            hit.key,
            metadata("documentId").str,
            metadata("documentType").str,
            metadata("entityId").str,
            metadata("windowStartYear").num.toInt,
            metadata("windowEndYear").num.toInt,
            pointer,
            hash,
            metadata("source").str,
            metadata("runId").str,
            metadata.get("policyVersion").map(_.str),
            metadata.get("promptVersion").map(_.str),
            sourcesHash,
            sources.sorted,
            excerpt,
            length > limits.maxExcerptCodePoints
          )
        )
      }
    catch case NonFatal(_) => None

private object SemanticExcerpt:
  // Default_Ignorable_Code_Point, Unicode 17.0.0. Adjacent intervals are merged.
  // https://www.unicode.org/Public/17.0.0/ucd/DerivedCoreProperties.txt
  private val defaultIgnorableRanges = Vector(
    0x00ad -> 0x00ad,
    0x034f -> 0x034f,
    0x061c -> 0x061c,
    0x115f -> 0x1160,
    0x17b4 -> 0x17b5,
    0x180b -> 0x180f,
    0x200b -> 0x200f,
    0x202a -> 0x202e,
    0x2060 -> 0x206f,
    0x3164 -> 0x3164,
    0xfe00 -> 0xfe0f,
    0xfeff -> 0xfeff,
    0xffa0 -> 0xffa0,
    0xfff0 -> 0xfff8,
    0x1bca0 -> 0x1bca3,
    0x1d173 -> 0x1d17a,
    0xe0000 -> 0xe0fff
  )

  // Classify the clipped excerpt while keeping its exact text for citations.
  def hasContent(excerpt: String): Boolean =
    excerpt.codePoints().anyMatch { codePoint =>
      !Character.isISOControl(codePoint) &&
      !SemanticText.isBlank(Character.toString(codePoint)) &&
      !defaultIgnorableRanges.exists((first, last) => codePoint >= first && codePoint <= last)
    }
