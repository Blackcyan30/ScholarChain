package scholarchain.core

import scala.io.Source
import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.core.validation.{Rule, Validation}
import scholarchain.core.wire.{Wire, WireError}

class SourceWorkMetadataSuite extends FunSuite:
  test("source work metadata v1 retains source assertions and validates provenance") {
    val file = Source.fromResource("wire/SourceWorkMetadata.v1.json")
    val json = try file.mkString
    finally file.close()
    val value = Wire.readValidated[SourceWorkMetadata](json).toOption.get
    assertEquals(ujson.read(Wire.write(value)), ujson.read(json))
    assertEquals(value.identifiers, Vector(SourceIdentifier("mag", "2143114052")))
    assertEquals(value.topicIds, Vector("topic:openalex:T12292", "topic:openalex:T10054"))
    val sampleFile = Source.fromFile("datasets/samples/openalex/openalex-works.jsonl", "UTF-8")
    val sample = try
      sampleFile.getLines().map(ujson.read(_)).find(_("id").str.endsWith("/W2143114052")).get
    finally sampleFile.close()
    assertEquals(sample("ids")("mag").str, value.identifiers.head.value)
    val sourceTopics = sample("topics").arr.map(_("id").str.split('/').last).toSet
    assert(value.topicIds.forall(id => sourceTopics.contains(id.stripPrefix("topic:openalex:"))))
    assert(
      Validation.errors(value.copy(workId = "work:openalex:W1")).exists(_.rule == Rule.IdMismatch)
    )
    assert(Validation.errors(value.copy(sourceRecordId = "W01")).nonEmpty)
    assert(Validation.errors(value.copy(topicIds = Vector("bad"))).nonEmpty)
    assert(Validation.errors(value.copy(identifiers = Vector(SourceIdentifier("", "x")))).nonEmpty)
    assert(Validation.errors(value.copy(abstractText = Some(" "))).nonEmpty)
    assert(
      Validation
        .errors(value.copy(provenance = value.provenance.copy(sourceRecordIds = Vector("W1"))))
        .nonEmpty
    )
    assert(
      Validation
        .errors(
          value.copy(provenance = value.provenance.copy(snapshotId = Some("snapshot:crossref:x")))
        )
        .nonEmpty
    )
    assert(
      Validation
        .errors(value.copy(provenance = value.provenance.copy(sourceType = SourceType.Crossref)))
        .nonEmpty
    )
    val changed = ujson.read(json); changed("schemaVersion") = 2
    assert(
      Wire
        .readValidated[SourceWorkMetadata](ujson.write(changed))
        .left
        .toOption
        .get
        .isInstanceOf[WireError.UnsupportedSchemaVersion]
    )
  }
