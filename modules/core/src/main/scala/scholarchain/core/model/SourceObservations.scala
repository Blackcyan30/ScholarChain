package scholarchain.core.model

import scholarchain.core.ids.{ExternalIds, IdHash, StableIds}
import scholarchain.core.validation.{Checks, Rule, Validator}
import scholarchain.core.wire.{RecordCodec, StrictJson}
import StrictJson.ReadWriter

/** A source's candidate identifier, preserved without asserting a resolved identity. */
final case class SourceIdentifier(kind: String, value: String) derives ReadWriter

/** An ORCID work identifier and its source-declared relationship to the work. */
final case class OrcidWorkIdentifier(kind: String, value: String, relationship: Option[String])
    derives ReadWriter

/** A source author profile, not a resolved researcher or a publication author slot. */
final case class SourceAuthorObservation(
    observationId: String,
    source: SourceType,
    sourceRecordId: String,
    displayName: Option[String],
    nameVariants: Vector[String],
    identifiers: Vector[SourceIdentifier],
    affiliationNames: Vector[String],
    institutionIds: Vector[String],
    topicIds: Vector[String],
    workIds: Vector[String],
    provenance: Provenance
) derives ReadWriter

object SourceAuthorObservation:
  def id(source: SourceType, sourceRecordId: String): String =
    "source-author:" + IdHash.digest(
      "scholarchain/source-author/v1",
      Seq(source.wire, sourceRecordId)
    )

  given RecordCodec[SourceAuthorObservation] = RecordCodec("SourceAuthorObservation", 1, Set(1))
  given Validator[SourceAuthorObservation] = observation =>
    val c = Checks()
    val validSource = observation.source match
      case SourceType.OpenAlex => ExternalIds.isOpenAlex(observation.sourceRecordId, Set('A'))
      case SourceType.Orcid    => ExternalIds.isOrcid(observation.sourceRecordId)
      case _                   => false
    c.check(validSource, "sourceRecordId", Rule.MalformedId, "invalid source author key")
    c.id(
      "observationId",
      observation.observationId,
      SourceObservationChecks.isAuthorId,
      "source author ID"
    )
    if validSource then
      c.check(
        observation.observationId == id(observation.source, observation.sourceRecordId),
        "observationId",
        Rule.IdMismatch,
        "does not match source key"
      )
    c.optNotBlank("displayName", observation.displayName)
    SourceObservationChecks.strings(c, "nameVariants", observation.nameVariants)
    SourceObservationChecks.identifiers(c, observation.identifiers)
    SourceObservationChecks.strings(c, "affiliationNames", observation.affiliationNames)
    c.ids("institutionIds", observation.institutionIds, StableIds.isInstitutionId, "institution ID")
    c.ids("topicIds", observation.topicIds, StableIds.isTopicId, "topic ID")
    c.ids("workIds", observation.workIds, StableIds.isWorkId, "work ID")
    SourceObservationChecks.provenance(
      c,
      observation.provenance,
      observation.source,
      observation.sourceRecordId
    )
    c.result

/** One ORCID work item, identified by the profile ORCID and the item's native put-code. */
final case class OrcidWorkAssertion(
    assertionId: String,
    orcid: String,
    putCode: String,
    title: Option[String],
    identifiers: Vector[OrcidWorkIdentifier],
    workIds: Vector[String],
    provenance: Provenance
) derives ReadWriter

object OrcidWorkAssertion:
  def id(orcid: String, putCode: String): String =
    "orcid-assertion:" + IdHash.digest("scholarchain/orcid-work-assertion/v1", Seq(orcid, putCode))

  given RecordCodec[OrcidWorkAssertion] = RecordCodec("OrcidWorkAssertion", 2, Set(2))
  given Validator[OrcidWorkAssertion] = assertion =>
    val c = Checks()
    val validOrcid = ExternalIds.isOrcid(assertion.orcid)
    val validCode = assertion.putCode.matches("[1-9][0-9]*")
    c.id("orcid", assertion.orcid, ExternalIds.isOrcid, "ORCID")
    c.check(validCode, "putCode", Rule.MalformedId, "invalid ORCID put-code")
    c.id(
      "assertionId",
      assertion.assertionId,
      SourceObservationChecks.isAssertionId,
      "assertion ID"
    )
    if validOrcid && validCode then
      c.check(
        assertion.assertionId == id(assertion.orcid, assertion.putCode),
        "assertionId",
        Rule.IdMismatch,
        "does not match ORCID and put-code"
      )
    c.optNotBlank("title", assertion.title)
    assertion.identifiers.zipWithIndex.foreach { (identifier, i) =>
      c.notBlank(s"identifiers[$i].kind", identifier.kind)
      c.notBlank(s"identifiers[$i].value", identifier.value)
      c.optNotBlank(s"identifiers[$i].relationship", identifier.relationship)
    }
    c.ids("workIds", assertion.workIds, StableIds.isWorkId, "work ID")
    SourceObservationChecks.provenance(c, assertion.provenance, SourceType.Orcid, assertion.orcid)
    c.result

private object SourceObservationChecks:
  private def id(s: String, prefix: String): Boolean =
    s.startsWith(prefix) && IdHash.isHex32(s.drop(prefix.length))
  def isAuthorId(s: String): Boolean = id(s, "source-author:")
  def isAssertionId(s: String): Boolean = id(s, "orcid-assertion:")
  def strings(c: Checks, field: String, values: Vector[String]): Unit =
    values.zipWithIndex.foreach((s, i) => c.notBlank(s"$field[$i]", s))
  def identifiers(c: Checks, values: Vector[SourceIdentifier]): Unit =
    values.zipWithIndex.foreach { (v, i) =>
      c.notBlank(s"identifiers[$i].kind", v.kind)
      c.notBlank(s"identifiers[$i].value", v.value)
    }
  def provenance(c: Checks, p: Provenance, source: SourceType, key: String): Unit =
    c.nested("provenance", summon[Validator[Provenance]].validate(p))
    c.check(p.sourceType == source, "provenance.sourceType", Rule.Consistency, "source differs")
    val dataset = source match
      case SourceType.OpenAlex => "openalex"
      case SourceType.Orcid    => "orcid"
      case _                   => ""
    p.snapshotId.foreach { snapshot =>
      c.check(
        dataset.nonEmpty && snapshot.startsWith(s"snapshot:$dataset:"),
        "provenance.snapshotId",
        Rule.Consistency,
        "snapshot dataset differs from source"
      )
    }
    c.check(
      p.sourceRecordIds.contains(key),
      "provenance.sourceRecordIds",
      Rule.Consistency,
      "source record key missing"
    )
