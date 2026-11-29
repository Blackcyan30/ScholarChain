package scholarchain.rag.runtime

import java.util.Locale

import scala.util.control.NonFatal

import scholarchain.core.ids.IdHash
import scholarchain.core.model.*
import scholarchain.rag.semantic.YearWindow

/** Exact view allowlist supplied by runtime composition. Never derive a view from user data. */
final case class ApprovedGraphViews(
    default: GraphScope,
    additional: Vector[GraphScope] = Vector.empty
):
  private val all = default +: additional
  require(all.size <= 64 && all.forall(_.valid))
  require(all.map(_.window).distinct.size == all.size)
  require(
    all.forall(view => view.runId == default.runId && view.metricVersion == default.metricVersion)
  )

  private[runtime] def select(plan: PlannedQuery): Option[Vector[GraphScope]] =
    val first = plan.constraints.yearFrom
      .zip(plan.constraints.yearTo)
      .map((start, end) => YearWindow(start, end))
      .getOrElse(default.window)
    val windows = first +: plan.constraints.comparisonWindow.toVector
    val selected = windows.flatMap(window => all.find(_.window == window))
    Option.when(selected.size == windows.size)(selected)

final case class QueryOutcome(
    response: AnswerResponse,
    identity: Option[IdentityResolution],
    evidence: Option[RuntimeEvidenceBundle],
    audit: QueryAudit
)

