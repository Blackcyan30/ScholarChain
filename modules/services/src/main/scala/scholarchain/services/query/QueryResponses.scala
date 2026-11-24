package scholarchain.services.query

import java.nio.charset.StandardCharsets.UTF_8
import scholarchain.core.ids.ExportHashFields
import scholarchain.core.model.VerificationStatus
import scholarchain.core.validation.Validation
import scholarchain.core.wire.StrictJson.MaxSafeLong
import scholarchain.services.http.ApiError

private[query] object QueryResponses:
  def accepted(row: QuerySession): ujson.Obj = ujson.Obj(
    "schemaVersion" -> QueryRequest.Version,
    "queryId" -> row.queryId,
    "mode" -> "asynchronous",
    "jobId" -> row.jobId,
    "status" -> row.state.toString,
    "statusUrl" -> row.statusUrl
  )

  def status(row: QuerySession): ujson.Obj = ujson.Obj(
    "schemaVersion" -> QueryRequest.Version,
    "jobId" -> row.jobId,
    "queryId" -> row.queryId,
    "state" -> row.state.toString,
    "stage" -> row.state.stage,
    "createdAt" -> row.createdAt.toString,
    "updatedAt" -> row.updatedAt.toString,
    "resultUrl" -> (if row.state == JobState.SUCCEEDED then ujson.Str(s"${row.statusUrl}/result")
                    else ujson.Null),
    "error" -> (if row.state == JobState.FAILED then row.error.document(row.requestId, row.traceId)
                else ujson.Null)
  )

  def answer(
      input: QueryExecutionInput,
      output: QueryExecutionResult
  ): Either[ApiError, ujson.Obj] =
    val answer = output.answer
    val researchers = output.researchers
    val supportedClaimIds = answer.claims.iterator
      .filter { claim =>
        claim.evidenceIds.nonEmpty && Set(
          VerificationStatus.Verified,
          VerificationStatus.PartiallySupported
        )(claim.verificationStatus)
      }
      .map(_.claimId)
      .toSet
    val supported = answer.claims.nonEmpty && answer.claims.size == supportedClaimIds.size
    if answer.queryId != input.queryId || Validation.validate(answer).isLeft ||
      (!answer.abstained && !supported) ||
      researchers.size > input.request.retrieval.graphLimit ||
      researchers.map(_.metrics.researcherId).distinct.size != researchers.size ||
      researchers.exists { researcher =>
        val metrics = researcher.metrics
        researcher.displayName.isBlank || !ExportHashFields.valid(researcher.displayName) ||
        researcher.claimIds.isEmpty || !researcher.claimIds.forall(supportedClaimIds) ||
        Validation.validate(metrics).isLeft ||
        Vector(
          metrics.publicationCount,
          metrics.distinctCoauthorCount,
          metrics.maximumCoauthorsOnOnePaper
        )
          .exists(_ > MaxSafeLong)
      }
    then Left(ApiError.DownstreamFailure)
    else
      val options = input.request.output
      val answerBody = ujson.Obj(
        "summary" -> answer.answer,
        "researchers" -> ujson.Arr.from(researchers.map(renderResearcher(_, input.request)))
      )
      val links = ujson.Obj("explain" -> s"/v1/explain/${input.queryId}")
      val result = ujson.Obj(
        "schemaVersion" -> QueryRequest.Version,
        "queryId" -> input.queryId,
        "mode" -> input.request.mode.wire,
        "answer" -> answerBody,
        "claims" -> ujson.Arr.from(answer.claims.map { claim =>
          val document = ujson.Obj(
            "claimId" -> claim.claimId,
            "text" -> claim.text,
            "evidenceIds" -> ujson.Arr.from(claim.evidenceIds),
            "verificationStatus" -> claim.verificationStatus.wire
          )
          if options.includeUncertainty then claim.uncertainty.foreach(document("uncertainty") = _)
          document
        }),
        "abstained" -> answer.abstained,
        "links" -> links
      )
      if options.includeEvidence then
        result("evidenceIds") = ujson.Arr.from(answer.evidenceIds)
        links("evidence") = s"/v1/queries/${input.queryId}/evidence"
      if options.includeUncertainty || answer.abstained then
        answer.uncertainty.foreach(result("uncertainty") = _)
      // Leave room for the row envelope and DynamoDB attribute overhead.
      Either.cond(
        ujson.write(result).getBytes(UTF_8).length <= 256 * 1024,
        result,
        ApiError.DownstreamFailure
      )

  private def renderResearcher(researcher: QueryResearcher, request: QueryRequest): ujson.Obj =
    val metrics = researcher.metrics
    val result = ujson.Obj(
      "researcherId" -> metrics.researcherId,
      "displayName" -> researcher.displayName,
      "publicationCount" -> ujson.Num(metrics.publicationCount.toDouble),
      "distinctCoauthorCount" -> ujson.Num(metrics.distinctCoauthorCount.toDouble),
      "weightedDegree" -> metrics.weightedDegree,
      "componentId" -> metrics.componentId,
      "claimIds" -> ujson.Arr.from(researcher.claimIds)
    )
    if request.analysis.includeTeamSize then
      result("averageCoauthorsPerPaper") = metrics.averageCoauthorsPerPaper
      result("maximumCoauthorsOnOnePaper") = ujson.Num(metrics.maximumCoauthorsOnOnePaper.toDouble)
      result("maximumTeamWorkIds") = ujson.Arr.from(metrics.maximumTeamWorkIds)
    if request.analysis.includeCommunities then
      metrics.communityId.foreach(result("communityId") = _)
    if request.analysis.includeBridgeMetrics && request.output.includeScores then
      metrics.bridgeScore.foreach { score =>
        result("bridgeMetric") = ujson.Obj("name" -> "bridgeScore", "value" -> score)
      }
    result
