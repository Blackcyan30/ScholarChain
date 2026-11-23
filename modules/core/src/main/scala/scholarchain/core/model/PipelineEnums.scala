package scholarchain.core.model

import scholarchain.core.wire.StrictJson.ReadWriter

/** What a MatchCandidate pairs: two author mentions (researcher linkage) or two work records (work
  * linkage). Wire names are frozen.
  */
enum CandidateKind(val wire: String) extends WireEnum:
  case Researcher extends CandidateKind("RESEARCHER")
  case Work extends CandidateKind("WORK")

object CandidateKind:
  given ReadWriter[CandidateKind] = WireEnum.readWriter("CandidateKind", values)

/** The blocking rule that produced a candidate's block key (spec phase 4 job 4). */
enum BlockSource(val wire: String) extends WireEnum:
  case NameInitial extends BlockSource("NAME_INITIAL")
  case NameFull extends BlockSource("NAME_FULL")
  case CoauthorContext extends BlockSource("COAUTHOR_CONTEXT")
  case TitleToken extends BlockSource("TITLE_TOKEN")
  case TitleYear extends BlockSource("TITLE_YEAR")
  case VenueYear extends BlockSource("VENUE_YEAR")
  case Affiliation extends BlockSource("AFFILIATION")
  case ExactIdentifier extends BlockSource("EXACT_IDENTIFIER")

object BlockSource:
  given ReadWriter[BlockSource] = WireEnum.readWriter("BlockSource", values)

/** Identifier families of the exact-identifier join (spec phase 4 job 3). The family fixes the
  * normal form of the value and whether the subject is a work or an author mention.
  */
enum ExactIdType(val wire: String, val subjectIsWork: Boolean) extends WireEnum:
  case Doi extends ExactIdType("DOI", true)
  case Arxiv extends ExactIdType("ARXIV", true)
  case OpenAlexWork extends ExactIdType("OPENALEX_WORK", true)
  case S2Paper extends ExactIdType("S2_PAPER", true)
  case Orcid extends ExactIdType("ORCID", false)
  case OpenAlexAuthor extends ExactIdType("OPENALEX_AUTHOR", false)
  case S2Author extends ExactIdType("S2_AUTHOR", false)
  case DblpPerson extends ExactIdType("DBLP_PERSON", false)

object ExactIdType:
  given ReadWriter[ExactIdType] = WireEnum.readWriter("ExactIdType", values)

/** Why a source record was written to a reject output instead of a normalized record. */
enum RejectReason(val wire: String) extends WireEnum:
  case MalformedRecord extends RejectReason("MALFORMED_RECORD")
  case UnsupportedRecordType extends RejectReason("UNSUPPORTED_RECORD_TYPE")
  case MissingRequiredField extends RejectReason("MISSING_REQUIRED_FIELD")
  case InvalidIdentifier extends RejectReason("INVALID_IDENTIFIER")
  case ContractViolation extends RejectReason("CONTRACT_VIOLATION")

object RejectReason:
  given ReadWriter[RejectReason] = WireEnum.readWriter("RejectReason", values)
