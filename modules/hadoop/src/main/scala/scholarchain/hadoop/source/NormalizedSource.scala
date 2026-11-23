package scholarchain.hadoop.source

import scholarchain.core.model.*

final case class NormalizationFailure(
    reason: RejectReason,
    detail: String,
    sourceRecordId: Option[String] = None
)

final case class NormalizedSource(
    works: Vector[WorkRecord] = Vector.empty,
    workMetadata: Vector[SourceWorkMetadata] = Vector.empty,
    workAffiliations: Vector[SourceWorkAffiliation] = Vector.empty,
    authorObservations: Vector[SourceAuthorObservation] = Vector.empty,
    orcidWorkAssertions: Vector[OrcidWorkAssertion] = Vector.empty,
    institutions: Vector[Institution] = Vector.empty,
    topics: Vector[Topic] = Vector.empty
)
