package scholarchain.core.model

import scholarchain.core.wire.StrictJson.ReadWriter

/** One named, deterministic match feature. A feature set is a Vector ordered strictly ascending by
  * name (compared with String.compareTo), so the encoded bytes of equal inputs are equal; a Map
  * would encode in Scala Map order.
  */
final case class MatchFeature(name: String, value: Double) derives ReadWriter

/** One candidate pair emitted by Hadoop job J06 for entity resolution (phase 5) to score and audit.
  * It is a feature record, never a decision.
  *
  * @param candidateId
  *   StableIds.matchCandidateId(kind, leftId, rightId, blockKey, provenance.policyVersion)
  * @param kind
  *   RESEARCHER: leftId and rightId are mention IDs; WORK: they are work IDs
  * @param leftId
  *   the smaller ID by String.compareTo (canonical pair order), never equal to rightId
  * @param leftSource
  *   dataset of the left record
  * @param leftSourceRecordId
  *   native normal-form key of the left record's source work record (for a mention, its work's
  *   source key), kept so the audit does not need a join
  * @param blockKey
  *   the non-blank block the pair was joined in
  * @param blockSource
  *   the blocking rule that made blockKey
  * @param features
  *   named features, strictly ascending by name, finite values
  * @param provenance
  *   derived record: sourceRecordIds are [leftId, rightId], policyVersion is the blocking and
  *   feature policy version, runId the J06 run
  */
final case class MatchCandidate(
    candidateId: String,
    kind: CandidateKind,
    leftId: String,
    rightId: String,
    leftSource: SourceType,
    rightSource: SourceType,
    leftSourceRecordId: String,
    rightSourceRecordId: String,
    blockKey: String,
    blockSource: BlockSource,
    features: Vector[MatchFeature],
    provenance: Provenance
) derives ReadWriter

/** One exact identifier of one subject, the unit of the exact-identifier join (spec phase 4 job 3).
  * Records with equal (idType, idValue) are join partners; a subject with two values of one type,
  * or a value claimed by subjects that conflict, is counted as a conflict by the job.
  *
  * @param idValue
  *   the ExternalIds normal form for idType
  * @param subjectId
  *   a work ID when idType.subjectIsWork, otherwise an author mention ID
  */
final case class ExactIdentifierKey(
    idType: ExactIdType,
    idValue: String,
    subjectId: String,
    provenance: Provenance
) derives ReadWriter

/** One source record that a normalizer or parser refused, written to a versioned reject output.
  *
  * @param rejectId
  *   StableIds.rejectId(stage, provenance.sourceType, inputLocation, reason, provenance.runId)
  * @param stage
  *   the job or step that rejected it, for example `dblp-extract`
  * @param inputLocation
  *   where the record sits in the input, for example `dblp.xml.gz@byte=1048576`
  * @param detail
  *   human-readable cause
  * @param rawExcerpt
  *   at most 1000 characters of the source record, if safe to keep
  * @param provenance
  *   sourceRecordIds are the native record key when known, otherwise [inputLocation]
  */
final case class RejectRecord(
    rejectId: String,
    stage: String,
    inputLocation: String,
    reason: RejectReason,
    detail: String,
    rawExcerpt: Option[String],
    provenance: Provenance
) derives ReadWriter
