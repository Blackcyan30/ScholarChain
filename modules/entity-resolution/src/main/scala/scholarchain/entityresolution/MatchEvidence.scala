package scholarchain.entityresolution

import scholarchain.core.ids.{ExternalIds, StableIds}
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.wire.Wire

/** Optional source evidence. `None` distinguishes unavailable citations from an observed empty
  * neighborhood. External v1 identifier keys can only assert work IDs. A researcher identifier must
  * be embedded in the specific bound author slot in the supplied work.
  */
final case class SubjectEvidence(
    work: WorkRecord,
    metadata: Option[SourceWorkMetadata] = None,
    citations: Option[Set[String]] = None,
    identifiers: Vector[ExactIdentifierKey] = Vector.empty
)

/** Shared v1 work assertions, such as J03 index rows or J04 subject conflict rows. A caller
  * supplies the complete selected upstream assertion sets. Deferred author keys are excluded.
  */
final class ExactWorkEvidence private (
    private[entityresolution] val bySubject: Map[String, Vector[ExactIdentifierKey]]
)

object ExactWorkEvidence:
  val empty: ExactWorkEvidence = new ExactWorkEvidence(Map.empty)

  def read(lines: Iterable[String]): Either[String, ExactWorkEvidence] =
    val records = Vector.newBuilder[ExactIdentifierKey]
    val iterator = lines.iterator
    while iterator.hasNext do
      Wire.readValidated[ExactIdentifierKey](iterator.next()) match
        case Left(error) => return Left(error.message)
        case Right(key)  => records += key
    fromKeys(records.result())

  def fromKeys(keys: Vector[ExactIdentifierKey]): Either[String, ExactWorkEvidence] =
    val invalid = keys.find { key =>
      !key.idType.subjectIsWork || Validation.validate(key).isLeft ||
      !(key.provenance.sourceRecordIds match
        case Vector(native) =>
          StableIds.normalizeWorkSourceId(key.provenance.sourceType, native).contains(native) &&
          StableIds.workId(key.provenance.sourceType, native).contains(key.subjectId) &&
          MatchEvidence.sourceBound(key.provenance, key.provenance.sourceType, native)
        case _ => false
      )
    }
    invalid match
      case Some(key) => Left(s"unbound exact work assertion for ${key.subjectId}")
      case None      =>
        val grouped = keys.distinct.groupBy(_.subjectId)
        val mixed = grouped.keysIterator
          .filter(id => grouped(id).map(_.provenance.snapshotId).distinct.size > 1)
          .toVector
          .sorted
        if mixed.nonEmpty then Left(s"multiple exact evidence snapshots for ${mixed.head}")
        else Right(new ExactWorkEvidence(grouped))

