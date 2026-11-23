package scholarchain.contracts

import scholarchain.contracts.ContractSupport.*
import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.core.validation.{Rule, Validation}
import scholarchain.core.wire.{Wire, WireError}

/** The rejections the phase 3 gate names (spec "Phase 3", domain-engineer work, last bullet) and
  * adversarial wire input, against the documented public API only.
  */
class RejectionContractSuite extends munit.FunSuite {

  private def mutated(name: String)(f: ujson.Obj => Unit): ujson.Value = {
    val json = fresh(name)
    f(json.asInstanceOf[ujson.Obj])
    json
  }

  private def assertRule(result: Either[WireError, ?], rule: Rule)(using munit.Location): Unit =
    assert(rulesOf(result).contains(rule), s"expected $rule, got ${describe(result)}")

  private def assertAnyRule(result: Either[WireError, ?], rules: Rule*)(using
      munit.Location
  ): Unit =
    assert(
      rulesOf(result).exists(rules.contains),
      s"expected one of $rules, got ${describe(result)}"
    )

  private def assertRejected(result: Either[WireError, ?])(using munit.Location): Unit =
    assert(result.isLeft, s"expected a rejection, got ${describe(result)}")

  private def assertDecodeError(result: Either[WireError, ?])(using munit.Location): Unit =
    result match {
      case Left(WireError.InvalidRecord(_, _)) | Right(_) =>
        fail(s"expected a decode error, got ${describe(result)}")
      case Left(_) => ()
    }

  private val work = Family[WorkRecord]("WorkRecord")
  private val authorship = Family[AuthorshipRecord]("AuthorshipRecord")
  private val matchDecision = Family[MatchDecision]("MatchDecision")
  private val pair = Family[CoauthorPairCandidate]("CoauthorPairCandidate")
  private val team = Family[PublicationTeam]("PublicationTeam")
  private val edge = Family[CoauthorEdge]("CoauthorEdge")
  private val graphEdge = Family[GraphEdge]("GraphEdge")
  private val metrics = Family[ResearcherMetrics]("ResearcherMetrics")
  private val plan = Family[QueryPlan]("QueryPlan")
  private val researcher = Family[CanonicalResearcher]("CanonicalResearcher")
  private val run = Family[RunManifest]("RunManifest")
  private val bundle = Family[EvidenceBundle]("EvidenceBundle")
  private val node = Family[GraphNode]("GraphNode")

  private val resA = "researcher:orcid:0000-0002-1825-0097"
  private val resB = expectedId("researcherB")

  // Missing provenance ----------------------------------------------------------------

  families.filterNot(f => f.name == "RunManifest" || f.name == "Provenance").foreach { fam =>
    test(s"${fam.name}: a document without its provenance key is rejected") {
      assertDecodeError(fam.fromJsonValidated(mutated(fam.name)(_.value.remove("provenance"))))
    }
    test(s"${fam.name}: a null provenance is rejected, naming the path") {
      val r = fam.fromJsonValidated(mutated(fam.name)(_("provenance") = ujson.Null))
      assertRejected(r)
      assert(r.left.toOption.get.message.contains("provenance"), describe(r))
    }
    test(s"${fam.name}: provenance with no source record is MissingProvenance") {
      val r =
        fam.fromJsonValidated(mutated(fam.name)(_("provenance")("sourceRecordIds") = ujson.Arr()))
      assertRule(r, Rule.MissingProvenance)
    }
    test(s"${fam.name}: provenance with a blank run ID is rejected") {
      val r = fam.fromJsonValidated(mutated(fam.name)(_("provenance")("runId") = ""))
      assertRejected(r)
      assert(pathsOf(r).exists(_.startsWith("provenance")), describe(r))
    }
    test(s"${fam.name}: provenance with neither policy nor prompt version is MissingProvenance") {
      val r = fam.fromJsonValidated(mutated(fam.name) { o =>
        o("provenance")("policyVersion") = ujson.Null
        o("provenance")("promptVersion") = ujson.Null
      })
      assertRule(r, Rule.MissingProvenance)
    }
  }

