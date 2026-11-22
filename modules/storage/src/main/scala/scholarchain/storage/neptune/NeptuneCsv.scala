package scholarchain.storage.neptune

import java.nio.charset.StandardCharsets

import scholarchain.core.ids.ExportHashFields
import scholarchain.core.model.Provenance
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

  private def table(headers: Vector[String], rows: Vector[Vector[String]]): Vector[Byte] =
    val content =
      (headers.mkString(",") +: rows.map(_.map(csv).mkString(","))).mkString("\n") + "\n"
    content.getBytes(StandardCharsets.UTF_8).toVector

  /** Emit stable IDs and typed properties in separate vertex and edge files. */
  def encode(batch: GraphBatch): NeptuneCsvFiles =
    require(batch != null, "graph batch is required")
    batch.nodes.foreach(node => properties(node.properties))
    batch.edges.foreach(edge => properties(edge.properties))
    val nodeKeys = batch.nodes.flatMap(_.properties.keys).distinct.sorted
    val edgeKeys = batch.edges.flatMap(_.properties.keys).distinct.sorted
    val provenanceColumns = provenanceKeys.toVector.sorted
    def header(key: String, vertex: Boolean): String =
      val dataType = numeric.getOrElse(key, "String")
      s"$key:$dataType${if vertex then "(single)" else ""}"
    val vertexHeaders = Vector("~id", "~label", "displayName:String(single)") ++
      (provenanceColumns ++ nodeKeys).map(header(_, true))
    val edgeHeaders = Vector("~id", "~from", "~to", "~label") ++
      (provenanceColumns ++ edgeKeys).map(header(_, false))
    val vertices = batch.nodes.sortBy(_.nodeId).map { node =>
      val fields = provenance(node.provenance) ++ node.properties
      Vector(node.nodeId, node.nodeClass.wire, node.label) ++
        (provenanceColumns ++ nodeKeys).map(k => fields.getOrElse(k, ""))
    }
    val edges = batch.edges.sortBy(_.edgeId).map { edge =>
      val fields = provenance(edge.provenance) ++ edge.properties
      Vector(edge.edgeId, edge.fromId, edge.toId, edge.edgeType.wire) ++
        (provenanceColumns ++ edgeKeys).map(k => fields.getOrElse(k, ""))
    }
    NeptuneCsvFiles(table(vertexHeaders, vertices), table(edgeHeaders, edges))