private[entityresolution] object MatchEvidence:
  private val RepositoryUrl = "REPOSITORY_URL"

  final case class Side(
      source: SourceType,
      sourceRecordId: String,
      evidence: Option[SubjectEvidence],
      mention: Option[AuthorMention],
      externalIds: Map[String, Set[String]],
      publicationIds: Map[String, Set[String]]
  )

  final case class Identifiers(
      shared: Vector[String],
      conflicts: Vector[String],
      comparable: Boolean
  )

  enum PublicationContext:
    case Same, Distinct, Unverified

  private val FamilyBySource = Map(
    SourceType.Crossref -> ExactIdType.Doi,
    SourceType.Arxiv -> ExactIdType.Arxiv,
    SourceType.OpenAlex -> ExactIdType.OpenAlexWork,
    SourceType.SemanticScholar -> ExactIdType.S2Paper
  )

  def sourceBound(p: Provenance, source: SourceType, native: String): Boolean =
    val dataset = source.wire.toLowerCase(java.util.Locale.ROOT).replace('_', '-')
    p.sourceType == source && p.sourceRecordIds == Vector(native) &&
    p.snapshotId.exists(_.startsWith(s"snapshot:$dataset:"))

  def candidateBound(candidate: MatchCandidate): Boolean =
    def sourceKey(source: SourceType, native: String, subject: String): Boolean =
      StableIds.normalizeWorkSourceId(source, native).contains(native) &&
        (candidate.kind == CandidateKind.Researcher ||
          StableIds.workId(source, native).contains(subject))
    candidate.provenance.sourceType == SourceType.ScholarChain && candidate.provenance.snapshotId.isEmpty &&
    sourceKey(candidate.leftSource, candidate.leftSourceRecordId, candidate.leftId) &&
    sourceKey(candidate.rightSource, candidate.rightSourceRecordId, candidate.rightId)

  private def workBound(work: WorkRecord): Boolean =
    StableIds.workId(work.source, work.sourceRecordId).contains(work.workId) &&
      sourceBound(work.provenance, work.source, work.sourceRecordId) &&
      Validation.validate(work).isRight && work.authors.forall { author =>
        author.mentionId == StableIds.mentionId(
          work.source,
          work.sourceRecordId,
          author.position
        ) &&
        sourceBound(author.provenance, work.source, work.sourceRecordId) &&
        author.provenance.snapshotId == work.provenance.snapshotId
      }

  private def metadataBound(metadata: SourceWorkMetadata, work: WorkRecord): Boolean =
    metadata.workId == work.workId && metadata.source == work.source &&
      metadata.sourceRecordId == work.sourceRecordId &&
      metadata.provenance.snapshotId == work.provenance.snapshotId &&
      sourceBound(metadata.provenance, work.source, work.sourceRecordId) &&
      Validation.validate(metadata).isRight

  def bind(
      kind: CandidateKind,
      source: SourceType,
      native: String,
      subject: String,
      evidence: Vector[SubjectEvidence],
      exact: ExactWorkEvidence
  ): Either[String, Side] =
    val supplied =
      evidence.filter(e => e.work.source == source && e.work.sourceRecordId == native).distinct
    val input = supplied.headOption
    val mention = input.flatMap(_.work.authors.find(_.mentionId == subject))
    val keys = input.toVector.flatMap(_.identifiers)
    val evidenceIsBound = supplied.size <= 1 && input.forall { e =>
      workBound(e.work) && e.metadata.forall(metadataBound(_, e.work)) &&
      e.citations.forall(_.forall(StableIds.isWorkId)) &&
      (if kind == CandidateKind.Work then e.work.workId == subject else mention.nonEmpty) &&
      keys.forall { key =>
        key.subjectId == e.work.workId &&
        sourceBound(key.provenance, source, native) &&
        key.provenance.snapshotId == e.work.provenance.snapshotId &&
        Validation.validate(key).isRight
      }
    }
    if keys.exists(key => !key.idType.subjectIsWork) then
      Left("external v1 author keys cannot establish a source mention slot")
    else if !evidenceIsBound then Left(s"unbound or duplicate source evidence for $subject")
    else
      val workId = if kind == CandidateKind.Work then Some(subject) else input.map(_.work.workId)
      val sourceKeys = workId.toVector.flatMap(id => exact.bySubject.getOrElse(id, Vector.empty))
      if input.exists(e =>
          sourceKeys.exists(_.provenance.snapshotId != e.work.provenance.snapshotId)
        )
      then Left(s"exact work assertion snapshot differs from source evidence for $subject")
      else
        val nativeId =
          workId.toVector.flatMap(_ => FamilyBySource.get(source).map(_.wire -> native))
        val workFields = input.toVector.flatMap(e =>
          Vector(
            e.work.doi.map(ExactIdType.Doi.wire -> _),
            e.work.arxivId.map(ExactIdType.Arxiv.wire -> _)
          ).flatten
        )
        val workMetadata =
          input.flatMap(_.metadata).toVector.flatMap(_.identifiers).flatMap(metadataId)
        val workAssertions = (keys ++ sourceKeys).map(assertionId)
        val publicationIds = groupedIds(nativeId ++ workFields ++ workMetadata ++ workAssertions)
        val ids = kind match
          case CandidateKind.Work       => publicationIds
          case CandidateKind.Researcher =>
            val fields =
              mention.toVector.flatMap(authorIds).map((family, value) => family.wire -> value)
            groupedIds(fields)
        Right(Side(source, native, input, mention, ids, publicationIds))

  def authorIds(mention: AuthorMention): Vector[(ExactIdType, String)] =
    Vector(
      mention.orcid.map(ExactIdType.Orcid -> _),
      mention.openAlexAuthorId.map(ExactIdType.OpenAlexAuthor -> _),
      mention.dblpPersonKey.map(ExactIdType.DblpPerson -> _)
    ).flatten

  private def assertionId(key: ExactIdentifierKey): (String, String) =
    key.idType.wire -> key.idValue

  private def groupedIds(ids: Vector[(String, String)]): Map[String, Set[String]] =
    ids.groupMap(_._1)(_._2).view.mapValues(_.toSet).toMap

  def publicationContext(left: Side, right: Side): PublicationContext =
    import PublicationContext.*
    val sameSourceRecord =
      left.source == right.source && left.sourceRecordId == right.sourceRecordId
    val leftTitle =
      left.evidence.map(e => MatchNormalization.title(e.work.title)).filter(_.nonEmpty)
    val rightTitle =
      right.evidence.map(e => MatchNormalization.title(e.work.title)).filter(_.nonEmpty)
    val sharedId = left.publicationIds.exists { (family, values) =>
      right.publicationIds.get(family).exists(other => values.exists(other.contains))
    }
    if sameSourceRecord || sharedId || (leftTitle.nonEmpty && leftTitle == rightTitle) then Same
    else
      val leftIds = left.publicationIds - RepositoryUrl
      val rightIds = right.publicationIds - RepositoryUrl
      val contradictory = (leftIds.valuesIterator ++ rightIds.valuesIterator).exists(_.size != 1)
      val comparable = leftIds.keysIterator.exists(rightIds.contains)
      // A second source record does not establish independent context. Require bound, different
      // titles and disagreement in a single-valued, comparable publication identifier family.
      if leftTitle.nonEmpty && rightTitle.nonEmpty && comparable && !contradictory then Distinct
      else Unverified

  private def metadataId(identifier: SourceIdentifier): Option[(String, String)] =
    val family = identifier.kind.trim.toUpperCase(java.util.Locale.ROOT)
    val normalized = family match
      case "DOI"           => ExternalIds.normalizeDoi(identifier.value).toOption
      case "ARXIV"         => ExternalIds.normalizeArxiv(identifier.value).toOption
      case "OPENALEX_WORK" => ExternalIds.normalizeOpenAlex(identifier.value, Set('W')).toOption
      case "S2_PAPER"      => ExternalIds.normalizeS2PaperId(identifier.value).toOption
      case RepositoryUrl   => MatchNormalization.repositoryUrl(identifier.value)
      case _               => None
    normalized.map(family -> _)

  def compare(left: Side, right: Side): Identifiers =
    val sharedFamilies = left.externalIds.keySet intersect right.externalIds.keySet
    val common = sharedFamilies.iterator
      .filter { family =>
        (left.externalIds(family) intersect right.externalIds(family)).nonEmpty
      }
      .toVector
      .sorted
    // Repository links can be aliases or separate deposits of one work.
    val contradictions =
      (left.externalIds.keySet ++ right.externalIds.keySet - RepositoryUrl).iterator
        .filter { family =>
          val a = left.externalIds.getOrElse(family, Set.empty)
          val b = right.externalIds.getOrElse(family, Set.empty)
          a.size > 1 || b.size > 1 || (a.nonEmpty && b.nonEmpty && a != b)
        }
        .toVector
        .sorted
    Identifiers(common, contradictions, sharedFamilies.nonEmpty)

  /** A J04 match is corroborated by shared, independently bound inputs. The block itself cannot
    * supply a new authoritative identifier or stand in for the other identifier families.
    */
  def claim(candidate: MatchCandidate): Option[(String, String)] =
    if candidate.blockSource != BlockSource.ExactIdentifier || candidate.kind != CandidateKind.Work
    then None
    else
      candidate.blockKey.split(":", 3) match
        case Array("exact", family, value)
            if value.nonEmpty &&
              ExactIdType.values.exists(t => t.subjectIsWork && t.wire == family) =>
          Some(family -> value)
        case _ => None
