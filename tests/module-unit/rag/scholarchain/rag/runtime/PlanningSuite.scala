package scholarchain.rag.runtime

import scholarchain.core.ids.{Normalization, StableIds}
import scholarchain.core.model.*
import scholarchain.rag.semantic.YearWindow

class PlanningSuite extends munit.FunSuite:
  private val alice = "researcher:orcid:0000-0002-1825-0097"
  private val bob = "researcher:sc1:" + "b" * 32
  private val clara = "researcher:sc1:" + "c" * 32
  private val inst = "institution:sc1:" + "a" * 32
  private val queryId = StableIds.queryId("test-planner")
  private val provenance = Provenance(
    SourceType.ScholarChain,
    Vector(queryId),
    None,
    "run:" + "a" * 32,
    Some("metrics-v1"),
    None
  )
  private val planner = QueryPlanner(2026)
  private def plan(question: String): PlannedQuery =
    planner
      .plan(QueryRequest(queryId, question), provenance)
      .fold(issue => fail(issue.toString), result => result)

  private def identity(
      id: String,
      name: String,
      confidence: Double,
      aliases: Vector[String] = Vector.empty
  ): IdentityCandidate =
    IdentityCandidate(
      CanonicalResearcher(
        id,
        name,
        Normalization.name(name),
        Option.when(id == alice)("0000-0002-1825-0097"),
        Vector.empty,
        Vector.empty,
        Vector.empty,
        Vector(inst),
        provenance
      ),
      aliases,
      Vector(clara),
      Some(confidence)
    )

  private def resolver(rows: IdentityCandidate*): ResearcherResolver =
    ResearcherResolver(new IdentityReader:
      override def find(lookup: IdentityLookup, limit: Int): Either[QueryIssue, IdentityMatches] =
        Right(IdentityMatches(rows.toVector, complete = true)))

  test("independent rankings with institution and global scopes abstain in both orders") {
    val bridges = "Show the strongest bridges at EPFL"
    val coauthors = "Who has the most distinct coauthors"
    Vector(s"$bridges. $coauthors?", s"$coauthors? $bridges.").foreach { question =>
      assertEquals(
        planner.plan(QueryRequest(queryId, question), provenance),
        Left(QueryIssue.Unsupported("unsupported per-operation scope")),
        question
      )
    }
  }

  test("a natural bridge ranking cannot narrow a separate structured coauthor ranking") {
    val request = QueryRequest(
      queryId,
      "Show the strongest bridges at EPFL",
      analysis = QueryAnalysis(rankingMetric = Some(CollaborationMetric.DistinctCoauthorCount))
    )
    assertEquals(
      planner.plan(request, provenance),
      Left(QueryIssue.Unsupported("unsupported per-operation scope"))
    )
  }

  test("a shared typed filter lets natural and structured rankings coexist") {
    val request = QueryRequest(
      queryId,
      "Show the strongest bridges at EPFL",
      QueryConstraints(institutions = Vector("EPFL")),
      QueryAnalysis(rankingMetric = Some(CollaborationMetric.DistinctCoauthorCount))
    )
    val result =
      planner.plan(request, provenance).fold(issue => fail(issue.toString), value => value)
    assertEquals(result.constraints, request.constraints)
    assertEquals(result.plan.rankingMetric, request.analysis.rankingMetric)
    assert(result.plan.operations.contains(QueryOperation.BridgeRanking))
    assert(result.plan.operations.contains(QueryOperation.ResearcherRanking))
  }

  test("typed ranking controls can repeat naturally scoped operations") {
    val bridge = "Show the strongest bridges at EPFL"
    val cohort = "Rank researchers by distinct coauthors at EPFL, " +
      "and which of them are the strongest bridges?"
    Vector(bridge, cohort).foreach { question =>
      val request = QueryRequest(
        queryId,
        question,
        analysis = QueryAnalysis(includeBridgeMetrics = true)
      )
      val expected = plan(question)
      assertEquals(planner.plan(request, provenance), Right(expected), question)
      assertEquals(expected.constraints.institutions, Vector("EPFL"))
    }
  }

  test("a structured-only ranking uses the request-wide scope") {
    val request = QueryRequest(
      queryId,
      "Describe related work",
      QueryConstraints(institutions = Vector("EPFL")),
      QueryAnalysis(rankingMetric = Some(CollaborationMetric.DistinctCoauthorCount))
    )
    val result =
      planner.plan(request, provenance).fold(issue => fail(issue.toString), value => value)
    assertEquals(result.constraints, request.constraints)
    assertEquals(result.plan.rankingMetric, request.analysis.rankingMetric)
    assert(result.plan.operations.contains(QueryOperation.ResearcherRanking))
  }

  test("each independent ranking must share the effective scope") {
    val coauthors = "Rank researchers by most distinct coauthors at EPFL"
    val bridges = "Show the strongest bridges at EPFL"
    val teams = "Which researchers participated in the largest author teams at ETH Zurich"
    Vector(
      s"$bridges. Rank researchers by most distinct coauthors.",
      s"$bridges. $teams?",
      s"$teams? $bridges.",
      s"$coauthors. $bridges. $teams?",
      s"$teams? $coauthors. $bridges."
    ).foreach { question =>
      assertEquals(
        planner.plan(QueryRequest(queryId, question), provenance),
        Left(QueryIssue.Unsupported("unsupported per-operation scope")),
        question
      )
    }
  }

  test("a temporal ranking cannot silently inherit a separate bridge ranking's institution") {
    val bridges = "Show the strongest bridges at EPFL"
    val comparison = "Compare coauthorship breadth"
    val global = QueryConstraints(
      yearFrom = Some(2010),
      yearTo = Some(2014),
      comparisonWindow = Some(YearWindow(2015, 2020))
    )
    Vector(s"$bridges. $comparison.", s"$comparison. $bridges.").foreach { question =>
      assertEquals(
        planner.plan(QueryRequest(queryId, question, global), provenance),
        Left(QueryIssue.Unsupported("unsupported per-operation scope")),
        question
      )
    }
  }

  test("independent rankings accept equivalent labels and resolved years in either order") {
    val coauthors =
      "Rank researchers by most distinct coauthors at EPFL in systems topic databases since 2015"
    val bridges =
      "Show the strongest bridges at epfl topic databases in systems from 2015 to 2026"
    val global = QueryConstraints(
      topics = Vector("Databases", "Systems"),
      institutions = Vector("EPFL"),
      yearFrom = Some(2015),
      yearTo = Some(2026)
    )
    Vector(s"$bridges. $coauthors.", s"$coauthors. $bridges.").foreach { question =>
      val repeated = plan(question)
      assertEquals(repeated.constraints.yearFrom, global.yearFrom)
      assertEquals(repeated.constraints.yearTo, global.yearTo)
      assertEquals(repeated.constraints.topics.toSet, Set("systems", "databases"))
      val request = QueryRequest(queryId, question, global)
      val structured =
        planner.plan(request, provenance).fold(issue => fail(issue.toString), result => result)
      assertEquals(structured.constraints, global)
      assertEquals(structured.primaryCohortOperations, Set.empty[QueryOperation])
    }
  }

  test("explicit global filters can make an unqualified ranking share a scope") {
    val bridges = "Show the strongest bridges at EPFL"
    val coauthors = "Who has the most distinct coauthors"
    val global = QueryConstraints(institutions = Vector("EPFL"))
    Vector(s"$bridges. $coauthors?", s"$coauthors? $bridges.").foreach { question =>
      val request = QueryRequest(queryId, question, global)
      val result =
        planner.plan(request, provenance).fold(issue => fail(issue.toString), value => value)
      assertEquals(result.constraints, global)
      assertEquals(result.requestedRankCount, Some(1))
      assertEquals(result.primaryCohortOperations, Set.empty[QueryOperation])
    }
  }

  test("a direct-coauthors clause cannot restrict a global bridge ranking") {
    val question = "Show the strongest bridges, and show the direct coauthors of Alex Lee"
    assertEquals(
      planner.plan(QueryRequest(queryId, question), provenance),
      Left(QueryIssue.Unsupported("unsupported per-operation scope"))
    )
  }

  test("a sentence about related work preserves the distinct-coauthor ranking and typed years") {
    val request = QueryRequest(
      queryId,
      "Which researchers have the most distinct coauthors? Describe related work.",
      QueryConstraints(yearFrom = Some(2019), yearTo = Some(2021)),
      QueryAnalysis(rankingMetric = Some(CollaborationMetric.DistinctCoauthorCount))
    )
    val result =
      planner.plan(request, provenance).fold(issue => fail(issue.toString), value => value)
    assertEquals(
      result.plan.operations,
      Vector(QueryOperation.ResearcherRanking, QueryOperation.SemanticExplanation)
    )
    assertEquals(result.plan.rankingMetric, request.analysis.rankingMetric)
    assertEquals(result.constraints, request.constraints)
  }

  test("sentence boundaries preserve quoted labels and punctuated researcher names") {
    val ranking = plan(
      """Rank researchers by distinct coauthors topic "AI? Describe related work. At EPFL".""" +
        " Describe related work."
    )
    assertEquals(ranking.constraints.topics, Vector("AI? Describe related work. At EPFL"))
    assertEquals(ranking.constraints.institutions, Vector.empty[String])
    assert(ranking.plan.operations.contains(QueryOperation.SemanticExplanation))

    Vector("A. Lee", "A. Top").foreach { name =>
      val path = plan(s"Find the shortest path between $name and C. Ma. Describe related work.")
      assertEquals(path.researcherSeeds, Vector(name, "C. Ma"))
      assert(path.plan.operations.contains(QueryOperation.ShortestPath))
      assert(path.plan.operations.contains(QueryOperation.SemanticExplanation))
    }
  }

  test("a named path cannot restrict the largest-team ranking in either order") {
    val teams = "Which researchers participated in the largest author teams"
    val path = "find the shortest path between Alex Lee and Clara Ma"
    Vector(s"$teams, and $path", s"$path. $teams").foreach { question =>
      assertEquals(
        planner.plan(QueryRequest(queryId, question), provenance),
        Left(QueryIssue.Unsupported("unsupported per-operation scope")),
        question
      )
    }
  }

  test("structured ranking controls require a shared seed and filter for a named operation") {
    val request = QueryRequest(
      queryId,
      "Show the direct coauthors of Alex Lee at EPFL",
      analysis = QueryAnalysis(includeBridgeMetrics = true)
    )
    val seed = request.copy(researcherSeeds = Vector("Alex Lee"))
    val filter = request.copy(constraints = QueryConstraints(institutions = Vector("EPFL")))
    Vector(request, seed, filter).foreach { unshared =>
      assertEquals(
        planner.plan(unshared, provenance),
        Left(QueryIssue.Unsupported("unsupported per-operation scope"))
      )
    }
    val shared = filter.copy(researcherSeeds = seed.researcherSeeds)
    val result =
      planner.plan(shared, provenance).fold(issue => fail(issue.toString), value => value)
    assertEquals(result.researcherSeeds, shared.researcherSeeds)
    assertEquals(result.constraints, shared.constraints)
    assert(result.plan.operations.contains(QueryOperation.DirectCoauthors))
    assert(result.plan.operations.contains(QueryOperation.BridgeRanking))
  }

  test("a direct-coauthors clause cannot restrict a global researcher ranking") {
    val question = "Rank researchers by weighted degree, and show the direct coauthors of Alex Lee"
    assertEquals(
      planner.plan(QueryRequest(queryId, question), provenance),
      Left(QueryIssue.Unsupported("unsupported per-operation scope"))
    )
  }

  test("a shortest-path clause cannot supply seeds for a global researcher ranking") {
    val question = "Rank researchers by weighted degree, and find the shortest path " +
      "between Alex Lee and Clara Ma"
    val request = QueryRequest(queryId, question)
    assertEquals(
      planner.plan(request, provenance),
      Left(QueryIssue.Unsupported("unsupported per-operation scope"))
    )
    val shared = request.copy(researcherSeeds = Vector("Alex Lee", "Clara Ma"))
    val result =
      planner.plan(shared, provenance).fold(issue => fail(issue.toString), value => value)
    assertEquals(result.researcherSeeds, shared.researcherSeeds)
    assert(result.plan.operations.contains(QueryOperation.ShortestPath))
  }

  test("named operations can repeat a declared global seed but cannot narrow it") {
    val question = "Rank researchers by weighted degree, and show the direct coauthors " +
      "of Alex Lee, and which researchers are the strongest bridges?"
    val request = QueryRequest(queryId, question, researcherSeeds = Vector("alex lee"))
    val result =
      planner.plan(request, provenance).fold(issue => fail(issue.toString), value => value)
    assertEquals(result.researcherSeeds, request.researcherSeeds)
    assert(result.plan.operations.contains(QueryOperation.DirectCoauthors))
    assert(result.plan.operations.contains(QueryOperation.BridgeRanking))
    assertEquals(result.primaryCohortOperations, Set.empty[QueryOperation])
    assertEquals(
      planner.plan(request.copy(researcherSeeds = Vector("Alex Lee", "Clara Ma")), provenance),
      Left(QueryIssue.Unsupported("unsupported per-operation scope"))
    )
  }

  test("a path maximum in an unquoted institution clause requires the retrieval control") {
    val question =
      "Find the shortest path between Alex Lee and Clara Ma at EPFL through a maximum of two hops"
    assertEquals(
      planner.plan(QueryRequest(queryId, question), provenance),
      Left(QueryIssue.Unsupported("path depth must use the retrieval control"))
    )
  }

  test("a bridge-only institution cannot narrow the primary researcher ranking") {
    val question =
      "Rank researchers by weighted degree, and which of them are the strongest bridges at EPFL?"
    assertEquals(
      planner.plan(QueryRequest(queryId, question), provenance),
      Left(QueryIssue.Unsupported("unsupported per-operation scope"))
    )
  }

  test("unquoted path traversal restrictions cannot become endpoint or filter data") {
    val path = "Find the shortest path between Alex Lee and Clara Ma"
    val connection = "How is Alex Lee connected to Clara Ma"
    Vector(
      s"$path using a limit of two hops" -> "path depth must use the retrieval control",
      s"$connection at EPFL in no more than 2 steps" -> "path depth must use the retrieval control",
      s"$path at EPFL via Jordan Kim" -> "unsupported path traversal qualifier",
      s"$connection through Jordan Kim" -> "unsupported path traversal qualifier"
    ).foreach { (question, reason) =>
      assertEquals(
        planner.plan(QueryRequest(queryId, question), provenance),
        Left(QueryIssue.Unsupported(reason)),
        question
      )
    }
  }

  test("quoted path data and structured depth coexist with supported year ranges") {
    val question =
      """Find the shortest path between "Alex Via Lee" and Clara Ma at "EPFL through two hops" """ +
        "from 2015 through 2020"
    val request = QueryRequest(queryId, question, retrieval = QueryRetrieval(maxPathDepth = 2))
    val result =
      planner.plan(request, provenance).fold(issue => fail(issue.toString), value => value)
    assertEquals(result.researcherSeeds, Vector("Alex Via Lee", "Clara Ma"))
    assertEquals(result.constraints.institutions, Vector("EPFL through two hops"))
    assertEquals(result.constraints.yearFrom, Some(2015))
    assertEquals(result.constraints.yearTo, Some(2020))
    assertEquals(result.retrieval.maxPathDepth, 2)
    assertEquals(result.plan.parameters("maxPathDepth"), "2")
  }

  test("secondary clauses cannot add narrower topic, venue or year filters") {
    val primary = "Rank researchers by weighted degree"
    val bridge = "which of them are the strongest bridges"
    val teams = "which of them participated in the largest author teams"
    Vector(
      s"$primary, and $bridge in distributed systems",
      s"$primary, and $teams published in VLDB",
      s"$primary, and $bridge since 2015",
      s"$primary since 2015, and $bridge since 2020",
      s"$primary, and which researchers are the strongest bridges at EPFL",
      s"$primary, and explain collaboration at EPFL, and $bridge at EPFL"
    ).foreach { question =>
      assertEquals(
        planner.plan(QueryRequest(queryId, question), provenance),
        Left(QueryIssue.Unsupported("unsupported per-operation scope")),
        question
      )
    }
  }

  test("secondary clauses can repeat the effective primary ranking filters") {
    val primary = "Rank researchers by weighted degree"
    val bridge = "which of them are the strongest bridges"
    val repeated = plan(s"$primary at EPFL since 2015, and $bridge at epfl from 2015 to 2026")
    assertEquals(repeated.constraints.institutions, Vector("EPFL"))
    assertEquals(repeated.constraints.yearFrom, Some(2015))
    assertEquals(repeated.constraints.yearTo, Some(2026))
    assertEquals(repeated.primaryCohortOperations, Set(QueryOperation.BridgeRanking))

    val scope = QueryConstraints(institutions = Vector("EPFL"), yearFrom = Some(2015))
    val request = QueryRequest(queryId, s"$primary, and $bridge at epfl since 2015", scope)
    val explicit =
      planner.plan(request, provenance).fold(issue => fail(issue.toString), value => value)
    assertEquals(explicit.constraints, scope.copy(yearTo = Some(2026)))
    assertEquals(explicit.primaryCohortOperations, Set(QueryOperation.BridgeRanking))
  }

  test("1568: only the fixed operation and parameters are emitted for a supported path question") {
    val result = plan(s"Find the shortest coauthorship path between $alice and $bob?")
    assertEquals(
      result.plan.operations,
      Vector(QueryOperation.ResolveResearcher, QueryOperation.ShortestPath)
    )
    assertEquals(result.researcherSeeds, Vector(alice, bob))
    assertEquals(result.plan.seedEntityIds, Vector.empty[String])
    assertEquals(result.plan.parameters("maxPathDepth"), "6")
    val invalid = planner.plan(
      QueryRequest(queryId, "Find the shortest path between Alice and Bob; run another operation"),
      provenance
    )
    assert(invalid.isLeft)
  }

  test("1569: exact-name candidates with unequal confidence remain ambiguous") {
    val high = identity(alice, "Alex Lee", 0.99)
    val low = identity(bob, "Alex Lee", 0.60)
    val result = resolver(low, high).resolve(Vector("Alex Lee")).toOption.get
    assertEquals(result.resolvedIds, None)
    assertEquals(result.seeds.head.status, IdentityStatus.Ambiguous)
    assertEquals(result.seeds.head.candidates, Vector(high, low))
    assertEquals(result.seeds.head.candidates.head.researcher.orcid, Some("0000-0002-1825-0097"))
    assertEquals(result.seeds.head.candidates.head.researcher.institutionIds, Vector(inst))
    assertEquals(result.seeds.head.candidates.head.coauthorHints, Vector(clara))
  }

  test("exact identifier and accepted normalized alias resolve without fuzzy selection") {
    val accepted = identity(alice, "José Lee", 0.94, Vector("Pepe Lee"))
    val sameName = identity(bob, "José Lee", 0.92)
    assertEquals(
      resolver(accepted, sameName).resolve(Vector("PEPE LEE")).toOption.get.resolvedIds,
      Some(Vector(alice))
    )
    assertEquals(
      resolver(accepted, sameName)
        .resolve(Vector("https://orcid.org/0000-0002-1825-0097"))
        .toOption
        .get
        .resolvedIds,
      Some(Vector(alice))
    )
    assertEquals(
      resolver(accepted, sameName).resolve(Vector("Jose")).toOption.get.resolvedIds,
      None
    )
  }

  test("an incomplete identity match set abstains even if the sole displayed candidate matches") {
    val stage = ResearcherResolver(new IdentityReader:
      override def find(lookup: IdentityLookup, limit: Int): Either[QueryIssue, IdentityMatches] =
        Right(IdentityMatches(Vector(identity(alice, "Alex Lee", 0.99)), complete = false)))
    val result = stage.resolve(Vector("Alex Lee")).toOption.get
    assertEquals(result.resolvedIds, None)
    assertEquals(result.seeds.head.status, IdentityStatus.Incomplete)
  }

  test("the sample multi-intent question retains its ranking, time window and topic") {
    val result = plan(
      "Which researchers have the most distinct coauthors in distributed systems since 2015, " +
        "which of them participated in the largest author teams, and which are the strongest " +
        "bridges between collaboration communities?"
    )
    assertEquals(result.plan.rankingMetric, Some(CollaborationMetric.DistinctCoauthorCount))
    assertEquals(
      result.plan.operations.toSet,
      Set(
        QueryOperation.ResearcherRanking,
        QueryOperation.MaximumTeamSize,
        QueryOperation.BridgeRanking,
        QueryOperation.CommunityComparison,
        QueryOperation.TopicFilter
      )
    )
    assertEquals(result.constraints.topics, Vector("distributed systems"))
    assertEquals(result.plan.windowStartYear, Some(2015))
    assertEquals(result.plan.windowEndYear, Some(2026))
  }

  test("the assignment's evidence workflow question preserves the filtered bridge cohort") {
    val result = plan(
      "Which researchers have the most distinct coauthors in distributed systems since 2015, " +
        "and which of them are the strongest bridges between otherwise separate collaboration " +
        "communities?"
    )
    assertEquals(result.plan.rankingMetric, Some(CollaborationMetric.DistinctCoauthorCount))
    assertEquals(result.constraints.topics, Vector("distributed systems"))
    assertEquals(result.plan.windowStartYear, Some(2015))
    assertEquals(result.plan.windowEndYear, Some(2026))
    assertEquals(result.primaryCohortOperations, Set(QueryOperation.BridgeRanking))
  }

  test("an explicit result count constrains retrieval and cannot exceed the requested bound") {
    val result =
      plan("Which ten researchers have the broadest coauthorship networks in distributed systems?")
    assertEquals(result.retrieval.graphLimit, 10)
    assertEquals(result.plan.parameters("graphLimit"), "10")
    assertEquals(result.requestedRankCount, Some(10))
    assertEquals(result.plan.parameters.get("requestedRankCount"), Some("10"))
    val numeric = plan("Top 3 researchers by weighted degree")
    assertEquals(numeric.retrieval.graphLimit, 3)
    assertEquals(numeric.requestedRankCount, Some(3))
    val bounded = QueryRequest(
      queryId,
      "Rank researchers by weighted degree",
      retrieval = QueryRetrieval(graphLimit = 3)
    )
    val boundedPlan =
      planner.plan(bounded, provenance).fold(issue => fail(issue.toString), value => value)
    assertEquals(boundedPlan.retrieval.graphLimit, 3)
    assertEquals(boundedPlan.requestedRankCount, None)
    assertEquals(boundedPlan.plan.parameters.get("requestedRankCount"), None)
    val oversized = QueryRequest(
      queryId,
      "Top 101 researchers by most distinct coauthors",
      retrieval = QueryRetrieval(graphLimit = 100)
    )
    assert(planner.plan(oversized, provenance).isLeft)
  }

  test("a singular ranking requests one answer within the configured retrieval bound") {
    val request = QueryRequest(
      queryId,
      "Who has the most distinct coauthors?",
      retrieval = QueryRetrieval(graphLimit = 5)
    )
    val result =
      planner.plan(request, provenance).fold(issue => fail(issue.toString), value => value)
    assertEquals(result.plan.rankingMetric, Some(CollaborationMetric.DistinctCoauthorCount))
    assertEquals(result.requestedRankCount, Some(1))
    assertEquals(result.plan.parameters.get("requestedRankCount"), Some("1"))
    assertEquals(result.retrieval, request.retrieval)
    assertEquals(result.plan.parameters.get("graphLimit"), Some("5"))

    val plural = plan("Which researchers have the most distinct coauthors?")
    assertEquals(plural.requestedRankCount, None)
    val conflicting = request.copy(question =
      "Who has the most distinct coauthors? Which ten researchers have the most distinct coauthors?"
    )
    assertEquals(
      planner.plan(conflicting, provenance),
      Left(QueryIssue.InvalidRequest("conflicting ranking count"))
    )
  }

  test("separate clauses cannot silently merge different windows without comparison intent") {
    val question =
      "Find the shortest path between Alex Lee and Clara Ma in 2015, and explain collaboration in 2020"
    assert(planner.plan(QueryRequest(queryId, question), provenance).isLeft)
  }

  test("separate clauses cannot silently merge different filter groups") {
    val question =
      "Rank researchers by weighted degree in systems, and explain collaboration in biology"
    assert(planner.plan(QueryRequest(queryId, question), provenance).isLeft)
  }

  test("overlapping natural and structured topic filters must specify the same cohort") {
    val request = QueryRequest(
      queryId,
      "Rank researchers by weighted degree in systems topic databases",
      QueryConstraints(topics = Vector("systems", "networks"))
    )
    assert(planner.plan(request, provenance).isLeft)
    val equivalent =
      request.copy(constraints = QueryConstraints(topics = Vector("Databases", "Systems")))
    assertEquals(
      planner.plan(equivalent, provenance).toOption.get.constraints.topics,
      Vector("Databases", "Systems")
    )
  }

  test("unsupported path depth is rejected with or without a natural filter") {
    Vector(
      "Find the shortest path between Alex Lee and Clara Ma within two hops",
      "Find the shortest path between Alex Lee and Clara Ma at EPFL within two hops"
    ).foreach { question =>
      val request = QueryRequest(queryId, question, retrieval = QueryRetrieval(maxPathDepth = 2))
      assert(planner.plan(request, provenance).isLeft, question)
    }
  }

  test("the representative question keeps its cohort and requests its supporting evidence") {
    val result = plan(
      "Which ten researchers have the broadest coauthorship networks in distributed systems " +
        "since 2015, which of them have published papers with the largest author teams, and " +
        "which of them are most important for connecting otherwise separate collaboration " +
        "communities? Show direct collaboration counts, shortest-path or bridge evidence, " +
        "representative papers, topics, institutions, and uncertainty in researcher identity resolution."
    )
    assertEquals(result.retrieval.graphLimit, 10)
    assertEquals(result.plan.rankingMetric, Some(CollaborationMetric.DistinctCoauthorCount))
    assertEquals(result.constraints.topics, Vector("distributed systems"))
    assertEquals(result.plan.windowStartYear, Some(2015))
    assertEquals(result.plan.windowEndYear, Some(2026))
    assertEquals(
      result.plan.operations.toSet,
      Set(
        QueryOperation.ResearcherRanking,
        QueryOperation.MaximumTeamSize,
        QueryOperation.BridgeRanking,
        QueryOperation.CommunityComparison,
        QueryOperation.TopicFilter,
        QueryOperation.SemanticExplanation
      )
    )
    assert(result.output.includeEvidence)
    assert(result.output.includeUncertainty)
  }

  test("audit plan distinguishes rankings of the primary researchers from independent rankings") {
    val linked = plan(
      "Which ten researchers have the broadest coauthorship networks, " +
        "which of them participated in the largest author teams, and " +
        "which of them are the strongest bridges between collaboration communities?"
    )
    val mixed = plan(
      "Which ten researchers have the broadest coauthorship networks, " +
        "which of them participated in the largest author teams, and " +
        "which researchers are the strongest bridges between collaboration communities?"
    )
    def auditCohort(result: PlannedQuery): Set[String] =
      upickle.default
        .read[Vector[String]](result.plan.parameters.getOrElse("primaryCohortOperations", "[]"))
        .toSet
    assertEquals(auditCohort(linked), Set("MAXIMUM_TEAM_SIZE", "BRIDGE_RANKING"))
    assertEquals(auditCohort(mixed), Set("MAXIMUM_TEAM_SIZE"))
    assertEquals(
      linked.primaryCohortOperations,
      Set(QueryOperation.MaximumTeamSize, QueryOperation.BridgeRanking)
    )
    assertEquals(mixed.primaryCohortOperations, Set(QueryOperation.MaximumTeamSize))
    val orphaned =
      QueryRequest(queryId, "Which of them participated in the largest author teams?")
    assert(planner.plan(orphaned, provenance).isLeft)
  }

  test("a quoted topic preserves embedded filter, date and clause terms as literal text") {
    val question =
      """Rank researchers by most distinct coauthors topic "AI in 2020 research" """
    val result = plan(question)
    assertEquals(result.constraints.topics, Vector("AI in 2020 research"))
    assertEquals(result.constraints.yearFrom, None)
    assertEquals(result.constraints.yearTo, None)
    val compound =
      plan(question.replace("AI in 2020 research", "AI, and which systems at EPFL") + " since 2015")
    assertEquals(compound.constraints.topics, Vector("AI, and which systems at EPFL"))
    assertEquals(compound.constraints.institutions, Vector.empty[String])
    assertEquals(compound.constraints.yearFrom, Some(2015))
    val names = plan(
      """Find the shortest path between "Alex and In Lee" and "Clara Ma" """
    )
    assertEquals(names.researcherSeeds, Vector("Alex and In Lee", "Clara Ma"))
  }

  test("unquoted through-depth cannot become an institution filter") {
    val question = "Find the shortest path between Alex Lee and Clara Ma at EPFL through two hops"
    assert(planner.plan(QueryRequest(queryId, question), provenance).isLeft)
    val quoted = plan(
      """Find the shortest path between Alex Lee and Clara Ma at "EPFL through two hops" """
    )
    assertEquals(quoted.constraints.institutions, Vector("EPFL through two hops"))
    assertEquals(quoted.retrieval.maxPathDepth, 6)
  }

  test(
    "explicit Phase 10 controls are preserved and conflicting question constraints are rejected"
  ) {
    val request = QueryRequest(
      queryId,
      "Rank researchers by number of publications since 2015",
      QueryConstraints(
        yearFrom = Some(2015),
        yearTo = Some(2026),
        institutions = Vector("EPFL"),
        venues = Vector("VLDB")
      ),
      QueryAnalysis(
        rankingMetric = Some(CollaborationMetric.PublicationCount),
        includeTeamSize = true,
        includeBridgeMetrics = true
      ),
      QueryRetrieval(graphLimit = 20, vectorLimit = 8, maxPathDepth = 2),
      QueryOutput(includeScores = false)
    )
    val result = planner.plan(request, provenance).toOption.get
    assertEquals(result.constraints.institutions, Vector("EPFL"))
    assertEquals(result.constraints.venues, Vector("VLDB"))
    assertEquals(result.retrieval, request.retrieval)
    assertEquals(result.output, request.output)
    assert(
      planner
        .plan(
          request.copy(constraints = request.constraints.copy(yearFrom = Some(2016))),
          provenance
        )
        .isLeft
    )
    assert(
      planner
        .plan(request.copy(retrieval = request.retrieval.copy(graphLimit = 1001)), provenance)
        .isLeft
    )
  }

  test("temporal comparison retains two exact windows; unsupported qualifiers abstain") {
    val result = plan("Compare coauthorship breadth from 2010 to 2014 and from 2015 to 2020?")
    assert(result.plan.operations.contains(QueryOperation.TemporalComparison))
    assertEquals(result.constraints.yearFrom, Some(2010))
    assertEquals(result.constraints.yearTo, Some(2014))
    assertEquals(result.constraints.comparisonWindow, Some(YearWindow(2015, 2020)))
    Vector(
      "Rank researchers by most distinct coauthors excluding graduate students",
      "Rank researchers by most distinct coauthors over the past decade",
      "Rank researchers by happiness",
      "Find the shortest path between Alice and Bob, restricted to women"
    ).foreach(question =>
      assert(planner.plan(QueryRequest(queryId, question), provenance).isLeft, question)
    )
  }

  test("temporal collaboration intensity selects total coauthor occurrences") {
    val result = plan(
      "Compare collaboration intensity over time from 2010 to 2014 and from 2015 to 2020"
    )
    assertEquals(result.plan.rankingMetric, Some(CollaborationMetric.TotalCoauthorOccurrences))
    assertEquals(result.constraints.comparisonWindow, Some(YearWindow(2015, 2020)))
  }

  test("temporal team size selects a team-size metric and respects named measures") {
    val windows = " from 2010 to 2014 and from 2015 to 2020"
    Vector(
      "team sizes" -> CollaborationMetric.AverageCoauthorsPerPaper,
      "average team size" -> CollaborationMetric.AverageCoauthorsPerPaper,
      "maximum team size" -> CollaborationMetric.MaximumCoauthorsOnOnePaper
    ).foreach { (measure, metric) =>
      assertEquals(
        plan(s"Compare collaboration ${measure}${windows}").plan.rankingMetric,
        Some(metric)
      )
    }
    val explicit = QueryRequest(
      queryId,
      s"Compare collaboration team sizes${windows}",
      analysis = QueryAnalysis(rankingMetric = Some(CollaborationMetric.MaximumCoauthorsOnOnePaper))
    )
    assertEquals(
      planner.plan(explicit, provenance).toOption.get.plan.rankingMetric,
      Some(CollaborationMetric.MaximumCoauthorsOnOnePaper)
    )
  }

  test("natural lookup operations preserve seeds and labeled venue and institution filters") {
    val coauthors = plan("Who are the direct coauthors of José Lee at EPFL published in VLDB?")
    assert(coauthors.plan.operations.contains(QueryOperation.DirectCoauthors))
    assertEquals(coauthors.researcherSeeds, Vector("José Lee"))
    assertEquals(coauthors.constraints.institutions, Vector("EPFL"))
    assertEquals(coauthors.constraints.venues, Vector("VLDB"))

    val component = plan("Which connected component contains José Lee?")
    assert(component.plan.operations.contains(QueryOperation.ComponentLookup))
    assertEquals(component.researcherSeeds, Vector("José Lee"))

    val community = plan("Compare communities of José Lee and Clara Ma?")
    assert(community.plan.operations.contains(QueryOperation.CommunityComparison))
    assertEquals(community.researcherSeeds, Vector("José Lee", "Clara Ma"))

    val semantic = plan("Explain collaboration in graph processing?")
    assert(semantic.plan.operations.contains(QueryOperation.SemanticExplanation))
    assertEquals(semantic.constraints.topics, Vector("graph processing"))
  }

  private val scope = GraphScope(provenance.runId, "metrics-v1", YearWindow(2015, 2020))
  private def metrics(
      id: String,
      count: Long,
      weight: Double,
      bridge: Option[Double]
  ): ResearcherMetrics =
    ResearcherMetrics(
      id,
      9L,
      count,
      count,
      5.0,
      11L,
      Vector("work:sc1:" + "a" * 32),
      weight,
      "connected-component-1",
      4L,
      Some(alice),
      bridge,
      Some(3),
      2015,
      2020,
      provenance
    )

  test(
    "metrics rank the exact persisted field with stable ties and without filling missing bridges"
  ) {
    val rows = Vector(
      metrics(bob, 9007199254740992L, 90.0, None),
      metrics(clara, 9007199254740993L, 70.0, Some(0.3)),
      metrics(alice, 9007199254740993L, 4.0, Some(0.9))
    )
    val agent = CollaborationMetrics(new MetricReader:
      override def read(selection: MetricSelection): Either[QueryIssue, MetricRows] =
        Right(MetricRows.Complete(rows)))
    def rank(metric: CollaborationMetric): MetricsResult =
      agent.retrieve(MetricSelection(scope, rankingMetric = Some(metric), limit = 3)).toOption.get
    assertEquals(
      rank(CollaborationMetric.DistinctCoauthorCount).records.map(_.researcherId),
      Vector(alice, clara, bob)
    )
    assertEquals(
      rank(CollaborationMetric.DistinctCoauthorCount).records.head.distinctCoauthorCount,
      9007199254740993L
    )
    assertEquals(
      rank(CollaborationMetric.WeightedDegree).records.map(_.researcherId),
      Vector(bob, clara, alice)
    )
    val bridges = rank(CollaborationMetric.BridgeScore)
    assertEquals(bridges.records.map(_.researcherId), Vector(alice, clara))
    assertEquals(bridges.missingRankingValues, Vector(bob))
    assertEquals(bridges.scope, scope)
  }

  test("large rankings return a bounded authoritative top K and reject misordered rows") {
    val first = metrics(alice, 9, 10, Some(0.1))
    val second = metrics(bob, 5, 10, None)
    def reader(rows: Vector[ResearcherMetrics]): CollaborationMetrics =
      CollaborationMetrics(new MetricReader:
        override def read(selection: MetricSelection): Either[QueryIssue, MetricRows] =
          Right(MetricRows.TopRanked(rows, None)))
    val selection =
      MetricSelection(scope, rankingMetric = Some(CollaborationMetric.WeightedDegree), limit = 2)
    assertEquals(
      reader(Vector(first, second)).retrieve(selection).toOption.get.records,
      Vector(first, second)
    )
    assertEquals(reader(Vector(first, second)).retrieve(selection).toOption.get.unscoredCount, None)
    assert(reader(Vector(second, first)).retrieve(selection).isLeft)
  }

  test("metric reader receives all filters and mixed graph runs fail closed") {
    val filters = QueryFilters(Vector("systems"), Vector("EPFL"), Vector("VLDB"))
    val selection =
      MetricSelection(scope, filters, rankingMetric = Some(CollaborationMetric.WeightedDegree))
    val stage = CollaborationMetrics(new MetricReader:
      override def read(actual: MetricSelection): Either[QueryIssue, MetricRows] =
        assertEquals(actual, selection)
        Right(
          MetricRows.Complete(
            Vector(
              metrics(bob, 10, 11.0, None).copy(provenance =
                provenance.copy(runId = "run:" + "b" * 32)
              )
            )
          )
        ))
    assert(stage.retrieve(selection).isLeft)
  }

  test("the metric and community stages accept a ten-researcher derived cohort") {
    val ids = (1 to 10).toVector.map(i => "researcher:sc1:" + f"$i%032x")
    val rows = ids.map(id => metrics(id, 10, 11.0, None))
    val ranked = MetricSelection(
      scope,
      researcherIds = ids,
      rankingMetric = Some(CollaborationMetric.BridgeScore),
      limit = 10
    )
    val metricStage = CollaborationMetrics(new MetricReader:
      override def read(selection: MetricSelection): Either[QueryIssue, MetricRows] =
        Right(MetricRows.Complete(rows)))
    assertEquals(metricStage.retrieve(ranked).toOption.get.missingRankingValues, ids)
    val memberships = ids.map(id => CommunityMembership(alice, id, 2015, 2020, provenance))
    val communityStage = CommunityAnalyst(new CommunityReader:
      override def read(selection: CommunitySelection): Either[QueryIssue, CommunityRecords] =
        Right(CommunityRecords(memberships, Vector.empty, Vector.empty, Vector.empty)))
    val selection = CommunitySelection(scope, researcherIds = ids, limit = 10)
    assertEquals(communityStage.retrieve(selection).toOption.get.records.memberships, memberships)
  }

  test("community results retain underlying membership, neighbor evidence and bridge score") {
    val membership = CommunityMembership(alice, bob, 2015, 2020, provenance)
    val cross =
      CrossCommunityEdge(alice, clara, Vector("coauthor:" + "b" * 32), 2015, 2020, provenance)
    val bridge = metrics(bob, 8, 9.0, Some(0.5))
    val size = CommunitySize(alice, 2, 2015, 2020, provenance)
    val neighbor = CommunitySize(clara, 1, 2015, 2020, provenance)
    val records =
      CommunityRecords(Vector(membership), Vector(size, neighbor), Vector(cross), Vector(bridge))
    val selection = CommunitySelection(scope, researcherIds = Vector(bob))
    val analyst = CommunityAnalyst(new CommunityReader:
      override def read(actual: CommunitySelection): Either[QueryIssue, CommunityRecords] =
        assertEquals(actual, selection)
        Right(records))
    val response = analyst.retrieve(selection).toOption.get
    assertEquals(response.records, records)
    assertEquals(response.neighborCommunityIds, Vector(clara))
    assertEquals(response.records.bridgeMetrics.head.bridgeScore, Some(0.5))
    assertEquals(response.records.bridgeMetrics.head.distinctCoauthorCount, 8L)
  }
