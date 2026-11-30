package scholarchain.storage.neptune

import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction.REPORT
import java.nio.charset.StandardCharsets.UTF_8
import scala.collection.mutable
import scala.jdk.CollectionConverters.*

import scholarchain.core.ids.IdHash
import scholarchain.core.model.{CoauthorEdge, GraphEdge, GraphNode, LoadManifest, WorkRecord}
import scholarchain.core.validation.{Validation, Validator}
import scholarchain.core.wire.{RecordCodec, Wire}
import scholarchain.storage.s3.StoredObject
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.{GetObjectRequest, ListObjectsV2Request}

final class VerifiedNeptuneSource private[neptune] (
    private[neptune] val uri: String,
    private[neptune] val contentHash: String,
    private[neptune] val confirmCurrent: () => Unit
)

/** Verifies a bounded Spark publication pinned by the approved publication index SHA-256. The
  * deployment must freeze the exact CSV prefix against writes and deletes until Neptune finishes.
  * Neptune resolves the prefix asynchronously and accepts neither version IDs nor an enumerated key
  * list. The final inventory only detects changes up to the verification call.
  */
final class S3NeptuneArtifactVerifier private[neptune] (
    client: S3Client,
    exportUri: String,
    indexHash: String,
    heapBytes: Long
) extends ArtifactVerifier:
  import S3NeptuneArtifactVerifier.*

  /** Bounds the decoded graph by this JVM's maximum heap, so an undersized task refuses. */
  def this(client: S3Client, exportUri: String, indexHash: String) =
    this(client, exportUri, indexHash, Runtime.getRuntime.maxMemory)

  require(
    client != null && exportUri != null && validHash(indexHash) && heapBytes > 0,
    "invalid binding"
  )
  private val root = URI.create(exportUri.stripSuffix("/"))
  private val bucket = root.getHost
  private val keyRoot = Option(root.getRawPath).getOrElse("").stripPrefix("/")
  require(
    root.getScheme == "s3" && bucket != null && bucket.matches(
      "[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]"
    ) &&
      root.getRawAuthority == bucket && root.getRawQuery == null && root.getRawFragment == null &&
      validPath(keyRoot),
    "invalid Spark export URI"
  )
  private val rootUri = s"s3://$bucket/$keyRoot"

  private val sourceUri = s"$rootUri/$CsvFolder"

  private def verifySource(manifest: LoadManifest): Unit =
    require(
      Validation.errors(manifest).isEmpty && manifest.destination == "NEPTUNE" &&
        manifest.artifactUri == sourceUri && manifest.sourcePointers.contains(
          s"$rootUri/$CsvIndex"
        ),
      "manifest is outside the dedicated Neptune export prefix"
    )

  override def verify(manifest: LoadManifest): VerifiedArtifact =
    verifySource(manifest)
    verifyExport(None) { published =>
      require(published == manifest, "Neptune manifest differs from the approved publication")
    }._2

  private[neptune] def verifyApproved(
      runId: String,
      loadManifestsHash: String
  ): (LoadManifest, VerifiedArtifact) =
    verifyExport(Some(loadManifestsHash)) { published =>
      require(published.runId == runId, "Neptune manifest differs from the approved run")
      require(published.recordCount > 0, "the approved Neptune export is empty")
    }

  private def verifyExport(
      loadManifestsHash: Option[String]
  )(checkManifest: LoadManifest => Unit): (LoadManifest, VerifiedArtifact) =
    val budget = new ReadBudget
    require(
      utf8(budget.read("_SUCCESS")) == s"$indexHash\n",
      "Spark publication marker does not match the approved hash"
    )
    val index = uniqueDigests(
      indexedLines(budget.checked("_publication-index.ndjson", indexHash)).map { row =>
        require(row.keySet == Set("path", "sha256"), "invalid publication index entry")
        row("path").str -> s"sha256:${row("sha256").str}"
      }
    )
    def published(path: String): String =
      index.getOrElse(path, throw IllegalArgumentException("missing published artifact"))

    val manifestPath = "_load-manifests.ndjson"
    val manifestDigest = published(manifestPath)
    require(loadManifestsHash.forall(_ == manifestDigest), "load manifest approval hash mismatch")
    val listed = utf8(budget.checked(manifestPath, manifestDigest)).linesIterator
      .map(line => decoded[LoadManifest](ujson.read(line)))
      .toVector
    val neptune = listed.filter(_.destination == "NEPTUNE")
    require(neptune.size == 1, "publication must contain one Neptune manifest")
    val manifest = neptune.head
    verifySource(manifest)
    checkManifest(manifest)
    require(published(CsvIndex) == manifest.contentHash, "CSV index hash mismatch")
    val csvs = uniqueDigests(
      indexedLines(budget.checked(CsvIndex, manifest.contentHash)).map { row =>
        require(row.keySet == Set("artifactUri", "contentHash"), "invalid CSV index entry")
        relative(row("artifactUri").str) -> row("contentHash").str
      }
    )
    require(
      csvs.nonEmpty && csvs.keys.forall(isCsv) && index.filter(_._1.startsWith(CsvFolder)) == csvs,
      "published CSV file sets disagree"
    )

    val before = inventory()
    require(before.keySet == csvs.keySet, "S3 contains an unverified or missing CSV file")
    val graph = verifiedGraph(listed, index, budget, manifest)
    val rows = NeptuneCsv.Verification(graph)
    csvs.foreach { (path, digest) =>
      val contents = utf8(budget.checked(path, digest, Some(before(path))))
      rows.verifyShard(contents, vertex = path.startsWith(s"${CsvFolder}vertices-"))
    }
    rows.requireComplete()
    def confirmCurrent(): Unit =
      require(inventory() == before, "Neptune source changed during verification")
    confirmCurrent()
    manifest -> VerifiedArtifact(
      sourceUri,
      manifest.contentHash,
      manifest.recordCount,
      graph,
      Some(new VerifiedNeptuneSource(sourceUri, manifest.contentHash, () => confirmCurrent()))
    )

  private def verifiedGraph(
      manifests: Vector[LoadManifest],
      index: Map[String, String],
      budget: ReadBudget,
      load: LoadManifest
  ): GraphBatch =
    val graphPrefix = s"$rootUri/$TypedFolder"
    val parts =
      manifests.filter(m => m.destination == "S3" && m.artifactUri.startsWith(graphPrefix))
    val byPath = parts.map(p => relative(p.artifactUri) -> p).toMap
    val expected = index.filter((path, _) => isTypedPart(path))
    require(
      byPath.nonEmpty && byPath.size == parts.size &&
        byPath.map((name, part) => name -> part.contentHash) == expected &&
        parts.forall(p => p.runId == load.runId && p.recordCount <= MaxTypedRows) &&
        parts.map(_.recordCount).sum <= MaxTypedRows,
      "typed graph parts are incomplete or outside the bounded export"
    )
    val heapNeeded = HeapBaselineBytes + parts.map(_.recordCount).sum * HeapBytesPerTypedRow
    require(
      heapNeeded <= heapBytes,
      s"typed graph needs about ${heapNeeded >> 20} MiB of heap; this JVM allows ${heapBytes >> 20}"
    )
    val nodes = Vector.newBuilder[GraphNode]
    val edges = Vector.newBuilder[GraphEdge]
    val coauthors = Vector.newBuilder[CoauthorEdge]
    val works = Vector.newBuilder[WorkRecord]
    byPath.toVector.sortBy(_._1).foreach { (path, part) =>
      var count = 0L
      utf8(budget.checked(path, part.contentHash, part = true)).linesIterator.foreach { line =>
        count += 1
        require(count <= part.recordCount, "typed graph part exceeds its declared record count")
        val row = ujson.read(line)
        row(Wire.RecordTypeField).str match
          case "GraphNode" =>
            val node = decoded[GraphNode](row)
            require(node.properties.get("graphRunId").contains(load.runId), "graph run mismatch")
            nodes += node
          case "GraphEdge"    => edges += decoded[GraphEdge](row)
          case "CoauthorEdge" => coauthors += decoded[CoauthorEdge](row)
          case "WorkRecord"   => works += decoded[WorkRecord](row)
          case _              => throw IllegalArgumentException("unknown typed graph record")
      }
      require(count == part.recordCount, "typed graph part record count mismatch")
    }
    val graph = GraphBatch(nodes.result(), edges.result(), coauthors.result(), works.result())
    require(
      graph.nodes.size.toLong + graph.edges.size == load.recordCount,
      "typed graph record count differs from the Neptune manifest"
    )
    graph

  private def relative(s3Uri: String): String =
    val prefix = s"$rootUri/"
    require(s3Uri.startsWith(prefix), "artifact is outside the Spark export")
    s3Uri.stripPrefix(prefix)

  private def inventory(): Map[String, ObjectIdentity] =
    val entries = mutable.Map.empty[String, ObjectIdentity]
    val seenTokens = mutable.Set.empty[String]
    val prefix = s"$keyRoot/$CsvFolder"
    var token: Option[String] = None
    var more = true
    while more do
      val request = ListObjectsV2Request.builder().bucket(bucket).prefix(prefix).maxKeys(1000)
      token.foreach(request.continuationToken)
      val page = client.listObjectsV2(request.build())
      val truncated = page.isTruncated()
      val contents = page.contents().asScala
      require(truncated != null && (contents.nonEmpty || !truncated), "invalid S3 listing page")
      contents.foreach { entry =>
        require(entry.key().startsWith(prefix), "S3 listed an object outside the load prefix")
        val path = entry.key().stripPrefix(s"$keyRoot/")
        require(!entries.contains(path) && entries.size < MaxCsvFiles, "invalid CSV inventory size")
        val size = entry.size()
        val tag = entry.eTag()
        require(
          size != null && size >= 0 && tag != null && tag.nonEmpty,
          "missing S3 file identity"
        )
        entries += path -> ObjectIdentity(size, tag)
      }
      more = truncated
      token = Option(page.nextContinuationToken()).filter(_.nonEmpty)
      require(!more || token.exists(seenTokens.add), "invalid S3 continuation token")
    entries.toMap

  private final class ReadBudget:
    private var remainingBytes: Long = MaxReadBytes

    def checked(
        path: String,
        digest: String,
        identity: Option[ObjectIdentity] = None,
        part: Boolean = false
    ): Array[Byte] =
      val bytes = read(path, identity, part)
      require(StoredObject.contentHash(bytes) == digest, "published artifact hash mismatch")
      bytes

    def read(
        path: String,
        identity: Option[ObjectIdentity] = None,
        part: Boolean = false
    ): Array[Byte] =
      val request = GetObjectRequest.builder().bucket(bucket).key(s"$keyRoot/$path")
      identity.foreach(value => request.ifMatch(value.etag))
      val stream = client.getObject(request.build())
      var consumed = false
      try
        val response = stream.response()
        val length = response.contentLength()
        require(
          length != null && length >= 0 && length <= remainingBytes &&
            length <= (if identity.nonEmpty || part then MaxObjectBytes else MaxMetadataBytes) &&
            identity.forall(value => length == value.size && response.eTag() == value.etag),
          "artifact size or S3 identity exceeds the approved read"
        )
        val bytes = stream.readNBytes(length.intValue() + 1)
        require(bytes.length == length.intValue(), "artifact length does not match S3 response")
        remainingBytes -= bytes.length
        consumed = true
        bytes
      finally if consumed then stream.close() else stream.abort()

