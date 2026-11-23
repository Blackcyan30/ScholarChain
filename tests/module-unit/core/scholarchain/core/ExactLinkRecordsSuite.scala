package scholarchain.core

import scala.io.Source
import munit.FunSuite
import scholarchain.core.ids.{OrcidWorkIdentifiers, StableIds}
import scholarchain.core.model.*
import scholarchain.core.validation.{Rule, Validation, Validator}
import scholarchain.core.wire.{RecordCodec, Wire, WireError}

class ExactLinkRecordsSuite extends FunSuite:
  private def fixture(name: String, version: Int = 1): String =
    val source = Source.fromResource(s"wire/$name.v$version.json")
    try source.mkString
    finally source.close()

  private def read[T: RecordCodec: Validator](name: String, version: Int = 1): T =
    Wire.readValidated[T](fixture(name, version)).fold(error => fail(error.message), identity)

  private def assertInvalid(entry: ExactIndexEntry, field: String): Unit =
    Wire.readValidated[ExactIndexEntry](Wire.write(entry)) match
      case Left(WireError.InvalidRecord("ExactIndexEntry", errors)) =>
        assert(errors.exists(_.path == field), errors.map(_.render).mkString(", "))
      case other => fail(s"expected invalid $field, got $other")

  private def workLink: ExactLinkEvidence = read[ExactLinkEvidence]("ExactLinkEvidence", 5)
  private def author: SourceAuthorObservation =
    read[SourceAuthorObservation]("SourceAuthorObservation")
  private def orcidEntry: ExactIndexEntry = read[ExactIndexEntry]("ExactIndexEntryOrcid", 4)
  private def mentionEntry: ExactIndexEntry = read[ExactIndexEntry]("ExactIndexEntryMention", 4)

  private def orcidDoi(entryId: String, normalizedDoi: String, rawDoi: String): ExactIndexEntry =
    val entry = orcidEntry
    val assertion = entry.orcidAssertion.get.copy(
      identifiers = Vector(OrcidWorkIdentifier("doi", rawDoi, Some("self"))),
      workIds = Vector(s"work:doi:$normalizedDoi")
    )
    entry.copy(entryId = entryId, idValue = normalizedDoi, orcidAssertion = Some(assertion))

  private def profileEntry(
      idType: ExactIdType,
      idValue: String,
      subjectId: String,
      provenance: Provenance
  ): ExactIndexEntry =
    ExactIndexEntry(
      ExactIndexEntry.id(idType, idValue, subjectId),
      idType,
      idValue,
      subjectId,
      provenance,
      None,
      None,
      None
    )

  test("existing v1 keys read unchanged and adapt to the frozen exact index") {
    val original = read[ExactIdentifierKey]("ExactIdentifierKey")
    val entry = ExactIndexEntry.fromV1(original)
    assertEquals(Wire.toJson(entry), ujson.read(fixture("ExactIndexEntry", 4)))
    assertEquals(read[ExactIndexEntry]("ExactIndexEntry", 4), entry)
    assert(Validation.errors(entry.copy(idValue = "invalid")).exists(_.rule == Rule.MalformedId))
    assert(
      Validation
        .errors(entry.copy(entryId = "evidence:" + "0" * 32))
        .exists(_.rule == Rule.IdMismatch)
    )
    assertInvalid(entry.copy(authorPosition = Some(0)), "authorPosition")
  }

  test("readers reject the frozen superseded index and link versions") {
    val obsolete = (1 to 3).map("ExactIndexEntry" -> _) :+ ("ExactIndexEntryOrcid" -> 3)
    for (name, version) <- obsolete do
      assertEquals(
        Wire.readValidated[ExactIndexEntry](fixture(name, version)),
        Left(WireError.UnsupportedSchemaVersion("ExactIndexEntry", version, Set(4)))
      )
    for version <- 1 to 4 do
      assertEquals(
        Wire.readValidated[ExactLinkEvidence](fixture("ExactLinkEvidence", version)),
        Left(WireError.UnsupportedSchemaVersion("ExactLinkEvidence", version, Set(5)))
      )
  }

  test("an escaped lone surrogate cannot reuse the frozen question-mark DOI hash") {
    val json = ujson.read(fixture("ExactIndexEntry", 4))
    json("idValue") = "10.1234/?"
    json("entryId") = "evidence:7b17ba46d492323695d2dc22d13d4281"
    val questionMark = ujson.write(json)
    assert(Wire.readValidated[ExactIndexEntry](questionMark).isRight)
    for escape <- Vector("\\uD800", "\\uDC00") do
      val invalid = questionMark.replace("10.1234/?", s"10.1234/$escape")
      assert(Wire.readValidated[ExactIndexEntry](invalid).isLeft)
  }

  test("exact entry producers accept a supplementary DOI and reject lone surrogates") {
    val entry = workLink.left
    val valid = "10.1234/" + new String(Character.toChars(0x1f600))
    val id = ExactIndexEntry.id(entry.idType, valid, entry.subjectId)
    val updated = entry.copy(idValue = valid, entryId = id)
    assertEquals(Wire.readValidated[ExactIndexEntry](Wire.write(updated)), Right(updated))
    val validSubject = s"work:doi:$valid"
    assertEquals(ExactIndexEntry.decisionEndpoint(validSubject), Some(validSubject))
    for code <- Vector(0xd800, 0xdc00) do
      val invalid = new String(Array(code.toChar))
      val invalidSubject = s"work:doi:10.1234/$invalid"
      intercept[IllegalArgumentException](
        ExactIndexEntry.id(entry.idType, s"10.1234/$invalid", entry.subjectId)
      )
      intercept[IllegalArgumentException](
        ExactIndexEntry.id(entry.idType, valid, invalidSubject)
      )
      assertEquals(ExactIndexEntry.decisionEndpoint(invalidSubject), None)
  }

  test("a lone surrogate in the native DOI cannot borrow a mention bound to a question mark") {
    val entry = mentionEntry
    val subject = StableIds.mentionId(SourceType.Crossref, "10.1234/?", 0)
    val key = ExactIdentifierKey(
      entry.idType,
      entry.idValue,
      subject,
      entry.provenance.copy(
        sourceType = SourceType.Crossref,
        sourceRecordIds = Vector("10.1234/?"),
        snapshotId = Some("snapshot:crossref:sample")
      )
    )
    val valid = ExactIndexEntry.fromV1(key, Some(0))
    val json = Wire.write(valid)
    assertEquals(Wire.readValidated[ExactIndexEntry](json), Right(valid))
    assert(Wire.readValidated[ExactIndexEntry](json.replace("10.1234/?", "10.1234/\\uD800")).isLeft)
  }

  test("exact link policy hashes accept supplementary characters and reject lone surrogates") {
    val link = workLink
    def id(policy: String): String =
      ExactLinkEvidence.id(link.left.entryId, link.right.entryId, link.outcome, policy)
    val supplementary = "exact-" + new String(Character.toChars(0x1f600))
    val valid = link.copy(
      evidenceId = id(supplementary),
      provenance = link.provenance.copy(policyVersion = Some(supplementary))
    )
    assertEquals(Wire.readValidated[ExactLinkEvidence](Wire.write(valid)), Right(valid))
    val questionMark = link.copy(
      evidenceId = id("exact-?"),
      provenance = link.provenance.copy(policyVersion = Some("exact-?"))
    )
    val json = Wire.write(questionMark)
    assertEquals(Wire.readValidated[ExactLinkEvidence](json), Right(questionMark))
    assert(Wire.readValidated[ExactLinkEvidence](json.replace("exact-?", "exact-\\uD800")).isLeft)
    val invalid = new String(Array(0xd800.toChar))
    intercept[IllegalArgumentException](id(invalid))
    intercept[IllegalArgumentException](
      ExactLinkEvidence.id(invalid, link.right.entryId, link.outcome, supplementary)
    )
  }

  test("a fallback work cannot borrow a second native identifier from provenance") {
    val base = workLink.right
    val fallback = StableIds.scholarChainWorkId("example work", Some(2026), Some("example author"))
    val forged = base.copy(
      entryId = ExactIndexEntry.id(ExactIdType.OpenAlexWork, "W2", fallback),
      idType = ExactIdType.OpenAlexWork,
      idValue = "W2",
      subjectId = fallback,
      provenance = base.provenance.copy(sourceRecordIds = Vector("W1", "W2"))
    )
    assertInvalid(forged, "provenance.sourceRecordIds")
    assertInvalid(
      forged.copy(provenance = forged.provenance.copy(sourceRecordIds = Vector("W2"))),
      "subjectId"
    )
  }

  test("work evidence preserves foreign aliases and binds native identifiers to source subjects") {
    val alias = workLink.right
    assertEquals(Validation.errors(alias), Vector.empty)
    val native = alias.copy(
      idType = ExactIdType.OpenAlexWork,
      idValue = "W1",
      entryId = ExactIndexEntry.id(ExactIdType.OpenAlexWork, "W1", alias.subjectId)
    )
    assertEquals(Validation.errors(native), Vector.empty)
    val wrongWork = native.copy(
      idValue = "W2",
      entryId = ExactIndexEntry.id(ExactIdType.OpenAlexWork, "W2", alias.subjectId)
    )
    assertInvalid(wrongWork, "idValue")
    assertInvalid(
      alias.copy(provenance = alias.provenance.copy(sourceRecordIds = Vector("W2"))),
      "subjectId"
    )

    val paperId = "649def34f8be52c8b66281af98ae884c09aef38b"
    val subject = s"work:s2:$paperId"
    val s2 = ExactIndexEntry.fromV1(
      ExactIdentifierKey(
        ExactIdType.S2Paper,
        paperId,
        subject,
        alias.provenance.copy(
          sourceType = SourceType.SemanticScholar,
          sourceRecordIds = Vector(paperId),
          snapshotId = Some("snapshot:s2:2026-11-01")
        )
      )
    )
    assertEquals(Validation.errors(s2), Vector.empty)
    assertInvalid(
      s2.copy(provenance = s2.provenance.copy(snapshotId = Some("snapshot:orcid:2026-11-01"))),
      "provenance.snapshotId"
    )
  }

  test("work and profile keys must identify a single native source row") {
    val source = author
    val profile = profileEntry(
      ExactIdType.OpenAlexAuthor,
      source.sourceRecordId,
      source.observationId,
      source.provenance
    )
    assertEquals(Validation.errors(profile), Vector.empty)
    for (entry, extraKey) <- Vector(workLink.right -> "W2", profile -> "A5062800748") do
      val p = entry.provenance
      for keys <- Vector(
          Vector.empty,
          p.sourceRecordIds :+ extraKey,
          p.sourceRecordIds ++ p.sourceRecordIds
        )
      do
        assertInvalid(
          entry.copy(provenance = p.copy(sourceRecordIds = keys)),
          "provenance.sourceRecordIds"
        )
      assertInvalid(
        entry.copy(provenance = p.copy(sourceRecordIds = Vector(extraKey))),
        "subjectId"
      )
  }

  test("the ORCID identifier asserted by an ORCID profile is its native identifier") {
    val item = orcidEntry.orcidAssertion.get
    val subject = SourceAuthorObservation.id(SourceType.Orcid, item.orcid)
    val valid = profileEntry(ExactIdType.Orcid, item.orcid, subject, item.provenance)
    assertEquals(Validation.errors(valid), Vector.empty)
    val wrongProfile =
      profileEntry(ExactIdType.Orcid, "0000-0001-7348-5625", subject, item.provenance)
    assertInvalid(wrongProfile, "idValue")
  }

  test("an ORCID work entry binds the assertion ID to one profile and put-code") {
    val entry = orcidEntry
    assertEquals(Wire.toJson(entry), ujson.read(fixture("ExactIndexEntryOrcid", 4)))
    val item = entry.orcidAssertion.get
    val otherProfile = "0000-0001-7348-5625"
    val p = item.provenance
    val borrowed = p.copy(sourceRecordIds = Vector(otherProfile, item.orcid))
    assertInvalid(
      entry.copy(provenance = borrowed, orcidAssertion = Some(item.copy(provenance = borrowed))),
      "provenance.sourceRecordIds"
    )
    val switched = p.copy(sourceRecordIds = Vector(otherProfile))
    assertInvalid(
      entry.copy(
        provenance = switched,
        orcidAssertion = Some(item.copy(orcid = otherProfile, provenance = switched))
      ),
      "orcidAssertion.assertionId"
    )
    assertInvalid(entry.copy(provenance = switched), "orcidAssertion")
    assertInvalid(
      entry.copy(orcidAssertion = Some(item.copy(putCode = "118000517"))),
      "orcidAssertion.assertionId"
    )
    assertInvalid(entry.copy(orcidAssertion = None), "orcidAssertion")
  }

  test("an ORCID exact entry rejects a substituted assertion work ID") {
    val json = ujson.read(fixture("ExactIndexEntryOrcid", 4))
    json("orcidAssertion")("workIds") = ujson.Arr("work:doi:10.1234/unrelated")
    Wire.readValidated[ExactIndexEntry](ujson.write(json)) match
      case Left(WireError.InvalidRecord("ExactIndexEntry", errors)) =>
        assert(errors.exists(e => e.path == "orcidAssertion.workIds" && e.rule == Rule.Consistency))
      case other => fail(s"expected mismatched ORCID work IDs to be rejected, got $other")
  }

  test("an ORCID exact entry requires the complete set of distinct supported self work IDs") {
    val entry = orcidEntry
    val item = entry.orcidAssertion.get
    val doi = item.workIds.head
    val arxiv = "work:arxiv:math.GT/0309136"
    val extras = Vector(
      OrcidWorkIdentifier("DOI", s"https://doi.org/${entry.idValue}", Some("self")),
      OrcidWorkIdentifier("arXiv", "arXiv:math.GT/0309136v2", Some("self")),
      OrcidWorkIdentifier("doi", "10.1234/another-work", Some("part-of")),
      OrcidWorkIdentifier("doi", "10.1234/unknown-relationship", None),
      OrcidWorkIdentifier("doı", "10.1234/unsupported-kind", Some("self")),
      OrcidWorkIdentifier("arxiv", "invalid-arxiv-id", Some("self"))
    )
    def withWorkIds(workIds: Vector[String]): ExactIndexEntry =
      entry.copy(orcidAssertion =
        Some(item.copy(identifiers = item.identifiers ++ extras, workIds = workIds))
      )

    for workIds <- Vector(Vector(doi, arxiv), Vector(arxiv, doi)) do
      val valid = withWorkIds(workIds)
      assertEquals(Wire.readValidated[ExactIndexEntry](Wire.write(valid)), Right(valid))

    for invalid <- Vector(
        Vector.empty,
        Vector(doi),
        Vector(arxiv),
        Vector(doi, arxiv, doi),
        Vector(doi, arxiv, "work:doi:10.1234/another-work"),
        Vector(doi, arxiv, "work:doi:10.1234/unknown-relationship"),
        Vector(doi, arxiv, "work:doi:10.1234/unsupported-kind")
      )
    do assertInvalid(withWorkIds(invalid), "orcidAssertion.workIds")
  }

  test("an ORCID exact entry rejects ill-typed assertion identifiers and work IDs") {
    val fields = Vector("kind", "value", "relationship", "workIds")
    for field <- fields do
      val json = ujson.read(fixture("ExactIndexEntryOrcid", 4))
      val assertion = json("orcidAssertion")
      if field == "workIds" then assertion(field) = ujson.Arr(42)
      else assertion("identifiers")(0)(field) = ujson.Num(42)
      Wire.readValidated[ExactIndexEntry](ujson.write(json)) match
        case Left(WireError.UndecodableRecord("ExactIndexEntry", _)) => ()
        case other => fail(s"expected ill-typed $field to be rejected, got $other")
  }

  test("ORCID work links require a self identifier and its original source context") {
    val entry = orcidEntry
    val item = entry.orcidAssertion.get
    assert(item.identifiers.exists(_.relationship.contains("part-of")))
    assertInvalid(entry.copy(assertionRelationship = Some("part-of")), "assertionRelationship")
    assertInvalid(entry.copy(assertionRelationship = None), "assertionRelationship")
    val wrongIdentifier = OrcidWorkIdentifier("doi", "10.1234/other", Some("self"))
    val partOf = OrcidWorkIdentifier("doi", s"https://doi.org/${entry.idValue}", Some("part-of"))
    for identifiers <- Vector(Vector(wrongIdentifier), Vector(partOf), item.identifiers :+ partOf)
    do
      assertInvalid(
        entry.copy(orcidAssertion = Some(item.copy(identifiers = identifiers))),
        "orcidAssertion.identifiers"
      )
    val subject = s"work:doi:${entry.idValue}"
    val relabeled = entry.copy(
      subjectId = subject,
      entryId = ExactIndexEntry.id(entry.idType, entry.idValue, subject),
      assertionRelationship = None,
      orcidAssertion = None,
      provenance = entry.provenance.copy(sourceType = SourceType.OpenAlex)
    )
    assertInvalid(relabeled, "provenance.snapshotId")
    assertInvalid(
      relabeled.copy(provenance =
        relabeled.provenance.copy(snapshotId = Some("snapshot:openalex:2026-10"))
      ),
      "provenance.sourceRecordIds"
    )
    assert(
      Validation
        .errors(entry.copy(subjectId = author.observationId))
        .exists(_.rule == Rule.MalformedId)
    )
  }

  test("an escaped lone surrogate in an ORCID resolver DOI cannot borrow the question-mark ID") {
    val raw = "https://doi.org/10.1234/?"
    val entry = orcidDoi("evidence:b1e8bb8c4579ed2d963b092d367b1298", "10.1234/?", raw)
    val json = Wire.write(entry)
    assertEquals(Wire.readValidated[ExactIndexEntry](json), Right(entry))
    for escape <- Vector("\\uD800", "\\uDC00") do
      val malformed = json.replace(raw, s"https://doi.org/10.1234/$escape")
      Wire.readValidated[ExactIndexEntry](malformed) match
        case Left(WireError.InvalidRecord("ExactIndexEntry", errors)) =>
          assert(
            errors.exists(e =>
              e.path == "orcidAssertion.identifiers[0].value" && e.rule == Rule.MalformedId
            )
          )
        case _ => fail(s"expected the embedded DOI to be rejected for $escape")
  }

  test("a raw supplementary character in an ORCID resolver DOI preserves the exact identifier") {
    val supplementary = new String(Character.toChars(0x1f600))
    val normalized = s"10.1234/$supplementary"
    val id = "evidence:db8214b1b37641cf94722823154a9e04"
    val rawUrl = s"https://doi.org/$normalized"
    val spellings = Vector(
      normalized,
      s"doi:$normalized",
      "https://doi.org/10.1234/%F0%9F%98%80",
      rawUrl,
      s"\u00a0HtTp://dX.DoI.oRg/$normalized\u0085"
    )
    for raw <- spellings do
      val entry = orcidDoi(id, normalized, raw)
      assertEquals(Wire.readValidated[ExactIndexEntry](Wire.write(entry)), Right(entry), raw)
    val replacement =
      orcidDoi("evidence:afa6d247d1bdc19d63945fdc6578d491", "10.1234/??", rawUrl)
    assertInvalid(replacement, "orcidAssertion.identifiers")
  }

  test("ORCID resolver DOI normalization preserves mixed raw and escaped characters") {
    val supplementary = new String(Character.toChars(0x1f600))
    val entry = orcidDoi(
      "evidence:8d33ec6fcb6b479d3fbcdf063e524ff3",
      s"10.1234/a$supplementary+?",
      s"https://doi.org/10.1234/%41$supplementary+%3F"
    )
    assertEquals(Wire.readValidated[ExactIndexEntry](Wire.write(entry)), Right(entry))
  }

  test("invalid UTF-8 escapes in an ORCID resolver DOI cannot borrow a valid identifier") {
    for escape <- Vector("%ED%A0%80", "%F0%9F%98", "%FF", "%zz") do
      val entry = orcidDoi(
        "evidence:b1e8bb8c4579ed2d963b092d367b1298",
        "10.1234/?",
        s"https://doi.org/10.1234/$escape"
      )
      assertInvalid(entry, "orcidAssertion.identifiers")
  }

  test("ORCID resolver DOI escapes cannot use non-ASCII hex digits") {
    val id = "evidence:b1e8bb8c4579ed2d963b092d367b1298"
    for suffix <- Vector("?", "%3F", "%3f") do
      val entry = orcidDoi(id, "10.1234/?", s"https://doi.org/10.1234/$suffix")
      assertEquals(Wire.readValidated[ExactIndexEntry](Wire.write(entry)), Right(entry))
    val invalid = orcidDoi(id, "10.1234/?", "https://doi.org/10.1234/%３Ｆ")
    assertInvalid(invalid, "orcidAssertion.identifiers")
  }

  test("ORCID DOI kinds accept ASCII case variants and reject dotless i") {
    val entry = orcidDoi("evidence:b1e8bb8c4579ed2d963b092d367b1298", "10.1234/?", "10.1234/?")
    val assertion = entry.orcidAssertion.get
    def withKind(kind: String): ExactIndexEntry =
      val identifier = assertion.identifiers.head.copy(kind = kind)
      entry.copy(orcidAssertion = Some(assertion.copy(identifiers = Vector(identifier))))
    val uppercase = withKind("DOI")
    assertEquals(Wire.readValidated[ExactIndexEntry](Wire.write(uppercase)), Right(uppercase))
    assertInvalid(withKind("doı"), "orcidAssertion.identifiers")
  }

  test("normalized ORCID identifiers give producers canonical work IDs") {
    import OrcidWorkIdentifiers.Normalized
    val supplementary = new String(Character.toChars(0x1f600))
    val doi =
      Normalized(ExactIdType.Doi, s"10.1234/$supplementary", s"work:doi:10.1234/$supplementary")
    val literalEscape = Normalized(ExactIdType.Doi, "10.1234/%3f", "work:doi:10.1234/%3f")
    val arxiv = Normalized(ExactIdType.Arxiv, "math.GT/0309136", "work:arxiv:math.GT/0309136")
    val cases = Vector(
      ("dOi", s"https://doi.org/10.1234/$supplementary", doi),
      ("DOI", "https://doi.org/10.1234/%F0%9F%98%80", doi),
      ("doi", "doi:10.1234/%3F", literalEscape),
      ("doi", "https://doi.org/10.1234/%253F", literalEscape),
      ("arXiv", "arXiv:math.GT/0309136v2", arxiv)
    )
    for (kind, raw, expected) <- cases do
      val identifier = OrcidWorkIdentifier(kind, raw, Some("self"))
      assertEquals(OrcidWorkIdentifiers.normalize(identifier), Right(expected))
  }

  test("derived provenance cannot take the place of a source work") {
    val base = workLink.right
    val derived = base.copy(provenance =
      base.provenance.copy(
        sourceType = SourceType.ScholarChain,
        sourceRecordIds = Vector(base.subjectId),
        snapshotId = None
      )
    )
    assertInvalid(derived, "provenance.sourceRecordIds")
  }

  test("a mention entry must prove its native publication and author position") {
    val mention = mentionEntry
    assertEquals(Wire.toJson(mention), ujson.read(fixture("ExactIndexEntryMention", 4)))
    val key =
      ExactIdentifierKey(mention.idType, mention.idValue, mention.subjectId, mention.provenance)
    assertEquals(ExactIndexEntry.fromV1(key, Some(0)), mention)
    assertInvalid(
      mention.copy(provenance = mention.provenance.copy(sourceRecordIds = Vector("W2"))),
      "subjectId"
    )
    assertInvalid(mention.copy(authorPosition = Some(1)), "subjectId")
    assertInvalid(mention.copy(authorPosition = None), "authorPosition")
    assertInvalid(mention.copy(authorPosition = Some(-1)), "authorPosition")
    val json = Wire.toJson(mention)
    json("authorPosition") = "0"
    assert(Wire.fromJson[ExactIndexEntry](json).isLeft)
    json.obj.remove("authorPosition")
    assert(Wire.fromJson[ExactIndexEntry](json).isLeft)
  }

  test("join evidence preserves sources and rejects noncanonical or unbound endpoints") {
    val link = workLink
    assertEquals(Wire.toJson(link), ujson.read(fixture("ExactLinkEvidence", 5)))
    assert(
      Validation
        .errors(link.copy(left = link.right, right = link.left))
        .exists(_.rule == Rule.PairOrder)
    )
    assert(
      Validation
        .errors(link.copy(outcome = ExactLinkOutcome.Conflict))
        .exists(_.rule == Rule.Consistency)
    )
    val source = link.provenance
    assert(
      Validation
        .errors(
          link.copy(provenance = source.copy(sourceRecordIds = source.sourceRecordIds.reverse))
        )
        .nonEmpty
    )
    val wrongWork =
      link.right.copy(provenance = link.right.provenance.copy(sourceRecordIds = Vector("W2")))
    val errors = Validation.errors(link.copy(right = wrongWork))
    assert(errors.exists(_.path == "right.subjectId"))
  }

  test("same-subject differing identifiers are conflict evidence") {
    val e = workLink
    val original = e.left
    val otherValue = "10.1234/other"
    val other = original.copy(
      idValue = otherValue,
      entryId = ExactIndexEntry.id(original.idType, otherValue, original.subjectId)
    )
    val Vector(left, right) = Vector(original, other).sortBy(_.entryId): @unchecked
    val p = e.provenance.copy(sourceRecordIds = Vector(left.entryId, right.entryId))
    val conflict = ExactLinkEvidence(
      ExactLinkEvidence
        .id(left.entryId, right.entryId, ExactLinkOutcome.Conflict, p.policyVersion.get),
      left,
      right,
      ExactLinkOutcome.Conflict,
      p
    )
    assertEquals(Wire.readValidated[ExactLinkEvidence](Wire.write(conflict)), Right(conflict))
    assert(
      Validation.errors(conflict.copy(left = right, right = left)).exists(_.rule == Rule.PairOrder)
    )
    assert(Validation.errors(conflict.copy(outcome = ExactLinkOutcome.Match)).nonEmpty)
    assert(
      Validation.errors(conflict.copy(right = left, outcome = ExactLinkOutcome.Match)).nonEmpty
    )
  }

  test("source profile and assertion endpoints round trip in MatchDecision") {
    val original = read[MatchDecision]("MatchDecision")
    val link = workLink
    val mention = mentionEntry
    val source = author
    val profile =
      profileEntry(mention.idType, mention.idValue, source.observationId, source.provenance)
    val orcid = orcidEntry
    val work = link.left.copy(
      idValue = orcid.idValue,
      entryId = ExactIndexEntry.id(orcid.idType, orcid.idValue, link.left.subjectId)
    )
    for (entry, target) <- Vector(profile -> mention, orcid -> work) do
      val Vector(left, right) = Vector(entry, target).sortBy(_.subjectId): @unchecked
      val p = link.provenance.copy(sourceRecordIds = Vector(left.entryId, right.entryId))
      val joined = ExactLinkEvidence(
        ExactLinkEvidence
          .id(left.entryId, right.entryId, ExactLinkOutcome.Match, p.policyVersion.get),
        left,
        right,
        ExactLinkOutcome.Match,
        p
      )
      assertEquals(Wire.readValidated[ExactLinkEvidence](Wire.write(joined)), Right(joined))
      if entry == orcid then
        val json = Wire.toJson(joined)
        val side = if left == orcid then "left" else "right"
        json(side)("orcidAssertion")("workIds") = ujson.Arr("work:doi:10.1234/unrelated")
        Wire.readValidated[ExactLinkEvidence](ujson.write(json)) match
          case Left(WireError.InvalidRecord("ExactLinkEvidence", errors)) =>
            assert(errors.exists(_.path == s"$side.orcidAssertion.workIds"))
          case other => fail(s"expected the substituted ORCID work ID to be rejected, got $other")
      val endpoint = ExactIndexEntry.decisionEndpoint(entry.subjectId).get
      assert(endpoint.startsWith("evidence:"))
      val decision = original.copy(
        sourceId = endpoint,
        targetId = target.subjectId,
        provenance = original.provenance.copy(sourceRecordIds = Vector(joined.evidenceId))
      )
      assertEquals(Wire.readValidated[MatchDecision](Wire.write(decision)), Right(decision))
    assertEquals(ExactIndexEntry.decisionEndpoint(link.left.subjectId), Some(link.left.subjectId))
    assertEquals(ExactIndexEntry.decisionEndpoint("source-author:bad"), None)
  }
