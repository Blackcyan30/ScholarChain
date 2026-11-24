package scholarchain.entityresolution

import java.nio.charset.StandardCharsets.UTF_8
import scala.collection.mutable
import scala.util.Using
import scala.util.control.NonFatal
import scholarchain.core.config.EntityResolutionConfig
import scholarchain.core.ids.IdHash
import scholarchain.core.model.{MatchCandidate, MatchOutcome, SourceType}
import scholarchain.core.wire.Wire
import upickle.core.{Abort, ArrVisitor, ObjVisitor, Visitor}

final case class AdjudicationPrompt(version: String, text: String):
  require(version.trim.nonEmpty && text.trim.nonEmpty, "prompt version and text are required")

object AdjudicationPrompt:
  val BundledVersion = "adjudication-v1"
  lazy val bundled: AdjudicationPrompt =
    val path = s"/scholarchain/entityresolution/$BundledVersion.txt"
    val stream = Option(getClass.getResourceAsStream(path))
      .getOrElse(throw IllegalStateException(s"missing adjudication prompt $path"))
    AdjudicationPrompt(BundledVersion, Using.resource(stream)(s => String(s.readAllBytes(), UTF_8)))

/** Send the prompt and the evidence as separate inputs to any future transport. */
trait AdjudicationPort:
  def complete(prompt: AdjudicationPrompt, evidenceJson: String): Either[String, String]

final class AdjudicationRequest private (
    val candidateId: String,
    val sourceId: String,
    val targetId: String,
    val citedFieldNames: Set[String],
    val inputHash: String,
    val json: String
)

object AdjudicationRequest:
  private val MaxTextCodePoints = 512
  private val MaxFeatures = 32
  private val FeatureKey = "^[a-z][a-zA-Z0-9]{0,63}$".r

  private[entityresolution] def from(
      candidate: MatchCandidate,
      result: ResolutionResult,
      evidence: Vector[SubjectEvidence],
      exactWork: ExactWorkEvidence = ExactWorkEvidence.empty,
      config: Option[EntityResolutionConfig] = None
  ): AdjudicationRequest =
    def bounded(text: String): String =
      val end =
        text.offsetByCodePoints(0, math.min(text.codePointCount(0, text.length), MaxTextCodePoints))
      text.substring(0, end)

    def fields(side: String, subject: String, source: SourceType, native: String) =
      evidence
        .find(e =>
          e.work.source == source && e.work.sourceRecordId == native &&
            MatchEvidence.sourceBound(e.work.provenance, source, native) &&
            (e.work.workId == subject || e.work.authors.exists(_.mentionId == subject))
        )
        .toVector
        .flatMap { entry =>
          val work = entry.work
          Vector(s"${side}Title" -> ujson.Str(bounded(work.title))) ++
            work.authors
              .find(_.mentionId == subject)
              .map(author => s"${side}Name" -> ujson.Str(bounded(author.rawName)))
        }

    val sourceFields =
      fields("left", candidate.leftId, candidate.leftSource, candidate.leftSourceRecordId) ++
        fields("right", candidate.rightId, candidate.rightSource, candidate.rightSourceRecordId)
    val sourceKeys = sourceFields.map(_._1).toSet
    val featureFields = result.decision.features.toVector
      .filter((key, value) => FeatureKey.matches(key) && !sourceKeys(key) && value.isFinite)
      .sortBy(_._1)
      .take(MaxFeatures)
      .map((key, value) => key -> ujson.Num(value))
    val content = ujson.Obj.from(sourceFields ++ featureFields)
    val document = ujson.Obj(
      "candidateId" -> candidate.candidateId,
      "sourceId" -> candidate.leftId,
      "targetId" -> candidate.rightId,
      "kind" -> candidate.kind.wire,
      "fields" -> content
    )
    val orderedEvidence = evidence.sortBy(e => (e.work.source.wire, e.work.sourceRecordId))
    val binding = ujson.Obj(
      "candidate" -> Wire.toJson(candidate),
      "evidence" -> ujson.Arr.from(
        orderedEvidence.map(e =>
          ujson.Obj(
            "work" -> Wire.toJson(e.work),
            "metadata" -> e.metadata.fold[ujson.Value](ujson.Null)(Wire.toJson(_)),
            "citations" -> e.citations.fold[ujson.Value](ujson.Null)(c =>
              ujson.Arr.from(c.toVector.sorted)
            ),
            "identifiers" -> ujson.Arr.from(e.identifiers.map(Wire.write(_)).distinct.sorted)
          )
        )
      ),
      "exactWork" -> ujson.Arr.from(
        orderedEvidence
          .flatMap(e => exactWork.bySubject.getOrElse(e.work.workId, Vector.empty))
          .map(Wire.write(_))
          .distinct
          .sorted
      ),
      "thresholds" -> config.fold[ujson.Value](ujson.Null)(c =>
        ujson.Arr(c.rejectThreshold, c.acceptThreshold, c.llmBandMin, c.llmBandMax)
      )
    )
    val inputHash = "sha256:" + IdHash.sha256Hex(ujson.write(ujson.Arr(document, binding)))
    new AdjudicationRequest(
      candidate.candidateId,
      candidate.leftId,
      candidate.rightId,
      content.obj.keySet.toSet,
      inputHash,
      ujson.write(document)
    )

