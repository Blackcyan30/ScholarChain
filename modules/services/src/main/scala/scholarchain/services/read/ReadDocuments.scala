package scholarchain.services.read

import java.net.URI
import java.nio.charset.StandardCharsets.UTF_8
import java.util.Locale
import scala.util.Try
import scholarchain.core.ids.{ExportHashFields, IdHash}
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.services.http.ApiError
import scholarchain.services.query.QueryExecutionInput
import upickle.core.{Abort, ArrVisitor, SimpleVisitor, Visitor}

private[read] object ReadDocuments:
  private val publicPlanParameters = Set(
    "graphLimit",
    "vectorLimit",
    "maxPathDepth",
    "requestedRankCount",
    "comparisonYearFrom",
    "comparisonYearTo",
    "includeEvidence",
    "includeScores",
    "includeUncertainty",
    "plannerVersion"
  )
  private val selectorFields = Vector("topics", "institutions", "venues")
  private val maxSelectors = 16
  private val maxSelectorLength = 160
  // A JSON escape may take six characters for one UTF-16 code unit.
  private val maxEncodedSelectorLength = 2 + maxSelectors * (3 + 6 * maxSelectorLength)
  private val publicMetadataFilters = Set(
    "dataset",
    "sourceDataset",
    "sourceType",
    "snapshot",
    "snapshotId",
    "runId",
    "documentType",
    "language",
    "embeddingModel",
    "vectorSchemaVersion",
    "subjectId",
    "researcherId",
    "communityId",
    "topicId",
    "institutionId",
    "venueId",
    "windowStartYear",
    "windowEndYear",
    "yearFrom",
    "yearTo"
  )

  def bytes(document: ujson.Value): Int = ujson.write(document).getBytes(UTF_8).length

  def text(value: String, max: Int): Boolean =
    value != null && value.length <= max && !value.isBlank && ExportHashFields.valid(value) &&
      !value.exists(c => Character.isISOControl(c) && c != '\n' && c != '\t' && c != '\r')

  private def identifier(value: String): Boolean =
    value != null && value.length <= 160 && value.matches("[A-Za-z0-9][A-Za-z0-9_.:/-]*")

  private def effectiveSelectors(
      parameters: Map[String, String]
  ): Either[ApiError, Map[String, Vector[String]]] =
    val encoded = selectorFields.flatMap(name => parameters.get(name).map(name -> _))
    encoded.foldLeft[Either[ApiError, Map[String, Vector[String]]]](Right(Map.empty)) {
      case (result, (name, value)) =>
        result.flatMap { selectors =>
          Option(value)
            .filter(_.length <= maxEncodedSelectorLength)
            .flatMap(raw => Try(ujson.transform(raw, SelectorArray)).toOption)
            .map(labels => selectors.updated(name, labels))
            .toRight(ApiError.DownstreamFailure)
        }
    }

  private object SelectorArray extends SimpleVisitor[String, Vector[String]]:
    override def expectedMsg: String = "expected selector array"
    override def visitNull(index: Int): Vector[String] = throw Abort(expectedMsg)

    override def visitArray(length: Int, index: Int): ArrVisitor[String, Vector[String]] =
      new ArrVisitor[String, Vector[String]]:
        private val values = Vector.newBuilder[String]
        private var count = 0

        override def subVisitor: Visitor[?, ?] = SelectorLabel

        override def visitValue(value: String, index: Int): Unit =
          require(count < maxSelectors, "too many selectors")
          values += value
          count += 1

        override def visitEnd(index: Int): Vector[String] = values.result()

  private object SelectorLabel extends SimpleVisitor[Nothing, String]:
    override def expectedMsg: String = "expected selector label"
    override def visitNull(index: Int): String = throw Abort(expectedMsg)

    override def visitString(value: CharSequence, index: Int): String =
      val label = value.toString
      require(
        text(label, maxSelectorLength) && label == label.strip && !label.exists(_.isControl),
        "invalid selector label"
      )
      label

  def validProvenance(value: Provenance): Boolean =
    value != null && value.sourceRecordIds.size <= 64 && value.sourceRecordIds.forall(
      text(_, 256)
    ) &&
      value.policyVersion.forall(identifier) && value.promptVersion.forall(identifier)

  private def sourceUri(value: String): Boolean =
    text(value, 2048) && Try(URI.create(value)).toOption.exists { uri =>
      uri.getScheme match
        case "http" | "https" | "s3" | "graph" =>
          uri.getHost != null && uri.getRawUserInfo == null && uri.getRawQuery == null &&
          uri.getRawFragment == null
        case "urn" =>
          uri.isOpaque && uri.getRawFragment == null && uri.getRawSchemeSpecificPart.startsWith(
            "scholarchain:"
          ) &&
          !uri.getRawSchemeSpecificPart.contains('?')
        case _ => false
    }

  def validBundle(bundle: EvidenceBundle): Boolean =
    bundle != null && bundle.items.size <= 128 && validProvenance(bundle.provenance) &&
      bundle.items.forall { item =>
        item.subjectIds.size <= 64 && item.subjectIds.forall(text(_, 256)) &&
        item.graphPath.forall(p => p.size <= 13 && p.forall(text(_, 256))) &&
        item.text.forall(text(_, 8192)) && sourceUri(item.sourceUri) &&
        validProvenance(item.provenance)
      } && Validation.validate(bundle).isRight

  def provenance(value: Provenance): ujson.Obj =
    val document = ujson.Obj(
      "sourceType" -> value.sourceType.wire,
      "sourceRecordIds" -> ujson.Arr.from(value.sourceRecordIds),
      "runId" -> value.runId
    )
    value.snapshotId.foreach(document("snapshotId") = _)
    value.policyVersion.foreach(document("policyVersion") = _)
    value.promptVersion.foreach(document("promptVersion") = _)
    document

  def evidence(item: EvidenceItem): ujson.Obj =
    val origin = provenance(item.provenance)
    origin("schemaVersion") = "evidence-v1"
    val snapshot = item.provenance.snapshotId.map(_.split(":", 3))
    val sourceDataset =
      snapshot.map(_(1)).getOrElse(item.provenance.sourceType.wire.toLowerCase(Locale.ROOT))
    val document = ujson.Obj(
      "evidenceId" -> item.evidenceId,
      "evidenceType" -> item.evidenceType.wire,
      "subjectIds" -> ujson.Arr.from(item.subjectIds),
      "sourceDataset" -> sourceDataset,
      "sourceRecordId" -> item.provenance.sourceRecordIds.head,
      "sourceUri" -> item.sourceUri,
      "score" -> item.score,
      "provenance" -> origin
    )
    snapshot.foreach(parts => document("snapshot") = parts(2))
    item.workId.foreach(document("workId") = _)
    item.chunkId.foreach(document("chunkId") = _)
    item.graphPath.foreach(path => document("graphPath") = ujson.Arr.from(path))
    item.text.foreach { value =>
      val end = value.offsetByCodePoints(0, math.min(2048, value.codePointCount(0, value.length)))
      val excerpt = value.substring(0, end)
      document("text") = excerpt
      origin("textHash") = IdHash.textHash(excerpt)
    }
    if item.evidenceType == EvidenceType.TextChunk && item.sourceUri.startsWith("s3://") then
      document("textS3Uri") = item.sourceUri
    document

  def graphNode(node: GraphNode): ujson.Obj = ujson.Obj(
    "nodeId" -> node.nodeId,
    "nodeClass" -> node.nodeClass.wire,
    "label" -> node.label,
    "provenance" -> provenance(node.provenance)
  )

  def graphEdge(edge: GraphEdge): ujson.Obj = ujson.Obj(
    "edgeId" -> edge.edgeId,
    "fromId" -> edge.fromId,
    "toId" -> edge.toId,
    "edgeType" -> edge.edgeType.wire,
    "provenance" -> provenance(edge.provenance)
  )

  def explain(input: QueryExecutionInput, output: AuditedQueryResult): Either[ApiError, ujson.Obj] =
    val audit = output.audit
    val plan = audit.plan
    val answer = output.result.answer
    val bundleIds = output.evidence.items.map(_.evidenceId).toSet
    def identifiers(values: Vector[String]): Boolean =
      values.size <= 64 && values.distinct == values && values.forall(identifier)
    def versions(values: Map[String, String]): Boolean =
      values.size <= 32 && values.forall((name, version) => identifier(name) && identifier(version))
    def modelVersions(values: Map[String, String]): Boolean =
      values.size <= 32 && values.forall((name, version) =>
        identifier(name) && version != null && version.length <= 160 &&
          version.matches("[A-Za-z0-9][A-Za-z0-9_.:/@#-]*")
      )
    val validAudit = plan.queryId == input.queryId && text(plan.question, 4096) &&
      plan.seedEntityIds.size <= 64 &&
      plan.seedEntityIds.forall(text(_, 256)) && plan.parameters.size <= 32 &&
      validProvenance(plan.provenance) && Validation.validate(plan).isRight &&
      audit.stages.size <= 64 && audit.stages.forall(stage =>
        identifier(stage.name) && stage.latencyMs >= 0 && stage.latencyMs <= 900000 &&
          stage.retries >= 0 && stage.cacheHits >= 0
      ) && identifiers(audit.queryTemplateIds) && identifiers(audit.indexes) &&
      audit.scoreComponents.size <= 64 && audit.scoreComponents.forall(score =>
        identifier(score.name) && score.score.isFinite && score.weight.isFinite
      ) && versions(audit.promptVersions) && modelVersions(audit.modelVersions) &&
      audit.metadataFilters.size <= 32 && audit.retrievalModes.distinct == audit.retrievalModes
    val validAnswer = answer.queryId == input.queryId && answer.claims.size <= 128 &&
      answer.evidenceIds.size <= 128 && answer.evidenceIds.forall(bundleIds) &&
      (answer.abstained || (answer.claims.nonEmpty && answer.claims.forall(claim =>
        claim.evidenceIds.nonEmpty && (claim.verificationStatus == VerificationStatus.Verified ||
          claim.verificationStatus == VerificationStatus.PartiallySupported)
      ))) &&
      Validation.validate(answer).isRight
    if !validAudit || !validAnswer then Left(ApiError.DownstreamFailure)
    else
      effectiveSelectors(plan.parameters).map { selectors =>
        val knownPlanParameters =
          plan.parameters.filter((name, value) =>
            publicPlanParameters(name) && identifier(value)
          ) ++
            selectors.map((name, values) => name -> upickle.default.write(values))
        val publicPlan = ujson.Obj(
          "queryId" -> input.queryId,
          "question" -> input.request.question,
          "operations" -> ujson.Arr.from(plan.operations.map(_.wire)),
          "seedEntityIds" -> ujson.Arr.from(plan.seedEntityIds),
          "parameters" -> objectOf(knownPlanParameters),
          "provenance" -> provenance(plan.provenance)
        )
        plan.rankingMetric.foreach(metric => publicPlan("rankingMetric") = metric.wire)
        plan.windowStartYear.foreach(year =>
          publicPlan("windowStartYear") = ujson.Num(year.toDouble)
        )
        plan.windowEndYear.foreach(year => publicPlan("windowEndYear") = ujson.Num(year.toDouble))

        val modes = if audit.retrievalModes.nonEmpty then audit.retrievalModes
        else Vector(input.request.retrieval.mode)
        val filters = audit.metadataFilters.filter((name, value) =>
          publicMetadataFilters(name) && identifier(value)
        )
        val constraints = input.request.constraints
        val publicFilters = objectOf(filters)
        publicFilters("topics") = ujson.Arr.from(selectors.getOrElse("topics", constraints.topics))
        publicFilters("institutions") =
          ujson.Arr.from(selectors.getOrElse("institutions", constraints.institutions))
        publicFilters("venues") = ujson.Arr.from(selectors.getOrElse("venues", constraints.venues))
        val stages = audit.stages
        ujson.Obj(
          "queryId" -> input.queryId,
          "plan" -> publicPlan,
          "retrievalModes" -> ujson.Arr.from(modes.map(_.wire)),
          "stagesExecuted" -> ujson.Arr.from(
            stages.map(stage =>
              ujson.Obj(
                "name" -> stage.name,
                "latencyMs" -> ujson.Num(stage.latencyMs.toDouble),
                "retries" -> stage.retries,
                "cacheHits" -> stage.cacheHits
              )
            )
          ),
          "queryTemplateIds" -> ujson.Arr.from(audit.queryTemplateIds),
          "indexes" -> ujson.Arr.from(audit.indexes),
          "metadataFilters" -> publicFilters,
          "scoreComponents" -> ujson.Arr.from(
            audit.scoreComponents.map(score =>
              ujson.Obj(
                "name" -> score.name,
                "score" -> score.score,
                "weight" -> score.weight
              )
            )
          ),
          "promptVersions" -> objectOf(audit.promptVersions),
          "modelVersions" -> objectOf(audit.modelVersions),
          "evidenceIds" -> ujson.Arr.from(answer.evidenceIds),
          "verificationStatus" -> ujson.Arr.from(
            answer.claims.map(claim =>
              ujson.Obj(
                "claimId" -> claim.claimId,
                "status" -> claim.verificationStatus.wire,
                "evidenceIds" -> ujson.Arr.from(claim.evidenceIds)
              )
            )
          ),
          "counters" -> ujson.Obj(
            "latencyMs" -> ujson.Num(stages.map(_.latencyMs).sum.toDouble),
            "retries" -> ujson.Num(stages.map(_.retries.toLong).sum.toDouble),
            "cacheHits" -> ujson.Num(stages.map(_.cacheHits.toLong).sum.toDouble)
          )
        )
      }

  private def objectOf(values: Map[String, String]): ujson.Obj =
    ujson.Obj.from(values.toVector.sortBy(_._1).map((name, value) => name -> ujson.Str(value)))
