package scholarchain.contracts

import java.nio.file.{Files, Path}

import scholarchain.contracts.ContractSupport.{Family, describe, h, textHashOf}
import scholarchain.core.ids.IdHash
import scholarchain.core.model.*
import scholarchain.core.wire.WireError

class ExportV1ContractSuite extends munit.FunSuite {
  private val member = Family[CommunityMembership]("CommunityMembership")
  private val size = Family[CommunitySize]("CommunitySize")
  private val crossEdge = Family[CrossCommunityEdge]("CrossCommunityEdge")
  private val path = Family[PathEvidence]("PathEvidence")
  private val document = Family[SemanticDocument]("SemanticDocument")
  private val manifest = Family[LoadManifest]("LoadManifest")
  private val windowed: Vector[Family[?]] = Vector(member, size, crossEdge, path, document)

  // sbt check runs from the repository root. Both tracks use this exact fixture set.
  private val goldenDir = Path.of("tests", "module-unit", "core", "resources", "export-v1")

  private def golden(family: Family[?]): String =
    Files.readString(goldenDir.resolve(s"${family.name}.v1.json"))

  private def fresh(family: Family[?]): ujson.Value = ujson.read(golden(family))

  private def valid[A](result: Either[WireError, A]): A =
    result.fold(error => fail(error.message), identity)

  private def pathEvidenceId(json: ujson.Value): ujson.Str = {
    val provenance = json("provenance")
    val nodes = json("researcherIds").arr.map(_.str).toVector
    val edges = json("coauthorEdgeIds").arr.map(_.str).toVector
    val fields = Vector(
      json("sourceUri").str,
      json("windowStartYear").num.toInt.toString,
      json("windowEndYear").num.toInt.toString,
      provenance("policyVersion").strOpt.getOrElse(""),
      provenance("promptVersion").strOpt.getOrElse(""),
      nodes.size.toString
    ) ++ nodes ++ Vector(edges.size.toString) ++ edges
    ujson.Str("evidence:" + h("scholarchain/path-evidence/v1", fields))
  }

  private def invalid(family: Family[?], label: String)(edit: ujson.Value => Unit): Unit = {
    val json = fresh(family)
    edit(json)
    family.fromJsonValidated(json) match {
      case Left(WireError.InvalidRecord(_, errors)) if errors.nonEmpty => ()
      case other => fail(s"${family.name}: $label: ${describe(other)}")
    }
  }

  (windowed :+ manifest).foreach(family => registerFamily(family))

  private def registerFamily[A](family: Family[A]): Unit = {
    test(s"${family.name}: golden v1 envelope and logical columns round-trip") {
      val json = fresh(family)
      val record = valid(family.readValidated(golden(family)))
      val encoded = family.toJson(record)
      assertEquals(family.codec.supportedVersions, Set(1))
      assertEquals(encoded("recordType"), ujson.Str(family.name))
      assertEquals(encoded("schemaVersion"), ujson.Num(1))
      assertEquals(encoded.value.keys.toVector, json.obj.keys.toVector)
      assertEquals(ujson.read(family.write(record)), json)
    }

    test(s"${family.name}: provenance requires source records, run, and policy or prompt") {
      invalid(family, "no source records")(_("provenance")("sourceRecordIds") = ujson.Arr())
      invalid(family, "blank run")(_("provenance")("runId") = ujson.Str(" "))
      invalid(family, "no nonblank version")(_("provenance")("policyVersion") = ujson.Str(" "))

      val json = fresh(family)
      json("provenance")("policyVersion") = ujson.Null
      json("provenance")("promptVersion") = ujson.Str("prompt-v1")
      if (family.name == path.name) json("evidenceId") = pathEvidenceId(json)
      valid(family.fromJsonValidated(json))
    }
  }

