# P04-T1 public API additions (for modules/core/MODULE.md)

All at schema version 1; wire names frozen; field order = declaration order after the envelope.

## Enums (package scholarchain.core.model, file PipelineEnums.scala)
- CandidateKind: RESEARCHER, WORK.
- BlockSource: NAME_INITIAL, NAME_FULL, COAUTHOR_CONTEXT, TITLE_TOKEN, TITLE_YEAR, VENUE_YEAR,
  AFFILIATION, EXACT_IDENTIFIER.
- ExactIdType (with subjectIsWork): DOI, ARXIV, OPENALEX_WORK, S2_PAPER (subject = work);
  ORCID, OPENALEX_AUTHOR, S2_AUTHOR, DBLP_PERSON (subject = mention).
- RejectReason: MALFORMED_RECORD, UNSUPPORTED_RECORD_TYPE, MISSING_REQUIRED_FIELD,
  INVALID_IDENTIFIER, CONTRACT_VIOLATION.

## Records (PipelineRecords.scala)
- MatchFeature(name, value: Double): name ^[a-z][A-Za-z0-9]*$, value finite.
- MatchCandidate(candidateId, kind, leftId, rightId, leftSource, rightSource,
  leftSourceRecordId, rightSourceRecordId, blockKey, blockSource, features: Vector[MatchFeature],
  provenance).
  - leftId < rightId by String.compareTo (PairOrder); mention IDs for RESEARCHER, work IDs for WORK.
  - features strictly ascending by name (Vector, not Map: byte-stable).
  - provenance.sourceRecordIds == [leftId, rightId]; policyVersion required.
- ExactIdentifierKey(idType, idValue, subjectId, provenance): idValue in the ExternalIds
  normal form of idType.
- RejectRecord(rejectId, stage, inputLocation, reason, detail, rawExcerpt: Option, provenance):
  rawExcerpt <= 1000 chars; provenance.sourceRecordIds = native key, else [inputLocation].

## Stable IDs (StableIds)
- candidate:<32 hex> = digest("scholarchain/match-candidate/v1",
  [kind wire, leftId, rightId, blockKey, policyVersion]), (leftId,rightId) canonical pair;
  matchCandidateId(kind, x, y, blockKey, policyVersion) takes either order; isMatchCandidateId.
- reject:<32 hex> = digest("scholarchain/reject/v1",
  [stage, provenance.sourceType wire, inputLocation, reason wire, runId]); rejectId(...); isRejectId.
- New kinds Candidate, Reject in HashedKinds; isStableId accepts both.

## Wire
RecordCodec givens for MatchCandidate, ExactIdentifierKey, RejectRecord (version 1).
Validators: Validator.matchCandidate, exactIdentifierKey, rejectRecord (IdMismatch checked).

## Frozen examples
tests/module-unit/core/resources/wire/{MatchCandidate,ExactIdentifierKey,RejectRecord}.v1.json
(24 files total). Core test counts: 99 (was 90).

## Settled key rules (no code change was needed)
- DBLP record key: ^(?!homepages/)[a-z]+(/[^\s/]+)+$ (core: ExternalIds.DblpRecordPattern plus the
  homepages/ guard; datasets manifest line 153-154 already states the same regex). Case-sensitive,
  verbatim, 2+ segments, no whitespace. Verified on all 24 keys of dblp-sample.xml and real shapes
  (journals/corr/abs-1706-03762, conf/nips/Smith:J01, books/sp/Doe_Roe10, series/lncs/X.Y12).
- OpenAlex: ^[WASIPFGT][1-9][0-9]*$ - a leading zero is rejected, never stripped (no repair);
  manifest regexes (W/A) already agree.
