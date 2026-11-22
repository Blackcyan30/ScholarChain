package scholarchain.core.validation

import scholarchain.core.ids.{ExternalIds, IdHash, Normalization, StableIds}
import scholarchain.core.model.*

/** Validation rule families. */
enum Rule:
  /** Provenance absent or incomplete: no source record, no run, no snapshot for an external source,
    * or neither policy nor prompt version.
    */
  case MissingProvenance

  /** A confidence that is not a finite number in [0, 1]. */
  case ConfidenceOutOfRange

  /** A stable or external identifier not in its normal form, or of the wrong kind. */
  case MalformedId

  /** A stable ID that differs from the one its formula derives from the record's own fields. */
  case IdMismatch

  /** An undirected pair not in canonical order (first < second), or a self-pair. */
  case PairOrder

  /** A time window whose start year exceeds its end year, or a year outside its window. */
  case TimeWindow

  /** A required value that is empty or blank. */
  case Required

  /** A number outside its allowed range (negative count, non-finite score). */
  case Range

  /** Fields of one record that contradict each other. */
  case Consistency

/** One violated rule at a field path such as `authors[0].provenance.runId`. */
final case class ValidationError(path: String, rule: Rule, message: String):
  def render: String = s"$path [$rule]: $message"

trait Validator[T]:
  def validate(t: T): Vector[ValidationError]

/** Accumulates errors for one record. */
final class Checks private (prefix: String):
  private val buf = Vector.newBuilder[ValidationError]

  private def path(field: String) = if prefix.isEmpty then field else s"$prefix.$field"

  def fail(field: String, rule: Rule, msg: String): Unit =
    buf += ValidationError(path(field), rule, msg)

  def check(ok: Boolean, field: String, rule: Rule, msg: => String): Unit =
    if !ok then fail(field, rule, msg)

  def nested(field: String, errs: Vector[ValidationError]): Unit =
    errs.foreach(e => buf += e.copy(path = s"${path(field)}.${e.path}"))

  def notBlank(field: String, v: String): Unit =
    check(v.trim.nonEmpty, field, Rule.Required, "must not be blank")

  def optNotBlank(field: String, v: Option[String]): Unit = v.foreach(notBlank(field, _))

  def id(field: String, v: String, valid: String => Boolean, what: String): Unit =
    check(valid(v), field, Rule.MalformedId, s"'$v' is not a valid $what")

  def optId(field: String, v: Option[String], valid: String => Boolean, what: String): Unit =
    v.foreach(id(field, _, valid, what))

  def ids(field: String, vs: Seq[String], valid: String => Boolean, what: String): Unit =
    vs.zipWithIndex.foreach((v, i) => id(s"$field[$i]", v, valid, what))

  def distinct(field: String, vs: Seq[String]): Unit =
    check(vs.distinct.size == vs.size, field, Rule.Consistency, "must not contain duplicates")

  def confidence(field: String, v: Double): Unit =
    check(
      !v.isNaN && v >= 0.0 && v <= 1.0,
      field,
      Rule.ConfidenceOutOfRange,
      s"$v is outside [0, 1]"
    )

  def finite(field: String, v: Double): Unit =
    check(!v.isNaN && !v.isInfinite, field, Rule.Range, s"$v is not finite")

  def nonNegative(field: String, v: Double): Unit =
    check(!v.isNaN && !v.isInfinite && v >= 0, field, Rule.Range, s"$v must be finite and >= 0")

  def window(startField: String, start: Int, end: Int): Unit =
    check(start <= end, startField, Rule.TimeWindow, s"start year $start exceeds end year $end")

  def pair(field: String, first: String, second: String): Unit =
    check(
      StableIds.isCanonicalPair(first, second),
      field,
      Rule.PairOrder,
      s"pair ('$first', '$second') must be distinct and in ascending order"
    )

  def result: Vector[ValidationError] = buf.result()

object Checks:
  def apply(prefix: String = ""): Checks = new Checks(prefix)

  def nestedAll[T](c: Checks, field: String, xs: Seq[T])(using v: Validator[T]): Unit =
    xs.zipWithIndex.foreach((x, i) => c.nested(s"$field[$i]", v.validate(x)))

/** Entry point: `Validation.validate(record)`. */
object Validation:
  def validate[T](t: T)(using v: Validator[T]): Either[Vector[ValidationError], T] =
    val errs = v.validate(t)
    if errs.isEmpty then Right(t) else Left(errs)

  def errors[T](t: T)(using v: Validator[T]): Vector[ValidationError] = v.validate(t)