  test("nested provenance: an AuthorMention without source records is rejected by its path") {
    val r = work.fromJsonValidated(
      mutated("WorkRecord")(
        _("authors")(1)("provenance")("sourceRecordIds") = ujson.Arr()
      )
    )
    assertRule(r, Rule.MissingProvenance)
    assert(pathsOf(r).exists(_.startsWith("authors[1].provenance")), describe(r))
  }

  test("provenance runId that is not a run ID is rejected") {
    val r = work.fromJsonValidated(mutated("WorkRecord")(_("provenance")("runId") = "run:42"))
    assertRule(r, Rule.MalformedId)
  }

  // Confidence ranges -------------------------------------------------------------

  Seq(1.5, -0.01, 1.0000001, 42.0).foreach { c =>
    test(s"AuthorshipRecord matchConfidence $c is ConfidenceOutOfRange") {
      assertRule(
        authorship.fromJsonValidated(mutated("AuthorshipRecord")(_("matchConfidence") = c)),
        Rule.ConfidenceOutOfRange
      )
    }
    test(s"MatchDecision confidence $c is ConfidenceOutOfRange") {
      assertRule(
        matchDecision.fromJsonValidated(mutated("MatchDecision")(_("confidence") = c)),
        Rule.ConfidenceOutOfRange
      )
    }
  }

  test("confidence 0 and 1 are inside the range") {
    Seq(0.0, 1.0).foreach { c =>
      val r = authorship.fromJsonValidated(mutated("AuthorshipRecord")(_("matchConfidence") = c))
      assert(r.isRight, s"$c: ${describe(r)}")
    }
  }

  test("NaN and infinite confidences are ConfidenceOutOfRange") {
    val a = decoded[AuthorshipRecord]("AuthorshipRecord")
    val m = decoded[MatchDecision]("MatchDecision")
    Seq(Double.NaN, Double.PositiveInfinity, Double.NegativeInfinity).foreach { c =>
      assert(
        Validation.errors(a.copy(matchConfidence = c)).exists(_.rule == Rule.ConfidenceOutOfRange),
        s"AuthorshipRecord $c"
      )
      assert(
        Validation.errors(m.copy(confidence = c)).exists(_.rule == Rule.ConfidenceOutOfRange),
        s"MatchDecision $c"
      )
    }
  }

  // Schema versions and the envelope -------------------------------------------

  Seq(0, 2, -1, 99).foreach { v =>
    test(s"schemaVersion $v is UnsupportedSchemaVersion") {
      work.fromJson(mutated("WorkRecord")(_("schemaVersion") = v)) match {
        case Left(WireError.UnsupportedSchemaVersion("WorkRecord", `v`, supported)) =>
          assertEquals(supported, Set(1))
        case other => fail(describe(other))
      }
    }
  }

  // Schema v2 records (P04-T6a): readers accept only v2 ------------------------------

  historyFixtures.foreach { (name, v) =>
    test(s"$name: the frozen v$v history document is UnsupportedSchemaVersion") {
      val fam = families.find(_.name == name).get
      val text = wireTextAt(name, v)
      Seq(fam.fromJson(ujson.read(text)), fam.read(text), fam.readValidated(text)).foreach {
        case Left(WireError.UnsupportedSchemaVersion(`name`, `v`, supported)) =>
          assertEquals(supported, Set(schemaVersionOf(name)))
        case other => fail(describe(other))
      }
    }

    test(s"$name: a v$v body relabelled as v${schemaVersionOf(name)} is a decode error") {
      val fam = families.find(_.name == name).get
      val json = ujson.read(wireTextAt(name, v))
      json(Wire.SchemaVersionField) = schemaVersionOf(name)
      assertDecodeError(fam.fromJsonValidated(json))
    }
  }

  for {
    name <- Seq("PublicationTeam", "CoauthorPairCandidate")
    v <- Seq(0, 1, 3, -2, 99)
  } test(s"$name: schemaVersion $v on a v2 document is UnsupportedSchemaVersion") {
    val fam = families.find(_.name == name).get
    fam.fromJson(mutated(name)(_(Wire.SchemaVersionField) = v)) match {
      case Left(WireError.UnsupportedSchemaVersion(`name`, `v`, supported)) =>
        assertEquals(supported, Set(2))
      case other => fail(describe(other))
    }
  }

