package scholarchain.core

import scala.io.Source
import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.core.validation.{Rule, Validation}
import scholarchain.core.wire.{Wire, WireError}

class CoauthorPairCandidateV3Suite extends FunSuite:
  test("v3 freezes the pair and original source provenance with gapped positions") {
    val file = Source.fromResource("wire/CoauthorPairCandidate.v3.json")
    val json = try file.mkString
    finally file.close()
    val pair = Wire.readValidated[CoauthorPairCandidateV3](json).toOption.get
    assertEquals(ujson.read(Wire.write(pair)), ujson.read(json))
    assertEquals(pair.teamSize, 2)
    assertEquals(pair.positionB, 3)
    assertEquals(pair.provenance.sourceType, SourceType.Dblp)
    assertEquals(pair.provenance.sourceRecordIds, Vector("conf/example/DoeR19"))
    assert(Validation.errors(pair.copy(teamSize = 1)).exists(_.rule == Rule.Range))
    assert(
      Validation.errors(pair.copy(researcherA = pair.researcherB)).exists(_.rule == Rule.PairOrder)
    )
    assert(Validation.errors(pair.copy(positionA = -1)).exists(_.rule == Rule.Range))
    assert(Validation.errors(pair.copy(mentionIdA = "bad")).exists(_.rule == Rule.MalformedId))
    assert(
      Validation
        .errors(pair.copy(provenance = pair.provenance.copy(sourceRecordIds = Vector.empty)))
        .exists(_.rule == Rule.MissingProvenance)
    )
    val missing = ujson.read(json); missing.obj.remove("teamSize")
    assert(Wire.readValidated[CoauthorPairCandidateV3](ujson.write(missing)).isLeft)
    val v2 = ujson.read(json); v2("schemaVersion") = 2
    assertEquals(
      Wire.read[CoauthorPairCandidateV3](ujson.write(v2)),
      Left(WireError.UnsupportedSchemaVersion("CoauthorPairCandidate", 2, Set(3)))
    )
    assertEquals(
      Wire.read[CoauthorPairCandidate](json),
      Left(WireError.UnsupportedSchemaVersion("CoauthorPairCandidate", 3, Set(2)))
    )
  }