final case class AdjudicationKey(
    inputHash: String,
    promptVersion: String,
    modelVersion: String,
    policyVersion: String
)

object AdjudicationKey:
  def forRequest(
      request: AdjudicationRequest,
      promptVersion: String,
      modelVersion: String,
      policyVersion: String
  ): AdjudicationKey =
    AdjudicationKey(
      request.inputHash,
      promptVersion,
      modelVersion,
      policyVersion
    )

trait AdjudicationCache:
  def getOrFetch(key: AdjudicationKey)(
      fetchVerified: => Either[String, String]
  ): Either[String, String]

object AdjudicationCache:
  def inMemory(maxEntries: Int = 1024): AdjudicationCache =
    require(maxEntries > 0, "cache capacity must be positive")
    new AdjudicationCache:
      private val responses = mutable.LinkedHashMap.empty[AdjudicationKey, String]
      def getOrFetch(key: AdjudicationKey)(
          fetchVerified: => Either[String, String]
      ): Either[String, String] = synchronized {
        responses.get(key) match
          case Some(cached) => Right(cached)
          case None         =>
            fetchVerified.map { value =>
              if responses.size >= maxEntries then responses.remove(responses.head._1)
              responses(key) = value
              value
            }
      }

enum AdjudicationOutcome(val wire: String, val decision: MatchOutcome, val reason: String):
  case Accept extends AdjudicationOutcome("accept", MatchOutcome.Accepted, "SAME_ENTITY")
  case Reject extends AdjudicationOutcome("reject", MatchOutcome.Rejected, "DISTINCT_ENTITIES")
  case Abstain
      extends AdjudicationOutcome("abstain", MatchOutcome.Unresolved, "INSUFFICIENT_EVIDENCE")

final case class AdjudicationReply(
    outcome: AdjudicationOutcome,
    citedFields: Vector[String],
    confidence: Double
)

object AdjudicationReply:
  private val MaxResponseChars = 4096
  private val ReplyKeys = Set(
    "candidateId",
    "sourceId",
    "targetId",
    "outcome",
    "citedFields",
    "confidence",
    "reasonCodes"
  )

  def read(raw: String, request: AdjudicationRequest): Either[String, AdjudicationReply] =
    def strings(value: ujson.Value): Vector[String] = value.arr.iterator.map(_.str).toVector
    if raw.length > MaxResponseChars then Left("reply exceeds the character limit")
    else
      try
        val obj = ujson.Readable.fromString(raw).transform(ReplyJson).obj
        val confidence = obj("confidence").num
        val citations = strings(obj("citedFields"))
        val outcome = AdjudicationOutcome.values
          .find(_.wire == obj("outcome").str)
          .getOrElse(throw Abort("unknown outcome"))
        val endpointsMatch = obj("candidateId").str == request.candidateId &&
          obj("sourceId").str == request.sourceId && obj("targetId").str == request.targetId
        val citationsValid = citations.distinct == citations &&
          citations.forall(request.citedFieldNames.contains) &&
          (outcome == AdjudicationOutcome.Abstain || citations.nonEmpty)
        Either.cond(
          obj.keySet == ReplyKeys && endpointsMatch && citationsValid &&
            confidence.isFinite && confidence >= 0 && confidence <= 1 &&
            strings(obj("reasonCodes")) == Vector(outcome.reason),
          AdjudicationReply(outcome, citations.sorted, confidence),
          "reply violates the adjudication schema"
        )
      catch case NonFatal(_) => Left("reply violates the adjudication schema")

  // Reject duplicates before ujson's object representation can collapse them. The accepted
  // grammar has only an outer object and arrays of scalar values.
  private object ScalarJson extends Visitor.Delegate[ujson.Value, ujson.Value](ujson.Value):
    override def visitObject(
        length: Int,
        jsonableKeys: Boolean,
        index: Int
    ): ObjVisitor[ujson.Value, ujson.Value] = throw Abort("nested object")
    override def visitArray(length: Int, index: Int): ArrVisitor[ujson.Value, ujson.Value] =
      throw Abort("nested array")

  private object FieldJson extends Visitor.Delegate[ujson.Value, ujson.Value](ScalarJson):
    override def visitArray(length: Int, index: Int): ArrVisitor[ujson.Value, ujson.Value] =
      val array = ujson.Value.visitArray(length, index)
      new ArrVisitor[ujson.Value, ujson.Value]:
        def subVisitor: Visitor[?, ?] = ScalarJson
        def visitValue(value: ujson.Value, index: Int): Unit = array.visitValue(value, index)
        def visitEnd(index: Int): ujson.Value = array.visitEnd(index)

  private object ReplyJson extends Visitor.Delegate[ujson.Value, ujson.Value](ScalarJson):
    override def visitObject(
        length: Int,
        jsonableKeys: Boolean,
        index: Int
    ): ObjVisitor[ujson.Value, ujson.Value] =
      val obj = ujson.Value.visitObject(length, jsonableKeys, index)
      val keys = mutable.HashSet.empty[String]
      new ObjVisitor[ujson.Value, ujson.Value]:
        def subVisitor: Visitor[?, ?] = FieldJson
        def visitKey(index: Int): Visitor[?, ?] = obj.visitKey(index)
        def visitKeyValue(value: Any): Unit =
          val key = value.toString
          if !ReplyKeys.contains(key) || !keys.add(key) then throw Abort("invalid reply key")
          obj.visitKeyValue(value)
        def visitValue(value: ujson.Value, index: Int): Unit = obj.visitValue(value, index)
        def visitEnd(index: Int): ujson.Value = obj.visitEnd(index)