  test("a non-integer or string schemaVersion is rejected") {
    Seq[ujson.Value](ujson.Str("1"), ujson.Num(1.5), ujson.Null, ujson.True, ujson.Arr(1)).foreach {
      v =>
        val r = work.fromJson(mutated("WorkRecord")(_("schemaVersion") = v))
        assertRejected(r)
    }
  }

  test("a missing envelope field is MissingEnvelopeField") {
    Seq("recordType", "schemaVersion").foreach { f =>
      work.fromJson(mutated("WorkRecord")(_.value.remove(f))) match {
        case Left(WireError.MissingEnvelopeField(`f`)) => ()
        case other                                     => fail(s"$f: ${describe(other)}")
      }
    }
  }

  test("a wrong recordType is WrongRecordType, also when it differs only in case") {
    work.fromJson(fresh("Venue")) match {
      case Left(WireError.WrongRecordType("WorkRecord", "Venue")) => ()
      case other                                                  => fail(describe(other))
    }
    work.fromJson(mutated("WorkRecord")(_("recordType") = "workrecord")) match {
      case Left(WireError.WrongRecordType("WorkRecord", "workrecord")) => ()
      case other                                                       => fail(describe(other))
    }
  }

  test("a non-string recordType is rejected") {
    Seq[ujson.Value](ujson.Num(1), ujson.Null, ujson.Arr("WorkRecord")).foreach { v =>
      assertRejected(work.fromJson(mutated("WorkRecord")(_("recordType") = v)))
    }
  }

  test("a JSON value that is not an object is NotAnObject") {
    Seq[ujson.Value](ujson.Arr(), ujson.Str("WorkRecord"), ujson.Num(1), ujson.Null).foreach { v =>
      work.fromJson(v) match {
        case Left(WireError.NotAnObject) => ()
        case other                       => fail(s"$v: ${describe(other)}")
      }
    }
  }

  test("truncated and malformed JSON text is MalformedJson") {
    val text = wireText("WorkRecord")
    Seq(text.take(text.length / 2), text.dropRight(2), "{", "{\"recordType\":}", "nul").foreach {
      t =>
        work.read(t) match {
          case Left(WireError.MalformedJson(_)) => ()
          case other                            => fail(s"${t.take(40)}: ${describe(other)}")
        }
    }
  }

  // Malformed stable IDs ------------------------------------------------------------

  test("a workId that does not match its source record is IdMismatch") {
    val r =
      work.fromJsonValidated(mutated("WorkRecord")(_("workId") = "work:dblp:conf/kdd/SmithJ18"))
    assertRule(r, Rule.IdMismatch)
  }

  test("a malformed workId is rejected") {
    Seq("WORK:dblp:conf/kdd/SmithJ19", "work:dblp:", "work:dblp:conf/kdd/SmithJ19 ", "").foreach {
      id =>
        val r = work.fromJsonValidated(mutated("WorkRecord")(_("workId") = id))
        assertAnyRule(r, Rule.MalformedId, Rule.IdMismatch)
    }
  }

  test("a coauthor edge ID that is not 32 lowercase hex is rejected") {
    val good = expectedId("coauthorEdge")
    Seq(
      good.toUpperCase,
      good.dropRight(1),
      good + "0",
      "coauthor:" + "g" * 32,
      "edge:" + good.drop(9)
    )
      .foreach { id =>
        val r = edge.fromJsonValidated(mutated("CoauthorEdge")(_("edgeId") = id))
        assertAnyRule(r, Rule.MalformedId, Rule.IdMismatch)
      }
  }

  test("a coauthor edge ID computed for another window or policy is IdMismatch") {
    val other = StableIds.coauthorEdgeId(resA, resB, 2010, 2023, "graph-v1")
    val r = edge.fromJsonValidated(mutated("CoauthorEdge")(_("edgeId") = other))
    assertRule(r, Rule.IdMismatch)
    val r2 =
      edge.fromJsonValidated(mutated("CoauthorEdge")(_("provenance")("policyVersion") = "graph-v2"))
    assertRule(r2, Rule.IdMismatch)
  }

  test("a researcher ID with a bad ORCID check digit is MalformedId") {
    val r = researcher.fromJsonValidated(mutated("CanonicalResearcher") { o =>
      o("researcherId") = "researcher:orcid:0000-0002-1825-0098"
      o("orcid") = "0000-0002-1825-0098"
    })
    assertRule(r, Rule.MalformedId)
  }

