package scholarchain.core.model

import java.time.Instant
import java.time.format.DateTimeParseException

import scholarchain.core.wire.StrictJson.{ReadWriter, readwriter}

/** Wire form of an Instant: ISO-8601 UTC with a `Z` suffix, for example `2026-09-14T18:00:00Z`. */
object InstantWire:
  given ReadWriter[Instant] = readwriter[String].bimap[Instant](
    _.toString,
    s =>
      try Instant.parse(s)
      catch
        case e: DateTimeParseException =>
          throw new IllegalArgumentException(s"invalid ISO-8601 instant '$s'", e)
  )

import InstantWire.given

/** Where a record came from: the source dataset record(s), the pipeline run, and the policy or
  * prompt version that produced it. Every record carries one.
  *
  * @param sourceType
  *   dataset or system that produced the record; SCHOLARCHAIN for derived records
  * @param sourceRecordIds
  *   non-empty; for an external dataset, the native normal-form record keys; for a derived record,
  *   the stable IDs of its inputs (or one stable pointer to them, such as a coauthor edge ID)
  * @param snapshotId
  *   `snapshot:<datasetId>:<label>`; required for external datasets, None for SCHOLARCHAIN (the run
  *   manifest lists the input snapshots)
  * @param runId
  *   the run that produced the record
  * @param policyVersion
  *   parser, linkage, graph or retrieval policy version
  * @param promptVersion
  *   LLM prompt version when an LLM took part; at least one of the two versions is present
  */
final case class Provenance(
    sourceType: SourceType,
    sourceRecordIds: Vector[String],
    snapshotId: Option[String],
    runId: String,
    policyVersion: Option[String],
    promptVersion: Option[String]
) derives ReadWriter

/** One author slot of one source work record. position is 0-based in source order. External IDs are
  * in their [[scholarchain.core.ids.ExternalIds]] normal forms.
  */
final case class AuthorMention(
    mentionId: String,
    workId: String,
    position: Int,
    rawName: String,
    normalizedName: String,
    orcid: Option[String],
    dblpPersonKey: Option[String],
    openAlexAuthorId: Option[String],
    institutionIds: Vector[String],
    provenance: Provenance
) derives ReadWriter

/** One publication as parsed from one source. normalizedTitle is Normalization.title(title). */
final case class WorkRecord(
    workId: String,
    source: SourceType,
    sourceRecordId: String,
    title: String,
    normalizedTitle: String,
    year: Option[Int],
    venueId: Option[String],
    doi: Option[String],
    arxivId: Option[String],
    authors: Vector[AuthorMention],
    abstractTextRef: Option[String],
    provenance: Provenance
) derives ReadWriter

/** A resolved researcher identity (an entity-resolution cluster). The identity policy version is
  * provenance.policyVersion.
  */
final case class CanonicalResearcher(
    researcherId: String,
    displayName: String,
    normalizedName: String,
    orcid: Option[String],
    dblpPersonKeys: Vector[String],
    openAlexAuthorIds: Vector[String],
    mentionIds: Vector[String],
    institutionIds: Vector[String],
    provenance: Provenance
) derives ReadWriter

/** A resolved researcher authored a work through one mention (the AUTHORED relationship). */
final case class AuthorshipRecord(
    researcherId: String,
    workId: String,
    mentionId: String,
    position: Int,
    year: Option[Int],
    matchConfidence: Double,
    provenance: Provenance
) derives ReadWriter

/** The distinct resolved researchers of one work, in author order. teamSize == researcherIds.size.
  * Schema v2 (v1 kept mention IDs and positions only in provenance). mentionIds and positions are
  * parallel to researcherIds: element i is the first mention of researcherIds(i) on the work and
  * its zero based AuthorMention.position; positions strictly ascend (author order).
  */
final case class PublicationTeam(
    workId: String,
    year: Option[Int],
    researcherIds: Vector[String],
    mentionIds: Vector[String],
    positions: Vector[Int],
    teamSize: Int,
    provenance: Provenance
) derives ReadWriter

/** One coauthorship occurrence: two distinct researchers on one work, canonical pair order
  * (researcherA < researcherB). Schema v2 (v1 had no mention or position). mentionIdA and positionA
  * are the author mention of researcherA on the work, likewise B; they follow their researcher when
  * the pair is ordered, never the author order. The two mentions are distinct and, being on one
  * work, so are the positions (zero based, as AuthorMention.position).
  */
final case class CoauthorPairCandidate(
    researcherA: String,
    researcherB: String,
    workId: String,
    year: Option[Int],
    mentionIdA: String,
    positionA: Int,
    mentionIdB: String,
    positionB: Int,
    provenance: Provenance
) derives ReadWriter

/** The consolidated undirected collaboration of a canonical researcher pair inside a graph window.
  * edgeId = StableIds.coauthorEdgeId(researcherA, researcherB, window, provenance.policyVersion).
  */
final case class CoauthorEdge(
    edgeId: String,
    researcherA: String,
    researcherB: String,
    jointPublicationCount: Long,
    firstCollaborationYear: Int,
    lastCollaborationYear: Int,
    representativeWorkIds: Vector[String],
    windowStartYear: Int,
    windowEndYear: Int,
    provenance: Provenance
) derives ReadWriter

