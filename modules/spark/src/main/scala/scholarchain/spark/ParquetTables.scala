package scholarchain.spark

import org.apache.hadoop.fs.Path
import org.apache.spark.rdd.RDD
import org.apache.spark.sql.{Row, SparkSession}
import org.apache.spark.sql.types.*

import scholarchain.core.model.*
import scholarchain.core.wire.RecordCodec

private[spark] object ParquetTables extends Serializable:
  private val strings = ArrayType(StringType, containsNull = false)
  private val properties = MapType(StringType, StringType, valueContainsNull = false)
  private def field(name: String, dataType: DataType = StringType) =
    StructField(name, dataType, nullable = false)
  private def optional(name: String, dataType: DataType = StringType) =
    StructField(name, dataType, nullable = true)

  private val provenanceSchema = StructType(
    Vector(
      field("sourceType"),
      field("sourceRecordIds", strings),
      optional("snapshotId"),
      field("runId"),
      optional("policyVersion"),
      optional("promptVersion")
    )
  )
  private val provenance = field("provenance", provenanceSchema)
  private val window =
    Vector(field("windowStartYear", IntegerType), field("windowEndYear", IntegerType))
  private val envelope = Vector(field("recordType"), field("schemaVersion", IntegerType))

  private val node = Vector(
    field("nodeId"),
    field("nodeClass"),
    field("label"),
    field("properties", properties),
    provenance
  )
  private val graphEdge = Vector(
    field("edgeId"),
    field("fromId"),
    field("edgeType"),
    field("toId"),
    field("properties", properties),
    provenance
  )
  private val authorMention = StructType(
    Vector(
      field("mentionId"),
      field("workId"),
      field("position", IntegerType),
      field("rawName"),
      field("normalizedName"),
      optional("orcid"),
      optional("dblpPersonKey"),
      optional("openAlexAuthorId"),
      field("institutionIds", strings),
      provenance
    )
  )
  private val work = Vector(
    field("workId"),
    field("source"),
    field("sourceRecordId"),
    field("title"),
    field("normalizedTitle"),
    optional("year", IntegerType),
    optional("venueId"),
    optional("doi"),
    optional("arxivId"),
    field("authors", ArrayType(authorMention, containsNull = false)),
    optional("abstractTextRef"),
    provenance
  )
  private val authorship = Vector(
    field("researcherId"),
    field("workId"),
    field("mentionId"),
    field("position", IntegerType),
    optional("year", IntegerType),
    field("matchConfidence", DoubleType),
    provenance
  )
  private val coauthor = Vector(
    field("edgeId"),
    field("researcherA"),
    field("researcherB"),
    field("jointPublicationCount", LongType),
    field("firstCollaborationYear", IntegerType),
    field("lastCollaborationYear", IntegerType),
    field("representativeWorkIds", strings)
  ) ++ window :+ provenance
  private val metrics = Vector(
    field("researcherId"),
    field("publicationCount", LongType),
    field("distinctCoauthorCount", LongType),
    field("totalCoauthorOccurrences", LongType),
    field("averageCoauthorsPerPaper", DoubleType),
    field("maximumCoauthorsOnOnePaper", LongType),
    field("maximumTeamWorkIds", strings),
    field("weightedDegree", LongType)
  ) ++ window :+ provenance
  private val membership =
    Vector(field("communityId"), field("researcherId")) ++ window :+ provenance
  private val size =
    Vector(field("communityId"), field("memberCount", LongType)) ++ window :+ provenance
  private val crossEdge = Vector(
    field("communityA"),
    field("communityB"),
    field("coauthorEdgeIds", strings)
  ) ++ window :+ provenance
  private val path = Vector(
    field("evidenceId"),
    field("researcherIds", strings),
    field("coauthorEdgeIds", strings),
    field("sourceUri")
  ) ++ window :+ provenance
  private val semantic = Vector(
    field("documentId"),
    field("documentType"),
    field("entityId"),
    field("sourceVersion"),
    optional("ordinal", IntegerType)
  ) ++ window ++ Vector(
    field("textHash"),
    field("textS3Uri"),
    field("sourcePointers", strings),
    provenance
  )
  private val manifest = Vector(
    field("runId"),
    field("destination"),
    field("artifactUri"),
    field("contentHash"),
    field("recordCount", LongType),
    field("sourcePointers", strings),
    provenance
  )

  def writeData(
      spark: SparkSession,
      root: Path,
      canonical: CanonicalGraph,
      temporal: TemporalGraph,
      graph: GraphRecords,
      evidence: InitialEvidence
  ): Vector[String] =
    def table[T <: Product: RecordCodec](
        name: String,
        columns: Vector[StructField],
        rows: RDD[T]
    ): String =
      val record = summon[RecordCodec[T]]
      write(spark, root, name, columns, rows, record.recordType, record.schemaVersion)
    Vector(
      table("nodes", node, graph.nodes.values),
      table("edges", graphEdge, graph.edges.values),
      table("works", work, canonical.works.values),
      table("authorship", authorship, canonical.authorship.values),
      table("coauthor-edges", coauthor, temporal.pairs.values.map(_.edge)),
      write(
        spark,
        root,
        "collaboration-metrics",
        metrics,
        temporal.metrics.values,
        "CollaborationStats",
        1
      ),
      table("community-memberships", membership, evidence.memberships),
      table("community-sizes", size, evidence.sizes),
      table("cross-community-edges", crossEdge, evidence.crossEdges.values),
      table("path-evidence", path, evidence.paths),
      table("semantic-documents", semantic, evidence.documents.map(_.document))
    )

  def writeManifests(spark: SparkSession, root: Path, records: Vector[LoadManifest]): Unit =
    val codec = summon[RecordCodec[LoadManifest]]
    write(
      spark,
      root,
      "load-manifests",
      manifest,
      spark.sparkContext.parallelize(records, 1),
      codec.recordType,
      codec.schemaVersion
    )

  private def write[T <: Product](
      spark: SparkSession,
      root: Path,
      name: String,
      fields: Vector[StructField],
      records: RDD[T],
      recordType: String,
      schemaVersion: Int
  ): String =
    val relativePath = s"parquet/$name"
    val schema = StructType(envelope ++ fields)
    val body = StructType(fields)
    val rows = records.map(record =>
      Row.fromSeq(
        Vector(recordType, schemaVersion) ++
          values(body, record)
      )
    )
    spark.createDataFrame(rows, schema).write.parquet(new Path(root, relativePath).toString)
    relativePath

  private def values(schema: StructType, product: Product): Vector[Any] =
    require(
      schema.fieldNames.iterator.sameElements(product.productElementNames),
      s"${product.productPrefix} fields differ from its Parquet schema"
    )
    schema.fields.iterator
      .zip(product.productIterator)
      .map((field, value) => encode(field.dataType, value))
      .toVector

  private def encode(dataType: DataType, value: Any): Any = (dataType, value) match
    case (_, None)                              => null
    case (data, Some(inner))                    => encode(data, inner)
    case (_, wire: WireEnum)                    => wire.wire
    case (struct: StructType, product: Product) => Row.fromSeq(values(struct, product))
    case (array: ArrayType, elements: Seq[?])   => elements.map(encode(array.elementType, _))
    case _                                      => value