  test("a malformed mention ID in an AuthorshipRecord is MalformedId") {
    Seq("mention:xyz", "mention:" + "A" * 32, "mention", expectedId("mention0") + "\n").foreach {
      id =>
        assertRule(
          authorship.fromJsonValidated(mutated("AuthorshipRecord")(_("mentionId") = id)),
          Rule.MalformedId
        )
    }
  }

  test("a malformed snapshot ID in provenance is rejected") {
    Seq("snapshot:DBLP:2024-06-01", "snapshot:dblp:", "snapshot:dblp:-x", "snapshot:dblp_x:1")
      .foreach { id =>
        val r = work.fromJsonValidated(mutated("WorkRecord")(_("provenance")("snapshotId") = id))
        assertRule(r, Rule.MalformedId)
      }
  }

  test("a RunManifest whose fields no longer hash to its runId is IdMismatch") {
    assertRule(run.fromJsonValidated(mutated("RunManifest")(_("attempt") = 2)), Rule.IdMismatch)
    assertRule(
      run.fromJsonValidated(mutated("RunManifest")(_("parameters")("subset") = "icml")),
      Rule.IdMismatch
    )
  }

  test("an EvidenceBundle whose items changed is IdMismatch on bundleId") {
    val r = bundle.fromJsonValidated(
      mutated("EvidenceBundle")(_("queryId") = StableIds.queryId("another-request"))
    )
    assertRule(r, Rule.IdMismatch)
  }

  test("a GraphNode whose ID does not belong to its node class is rejected") {
    val r = node.fromJsonValidated(mutated("GraphNode")(_("nodeClass") = "Work"))
    assertAnyRule(r, Rule.MalformedId, Rule.IdMismatch, Rule.Consistency)
  }

  // Undirected pair ordering ---------------------------------------------------------

  test("a reversed CoauthorPairCandidate is PairOrder") {
    val r = pair.fromJsonValidated(mutated("CoauthorPairCandidate") { o =>
      o("researcherA") = resB; o("researcherB") = resA
    })
    assertRule(r, Rule.PairOrder)
  }

  test("a self CoauthorPairCandidate is PairOrder") {
    val r = pair.fromJsonValidated(mutated("CoauthorPairCandidate")(_("researcherB") = resA))
    assertRule(r, Rule.PairOrder)
  }

  test("a reversed CoauthorEdge is PairOrder even with the order-independent edge ID") {
    val r = edge.fromJsonValidated(mutated("CoauthorEdge") { o =>
      o("researcherA") = resB; o("researcherB") = resA
    })
    assertRule(r, Rule.PairOrder)
  }

  test("a self CoauthorEdge is PairOrder") {
    val r = edge.fromJsonValidated(mutated("CoauthorEdge")(_("researcherB") = resA))
    assertRule(r, Rule.PairOrder)
  }

  private def coauthoredWith(from: String, to: String): GraphEdge = {
    val g = decoded[GraphEdge]("GraphEdge")
    val ev = g.provenance.sourceRecordIds
    g.copy(
      edgeType = edgeClass("COAUTHORED_WITH"),
      fromId = from,
      toId = to,
      edgeId = StableIds.graphEdgeId(edgeClass("COAUTHORED_WITH"), from, to, "graph-v1", ev)
    )
  }

  test("a reversed COAUTHORED_WITH GraphEdge is PairOrder; the canonical one is not") {
    assert(!Validation.errors(coauthoredWith(resA, resB)).exists(_.rule == Rule.PairOrder))
    val errs = Validation.errors(coauthoredWith(resB, resA))
    assert(errs.exists(_.rule == Rule.PairOrder), errs.map(_.render).mkString("; "))
  }

  test("a directed edge keeps its direction: descending endpoints are no PairOrder error") {
    val g = decoded[GraphEdge]("GraphEdge")
    val inst = expectedId("institution")
    assert(resA > inst)
    val affiliated = g.copy(
      edgeType = edgeClass("AFFILIATED_WITH"),
      fromId = resA,
      toId = inst,
      edgeId = StableIds.graphEdgeId(
        edgeClass("AFFILIATED_WITH"),
        resA,
        inst,
        "graph-v1",
        g.provenance.sourceRecordIds
      )
    )
    val errs = Validation.errors(affiliated)
    assert(!errs.exists(_.rule == Rule.PairOrder), errs.map(_.render).mkString("; "))
  }

