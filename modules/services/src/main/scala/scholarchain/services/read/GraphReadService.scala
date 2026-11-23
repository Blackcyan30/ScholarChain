package scholarchain.services.read

import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets.UTF_8
import java.security.SecureRandom
import java.time.{Clock, Instant}
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.{GCMParameterSpec, SecretKeySpec}
import scala.util.control.NonFatal
import scholarchain.core.ids.{ExportHashFields, StableIds}
import scholarchain.core.model.{EdgeClass, GraphEdge, GraphNode}
import scholarchain.core.validation.Validation
import scholarchain.services.http.{ApiError, DependencyCircuit, GraphRoutes, RequestContext}

private[services] final class GraphReadService(
    reader: GraphReader,
    executor: ReadExecutor,
    key: Array[Byte],
    timeoutMs: Long,
    clock: Clock = Clock.systemUTC(),
    circuitFailureThreshold: Int = 3,
    circuitResetMs: Long = 30000
) extends GraphRoutes:
  import GraphReadService.*
  private val cursors = new GraphCursors(key, clock)
  private val circuit = new DependencyCircuit(circuitFailureThreshold, circuitResetMs, clock)

  override def node(id: String, context: RequestContext): Either[ApiError, ujson.Obj] =
    for
      _ <- checkId(id)
      _ <- ReadScope.owner(context.caller)
      row <- execute(context) { graphContext =>
        reader.node(id, graphContext).flatMap(_.toRight(ApiError.NotFound)).flatMap { found =>
          Either.cond(validNode(found) && found.nodeId == id, found, ApiError.DownstreamFailure)
        }
      }
    yield ReadDocuments.graphNode(row)

  override def neighbors(
      id: String,
      parameters: Map[String, Vector[String]],
      context: RequestContext
  ): Either[ApiError, ujson.Obj] =
    for
      _ <- checkId(id)
      owner <- ReadScope.owner(context.caller)
      request <- decode(id, parameters)
      cursor <- request.cursor match
        case Some(value) => cursors.decode(value, request, owner).map(Some(_))
        case None        => Right(None)
      backend = request.copy(cursor = cursor)
      rendered <- execute(context) { graphContext =>
        for
          found <- reader.neighbors(backend, graphContext)
          page <- found.toRight(ApiError.NotFound)
          _ <- Either.cond(validPage(backend, page), (), ApiError.DownstreamFailure)
          rows <- renderPage(page)
        yield (page.nextCursor, rows)
      }
      next <- rendered._1 match
        case Some(value) => cursors.encode(value, request, owner).map(ujson.Str(_))
        case None        => Right(ujson.Null)
      document = ujson.Obj(
        "nodeId" -> id,
        "direction" -> request.direction.wire,
        "depth" -> request.depth,
        "limit" -> request.limit,
        "edgeTypes" -> ujson.Arr.from(request.edgeTypes.map(_.wire)),
        "neighbors" -> ujson.Arr.from(rendered._2),
        "nextCursor" -> next
      )
      _ <- Either.cond(ReadDocuments.bytes(document) <= 768 * 1024, (), ApiError.DownstreamFailure)
    yield document

  private def execute[A](context: RequestContext)(call: GraphReadContext => Either[ApiError, A]) =
    circuit.acquire().flatMap { permit =>
      val deadline = clock.instant().plusMillis(timeoutMs)
      val result = executor.call(timeoutMs)(call(GraphReadContext(context, deadline)))
      val failed = result match
        case Left(ApiError.Timeout | ApiError.DownstreamFailure | ApiError.Unavailable) => true
        case _                                                                          => false
      circuit.complete(permit, failed)
      result
    }

