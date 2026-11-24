package scholarchain.rag.runtime

import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.core.validation.{ExportValidators, Validator}
import scholarchain.rag.semantic.YearWindow

enum ClaimField(val wire: String):
  case ResearcherName extends ClaimField("RESEARCHER_NAME")
  case PublicationTitle extends ClaimField("PUBLICATION_TITLE")
  case PublicationYear extends ClaimField("PUBLICATION_YEAR")
  case Metric(value: CollaborationMetric) extends ClaimField(value.wire)
  case MaximumTeamWork extends ClaimField("MAXIMUM_TEAM_WORK")
  case Component extends ClaimField("COMPONENT")
  case CommunityMembership extends ClaimField("COMMUNITY_MEMBERSHIP")
  case CommunitySize extends ClaimField("COMMUNITY_SIZE")
  case CrossCommunity extends ClaimField("CROSS_COMMUNITY")
  case Path extends ClaimField("PATH")
  case HopJointPublications extends ClaimField("JOINT_PUBLICATION_COUNT")
  case HopFirstYear extends ClaimField("HOP_FIRST_YEAR")
  case HopLastYear extends ClaimField("HOP_LAST_YEAR")
  case SemanticReference extends ClaimField("SEMANTIC_REFERENCE")

object ClaimField:
  private val fixed = Vector(
    ResearcherName,
    MaximumTeamWork,
    PublicationTitle,
    PublicationYear,
    Component,
    CommunityMembership,
    CommunitySize,
    CrossCommunity,
    Path,
    HopJointPublications,
    HopFirstYear,
    HopLastYear,
    SemanticReference
  )
  private val fields = (fixed ++ CollaborationMetric.values.iterator
    .filter(CollaborationMetrics.supportedRanking)
    .map(Metric.apply)).map(f => f.wire -> f).toMap

  def fromWire(value: String): Option[ClaimField] = fields.get(value)
  private[runtime] def wireValues: Set[String] = fields.keySet

/** Exact strings avoid converting persisted integral values to a JSON double. The field, ordered
  * subject IDs and graph scope determine how to interpret each value.
  */
final case class ClaimProposal(
    field: ClaimField,
    subjects: Vector[String],
    scope: Option[GraphScope],
    value: String,
    evidenceIds: Vector[String]
)

final case class VerificationResult(
    statuses: Vector[VerificationStatus],
    claims: Vector[AnswerClaim],
    supported: Vector[ClaimProposal]
):
  def status: VerificationStatus =
    import VerificationStatus.*
    if statuses.nonEmpty && statuses.forall(_ == Verified) then Verified
    else if statuses.exists(s => s == Verified || s == PartiallySupported) then PartiallySupported
    else if statuses.contains(Conflicting) then Conflicting
    else Unsupported