  // CoauthorPairCandidate v2: typed mention and position per endpoint -----------------

  private val m0 = expectedId("mention0")
  private val m1 = expectedId("mention1")

  private val badMentionIds =
    Seq("mention:xyz", "mention:" + "A" * 32, "mention", "", m0 + " ", resA, "work:" + m0.drop(8))

  Seq("mentionIdA", "mentionIdB").foreach { field =>
    test(s"a malformed CoauthorPairCandidate $field is MalformedId") {
      badMentionIds.foreach { id =>
        val r = pair.fromJsonValidated(mutated("CoauthorPairCandidate")(_(field) = id))
        assert(rulesOf(r).contains(Rule.MalformedId), s"'$id': ${describe(r)}")
      }
    }
  }

  Seq("positionA", "positionB").foreach { field =>
    test(s"a negative CoauthorPairCandidate $field is Range") {
      Seq(-1, Int.MinValue).foreach { p =>
        val r = pair.fromJsonValidated(mutated("CoauthorPairCandidate")(_(field) = p))
        assert(rulesOf(r).contains(Rule.Range), s"$p: ${describe(r)}")
      }
    }
    test(s"a null, fractional or string CoauthorPairCandidate $field is rejected") {
      Seq[ujson.Value](ujson.Null, ujson.Num(0.5), ujson.Str("0")).foreach { p =>
        assertRejected(pair.fromJsonValidated(mutated("CoauthorPairCandidate")(_(field) = p)))
      }
    }
  }

  Seq("mentionIdA", "positionA", "mentionIdB", "positionB").foreach { field =>
    test(s"a CoauthorPairCandidate without its $field key is a decode error") {
      assertDecodeError(
        pair.fromJsonValidated(mutated("CoauthorPairCandidate")(_.value.remove(field)))
      )
    }
  }

  test("a CoauthorPairCandidate whose two mention IDs are equal is Consistency") {
    Seq(m0, m1).foreach { m =>
      val r = pair.fromJsonValidated(mutated("CoauthorPairCandidate") { o =>
        o("mentionIdA") = m; o("mentionIdB") = m
      })
      assertRule(r, Rule.Consistency)
    }
  }

  test("a CoauthorPairCandidate whose two positions are equal is Consistency") {
    Seq(0, 1, 7).foreach { p =>
      val r = pair.fromJsonValidated(mutated("CoauthorPairCandidate") { o =>
        o("positionA") = p; o("positionB") = p
      })
      assertRule(r, Rule.Consistency)
    }
  }

  // Mention and position follow their researcher after canonical ordering. Author order
  // here is (resB at 0, resA at 1), the reverse of the canonical order (resA < resB).
  private def swappedTeam: PublicationTeam =
    decoded[PublicationTeam]("PublicationTeam").copy(
      researcherIds = Vector(resB, resA),
      mentionIds = Vector(m0, m1),
      positions = Vector(0, 1)
    )

  test("a team whose author order is not the canonical researcher order is valid") {
    assert(resA < resB)
    assertEquals(Validation.errors(swappedTeam), Vector.empty)
  }

  test("a pair whose mention and position swapped with its researchers is valid") {
    // The canonical pair of swappedTeam: resA keeps its own mention m1 at position 1.
    val p = decoded[CoauthorPairCandidate]("CoauthorPairCandidate").copy(
      researcherA = resA,
      mentionIdA = m1,
      positionA = 1,
      researcherB = resB,
      mentionIdB = m0,
      positionB = 0
    )
    assertEquals(Validation.errors(p), Vector.empty)
    assert(p.positionA > p.positionB)
    assertEquals(pair.read(pair.write(p)), Right(p))
  }

  test("a pair left in author order (endpoints not canonicalized) is PairOrder") {
    // An expander that forgot canonicalPair: researcherA is the first author, resB.
    val r = pair.fromJsonValidated(mutated("CoauthorPairCandidate") { o =>
      o("researcherA") = resB; o("mentionIdA") = m0; o("positionA") = 0
      o("researcherB") = resA; o("mentionIdB") = m1; o("positionB") = 1
    })
    assertRule(r, Rule.PairOrder)
  }

