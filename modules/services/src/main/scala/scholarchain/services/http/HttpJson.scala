package scholarchain.services.http

import java.io.{ByteArrayOutputStream, OutputStream}
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets.{ISO_8859_1, UTF_8}
import scala.util.control.NonFatal
import upickle.core.{ArrVisitor, ObjVisitor, Visitor}

private[http] object HttpJson:
  private val jsonMediaType =
    """(?i)application/json(?:\s*;\s*charset\s*=\s*(?:UTF-8|"UTF-8"))?""".r
  private val token = """[a-zA-Z0-9._~\-]{1,128}""".r
  private val decimal = """[0-9]{1,19}""".r

  def submission(request: HttpRequest, limits: HttpLimits): Either[ApiError, QuerySubmission] =
    for
      _ <- checkMediaType(request)
      length <- contentLength(request)
      _ <- Either.cond(!length.exists(_ > limits.maxRequestBytes), (), ApiError.PayloadTooLarge)
      key <- idempotencyKey(request.header("Idempotency-Key"))
      bytes <- request.body(limits.maxRequestBytes)
      _ <- Either.cond(bytes.length <= limits.maxRequestBytes, (), ApiError.PayloadTooLarge)
      _ <- Either.cond(length.forall(_ == bytes.length.toLong), (), ApiError.InvalidRequest)
      document <- read(bytes, limits.maxJsonDepth)
    yield QuerySubmission(document, key)

  def checkEmptyBody(request: HttpRequest): Either[ApiError, Unit] =
    contentLength(request).flatMap { length =>
      Either.cond(
        length.forall(_ == 0) && request.header("Transfer-Encoding").isEmpty,
        (),
        ApiError.InvalidRequest
      )
    }

  private def checkMediaType(request: HttpRequest): Either[ApiError, Unit] =
    val validType = request.header("Content-Type") match
      case Vector(value) => jsonMediaType.matches(value.trim)
      case _             => false
    val validEncoding = request.header("Content-Encoding") match
      case Vector()      => true
      case Vector(value) => value.trim.equalsIgnoreCase("identity")
      case _             => false
    Either.cond(validType && validEncoding, (), ApiError.UnsupportedMediaType)

  private def contentLength(request: HttpRequest): Either[ApiError, Option[Long]] =
    (request.header("Content-Length"), request.header("Transfer-Encoding")) match
      case (Vector(), Vector())                                           => Right(None)
      case (Vector(), Vector(value)) if value.equalsIgnoreCase("chunked") => Right(None)
      case (Vector(value), Vector()) if decimal.matches(value)            =>
        value.toLongOption.map(Some(_)).toRight(ApiError.InvalidRequest)
      case _ => Left(ApiError.InvalidRequest)

  private def idempotencyKey(values: Vector[String]): Either[ApiError, Option[String]] =
    values match
      case Vector()                              => Right(None)
      case Vector(value) if token.matches(value) => Right(Some(value))
      case _                                     => Left(ApiError.InvalidRequest)

  def decodeComponent(raw: String, plusAsSpace: Boolean): Either[ApiError, String] =
    try
      val source = if plusAsSpace then raw else raw.replace("+", "%2B")
      require(UTF_8.newEncoder().canEncode(source))
      val octets = new String(source.getBytes(UTF_8), ISO_8859_1)
      val decoded = URLDecoder.decode(octets, ISO_8859_1).getBytes(ISO_8859_1)
      val value = decodeUtf8(decoded)
      Either.cond(!value.exists(_.isControl), value, ApiError.InvalidRequest)
    catch case NonFatal(_) => Left(ApiError.InvalidRequest)

  private def read(bytes: Array[Byte], maxDepth: Int): Either[ApiError, ujson.Obj] =
    try
      ujson.transform(decodeUtf8(bytes), new StrictObjectVisitor(maxDepth)) match
        case obj: ujson.Obj => Right(obj)
        case _              => Left(ApiError.InvalidRequest)
    catch case NonFatal(_) => Left(ApiError.InvalidRequest)

  private def decodeUtf8(bytes: Array[Byte]): String =
    UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString

  def encode(value: ujson.Obj, limit: Int): Array[Byte] =
    val bytes = new ByteArrayOutputStream(math.min(limit, 4096))
    val output = new OutputStream:
      override def write(value: Int): Unit =
        require(bytes.size() < limit, "JSON response exceeds its byte limit")
        bytes.write(value)

      override def write(buffer: Array[Byte], offset: Int, count: Int): Unit =
        require(count <= limit - bytes.size(), "JSON response exceeds its byte limit")
        bytes.write(buffer, offset, count)

    ujson.writeToOutputStream(value, output)
    bytes.toByteArray

  /** Reject duplicate keys and invalid values before the AST can discard their ambiguity. */
  private final class StrictObjectVisitor(remainingDepth: Int)
      extends ujson.JsVisitor[ujson.Value, ujson.Value]:
    override def visitNull(index: Int): ujson.Value = ujson.Null
    override def visitTrue(index: Int): ujson.Value = ujson.Bool(true)
    override def visitFalse(index: Int): ujson.Value = ujson.Bool(false)

    override def visitString(value: CharSequence, index: Int): ujson.Value =
      require(UTF_8.newEncoder().canEncode(value), "invalid Unicode")
      ujson.Str(value.toString)

    override def visitFloat64StringParts(
        value: CharSequence,
        decimal: Int,
        exponent: Int,
        index: Int
    ): ujson.Value =
      val number = value.toString.toDouble
      require(number.isFinite, "non-finite JSON number")
      ujson.Num(number)

    override def visitJsonableObject(
        length: Int,
        index: Int
    ): ObjVisitor[ujson.Value, ujson.Value] =
      require(remainingDepth > 0, "JSON nesting limit")
      val obj = ujson.Obj()
      new ObjVisitor[ujson.Value, ujson.Value]:
        private var key = ""
        override def subVisitor: Visitor[?, ?] = new StrictObjectVisitor(remainingDepth - 1)
        override def visitKey(index: Int): Visitor[?, ?] = StrictObjectVisitor.this
        override def visitKeyValue(value: Any): Unit =
          key = value.asInstanceOf[ujson.Value].str
          require(!obj.obj.contains(key), "duplicate JSON key")
        override def visitValue(value: ujson.Value, index: Int): Unit = obj(key) = value
        override def visitEnd(index: Int): ujson.Value = obj

    override def visitArray(length: Int, index: Int): ArrVisitor[ujson.Value, ujson.Value] =
      require(remainingDepth > 0, "JSON nesting limit")
      val array = ujson.Arr()
      new ArrVisitor[ujson.Value, ujson.Value]:
        override def subVisitor: Visitor[?, ?] = new StrictObjectVisitor(remainingDepth - 1)
        override def visitValue(value: ujson.Value, index: Int): Unit =
          array.arr += value
          ()
        override def visitEnd(index: Int): ujson.Value = array
