package scholarchain.core.wire

import scala.util.control.NonFatal

import scholarchain.core.wire.StrictJson.{ReadWriter, read as upRead, writeJs}

import scholarchain.core.model.*
import scholarchain.core.validation.{ValidationError, Validator}

/** The wire identity of a record type: its frozen `recordType` name, the schema version writers
  * emit, and the versions readers accept.
  */
final case class RecordCodec[T](
    recordType: String,
    schemaVersion: Int,
    supportedVersions: Set[Int]
)(using val rw: ReadWriter[T]):
  require(supportedVersions.contains(schemaVersion), "writers must emit a supported version")

/** Why a JSON document could not become a valid record. */
enum WireError:
  case MalformedJson(detail: String)
  case NotAnObject
  case MissingEnvelopeField(field: String)
  case WrongRecordType(expected: String, actual: String)
  case UnsupportedSchemaVersion(recordType: String, version: Int, supported: Set[Int])
  case UndecodableRecord(recordType: String, detail: String)
  case InvalidRecord(recordType: String, errors: Vector[ValidationError])

  def message: String = this match
    case MalformedJson(d)                  => s"malformed JSON: $d"
    case NotAnObject                       => "a record must be a JSON object"
    case MissingEnvelopeField(f)           => s"missing or ill-typed envelope field '$f'"
    case WrongRecordType(e, a)             => s"expected recordType '$e', got '$a'"
    case UnsupportedSchemaVersion(t, v, s) =>
      s"unsupported schemaVersion $v for $t; supported: ${s.toSeq.sorted.mkString(", ")}"
    case UndecodableRecord(t, d) => s"cannot decode $t: $d"
    case InvalidRecord(t, es)    => s"invalid $t: ${es.map(_.render).mkString("; ")}"

/** Wire format of every top-level record: one flat JSON object whose first two fields are the
  * envelope `recordType` (string) and `schemaVersion` (integer), followed by the record's fields
  * under their Scala field names. Nested records (an AuthorMention inside a WorkRecord, every
  * Provenance) carry no envelope; their shape is part of the parent's schema version. Option fields
  * are always present: null for None, the value for Some. Enums are their wire names. Instants are
  * ISO-8601 UTC strings.
  */
object Wire:
  val RecordTypeField = "recordType"
  val SchemaVersionField = "schemaVersion"

  def toJson[T](record: T)(using c: RecordCodec[T]): ujson.Obj =
    val body = writeJs(record)(using c.rw).obj
    val out = ujson.Obj(RecordTypeField -> c.recordType, SchemaVersionField -> c.schemaVersion)
    body.foreach((k, v) => out(k) = v)
    out

  def write[T: RecordCodec](record: T): String = ujson.write(toJson(record))

  def fromJson[T](json: ujson.Value)(using c: RecordCodec[T]): Either[WireError, T] =
    for
      obj <- json.objOpt.toRight(WireError.NotAnObject)
      tpe <- obj
        .get(RecordTypeField)
        .flatMap(_.strOpt)
        .toRight(WireError.MissingEnvelopeField(RecordTypeField))
      _ <- Either.cond(tpe == c.recordType, (), WireError.WrongRecordType(c.recordType, tpe))
      ver <- obj
        .get(SchemaVersionField)
        .flatMap(_.numOpt)
        .filter(n => n.isWhole && n.abs < Int.MaxValue)
        .map(_.toInt)
        .toRight(WireError.MissingEnvelopeField(SchemaVersionField))
      _ <- Either.cond(
        c.supportedVersions.contains(ver),
        (),
        WireError.UnsupportedSchemaVersion(c.recordType, ver, c.supportedVersions)
      )
      record <- decodeBody(obj, c)
    yield record

  private def decodeBody[T](obj: collection.Map[String, ujson.Value], c: RecordCodec[T]) =
    val body = ujson.Obj.from(obj.iterator.filterNot((k, _) => isEnvelope(k)))
    try
      val record = upRead[T](body)(using c.rw)
      firstNull(record, "") match
        case Some(path) =>
          Left(
            WireError.UndecodableRecord(
              c.recordType,
              s"$path is null; only Option fields may be null"
            )
          )
        case None => Right(record)
    catch case NonFatal(e) => Left(WireError.UndecodableRecord(c.recordType, describe(e)))

  /** uPickle reads a JSON null into a non-Option reference field (a String or a nested record) as a
    * JVM null. This walks the decoded value and returns the path of the first such null.
    */
  private def firstNull(v: Any, path: String): Option[String] =
    def at(p: String) = if path.isEmpty then p else s"$path.$p"
    v match
      case null                    => Some(if path.isEmpty then "<record>" else path)
      case o: Option[?]            => o.flatMap(firstNull(_, path))
      case m: collection.Map[?, ?] =>
        m.iterator.map((k, x) => firstNull(x, at(String.valueOf(k)))).collectFirst { case Some(p) =>
          p
        }
      case s: Iterable[?] =>
        s.iterator.zipWithIndex.map((x, i) => firstNull(x, s"$path[$i]")).collectFirst {
          case Some(p) => p
        }
      case p: Product if !p.isInstanceOf[WireEnum] =>
        p.productIterator
          .zip(p.productElementNames)
          .map((x, n) => firstNull(x, at(n)))
          .collectFirst { case Some(q) => q }
      case _ => None

  private def isEnvelope(k: String) = k == RecordTypeField || k == SchemaVersionField

  private def describe(e: Throwable): String =
    Iterator
      .iterate(e)(_.getCause)
      .takeWhile(_ != null)
      .map(x => Option(x.getMessage).getOrElse(x.getClass.getSimpleName))
      .mkString(": ")

  def read[T: RecordCodec](text: String): Either[WireError, T] =
    parse(text).flatMap(fromJson[T])

  /** Decode, then run the record's validator; the only way a consumer should accept a record. */
  def readValidated[T](
      text: String
  )(using c: RecordCodec[T], v: Validator[T]): Either[WireError, T] =
    read[T](text).flatMap(validated[T])

  def fromJsonValidated[T](json: ujson.Value)(using
      c: RecordCodec[T],
      v: Validator[T]
  ): Either[WireError, T] =
    fromJson[T](json).flatMap(validated[T])

  private def validated[T](t: T)(using c: RecordCodec[T], v: Validator[T]) =
    val errs = v.validate(t)
    if errs.isEmpty then Right(t) else Left(WireError.InvalidRecord(c.recordType, errs))

  private def parse(text: String): Either[WireError, ujson.Value] =
    try Right(ujson.read(text))
    catch case NonFatal(e) => Left(WireError.MalformedJson(describe(e)))