  test("a pair whose endpoints were swapped together with their mentions is PairOrder") {
    val r = pair.fromJsonValidated(mutated("CoauthorPairCandidate") { o =>
      o("researcherA") = resB; o("mentionIdA") = m1; o("positionA") = 1
      o("researcherB") = resA; o("mentionIdB") = m0; o("positionB") = 0
    })
    assertRule(r, Rule.PairOrder)
  }

  // PublicationTeam v2: parallel mentionIds and positions, strictly ascending positions

  private val resC = "researcher:sc1:" + h(
    "scholarchain/researcher/v1",
    Seq("dblp-person:homepages/t/ThirdAuthor")
  )
  private def mentionAt(p: Int): String =
    "mention:" + h("scholarchain/mention/v1", Seq("DBLP", "conf/kdd/SmithJ19", p.toString))

  test("a team with gaps in its ascending positions (collapsed repeated author) is valid") {
    val t = decoded[PublicationTeam]("PublicationTeam").copy(
      researcherIds = Vector(resB, resC, resA),
      mentionIds = Vector(mentionAt(0), mentionAt(2), mentionAt(5)),
      positions = Vector(0, 2, 5),
      teamSize = 3
    )
    assertEquals(Validation.errors(t), Vector.empty)
  }

  private val misaligned: Seq[(String, ujson.Obj => Unit)] = Seq(
    ("one mention ID too few", _("mentionIds") = ujson.Arr(m0)),
    ("one mention ID too many", _("mentionIds") = ujson.Arr(m0, m1, mentionAt(2))),
    ("no mention IDs", _("mentionIds") = ujson.Arr()),
    ("one position too few", _("positions") = ujson.Arr(0)),
    ("one position too many", _("positions") = ujson.Arr(0, 1, 2)),
    ("no positions", _("positions") = ujson.Arr()),
    (
      "both vectors one short",
      o => { o("mentionIds") = ujson.Arr(m0); o("positions") = ujson.Arr(0) }
    )
  )

  misaligned.foreach { (label, f) =>
    test(s"a PublicationTeam with $label (misaligned vectors) is Consistency") {
      assertRule(team.fromJsonValidated(mutated("PublicationTeam")(f)), Rule.Consistency)
    }
  }

  test("a PublicationTeam with a malformed mention ID is MalformedId") {
    badMentionIds.foreach { id =>
      val r = team.fromJsonValidated(mutated("PublicationTeam")(_("mentionIds")(1) = id))
      assert(rulesOf(r).contains(Rule.MalformedId), s"'$id': ${describe(r)}")
    }
  }

  test("a PublicationTeam with a duplicate mention ID is Consistency") {
    Seq(ujson.Arr(m0, m0), ujson.Arr(m1, m1)).foreach { ids =>
      val r = team.fromJsonValidated(mutated("PublicationTeam")(_("mentionIds") = ids))
      assertRule(r, Rule.Consistency)
    }
  }

  test("a PublicationTeam with a negative position is Range") {
    val r = team.fromJsonValidated(mutated("PublicationTeam")(_("positions") = ujson.Arr(-1, 1)))
    assertRule(r, Rule.Range)
  }

  Seq(
    ("equal", ujson.Arr(0, 0)),
    ("equal and not first", ujson.Arr(1, 1)),
    ("descending", ujson.Arr(1, 0)),
    ("far descending", ujson.Arr(9, 2))
  ).foreach { (label, ps) =>
    test(s"a PublicationTeam with $label positions $ps is rejected as not strictly ascending") {
      val r = team.fromJsonValidated(mutated("PublicationTeam")(_("positions") = ps))
      assertAnyRule(r, Rule.Consistency, Rule.Range)
    }
  }

  test("a three-member team with one out-of-order position is rejected") {
    val t = decoded[PublicationTeam]("PublicationTeam").copy(
      researcherIds = Vector(resA, resB, resC),
      mentionIds = Vector(mentionAt(0), mentionAt(3), mentionAt(2)),
      positions = Vector(0, 3, 2),
      teamSize = 3
    )
    val errs = Validation.errors(t)
    assert(
      errs.exists(e => e.rule == Rule.Consistency || e.rule == Rule.Range),
      errs.map(_.render).mkString("; ")
    )
  }

