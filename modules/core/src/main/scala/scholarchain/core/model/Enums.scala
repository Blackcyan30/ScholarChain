package scholarchain.core.model

import scholarchain.core.wire.StrictJson.{ReadWriter, readwriter}

/** Every enum in the contracts has a frozen wire name per case. The wire name, not the Scala case
  * name, is the contract: renaming a case must not change its wire name.
  */
trait WireEnum:
  def wire: String

object WireEnum:
  /** ReadWriter that writes the wire name as a JSON string and rejects unknown names. */
  def readWriter[E <: WireEnum](typeName: String, values: Array[E]): ReadWriter[E] =
    val byWire = values.map(v => v.wire -> v).toMap
    readwriter[String].bimap[E](
      _.wire,
      s =>
        byWire.getOrElse(
          s,
          throw new IllegalArgumentException(
            s"unknown $typeName wire value '$s'; expected one of ${values.map(_.wire).mkString(", ")}"
          )
        )
    )

  /** Lookup by wire name, for configuration and query parameters. */
  def fromWire[E <: WireEnum](values: Array[E], s: String): Option[E] = values.find(_.wire == s)

/** Dataset or system that produced a record. SCHOLARCHAIN marks records derived by a ScholarChain
  * pipeline stage or runtime service from other records.
  */
enum SourceType(val wire: String) extends WireEnum:
  case Dblp extends SourceType("DBLP")
  case OpenAlex extends SourceType("OPENALEX")
  case Orcid extends SourceType("ORCID")
  case Crossref extends SourceType("CROSSREF")
  case SemanticScholar extends SourceType("SEMANTIC_SCHOLAR")
  case Arxiv extends SourceType("ARXIV")
  case ScholarChain extends SourceType("SCHOLARCHAIN")

object SourceType:
  given ReadWriter[SourceType] = WireEnum.readWriter("SourceType", values)

/** Entity-linkage decision outcomes required by the spec's entity linkage policy. */
enum MatchOutcome(val wire: String) extends WireEnum:
  case Accepted extends MatchOutcome("ACCEPTED")
  case Rejected extends MatchOutcome("REJECTED")
  case Unresolved extends MatchOutcome("UNRESOLVED")
  case Conflict extends MatchOutcome("CONFLICT")

object MatchOutcome:
  given ReadWriter[MatchOutcome] = WireEnum.readWriter("MatchOutcome", values)

/** Kind of evidence an EvidenceItem carries. */
enum EvidenceType(val wire: String) extends WireEnum:
  case Publication extends EvidenceType("PUBLICATION")
  case Authorship extends EvidenceType("AUTHORSHIP")
  case CoauthorEdge extends EvidenceType("COAUTHOR_EDGE")
  case GraphPath extends EvidenceType("GRAPH_PATH")
  case Metric extends EvidenceType("METRIC")
  case TextChunk extends EvidenceType("TEXT_CHUNK")
  case MatchDecision extends EvidenceType("MATCH_DECISION")

object EvidenceType:
  given ReadWriter[EvidenceType] = WireEnum.readWriter("EvidenceType", values)

/** Collaboration measures the research questions ask for; mirrors ResearcherMetrics fields. */
enum CollaborationMetric(val wire: String) extends WireEnum:
  case PublicationCount extends CollaborationMetric("PUBLICATION_COUNT")
  case DistinctCoauthorCount extends CollaborationMetric("DISTINCT_COAUTHOR_COUNT")
  case TotalCoauthorOccurrences extends CollaborationMetric("TOTAL_COAUTHOR_OCCURRENCES")
  case AverageCoauthorsPerPaper extends CollaborationMetric("AVERAGE_COAUTHORS_PER_PAPER")
  case MaximumCoauthorsOnOnePaper extends CollaborationMetric("MAXIMUM_COAUTHORS_ON_ONE_PAPER")
  case WeightedDegree extends CollaborationMetric("WEIGHTED_DEGREE")
  case JointPublicationCount extends CollaborationMetric("JOINT_PUBLICATION_COUNT")
  case ComponentSize extends CollaborationMetric("COMPONENT_SIZE")
  case BridgeScore extends CollaborationMetric("BRIDGE_SCORE")
  case Coreness extends CollaborationMetric("CORENESS")

