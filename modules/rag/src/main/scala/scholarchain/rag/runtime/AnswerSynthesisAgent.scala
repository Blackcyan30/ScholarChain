package scholarchain.rag.runtime

import java.io.InputStream
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import scala.util.control.NonFatal

import scholarchain.core.ids.{ExportHashFields, StableIds}
import scholarchain.rag.semantic.YearWindow
import upickle.core.{ArrVisitor, ObjVisitor, Visitor}

final case class ModelInput(instructions: String, data: String, maxTokens: Int)

final case class ModelReply(
    text: String,
    inputTokens: Option[Int] = None,
    outputTokens: Option[Int] = None
)

/** The port performs one bounded model attempt and returns textual structured output only. */
trait AnswerModel:
  def version: String
  def complete(input: ModelInput): Either[QueryIssue, ModelReply]

final case class SynthesisLimits(
    maxAttempts: Int = 2,
    maxInputBytes: Int = 24576,
    maxOutputBytes: Int = 32768,
    maxContextTokens: Int = 32768,
    maxOutputTokens: Int = 2048,
    maxClaims: Int = 16
):
  require(maxAttempts >= 1 && maxAttempts <= 3)
  require(maxInputBytes >= 1 && maxInputBytes <= 65536)
  require(maxOutputBytes >= 1 && maxOutputBytes <= 65536)
  require(maxOutputTokens >= 1 && maxOutputTokens <= 8192)
  require(maxContextTokens >= maxOutputTokens + 256 && maxContextTokens <= 131072)
  require(maxClaims >= 1 && maxClaims <= 32)

enum SynthesisStatus:
  case Proposed, InputLimit, MalformedOutput, ModelUnavailable

final case class SynthesisResult(
    proposals: Vector[ClaimProposal],
    status: SynthesisStatus,
    attempts: Int,
    inputTokens: Option[Int],
    outputTokens: Option[Int],
    contextTruncated: Boolean
)

final class SynthesisAssets private (
    private[runtime] val prompt: String,
    private[runtime] val schema: String
)

object SynthesisAssets:
  val PromptVersion = "answer-synthesis-v1"
  val SchemaVersion = "answer-claims-v1"

  /** Load fixed versioned files from a deployment-controlled prompts directory. */
  def load(promptRoot: Path): Either[QueryIssue, SynthesisAssets] =
    loadWith(name => Files.newInputStream(promptRoot.resolve(name)))

  /** Load the same canonical files packaged at prompts/ on the application classpath. */
  def loadPackaged(classLoader: ClassLoader): Either[QueryIssue, SynthesisAssets] =
    loadWith(name => classLoader.getResourceAsStream(s"prompts/$name"))

  private def loadWith(open: String => InputStream): Either[QueryIssue, SynthesisAssets] =
    def read(name: String): String =
      val in = open(name)
      require(in != null, "missing synthesis resource")
      try
        val bytes = in.readNBytes(8193)
        require(bytes.nonEmpty && bytes.length <= 8192)
        UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString
      finally in.close()
    try
      val prompt = read(s"runtime/$PromptVersion.txt")
      val schema = StrictModelJson.read(read(s"schemas/$SchemaVersion.json"))
      require(prompt.linesIterator.nextOption().contains(PromptVersion))
      require(schema("$id").str == s"urn:scholarchain:schema:$SchemaVersion")
      val fields = schema("properties")("claims")("items")("properties")("field")("enum").arr
      require(fields.map(_.str).toSet == ClaimField.wireValues)
      Right(new SynthesisAssets(prompt, ujson.write(schema)))
    catch
      case NonFatal(_) => Left(QueryIssue.InvalidData("synthesis assets unavailable or invalid"))

