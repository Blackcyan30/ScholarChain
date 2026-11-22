package scholarchain.core.validation

import scholarchain.core.ids.{ExportHashFields, IdHash, StableIds}
import scholarchain.core.model.*
import scala.util.Try

object ExportValidators:
  private def s3ObjectUri(value: String): Boolean =
    Try(new java.net.URI(value)).toOption.exists { uri =>
      val bucket = Option(uri.getHost).getOrElse("")
      val validBucket = bucket.length >= 3 && bucket.length <= 63 &&
        bucket.matches("[a-z0-9][a-z0-9.-]*[a-z0-9]") &&
        !bucket.contains("..") && !bucket.matches("[0-9]+(\\.[0-9]+){3}")
      uri.getScheme == "s3" && validBucket && uri.getRawAuthority == bucket &&
      Option(uri.getRawPath).exists(_.length > 1) && uri.getRawQuery == null &&
      uri.getRawFragment == null
    }

  private def validator[T](f: (T, Checks) => Unit): Validator[T] = t =>
    val c = Checks()
    f(t, c)
    c.result

  private def exportWindow(c: Checks, start: Int, end: Int, p: Provenance): Unit =
    c.window("windowStartYear", start, end)
    c.nested("provenance", Validator.provenance.validate(p))

  private def pointers(c: Checks, field: String, values: Vector[String]): Unit =
    c.check(values.nonEmpty, field, Rule.Required, "must not be empty")
    values.zipWithIndex.foreach((value, i) => c.notBlank(s"$field[$i]", value))
    c.distinct(field, values)

  given communityMembership: Validator[CommunityMembership] = validator { (m, c) =>
    c.id("communityId", m.communityId, StableIds.isResearcherId, "community representative ID")
    c.id("researcherId", m.researcherId, StableIds.isResearcherId, "researcher ID")
    c.check(
      m.communityId <= m.researcherId,
      "communityId",
      Rule.Consistency,
      "representative must sort at or before the member"
    )
    exportWindow(c, m.windowStartYear, m.windowEndYear, m.provenance)
  }

  given communitySize: Validator[CommunitySize] = validator { (m, c) =>
    c.id("communityId", m.communityId, StableIds.isResearcherId, "community representative ID")
    c.check(m.memberCount > 0, "memberCount", Rule.Range, "must be positive")
    exportWindow(c, m.windowStartYear, m.windowEndYear, m.provenance)
  }

  given crossCommunityEdge: Validator[CrossCommunityEdge] = validator { (m, c) =>
    c.id("communityA", m.communityA, StableIds.isResearcherId, "community representative ID")
    c.id("communityB", m.communityB, StableIds.isResearcherId, "community representative ID")
    c.pair("communityA", m.communityA, m.communityB)
    c.check(m.coauthorEdgeIds.nonEmpty, "coauthorEdgeIds", Rule.Required, "must not be empty")
    c.ids("coauthorEdgeIds", m.coauthorEdgeIds, StableIds.isCoauthorEdgeId, "coauthor edge ID")
    c.distinct("coauthorEdgeIds", m.coauthorEdgeIds)
    exportWindow(c, m.windowStartYear, m.windowEndYear, m.provenance)
  }

  given pathEvidence: Validator[PathEvidence] = validator { (p, c) =>
    c.id("evidenceId", p.evidenceId, StableIds.isEvidenceId, "evidence ID")
    c.check(p.researcherIds.nonEmpty, "researcherIds", Rule.Required, "must not be empty")
    c.ids("researcherIds", p.researcherIds, StableIds.isResearcherId, "researcher ID")
    c.distinct("researcherIds", p.researcherIds)
    c.ids("coauthorEdgeIds", p.coauthorEdgeIds, StableIds.isCoauthorEdgeId, "coauthor edge ID")
    c.distinct("coauthorEdgeIds", p.coauthorEdgeIds)
    c.check(
      p.coauthorEdgeIds.size == p.researcherIds.size - 1,
      "coauthorEdgeIds",
      Rule.Consistency,
      "must contain one edge per path hop"
    )
    c.notBlank("sourceUri", p.sourceUri)
    c.check(
      ExportHashFields.valid(p.sourceUri),
      "sourceUri",
      Rule.Required,
      "must be valid UTF-16 without U+001F"
    )
    val versions = Vector(p.provenance.policyVersion, p.provenance.promptVersion).flatten
    versions.zipWithIndex.foreach((version, i) =>
      c.check(
        ExportHashFields.valid(version),
        s"provenance.version[$i]",
        Rule.Required,
        "must be valid UTF-16 without U+001F"
      )
    )
    if p.sourceUri.trim.nonEmpty && ExportHashFields.valid(p.sourceUri) &&
      versions.forall(ExportHashFields.valid) && p.researcherIds.nonEmpty &&
      p.researcherIds.forall(StableIds.isResearcherId) &&
      p.coauthorEdgeIds.forall(StableIds.isCoauthorEdgeId) &&
      p.researcherIds.forall(ExportHashFields.valid) &&
      p.coauthorEdgeIds.forall(ExportHashFields.valid)
    then
      val expected = PathEvidence.stableId(
        p.researcherIds,
        p.coauthorEdgeIds,
        p.sourceUri,
        p.windowStartYear,
        p.windowEndYear,
        p.provenance.policyVersion,
        p.provenance.promptVersion
      )
      c.check(p.evidenceId == expected, "evidenceId", Rule.IdMismatch, s"expected $expected")
    exportWindow(c, p.windowStartYear, p.windowEndYear, p.provenance)
  }

  given semanticDocument: Validator[SemanticDocument] = validator { (d, c) =>
    c.id("documentId", d.documentId, StableIds.isChunkId, "chunk ID")
    val validEntity = SemanticDocument.validEntity(d.documentType, d.entityId)
    c.check(validEntity, "entityId", Rule.MalformedId, "does not match document type")
    c.check(
      ExportHashFields.valid(d.entityId),
      "entityId",
      Rule.MalformedId,
      "must be valid UTF-16 without U+001F"
    )
    c.notBlank("sourceVersion", d.sourceVersion)
    c.check(
      ExportHashFields.valid(d.sourceVersion),
      "sourceVersion",
      Rule.Required,
      "must be valid UTF-16 without U+001F"
    )
    val validOrdinal = SemanticDocument.validOrdinal(d.ordinal)
    c.check(validOrdinal, "ordinal", Rule.Range, "must be a non-negative integer when present")
    c.check(
      IdHash.TextHashPattern.matches(d.textHash),
      "textHash",
      Rule.MalformedId,
      "must be sha256 followed by 64 lowercase hex digits"
    )
    c.check(
      s3ObjectUri(d.textS3Uri),
      "textS3Uri",
      Rule.Required,
      "must be an S3 URI"
    )
    pointers(c, "sourcePointers", d.sourcePointers)
    if validEntity &&
      d.sourceVersion.trim.nonEmpty &&
      validOrdinal && IdHash.TextHashPattern.matches(d.textHash) &&
      ExportHashFields.valid(d.sourceVersion)
    then
      val expected =
        SemanticDocument.stableId(
          d.entityId,
          d.sourceVersion,
          d.documentType,
          d.ordinal,
          d.textHash
        )
      c.check(d.documentId == expected, "documentId", Rule.IdMismatch, s"expected $expected")
    exportWindow(c, d.windowStartYear, d.windowEndYear, d.provenance)
  }

  given loadManifest: Validator[LoadManifest] = validator { (m, c) =>
    c.id("runId", m.runId, StableIds.isRunId, "run ID")
    c.check(
      Set("NEPTUNE", "DYNAMODB", "S3_VECTORS", "S3").contains(m.destination),
      "destination",
      Rule.Required,
      "unsupported destination"
    )
    c.check(
      s3ObjectUri(m.artifactUri),
      "artifactUri",
      Rule.Required,
      "must be an S3 URI"
    )
    c.check(
      IdHash.TextHashPattern.matches(m.contentHash),
      "contentHash",
      Rule.MalformedId,
      "must be sha256 followed by 64 lowercase hex digits"
    )
    c.check(m.recordCount >= 0, "recordCount", Rule.Range, "must be non-negative")
    pointers(c, "sourcePointers", m.sourcePointers)
    c.check(m.runId == m.provenance.runId, "runId", Rule.Consistency, "must match provenance.runId")
    c.nested("provenance", Validator.provenance.validate(m.provenance))
  }