/** Local runners omit this port. A supplied port still observes the policy's eligibility guard. */
final class Adjudicator private[entityresolution] (
    prompt: AdjudicationPrompt,
    modelVersion: String,
    port: AdjudicationPort,
    cache: AdjudicationCache,
    acquireCallPermit: () => Boolean
):
  def this(
      prompt: AdjudicationPrompt,
      modelVersion: String,
      port: AdjudicationPort,
      cache: AdjudicationCache
  ) = this(prompt, modelVersion, port, cache, () => true)

  require(modelVersion.trim.nonEmpty, "model version is required")

  /** Score the current source selection before deciding whether a model or cached review applies.
    */
  def resolve(
      policy: ResolutionPolicy,
      candidate: MatchCandidate,
      run: ResolutionRun,
      evidence: Vector[SubjectEvidence],
      exactWork: ExactWorkEvidence = ExactWorkEvidence.empty
  ): Either[String, ResolutionResult] =
    def sourceKey(e: SubjectEvidence) = (e.work.source, e.work.sourceRecordId)
    val endpoints = Set(
      (candidate.leftSource, candidate.leftSourceRecordId),
      (candidate.rightSource, candidate.rightSourceRecordId)
    )
    val selected = evidence.filter(e => endpoints(sourceKey(e))).distinct
    if selected.size != endpoints.size || selected.map(sourceKey).toSet != endpoints then
      Left("adjudication requires both unambiguous source works")
    else if selected.exists(_.identifiers.exists(key => !key.idType.subjectIsWork)) then
      Left("external author keys cannot establish a source mention slot")
    else
      policy.evaluate(candidate, run, selected, exactWork).map { result =>
        val eligible = result.adjudicationEligible &&
          result.path == MatchPath.Probabilistic && result.decision.decision == MatchOutcome.Unresolved &&
          result.decision.features.get("matchScore").exists(policy.inAdjudicationBand)
        if eligible then adjudicate(policy, candidate, result, selected, exactWork)
        else result
      }

  private def adjudicate(
      policy: ResolutionPolicy,
      candidate: MatchCandidate,
      result: ResolutionResult,
      evidence: Vector[SubjectEvidence],
      exactWork: ExactWorkEvidence
  ): ResolutionResult =
    val decision = result.decision
    val request =
      AdjudicationRequest.from(candidate, result, evidence, exactWork, Some(policy.config))
    val key = AdjudicationKey.forRequest(
      request,
      prompt.version,
      modelVersion,
      policy.config.policyVersion
    )
    val verified = cache
      .getOrFetch(key) {
        if !acquireCallPermit() then Left("ADJUDICATION_CALL_LIMIT_REACHED")
        else
          val raw = try port.complete(prompt, request.json)
          catch case NonFatal(_) => Left("model transport failure")
          raw.left.map(_ => "ADJUDICATION_TRANSPORT_FAILURE").flatMap { text =>
            AdjudicationReply
              .read(text, request)
              .left
              .map(_ => "INVALID_ADJUDICATION_REPLY")
              .map(_ => text)
          }
      }
      .flatMap(text =>
        AdjudicationReply.read(text, request).left.map(_ => "INVALID_ADJUDICATION_REPLY")
      )
    verified match
      case Left(reason) =>
        result.copy(decision = decision.copy(reasonCodes = decision.reasonCodes :+ reason))
      case Right(reply) =>
        result.copy(
          adjudicationEligible = false,
          decision = decision.copy(
            decision = reply.outcome.decision,
            confidence = reply.confidence,
            reasonCodes = decision.reasonCodes :+ s"ADJUDICATION_${reply.outcome.reason}",
            rulesFired = decision.rulesFired ++ Vector("llm_adjudication") ++
              reply.citedFields.map(field => s"llm_cited_field:$field"),
            modelId = Some(modelVersion),
            provenance = decision.provenance.copy(promptVersion = Some(prompt.version))
          )
        )
