package scholarchain.entityresolution

import java.time.Instant
import scholarchain.core.config.EntityResolutionConfig
import scholarchain.core.ids.{Normalization, StableIds}
import scholarchain.core.model.*

private[entityresolution] object BatchFixtures:
  val inputRun = "run:0123456789abcdef0123456789abcdef"
  val run = ResolutionRun("run:fedcba9876543210fedcba9876543210", Instant.EPOCH)
  val policy = ResolutionPolicy(EntityResolutionConfig("batch-test-v1", 0.85, 0.55, 0.55, 0.80))

  def work(key: String, title: String, name: String, doi: Option[String] = None): WorkRecord =
    val source = SourceType.Dblp
    val native = s"conf/example/$key"
    val id = StableIds.workId(source, native).toOption.get
    val provenance =
      Provenance(
        source,
        Vector(native),
        Some("snapshot:dblp:sample"),
        inputRun,
        Some("fixture"),
        None
      )
    val author = AuthorMention(
      StableIds.mentionId(source, native, 0),
      id,
      0,
      name,
      Normalization.name(name),
      None,
      None,
      None,
      Vector.empty,
      provenance
    )
    WorkRecord(
      id,
      source,
      native,
      title,
      Normalization.title(title),
      Some(2020),
      None,
      doi,
      None,
      Vector(author),
      None,
      provenance
    )

  def pair(
      a: WorkRecord,
      b: WorkRecord,
      block: String = "fixture-block",
      kind: CandidateKind = CandidateKind.Work
  ): MatchCandidate =
    def subject(work: WorkRecord): String =
      if kind == CandidateKind.Researcher then work.authors.head.mentionId else work.workId
    val (left, right) = if subject(a) < subject(b) then (a, b) else (b, a)
    val policyVersion = "candidate-features-v1"
    MatchCandidate(
      StableIds.matchCandidateId(kind, subject(left), subject(right), block, policyVersion),
      kind,
      subject(left),
      subject(right),
      left.source,
      right.source,
      left.sourceRecordId,
      right.sourceRecordId,
      block,
      if kind == CandidateKind.Work then BlockSource.TitleToken else BlockSource.NameFull,
      Vector.empty,
      Provenance(
        SourceType.ScholarChain,
        Vector(subject(left), subject(right)),
        None,
        inputRun,
        Some(policyVersion),
        None
      )
    )

  val first = work("candidate-one", "A graph for coauthors", "Aida Lee")
  val second = work("candidate-two", "A graph for authors", "Aida Lee")
  val evidence = Vector(SubjectEvidence(first), SubjectEvidence(second))
  lazy val ambiguous = policy.evaluate(pair(first, second), run, evidence).toOption.get

  def reply(request: AdjudicationRequest, outcome: String = "accept"): String =
    val reason = outcome match
      case "abstain" => "INSUFFICIENT_EVIDENCE"
      case "reject"  => "DISTINCT_ENTITIES"
      case _         => "SAME_ENTITY"
    ujson.write(
      ujson.Obj(
        "candidateId" -> request.candidateId,
        "sourceId" -> request.sourceId,
        "targetId" -> request.targetId,
        "outcome" -> outcome,
        "citedFields" -> ujson.Arr("titleSimilarity"),
        "confidence" -> 0.9,
        "reasonCodes" -> ujson.Arr(reason)
      )
    )
