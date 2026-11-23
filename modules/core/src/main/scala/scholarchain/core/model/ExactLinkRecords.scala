package scholarchain.core.model

import scholarchain.core.ids.{
  ExportHashFields,
  ExternalIds,
  IdHash,
  OrcidWorkIdentifiers,
  StableIds
}
import scholarchain.core.validation.{Checks, Rule, Validator}
import scholarchain.core.wire.{RecordCodec, StrictJson}
import StrictJson.ReadWriter

/** An exact identifier assertion from a single source record. A subject may be a native work,
  * mention, source author, or ORCID item. `authorPosition` is the zero-based slot for mentions.
  */
final case class ExactIndexEntry(
    entryId: String,
    idType: ExactIdType,
    idValue: String,
    subjectId: String,
    provenance: Provenance,
    assertionRelationship: Option[String],
    orcidAssertion: Option[OrcidWorkAssertion],
    authorPosition: Option[Int]
)

object ExactIndexEntry:
  given ReadWriter[ExactIndexEntry] =
    given ReadWriter[OrcidWorkAssertion] =
      // Preserve source text as text when the assertion is embedded as exact evidence.
      given ReadWriter[String] =
        StrictJson.readwriter[ujson.Value].bimap(ujson.Str(_), _.str)
      given ReadWriter[OrcidWorkIdentifier] = StrictJson.macroRW[OrcidWorkIdentifier]
      StrictJson.macroRW[OrcidWorkAssertion]
    StrictJson.macroRW[ExactIndexEntry]

  def id(idType: ExactIdType, idValue: String, subjectId: String): String =
    val fields = Seq(idType.wire, idValue, subjectId)
    require(fields.forall(ExportHashFields.valid), "ID fields must be valid UTF-16 without U+001F")
    "evidence:" + IdHash.digest("scholarchain/exact-index/v1", fields)

  def fromV1(key: ExactIdentifierKey, authorPosition: Option[Int] = None): ExactIndexEntry =
    ExactIndexEntry(
      id(key.idType, key.idValue, key.subjectId),
      key.idType,
      key.idValue,
      key.subjectId,
      key.provenance,
      None,
      None,
      authorPosition
    )

  private def hashed(value: String, prefix: String): Boolean =
    value.startsWith(prefix) && IdHash.isHex32(value.drop(prefix.length))

  private val NativeWorkIdTypes = Map(
    SourceType.OpenAlex -> ExactIdType.OpenAlexWork,
    SourceType.SemanticScholar -> ExactIdType.S2Paper,
    SourceType.Crossref -> ExactIdType.Doi,
    SourceType.Arxiv -> ExactIdType.Arxiv
  )

  private def checkWorkOrMention(c: Checks, entry: ExactIndexEntry, key: String): Unit =
    val source = entry.provenance.sourceType
    val validKey = ExportHashFields.valid(key) &&
      StableIds.normalizeWorkSourceId(source, key).contains(key)
    c.check(validKey, "provenance.sourceRecordIds", Rule.Consistency, "invalid native work key")
    if validKey then
      if entry.idType.subjectIsWork then
        c.check(
          StableIds.workId(source, key).contains(entry.subjectId),
          "subjectId",
          Rule.Consistency,
          "must identify the native source work"
        )
        if NativeWorkIdTypes.get(source).contains(entry.idType) then
          c.check(key == entry.idValue, "idValue", Rule.Consistency, "differs from native work key")
      else
        entry.authorPosition.filter(_ >= 0).foreach { position =>
          c.check(
            StableIds.mentionId(source, key, position) == entry.subjectId,
            "subjectId",
            Rule.Consistency,
            "does not match the source work key and author position"
          )
        }

  private def checkSourceAuthor(c: Checks, entry: ExactIndexEntry, key: String): Unit =
    val source = entry.provenance.sourceType
    val nativeType = source match
      case SourceType.OpenAlex if ExternalIds.isOpenAlex(key, Set(ExternalIds.OpenAlexAuthor)) =>
        Some(ExactIdType.OpenAlexAuthor)
      case SourceType.Orcid if ExternalIds.isOrcid(key) => Some(ExactIdType.Orcid)
      case _                                            => None
    c.check(
      nativeType.exists(_ => SourceAuthorObservation.id(source, key) == entry.subjectId),
      "subjectId",
      Rule.Consistency,
      "does not match the native source author key"
    )
    if nativeType.contains(entry.idType) then
      c.check(key == entry.idValue, "idValue", Rule.Consistency, "differs from native author key")

  private def checkAssertion(
      c: Checks,
      entry: ExactIndexEntry,
      assertion: OrcidWorkAssertion
  ): Unit =
    c.nested("orcidAssertion", summon[Validator[OrcidWorkAssertion]].validate(assertion))
    c.check(
      assertion.assertionId == entry.subjectId && assertion.provenance == entry.provenance &&
        entry.provenance.sourceRecordIds == Vector(assertion.orcid),
      "orcidAssertion",
      Rule.Consistency,
      "subject and provenance must identify the source assertion and its ORCID profile"
    )
    val identifiers = assertion.identifiers.zipWithIndex.flatMap { (identifier, index) =>
      OrcidWorkIdentifiers.normalize(identifier) match
        case Right(normalized) =>
          Some(normalized -> identifier.relationship.contains("self"))
        case Left(OrcidWorkIdentifiers.Rejection.MalformedUnicode) =>
          c.fail(
            s"orcidAssertion.identifiers[$index].value",
            Rule.MalformedId,
            "identifier must be well-formed Unicode"
          )
          None
        case Left(_) => None
    }
    val matchingRelationships = identifiers.collect {
      case (normalized, isSelf)
          if normalized.idType == entry.idType && normalized.value == entry.idValue =>
        isSelf
    }
    c.check(
      matchingRelationships.nonEmpty && matchingRelationships.forall(identity),
      "orcidAssertion.identifiers",
      Rule.Consistency,
      "identifier must occur on the source assertion with only self relationships"
    )
    val derivedWorkIds = identifiers.iterator.collect { case (normalized, true) =>
      normalized.workId
    }.toSet
    c.check(
      assertion.workIds.size == derivedWorkIds.size && assertion.workIds.toSet == derivedWorkIds,
      "orcidAssertion.workIds",
      Rule.Consistency,
      "must list each work ID derived from supported self identifiers exactly once"
    )

  given RecordCodec[ExactIndexEntry] = RecordCodec("ExactIndexEntry", 4, Set(4))
  given Validator[ExactIndexEntry] = entry =>
    val c = Checks()
    val normalizedValue: String => Boolean = entry.idType match
      case ExactIdType.Doi            => ExternalIds.isDoi
      case ExactIdType.Arxiv          => ExternalIds.isArxiv
      case ExactIdType.OpenAlexWork   => ExternalIds.isOpenAlex(_, Set('W'))
      case ExactIdType.S2Paper        => ExternalIds.isS2PaperId
      case ExactIdType.Orcid          => ExternalIds.isOrcid
      case ExactIdType.OpenAlexAuthor => ExternalIds.isOpenAlex(_, Set('A'))
      case ExactIdType.S2Author       => ExternalIds.isS2AuthorId
      case ExactIdType.DblpPerson     => ExternalIds.isDblpPersonKey
    val validValue = ExportHashFields.valid(entry.idValue) && normalizedValue(entry.idValue)
    c.check(validValue, "idValue", Rule.MalformedId, "invalid normalized exact identifier")
    val validSubjectKind = if entry.idType.subjectIsWork then
      StableIds.isWorkId(entry.subjectId) || hashed(entry.subjectId, "orcid-assertion:")
    else StableIds.isMentionId(entry.subjectId) || hashed(entry.subjectId, "source-author:")
    val validSubject = validSubjectKind && ExportHashFields.valid(entry.subjectId)
    c.check(validSubject, "subjectId", Rule.MalformedId, "invalid subject for identifier type")
    val isAssertion = hashed(entry.subjectId, "orcid-assertion:")
    val isSourceAuthor = hashed(entry.subjectId, "source-author:")
    val isMention = StableIds.isMentionId(entry.subjectId)
    c.check(
      if isMention then entry.authorPosition.exists(_ >= 0) else entry.authorPosition.isEmpty,
      "authorPosition",
      Rule.Consistency,
      "mentions require a nonnegative position; other subjects must omit position"
    )
    entry.provenance.sourceRecordIds match
      case Vector(key) if validSubject && !isAssertion =>
        if isSourceAuthor then checkSourceAuthor(c, entry, key)
        else checkWorkOrMention(c, entry, key)
      case Vector(_) => ()
      case _         =>
        c.fail(
          "provenance.sourceRecordIds",
          Rule.Consistency,
          "requires exactly one native source key"
        )
    if entry.provenance.sourceType != SourceType.ScholarChain then
      val dataset = entry.provenance.sourceType match
        case SourceType.SemanticScholar => "s2"
        case other                      => other.wire.toLowerCase(java.util.Locale.ROOT)
      entry.provenance.snapshotId.foreach { snapshot =>
        c.check(
          snapshot.startsWith(s"snapshot:$dataset:"),
          "provenance.snapshotId",
          Rule.Consistency,
          "snapshot dataset differs from source"
        )
      }
    c.check(
      if isAssertion then
        entry.assertionRelationship.contains(
          "self"
        ) && entry.provenance.sourceType == SourceType.Orcid
      else entry.assertionRelationship.isEmpty,
      "assertionRelationship",
      Rule.Consistency,
      "ORCID work assertions require self; other subjects must omit relationship"
    )
    (isAssertion, entry.orcidAssertion) match
      case (true, Some(assertion)) => checkAssertion(c, entry, assertion)
      case (false, None)           => ()
      case _                       =>
        c.fail(
          "orcidAssertion",
          Rule.Consistency,
          "only ORCID assertion subjects embed an assertion"
        )
    c.id("entryId", entry.entryId, StableIds.isEvidenceId, "exact index ID")
    if validValue && validSubject then
      c.check(
        entry.entryId == id(entry.idType, entry.idValue, entry.subjectId),
        "entryId",
        Rule.IdMismatch,
        "does not match identifier and subject"
      )
    c.nested("provenance", summon[Validator[Provenance]].validate(entry.provenance))
    c.result

  /** Stable endpoint for MatchDecision. Observation and assertion endpoints are references to
    * source evidence, not researcher or work identities. Retain this entry to resolve the subject.
    */
  def decisionEndpoint(subjectId: String): Option[String] =
    if !ExportHashFields.valid(subjectId) then None
    else if StableIds.isWorkId(subjectId) || StableIds.isMentionId(subjectId) then Some(subjectId)
    else if hashed(subjectId, "source-author:") || hashed(subjectId, "orcid-assertion:") then
      Some("evidence:" + IdHash.digest("scholarchain/exact-subject/v1", Seq(subjectId)))
    else None