object CollaborationMetric:
  given ReadWriter[CollaborationMetric] = WireEnum.readWriter("CollaborationMetric", values)

/** Allowlisted plan operations (spec phase 9: requested operation classes, plus researcher
  * resolution). The planner may emit only these.
  */
enum QueryOperation(val wire: String) extends WireEnum:
  case ResolveResearcher extends QueryOperation("RESOLVE_RESEARCHER")
  case ResearcherRanking extends QueryOperation("RESEARCHER_RANKING")
  case MaximumTeamSize extends QueryOperation("MAXIMUM_TEAM_SIZE")
  case DirectCoauthors extends QueryOperation("DIRECT_COAUTHORS")
  case ShortestPath extends QueryOperation("SHORTEST_PATH")
  case ComponentLookup extends QueryOperation("COMPONENT_LOOKUP")
  case CommunityComparison extends QueryOperation("COMMUNITY_COMPARISON")
  case BridgeRanking extends QueryOperation("BRIDGE_RANKING")
  case TemporalComparison extends QueryOperation("TEMPORAL_COMPARISON")
  case TopicFilter extends QueryOperation("TOPIC_FILTER")
  case InstitutionFilter extends QueryOperation("INSTITUTION_FILTER")
  case SemanticExplanation extends QueryOperation("SEMANTIC_EXPLANATION")

object QueryOperation:
  given ReadWriter[QueryOperation] = WireEnum.readWriter("QueryOperation", values)

/** Claim verification results (spec phase 9 verifier outputs). */
enum VerificationStatus(val wire: String) extends WireEnum:
  case Verified extends VerificationStatus("VERIFIED")
  case PartiallySupported extends VerificationStatus("PARTIALLY_SUPPORTED")
  case Unsupported extends VerificationStatus("UNSUPPORTED")
  case Conflicting extends VerificationStatus("CONFLICTING")

object VerificationStatus:
  given ReadWriter[VerificationStatus] = WireEnum.readWriter("VerificationStatus", values)

/** Required node classes of the research graph model. */
enum NodeClass(val wire: String, val idKind: String) extends WireEnum:
  case Researcher extends NodeClass("Researcher", "researcher")
  case AuthorMention extends NodeClass("AuthorMention", "mention")
  case Work extends NodeClass("Work", "work")
  case Venue extends NodeClass("Venue", "venue")
  case Institution extends NodeClass("Institution", "institution")
  case Topic extends NodeClass("Topic", "topic")
  case TextChunk extends NodeClass("TextChunk", "chunk")
  case DatasetSnapshot extends NodeClass("DatasetSnapshot", "snapshot")

object NodeClass:
  given ReadWriter[NodeClass] = WireEnum.readWriter("NodeClass", values)

/** Required edge classes of the research graph model. Only COAUTHORED_WITH is undirected. */
enum EdgeClass(val wire: String, val undirected: Boolean) extends WireEnum:
  case Authored extends EdgeClass("AUTHORED", false)
  case ResolvesTo extends EdgeClass("RESOLVES_TO", false)
  case CoauthoredWith extends EdgeClass("COAUTHORED_WITH", true)
  case PublishedIn extends EdgeClass("PUBLISHED_IN", false)
  case AffiliatedWith extends EdgeClass("AFFILIATED_WITH", false)
  case HasTopic extends EdgeClass("HAS_TOPIC", false)
  case DerivedFrom extends EdgeClass("DERIVED_FROM", false)
  case SupportedBy extends EdgeClass("SUPPORTED_BY", false)

object EdgeClass:
  given ReadWriter[EdgeClass] = WireEnum.readWriter("EdgeClass", values)

/** Document types of text chunks and profiles; one per S3 Vectors index family. */
enum DocumentType(val wire: String) extends WireEnum:
  case ResearcherProfile extends DocumentType("RESEARCHER_PROFILE")
  case CommunitySummary extends DocumentType("COMMUNITY_SUMMARY")
  case PaperAbstract extends DocumentType("PAPER_ABSTRACT")
  case CollaborationPath extends DocumentType("COLLABORATION_PATH")
  case TopicInstitutionSummary extends DocumentType("TOPIC_INSTITUTION_SUMMARY")

object DocumentType:
  given ReadWriter[DocumentType] = WireEnum.readWriter("DocumentType", values)
