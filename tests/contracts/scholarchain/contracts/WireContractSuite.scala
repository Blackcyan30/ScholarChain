package scholarchain.contracts

import scholarchain.contracts.ContractSupport.*
import scholarchain.core.model.*
import scholarchain.core.wire.{RecordCodec, Wire, WireError}

/** Frozen v1 wire examples (MODULE.md "Schema versions"): one JSON document per record family,
  * written from the documented field names, envelope and ID formulas. Each must decode, re-encode
  * structurally equal, keep the documented key order and validate.
  */
class WireContractSuite extends munit.FunSuite {

  test("there is one frozen example per record family, 21 in all") {
    assertEquals(families.size, 21)
    assertEquals(families.map(_.name).distinct.size, 21)
  }

  families.foreach { fam =>
    test(s"${fam.name}: the codec names the record type and schema version 1") {
      assertEquals(fam.codec.recordType, fam.name)
      assertEquals(fam.codec.schemaVersion, 1)
      assertEquals(fam.codec.supportedVersions, Set(1))
      assertEquals(fam.codec.supportedVersions, RecordCodec.V1)
    }

    test(s"${fam.name}: the frozen example decodes, re-encodes structurally equal, validates") {
      val text = wireText(fam.name)
      val original = ujson.read(text)
      val record = fam.fromJson(original) match {
        case Right(r)  => r
        case Left(err) => fail(s"${fam.name} did not decode: ${err.message}")
      }
      val reencoded = fam.toJson(record)
      assertEquals(reencoded: ujson.Value, original)
      assertEquals(ujson.read(fam.write(record)), original)
      fam.readValidated(text) match {
        case Right(r)  => assertEquals(r, record)
        case Left(err) => fail(s"${fam.name} did not validate: ${err.message}")
      }
      assertEquals(fam.errors(record), Vector.empty)
    }

    test(s"${fam.name}: the envelope comes first, then the fields in declaration order") {
      val original = ujson.read(wireText(fam.name)).obj
      val record = fam.fromJson(ujson.read(wireText(fam.name))).toOption.get
      val keys = fam.toJson(record).value.keys.toVector
      assertEquals(keys.take(2), Vector(Wire.RecordTypeField, Wire.SchemaVersionField))
      assertEquals(keys, original.keys.toVector)
      assertEquals(fam.toJson(record)(Wire.RecordTypeField), ujson.Str(fam.name))
      assertEquals(fam.toJson(record)(Wire.SchemaVersionField), ujson.Num(1))
    }

    test(s"${fam.name}: a decode, write, read cycle is a fixed point") {
      val record = fam.fromJson(ujson.read(wireText(fam.name))).toOption.get
      val again = fam.read(fam.write(record))
      assertEquals(again, Right(record))
    }
  }

  test("the envelope field names are the documented ones") {
    assertEquals(Wire.RecordTypeField, "recordType")
    assertEquals(Wire.SchemaVersionField, "schemaVersion")
  }

  test("nested records carry no envelope (AuthorMention in WorkRecord, every Provenance)") {
    val work = decoded[WorkRecord]("WorkRecord")
    val json = Wire.toJson(work)
    json("authors").arr.foreach { a =>
      assert(!a.obj.contains("recordType"), a.toString)
      assert(!a.obj.contains("schemaVersion"), a.toString)
      assert(!a("provenance").obj.contains("recordType"))
    }
    assert(!json("provenance").obj.contains("recordType"))
    assert(!json("provenance").obj.contains("schemaVersion"))
  }

  test("Option fields are always present, null for None") {
    val work = decoded[WorkRecord]("WorkRecord").copy(year = None, doi = None, venueId = None)
    val json = Wire.toJson(work)
    assertEquals(json("year"), ujson.Null)
    assertEquals(json("doi"), ujson.Null)
    assertEquals(json("venueId"), ujson.Null)
    assertEquals(json("arxivId"), ujson.Null)
    assertEquals(json("provenance")("promptVersion"), ujson.Null)
  }

  test("enums are written as their wire names") {
    val md = decoded[MatchDecision]("MatchDecision")
    assertEquals(WireEnum.fromWire(MatchOutcome.values, "ACCEPTED"), Some(md.decision))
    assertEquals(md.decision.wire, "ACCEPTED")
    val json = Wire.toJson(md)
    assertEquals(json("decision"), ujson.Str("ACCEPTED"))
    assertEquals(json("provenance")("sourceType"), ujson.Str("DBLP"))
    val node = Wire.toJson(decoded[GraphNode]("GraphNode"))
    assertEquals(node("nodeClass"), ujson.Str("Researcher"))
    val edge = Wire.toJson(decoded[GraphEdge]("GraphEdge"))
    assertEquals(edge("edgeType"), ujson.Str("AUTHORED"))
  }