/** Validators of every record type, found by implicit scope (no import needed). */
object Validator:
  import Checks.nestedAll

  private def validator[T](f: (T, Checks) => Unit): Validator[T] = t =>
    val c = Checks()
    f(t, c)
    c.result

  private def isOpenAlexAuthor(s: String) =
    ExternalIds.isOpenAlex(s, Set(ExternalIds.OpenAlexAuthor))
  private val CountryCode = "^[A-Z]{2}$".r
  private val FeatureName = "^[a-z][A-Za-z0-9]*$".r

  given provenance: Validator[Provenance] = validator { (p, c) =>
    c.check(p.sourceRecordIds.nonEmpty, "sourceRecordIds", Rule.MissingProvenance, "is empty")
    p.sourceRecordIds.zipWithIndex.foreach((s, i) =>
      c.check(s.trim.nonEmpty, s"sourceRecordIds[$i]", Rule.MissingProvenance, "is blank")
    )
    if p.sourceType == SourceType.ScholarChain then
      c.ids("sourceRecordIds", p.sourceRecordIds, StableIds.isStableId, "stable ID")
    if p.runId.trim.isEmpty then c.fail("runId", Rule.MissingProvenance, "is blank")
    else c.id("runId", p.runId, StableIds.isRunId, "run ID")
    p.snapshotId match
      case None =>
        c.check(
          p.sourceType == SourceType.ScholarChain,
          "snapshotId",
          Rule.MissingProvenance,
          s"is required for source ${p.sourceType.wire}"
        )
      case Some(s) => c.id("snapshotId", s, StableIds.isSnapshotId, "snapshot ID")
    c.check(
      p.policyVersion.exists(_.trim.nonEmpty) || p.promptVersion.exists(_.trim.nonEmpty),
      "policyVersion",
      Rule.MissingProvenance,
      "a policy version or a prompt version is required"
    )
    c.optNotBlank("policyVersion", p.policyVersion)
    c.optNotBlank("promptVersion", p.promptVersion)
  }

  given authorMention: Validator[AuthorMention] = validator { (m, c) =>
    c.id("mentionId", m.mentionId, StableIds.isMentionId, "mention ID")
    c.id("workId", m.workId, StableIds.isWorkId, "work ID")
    c.check(m.position >= 0, "position", Rule.Range, "must be >= 0")
    c.notBlank("rawName", m.rawName)
    c.notBlank("normalizedName", m.normalizedName)
    c.check(
      Normalization.name(m.normalizedName) == m.normalizedName,
      "normalizedName",
      Rule.Consistency,
      "is not in Normalization.name form"
    )
    c.optId("orcid", m.orcid, ExternalIds.isOrcid, "ORCID")
    c.optId("dblpPersonKey", m.dblpPersonKey, ExternalIds.isDblpPersonKey, "DBLP person key")
    c.optId("openAlexAuthorId", m.openAlexAuthorId, isOpenAlexAuthor, "OpenAlex author ID")
    c.ids("institutionIds", m.institutionIds, StableIds.isInstitutionId, "institution ID")
    c.nested("provenance", provenance.validate(m.provenance))
  }

  given workRecord: Validator[WorkRecord] = validator { (w, c) =>
    c.id("workId", w.workId, StableIds.isWorkId, "work ID")
    StableIds.normalizeWorkSourceId(w.source, w.sourceRecordId) match
      case Right(n) if n == w.sourceRecordId =>
        StableIds
          .workId(w.source, w.sourceRecordId)
          .foreach(expected =>
            if StableIds.isWorkId(w.workId) && !w.workId.startsWith("work:sc1:") then
              c.check(w.workId == expected, "workId", Rule.IdMismatch, s"expected $expected")
          )
      case Right(n) =>
        c.fail("sourceRecordId", Rule.MalformedId, s"not in normal form; expected '$n'")
      case Left(e) => c.fail("sourceRecordId", Rule.MalformedId, e.message)
    c.check(
      w.provenance.sourceType == w.source,
      "source",
      Rule.Consistency,
      "differs from provenance.sourceType"
    )
    c.notBlank("title", w.title)
    c.check(
      w.normalizedTitle == Normalization.title(w.title) && w.normalizedTitle.nonEmpty,
      "normalizedTitle",
      Rule.Consistency,
      "must equal Normalization.title(title) and not be empty"
    )
    c.optId("venueId", w.venueId, StableIds.isVenueId, "venue ID")
    c.optId("doi", w.doi, ExternalIds.isDoi, "DOI")
    c.optId("arxivId", w.arxivId, ExternalIds.isArxiv, "arXiv ID")
    c.optNotBlank("abstractTextRef", w.abstractTextRef)
    nestedAll(c, "authors", w.authors)
    w.authors.zipWithIndex.foreach((a, i) =>
      c.check(a.workId == w.workId, s"authors[$i].workId", Rule.Consistency, "differs from workId")
      c.check(a.position == i, s"authors[$i].position", Rule.Consistency, s"must be $i")
    )
    c.nested("provenance", provenance.validate(w.provenance))
  }

  given canonicalResearcher: Validator[CanonicalResearcher] = validator { (r, c) =>
    c.id("researcherId", r.researcherId, StableIds.isResearcherId, "researcher ID")
    c.notBlank("displayName", r.displayName)
    c.check(
      r.normalizedName.nonEmpty && Normalization.name(r.normalizedName) == r.normalizedName,
      "normalizedName",
      Rule.Consistency,
      "must be non-empty and in Normalization.name form"
    )
    c.optId("orcid", r.orcid, ExternalIds.isOrcid, "ORCID")
    if r.researcherId.startsWith("researcher:orcid:") then
      c.check(
        r.orcid.contains(r.researcherId.stripPrefix("researcher:orcid:")),
        "orcid",
        Rule.Consistency,
        "must equal the ORCID in researcherId"
      )
    c.ids("dblpPersonKeys", r.dblpPersonKeys, ExternalIds.isDblpPersonKey, "DBLP person key")
    c.ids("openAlexAuthorIds", r.openAlexAuthorIds, isOpenAlexAuthor, "OpenAlex author ID")
    c.ids("mentionIds", r.mentionIds, StableIds.isMentionId, "mention ID")
    c.distinct("mentionIds", r.mentionIds)
    c.ids("institutionIds", r.institutionIds, StableIds.isInstitutionId, "institution ID")
    c.nested("provenance", provenance.validate(r.provenance))
  }

  given authorshipRecord: Validator[AuthorshipRecord] = validator { (a, c) =>
    c.id("researcherId", a.researcherId, StableIds.isResearcherId, "researcher ID")
    c.id("workId", a.workId, StableIds.isWorkId, "work ID")
    c.id("mentionId", a.mentionId, StableIds.isMentionId, "mention ID")
    c.check(a.position >= 0, "position", Rule.Range, "must be >= 0")
    c.confidence("matchConfidence", a.matchConfidence)
    c.nested("provenance", provenance.validate(a.provenance))
  }

  given publicationTeam: Validator[PublicationTeam] = validator { (t, c) =>
    c.id("workId", t.workId, StableIds.isWorkId, "work ID")
    c.check(t.researcherIds.nonEmpty, "researcherIds", Rule.Required, "must not be empty")
    c.ids("researcherIds", t.researcherIds, StableIds.isResearcherId, "researcher ID")
    c.distinct("researcherIds", t.researcherIds)
    c.check(
      t.teamSize == t.researcherIds.size,
      "teamSize",
      Rule.Consistency,
      s"must equal the number of researcherIds (${t.researcherIds.size})"
    )
    c.ids("mentionIds", t.mentionIds, StableIds.isMentionId, "mention ID")
    c.distinct("mentionIds", t.mentionIds)
    c.check(
      t.mentionIds.size == t.researcherIds.size,
      "mentionIds",
      Rule.Consistency,
      s"must align with researcherIds (${t.researcherIds.size} entries)"
    )
    c.check(
      t.positions.size == t.researcherIds.size,
      "positions",
      Rule.Consistency,
      s"must align with researcherIds (${t.researcherIds.size} entries)"
    )
    t.positions.zipWithIndex.foreach((p, i) =>
      c.check(p >= 0, s"positions[$i]", Rule.Range, "must be >= 0")
    )
    c.check(
      t.positions.zip(t.positions.drop(1)).forall((a, b) => a < b),
      "positions",
      Rule.Consistency,
      "must strictly ascend (author order)"
    )
    c.nested("provenance", provenance.validate(t.provenance))
  }

  given coauthorPairCandidate: Validator[CoauthorPairCandidate] = validator { (p, c) =>
    c.id("researcherA", p.researcherA, StableIds.isResearcherId, "researcher ID")
    c.id("researcherB", p.researcherB, StableIds.isResearcherId, "researcher ID")
    c.pair("researcherA", p.researcherA, p.researcherB)
    c.id("workId", p.workId, StableIds.isWorkId, "work ID")
    c.id("mentionIdA", p.mentionIdA, StableIds.isMentionId, "mention ID")
    c.id("mentionIdB", p.mentionIdB, StableIds.isMentionId, "mention ID")
    c.check(p.positionA >= 0, "positionA", Rule.Range, "must be >= 0")
    c.check(p.positionB >= 0, "positionB", Rule.Range, "must be >= 0")
    c.check(
      p.mentionIdA != p.mentionIdB,
      "mentionIdB",
      Rule.Consistency,
      "must differ from mentionIdA"
    )
    c.check(
      p.positionA != p.positionB,
      "positionB",
      Rule.Consistency,
      "must differ from positionA (both mentions are on one work)"
    )
    c.nested("provenance", provenance.validate(p.provenance))
  }

  given coauthorEdge: Validator[CoauthorEdge] = validator { (e, c) =>
    val idsOk = StableIds.isResearcherId(e.researcherA) && StableIds.isResearcherId(e.researcherB)
    c.id("edgeId", e.edgeId, StableIds.isCoauthorEdgeId, "coauthor edge ID")
    c.id("researcherA", e.researcherA, StableIds.isResearcherId, "researcher ID")
    c.id("researcherB", e.researcherB, StableIds.isResearcherId, "researcher ID")
    c.pair("researcherA", e.researcherA, e.researcherB)
    c.check(e.jointPublicationCount >= 1, "jointPublicationCount", Rule.Range, "must be >= 1")
    c.window("windowStartYear", e.windowStartYear, e.windowEndYear)
    c.check(
      e.firstCollaborationYear <= e.lastCollaborationYear,
      "firstCollaborationYear",
      Rule.TimeWindow,
      s"first year ${e.firstCollaborationYear} exceeds last year ${e.lastCollaborationYear}"
    )
    c.check(
      e.firstCollaborationYear >= e.windowStartYear && e.lastCollaborationYear <= e.windowEndYear,
      "firstCollaborationYear",
      Rule.TimeWindow,
      "collaboration years must lie inside the window"
    )
    c.check(
      e.representativeWorkIds.nonEmpty &&
        e.representativeWorkIds.size.toLong <= e.jointPublicationCount,
      "representativeWorkIds",
      Rule.Consistency,
      "must be non-empty and no longer than jointPublicationCount"
    )
    c.ids("representativeWorkIds", e.representativeWorkIds, StableIds.isWorkId, "work ID")
    c.distinct("representativeWorkIds", e.representativeWorkIds)
    c.nested("provenance", provenance.validate(e.provenance))
    for
      policy <- e.provenance.policyVersion.filter(_.trim.nonEmpty)
      if idsOk && e.researcherA != e.researcherB && e.windowStartYear <= e.windowEndYear
    do
      val expected = StableIds.coauthorEdgeId(
        e.researcherA,
        e.researcherB,
        e.windowStartYear,
        e.windowEndYear,
        policy
      )
      c.check(e.edgeId == expected, "edgeId", Rule.IdMismatch, s"expected $expected")
  }

  given researcherMetrics: Validator[ResearcherMetrics] = validator { (m, c) =>
    c.id("researcherId", m.researcherId, StableIds.isResearcherId, "researcher ID")
    c.check(m.publicationCount >= 0, "publicationCount", Rule.Range, "must be >= 0")
    c.check(m.distinctCoauthorCount >= 0, "distinctCoauthorCount", Rule.Range, "must be >= 0")
    c.check(
      m.totalCoauthorOccurrences >= m.distinctCoauthorCount,
      "totalCoauthorOccurrences",
      Rule.Consistency,
      "must be >= distinctCoauthorCount"
    )
    c.nonNegative("averageCoauthorsPerPaper", m.averageCoauthorsPerPaper)
    c.check(m.maximumCoauthorsOnOnePaper >= 0, "maximumCoauthorsOnOnePaper", Rule.Range, ">= 0")
    c.ids("maximumTeamWorkIds", m.maximumTeamWorkIds, StableIds.isWorkId, "work ID")
    c.nonNegative("weightedDegree", m.weightedDegree)
    c.notBlank("componentId", m.componentId)
    c.check(m.componentSize >= 1, "componentSize", Rule.Range, "must be >= 1")
    c.optNotBlank("communityId", m.communityId)
    m.bridgeScore.foreach(c.finite("bridgeScore", _))
    m.coreness.foreach(k => c.check(k >= 0, "coreness", Rule.Range, "must be >= 0"))
    c.window("windowStartYear", m.windowStartYear, m.windowEndYear)
    c.nested("provenance", provenance.validate(m.provenance))
  }

  given venue: Validator[Venue] = validator { (v, c) =>
    c.id("venueId", v.venueId, StableIds.isVenueId, "venue ID")
    c.notBlank("name", v.name)
    c.optNotBlank("acronym", v.acronym)
    c.nested("provenance", provenance.validate(v.provenance))
  }

  given institution: Validator[Institution] = validator { (i, c) =>
    c.id("institutionId", i.institutionId, StableIds.isInstitutionId, "institution ID")
    c.notBlank("name", i.name)
    c.optId("rorId", i.rorId, ExternalIds.isRor, "ROR ID")
    if i.institutionId.startsWith("institution:ror:") then
      c.check(
        i.rorId.contains(i.institutionId.stripPrefix("institution:ror:")),
        "rorId",
        Rule.Consistency,
        "must equal the ROR ID in institutionId"
      )
    i.countryCode.foreach(cc =>
      c.check(CountryCode.matches(cc), "countryCode", Rule.MalformedId, "expected [A-Z]{2}")
    )
    c.nested("provenance", provenance.validate(i.provenance))
  }

  given topic: Validator[Topic] = validator { (t, c) =>
    c.id("topicId", t.topicId, StableIds.isTopicId, "topic ID")
    c.notBlank("label", t.label)
    c.check(
      t.normalizedLabel.nonEmpty && t.normalizedLabel == Normalization.label(t.label),
      "normalizedLabel",
      Rule.Consistency,
      "must equal Normalization.label(label) and not be empty"
    )
    c.optId("parentTopicId", t.parentTopicId, StableIds.isTopicId, "topic ID")
    c.check(!t.parentTopicId.contains(t.topicId), "parentTopicId", Rule.Consistency, "is itself")
    c.nested("provenance", provenance.validate(t.provenance))
  }

  given matchDecision: Validator[MatchDecision] = validator { (d, c) =>
    c.id("sourceId", d.sourceId, StableIds.isStableId, "stable ID")
    c.id("targetId", d.targetId, StableIds.isStableId, "stable ID")
    c.check(d.sourceId != d.targetId, "targetId", Rule.Consistency, "must differ from sourceId")
    d.features.toSeq.sortBy(_._1).foreach((k, v) => c.finite(s"features.$k", v))
    c.check(d.features.keys.forall(_.trim.nonEmpty), "features", Rule.Required, "blank feature")
    d.rulesFired.zipWithIndex.foreach((r, i) => c.notBlank(s"rulesFired[$i]", r))
    c.confidence("confidence", d.confidence)
    c.check(d.reasonCodes.nonEmpty, "reasonCodes", Rule.Required, "must not be empty")
    d.reasonCodes.zipWithIndex.foreach((r, i) => c.notBlank(s"reasonCodes[$i]", r))
    c.optNotBlank("modelId", d.modelId)
    c.check(
      d.modelId.isDefined == d.provenance.promptVersion.isDefined,
      "modelId",
      Rule.Consistency,
      "modelId and provenance.promptVersion are both present (LLM decision) or both absent"
    )
    c.check(
      d.provenance.policyVersion.exists(_.trim.nonEmpty),
      "provenance.policyVersion",
      Rule.MissingProvenance,
      "a match decision needs its policy version"
    )
    c.nested("provenance", provenance.validate(d.provenance))
  }

  given graphNode: Validator[GraphNode] = validator { (n, c) =>
    c.check(
      StableIds.isNodeIdOf(n.nodeClass, n.nodeId),
      "nodeId",
      Rule.MalformedId,
      s"'${n.nodeId}' is not a valid ${n.nodeClass.wire} ID"
    )
    c.notBlank("label", n.label)
    c.check(n.properties.keys.forall(_.trim.nonEmpty), "properties", Rule.Required, "blank key")
    c.nested("provenance", provenance.validate(n.provenance))
  }

  /** Allowed (from, to) node classes per edge class; None means any node class. */
  private def endpointClasses(e: EdgeClass): (Option[Set[NodeClass]], Option[Set[NodeClass]]) =
    import NodeClass.*
    e match
      case EdgeClass.Authored       => (Some(Set(Researcher)), Some(Set(Work)))
      case EdgeClass.ResolvesTo     => (Some(Set(AuthorMention)), Some(Set(Researcher)))
      case EdgeClass.CoauthoredWith => (Some(Set(Researcher)), Some(Set(Researcher)))
      case EdgeClass.PublishedIn    => (Some(Set(Work)), Some(Set(Venue)))
      case EdgeClass.AffiliatedWith =>
        (Some(Set(Researcher, AuthorMention)), Some(Set(Institution)))
      case EdgeClass.HasTopic => (Some(Set(Work, Researcher)), Some(Set(Topic)))
      case EdgeClass.DerivedFrom | EdgeClass.SupportedBy => (None, None)

  /** Property keys every COAUTHORED_WITH edge carries. */
  val CoauthoredWithKeys: Vector[String] = Vector(
    "jointPublicationCount",
    "firstCollaborationYear",
    "lastCollaborationYear",
    "coauthorEdgeId"
  )

  given graphEdge: Validator[GraphEdge] = validator { (e, c) =>
    c.id("edgeId", e.edgeId, StableIds.isGraphEdgeId, "graph edge ID")
    val (fromOk, toOk) = endpointClasses(e.edgeType)
    def endpoint(field: String, id: String, allowed: Option[Set[NodeClass]]) =
      StableIds.nodeClassOf(id) match
        case None     => c.fail(field, Rule.MalformedId, s"'$id' is not a node ID")
        case Some(nc) =>
          c.check(
            allowed.forall(_.contains(nc)),
            field,
            Rule.MalformedId,
            s"${nc.wire} is not an allowed endpoint of ${e.edgeType.wire}"
          )
    endpoint("fromId", e.fromId, fromOk)
    endpoint("toId", e.toId, toOk)
    if e.edgeType.undirected then
      c.pair("fromId", e.fromId, e.toId)
      CoauthoredWithKeys.foreach(k =>
        c.check(e.properties.contains(k), s"properties.$k", Rule.Required, "is missing")
      )
      val first = e.properties.get("firstCollaborationYear").flatMap(_.toIntOption)
      val last = e.properties.get("lastCollaborationYear").flatMap(_.toIntOption)
      (first, last) match
        case (Some(f), Some(l)) =>
          c.check(f <= l, "properties.firstCollaborationYear", Rule.TimeWindow, s"$f > $l")
        case _ =>
          c.fail("properties", Rule.Consistency, "collaboration years must be integers")
      c.check(
        e.properties.get("jointPublicationCount").flatMap(_.toLongOption).exists(_ >= 1),
        "properties.jointPublicationCount",
        Rule.Range,
        "must be an integer >= 1"
      )
      c.check(
        e.properties.get("coauthorEdgeId").exists(StableIds.isCoauthorEdgeId),
        "properties.coauthorEdgeId",
        Rule.MalformedId,
        "must be a coauthor edge ID"
      )
    c.nested("provenance", provenance.validate(e.provenance))
    for
      policy <- e.provenance.policyVersion.filter(_.trim.nonEmpty)
      if StableIds.isNodeId(e.fromId) && StableIds.isNodeId(e.toId) && e.fromId != e.toId
      if e.provenance.sourceRecordIds.nonEmpty && e.provenance.sourceRecordIds.forall(_.nonEmpty)
    do
      val expected = StableIds.graphEdgeId(
        e.edgeType,
        e.fromId,
        e.toId,
        policy,
        e.provenance.sourceRecordIds
      )
      c.check(e.edgeId == expected, "edgeId", Rule.IdMismatch, s"expected $expected")
  }

  given evidenceItem: Validator[EvidenceItem] = validator { (e, c) =>
    c.id("evidenceId", e.evidenceId, StableIds.isEvidenceId, "evidence ID")
    c.optId("workId", e.workId, StableIds.isWorkId, "work ID")
    c.ids("subjectIds", e.subjectIds, StableIds.isStableId, "stable ID")
    c.notBlank("sourceUri", e.sourceUri)
    c.optId("chunkId", e.chunkId, StableIds.isChunkId, "chunk ID")
    e.graphPath.foreach { p =>
      c.check(p.size >= 2, "graphPath", Rule.Consistency, "a path has at least two nodes")
      c.ids("graphPath", p, StableIds.isNodeId, "node ID")
    }
    c.finite("score", e.score)
    c.optNotBlank("text", e.text)
    if e.evidenceType == EvidenceType.TextChunk then
      c.check(e.chunkId.isDefined, "chunkId", Rule.Required, "TEXT_CHUNK evidence needs chunkId")
    if e.evidenceType == EvidenceType.GraphPath then
      c.check(e.graphPath.isDefined, "graphPath", Rule.Required, "GRAPH_PATH needs graphPath")
    c.nested("provenance", provenance.validate(e.provenance))
    if e.sourceUri.nonEmpty && e.workId.forall(_.nonEmpty) && e.chunkId.forall(_.nonEmpty) then
      val expected =
        StableIds.evidenceId(e.evidenceType, e.workId, e.sourceUri, e.chunkId, e.graphPath)
      c.check(e.evidenceId == expected, "evidenceId", Rule.IdMismatch, s"expected $expected")
  }

  given evidenceBundle: Validator[EvidenceBundle] = validator { (b, c) =>
    c.id("bundleId", b.bundleId, StableIds.isBundleId, "bundle ID")
    c.id("queryId", b.queryId, StableIds.isQueryId, "query ID")
    nestedAll(c, "items", b.items)
    c.distinct("items", b.items.map(_.evidenceId))
    c.nested("provenance", provenance.validate(b.provenance))
    if StableIds.isQueryId(b.queryId) then
      val expected = StableIds.evidenceBundleId(b.queryId, b.items.map(_.evidenceId))
      c.check(b.bundleId == expected, "bundleId", Rule.IdMismatch, s"expected $expected")
  }

  given queryPlan: Validator[QueryPlan] = validator { (q, c) =>
    c.id("queryId", q.queryId, StableIds.isQueryId, "query ID")
    c.notBlank("question", q.question)
    c.check(q.operations.nonEmpty, "operations", Rule.Required, "must not be empty")
    c.distinct("operations", q.operations.map(_.wire))
    c.ids("seedEntityIds", q.seedEntityIds, StableIds.isStableId, "stable ID")
    if q.operations.contains(QueryOperation.ResearcherRanking) then
      c.check(q.rankingMetric.isDefined, "rankingMetric", Rule.Required, "ranking needs a metric")
    (q.windowStartYear, q.windowEndYear) match
      case (Some(s), Some(e)) => c.window("windowStartYear", s, e)
      case (None, None)       => ()
      case _                  =>
        c.fail("windowStartYear", Rule.TimeWindow, "a window has both years or neither")
    c.check(q.parameters.keys.forall(_.trim.nonEmpty), "parameters", Rule.Required, "blank key")
    c.nested("provenance", provenance.validate(q.provenance))
  }

  given answerClaim: Validator[AnswerClaim] = validator { (a, c) =>
    c.id("claimId", a.claimId, StableIds.isClaimId, "claim ID")
    c.notBlank("text", a.text)
    c.ids("evidenceIds", a.evidenceIds, StableIds.isEvidenceId, "evidence ID")
    c.distinct("evidenceIds", a.evidenceIds)
    val needsEvidence = a.verificationStatus == VerificationStatus.Verified ||
      a.verificationStatus == VerificationStatus.PartiallySupported
    if needsEvidence then
      c.check(
        a.evidenceIds.nonEmpty,
        "evidenceIds",
        Rule.Consistency,
        s"a ${a.verificationStatus.wire} claim needs evidence"
      )
    c.optNotBlank("uncertainty", a.uncertainty)
    c.nested("provenance", provenance.validate(a.provenance))
  }

  given answerResponse: Validator[AnswerResponse] = validator { (r, c) =>
    c.id("queryId", r.queryId, StableIds.isQueryId, "query ID")
    c.notBlank("answer", r.answer)
    nestedAll(c, "claims", r.claims)
    c.ids("evidenceIds", r.evidenceIds, StableIds.isEvidenceId, "evidence ID")
    c.distinct("evidenceIds", r.evidenceIds)
    c.distinct("claims", r.claims.map(_.claimId))
    val known = r.evidenceIds.toSet
    r.claims.zipWithIndex.foreach((cl, i) =>
      cl.evidenceIds.foreach(id =>
        c.check(
          known.contains(id),
          s"claims[$i].evidenceIds",
          Rule.Consistency,
          s"$id is not in the response evidenceIds"
        )
      )
    )
    c.optNotBlank("uncertainty", r.uncertainty)
    if r.abstained then
      c.check(r.uncertainty.isDefined, "uncertainty", Rule.Required, "an abstention explains why")
    c.nested("provenance", provenance.validate(r.provenance))
  }

  given matchCandidate: Validator[MatchCandidate] = validator { (m, c) =>
    val validId: String => Boolean =
      if m.kind == CandidateKind.Researcher then StableIds.isMentionId else StableIds.isWorkId
    val what = if m.kind == CandidateKind.Researcher then "mention ID" else "work ID"
    c.id("candidateId", m.candidateId, StableIds.isMatchCandidateId, "match candidate ID")
    c.id("leftId", m.leftId, validId, what)
    c.id("rightId", m.rightId, validId, what)
    c.pair("leftId", m.leftId, m.rightId)
    c.notBlank("leftSourceRecordId", m.leftSourceRecordId)
    c.notBlank("rightSourceRecordId", m.rightSourceRecordId)
    c.notBlank("blockKey", m.blockKey)
    m.features.zipWithIndex.foreach((f, i) =>
      c.check(
        FeatureName.matches(f.name),
        s"features[$i].name",
        Rule.MalformedId,
        s"'${f.name}' must match ^[a-z][A-Za-z0-9]*$$"
      )
      c.finite(s"features[$i].value", f.value)
    )
    c.check(
      m.features.map(_.name).sliding(2).forall(w => w.size < 2 || w(0).compareTo(w(1)) < 0),
      "features",
      Rule.Consistency,
      "must be strictly ascending by name, no duplicates"
    )
    c.check(
      m.provenance.policyVersion.exists(_.trim.nonEmpty),
      "provenance.policyVersion",
      Rule.MissingProvenance,
      "a match candidate needs its policy version"
    )
    c.check(
      m.provenance.sourceRecordIds == Vector(m.leftId, m.rightId),
      "provenance.sourceRecordIds",
      Rule.Consistency,
      "must be [leftId, rightId]"
    )
    c.nested("provenance", provenance.validate(m.provenance))
    m.provenance.policyVersion.filter(_.trim.nonEmpty).foreach { pv =>
      if m.leftId != m.rightId && m.blockKey.nonEmpty && validId(m.leftId) && validId(m.rightId)
      then
        val expected = StableIds.matchCandidateId(m.kind, m.leftId, m.rightId, m.blockKey, pv)
        c.check(m.candidateId == expected, "candidateId", Rule.IdMismatch, s"expected $expected")
    }
  }

  given exactIdentifierKey: Validator[ExactIdentifierKey] = validator { (k, c) =>
    val valid: String => Boolean = k.idType match
      case ExactIdType.Doi            => ExternalIds.isDoi
      case ExactIdType.Arxiv          => ExternalIds.isArxiv
      case ExactIdType.OpenAlexWork   => ExternalIds.isOpenAlex(_, Set(ExternalIds.OpenAlexWork))
      case ExactIdType.S2Paper        => ExternalIds.isS2PaperId
      case ExactIdType.Orcid          => ExternalIds.isOrcid
      case ExactIdType.OpenAlexAuthor => isOpenAlexAuthor
      case ExactIdType.S2Author       => ExternalIds.isS2AuthorId
      case ExactIdType.DblpPerson     => ExternalIds.isDblpPersonKey
    c.id("idValue", k.idValue, valid, s"${k.idType.wire} value")
    if k.idType.subjectIsWork then c.id("subjectId", k.subjectId, StableIds.isWorkId, "work ID")
    else c.id("subjectId", k.subjectId, StableIds.isMentionId, "mention ID")
    c.nested("provenance", provenance.validate(k.provenance))
  }

  given rejectRecord: Validator[RejectRecord] = validator { (r, c) =>
    c.id("rejectId", r.rejectId, StableIds.isRejectId, "reject ID")
    c.notBlank("stage", r.stage)
    c.notBlank("inputLocation", r.inputLocation)
    c.notBlank("detail", r.detail)
    r.rawExcerpt.foreach(x =>
      c.check(x.length <= 1000, "rawExcerpt", Rule.Range, "at most 1000 characters")
    )
    c.nested("provenance", provenance.validate(r.provenance))
    if r.stage.nonEmpty && r.inputLocation.nonEmpty && StableIds.isRunId(r.provenance.runId) then
      val expected = StableIds.rejectId(
        r.stage,
        r.provenance.sourceType,
        r.inputLocation,
        r.reason,
        r.provenance.runId
      )
      c.check(r.rejectId == expected, "rejectId", Rule.IdMismatch, s"expected $expected")
  }

  given runManifest: Validator[RunManifest] = validator { (m, c) =>
    c.id("runId", m.runId, StableIds.isRunId, "run ID")
    c.notBlank("jobName", m.jobName)
    c.notBlank("codeVersion", m.codeVersion)
    c.check(
      IdHash.TextHashPattern.matches(m.configDigest),
      "configDigest",
      Rule.MalformedId,
      "expected sha256:<64 hex>"
    )
    c.check(m.configVersion >= 1, "configVersion", Rule.Range, "must be >= 1")
    c.check(m.attempt >= 1, "attempt", Rule.Range, "must be >= 1")
    c.ids("inputSnapshotIds", m.inputSnapshotIds, StableIds.isSnapshotId, "snapshot ID")
    c.ids("inputRunIds", m.inputRunIds, StableIds.isRunId, "run ID")
    if m.jobName.nonEmpty && m.codeVersion.nonEmpty && m.configDigest.nonEmpty && m.attempt >= 1
    then
      val expected = StableIds.runId(
        m.jobName,
        m.codeVersion,
        m.configVersion,
        m.configDigest,
        m.attempt,
        m.inputSnapshotIds,
        m.inputRunIds,
        m.parameters
      )
      c.check(m.runId == expected, "runId", Rule.IdMismatch, s"expected $expected")
  }
