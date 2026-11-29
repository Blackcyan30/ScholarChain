package scholarchain.services.runtime

import java.time.Clock
import scholarchain.core.ids.StableIds
import scholarchain.core.model.{EvidenceBundle, Provenance, SourceType}
import scholarchain.rag.runtime.{
  QueryAnalysis as RagAnalysis,
  QueryConstraints as RagConstraints,
  QueryIssue,
  QueryOutcome,
  QueryOutput as RagOutput,
  QueryRequest as RagRequest,
  QueryRetrieval as RagRetrieval,
  QueryWorkflow,
  StageStatus
}
import scholarchain.services.http.ApiError
import scholarchain.services.query.{QueryExecutionInput, QueryExecutionResult, QueryRetrievalMode}
import scholarchain.services.read.{
  AuditStage,
  AuditedQueryExecution,
  AuditedQueryResult,
  QueryAudit
}

private[runtime] final case class QueryTenant(
    graph: TenantGraph,
    graphOnly: QueryWorkflow,
    fused: QueryWorkflow
)

/** Translating the REST request and publishing its typed artifacts does not alter RAG results. */
private[runtime] final class ProductionQuery(
    tenants: Map[String, QueryTenant],
    clock: Clock = Clock.systemUTC()
) extends AuditedQueryExecution:
  override def execute(input: QueryExecutionInput): Either[ApiError, AuditedQueryResult] =
    val mode = input.request.retrieval.mode
    for
      _ <- withinDeadline(input)
      tenant <- tenants.get(input.context.caller.tenant).toRight(ApiError.Forbidden)
      graph = tenant.graph
      provenance = Provenance(
        SourceType.ScholarChain,
        Vector(graph.views.default.runId),
        Some(graph.snapshotId),
        graph.views.default.runId,
        Some("service-query-v1"),
        None
      )
      request = toRagRequest(input)
      result <- mode match
        case QueryRetrievalMode.GraphOnly =>
          tenant.graphOnly.run(request, provenance).left.map(mapQueryIssue)
        case QueryRetrievalMode.Fused =>
          tenant.fused.run(request, provenance).left.map(mapQueryIssue)
        case QueryRetrievalMode.VectorOnly =>
          tenant.fused.runSemanticOnly(request, provenance).left.map(mapQueryIssue)
        case QueryRetrievalMode.Hybrid => Left(ApiError.UnsupportedRetrievalMode)
      _ <- withinDeadline(input)
    yield adapt(result, mode, provenance)

  private def withinDeadline(input: QueryExecutionInput): Either[ApiError, Unit] =
    Either.cond(
      !Thread.currentThread().isInterrupted && clock.instant().isBefore(input.deadline),
      (),
      ApiError.Timeout
    )

  private def toRagRequest(input: QueryExecutionInput): RagRequest =
    val request = input.request
    val cons = request.constraints
    val analysis = request.analysis
    val retrieval = request.retrieval
    val output = request.output
    RagRequest(
      input.queryId,
      request.question,
      RagConstraints(cons.yearFrom, cons.yearTo, cons.topics, cons.institutions, cons.venues),
      RagAnalysis(
        analysis.rankingMetric,
        analysis.includeTeamSize,
        analysis.includeBridgeMetrics,
        analysis.includeCommunities,
        analysis.includePaths
      ),
      RagRetrieval(retrieval.graphLimit, retrieval.vectorLimit, retrieval.maxPathDepth),
      RagOutput(output.includeEvidence, output.includeScores, output.includeUncertainty)
    )

  private def adapt(
      outcome: QueryOutcome,
      mode: QueryRetrievalMode,
      provenance: Provenance
  ): AuditedQueryResult =
    val audit = outcome.audit
    val result = outcome.response
    val bundle = outcome.evidence
      .map(_.bundle)
      .getOrElse(
        EvidenceBundle(
          StableIds.evidenceBundleId(result.queryId, Vector.empty),
          result.queryId,
          Vector.empty,
          provenance
        )
      )
    val stages = audit.stages.filter(_.status != StageStatus.Skipped).map { observation =>
      val retries = if observation.stage == scholarchain.rag.runtime.QueryStage.Synthesis then
        (audit.modelAttempts - 1).max(0)
      else 0
      AuditStage(observation.stage.toString, observation.latencyMillis, retries)
    }
    val indexes =
      outcome.evidence.toVector.flatMap(_.descriptive.flatMap(_.observations.map(_.index))).distinct
    val models = audit.modelVersion.map("answer" -> _).toMap ++
      audit.embeddingModelVersions.zipWithIndex.map((version, ordinal) =>
        s"embedding-$ordinal" -> version
      )
    val publicAudit = QueryAudit(
      audit.plan,
      stages,
      indexes = indexes,
      promptVersions =
        Map("answer" -> audit.promptVersion, "answerSchema" -> audit.synthesisSchemaVersion),
      modelVersions = models,
      metadataFilters = audit.graphRunId.map("runId" -> _).toMap,
      retrievalModes = Vector(mode)
    )
    AuditedQueryResult(QueryExecutionResult(result), bundle, publicAudit)

  private def mapQueryIssue(issue: QueryIssue): ApiError = issue match
    case QueryIssue.InvalidRequest(_) => ApiError.InvalidRequest
    case QueryIssue.Unsupported(_)    => ApiError.UnsupportedConstraint
    case QueryIssue.InvalidData(_)    => ApiError.DownstreamFailure
    case QueryIssue.Unavailable(_)    => ApiError.Unavailable
