package scholarchain.rag.runtime

import java.nio.charset.StandardCharsets.UTF_8
import scala.util.control.NonFatal

import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.{QueryPlan, VerificationStatus}
import scholarchain.core.validation.Validator
import scholarchain.core.wire.StrictJson.{ReadWriter, read as readJson, write}
import scholarchain.storage.dynamodb.{DynamoStore, StoredItem, TableKey, WriteResult}

enum QueryStage derives ReadWriter:
  case Planning, Identity, Metrics, Paths, Communities, Semantic, Evidence, Synthesis, Verification

enum StageStatus derives ReadWriter:
  case Completed, Empty, Abstained, Skipped, InvalidRequest, Unsupported, InvalidData, Unavailable

final case class StageObservation(
    stage: QueryStage,
    status: StageStatus,
    latencyMillis: Long,
    resultCount: Int
) derives ReadWriter

enum AbstentionReason derives ReadWriter:
  case IdentityUnresolved, ScopeUnavailable, RequiredEvidenceMissing, SynthesisUnavailable

/** rankedPair means the endpoints are the first two canonical rows of the primary ranking. */
final case class QueryPathEndpoints(fromId: String, toId: Option[String], rankedPair: Boolean)
    derives ReadWriter

/** The audit retains typed linkage and counters. No passage, model output, or exception text. */
final case class QueryAudit(
    schemaVersion: Int,
    plan: QueryPlan,
    resolvedResearcherIds: Vector[String],
    pathEndpoints: Vector[QueryPathEndpoints],
    bundleId: Option[String],
    evidenceIds: Vector[String],
    citedEvidenceIds: Vector[String],
    metricVersions: Vector[String],
    graphRunId: Option[String],
    embeddingModelVersions: Vector[String],
    promptVersion: String,
    synthesisSchemaVersion: String,
    modelVersion: Option[String],
    modelAttempts: Int,
    inputTokens: Option[Int],
    outputTokens: Option[Int],
    latencyMillis: Long,
    stages: Vector[StageObservation],
    verification: VerificationStatus,
    claimStatuses: Vector[VerificationStatus],
    abstention: Option[AbstentionReason],
    answerHash: String
) derives ReadWriter

trait QueryAuditWriter:
  def persist(record: QueryAudit): Either[QueryIssue, Unit]

  private[runtime] def persisted(record: QueryAudit): Either[QueryIssue, QueryAudit] =
    persist(record).map(_ => record)

/** Reuses the QuerySession table and its immutable conditional-create operation. */
final class DynamoQueryAuditWriter(store: DynamoStore) extends QueryAuditWriter:
  override def persist(record: QueryAudit): Either[QueryIssue, Unit] =
    persisted(record).map(_ => ())

  override private[runtime] def persisted(record: QueryAudit): Either[QueryIssue, QueryAudit] =
    if !valid(record) then Left(QueryIssue.InvalidData("invalid query audit record"))
    else
      try
        val payload = write(record)
        if payload.getBytes(UTF_8).length > 300000 then
          Left(QueryIssue.InvalidData("query audit record exceeds storage limit"))
        else
          val item = StoredItem(key(record.plan.queryId), payload, 1L, None)
          store.create(item) match
            case WriteResult.Written | WriteResult.Replayed => Right(record)
            case WriteResult.Conflict                       =>
              read(record.plan.queryId).flatMap {
                case Some(existing) if derivation(existing) == derivation(record) => Right(existing)
                case _ => Left(QueryIssue.InvalidData("query audit already exists"))
              }
      catch case NonFatal(_) => Left(QueryIssue.Unavailable("query audit write failed"))

  private def derivation(record: QueryAudit): QueryAudit =
    record.copy(
      latencyMillis = 0L,
      stages = record.stages.map(_.copy(latencyMillis = 0L)),
      modelAttempts = 0,
      inputTokens = None,
      outputTokens = None
    )

  def read(queryId: String): Either[QueryIssue, Option[QueryAudit]] =
    if !StableIds.isQueryId(queryId) then Left(QueryIssue.InvalidRequest("invalid query audit id"))
    else
      val stored =
        try Right(store.read(key(queryId)))
        catch case NonFatal(_) => Left(QueryIssue.Unavailable("query audit read failed"))
      stored.flatMap {
        case None      => Right(None)
        case Some(row) =>
          try
            require(row.key == key(queryId) && row.revision == 1L && row.expiresAt.isEmpty)
            require(row.payload.length <= 300000 && row.payload.getBytes(UTF_8).length <= 300000)
            val record = readJson[QueryAudit](row.payload)
            require(record.plan.queryId == queryId && valid(record))
            Right(Some(record))
          catch case NonFatal(_) => Left(QueryIssue.InvalidData("stored query audit is invalid"))
      }

  private def key(queryId: String): TableKey = TableKey.querySession(queryId, "audit-v1")

  private def valid(record: QueryAudit): Boolean =
    record.schemaVersion == 1 &&
      Validator.queryPlan.validate(record.plan).isEmpty &&
      QueryBounds.researcherIds(record.resolvedResearcherIds) &&
      record.pathEndpoints.size <= QueryBounds.MaxSeeds + 1 &&
      record.pathEndpoints.forall { endpoints =>
        StableIds.isResearcherId(endpoints.fromId) &&
        endpoints.toId.forall(id => StableIds.isResearcherId(id) && id != endpoints.fromId) &&
        (!endpoints.rankedPair || endpoints.toId.nonEmpty)
      } &&
      record.bundleId.forall(id =>
        StableIds.isBundleId(id) &&
          id == StableIds.evidenceBundleId(record.plan.queryId, record.evidenceIds)
      ) &&
      (record.bundleId.nonEmpty || record.evidenceIds.isEmpty) &&
      record.evidenceIds.forall(StableIds.isEvidenceId) &&
      record.evidenceIds.distinct == record.evidenceIds &&
      record.citedEvidenceIds.distinct == record.citedEvidenceIds &&
      record.citedEvidenceIds.forall(record.evidenceIds.toSet.contains) &&
      record.graphRunId.forall(StableIds.isRunId) &&
      (record.graphRunId.nonEmpty == record.metricVersions.nonEmpty) &&
      record.metricVersions.distinct == record.metricVersions &&
      record.metricVersions.forall(QueryBounds.label) &&
      record.embeddingModelVersions.distinct == record.embeddingModelVersions &&
      record.embeddingModelVersions.forall(value => QueryBounds.text(value, 1024)) &&
      record.promptVersion == SynthesisAssets.PromptVersion &&
      record.synthesisSchemaVersion == SynthesisAssets.SchemaVersion &&
      record.modelVersion.forall(QueryBounds.label) &&
      record.modelAttempts >= 0 && record.modelAttempts <= 3 &&
      record.modelVersion.nonEmpty == (record.modelAttempts > 0) &&
      Vector(record.inputTokens, record.outputTokens).flatten.forall(_ >= 0) &&
      record.latencyMillis >= 0 && record.stages.map(_.stage).distinct.size == record.stages.size &&
      record.stages.forall(s => s.latencyMillis >= 0 && s.resultCount >= 0) &&
      record.claimStatuses.size <= 32 && IdHash.TextHashPattern.matches(record.answerHash)