  test("a team re-sorted by researcher ID, positions carried along, is rejected") {
    // swappedTeam re-sorted so resA comes first: its positions become (1, 0).
    val resorted = swappedTeam.copy(
      researcherIds = Vector(resA, resB),
      mentionIds = Vector(m1, m0),
      positions = Vector(1, 0)
    )
    val errs = Validation.errors(resorted)
    assert(
      errs.exists(e => e.rule == Rule.Consistency || e.rule == Rule.Range),
      errs.map(_.render).mkString("; ")
    )
  }

  private val teamWireCases: Seq[(String, ujson.Obj => Unit)] = Seq(
    ("without its mentionIds key", _.value.remove("mentionIds")),
    ("without its positions key", _.value.remove("positions")),
    ("with a null mentionIds", _("mentionIds") = ujson.Null),
    ("with a null position element", _("positions") = ujson.Arr(0, ujson.Null)),
    ("with a fractional position", _("positions") = ujson.Arr(0, 0.5)),
    ("with a string position", _("positions") = ujson.Arr("0", "1")),
    ("with a string for mentionIds", _("mentionIds") = m0)
  )

  teamWireCases.foreach { (label, f) =>
    test(s"a PublicationTeam $label is rejected") {
      assertRejected(team.fromJsonValidated(mutated("PublicationTeam")(f)))
    }
  }

  // Time windows ---------------------------------------------------------------------

  test("a CoauthorEdge window that starts after it ends is TimeWindow, not an exception") {
    // The ID builder refuses a reversed window (a documented precondition), so the record
    // keeps its old edge ID; the validator must still report TimeWindow rather than throw.
    intercept[IllegalArgumentException](
      StableIds.coauthorEdgeId(resA, resB, 2025, 2024, "graph-v1")
    )
    val r =
      scala.util.Try(edge.fromJsonValidated(mutated("CoauthorEdge")(_("windowStartYear") = 2025)))
    assert(r.isSuccess, s"validation threw ${r.failed.map(_.toString).getOrElse("")}")
    assertRule(r.get, Rule.TimeWindow)
  }

  test("a one-year window is valid") {
    val e = decoded[CoauthorEdge]("CoauthorEdge")
    val one = e.copy(
      windowStartYear = 2019,
      windowEndYear = 2019,
      edgeId = StableIds.coauthorEdgeId(resA, resB, 2019, 2019, "graph-v1")
    )
    assertEquals(Validation.errors(one), Vector.empty)
  }

  test("a first collaboration year after the last is rejected") {
    val r = edge.fromJsonValidated(mutated("CoauthorEdge")(_("firstCollaborationYear") = 2020))
    assertAnyRule(r, Rule.TimeWindow, Rule.Consistency)
  }

  test("a ResearcherMetrics window that starts after it ends is TimeWindow") {
    val r = metrics.fromJsonValidated(mutated("ResearcherMetrics")(_("windowStartYear") = 2030))
    assertRule(r, Rule.TimeWindow)
  }

  test("a QueryPlan window that starts after it ends is TimeWindow") {
    val r = plan.fromJsonValidated(mutated("QueryPlan") { o =>
      o("windowStartYear") = 2024; o("windowEndYear") = 2010
    })
    assertRule(r, Rule.TimeWindow)
  }

  // Adversarial wire input ----------------------------------------------------------

  test("a null in a non-Option field is rejected, naming the field") {
    val r = work.fromJson(mutated("WorkRecord")(_("title") = ujson.Null))
    assertRejected(r)
    assert(r.left.toOption.get.message.contains("title"), describe(r))
  }

  test("a nested null is rejected with the documented path authors[1].provenance.runId") {
    val r =
      work.fromJson(mutated("WorkRecord")(_("authors")(1)("provenance")("runId") = ujson.Null))
    assertRejected(r)
    assert(r.left.toOption.get.message.contains("authors[1].provenance.runId"), describe(r))
  }

