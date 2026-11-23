package scholarchain.core.model

import scholarchain.core.wire.StrictJson.ReadWriter
import scholarchain.core.wire.RecordCodec
import scholarchain.core.validation.{ExportValidators, Validator}
import scholarchain.core.ids.{ExportHashFields, IdHash, StableIds}

/** Community IDs use a researcher ID as their deterministic representative. */
final case class CommunityMembership(
    communityId: String,
    researcherId: String,
    windowStartYear: Int,
    windowEndYear: Int,
    provenance: Provenance
) derives ReadWriter

object CommunityMembership:
  given RecordCodec[CommunityMembership] = RecordCodec("CommunityMembership", 1, RecordCodec.V1)
  given Validator[CommunityMembership] = ExportValidators.communityMembership

final case class CommunitySize(
    communityId: String,
    memberCount: Long,
    windowStartYear: Int,
    windowEndYear: Int,
    provenance: Provenance
) derives ReadWriter

object CommunitySize:
  given RecordCodec[CommunitySize] = RecordCodec("CommunitySize", 1, RecordCodec.V1)
  given Validator[CommunitySize] = ExportValidators.communitySize

final case class CrossCommunityEdge(
    communityA: String,
    communityB: String,
    coauthorEdgeIds: Vector[String],
    windowStartYear: Int,
    windowEndYear: Int,
    provenance: Provenance
) derives ReadWriter

object CrossCommunityEdge:
  given RecordCodec[CrossCommunityEdge] = RecordCodec("CrossCommunityEdge", 1, RecordCodec.V1)
  given Validator[CrossCommunityEdge] = ExportValidators.crossCommunityEdge

final case class PathEvidence(
    evidenceId: String,
    researcherIds: Vector[String],
    coauthorEdgeIds: Vector[String],
    sourceUri: String,
    windowStartYear: Int,
    windowEndYear: Int,
    provenance: Provenance
) derives ReadWriter

object PathEvidence:
  given RecordCodec[PathEvidence] = RecordCodec("PathEvidence", 1, RecordCodec.V1)
  given Validator[PathEvidence] = ExportValidators.pathEvidence

  def stableId(
      researcherIds: Vector[String],
      coauthorEdgeIds: Vector[String],
      sourceUri: String,
      windowStartYear: Int,
      windowEndYear: Int,
      policyVersion: Option[String],
      promptVersion: Option[String]
  ): String =
    val fields = Vector(
      sourceUri,
      windowStartYear.toString,
      windowEndYear.toString,
      policyVersion.getOrElse(""),
      promptVersion.getOrElse(""),
      researcherIds.size.toString
    ) ++ researcherIds ++ Vector(coauthorEdgeIds.size.toString) ++ coauthorEdgeIds
    require(fields.forall(ExportHashFields.valid), "ID fields must be valid UTF-16 without U+001F")
    "evidence:" + IdHash.digest("scholarchain/path-evidence/v1", fields)

final case class SemanticDocument(
    documentId: String,
    documentType: DocumentType,
    entityId: String,
    sourceVersion: String,
    ordinal: Option[Int],
    windowStartYear: Int,
    windowEndYear: Int,
    textHash: String,
    textS3Uri: String,
    sourcePointers: Vector[String],
    provenance: Provenance
) derives ReadWriter

object SemanticDocument:
  given RecordCodec[SemanticDocument] = RecordCodec("SemanticDocument", 1, RecordCodec.V1)
  given Validator[SemanticDocument] = ExportValidators.semanticDocument

  def validEntity(documentType: DocumentType, entityId: String): Boolean =
    if documentType == null || entityId == null || !ExportHashFields.valid(entityId) then false
    else
      documentType match
        case DocumentType.ResearcherProfile | DocumentType.CommunitySummary =>
          StableIds.isResearcherId(entityId)
        case DocumentType.PaperAbstract           => StableIds.isWorkId(entityId)
        case DocumentType.CollaborationPath       => StableIds.isEvidenceId(entityId)
        case DocumentType.TopicInstitutionSummary =>
          StableIds.isTopicId(entityId) || StableIds.isInstitutionId(entityId)

  private[core] def validOrdinal(ordinal: Option[Int]): Boolean =
    ordinal != null && ordinal.asInstanceOf[Option[Any]].forall {
      case i: Int => i >= 0
      case _      => false
    }

  def stableId(
      entityId: String,
      sourceVersion: String,
      documentType: DocumentType,
      ordinal: Option[Int],
      textHash: String
  ): String =
    require(validEntity(documentType, entityId), "entity ID must match document type")
    require(
      sourceVersion != null && sourceVersion.trim.nonEmpty &&
        ExportHashFields.valid(sourceVersion),
      "source version must be valid UTF-16 without U+001F"
    )
    require(validOrdinal(ordinal), "ordinal must be a non-negative integer when present")
    require(
      textHash != null && IdHash.TextHashPattern.matches(textHash),
      "text hash must be SHA-256"
    )
    StableIds.chunkId(entityId, sourceVersion, documentType, ordinal, textHash)

/** Manifest identity is the producing run plus its destination and artifact URI. */
final case class LoadManifest(
    runId: String,
    destination: String,
    artifactUri: String,
    contentHash: String,
    recordCount: Long,
    sourcePointers: Vector[String],
    provenance: Provenance
) derives ReadWriter

object LoadManifest:
  given RecordCodec[LoadManifest] = RecordCodec("LoadManifest", 1, RecordCodec.V1)
  given Validator[LoadManifest] = ExportValidators.loadManifest