object ClaimVerificationAgent:
  import ClaimField.*
  import VerificationStatus.*

  private[runtime] final case class GroundedFact(proposal: ClaimProposal, text: String)

  def verify(bundle: RuntimeEvidenceBundle, proposals: Vector[ClaimProposal]): VerificationResult =
    verify(bundle, proposals, _ => true)

  private[runtime] def verify(
      bundle: RuntimeEvidenceBundle,
      proposals: Vector[ClaimProposal],
      eligible: ClaimProposal => Boolean
  ): VerificationResult =
    val candidates = catalog(bundle).filter(fact => eligible(fact.proposal))
    val bySubject = candidates.groupBy(fact => subject(fact.proposal))
    val items = bundle.bundle.items.map(item => item.evidenceId -> item).toMap
    val judgments = proposals.map { proposal =>
      val alternatives = bySubject.getOrElse(subject(proposal), Vector.empty)
      val cited =
        alternatives.filter(fact => proposal.evidenceIds.contains(fact.proposal.evidenceIds.head))
      // Competing scalar values in the same scope must remain visible even when the
      // proposal cites only one of them. Multiple shortest paths can legitimately tie.
      val scalarConflict = proposal.field != Path &&
        alternatives.map(_.proposal.value).distinct.size > 1
      val matching = cited.filter(fact =>
        fact.proposal.subjects == proposal.subjects && fact.proposal.value == proposal.value
      )
      val exact = matching.find(fact =>
        fact.proposal.evidenceIds.toSet == proposal.evidenceIds.toSet &&
          proposal.evidenceIds.distinct == proposal.evidenceIds
      )
      if cited.isEmpty then (Unsupported, None)
      else if scalarConflict || matching.isEmpty then (Conflicting, None)
      else
        exact.fold[(VerificationStatus, Option[GroundedFact])](
          (PartiallySupported, None)
        )(fact => (Verified, Some(fact)))
    }
    val supported = judgments.flatMap(_._2).distinct
    val claims = supported.zipWithIndex.map { (fact, ordinal) =>
      val ids = fact.proposal.evidenceIds
      AnswerClaim(
        StableIds.claimId(bundle.bundle.queryId, ordinal, fact.text),
        fact.text,
        ids,
        Verified,
        None,
        items(ids.head).provenance
      )
    }
    VerificationResult(judgments.map(_._1), claims, supported.map(_.proposal))

  private def subject(proposal: ClaimProposal) =
    val ids =
      if proposal.field == Path then
        proposal.subjects.headOption.toVector ++
          proposal.subjects.lastOption.toVector
      else proposal.subjects
    (proposal.field, ids, proposal.scope)

  private[runtime] def catalog(bundle: RuntimeEvidenceBundle): Vector[GroundedFact] =
    val items = bundle.bundle.items.groupBy(_.evidenceId).collect {
      case (id, Vector(item)) if Validator.evidenceItem.validate(item).isEmpty => id -> item
    }
    val deterministic = bundle.deterministic.groupBy(_.itemId).collect {
      case (id, Vector(entry))
          if items.contains(id) && items(id).evidenceType != EvidenceType.TextChunk =>
        id -> entry.fact
    }
    val fromGraph = bundle.deterministic.flatMap { entry =>
      val id = entry.itemId
      deterministic.get(id).toVector.flatMap { fact =>
        val item = items(id)
        def emit(
            field: ClaimField,
            subjects: Vector[String],
            value: String,
            text: String,
            scope: Option[GraphScope] = None,
            additional: Vector[String] = Vector.empty
        ): GroundedFact =
          val window = scope.fold("")(s => s" in ${s.window.start}-${s.window.end}")
          GroundedFact(
            ClaimProposal(field, subjects, scope, value, id +: additional),
            text + window + "."
          )
        def graph(start: Int, end: Int): Option[GraphScope] =
          item.provenance.policyVersion
            .filter(_ => start <= end)
            .map { version =>
              GraphScope(item.provenance.runId, version, YearWindow(start, end))
            }
            .filter(_.valid)
        fact match
          case DeterministicFact.Identity(identity)
              if item.evidenceType == EvidenceType.MatchDecision &&
                item.subjectIds == Vector(identity.researcher.researcherId) &&
                item.provenance == identity.researcher.provenance &&
                Validator.canonicalResearcher.validate(identity.researcher).isEmpty =>
            val row = identity.researcher
            Vector(
              emit(
                ResearcherName,
                Vector(row.researcherId),
                row.displayName,
                s"${row.researcherId} is recorded as ${inlineLiteral(row.displayName)}"
              )
            )
          case DeterministicFact.Publication(row)
              if item.evidenceType == EvidenceType.Publication &&
                item.workId.contains(row.workId) && item.sourceUri == row.sourceUri &&
                item.provenance == row.provenance && QueryBounds.validYear(row.year) &&
                !row.title.isBlank =>
            val ids = Vector(row.workId)
            Vector(
              emit(
                PublicationTitle,
                ids,
                row.title,
                s"${row.workId} is titled ${inlineLiteral(row.title)}"
              ),
              emit(
                PublicationYear,
                ids,
                row.year.toString,
                s"${row.workId} was published in ${row.year}"
              )
            )
          case DeterministicFact.Metric(metric)
              if item.evidenceType == EvidenceType.Metric && item.sourceUri == metric.sourceUri &&
                item.subjectIds == Vector(metric.record.researcherId) &&
                item.provenance == metric.record.provenance &&
                Validator.researcherMetrics.validate(metric.record).isEmpty =>
            val row = metric.record
            graph(row.windowStartYear, row.windowEndYear).toVector.flatMap { scope =>
              val ids = Vector(row.researcherId)
              val scores = CollaborationMetric.values.toVector.flatMap { field =>
                CollaborationMetrics.score(row, field).map { score =>
                  val value = score.bigDecimal.stripTrailingZeros.toPlainString
                  emit(
                    Metric(field),
                    ids,
                    value,
                    s"${row.researcherId}: ${metricLabel(field)} = $value",
                    Some(scope)
                  )
                }
              }
              val maximumTeamWorks = row.maximumTeamWorkIds.map(workId =>
                emit(
                  MaximumTeamWork,
                  Vector(row.researcherId, workId),
                  workId,
                  s"${row.researcherId} is linked to maximum-team work $workId",
                  Some(scope)
                )
              )
              scores ++ maximumTeamWorks :+ emit(
                Component,
                ids,
                row.componentId,
                s"${row.researcherId} belongs to component ${row.componentId}",
                Some(scope)
              )
            }
          case DeterministicFact.Membership(row)
              if item.evidenceType == EvidenceType.Metric && item.provenance == row.provenance &&
                item.subjectIds == Vector(row.researcherId, row.communityId).distinct &&
                ExportValidators.communityMembership.validate(row).isEmpty =>
            graph(row.windowStartYear, row.windowEndYear).toVector.map(scope =>
              emit(
                CommunityMembership,
                Vector(row.researcherId),
                row.communityId,
                s"${row.researcherId} belongs to community ${row.communityId}",
                Some(scope)
              )
            )
          case DeterministicFact.CommunitySize(row)
              if item.evidenceType == EvidenceType.Metric && item.provenance == row.provenance &&
                item.subjectIds == Vector(row.communityId) &&
                ExportValidators.communitySize.validate(row).isEmpty =>
            graph(row.windowStartYear, row.windowEndYear).toVector.map(scope =>
              emit(
                CommunitySize,
                item.subjectIds,
                row.memberCount.toString,
                s"Community ${row.communityId} has ${row.memberCount} members",
                Some(scope)
              )
            )
          case DeterministicFact.CrossCommunity(row)
              if item.evidenceType == EvidenceType.Metric && item.provenance == row.provenance &&
                item.subjectIds == Vector(row.communityA, row.communityB) &&
                ExportValidators.crossCommunityEdge.validate(row).isEmpty =>
            graph(row.windowStartYear, row.windowEndYear).toVector.map(scope =>
              emit(
                CrossCommunity,
                item.subjectIds,
                row.coauthorEdgeIds.size.toString,
                s"${row.communityA} and ${row.communityB} share ${row.coauthorEdgeIds.size} coauthor edges",
                Some(scope)
              )
            )
          case DeterministicFact.Hop(hop) if validHop(item, hop, deterministic, items) =>
            val pair = Vector(hop.fromId, hop.toId)
            val scope = Some(hop.scope)
            val edge = hop.edge
            val joined = pair.mkString(" and ")
            Vector(
              emit(
                HopJointPublications,
                pair,
                edge.jointPublicationCount.toString,
                s"$joined have ${edge.jointPublicationCount} joint publications",
                scope
              ),
              emit(
                HopFirstYear,
                pair,
                edge.firstCollaborationYear.toString,
                s"$joined first collaborated in ${edge.firstCollaborationYear}",
                scope
              ),
              emit(
                HopLastYear,
                pair,
                edge.lastCollaborationYear.toString,
                s"$joined last collaborated in ${edge.lastCollaborationYear}",
                scope
              )
            )
          case DeterministicFact.Path(path)
              if item.evidenceType == EvidenceType.GraphPath &&
                item.graphPath.contains(path.researcherIds) &&
                path.scope.matches(
                  item.provenance,
                  path.scope.window.start,
                  path.scope.window.end
                ) &&
                validPath(path, deterministic, items) =>
            val size = path.hopEvidenceIds.size
            val label = path.shortestWithinDepth match
              case Some(depth) => s"Shortest collaboration path within depth $depth"
              case None        => "Direct collaboration path"
            Vector(
              emit(
                Path,
                path.researcherIds,
                size.toString,
                s"$label: ${path.researcherIds.mkString(" → ")} ($size hops)",
                Some(path.scope),
                path.hopEvidenceIds
              )
            )
          case _ => Vector.empty
      }
    }
    val descriptive = bundle.descriptive.flatMap { entry =>
      val passage = entry.passage.passage
      items
        .get(entry.itemId)
        .filter(item =>
          item.evidenceType == EvidenceType.TextChunk &&
            item.chunkId.contains(passage.documentId) &&
            item.sourceUri == passage.textS3Uri &&
            item.subjectIds == Vector(passage.entityId) &&
            item.text.contains(passage.excerpt) && !passage.excerpt.isBlank
        )
        .map { _ =>
          val proposal = ClaimProposal(
            SemanticReference,
            Vector(passage.entityId, passage.documentId),
            None,
            passage.documentType,
            Vector(entry.itemId)
          )
          GroundedFact(
            proposal,
            s"Descriptive source excerpt for ${passage.entityId} (unverified source text): " +
              inlineLiteral(passage.excerpt) + "."
          )
        }
    }
    fromGraph ++ descriptive

  /** Encode one displayed value as a reversible inline JSON string. Extra escapes keep source
    * punctuation, layout controls and markup delimiters inside the quotation in plain text.
    */
  private def inlineLiteral(value: String): String =
    val maxCodePoints = 512
    val size = value.codePointCount(0, value.length)
    val end = value.offsetByCodePoints(0, math.min(maxCodePoints, size))
    val markCategories = Set(
      Character.NON_SPACING_MARK.toInt,
      Character.COMBINING_SPACING_MARK.toInt,
      Character.ENCLOSING_MARK.toInt
    )
    val quoted = ujson.write(ujson.Str(value.substring(0, end))).flatMap { c =>
      val unsafeAscii = "<>&[]*_~`|!'".contains(c) || Character.isISOControl(c)
      val unicodeText = Character.isLetterOrDigit(c) ||
        markCategories.contains(Character.getType(c))
      if unsafeAscii || (c > 127 && !unicodeText) then "\\u" + f"${c.toInt}%04x"
      else c.toString
    }
    if size > maxCodePoints then quoted + " (excerpt)" else quoted

  private def validHop(
      item: EvidenceItem,
      hop: HopFact,
      facts: Map[String, DeterministicFact],
      items: Map[String, EvidenceItem]
  ): Boolean =
    item.evidenceType == EvidenceType.CoauthorEdge &&
      item.graphPath.contains(Vector(hop.fromId, hop.toId)) &&
      hop.scope.valid &&
      hop.scope.matches(item.provenance, hop.edge.windowStartYear, hop.edge.windowEndYear) &&
      hop.scope.matches(hop.edge.provenance, hop.edge.windowStartYear, hop.edge.windowEndYear) &&
      Vector(hop.edge.researcherA, hop.edge.researcherB) == Vector(hop.fromId, hop.toId).sorted &&
      Validator.coauthorEdge.validate(hop.edge).isEmpty &&
      hop.relationshipId == StableIds.graphEdgeId(
        EdgeClass.CoauthoredWith,
        hop.edge.researcherA,
        hop.edge.researcherB,
        hop.scope.metricVersion,
        item.provenance.sourceRecordIds
      ) && validHopPublications(hop, facts, items)

  private def validHopPublications(
      hop: HopFact,
      facts: Map[String, DeterministicFact],
      items: Map[String, EvidenceItem]
  ): Boolean =
    val works = hop.publicationEvidenceIds.flatMap { id =>
      facts.get(id).collect {
        case DeterministicFact.Publication(row)
            if items(id).evidenceType == EvidenceType.Publication &&
              items(id).workId.contains(row.workId) && items(id).sourceUri == row.sourceUri &&
              items(id).provenance == row.provenance &&
              row.year >= hop.edge.firstCollaborationYear && row.year <= hop.edge.lastCollaborationYear =>
          row.workId
      }
    }
    works.size == hop.publicationEvidenceIds.size &&
    works.sorted == hop.edge.representativeWorkIds.sorted

  private def validPath(
      path: PathFact,
      facts: Map[String, DeterministicFact],
      items: Map[String, EvidenceItem]
  ): Boolean =
    val ids = path.researcherIds
    val hops = path.hopEvidenceIds
    hops.nonEmpty && hops.distinct == hops && ids.distinct == ids &&
    ids.size == hops.size + 1 && ids.forall(StableIds.isResearcherId) &&
    path.shortestWithinDepth.fold(hops.size == 1)(depth =>
      depth >= hops.size && depth <= QueryBounds.MaxPathDepth
    ) && hops.zip(ids.zip(ids.tail)).forall { case (hopId, (from, to)) =>
      facts.get(hopId).exists {
        case DeterministicFact.Hop(hop) =>
          hop.scope == path.scope && hop.fromId == from && hop.toId == to &&
          validHop(items(hopId), hop, facts, items)
        case _ => false
      }
    }

  private def metricLabel(metric: CollaborationMetric): String =
    import CollaborationMetric.*
    metric match
      case PublicationCount           => "publication count"
      case DistinctCoauthorCount      => "collaboration breadth (distinct coauthors)"
      case TotalCoauthorOccurrences   => "total coauthor occurrences"
      case AverageCoauthorsPerPaper   => "average coauthors per paper"
      case MaximumCoauthorsOnOnePaper => "maximum coauthors on one paper"
      case WeightedDegree             => "collaboration intensity (weighted degree)"
      case JointPublicationCount      => "joint publication count"
      case ComponentSize              => "connectivity (component size)"
      case BridgeScore                => "structural bridge score"
      case Coreness                   => "coreness"