final class AnswerSynthesisAgent(
    model: AnswerModel,
    assets: SynthesisAssets,
    limits: SynthesisLimits = SynthesisLimits()
):
  import SynthesisStatus.*

  val modelVersion: String = model.version
  require(QueryBounds.label(modelVersion), "invalid model version")
  val promptVersion: String = SynthesisAssets.PromptVersion
  val schemaVersion: String = SynthesisAssets.SchemaVersion

  private val instructions = s"${assets.prompt}\nSchema: ${assets.schema}"
  // Count each UTF-8 byte against the configured context allowance and reserve capacity for the
  // inference message envelope. Phase deployment chooses a compatible model and context budget.
  private val inputBudget = math.min(
    limits.maxInputBytes,
    limits.maxContextTokens - limits.maxOutputTokens - 256
  ) - bytes(instructions)

  def synthesize(question: String, evidence: RuntimeEvidenceBundle): SynthesisResult =
    synthesize(question, evidence, ClaimVerificationAgent.catalog(evidence).map(_.proposal))

  private[runtime] def synthesize(
      question: String,
      evidence: RuntimeEvidenceBundle,
      eligible: Vector[ClaimProposal]
  ): SynthesisResult =
    val envelope = ujson.Obj(
      "question" -> question,
      "authoritativeClaims" -> ujson.Arr(),
      "descriptiveSources" -> ujson.Arr(),
      "maxClaims" -> limits.maxClaims
    )
    var remaining = inputBudget - bytes(ujson.write(envelope))
    if remaining < 0 then return SynthesisResult(Vector.empty, InputLimit, 0, None, None, true)
    var truncated = false
    def append(section: String, value: ujson.Value): Unit =
      val cost = bytes(ujson.write(value)) + 1
      if cost <= remaining then
        envelope(section).arr += value
        remaining -= cost
      else truncated = true
    val passages = evidence.descriptiveById
    eligible.foreach { proposal =>
      if proposal.field == ClaimField.SemanticReference then
        val passage = passages(proposal.evidenceIds.head).passage.passage
        val reference = ujson.Obj("claim" -> StrictModelJson.encode(proposal))
        val withExcerpt = ujson.Obj(
          "claim" -> reference("claim"),
          "untrustedExcerpt" -> passage.excerpt
        )
        // Preserve the selectable source reference when there is no room for its excerpt.
        if bytes(ujson.write(withExcerpt)) + 1 <= remaining then
          append("descriptiveSources", withExcerpt)
        else
          truncated = true
          append("descriptiveSources", reference)
      else append("authoritativeClaims", StrictModelJson.encode(proposal))
    }
    if envelope("authoritativeClaims").arr.isEmpty && envelope("descriptiveSources").arr.isEmpty
    then return SynthesisResult(Vector.empty, InputLimit, 0, None, None, truncated)
    val input = ModelInput(instructions, ujson.write(envelope), limits.maxOutputTokens)
    var attempt = 0
    var inputTokens: Option[Int] = None
    var outputTokens: Option[Int] = None
    def result(status: SynthesisStatus, proposals: Vector[ClaimProposal] = Vector.empty) =
      SynthesisResult(proposals, status, attempt, inputTokens, outputTokens, truncated)
    def add(total: Option[Int], observed: Option[Int]): Option[Int] =
      observed.filter(n => n >= 0 && n <= 1000000).fold(total)(n => Some(total.getOrElse(0) + n))
    while attempt < limits.maxAttempts do
      attempt += 1
      val reply =
        try model.complete(input)
        catch case NonFatal(_) => Left(QueryIssue.Unavailable("synthesis model failed"))
      reply match
        case Left(_)         => return result(ModelUnavailable)
        case Right(response) =>
          inputTokens = add(inputTokens, response.inputTokens)
          outputTokens = add(outputTokens, response.outputTokens)
          if response.text != null && response.text.length <= limits.maxOutputBytes &&
            bytes(response.text) <= limits.maxOutputBytes &&
            response.outputTokens.forall(n => n >= 0 && n <= limits.maxOutputTokens)
          then
            StrictModelJson.decode(response.text, limits.maxClaims) match
              case Some(proposals) => return result(Proposed, proposals)
              case None            => ()
    result(MalformedOutput)

  private def bytes(value: String): Int = value.getBytes(UTF_8).length