  // Each case is its own test so a failure names exactly one input. They use the full
  // validated read path, so a rejection by either the wire or the validator counts.
  private val nullCases: Seq[(String, String, ujson.Obj => Unit)] = Seq(
    ("a null Int (authors[0].position)", "WorkRecord", _("authors")(0)("position") = ujson.Null),
    (
      "a null Long (jointPublicationCount)",
      "CoauthorEdge",
      _("jointPublicationCount") = ujson.Null
    ),
    ("a null Int (teamSize)", "PublicationTeam", _("teamSize") = ujson.Null),
    ("a null Double (matchConfidence)", "AuthorshipRecord", _("matchConfidence") = ujson.Null),
    ("a null Boolean (abstained)", "AnswerResponse", _("abstained") = ujson.Null),
    (
      "a null list element",
      "WorkRecord",
      _("provenance")("sourceRecordIds") = ujson.Arr(ujson.Null)
    ),
    ("a null enum (source)", "WorkRecord", _("source") = ujson.Null),
    ("a null list (authors)", "WorkRecord", _("authors") = ujson.Null),
    ("a null map (features)", "MatchDecision", _("features") = ujson.Null)
  )

  nullCases.foreach { (label, name, f) =>
    test(s"$label is rejected, never read as a default value") {
      val fam = families.find(_.name == name).get
      assertRejected(fam.fromJsonValidated(mutated(name)(f)))
    }
  }

  test("a missing Option key is a decode error, top level and nested") {
    assertDecodeError(work.fromJson(mutated("WorkRecord")(_.value.remove("arxivId"))))
    assertDecodeError(work.fromJson(mutated("WorkRecord")(_("authors")(0).obj.remove("orcid"))))
    assertDecodeError(
      work.fromJson(mutated("WorkRecord")(_("provenance").obj.remove("snapshotId")))
    )
  }

  test("an unknown enum wire value is rejected, also a lowercase one") {
    assertRejected(work.fromJson(mutated("WorkRecord")(_("source") = "dblp")))
    assertRejected(work.fromJson(mutated("WorkRecord")(_("source") = "GOOGLE_SCHOLAR")))
    assertRejected(matchDecision.fromJson(mutated("MatchDecision")(_("decision") = "MAYBE")))
    assertRejected(graphEdge.fromJson(mutated("GraphEdge")(_("edgeType") = "authored")))
  }

  private val numberCases: Seq[(String, String, ujson.Obj => Unit)] = Seq(
    ("a fractional Int (year 2019.5)", "WorkRecord", _("year") = 2019.5),
    ("an overflowing Int (year 2^31)", "WorkRecord", _("year") = 2147483648.0),
    ("a fractional Int (authors[0].position 0.5)", "WorkRecord", _("authors")(0)("position") = 0.5),
    (
      "a fractional Long (jointPublicationCount 1.5)",
      "CoauthorEdge",
      _("jointPublicationCount") = 1.5
    )
  )

  numberCases.foreach { (label, name, f) =>
    test(s"$label is rejected, never truncated") {
      val fam = families.find(_.name == name).get
      assertRejected(fam.fromJsonValidated(mutated(name)(f)))
    }
  }

  test("a non-ISO or zone-less instant is rejected") {
    Seq("2024-06-02 10:15:30", "2024-06-02T10:15:30", "yesterday", "").foreach { t =>
      assertRejected(matchDecision.fromJson(mutated("MatchDecision")(_("decidedAt") = t)))
    }
  }

  private val typeCases: Seq[(String, String, ujson.Obj => Unit)] = Seq(
    ("an object for a list (authors)", "WorkRecord", _("authors") = ujson.Obj()),
    ("a string for an Int (year \"2019\")", "WorkRecord", _("year") = "2019"),
    (
      "a string for a Long (jointPublicationCount \"1\")",
      "CoauthorEdge",
      _("jointPublicationCount") = "1"
    ),
    ("a number for a String (title 42)", "WorkRecord", _("title") = 42),
    ("a string for a Boolean (abstained \"false\")", "AnswerResponse", _("abstained") = "false")
  )

  typeCases.foreach { (label, name, f) =>
    test(s"$label is rejected, never coerced") {
      val fam = families.find(_.name == name).get
      assertRejected(fam.fromJsonValidated(mutated(name)(f)))
    }
  }
}
