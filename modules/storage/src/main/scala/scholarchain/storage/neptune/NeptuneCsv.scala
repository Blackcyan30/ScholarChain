package scholarchain.storage.neptune

import java.nio.charset.StandardCharsets
import scala.collection.mutable

import scholarchain.core.ids.ExportHashFields
import scholarchain.core.model.{GraphEdge, GraphNode, Provenance}
import scholarchain.core.wire.StrictJson.write

/** UTF-8 Gremlin CSV files for the Neptune loader's `csv` format. */
final case class NeptuneCsvFiles(vertices: Vector[Byte], edges: Vector[Byte])

object NeptuneCsv:
  private val provenanceKeys = Set(
    "sourceType",
    "sourceRecordIds",
    "snapshotId",
    "runId",
    "policyVersion",
    "promptVersion"
  )
  private val numeric = Map(
    "jointPublicationCount" -> "Long",
    "firstCollaborationYear" -> "Int",
    "lastCollaborationYear" -> "Int",
    "windowStartYear" -> "Int",
    "windowEndYear" -> "Int"
  )

  // Cloud Spark v4 emits fixed headers for every shard, even when a property is absent.
  private val sparkProvenance =
    Vector("policyVersion", "promptVersion", "runId", "snapshotId", "sourceRecordIds", "sourceType")
  private val sparkVertexColumns = sparkProvenance ++ Vector("identityStatus", "year", "graphRunId")
  private val sparkEdgeColumns = sparkProvenance ++ Vector(
    "coauthorEdgeId",
    "firstCollaborationYear",
    "influenceWeight",
    "jointPublicationCount",
    "lastCollaborationYear",
    "matchConfidence",
    "mentionId",
    "position",
    "windowEndYear",
    "windowStartYear"
  )

  private def provenance(p: Provenance): Map[String, String] =
    Map(
      "sourceType" -> p.sourceType.wire,
      "sourceRecordIds" -> write(p.sourceRecordIds),
      "runId" -> p.runId
    ) ++ p.snapshotId.map("snapshotId" -> _) ++ p.policyVersion.map("policyVersion" -> _) ++
      p.promptVersion.map("promptVersion" -> _)

  private def properties(values: Map[String, String]): Unit =
    values.foreach { (key, value) =>
      require(key.matches("[A-Za-z_][A-Za-z0-9_]*"), "invalid CSV property name")
      require(!provenanceKeys(key) && key != "displayName", "reserved CSV property name")
      require(value != null && value.nonEmpty && ExportHashFields.valid(value), "invalid value")
      numeric.get(key).foreach {
        case "Int"  => require(value.toIntOption.nonEmpty, s"$key must be an Int")
        case "Long" => require(value.toLongOption.nonEmpty, s"$key must be a Long")
        case _      => throw IllegalStateException("unsupported property type")
      }
    }

  private def csv(value: String): String =
    require(value != null && ExportHashFields.valid(value), "invalid CSV text")
    "\"" + value.replace("\"", "\"\"") + "\""

  private def headers(columns: Vector[String], vertex: Boolean): String =
    val leading =
      if vertex then Vector("~id", "~label", "displayName:String(single)")
      else Vector("~id", "~from", "~to", "~label")
    (leading ++ columns.map { key =>
      val dataType = numeric.getOrElse(key, "String")
      s"$key:$dataType${if vertex then "(single)" else ""}"
    }).mkString(",")

  private def row(
      leading: Vector[String],
      fields: Map[String, String],
      columns: Vector[String]
  ): String =
    require(
      fields.keysIterator.forall(columns.contains),
      "Neptune CSV header omits a populated typed graph property"
    )
    (leading ++ columns.map(fields.getOrElse(_, ""))).map(csv).mkString(",")

  private def vertexRow(node: GraphNode, columns: Vector[String]): String =
    row(
      Vector(node.nodeId, node.nodeClass.wire, node.label),
      provenance(node.provenance) ++ node.properties,
      columns
    )

  private def edgeRow(edge: GraphEdge, columns: Vector[String]): String =
    row(
      Vector(edge.edgeId, edge.fromId, edge.toId, edge.edgeType.wire),
      provenance(edge.provenance) ++ edge.properties,
      columns
    )

  private def propertyColumns(keys: Iterator[String]): Vector[String] =
    provenanceKeys.toVector.sorted ++ keys.toSet.toVector.sorted

  private def table(header: String, rows: Vector[String]): Vector[Byte] =
    val content = (header +: rows).mkString("\n") + "\n"
    content.getBytes(StandardCharsets.UTF_8).toVector

  /** Emit stable IDs and typed properties in separate vertex and edge files. */
  def encode(batch: GraphBatch): NeptuneCsvFiles =
    require(batch != null, "graph batch is required")
    batch.nodes.foreach(node => properties(node.properties))
    batch.edges.foreach(edge => properties(edge.properties))
    val nodeKeys = propertyColumns(batch.nodes.iterator.flatMap(_.properties.keysIterator))
    val edgeKeys = propertyColumns(batch.edges.iterator.flatMap(_.properties.keysIterator))
    val vertices = batch.nodes.sortBy(_.nodeId).map(vertexRow(_, nodeKeys))
    val edges = batch.edges.sortBy(_.edgeId).map(edgeRow(_, edgeKeys))
    NeptuneCsvFiles(
      table(headers(nodeKeys, true), vertices),
      table(headers(edgeKeys, false), edges)
    )

  /** Compare each shard against canonical rows from the independently decoded graph. */
  private[neptune] final class Verification(batch: GraphBatch):
    batch.nodes.foreach(node => properties(node.properties))
    batch.edges.foreach(edge => properties(edge.properties))
    private val vertexColumns = propertyColumns(
      batch.nodes.iterator.flatMap(_.properties.keysIterator)
    )
    private val edgeColumns = propertyColumns(
      batch.edges.iterator.flatMap(_.properties.keysIterator)
    )
    private val vertices = mutable.Map.from(batch.nodes.iterator.map(n => csv(n.nodeId) -> n))
    private val edges = mutable.Map.from(batch.edges.iterator.map(e => csv(e.edgeId) -> e))

    def verifyShard(contents: String, vertex: Boolean): Unit =
      if vertex then verify(contents, vertices, vertexColumns, sparkVertexColumns, true)(vertexRow)
      else verify(contents, edges, edgeColumns, sparkEdgeColumns, false)(edgeRow)

    def requireComplete(): Unit =
      require(vertices.isEmpty && edges.isEmpty, "Neptune CSVs omit typed graph rows")

    private def verify[A](
        contents: String,
        remaining: mutable.Map[String, A],
        storageColumns: Vector[String],
        sparkColumns: Vector[String],
        vertex: Boolean
    )(render: (A, Vector[String]) => String): Unit =
      val endOfHeader = contents.indexOf('\n')
      require(endOfHeader > 0, "Neptune CSV header is missing")
      val header = contents.substring(0, endOfHeader)
      val columns = Vector(storageColumns, sparkColumns)
        .find(keys => headers(keys, vertex) == header)
        .getOrElse(
          throw IllegalArgumentException("Neptune CSV header differs from the typed schema")
        )
      var start = endOfHeader + 1
      while start < contents.length do
        val id = encodedId(contents, start)
        val expected = remaining.getOrElse(
          id,
          throw IllegalArgumentException("Neptune CSV identifier is unknown or repeated")
        )
        val row = render(expected, columns)
        val end = start + row.length
        require(
          end < contents.length && contents.charAt(end) == '\n' && contents.startsWith(row, start),
          "Neptune CSV row differs from its typed graph row"
        )
        remaining.remove(id)
        start = end + 1

    // Both encoders quote the leading ID. Scan only that field, honoring doubled quotes.
    // Comparing the complete canonical row then handles quoted commas and line breaks in values.
    private def encodedId(contents: String, start: Int): String =
      require(contents.charAt(start) == '"', "Neptune CSV identifier is not quoted")
      var close = contents.indexOf('"', start + 1)
      while close >= 0 && close + 1 < contents.length && contents.charAt(close + 1) == '"' do
        close = contents.indexOf('"', close + 2)
      require(
        close > start + 1 && close + 1 < contents.length && contents.charAt(close + 1) == ',',
        "invalid Neptune CSV identifier"
      )
      contents.substring(start, close + 1)