  test("instants are ISO-8601 UTC with Z") {
    val md = decoded[MatchDecision]("MatchDecision")
    assertEquals(md.decidedAt, java.time.Instant.parse("2024-06-02T10:15:30Z"))
    assertEquals(Wire.toJson(md)("decidedAt"), ujson.Str("2024-06-02T10:15:30Z"))
  }

  test("Unicode text survives a round trip unchanged") {
    val work = decoded[WorkRecord]("WorkRecord")
    assertEquals(work.authors(1).rawName, "José Müller")
    val back = Wire.read[WorkRecord](Wire.write(work)).toOption.get
    assertEquals(back.authors(1).rawName, "José Müller")
  }

  // Human ruling 2026-11-21: a Long is an integral JSON number with magnitude at most
  // 2^53 - 1. Reading one outside that range is rejected; writing one is an error, never a
  // string and never a rounded number.
  private val maxSafeLong = 9007199254740991L // 2^53 - 1

  private def edgeTextWithCount(raw: String): String = {
    val text = wireText("CoauthorEdge")
    val replaced =
      text.replace("\"jointPublicationCount\": 1,", s"\"jointPublicationCount\": $raw,")
    assertNotEquals(replaced, text, "fixture no longer carries \"jointPublicationCount\": 1,")
    replaced
  }

  test("a Long of 2^53 - 1 and -(2^53 - 1) round-trips exactly as a JSON number") {
    Seq(maxSafeLong, -maxSafeLong).foreach { n =>
      val edge = decoded[CoauthorEdge]("CoauthorEdge").copy(jointPublicationCount = n)
      val written = Wire.write(edge)
      assertEquals(ujson.read(written)("jointPublicationCount"), ujson.Num(n.toDouble))
      assertEquals(Wire.read[CoauthorEdge](written).map(_.jointPublicationCount), Right(n))
      assertEquals(
        Wire.read[CoauthorEdge](edgeTextWithCount(n.toString)).map(_.jointPublicationCount),
        Right(n)
      )
    }
  }

  test("a JSON integer for a Long of magnitude 2^53 or more is rejected, never rounded") {
    // 2^53 is exact as a Double, 2^53 + 1 rounds to 2^53, the rest are far out of range.
    Seq(
      "9007199254740992",
      "9007199254740993",
      "-9007199254740992",
      "-9007199254740993",
      "9223372036854775807",
      "1e300"
    ).foreach { raw =>
      Wire.read[CoauthorEdge](edgeTextWithCount(raw)) match {
        case Left(_)  => ()
        case Right(e) => fail(s"$raw decoded as ${e.jointPublicationCount}; must be rejected")
      }
    }
  }

  test("writing a Long of magnitude 2^53 or more fails, never a string or rounded number") {
    Seq(maxSafeLong + 1, maxSafeLong + 2, -(maxSafeLong + 1), Long.MaxValue, Long.MinValue)
      .foreach { n =>
        val edge = decoded[CoauthorEdge]("CoauthorEdge").copy(jointPublicationCount = n)
        scala.util.Try(Wire.write(edge)).foreach { text =>
          fail(s"Wire.write emitted $n as ${ujson.read(text)("jointPublicationCount")}")
        }
        scala.util.Try(Wire.toJson(edge)).foreach { json =>
          fail(s"Wire.toJson emitted $n as ${json("jointPublicationCount")}")
        }
      }
  }

  test("frozen hashed IDs (recomputed in Python) are exactly what the examples carry") {
    assertEquals(decoded[CoauthorEdge]("CoauthorEdge").edgeId, expectedId("coauthorEdge"))
    assertEquals(decoded[RunManifest]("RunManifest").runId, expectedId("runId"))
    assertEquals(decoded[EvidenceItem]("EvidenceItem").evidenceId, expectedId("evidence"))
    assertEquals(decoded[EvidenceBundle]("EvidenceBundle").bundleId, expectedId("bundle"))
    assertEquals(decoded[GraphEdge]("GraphEdge").edgeId, expectedId("authoredEdge"))
    assertEquals(decoded[AnswerClaim]("AnswerClaim").claimId, expectedId("claim"))
  }

  test("an empty or whitespace document is MalformedJson, never a default record") {
    Seq("", "   ", "\n").foreach { t =>
      Wire.read[Venue](t) match {
        case Left(WireError.MalformedJson(_)) => ()
        case other                            => fail(s"'$t' gave ${describe(other)}")
      }
    }
  }
}