/** Codecs of every record type. All are at schema version 1, the first frozen version, except
  * CoauthorPairCandidate at 2 (readers accept only 2: a v1 pair has no mention or position and none
  * can be derived). A change to a record's wire shape (or to any nested record it embeds) bumps its
  * version here and adds a new frozen example under tests/module-unit/core/resources/wire/.
  */
object RecordCodec:
  val V1: Set[Int] = Set(1)
  val V2: Set[Int] = Set(2)

  given RecordCodec[Provenance] = RecordCodec("Provenance", 1, V1)
  given RecordCodec[AuthorMention] = RecordCodec("AuthorMention", 1, V1)
  given RecordCodec[WorkRecord] = RecordCodec("WorkRecord", 1, V1)
  given RecordCodec[CanonicalResearcher] = RecordCodec("CanonicalResearcher", 1, V1)
  given RecordCodec[AuthorshipRecord] = RecordCodec("AuthorshipRecord", 1, V1)
  given RecordCodec[PublicationTeam] = RecordCodec("PublicationTeam", 2, V2)
  given RecordCodec[CoauthorPairCandidate] = RecordCodec("CoauthorPairCandidate", 2, V2)
  given RecordCodec[CoauthorEdge] = RecordCodec("CoauthorEdge", 1, V1)
  given RecordCodec[ResearcherMetrics] = RecordCodec("ResearcherMetrics", 1, V1)
  given RecordCodec[Venue] = RecordCodec("Venue", 1, V1)
  given RecordCodec[Institution] = RecordCodec("Institution", 1, V1)
  given RecordCodec[Topic] = RecordCodec("Topic", 1, V1)
  given RecordCodec[MatchDecision] = RecordCodec("MatchDecision", 1, V1)
  given RecordCodec[GraphNode] = RecordCodec("GraphNode", 1, V1)
  given RecordCodec[GraphEdge] = RecordCodec("GraphEdge", 1, V1)
  given RecordCodec[EvidenceItem] = RecordCodec("EvidenceItem", 1, V1)
  given RecordCodec[EvidenceBundle] = RecordCodec("EvidenceBundle", 1, V1)
  given RecordCodec[QueryPlan] = RecordCodec("QueryPlan", 1, V1)
  given RecordCodec[AnswerClaim] = RecordCodec("AnswerClaim", 1, V1)
  given RecordCodec[AnswerResponse] = RecordCodec("AnswerResponse", 1, V1)
  given RecordCodec[RunManifest] = RecordCodec("RunManifest", 1, V1)

  // Records internal to phases 4 and 5 (P04-T1), schema version 1.
  given RecordCodec[MatchCandidate] = RecordCodec("MatchCandidate", 1, V1)
  given RecordCodec[ExactIdentifierKey] = RecordCodec("ExactIdentifierKey", 1, V1)
  given RecordCodec[RejectRecord] = RecordCodec("RejectRecord", 1, V1)
