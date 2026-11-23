package scholarchain.core.model

import scholarchain.core.ids.StableIds
import scholarchain.core.validation.{Checks, Rule, Validator}
import scholarchain.core.wire.{RecordCodec, StrictJson}
import StrictJson.ReadWriter

/** Source-supplied affiliation strings for one author slot in one source work. The strings are
  * observations, not canonical institution identities.
  */
final case class SourceWorkAffiliation(
    workId: String,
    mentionId: String,
    position: Int,
    source: SourceType,
    sourceRecordId: String,
    affiliationNames: Vector[String],
    provenance: Provenance
) derives ReadWriter

object SourceWorkAffiliation:
  given RecordCodec[SourceWorkAffiliation] = RecordCodec("SourceWorkAffiliation", 1, Set(1))
  given Validator[SourceWorkAffiliation] = value =>
    val c = Checks()
    c.id("workId", value.workId, StableIds.isWorkId, "work ID")
    c.id("mentionId", value.mentionId, StableIds.isMentionId, "mention ID")
    c.check(value.position >= 0, "position", Rule.Range, "position must be non-negative")
    val normalized = StableIds.normalizeWorkSourceId(value.source, value.sourceRecordId)
    c.check(
      normalized.contains(value.sourceRecordId),
      "sourceRecordId",
      Rule.MalformedId,
      "invalid or non-normalized source work key"
    )
    StableIds.workId(value.source, value.sourceRecordId).foreach { expected =>
      c.check(
        value.workId == expected,
        "workId",
        Rule.IdMismatch,
        "work ID differs from source key"
      )
    }
    if normalized.contains(value.sourceRecordId) && value.position >= 0 then
      c.check(
        value.mentionId == StableIds.mentionId(value.source, value.sourceRecordId, value.position),
        "mentionId",
        Rule.IdMismatch,
        "mention ID differs from source key and position"
      )
    c.check(
      value.affiliationNames.nonEmpty,
      "affiliationNames",
      Rule.Required,
      "at least one affiliation is required"
    )
    value.affiliationNames.zipWithIndex.foreach((name, i) =>
      c.notBlank(s"affiliationNames[$i]", name)
    )
    val p = value.provenance
    c.nested("provenance", summon[Validator[Provenance]].validate(p))
    c.check(
      p.sourceType == value.source,
      "provenance.sourceType",
      Rule.Consistency,
      "source differs"
    )
    c.check(
      p.sourceRecordIds.contains(value.sourceRecordId),
      "provenance.sourceRecordIds",
      Rule.Consistency,
      "source record key missing"
    )
    c.check(
      p.policyVersion.exists(_.trim.nonEmpty),
      "provenance.policyVersion",
      Rule.MissingProvenance,
      "normalization policy version required"
    )
    val dataset = value.source match
      case SourceType.Dblp            => "dblp"
      case SourceType.OpenAlex        => "openalex"
      case SourceType.Crossref        => "crossref"
      case SourceType.Arxiv           => "arxiv"
      case SourceType.SemanticScholar => "semantic-scholar"
      case _                          => ""
    p.snapshotId.foreach(snapshot =>
      c.check(
        dataset.nonEmpty && snapshot.startsWith(s"snapshot:$dataset:"),
        "provenance.snapshotId",
        Rule.Consistency,
        "snapshot dataset differs from source"
      )
    )
    c.result