private object S3NeptuneArtifactVerifier:
  private val CsvFolder = "replay/neptune/"
  private val CsvIndex = "replay/neptune-files.ndjson"
  private val TypedFolder = "replay/graph/"
  private val MaxCsvFiles = 2048
  // The integrated publication index (p15-spark-100k-2) has 220,290 rows in 34,365,456 bytes.
  // The index is read whole (one bounded array, one decoded string, one digest map of about
  // 300 heap bytes a row), so a 64 MiB read and 400,000 rows retain well under 200 MB.
  private[neptune] val MaxIndexRows = 400000

  // Bounds derived from the signed Phase 15 integrated manifest
  // (experiments/phase15-course/integrated.json, dataset_requirements.maximum_dblp_works), the
  // largest publication this loader verifies. The sealed Spark v4 sample has 465 typed rows for
  // 24 works (19.4 a work) and 305,262 typed plus 113,236 CSV bytes (900 a typed row). The
  // allowances are 32 rows a work (1.65 times the sample) and 1,536 read bytes a typed row (1.7
  // times the sample). A larger or denser publication is refused before any typed part is read.
  private[neptune] val MaxDblpWorks = 102000L
  private[neptune] val MaxTypedRowsPerWork = 32L
  private[neptune] val MaxTypedRows = MaxDblpWorks * MaxTypedRowsPerWork
  private[neptune] val MaxReadBytes = MaxTypedRows * 1536L
  // One typed part or CSV is decoded whole; Spark's 16 integrated partitions put about 135 MB in
  // each typed part at the allowance, and a JVM array holds at most 2 GiB.
  private[neptune] val MaxObjectBytes = 512L * 1024 * 1024
  private[neptune] val MaxMetadataBytes = 64L * 1024 * 1024
  // Measured on the integrated shape (IntegratedGraphShape, 36,001 and 144,001 typed rows): the
  // decoded graph and CSV verification maps retain about 1,110 heap bytes a typed row. The
  // allowance adds the transient decode of one typed part; the baseline covers the JVM and SDKs.
  private[neptune] val HeapBytesPerTypedRow = 1280L
  // 512 MiB: the JVM, the SDKs and the transient 64 MiB index (bytes, string, rows, map).
  private[neptune] val HeapBaselineBytes = 512L * 1024 * 1024

  private case class ObjectIdentity(size: Long, etag: String)

  private def validPath(path: String): Boolean =
    path.nonEmpty && path.length <= 1024 && path.split("/", -1).forall { part =>
      part.matches("[A-Za-z0-9._=:-]+") && part != "." && part != ".."
    }

  private def validHash(hash: String): Boolean =
    hash != null && IdHash.TextHashPattern.matches(hash)

  private def isCsv(path: String): Boolean =
    path.matches(s"$CsvFolder(?:vertices|edges)-part-[0-9]{5,}[.]csv")

  private def isTypedPart(path: String): Boolean = path.matches(s"$TypedFolder" + "part-[0-9]{5,}")

  private def utf8(bytes: Array[Byte]): String =
    UTF_8
      .newDecoder()
      .onMalformedInput(REPORT)
      .onUnmappableCharacter(REPORT)
      .decode(ByteBuffer.wrap(bytes))
      .toString

  private def indexedLines(bytes: Array[Byte]): Iterator[collection.Map[String, ujson.Value]] =
    utf8(bytes).linesIterator.map(line => ujson.read(line).obj)

  private[neptune] def uniqueDigests(entries: Iterator[(String, String)]): Map[String, String] =
    val checked = mutable.Map.empty[String, String]
    entries.foreach { (path, hash) =>
      require(
        checked.size < MaxIndexRows && validPath(path) && validHash(hash) && !checked.contains(
          path
        ),
        "invalid, oversized, or duplicate artifact index entry"
      )
      checked += path -> hash
    }
    checked.toMap

  private def decoded[T: RecordCodec: Validator](row: ujson.Value): T =
    Wire
      .fromJsonValidated[T](row)
      .fold(
        _ => throw IllegalArgumentException("invalid typed export record"),
        identity
      )