  test("invalid JSON, envelope versions and payload field types are rejected") {
    assert(manifest.readValidated(golden(manifest).trim.dropRight(1)).isLeft)
    val envelope = fresh(manifest)
    envelope("schemaVersion") = ujson.Num(2)
    assert(manifest.fromJsonValidated(envelope).isLeft)
    envelope("schemaVersion") = ujson.Str("1")
    assert(manifest.fromJsonValidated(envelope).isLeft)
    assert(member.readValidated(golden(size)).isLeft)

    val malformed = Vector[(Family[?], String, ujson.Value)](
      (size, "memberCount", ujson.Str("2")),
      (size, "memberCount", ujson.Num(9007199254740992d)),
      (size, "memberCount", ujson.Num(1.5)),
      (member, "windowStartYear", ujson.Num(2147483648d)),
      (crossEdge, "coauthorEdgeIds", ujson.Arr(ujson.Null)),
      (manifest, "sourcePointers", ujson.Str("s3://example/inputs/1")),
      (document, "ordinal", ujson.Str("2")),
      (document, "documentType", ujson.Num(1)),
      (path, "provenance", ujson.Null)
    )
    malformed.foreach { (family, field, value) =>
      val json = fresh(family)
      json(field) = value
      assert(family.fromJson(json).isLeft, s"${family.name} accepted $field=$value")
    }
  }

  test("inclusive windows accept equal years and reject reversed bounds") {
    windowed.foreach { family =>
      val json = fresh(family)
      json("windowStartYear") = json("windowEndYear")
      if (family.name == path.name) json("evidenceId") = pathEvidenceId(json)
      valid(family.fromJsonValidated(json))
      invalid(family, "reversed period") { json =>
        json("windowStartYear") = ujson.Num(json("windowEndYear").num + 1)
        if (family.name == path.name) json("evidenceId") = pathEvidenceId(json)
      }
    }
  }

  test("community exports require researcher IDs, positive sizes and canonical edge pairs") {
    invalid(member, "wrong ID kind")(_("researcherId") = fresh(path)("evidenceId"))
    invalid(size, "zero members")(_("memberCount") = ujson.Num(0))
    val edge = fresh(crossEdge)
    invalid(crossEdge, "swapped endpoints") { json =>
      json("communityA") = edge("communityB")
      json("communityB") = edge("communityA")
    }
    invalid(crossEdge, "self-pair")(json => json("communityB") = json("communityA"))
    invalid(crossEdge, "no supporting edges")(_("coauthorEdgeIds") = ujson.Arr())
    invalid(crossEdge, "duplicate supporting edge") { json =>
      val id = json("coauthorEdgeIds")(0)
      json("coauthorEdgeIds") = ujson.Arr(id, id)
    }
  }

  test("a community representative cannot sort after a known member") {
    val edge = fresh(crossEdge)
    invalid(member, "representative sorts after its member")(_("communityId") = edge("communityB"))
  }

  test("graph path IDs depend on node order and paths require one edge per hop") {
    val json = fresh(path)
    assertEquals(json("evidenceId"), pathEvidenceId(json))
    invalid(path, "reordered nodes with stale evidence ID") { json =>
      json("researcherIds") = ujson.Arr.from(json("researcherIds").arr.reverse)
    }
    invalid(path, "missing hop edge with matching evidence ID") { json =>
      json("coauthorEdgeIds") = ujson.Arr()
      json("evidenceId") = pathEvidenceId(json)
    }
    invalid(path, "wrong hop ID kind with matching evidence ID") { json =>
      json("coauthorEdgeIds") = ujson.Arr(json("evidenceId"))
      json("evidenceId") = pathEvidenceId(json)
    }
    invalid(path, "repeated researcher with matching evidence ID") { json =>
      val researcher = json("researcherIds")(0)
      json("researcherIds") = ujson.Arr(researcher, researcher)
      json("evidenceId") = pathEvidenceId(json)
    }
    invalid(path, "blank evidence URI with matching evidence ID") { json =>
      json("sourceUri") = ujson.Str(" ")
      json("evidenceId") = pathEvidenceId(json)
    }
  }

