package scholarchain.core.wire

import munit.FunSuite
import scala.io.Source
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.Fixtures
import scholarchain.core.ids.StableIds

class ExportContractSuite extends FunSuite:
  private def fixture(name: String): ujson.Value =
    val stream = getClass.getClassLoader.getResourceAsStream(s"export-v1/$name.v1.json")
    assert(stream != null)
    try ujson.read(Source.fromInputStream(stream, "UTF-8").mkString)
    finally stream.close()

  private def frozen[T: RecordCodec: scholarchain.core.validation.Validator](name: String): Unit =
    val expected = fixture(name)
    val record = Wire.fromJsonValidated[T](expected)
    assert(record.isRight, s"$name: $record")
    assertEquals(Wire.toJson(record.toOption.get): ujson.Value, expected)
    val wrongVersion = ujson.copy(expected)
    wrongVersion("schemaVersion") = 2
    assert(Wire.fromJsonValidated[T](wrongVersion).isLeft)

  test("frozen export examples round trip and reject unsupported schema versions") {
    frozen[CommunityMembership]("CommunityMembership")
    frozen[CommunitySize]("CommunitySize")
    frozen[CrossCommunityEdge]("CrossCommunityEdge")
    frozen[PathEvidence]("PathEvidence")
    frozen[SemanticDocument]("SemanticDocument")
    frozen[LoadManifest]("LoadManifest")
  }

  test("cross-community edges reject reversed endpoints and missing evidence") {
    val json = fixture("CrossCommunityEdge")
    val a = json("communityA").str
    json("communityA") = json("communityB")
    json("communityB") = a
    assert(Wire.fromJsonValidated[CrossCommunityEdge](json).isLeft)
    json("coauthorEdgeIds") = ujson.Arr()
    assert(Wire.fromJsonValidated[CrossCommunityEdge](json).isLeft)
  }

  test("path evidence rejects wrong hop count") {
    val json = fixture("PathEvidence")
    json("coauthorEdgeIds") = ujson.Arr()
    assert(Wire.fromJsonValidated[PathEvidence](json).isLeft)
  }

  test("semantic document rejects altered hash, pointer and missing provenance") {
    val json = fixture("SemanticDocument")
    json("textHash") = "sha256:" + ("0" * 64)
    assert(Wire.fromJsonValidated[SemanticDocument](json).isLeft)
    json("textS3Uri") = ""
    json.obj.remove("provenance")
    assert(Wire.fromJsonValidated[SemanticDocument](json).isLeft)
  }

  test("manifest covers four destinations and rejects unknown destination") {
    val json = fixture("LoadManifest")
    List("NEPTUNE", "DYNAMODB", "S3_VECTORS", "S3").foreach { destination =>
      json("destination") = destination
      assert(Wire.fromJsonValidated[LoadManifest](json).isRight)
    }
    json("destination") = "other"
    assert(Wire.fromJsonValidated[LoadManifest](json).isLeft)
  }

  test("community membership round trips and rejects an inverted window") {
    val membership = CommunityMembership(
      Fixtures.metrics.researcherId,
      Fixtures.metrics.researcherId,
      2015,
      2026,
      Fixtures.metrics.provenance
    )
    assertEquals(Wire.readValidated[CommunityMembership](Wire.write(membership)), Right(membership))
    assert(Validation.errors(membership.copy(windowStartYear = 2027)).nonEmpty)
  }

  test("path evidence rejects a separator in its source URI without throwing") {
    val json = fixture("PathEvidence")
    json("sourceUri") = "neptune://graph/a\u001fb"
    assert(Wire.fromJsonValidated[PathEvidence](json).isLeft)
  }

  test("path evidence identity includes the selected window") {
    val json = fixture("PathEvidence")
    json("windowStartYear") = 2016
    assert(Wire.fromJsonValidated[PathEvidence](json).isLeft)
    val path = Wire.fromJson[PathEvidence](json).toOption.get
    val newId = PathEvidence.stableId(
      path.researcherIds,
      path.coauthorEdgeIds,
      path.sourceUri,
      path.windowStartYear,
      path.windowEndYear,
      path.provenance.policyVersion,
      path.provenance.promptVersion
    )
    assertNotEquals(newId, path.evidenceId)
    json("evidenceId") = newId
    assert(Wire.fromJsonValidated[PathEvidence](json).isRight)
  }

  test("semantic document rejects a separator in sourceVersion") {
    val json = fixture("SemanticDocument")
    json("sourceVersion") = "source\u001fv1"
    assert(Wire.fromJsonValidated[SemanticDocument](json).isLeft)
  }

  test("S3 object URIs require bucket and object") {
    for invalid <- List("s3:///paper", "s3://bucket/", "s3://bucket", "s3://a b/key") do
      val document = fixture("SemanticDocument")
      document("textS3Uri") = invalid
      assert(Wire.fromJsonValidated[SemanticDocument](document).isLeft, invalid)
      val manifest = fixture("LoadManifest")
      manifest("artifactUri") = invalid
      assert(Wire.fromJsonValidated[LoadManifest](manifest).isLeft, invalid)
  }

  test("document type rejects an unrelated stable entity kind") {
    for documentType <- DocumentType.values do
      val document = fixture("SemanticDocument")
      val unrelatedId = Fixtures.metrics.provenance.runId
      val hash = document("textHash").str
      document("documentType") = documentType.wire
      document("entityId") = unrelatedId
      document("documentId") = StableIds.chunkId(unrelatedId, "source-v1", documentType, None, hash)
      assert(Wire.fromJsonValidated[SemanticDocument](document).isLeft, documentType.wire)
  }

  test("each document type accepts its intended entity kind") {
    val types = Vector(
      DocumentType.ResearcherProfile -> Fixtures.metrics.researcherId,
      DocumentType.CommunitySummary -> Fixtures.metrics.researcherId,
      DocumentType.PaperAbstract -> "work:dblp:conf/example/DoeR19",
      DocumentType.CollaborationPath -> "evidence:1b367890315be3b284432493595906f8",
      DocumentType.TopicInstitutionSummary -> "topic:openalex:T123"
    )
    types.foreach { (documentType, entityId) =>
      val document = fixture("SemanticDocument")
      document("documentType") = documentType.wire
      document("entityId") = entityId
      document("documentId") = StableIds.chunkId(
        entityId,
        "source-v1",
        documentType,
        None,
        document("textHash").str
      )
      assert(Wire.fromJsonValidated[SemanticDocument](document).isRight, documentType.wire)
    }
  }

  test("community representative cannot sort after its member") {
    val json = fixture("CommunityMembership")
    json("communityId") = "researcher:sc1:780ed6f4b0f3df6b9390e18ed5f98b4a"
    assert(Wire.fromJsonValidated[CommunityMembership](json).isLeft)
  }

  test("hash inputs reject lone surrogates and allow valid supplementary characters") {
    val loneSurrogate = new String(Array(0xd800.toChar))
    val otherSurrogate = new String(Array(0xd801.toChar))
    val path = Wire.fromJson[PathEvidence](fixture("PathEvidence")).toOption.get
    val validDocument = Wire.fromJson[SemanticDocument](fixture("SemanticDocument")).toOption.get
    for invalid <- List(loneSurrogate, otherSurrogate) do
      assert(Validation.errors(validDocument.copy(sourceVersion = invalid)).nonEmpty)
      assert(Validation.errors(path.copy(sourceUri = invalid)).nonEmpty)
      val document = fixture("SemanticDocument")
      document("sourceVersion") = invalid
      assert(Wire.fromJsonValidated[SemanticDocument](document).isLeft)
      val json = fixture("PathEvidence")
      json("sourceUri") = s"neptune://graph/$invalid"
      assert(Wire.fromJsonValidated[PathEvidence](json).isLeft)
      intercept[IllegalArgumentException] {
        PathEvidence.stableId(
          path.researcherIds,
          path.coauthorEdgeIds,
          invalid,
          path.windowStartYear,
          path.windowEndYear,
          path.provenance.policyVersion,
          path.provenance.promptVersion
        )
      }
    for escape <- List("\\ud800", "\\ud801") do
      val documentJson = ujson
        .write(fixture("SemanticDocument"))
        .replace("\"source-v1\"", s"\"$escape\"")
      assert(Wire.readValidated[SemanticDocument](documentJson).isLeft)
      val pathJson = ujson
        .write(fixture("PathEvidence"))
        .replace("neptune://graph/coauthored-with", s"neptune://graph/$escape")
      assert(Wire.readValidated[PathEvidence](pathJson).isLeft)
    val validSupplementary = "version-\ud83d\ude00"
    val validUri = "neptune://graph/\ud83d\ude00"
    val validPathId = PathEvidence.stableId(
      path.researcherIds,
      path.coauthorEdgeIds,
      validUri,
      path.windowStartYear,
      path.windowEndYear,
      path.provenance.policyVersion,
      path.provenance.promptVersion
    )
    assert(Validation.errors(path.copy(sourceUri = validUri, evidenceId = validPathId)).isEmpty)
    val document = fixture("SemanticDocument")
    document("sourceVersion") = validSupplementary
    document("documentId") = StableIds.chunkId(
      document("entityId").str,
      validSupplementary,
      DocumentType.ResearcherProfile,
      None,
      document("textHash").str
    )
    assert(Wire.fromJsonValidated[SemanticDocument](document).isRight)
  }

  test("path evidence rejects a repeated edge") {
    val json = fixture("PathEvidence")
    val path = Wire.fromJson[PathEvidence](json).toOption.get
    val researchers = path.researcherIds :+ "researcher:sc1:00000000000000000000000000000000"
    val edges = Vector.fill(2)(path.coauthorEdgeIds.head)
    json("researcherIds") = ujson.Arr.from(researchers)
    json("coauthorEdgeIds") = ujson.Arr.from(edges)
    json("evidenceId") = PathEvidence.stableId(
      researchers,
      edges,
      path.sourceUri,
      path.windowStartYear,
      path.windowEndYear,
      path.provenance.policyVersion,
      path.provenance.promptVersion
    )
    assert(Wire.fromJsonValidated[PathEvidence](json).isLeft)
  }

  test("semantic producer ID rejects malformed fields and preserves valid chunk IDs") {
    val doc = Wire.fromJson[SemanticDocument](fixture("SemanticDocument")).toOption.get
    for invalid <- List(
        new String(Array(0xd800.toChar)),
        new String(Array(0xdc00.toChar)),
        "bad\u001fversion",
        " "
      )
    do
      intercept[IllegalArgumentException] {
        SemanticDocument.stableId(
          doc.entityId,
          invalid,
          doc.documentType,
          doc.ordinal,
          doc.textHash
        )
      }
    intercept[IllegalArgumentException] {
      SemanticDocument.stableId("invalid", doc.sourceVersion, doc.documentType, None, doc.textHash)
    }
    intercept[IllegalArgumentException] {
      SemanticDocument.stableId(
        doc.entityId,
        doc.sourceVersion,
        doc.documentType,
        Some(-1),
        doc.textHash
      )
    }
    intercept[IllegalArgumentException] {
      SemanticDocument.stableId(doc.entityId, doc.sourceVersion, doc.documentType, None, "bad")
    }
    assertEquals(
      SemanticDocument
        .stableId(doc.entityId, doc.sourceVersion, doc.documentType, doc.ordinal, doc.textHash),
      doc.documentId
    )
    val supplementary = "version-\ud83d\ude00"
    assertEquals(
      SemanticDocument
        .stableId(doc.entityId, supplementary, doc.documentType, doc.ordinal, doc.textHash),
      StableIds.chunkId(doc.entityId, supplementary, doc.documentType, doc.ordinal, doc.textHash)
    )
  }

  test("semantic producer ID rejects null JVM reference arguments") {
    val doc = Wire.fromJson[SemanticDocument](fixture("SemanticDocument")).toOption.get
    val nullPayload = Some(null).asInstanceOf[Option[Int]]
    val invalidPayload = Some("zero").asInstanceOf[Option[Int]]
    assert(Validation.errors(doc.copy(ordinal = nullPayload)).nonEmpty)
    assert(Validation.errors(doc.copy(ordinal = invalidPayload)).nonEmpty)
    assert(Wire.fromJsonValidated[SemanticDocument](fixture("SemanticDocument")).isRight)
    intercept[IllegalArgumentException] {
      SemanticDocument.stableId(
        doc.entityId,
        doc.sourceVersion,
        doc.documentType,
        nullPayload,
        doc.textHash
      )
    }
    intercept[IllegalArgumentException] {
      SemanticDocument.stableId(
        doc.entityId,
        doc.sourceVersion,
        doc.documentType,
        invalidPayload,
        doc.textHash
      )
    }
    intercept[IllegalArgumentException] {
      SemanticDocument.stableId(
        doc.entityId,
        doc.sourceVersion,
        doc.documentType,
        null,
        doc.textHash
      )
    }
    intercept[IllegalArgumentException] {
      SemanticDocument.stableId(doc.entityId, doc.sourceVersion, null, None, doc.textHash)
    }
    intercept[IllegalArgumentException] {
      SemanticDocument.stableId(null, doc.sourceVersion, doc.documentType, None, doc.textHash)
    }
    intercept[IllegalArgumentException] {
      SemanticDocument.stableId(doc.entityId, null, doc.documentType, None, doc.textHash)
    }
    intercept[IllegalArgumentException] {
      SemanticDocument.stableId(doc.entityId, doc.sourceVersion, doc.documentType, None, null)
    }
    assertNotEquals(
      SemanticDocument
        .stableId(doc.entityId, doc.sourceVersion, doc.documentType, None, doc.textHash),
      SemanticDocument.stableId(
        doc.entityId,
        doc.sourceVersion,
        doc.documentType,
        Some(0),
        doc.textHash
      )
    )
  }