final class QueryWorkflow(
    planner: QueryPlanner,
    resolver: ResearcherResolver,
    metrics: CollaborationMetrics,
    paths: PathFinder,
    communities: CommunityAnalyst,
    semantic: Option[WorkflowSemantic],
    evidenceBuilder: EvidenceBuilder,
    synthesis: AnswerSynthesisAgent,
    auditWriter: QueryAuditWriter,
    graphViews: ApprovedGraphViews,
    pathTimeoutMillis: Int = 1000,
    nanoTime: () => Long = () => System.nanoTime()
):
  import AbstentionReason.*
  import CollaborationMetric.*
  import QueryOperation.*

  require(pathTimeoutMillis >= 1 && pathTimeoutMillis <= PathFinder.MaxTimeoutMillis)

  def run(request: QueryRequest, provenance: Provenance): Either[QueryIssue, QueryOutcome] =
    plan(request, provenance)(_.run())

  /** Retrieve and cite descriptive context without resolving names or reading graph facts. */
  def runSemanticOnly(
      request: QueryRequest,
      provenance: Provenance
  ): Either[QueryIssue, QueryOutcome] =
    plan(request, provenance)(_.runSemanticOnly())

  private def plan(request: QueryRequest, provenance: Provenance)(
      execute: Execution => Either[QueryIssue, QueryOutcome]
  ): Either[QueryIssue, QueryOutcome] =
    val started = nanoTime()
    val stages = new Observations
    stages.observe(QueryStage.Planning, planner.plan(request, provenance))(_ => 1).flatMap { plan =>
      execute(new Execution(plan, request.analysis, provenance, started, stages))
    }

  private final class Execution(
      planned: PlannedQuery,
      analysis: QueryAnalysis,
      provenance: Provenance,
      started: Long,
      observations: Observations
  ):
    private val operations = planned.plan.operations.toSet
    private val filters = planned.constraints.filters
    private val limit = planned.retrieval.graphLimit
    private var identity: Option[IdentityResolution] = None
    private var resolved = Vector.empty[String]
    private var graphScopes = Vector.empty[GraphScope]
    private var semanticResults = Vector.empty[SemanticContextResult]
    private var evidence: Option[RuntimeEvidenceBundle] = None
    private var synthesized: Option[SynthesisResult] = None
    private var verification = VerificationResult(Vector.empty, Vector.empty, Vector.empty)
    private var pathEndpoints = Vector.empty[QueryPathEndpoints]
    private var optionalPathMissing = false
    private var partialRanking = false
    private var incompleteComparisons = Vector.empty[String]

    private val supplementalRankings = Vector(
      MaximumTeamSize -> MaximumCoauthorsOnOnePaper,
      BridgeRanking -> BridgeScore
    ).filter(pair => operations.contains(pair._1))
    private val cohortMetrics = supplementalRankings.collect {
      case (operation, metric) if planned.primaryCohortOperations.contains(operation) => metric
    }

    def run(): Either[QueryIssue, QueryOutcome] =
      if planned.researcherSeeds.nonEmpty then
        identity = observations
          .observe(
            QueryStage.Identity,
            resolver.resolve(planned.researcherSeeds)
          )(_.seeds.flatMap(_.candidates).size)
          .toOption
        val ids = identity.flatMap(_.resolvedIds)
        if ids.isEmpty then
          observations.updateCompleted(QueryStage.Identity, StageStatus.Abstained)
          return finish(Some(IdentityUnresolved))
        // Two separate names can resolve to the same canonical researcher.
        resolved = ids.get.distinct
      graphViews.select(planned) match
        case None        => finish(Some(ScopeUnavailable))
        case Some(views) => retrieve(views)

    def runSemanticOnly(): Either[QueryIssue, QueryOutcome] =
      val descriptiveOperations = Set(SemanticExplanation, TopicFilter, InstitutionFilter)
      if !operations.contains(SemanticExplanation) || !operations.subsetOf(descriptiveOperations)
      then
        finish(
          Some(RequiredEvidenceMissing),
          Some("The vector-only mode cannot verify the exact graph or identity facts requested.")
        )
      else
        graphViews.select(planned) match
          case None        => finish(Some(ScopeUnavailable))
          case Some(views) =>
            val windows = views.map(_.window)
            semanticResults = observations
              .observe(
                QueryStage.Semantic,
                semantic
                  .toRight(QueryIssue.Unsupported("semantic retrieval is unavailable"))
                  .flatMap(_.retrieveOnly(planned, windows))
                  .flatMap(results => validateSemanticResults(windows, results))
              )(_.map(_.passages.size).sum)
              .getOrElse(Vector.empty)
            buildEvidence(EvidenceInputs(semantic = semanticResults)) match
              case Some(bundle) =>
                answer(
                  bundle,
                  Vector.empty,
                  None,
                  Vector.empty,
                  Vector.empty,
                  descriptiveRequired = true
                )
              case None => finish(Some(RequiredEvidenceMissing))

    private def retrieve(views: Vector[GraphScope]): Either[QueryIssue, QueryOutcome] =
      val primary = views.head
      val primaryRanking = planned.plan.rankingMetric
        .filter(_ => operations.contains(ResearcherRanking))
        .map(metric => MetricSelection(primary, filters, resolved, Some(metric), limit))
      val metricSelections = selectMetrics(primary, views, primaryRanking)
      val needsCommunity = operations.contains(CommunityComparison)
      if metricSelections.nonEmpty || cohortMetrics.nonEmpty ||
        operations.exists(Set(DirectCoauthors, ShortestPath)) ||
        needsCommunity
      then graphScopes = if operations.contains(TemporalComparison) then views else Vector(primary)
      val metricResults = observations.when(
        QueryStage.Metrics,
        metricSelections.nonEmpty || cohortMetrics.nonEmpty,
        retrieveMetrics(primary, primaryRanking, metricSelections)
      )(_.map(_.records.size).sum)
      val metricRows = metricResults.getOrElse(Vector.empty)
      val primaryRows = metricRows.find(result => primaryRanking.contains(result.selection))
      val fromRanking = analysis.includePaths && operations.contains(ShortestPath) &&
        planned.researcherSeeds.isEmpty && metricSelections.exists(_.rankingMetric.nonEmpty)
      val rankedEndpoints = primaryRows
        .orElse(
          metricRows.find(result =>
            result.scope == primary && result.selection.rankingMetric.nonEmpty
          )
        )
        .map(_.records.take(2).map(_.researcherId))
        .getOrElse(Vector.empty)
      val requiredPaths = selectPaths(primary, resolved)
      val optionalPaths =
        if fromRanking then selectPaths(primary, rankedEndpoints) else Vector.empty
      pathEndpoints = requiredPaths.map(s => QueryPathEndpoints(s.fromId, s.toId, false)) ++
        optionalPaths.map(s => QueryPathEndpoints(s.fromId, s.toId, true))
      val pathResults = observations.when(
        QueryStage.Paths,
        requiredPaths.nonEmpty || optionalPaths.nonEmpty,
        traverse(requiredPaths)(paths.retrieve).flatMap { required =>
          traverse(optionalPaths)(paths.retrieve) match
            case Right(optional) =>
              optionalPathMissing = fromRanking && optional.forall(_.paths.isEmpty)
              Right(required ++ optional)
            case Left(issue) =>
              optionalPathMissing = true
              if required.nonEmpty then Right(required) else Left(issue)
        }
      )(_.map(_.paths.size).sum)
      optionalPathMissing ||= fromRanking && optionalPaths.isEmpty
      val bridgeSeeds = metricResults.toOption.toVector.flatten
        .filter(_.selection.rankingMetric.contains(BridgeScore))
        .flatMap(_.records.map(_.researcherId))
        .distinct
        .take(QueryBounds.MaxSeeds)
      val communitySeeds = if resolved.nonEmpty then resolved else bridgeSeeds
      val communityResults = observations.when(
        QueryStage.Communities,
        needsCommunity,
        communities
          .retrieve(CommunitySelection(primary, filters, communitySeeds, limit = limit))
          .map(Vector(_))
      )(results =>
        results
          .map(r =>
            r.records.memberships.size + r.records.sizes.size + r.records.crossEdges.size +
              r.records.bridgeMetrics.size
          )
          .sum
      )
      val pathRows = pathResults.getOrElse(Vector.empty)
      val communityRows = communityResults.getOrElse(Vector.empty)
      val descriptiveRequired = operations.contains(SemanticExplanation)
      semanticResults = observations
        .when(
          QueryStage.Semantic,
          semantic.nonEmpty || descriptiveRequired,
          semantic
            .toRight(QueryIssue.Unsupported("semantic retrieval is unavailable"))
            .flatMap(
              _.retrieve(
                planned,
                views.map(_.window),
                resolved,
                metricRows,
                pathRows,
                communityRows
              )
            )
            .flatMap(results => validateSemanticResults(views.map(_.window), results))
        )(_.map(_.passages.size).sum)
        .getOrElse(Vector.empty)
      val missingPaths = (operations.contains(DirectCoauthors) && resolved.isEmpty) ||
        (operations.contains(ShortestPath) && !fromRanking && resolved.size != 2)
      val failedRequiredStage =
        metricResults.isLeft || (requiredPaths.nonEmpty && pathResults.isLeft) ||
          communityResults.isLeft || missingPaths
      buildEvidence(
        EvidenceInputs(identity, metricRows, communityRows, pathRows, semanticResults)
      ) match
        case Some(bundle) if !failedRequiredStage =>
          answer(
            bundle,
            metricRows,
            primaryRows,
            pathRows.filter(r => requiredPaths.contains(r.selection)),
            communitySeeds,
            descriptiveRequired
          )
        case _ => finish(Some(RequiredEvidenceMissing))

    private def buildEvidence(inputs: EvidenceInputs): Option[RuntimeEvidenceBundle] =
      evidence = observations
        .observe(
          QueryStage.Evidence,
          evidenceBuilder.build(planned.plan.queryId, provenance, inputs)
        )(_.bundle.items.size)
        .toOption
      evidence

    private def selectMetrics(
        primary: GraphScope,
        views: Vector[GraphScope],
        primaryRanking: Option[MetricSelection]
    ): Vector[MetricSelection] =
      val ranking = supplementalRankings.collect {
        case (operation, metric) if !planned.primaryCohortOperations.contains(operation) => metric
      }
      val needsLookup = operations.contains(ComponentLookup) ||
        (resolved.nonEmpty && operations == Set(ResolveResearcher))
      val temporal = Option.when(operations.contains(TemporalComparison))(
        planned.plan.rankingMetric.getOrElse(DistinctCoauthorCount)
      )
      val requests = ranking.map(metric => primary -> Some(metric)) ++
        Option.when(needsLookup)(primary -> None).toVector ++
        temporal.toVector.flatMap(metric => views.map(_ -> Some(metric)))
      (primaryRanking.toVector ++ requests.map((scope, metric) =>
        MetricSelection(scope, filters, resolved, metric, limit)
      )).distinct

    private def retrieveMetrics(
        scope: GraphScope,
        primary: Option[MetricSelection],
        independent: Vector[MetricSelection]
    ): Either[QueryIssue, Vector[MetricsResult]] =
      traverse(independent)(metrics.retrieve).flatMap { results =>
        if cohortMetrics.isEmpty then Right(results)
        else
          val cohort = results
            .find(result => primary.contains(result.selection))
            .toVector
            .flatMap(result => requestedRankingRows(result).map(_.researcherId))
          if cohort.isEmpty then Left(QueryIssue.InvalidData("primary ranking supplied no cohort"))
          else
            val selections = cohortMetrics.map(metric =>
              MetricSelection(scope, filters, cohort, Some(metric), limit)
            )
            traverse(selections)(metrics.retrieve).map(results ++ _)
      }

    // An explicit top-one request already limits the read to one row. A singular
    // superlative can have several known leaders within the bounded read.
    private def singularSuperlative(result: MetricsResult): Boolean =
      planned.requestedRankCount.contains(1) && result.selection.limit > 1

    private def requestedRankingRows(result: MetricsResult): Vector[ResearcherMetrics] =
      if singularSuperlative(result) then
        result.selection.rankingMetric.toVector.flatMap(leadingRows(result.records, _))
      else result.records.take(planned.requestedRankCount.getOrElse(result.records.size))

    private def leadingRows(
        rows: Vector[ResearcherMetrics],
        metric: CollaborationMetric
    ): Vector[ResearcherMetrics] =
      rows.headOption.flatMap(CollaborationMetrics.score(_, metric)) match
        case Some(top) => rows.takeWhile(CollaborationMetrics.score(_, metric).contains(top))
        case None      => Vector.empty

    private def selectPaths(scope: GraphScope, subjects: Vector[String]): Vector[PathSelection] =
      val depth = planned.retrieval.maxPathDepth
      val direct = Option
        .when(operations.contains(DirectCoauthors)) {
          resolved.map(id => PathSelection(scope, id, None, 1, limit, pathTimeoutMillis, filters))
        }
        .toVector
        .flatten
      val shortest = Option.when(operations.contains(ShortestPath) && subjects.size == 2) {
        PathSelection(
          scope,
          subjects.head,
          Some(subjects.last),
          depth,
          limit,
          pathTimeoutMillis,
          filters
        )
      }
      direct ++ shortest

    private def validateSemanticResults(
        windows: Vector[YearWindow],
        results: Vector[SemanticContextResult]
    ): Either[QueryIssue, Vector[SemanticContextResult]] =
      val allowed = windows.map(w => (w.start, w.end)).toSet
      val passages = results.flatMap(_.passages)
      Either.cond(
        results.size <= 12 && passages.size <= planned.retrieval.vectorLimit &&
          passages.forall { scored =>
            val p = scored.passage
            allowed.contains((p.windowStartYear, p.windowEndYear))
          },
        results,
        QueryIssue.InvalidData("semantic context exceeds the planned scope")
      )

    private def answer(
        bundle: RuntimeEvidenceBundle,
        metricRows: Vector[MetricsResult],
        primaryRows: Option[MetricsResult],
        pathRows: Vector[PathsResult],
        communitySeeds: Vector[String],
        descriptiveRequired: Boolean
    ): Either[QueryIssue, QueryOutcome] =
      def scoped(field: ClaimField, subjects: Vector[String], scope: GraphScope)(
          claim: ClaimProposal
      ) =
        claim.field == field && claim.subjects == subjects && claim.scope.contains(scope)
      def missingComparisonValues(result: MetricsResult): Boolean =
        result.missingResearcherIds.nonEmpty || result.missingRankingValues.nonEmpty ||
          result.unscoredCount.exists(_ > 0L)
      def metricName(metric: CollaborationMetric): String =
        metric.wire.toLowerCase(Locale.ROOT).replace('_', ' ')

      val namedTemporalComparison = operations.contains(TemporalComparison) && resolved.nonEmpty
      val rankings = metricRows.flatMap { result =>
        val rows = if primaryRows.contains(result) && !namedTemporalComparison then
          requestedRankingRows(result)
        else result.records
        result.selection.rankingMetric.map(metric => (result, metric, rows))
      }
      incompleteComparisons = rankings.flatMap { (result, metric, _) =>
        val name = metricName(metric)
        val optionalScore = metric == BridgeScore || metric == Coreness
        Vector(
          Option.when(missingComparisonValues(result))(
            s"The $name comparison is incomplete because some metric values are unavailable."
          ),
          Option.when(optionalScore && result.unscoredCount.isEmpty)(
            s"The $name comparison is partial because $name coverage is unknown."
          )
        ).flatten
      }.distinct
      val leaderNeeds = rankings.map { (result, metric, rows) =>
        val leaders = leadingRows(rows, metric).flatMap { row =>
          CollaborationMetrics.score(row, metric).map { score =>
            val value = score.bigDecimal.stripTrailingZeros.toPlainString
            val subject = scoped(ClaimField.Metric(metric), Vector(row.researcherId), result.scope)
            (claim: ClaimProposal) => subject(claim) && claim.value == value
          }
        }
        result.selection -> leaders
      }.toMap
      val primaryCoverage = primaryRows.toVector.filterNot(singularSuperlative).flatMap { result =>
        result.selection.rankingMetric.toVector.flatMap { metric =>
          requestedRankingRows(result)
            .map(row => scoped(ClaimField.Metric(metric), Vector(row.researcherId), result.scope))
        }
      }
      def coversPrimaryRanking(proposals: Vector[ClaimProposal]): Boolean =
        primaryCoverage.forall(need => proposals.exists(need))
      val primaryShortfall =
        primaryRows.exists(result => planned.requestedRankCount.exists(_ > result.records.size))
      val metricNeeds = metricRows.flatMap { result =>
        result.selection.rankingMetric match
          case Some(metric) =>
            val field = ClaimField.Metric(metric)
            if namedTemporalComparison then
              resolved.map(id => scoped(field, Vector(id), result.scope))
            else if cohortMetrics.contains(metric) && result.records.isEmpty &&
              missingComparisonValues(result)
            then Vector.empty
            else Vector((claim: ClaimProposal) => leaderNeeds(result.selection).exists(_(claim)))
          case None =>
            val field = if operations.contains(ComponentLookup) then ClaimField.Component
            else ClaimField.Metric(DistinctCoauthorCount)
            result.selection.researcherIds.map(id => scoped(field, Vector(id), result.scope))
      }
      val facts = bundle.deterministicById
      val pathNeeds = pathRows.map { result =>
        val selection = result.selection
        val wanted = result.paths.map(_.researcherIds).toSet
        (claim: ClaimProposal) =>
          claim.field == ClaimField.Path && claim.scope.contains(result.scope) &&
            wanted
              .contains(claim.subjects) && claim.evidenceIds.headOption.flatMap(facts.get).exists {
              case DeterministicFact.Path(path) =>
                path.shortestWithinDepth == selection.toId.map(_ => selection.maxDepth)
              case _ => false
            }
      }
      val communityNeeds = communitySeeds
        .filter(_ =>
          operations.contains(CommunityComparison) &&
            (!operations.contains(BridgeRanking) || analysis.includeCommunities)
        )
        .map(id => scoped(ClaimField.CommunityMembership, Vector(id), graphScopes.head))
      val semanticNeeds = Option
        .when(descriptiveRequired)((claim: ClaimProposal) =>
          claim.field == ClaimField.SemanticReference
        )
        .toVector
      val needs = metricNeeds ++ pathNeeds ++ communityNeeds ++ semanticNeeds
      // Evidence carries the full metric row. Ranking membership comes from each selected metric
      // result, including its scope and any dependency on the primary cohort.
      val rankedMetrics = rankings.map(_._2).toSet
      val rank = rankings.flatMap { (result, metric, rows) =>
        rows.zipWithIndex.map((row, index) =>
          (ClaimField.Metric(metric), Vector(row.researcherId), Option(result.scope)) -> index
        )
      }.toMap
      def eligible(claim: ClaimProposal): Boolean = claim.field match
        case field @ ClaimField.Metric(metric) if rankedMetrics.contains(metric) =>
          rank.contains((field, claim.subjects, claim.scope))
        case ClaimField.MaximumTeamWork if rankedMetrics.contains(MaximumCoauthorsOnOnePaper) =>
          val field = ClaimField.Metric(MaximumCoauthorsOnOnePaper)
          rank.contains((field, claim.subjects.take(1), claim.scope))
        case _ => true
      val candidates = ClaimVerificationAgent.catalog(bundle).map(_.proposal).filter(eligible)
      def covers(proposals: Vector[ClaimProposal]): Boolean =
        proposals.nonEmpty && needs.forall(need => proposals.exists(need))
      partialRanking = primaryShortfall || !coversPrimaryRanking(candidates)
      if !covers(candidates) then return finish(Some(RequiredEvidenceMissing))
      // Reserve context for primary evidence before ancillary evidence. Keep ranking ties
      // in the deterministic order returned by CollaborationMetrics.
      val priorityNeeds = needs ++ primaryCoverage
      def priority(claim: ClaimProposal): (Int, Int, Int) =
        val required = priorityNeeds.indexWhere(_(claim))
        val rankIndex = rank.getOrElse((claim.field, claim.subjects, claim.scope), Int.MaxValue)
        if required >= 0 then (0, required, rankIndex)
        else (1, rankIndex, 0)
      val ordered = candidates.sortBy(priority)
      val result = observations.record(
        QueryStage.Synthesis,
        synthesis.synthesize(planned.plan.question, bundle, ordered)
      )(
        result =>
          result.status match
            case SynthesisStatus.Proposed if result.proposals.isEmpty => StageStatus.Empty
            case SynthesisStatus.Proposed                             => StageStatus.Completed
            case SynthesisStatus.InputLimit                           => StageStatus.Abstained
            case SynthesisStatus.MalformedOutput                      => StageStatus.InvalidData
            case SynthesisStatus.ModelUnavailable                     => StageStatus.Unavailable,
        _.proposals.size
      )
      synthesized = Some(result)
      if result.status != SynthesisStatus.Proposed then return finish(Some(SynthesisUnavailable))
      verification = observations.record(
        QueryStage.Verification,
        ClaimVerificationAgent.verify(bundle, result.proposals.sortBy(priority), eligible)
      )(
        result => if result.claims.nonEmpty then StageStatus.Completed else StageStatus.Empty,
        _.claims.size
      )
      if pathEndpoints.exists(_.rankedPair) &&
        !verification.supported.exists(_.field == ClaimField.Path)
      then optionalPathMissing = true
      partialRanking ||= !coversPrimaryRanking(verification.supported)
      if !namedTemporalComparison then
        val omittedTies = rankings.collect {
          case (result, metric, _)
              if leaderNeeds(result.selection).size > 1 &&
                !leaderNeeds(result.selection)
                  .forall(need => verification.supported.exists(need)) =>
            s"The ${metricName(metric)} comparison is partial because some tied results could not be included."
        }
        incompleteComparisons = (incompleteComparisons ++ omittedTies).distinct
      finish(Option.when(!covers(verification.supported))(RequiredEvidenceMissing))

    private def finish(
        abstention: Option[AbstentionReason],
        abstentionDetail: Option[String] = None
    ): Either[QueryIssue, QueryOutcome] =
      val claims = if abstention.isEmpty then verification.claims else Vector.empty
      val ids = claims.flatMap(_.evidenceIds).distinct
      val rankingNotes = Option
        .when(partialRanking)(
          "This ranking is partial. Fewer results could be verified than the ranking calls for."
        )
        .toVector ++ incompleteComparisons
      val notes = rankingNotes ++ Vector(
        Option.when(optionalPathMissing)(
          "A supporting path between ranked researchers could not be included."
        ),
        Option.when(
          verification.status != VerificationStatus.Verified ||
            evidence.exists(_.truncated) || synthesized.exists(_.contextTruncated)
        )("Some evidence or proposed claims could not be included.")
      ).flatten
      val abstentionNotice = abstentionDetail.orElse(
        abstention
          .map {
            case IdentityUnresolved      => "Researcher identity could not be resolved uniquely."
            case ScopeUnavailable        => "The requested time window has no approved graph view."
            case RequiredEvidenceMissing =>
              "Available evidence does not support the requested analysis."
            case SynthesisUnavailable => "A bounded structured answer could not be produced."
          }
      )
      val uncertaintyNotes = if abstention.nonEmpty then abstentionNotice.toVector ++ rankingNotes
      else notes
      val uncertainty = Option.when(uncertaintyNotes.nonEmpty)(uncertaintyNotes.mkString(" "))
      val text = if claims.nonEmpty then
        (rankingNotes ++ claims.map(claim =>
          s"${claim.text} [${claim.evidenceIds.mkString(", ")}]"
        )).mkString("\n")
      else uncertainty.get
      val response = AnswerResponse(
        planned.plan.queryId,
        text,
        claims,
        ids,
        abstention.nonEmpty,
        uncertainty,
        provenance
      )
      val attemptCount = synthesized.fold(0)(_.attempts)
      val record = QueryAudit(
        1,
        planned.plan,
        resolved,
        pathEndpoints,
        evidence.map(_.bundle.bundleId),
        evidence.toVector.flatMap(_.bundle.items.map(_.evidenceId)),
        ids,
        graphScopes.map(_.metricVersion).distinct,
        graphScopes.headOption.map(_.runId),
        semanticResults.map(_.embeddingModel).distinct,
        synthesis.promptVersion,
        synthesis.schemaVersion,
        Option.when(attemptCount > 0)(synthesis.modelVersion),
        attemptCount,
        synthesized.flatMap(_.inputTokens),
        synthesized.flatMap(_.outputTokens),
        elapsed(started),
        observations.result,
        if (abstention.nonEmpty || rankingNotes.nonEmpty) && verification.claims.nonEmpty then
          VerificationStatus.PartiallySupported
        else verification.status,
        verification.statuses,
        abstention,
        IdHash.textHash(response.answer)
      )
      val persisted =
        try auditWriter.persisted(record)
        catch case NonFatal(_) => Left(QueryIssue.Unavailable("query audit write failed"))
      persisted.map(saved => QueryOutcome(response, identity, evidence, saved))

  private def elapsed(started: Long): Long = math.max(0L, (nanoTime() - started) / 1000000L)

  private final class Observations:
    private var entries = Map.empty[QueryStage, StageObservation]

    def observe[A](stage: QueryStage, action: => Either[QueryIssue, A])(
        count: A => Int
    ): Either[QueryIssue, A] =
      val start = nanoTime()
      val result =
        try action
        catch case NonFatal(_) => Left(QueryIssue.Unavailable("query stage failed"))
      val size = result.fold(_ => 0, count)
      val status = result match
        case Left(QueryIssue.InvalidRequest(_)) => StageStatus.InvalidRequest
        case Left(QueryIssue.Unsupported(_))    => StageStatus.Unsupported
        case Left(QueryIssue.InvalidData(_))    => StageStatus.InvalidData
        case Left(QueryIssue.Unavailable(_))    => StageStatus.Unavailable
        case Right(_) if size == 0              => StageStatus.Empty
        case Right(_)                           => StageStatus.Completed
      entries += stage -> StageObservation(stage, status, elapsed(start), size)
      result

    def when[A](stage: QueryStage, condition: Boolean, action: => Either[QueryIssue, Vector[A]])(
        count: Vector[A] => Int
    ): Either[QueryIssue, Vector[A]] =
      if condition then observe(stage, action)(count) else Right(Vector.empty)

    def record[A](stage: QueryStage, action: => A)(
        status: A => StageStatus,
        count: A => Int
    ): A =
      val start = nanoTime()
      val value = action
      entries += stage -> StageObservation(stage, status(value), elapsed(start), count(value))
      value

    def updateCompleted(stage: QueryStage, status: StageStatus): Unit =
      entries
        .get(stage)
        .filter(observation =>
          observation.status == StageStatus.Completed || observation.status == StageStatus.Empty
        )
        .foreach(observation => entries += stage -> observation.copy(status = status))

    def result: Vector[StageObservation] =
      QueryStage.values.toVector.map(stage =>
        entries.getOrElse(stage, StageObservation(stage, StageStatus.Skipped, 0L, 0))
      )

  private def traverse[A, B](values: Vector[A])(
      action: A => Either[QueryIssue, B]
  ): Either[QueryIssue, Vector[B]] =
    values.foldLeft[Either[QueryIssue, Vector[B]]](Right(Vector.empty)) { (previous, value) =>
      previous.flatMap(collected => action(value).map(collected :+ _))
    }