private object GraphReadService:
  private val maxPageBytes = 768 * 1024
  private val edgeTypes = Vector(
    EdgeClass.CoauthoredWith,
    EdgeClass.Authored,
    EdgeClass.HasTopic,
    EdgeClass.AffiliatedWith,
    EdgeClass.PublishedIn
  )
  private val typesByWire = edgeTypes.map(kind => kind.wire -> kind).toMap
  private val fields = Set("direction", "depth", "limit", "edgeTypes", "cursor")

  def renderPage(page: GraphPage): Either[ApiError, Vector[ujson.Obj]] =
    val rows = Vector.newBuilder[ujson.Obj]
    var remaining = maxPageBytes
    val neighbors = page.neighbors.iterator
    while neighbors.hasNext && remaining >= 0 do
      val row = neighbors.next()
      val document = ujson.Obj(
        "node" -> ReadDocuments.graphNode(row.node),
        "path" -> ujson.Arr.from(row.path.map(ReadDocuments.graphEdge))
      )
      remaining -= ReadDocuments.bytes(document) + 1
      rows += document
    Either.cond(remaining >= 0, rows.result(), ApiError.DownstreamFailure)

  def checkId(id: String): Either[ApiError, Unit] =
    Either.cond(id != null && id.length <= 256 && StableIds.isNodeId(id), (), ApiError.NotFound)

  def decode(
      id: String,
      parameters: Map[String, Vector[String]]
  ): Either[ApiError, GraphNeighborhood] =
    def parameter(name: String, default: String): String =
      parameters.get(name).fold(default)(_.head)
    def number(name: String, default: String, max: Int): Either[ApiError, Int] =
      val selected = parameter(name, default)
      selected.toIntOption
        .filter(n => selected == n.toString && n >= 1 && n <= max)
        .toRight(ApiError.InvalidRequest)

    if parameters.exists((name, values) => !fields(name) || values.size != 1) then
      Left(ApiError.InvalidRequest)
    else
      val requested =
        parameter("edgeTypes", edgeTypes.map(_.wire).mkString(",")).split(",", -1).toVector
      for
        direction <- GraphDirection.values
          .find(_.wire == parameter("direction", "both"))
          .toRight(ApiError.InvalidRequest)
        depth <- number("depth", "1", 3)
        limit <- number("limit", "50", 200)
        _ <- Either.cond(
          requested.distinct == requested && requested.forall(typesByWire.contains),
          (),
          ApiError.InvalidRequest
        )
      yield GraphNeighborhood(
        id,
        direction,
        depth,
        limit,
        edgeTypes.filter(t => requested.contains(t.wire)),
        parameters.get("cursor").map(_.head)
      )

  def validNode(node: GraphNode): Boolean =
    node != null && ReadDocuments.text(node.label, 512) && node.properties.size <= 64 &&
      ReadDocuments.validProvenance(node.provenance) && Validation.validate(node).isRight

  private def validEdge(edge: GraphEdge): Boolean =
    edge != null && edge.properties.size <= 32 &&
      edge.properties.forall((k, v) => ReadDocuments.text(k, 64) && ReadDocuments.text(v, 512)) &&
      ReadDocuments.validProvenance(edge.provenance) && Validation.validate(edge).isRight

  def validPage(request: GraphNeighborhood, page: GraphPage): Boolean =
    page != null && page.neighbors.size <= request.limit &&
      page.nextCursor.forall(value =>
        GraphCursors.validBackend(value) && !request.cursor.contains(value)
      ) &&
      page.neighbors.forall { result =>
        validNode(result.node) && result.path.nonEmpty && result.path.size <= request.depth &&
        result.path.forall(edge => validEdge(edge) && request.edgeTypes.contains(edge.edgeType)) &&
        result.path.map(_.edgeId).distinct.size == result.path.size &&
        result.path
          .foldLeft(Option(request.nodeId))((node, edge) =>
            node.flatMap(step(_, edge, request.direction))
          )
          .contains(result.node.nodeId)
      } && page.neighbors.map(_.node.nodeId).distinct.size == page.neighbors.size

  private def step(id: String, edge: GraphEdge, direction: GraphDirection): Option[String] =
    if id == edge.fromId && (edge.edgeType.undirected || direction != GraphDirection.In) then
      Some(edge.toId)
    else if id == edge.toId && (edge.edgeType.undirected || direction != GraphDirection.Out) then
      Some(edge.fromId)
    else None

private object GraphCursors:
  def validBackend(value: String): Boolean =
    ReadDocuments.text(value, 768) && value.getBytes(UTF_8).length <= 768 && ExportHashFields.valid(
      value
    )

private final class GraphCursors(key: Array[Byte], clock: Clock):
  require(key != null && key.length == 32, "expected 32-byte graph cursor key")
  private val secret = new SecretKeySpec(key.clone(), "AES")
  private val random = new SecureRandom()
  private val encoder = Base64.getUrlEncoder.withoutPadding()
  private val decoder = Base64.getUrlDecoder
  private val nonceBytes = 12
  private val version = 1.toByte
  private val lifetimeSeconds = 900L

  def encode(value: String, query: GraphNeighborhood, owner: String): Either[ApiError, String] =
    try
      val nonce = new Array[Byte](nonceBytes)
      random.nextBytes(nonce)
      val cipher = cipherFor(Cipher.ENCRYPT_MODE, nonce, query, owner)
      val position = value.getBytes(UTF_8)
      val plain = ByteBuffer
        .allocate(java.lang.Long.BYTES + position.length)
        .putLong(clock.instant().getEpochSecond + lifetimeSeconds)
        .put(position)
        .array()
      val token = encoder.encodeToString(Array(version) ++ nonce ++ cipher.doFinal(plain))
      Right(token)
    catch case NonFatal(_) => Left(ApiError.Internal)

  def decode(value: String, query: GraphNeighborhood, owner: String): Either[ApiError, String] =
    if value.length > 1100 || !value.matches("[A-Za-z0-9_-]+") then Left(ApiError.InvalidRequest)
    else
      try
        val token = decoder.decode(value)
        require(
          token.length > nonceBytes && token.head == version && encoder.encodeToString(
            token
          ) == value
        )
        val cipher = cipherFor(Cipher.DECRYPT_MODE, token.slice(1, 1 + nonceBytes), query, owner)
        val plain = ByteBuffer.wrap(cipher.doFinal(token.drop(1 + nonceBytes)))
        val expires = Instant.ofEpochSecond(plain.getLong())
        val bytes = new Array[Byte](plain.remaining())
        plain.get(bytes)
        val cursor = UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString
        Either.cond(
          clock.instant().isBefore(expires) && GraphCursors.validBackend(cursor),
          cursor,
          ApiError.InvalidRequest
        )
      catch case NonFatal(_) => Left(ApiError.InvalidRequest)

  private def cipherFor(
      mode: Int,
      nonce: Array[Byte],
      query: GraphNeighborhood,
      owner: String
  ): Cipher =
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(mode, secret, new GCMParameterSpec(128, nonce))
    val binding = ujson.Arr(
      version.toInt,
      owner,
      query.nodeId,
      query.direction.wire,
      query.depth,
      query.limit,
      ujson.Arr.from(query.edgeTypes.map(_.wire))
    )
    cipher.updateAAD(ujson.write(binding).getBytes(UTF_8))
    cipher