/** Spark-computed collaboration measures of one researcher inside one time window. */
final case class ResearcherMetrics(
    researcherId: String,
    publicationCount: Long,
    distinctCoauthorCount: Long,
    totalCoauthorOccurrences: Long,
    averageCoauthorsPerPaper: Double,
    maximumCoauthorsOnOnePaper: Long,
    maximumTeamWorkIds: Vector[String],
    weightedDegree: Double,
    componentId: String,
    componentSize: Long,
    communityId: Option[String],
    bridgeScore: Option[Double],
    coreness: Option[Int],
    windowStartYear: Int,
    windowEndYear: Int,
    provenance: Provenance
) derives ReadWriter

final case class Venue(
    venueId: String,
    name: String,
    acronym: Option[String],
    provenance: Provenance
) derives ReadWriter

/** countryCode is ISO 3166-1 alpha-2, uppercase. */
final case class Institution(
    institutionId: String,
    name: String,
    rorId: Option[String],
    countryCode: Option[String],
    provenance: Provenance
) derives ReadWriter

final case class Topic(
    topicId: String,
    label: String,
    normalizedLabel: String,
    parentTopicId: Option[String],
    provenance: Provenance
) derives ReadWriter

/** One entity-linkage decision. sourceId is the source record's stable ID, targetId the candidate
  * target's stable ID. The run ID and policy version are provenance.runId and
  * provenance.policyVersion; promptVersion and modelId are present when an LLM adjudicated.
  */
final case class MatchDecision(
    sourceId: String,
    targetId: String,
    features: Map[String, Double],
    rulesFired: Vector[String],
    decision: MatchOutcome,
    confidence: Double,
    reasonCodes: Vector[String],
    modelId: Option[String],
    decidedAt: Instant,
    provenance: Provenance
) derives ReadWriter

final case class GraphNode(
    nodeId: String,
    nodeClass: NodeClass,
    label: String,
    properties: Map[String, String],
    provenance: Provenance
) derives ReadWriter

/** One graph edge. For COAUTHORED_WITH, (fromId, toId) is the canonical pair and properties hold
  * jointPublicationCount, firstCollaborationYear, lastCollaborationYear and coauthorEdgeId (the
  * stable pointer to the supporting work IDs). edgeId = StableIds.graphEdgeId(edgeType, fromId,
  * toId, provenance.policyVersion, provenance.sourceRecordIds).
  */
final case class GraphEdge(
    edgeId: String,
    fromId: String,
    edgeType: EdgeClass,
    toId: String,
    properties: Map[String, String],
    provenance: Provenance
) derives ReadWriter

/** One piece of evidence. evidenceId = StableIds.evidenceId(evidenceType, workId, sourceUri,
  * chunkId, graphPath). subjectIds are the stable IDs the evidence is about.
  */
final case class EvidenceItem(
    evidenceId: String,
    evidenceType: EvidenceType,
    workId: Option[String],
    subjectIds: Vector[String],
    sourceUri: String,
    chunkId: Option[String],
    graphPath: Option[Vector[String]],
    score: Double,
    text: Option[String],
    provenance: Provenance
) derives ReadWriter

/** The machine-readable evidence retrieved for one query. bundleId =
  * StableIds.evidenceBundleId(queryId, items.map(_.evidenceId)).
  */
final case class EvidenceBundle(
    bundleId: String,
    queryId: String,
    items: Vector[EvidenceItem],
    provenance: Provenance
) derives ReadWriter

/** The allowlisted plan for one query. The window is both years or neither. */
final case class QueryPlan(
    queryId: String,
    question: String,
    operations: Vector[QueryOperation],
    seedEntityIds: Vector[String],
    rankingMetric: Option[CollaborationMetric],
    windowStartYear: Option[Int],
    windowEndYear: Option[Int],
    parameters: Map[String, String],
    provenance: Provenance
) derives ReadWriter

final case class AnswerClaim(
    claimId: String,
    text: String,
    evidenceIds: Vector[String],
    verificationStatus: VerificationStatus,
    uncertainty: Option[String],
    provenance: Provenance
) derives ReadWriter

/** The answer to one query. Every claim's evidence IDs are among evidenceIds. An abstaining answer
  * has abstained = true and an uncertainty explanation.
  */
final case class AnswerResponse(
    queryId: String,
    answer: String,
    claims: Vector[AnswerClaim],
    evidenceIds: Vector[String],
    abstained: Boolean,
    uncertainty: Option[String],
    provenance: Provenance
) derives ReadWriter

/** The immutable manifest a run ID is derived from and stored with. runId = StableIds.runId(all
  * other fields). configDigest is IdHash.textHash of the resolved configuration's canonical text.
  * It is the provenance anchor of every record a run writes, so it carries no Provenance itself.
  */
final case class RunManifest(
    runId: String,
    jobName: String,
    codeVersion: String,
    configVersion: Int,
    configDigest: String,
    attempt: Int,
    inputSnapshotIds: Vector[String],
    inputRunIds: Vector[String],
    parameters: Map[String, String]
) derives ReadWriter
