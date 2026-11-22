package scholarchain.core.wire

import scala.io.Source

import munit.FunSuite

import scholarchain.core.{Fixtures, Sample, Samples}
import scholarchain.core.model.*

class WireSuite extends FunSuite:

  private def golden(s: Sample[?]): ujson.Value =
    val in = getClass.getClassLoader.getResourceAsStream(s.goldenResource)
    assert(in != null, s"missing frozen example ${s.goldenResource}")
    try ujson.read(Source.fromInputStream(in, "UTF-8").mkString)
    finally in.close()

  private def roundTrip[T](s: Sample[T]): Unit =
    assertEquals(s.decode(ujson.read(ujson.write(s.json))), Right(s.record), s.recordType)

  // CoauthorPairCandidate is at schema version 2 (P04-T6a); every other record is at 1.
  private def expectedVersion(s: Sample[?]): Int =
    if Set("CoauthorPairCandidate", "PublicationTeam")(s.recordType) then 2 else 1

  test("every record type has a codec at its schema version and a valid fixture") {
    assertEquals(Samples.all.size, 24)
    assertEquals(Samples.all.map(_.recordType).distinct.size, 24)
    Samples.all.foreach { s =>
      assertEquals(s.codec.schemaVersion, expectedVersion(s), s.recordType)
      assertEquals(s.codec.supportedVersions, Set(expectedVersion(s)), s.recordType)
      assertEquals(s.errors, Vector.empty, s.recordType)
    }
  }

  test("CoauthorPairCandidate: the frozen v1 example is refused, v2 is the only version read") {
    import RecordCodec.given
    val in = getClass.getClassLoader.getResourceAsStream("wire/CoauthorPairCandidate.v1.json")
    assert(in != null, "the v1 example is kept as history")
    val v1 = try ujson.read(Source.fromInputStream(in, "UTF-8").mkString)
    finally in.close()
    assertEquals(
      Wire.fromJson[CoauthorPairCandidate](v1),
      Left(WireError.UnsupportedSchemaVersion("CoauthorPairCandidate", 1, Set(2)))
    )
    val v2 = Wire.toJson(Fixtures.pairCandidate)
    assertEquals(v2("schemaVersion").num.toInt, 2)
    assertEquals(
      v2.obj.keys.toVector,
      Vector(
        "recordType",
        "schemaVersion",
        "researcherA",
        "researcherB",
        "workId",
        "year",
        "mentionIdA",
        "positionA",
        "mentionIdB",
        "positionB",
        "provenance"
      )
    )
    val noPos = ujson.copy(v2)
    noPos.obj.remove("positionA")
    assert(Wire.fromJson[CoauthorPairCandidate](noPos).isLeft, "a v2 pair needs its positions")
  }

  test("PublicationTeam: the frozen v1 example is refused, v2 carries typed mentions") {
    import RecordCodec.given
    val in = getClass.getClassLoader.getResourceAsStream("wire/PublicationTeam.v1.json")
    assert(in != null, "the v1 example is kept as history")
    val v1 = try ujson.read(Source.fromInputStream(in, "UTF-8").mkString)
    finally in.close()
    assertEquals(
      Wire.fromJson[PublicationTeam](v1),
      Left(WireError.UnsupportedSchemaVersion("PublicationTeam", 1, Set(2)))
    )
    assertEquals(
      Wire.toJson(Fixtures.team).obj.keys.toVector,
      Vector(
        "recordType",
        "schemaVersion",
        "workId",
        "year",
        "researcherIds",
        "mentionIds",
        "positions",
        "teamSize",
        "provenance"
      )
    )
  }

  test("serialization round trip for every record type") {
    Samples.all.foreach(s => roundTrip(s))
  }

  test("frozen wire examples: encoding equals the golden JSON, decoding equals the fixture") {
    Samples.all.foreach { s =>
      val g = golden(s)
      assertEquals(
        s.json: ujson.Value,
        g,
        s"${s.recordType} encoding drifted from the frozen example"
      )
      assertEquals(s.decode(g).map(_ => ()), Right(()), s.recordType)
      assertEquals(s.decode(g).toOption, Some(s.record), s.recordType)
    }
  }

  test("frozen wire examples: field order starts with the envelope, then declaration order") {
    Samples.all.foreach { s =>
      val keys = golden(s).obj.keys.toVector
      assertEquals(keys.take(2), Vector("recordType", "schemaVersion"), s.recordType)
      assertEquals(keys, s.json.obj.keys.toVector, s.recordType)
    }
  }

  test("schemaVersion acceptance and rejection") {
    import RecordCodec.given
    val json = Wire.toJson(Fixtures.coauthorEdge)
    assertEquals(Wire.fromJson[CoauthorEdge](json), Right(Fixtures.coauthorEdge))
    for v <- List(0, 2, 99, -1) do
      val bumped = ujson.copy(json)
      bumped("schemaVersion") = v
      assertEquals(
        Wire.fromJson[CoauthorEdge](bumped),
        Left(WireError.UnsupportedSchemaVersion("CoauthorEdge", v, Set(1)))
      )
    val asString = ujson.copy(json)
    asString("schemaVersion") = "1"
    assertEquals(
      Wire.fromJson[CoauthorEdge](asString),
      Left(WireError.MissingEnvelopeField("schemaVersion"))
    )
    val fractional = ujson.copy(json)
    fractional("schemaVersion") = 1.5
    assertEquals(
      Wire.fromJson[CoauthorEdge](fractional),
      Left(WireError.MissingEnvelopeField("schemaVersion"))
    )
    val missing = ujson.copy(json)
    missing.obj.remove("schemaVersion")
    assertEquals(
      Wire.fromJson[CoauthorEdge](missing),
      Left(WireError.MissingEnvelopeField("schemaVersion"))
    )
  }

  test("recordType must match and be present") {
    import RecordCodec.given
    val json = Wire.toJson(Fixtures.coauthorEdge)
    assertEquals(
      Wire.fromJson[CoauthorPairCandidate](json),
      Left(WireError.WrongRecordType("CoauthorPairCandidate", "CoauthorEdge"))
    )
    val missing = ujson.copy(json)
    missing.obj.remove("recordType")
    assertEquals(
      Wire.fromJson[CoauthorEdge](missing),
      Left(WireError.MissingEnvelopeField("recordType"))
    )
  }

  test("malformed documents are rejected with a WireError") {
    import RecordCodec.given
    assert(Wire.read[Venue]("{not json").left.exists(_.isInstanceOf[WireError.MalformedJson]))
    assertEquals(Wire.read[Venue]("[1,2]"), Left(WireError.NotAnObject))
    val noProvenance = Wire.toJson(Fixtures.venue)
    noProvenance.obj.remove("provenance")
    assert(
      Wire.fromJson[Venue](noProvenance).left.exists(_.isInstanceOf[WireError.UndecodableRecord])
    )
    val nullProvenance = Wire.toJson(Fixtures.venue)
    nullProvenance("provenance") = ujson.Null
    assertEquals(
      Wire.fromJson[Venue](nullProvenance),
      Left(
        WireError.UndecodableRecord("Venue", "provenance is null; only Option fields may be null")
      )
    )
    val nullString = Wire.toJson(Fixtures.work)
    nullString("authors")(1)("provenance")("runId") = ujson.Null
    assertEquals(
      Wire.fromJson[WorkRecord](nullString),
      Left(
        WireError.UndecodableRecord(
          "WorkRecord",
          "authors[1].provenance.runId is null; only Option fields may be null"
        )
      )
    )
    val nullInList = Wire.toJson(Fixtures.work)
    nullInList("provenance")("sourceRecordIds") = ujson.Arr(ujson.Null)
    assert(Wire.fromJson[WorkRecord](nullInList).isLeft, "null inside a list")
    val badEnum = Wire.toJson(Fixtures.matchDecision)
    badEnum("decision") = "MAYBE"
    assert(Wire.fromJson[MatchDecision](badEnum).isLeft, "unknown enum wire value")
    val badInstant = Wire.toJson(Fixtures.matchDecision)
    badInstant("decidedAt") = "yesterday"
    assert(Wire.fromJson[MatchDecision](badInstant).isLeft)
  }

  test("Option fields are written as null and must be present when read") {
    import RecordCodec.given
    val json = Wire.toJson(Fixtures.venue.copy(acronym = None))
    assertEquals(json("acronym"), ujson.Null)
    assertEquals(Wire.fromJson[Venue](json).map(_.acronym), Right(None))
    val absent = ujson.copy(json)
    absent.obj.remove("acronym")
    assert(Wire.fromJson[Venue](absent).isLeft, "an absent Option key is a decode error")
  }

  test("readValidated rejects a well-formed but invalid record") {
    import RecordCodec.given
    val bad = Fixtures.coauthorEdge.copy(researcherA = Fixtures.pairB, researcherB = Fixtures.pairA)
    Wire.readValidated[CoauthorEdge](Wire.write(bad)) match
      case Left(WireError.InvalidRecord("CoauthorEdge", errs)) => assert(errs.nonEmpty)
      case other                                               => fail(s"unexpected $other")
    assertEquals(
      Wire.readValidated[CoauthorEdge](Wire.write(Fixtures.coauthorEdge)),
      Right(Fixtures.coauthorEdge)
    )
  }

  test("enum wire names are frozen") {
    def wires(vs: Array[? <: WireEnum]) = vs.map(_.wire).toVector
    assertEquals(
      wires(MatchOutcome.values),
      Vector("ACCEPTED", "REJECTED", "UNRESOLVED", "CONFLICT")
    )
    assertEquals(
      wires(VerificationStatus.values),
      Vector("VERIFIED", "PARTIALLY_SUPPORTED", "UNSUPPORTED", "CONFLICTING")
    )
    assertEquals(
      wires(SourceType.values),
      Vector("DBLP", "OPENALEX", "ORCID", "CROSSREF", "SEMANTIC_SCHOLAR", "ARXIV", "SCHOLARCHAIN")
    )
    assertEquals(
      wires(EvidenceType.values),
      Vector(
        "PUBLICATION",
        "AUTHORSHIP",
        "COAUTHOR_EDGE",
        "GRAPH_PATH",
        "METRIC",
        "TEXT_CHUNK",
        "MATCH_DECISION"
      )
    )
    assertEquals(
      wires(CollaborationMetric.values),
      Vector(
        "PUBLICATION_COUNT",
        "DISTINCT_COAUTHOR_COUNT",
        "TOTAL_COAUTHOR_OCCURRENCES",
        "AVERAGE_COAUTHORS_PER_PAPER",
        "MAXIMUM_COAUTHORS_ON_ONE_PAPER",
        "WEIGHTED_DEGREE",
        "JOINT_PUBLICATION_COUNT",
        "COMPONENT_SIZE",
        "BRIDGE_SCORE",
        "CORENESS"
      )
    )
    assertEquals(
      wires(QueryOperation.values),
      Vector(
        "RESOLVE_RESEARCHER",
        "RESEARCHER_RANKING",
        "MAXIMUM_TEAM_SIZE",
        "DIRECT_COAUTHORS",
        "SHORTEST_PATH",
        "COMPONENT_LOOKUP",
        "COMMUNITY_COMPARISON",
        "BRIDGE_RANKING",
        "TEMPORAL_COMPARISON",
        "TOPIC_FILTER",
        "INSTITUTION_FILTER",
        "SEMANTIC_EXPLANATION"
      )
    )
    assertEquals(
      wires(NodeClass.values),
      Vector(
        "Researcher",
        "AuthorMention",
        "Work",
        "Venue",
        "Institution",
        "Topic",
        "TextChunk",
        "DatasetSnapshot"
      )
    )
    assertEquals(
      wires(EdgeClass.values),
      Vector(
        "AUTHORED",
        "RESOLVES_TO",
        "COAUTHORED_WITH",
        "PUBLISHED_IN",
        "AFFILIATED_WITH",
        "HAS_TOPIC",
        "DERIVED_FROM",
        "SUPPORTED_BY"
      )
    )
    assertEquals(EdgeClass.values.filter(_.undirected).toVector, Vector(EdgeClass.CoauthoredWith))
  }

  test("Long values up to 2^53-1 survive a round trip; larger ones are refused") {
    import RecordCodec.given
    val max = (1L << 53) - 1
    val ok = Fixtures.metrics.copy(totalCoauthorOccurrences = max)
    assertEquals(Wire.read[ResearcherMetrics](Wire.write(ok)), Right(ok))
    val neg = Fixtures.metrics.copy(totalCoauthorOccurrences = -max)
    assertEquals(Wire.read[ResearcherMetrics](Wire.write(neg)), Right(neg))
    List(max + 1, Long.MaxValue, Long.MinValue).foreach { big =>
      val r = Fixtures.metrics.copy(totalCoauthorOccurrences = big)
      intercept[Exception](Wire.write(r))
      intercept[Exception](Wire.toJson(r))
    }
  }
