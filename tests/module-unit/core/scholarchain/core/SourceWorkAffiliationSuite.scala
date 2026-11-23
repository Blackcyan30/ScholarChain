package scholarchain.core

import scala.io.Source
import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.wire.{Wire, WireError}

class SourceWorkAffiliationSuite extends FunSuite:
  test("v1 preserves source affiliations and binds the work and author slot") {
    val file = Source.fromResource("wire/SourceWorkAffiliation.v1.json")
    val json = try file.mkString
    finally file.close()
    val value = Wire.readValidated[SourceWorkAffiliation](json).toOption.get
    assertEquals(ujson.read(Wire.write(value)), ujson.read(json))
    assertEquals(value.affiliationNames.size, 2)
    assert(Validation.errors(value.copy(workId = "work:openalex:W1")).nonEmpty)
    assert(Validation.errors(value.copy(position = 1)).nonEmpty)
    assert(Validation.errors(value.copy(mentionId = "mention:bad")).nonEmpty)
    assert(Validation.errors(value.copy(affiliationNames = Vector(" "))).nonEmpty)
    assert(
      Validation
        .errors(value.copy(provenance = value.provenance.copy(policyVersion = None)))
        .nonEmpty
    )
    assert(
      Validation
        .errors(value.copy(provenance = value.provenance.copy(sourceRecordIds = Vector("W1"))))
        .nonEmpty
    )
    val changed = ujson.read(json)
    changed("schemaVersion") = 2
    assert(
      Wire
        .readValidated[SourceWorkAffiliation](ujson.write(changed))
        .left
        .toOption
        .get
        .isInstanceOf[WireError.UnsupportedSchemaVersion]
    )
  }
