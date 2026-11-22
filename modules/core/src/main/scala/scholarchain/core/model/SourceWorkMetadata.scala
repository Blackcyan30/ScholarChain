package scholarchain.core.model

import scholarchain.core.ids.StableIds
import scholarchain.core.validation.{Checks, Rule, Validator}
import scholarchain.core.wire.{RecordCodec, StrictJson}
import StrictJson.ReadWriter

/** Source assertions about one work, not resolved identities or graph edges. */
final case class SourceWorkMetadata(
    workId: String,
    source: SourceType,
    sourceRecordId: String,
    identifiers: Vector[SourceIdentifier],
    topicIds: Vector[String],
    abstractText: Option[String],
    provenance: Provenance
) derives ReadWriter

object SourceWorkMetadata:
  given RecordCodec[SourceWorkMetadata] = RecordCodec("SourceWorkMetadata", 1, Set(1))
  given Validator[SourceWorkMetadata] = value =>
    val c = Checks()
    c.id("workId", value.workId, StableIds.isWorkId, "work ID")
    val expected = StableIds.workId(value.source, value.sourceRecordId)
    val normalized = StableIds.normalizeWorkSourceId(value.source, value.sourceRecordId)
    c.check(
      normalized.contains(value.sourceRecordId),
      "sourceRecordId",
      Rule.MalformedId,
      "invalid or non-normalized source work key"
    )
    expected.foreach(id =>
      c.check(value.workId == id, "workId", Rule.IdMismatch, "work ID differs from source key")
    )
    value.identifiers.zipWithIndex.foreach { (identifier, i) =>
      c.notBlank(s"identifiers[$i].kind", identifier.kind)
      c.notBlank(s"identifiers[$i].value", identifier.value)
    }
    c.ids("topicIds", value.topicIds, StableIds.isTopicId, "topic ID")
    c.optNotBlank("abstractText", value.abstractText)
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
