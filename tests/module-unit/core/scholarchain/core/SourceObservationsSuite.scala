package scholarchain.core

import scala.io.Source
import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.core.validation.{Rule, Validation}
import scholarchain.core.wire.{Wire, WireError}

class SourceObservationsSuite extends FunSuite:
  private def fixture(name: String, version: Int = 1): String =
    val source = Source.fromResource(s"wire/$name.v$version.json")
    try source.mkString
    finally source.close()

  test("source author v1 frozen wire and validation") {
    val json = fixture("SourceAuthorObservation")
    val value = Wire.readValidated[SourceAuthorObservation](json).toOption.get
    assertEquals(ujson.read(Wire.write(value)), ujson.read(json))
    assertEquals(
      value.observationId,
      SourceAuthorObservation.id(value.source, value.sourceRecordId)
    )
    assert(Validation.errors(value.copy(sourceRecordId = "A01")).exists(_.rule == Rule.MalformedId))
    assert(
      Validation
        .errors(value.copy(observationId = "source-author:" + "0" * 32))
        .exists(_.rule == Rule.IdMismatch)
    )
    assert(
      Validation
        .errors(value.copy(provenance = value.provenance.copy(sourceRecordIds = Vector.empty)))
        .nonEmpty
    )
    assert(
      Validation.errors(value.copy(topicIds = Vector("bad"))).exists(_.rule == Rule.MalformedId)
    )
    assert(
      Validation
        .errors(
          value.copy(provenance =
            value.provenance.copy(
              snapshotId = Some("snapshot:orcid:ORCID_2026_10")
            )
          )
        )
        .exists(e => e.path == "provenance.snapshotId" && e.rule == Rule.Consistency)
    )
    val changed = ujson.read(json); changed("schemaVersion") = 2
    assert(
      Wire
        .readValidated[SourceAuthorObservation](ujson.write(changed))
        .left
        .toOption
        .get
        .isInstanceOf[WireError.UnsupportedSchemaVersion]
    )
  }

  test("ORCID assertion v2 retains source and candidate work identifiers") {
    val json = fixture("OrcidWorkAssertion", 2)
    val value = Wire.readValidated[OrcidWorkAssertion](json).toOption.get
    assertEquals(ujson.read(Wire.write(value)), ujson.read(json))
    assertEquals(value.assertionId, OrcidWorkAssertion.id(value.orcid, value.putCode))
    assertNotEquals(value.assertionId, OrcidWorkAssertion.id(value.orcid, "118000517"))
    assert(Validation.errors(value.copy(putCode = "01")).exists(_.rule == Rule.MalformedId))
    assert(
      Validation
        .errors(value.copy(provenance = value.provenance.copy(sourceType = SourceType.OpenAlex)))
        .exists(_.rule == Rule.Consistency)
    )
    assert(
      Validation
        .errors(value.copy(identifiers = Vector(OrcidWorkIdentifier("", "x", None))))
        .nonEmpty
    )
    assert(
      Validation
        .errors(
          value.copy(provenance =
            value.provenance.copy(
              snapshotId = Some("snapshot:openalex:2026-10-14")
            )
          )
        )
        .exists(e => e.path == "provenance.snapshotId" && e.rule == Rule.Consistency)
    )
    val sample = Source.fromFile("datasets/samples/orcid/0000-0001-7348-5625.xml", "UTF-8")
    val xml = try sample.mkString
    finally sample.close()
    val item = xml.split("<common:external-id>").find(_.contains("978-1-4503-4236-0"))
    assert(
      item.exists(
        _.split("</common:external-id>").head
          .contains("<common:external-id-relationship>part-of</common:external-id-relationship>")
      )
    )
    assert(
      value.identifiers.contains(OrcidWorkIdentifier("isbn", "978-1-4503-4236-0", Some("part-of")))
    )
    assert(
      Validation
        .errors(
          value.copy(identifiers =
            Vector(
              OrcidWorkIdentifier("isbn", "x", Some(" "))
            )
          )
        )
        .nonEmpty
    )
    val changed = ujson.read(json); changed("schemaVersion") = 1
    assert(
      Wire
        .readValidated[OrcidWorkAssertion](ujson.write(changed))
        .left
        .toOption
        .get
        .isInstanceOf[WireError.UnsupportedSchemaVersion]
    )
  }