enum ExactLinkOutcome(val wire: String) extends WireEnum:
  case Match extends ExactLinkOutcome("MATCH")
  case Conflict extends ExactLinkOutcome("CONFLICT")

object ExactLinkOutcome:
  given ReadWriter[ExactLinkOutcome] = WireEnum.readWriter("ExactLinkOutcome", values)

/** Pairwise exact evidence only. An exact match is not a merge decision. */
final case class ExactLinkEvidence(
    evidenceId: String,
    left: ExactIndexEntry,
    right: ExactIndexEntry,
    outcome: ExactLinkOutcome,
    provenance: Provenance
) derives ReadWriter

object ExactLinkEvidence:
  def id(
      leftEntryId: String,
      rightEntryId: String,
      outcome: ExactLinkOutcome,
      policyVersion: String
  ): String =
    val fields = Seq(leftEntryId, rightEntryId, outcome.wire, policyVersion)
    require(fields.forall(ExportHashFields.valid), "ID fields must be valid UTF-16 without U+001F")
    "evidence:" + IdHash.digest("scholarchain/exact-link/v1", fields)

  given RecordCodec[ExactLinkEvidence] = RecordCodec("ExactLinkEvidence", 5, Set(5))
  given Validator[ExactLinkEvidence] = evidence =>
    val c = Checks()
    c.nested("left", summon[Validator[ExactIndexEntry]].validate(evidence.left))
    c.nested("right", summon[Validator[ExactIndexEntry]].validate(evidence.right))
    if evidence.left.subjectId == evidence.right.subjectId then
      c.check(
        evidence.outcome == ExactLinkOutcome.Conflict,
        "outcome",
        Rule.Consistency,
        "a subject cannot match itself"
      )
      c.pair("entries", evidence.left.entryId, evidence.right.entryId)
    else c.pair("subjects", evidence.left.subjectId, evidence.right.subjectId)
    c.check(
      evidence.left.idType == evidence.right.idType,
      "right.idType",
      Rule.Consistency,
      "identifier types differ"
    )
    val equal = evidence.left.idValue == evidence.right.idValue
    c.check(
      equal == (evidence.outcome == ExactLinkOutcome.Match),
      "outcome",
      Rule.Consistency,
      "outcome disagrees with identifier values"
    )
    c.nested("provenance", summon[Validator[Provenance]].validate(evidence.provenance))
    c.check(
      evidence.provenance.sourceType == SourceType.ScholarChain,
      "provenance.sourceType",
      Rule.Consistency,
      "join evidence must be derived"
    )
    c.check(
      evidence.provenance.sourceRecordIds == Vector(evidence.left.entryId, evidence.right.entryId),
      "provenance.sourceRecordIds",
      Rule.Consistency,
      "must reference both ordered entries"
    )
    c.id(
      "evidenceId",
      evidence.evidenceId,
      StableIds.isEvidenceId,
      "exact link ID"
    )
    evidence.provenance.policyVersion.filter(_.trim.nonEmpty) match
      case None =>
        c.fail("provenance.policyVersion", Rule.MissingProvenance, "join policy required")
      case Some(policy) =>
        val validPolicy = ExportHashFields.valid(policy)
        c.check(
          validPolicy,
          "provenance.policyVersion",
          Rule.Consistency,
          "must be valid UTF-16 without U+001F"
        )
        if validPolicy && StableIds.isEvidenceId(evidence.left.entryId) &&
          StableIds.isEvidenceId(evidence.right.entryId)
        then
          c.check(
            evidence.evidenceId == id(
              evidence.left.entryId,
              evidence.right.entryId,
              evidence.outcome,
              policy
            ),
            "evidenceId",
            Rule.IdMismatch,
            "does not match evidence"
          )
    c.result