  test("the same researcher path in a different time window needs a different evidence ID") {
    val json = fresh(path)
    val original = valid(path.fromJsonValidated(json))
    json("windowStartYear") = ujson.Num(original.windowStartYear + 1)
    assert(path.fromJsonValidated(json).isLeft)
    json("evidenceId") = pathEvidenceId(json)
    val later = valid(path.fromJsonValidated(json))
    assertEquals(later.researcherIds, original.researcherIds)
    assertNotEquals(later.evidenceId, original.evidenceId)
  }

  test("semantic documents bind the normalized text hash and optional chunk ordinal") {
    val json = fresh(document)
    assertEquals(valid(document.fromJsonValidated(json)).ordinal, None)
    val hash = textHashOf("Caf\u00e9")
    assertEquals(IdHash.textHash("Cafe\u0301"), hash)
    json("textHash") = ujson.Str(hash)
    json("ordinal") = ujson.Num(2)
    val fields = Vector(json("entityId").str, json("sourceVersion").str, "RESEARCHER_PROFILE")
    json("documentId") =
      ujson.Str("chunk:" + h("scholarchain/chunk/v1", fields ++ Vector("2", hash)))
    assertEquals(valid(document.fromJsonValidated(json)).ordinal, Some(2))
    invalid(document, "negative chunk ordinal")(_("ordinal") = ujson.Num(-1))
    invalid(document, "stale chunk ID after a text change") { json =>
      json("textHash") = ujson.Str(textHashOf("changed text"))
    }
    invalid(document, "confusable URI prefix")(_("textS3Uri") = ujson.Str("s\uFF13://example/text"))
    invalid(document, "non-S3 text URI")(_("textS3Uri") = ujson.Str("https://example/text"))
    invalid(document, "missing source pointers")(_("sourcePointers") = ujson.Arr())
  }

  test("stable ID fields reject the reserved separator through validated reads") {
    invalid(path, "separator in the graph path source URI") { json =>
      json("sourceUri") = ujson.Str("neptune://graph/segment\u001fother")
    }
    invalid(document, "separator in the chunk source version") { json =>
      json("sourceVersion") = ujson.Str("source\u001fv1")
    }
  }

  test("a researcher profile requires a researcher entity ID") {
    invalid(document, "evidence ID belongs to a different entity kind") { json =>
      val entityId = fresh(path)("evidenceId").str
      val fields = Vector(entityId, json("sourceVersion").str, "RESEARCHER_PROFILE", "")
      json("entityId") = ujson.Str(entityId)
      json("documentId") =
        ujson.Str("chunk:" + h("scholarchain/chunk/v1", fields :+ json("textHash").str))
    }
  }

  test("artifact references require an S3 bucket") {
    invalid(manifest, "empty artifact bucket")(_("artifactUri") = ujson.Str("s3:///graph/1"))
    invalid(document, "empty text bucket")(_("textS3Uri") = ujson.Str("s3:///profiles/1"))
  }

  test("manifests accept all four targets and bind artifact metadata to the producing run") {
    val json = fresh(manifest)
    val count: Long = 2147483648L
    json("recordCount") = ujson.Num(count.toDouble)
    Vector("NEPTUNE", "DYNAMODB", "S3_VECTORS", "S3").foreach { destination =>
      json("destination") = ujson.Str(destination)
      val record = valid(manifest.fromJsonValidated(json))
      assertEquals(record.destination, destination)
      assertEquals(record.recordCount, count)
    }
    json("recordCount") = ujson.Num(0)
    assertEquals(valid(manifest.fromJsonValidated(json)).recordCount, 0L)
    invalid(manifest, "unknown target")(_("destination") = ujson.Str("OPEN_SEARCH"))
    invalid(manifest, "different producing run")(_("runId") = ujson.Str("run:" + "0" * 32))
    invalid(manifest, "negative record count")(_("recordCount") = ujson.Num(-1))
    invalid(manifest, "empty S3 URI")(_("artifactUri") = ujson.Str("s3://"))
    invalid(manifest, "uppercase hash digit")(_("contentHash") = ujson.Str("sha256:" + "A" * 64))
    invalid(manifest, "duplicate source pointers") { json =>
      val pointer = json("sourcePointers")(0)
      json("sourcePointers") = ujson.Arr(pointer, pointer)
    }
  }
}
