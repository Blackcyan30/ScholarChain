package scholarchain.storage.vectors

import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

import software.amazon.awssdk.core.document.Document
import software.amazon.awssdk.services.s3vectors.S3VectorsClient
import software.amazon.awssdk.services.s3vectors.model.*

/** Receives an already configured client; constructing this adapter makes no AWS calls. */
final class AwsVectorPort(client: S3VectorsClient) extends VectorPort:
  require(client != null)

  private def data(values: Vector[Float]): VectorData =
    VectorData.builder().float32(values.map(java.lang.Float.valueOf).asJava).build()

  private def document(values: Map[String, ujson.Value]): Document =
    Document.fromMap(values.map { (key, value) =>
      val converted = value match
        case ujson.Str(s) => Document.fromString(s)
        case ujson.Num(n) => Document.fromNumber(n)
        case _            => throw IllegalArgumentException("unsupported metadata value")
      key -> converted
    }.asJava)

  override def createBucket(name: String): Unit =
    client.createVectorBucket(CreateVectorBucketRequest.builder().vectorBucketName(name).build())
    ()

  override def createIndex(
      bucket: String,
      index: VectorIndex,
      dimension: Int,
      distance: String
  ): Unit =
    val request = CreateIndexRequest
      .builder()
      .vectorBucketName(bucket)
      .indexName(index.name)
      .dataType("float32")
      .dimension(dimension)
      .distanceMetric(distance)
      .build()
    client.createIndex(request)
    ()

  override def put(bucket: String, index: VectorIndex, vectors: Vector[StoredVector]): Unit =
    val items = vectors.map { vector =>
      PutInputVector
        .builder()
        .key(vector.key)
        .data(data(vector.values))
        .metadata(document(vector.metadata))
        .build()
    }
    val request = PutVectorsRequest
      .builder()
      .vectorBucketName(bucket)
      .indexName(index.name)
      .vectors(items.asJava)
      .build()
    try
      client.putVectors(request)
      ()
    catch
      case e: NotFoundException           => throw RejectedVectorWrite(e.toString, e)
      case e: TooManyRequestsException    => throw TransientVectorFailure(e.toString, e)
      case e: ServiceUnavailableException => throw TransientVectorFailure(e.toString, e)
      case e: InternalServerException     => throw TransientVectorFailure(e.toString, e)
      case e: RequestTimeoutException     => throw TransientVectorFailure(e.toString, e)

  override def query(
      bucket: String,
      index: VectorIndex,
      vector: Vector[Float],
      topK: Int,
      filters: Map[String, ujson.Value]
  ): VectorQueryResult =
    val request = QueryVectorsRequest
      .builder()
      .vectorBucketName(bucket)
      .indexName(index.name)
      .queryVector(data(vector))
      .topK(topK)
      .returnMetadata(true)
      .returnDistance(true)
    if filters.nonEmpty then request.filter(document(filters))
    val matches = Vector.newBuilder[VectorMatch]
    val rejected = Vector.newBuilder[VectorRejection]
    client.queryVectors(request.build()).vectors().asScala.foreach { value =>
      try
        require(value.key() != null && value.key().nonEmpty, "missing key")
        val metadata = Option(value.metadata())
          .getOrElse(throw IllegalArgumentException("missing metadata"))
          .asMap()
          .asScala
          .toMap
          .map { (k, v) =>
            val decoded = if v.isString then ujson.Str(v.asString())
            else if v.isNumber && (k == "windowStartYear" || k == "windowEndYear") then
              ujson.Num(v.asNumber().bigDecimalValue().intValueExact().toDouble)
            else if v.isNumber then ujson.Num(v.asNumber().doubleValue())
            else throw IllegalArgumentException("invalid metadata type")
            k -> decoded
          }
        val hit = VectorMatch(value.key(), Option(value.distance()).map(_.floatValue()), metadata)
        VectorMetadata.validate(index, hit)
        matches += hit
      catch
        case NonFatal(e) =>
          rejected += VectorRejection(
            Option(value).flatMap(v => Option(v.key())),
            Option(e.getMessage).getOrElse("invalid query hit"),
            0
          )
    }
    VectorQueryResult(matches.result(), rejected.result())