private object StrictModelJson:
  def encode(proposal: ClaimProposal): ujson.Obj =
    ujson.Obj(
      "field" -> proposal.field.wire,
      "subjects" -> ujson.Arr.from(proposal.subjects),
      "scope" -> proposal.scope.fold[ujson.Value](ujson.Null)(s =>
        ujson.Obj(
          "runId" -> s.runId,
          "metricVersion" -> s.metricVersion,
          "startYear" -> s.window.start,
          "endYear" -> s.window.end
        )
      ),
      "value" -> proposal.value,
      "evidenceIds" -> ujson.Arr.from(proposal.evidenceIds)
    )

  /** Check exact keys, domains and bounds from the v1 schema before constructing proposals. */
  def decode(body: String, maxClaims: Int): Option[Vector[ClaimProposal]] =
    try
      val root = read(body)
      keys(root, "schemaVersion", "claims")
      require(root("schemaVersion").str == SynthesisAssets.SchemaVersion)
      val claims = root("claims").arr
      require(claims.size <= maxClaims)
      Some(claims.toVector.map { claim =>
        keys(claim, "field", "subjects", "scope", "value", "evidenceIds")
        val field = ClaimField.fromWire(claim("field").str).get
        val subjects = strings(claim("subjects"), 9)
        val ids = strings(claim("evidenceIds"), 16)
        require(ids.distinct == ids && ids.forall(StableIds.isEvidenceId))
        val scope = Option.when(claim("scope") != ujson.Null) {
          val value = claim("scope")
          keys(value, "runId", "metricVersion", "startYear", "endYear")
          val start = value("startYear").num
          val end = value("endYear").num
          require(start.isWhole && end.isWhole && start >= 1000 && start <= end && end <= 9999)
          val parsed = GraphScope(
            value("runId").str,
            value("metricVersion").str,
            YearWindow(start.toInt, end.toInt)
          )
          require(parsed.valid)
          parsed
        }
        val value = string(claim("value"))
        ClaimProposal(field, subjects, scope, value, ids)
      })
    catch case NonFatal(_) => None

  private def keys(json: ujson.Value, expected: String*): Unit =
    require(json.obj.keySet == expected.toSet)

  private def string(json: ujson.Value): String =
    val value = json.str
    require(value.nonEmpty && value.length <= 2048 && ExportHashFields.valid(value))
    value

  private def strings(json: ujson.Value, maxItems: Int): Vector[String] =
    require(json.arr.nonEmpty && json.arr.size <= maxItems)
    json.arr.toVector.map(string)

  def read(body: String): ujson.Value =
    ujson.transform(body, new BoundedJson(0))

  /** The ordinary AST visitor overwrites duplicate object keys. Reject them and bound nesting
    * before constructing an AST, including in fields later rejected by the schema.
    */
  private final class BoundedJson(depth: Int) extends ujson.JsVisitor[ujson.Value, ujson.Value]:
    override def visitNull(index: Int) = ujson.Null
    override def visitTrue(index: Int) = ujson.Bool(true)
    override def visitFalse(index: Int) = ujson.Bool(false)
    override def visitString(s: CharSequence, index: Int) = ujson.Str(s.toString)
    override def visitFloat64StringParts(
        s: CharSequence,
        decimal: Int,
        exponent: Int,
        index: Int
    ) =
      require(decimal < 0 && exponent < 0, "expected an integer literal")
      ujson.Num(s.toString.toInt)
    override def visitJsonableObject(
        length: Int,
        index: Int
    ): ObjVisitor[ujson.Value, ujson.Value] =
      require(depth < 16, "JSON nesting limit")
      val output = ujson.Obj()
      new ObjVisitor[ujson.Value, ujson.Value]:
        private var key = ""
        override def subVisitor: Visitor[?, ?] = new BoundedJson(depth + 1)
        override def visitKey(index: Int): Visitor[?, ?] = ujson.Value
        override def visitKeyValue(value: Any): Unit =
          key = value.asInstanceOf[ujson.Value].str
          require(!output.obj.contains(key), "duplicate JSON key")
        override def visitValue(value: ujson.Value, index: Int): Unit = output(key) = value
        override def visitEnd(index: Int): ujson.Value = output
    override def visitArray(length: Int, index: Int): ArrVisitor[ujson.Value, ujson.Value] =
      require(depth < 16, "JSON nesting limit")
      val output = ujson.Arr()
      new ArrVisitor[ujson.Value, ujson.Value]:
        override def subVisitor: Visitor[?, ?] = new BoundedJson(depth + 1)
        override def visitValue(value: ujson.Value, index: Int): Unit =
          output.arr += value
          ()
        override def visitEnd(index: Int): ujson.Value = output
