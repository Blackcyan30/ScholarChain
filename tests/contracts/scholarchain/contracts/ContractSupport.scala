package scholarchain.contracts

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.Normalizer

import scholarchain.core.model.*
import scholarchain.core.validation.{Rule, ValidationError, Validator}
import scholarchain.core.wire.{RecordCodec, Wire, WireError}

/** Shared helpers for the black-box contract suites. Everything here is written from the public API
  * of modules/core/MODULE.md, never from core sources.
  */
object ContractSupport {

  /** One record family: its frozen file name and the givens the documented API provides. */
  final case class Family[T](name: String)(using
      val codec: RecordCodec[T],
      val validator: Validator[T]
  ) {
    def fromJson(json: ujson.Value): Either[WireError, T] = Wire.fromJson[T](json)
    def fromJsonValidated(json: ujson.Value): Either[WireError, T] =
      Wire.fromJsonValidated[T](json)
    def readValidated(text: String): Either[WireError, T] = Wire.readValidated[T](text)
    def read(text: String): Either[WireError, T] = Wire.read[T](text)
    def toJson(t: T): ujson.Obj = Wire.toJson[T](t)
    def write(t: T): String = Wire.write[T](t)
    def errors(t: T): Vector[ValidationError] = validator.validate(t)
  }

  val families: Vector[Family[?]] = Vector(
    Family[Provenance]("Provenance"),
    Family[AuthorMention]("AuthorMention"),
    Family[WorkRecord]("WorkRecord"),
    Family[CanonicalResearcher]("CanonicalResearcher"),
    Family[AuthorshipRecord]("AuthorshipRecord"),
    Family[PublicationTeam]("PublicationTeam"),
    Family[CoauthorPairCandidate]("CoauthorPairCandidate"),
    Family[CoauthorEdge]("CoauthorEdge"),
    Family[ResearcherMetrics]("ResearcherMetrics"),
    Family[Venue]("Venue"),
    Family[Institution]("Institution"),
    Family[Topic]("Topic"),
    Family[MatchDecision]("MatchDecision"),
    Family[GraphNode]("GraphNode"),
    Family[GraphEdge]("GraphEdge"),
    Family[EvidenceItem]("EvidenceItem"),
    Family[EvidenceBundle]("EvidenceBundle"),
    Family[QueryPlan]("QueryPlan"),
    Family[AnswerClaim]("AnswerClaim"),
    Family[AnswerResponse]("AnswerResponse"),
    Family[RunManifest]("RunManifest")
  )

  def resourceText(path: String): String = {
    val in = getClass.getClassLoader.getResourceAsStream(path)
    assert(in != null, s"missing test resource $path")
    try new String(in.readAllBytes(), StandardCharsets.UTF_8)
    finally in.close()
  }

  def wireText(name: String): String = resourceText(s"wire/$name.v1.json")

  /** A freshly parsed copy of a frozen example, so mutations never leak between tests. */
  def fresh(name: String): ujson.Value = ujson.read(wireText(name))

  lazy val expectedIds: Map[String, String] =
    ujson.read(resourceText("expected-ids.json")).obj.map((k, v) => k -> v.str).toMap

  def expectedId(key: String): String =
    expectedIds.getOrElse(key, throw new AssertionError(s"no expected id $key"))

  /** Decodes a frozen example into its record, failing the test on any wire error. */
  def decoded[T](name: String)(using RecordCodec[T]): T =
    Wire.fromJson[T](fresh(name)) match {
      case Right(t)  => t
      case Left(err) => throw new AssertionError(s"$name did not decode: ${err.message}")
    }

  def rulesOf(result: Either[WireError, ?]): Vector[Rule] = result match {
    case Left(WireError.InvalidRecord(_, errs)) => errs.map(_.rule)
    case _                                      => Vector.empty
  }

  def pathsOf(result: Either[WireError, ?]): Vector[String] = result match {
    case Left(WireError.InvalidRecord(_, errs)) => errs.map(_.path)
    case _                                      => Vector.empty
  }

  def describe(result: Either[WireError, ?]): String = result match {
    case Left(err) => s"Left(${err.message})"
    case Right(v)  => s"Right($v)"
  }

  // Enum values by their documented wire names (MODULE.md lists wire values, not case names).

  def wireEnum[E <: WireEnum](values: Array[E], w: String): E =
    WireEnum.fromWire(values, w).getOrElse(throw new AssertionError(s"no wire value $w"))

  def sourceType(w: String): SourceType = wireEnum(SourceType.values, w)
  def edgeClass(w: String): EdgeClass = wireEnum(EdgeClass.values, w)
  def evidenceType(w: String): EvidenceType = wireEnum(EvidenceType.values, w)
  def documentType(w: String): DocumentType = wireEnum(DocumentType.values, w)
  def nodeClass(w: String): NodeClass = wireEnum(NodeClass.values, w)

  // Independent implementation of the documented hash -------------------------------

  private val Sep = "\u001f"

  def sha256Hex(s: String): String =
    MessageDigest
      .getInstance("SHA-256")
      .digest(s.getBytes(StandardCharsets.UTF_8))
      .map(b => f"${b & 0xff}%02x")
      .mkString

  /** H(domain, fields) exactly as MODULE.md "Stable ID formulas" states it. */
  def h(domain: String, fields: Seq[String]): String =
    sha256Hex(domain + Sep + fields.mkString(Sep)).take(32)

  def textHashOf(t: String): String =
    "sha256:" + sha256Hex(Normalizer.normalize(t, Normalizer.Form.NFC))

  /** ISO 7064 MOD 11-2 check character, written from the ORCID definition. */
  def mod11_2(first15: String): Char = {
    val total = first15.foldLeft(0)((acc, c) => (acc + c.asDigit) * 2)
    val result = (12 - total % 11) % 11
    if (result == 10) 'X' else ('0' + result).toChar
  }
}
