package scholarchain.rag.runtime

import java.util.Locale
import scala.util.matching.Regex

import scholarchain.core.ids.{Normalization, StableIds}
import scholarchain.core.model.{CollaborationMetric, Provenance, QueryOperation, QueryPlan}
import scholarchain.core.validation.Validator
import scholarchain.rag.semantic.YearWindow

/** A bounded question grammar. A clause outside the grammar returns Unsupported. The result can
  * carry user data but only these fixed operations and parameter keys.
  */
final class QueryPlanner(currentYear: Int):
  import QueryPlanner.*
  import QueryOperation.*

  require(QueryBounds.validYear(currentYear), "invalid planning year")

  def plan(request: QueryRequest, provenance: Provenance): Either[QueryIssue, PlannedQuery] =
    for
      _ <- validate(request)
      clauses <- parse(request.question, request.analysis.rankingMetric)
      naturalOperations = clauses.iterator.flatMap(_.operations).toSet
      explicitOperations = analysisOperations(naturalOperations, request.analysis)
        .filterNot(naturalOperations.contains)
      rankedScope <- sharedRankingScope(
        clauses,
        request.constraints,
        request.researcherSeeds,
        explicitOperations
      )
      parsed <- mergeClauses(rankedScope.fold(clauses)(_ => clauses.map(_.withoutScope)))
      scope <- rankedScope match
        case Some(shared) => Right(shared)
        case None         => mergeScope(parsed, request.constraints, request.researcherSeeds)
      OperationScope(constraints, seeds) = scope
      metric <- combineRanking(parsed.metric, request.analysis.rankingMetric)
      retrieval <- mergeRetrieval(parsed.graphLimit, request.retrieval)
      operations <- operationsFor(parsed.operations, constraints, explicitOperations, seeds, metric)
      effectiveMetric =
        metric
          .orElse(Option.when(operations.contains(BridgeRanking))(CollaborationMetric.BridgeScore))
          .orElse(
            Option.when(operations.contains(MaximumTeamSize))(
              CollaborationMetric.MaximumCoauthorsOnOnePaper
            )
          )
      plan = QueryPlan(
        request.queryId,
        request.question,
        operations,
        Vector.empty,
        effectiveMetric,
        constraints.yearFrom,
        constraints.yearTo,
        parameters(
          retrieval,
          request.output,
          constraints,
          seeds,
          parsed.primaryCohortOperations,
          parsed.requestedRankCount
        ),
        provenance
      )
      _ <- Either.cond(
        Validator.queryPlan.validate(plan).isEmpty,
        (),
        QueryIssue.InvalidRequest("invalid query plan provenance or controls")
      )
    yield PlannedQuery(
      plan,
      seeds,
      constraints,
      retrieval,
      request.output,
      parsed.primaryCohortOperations,
      parsed.requestedRankCount
    )

  private def mergeRetrieval(
      naturalLimit: Option[Int],
      explicit: QueryRetrieval
  ): Either[QueryIssue, QueryRetrieval] =
    Either.cond(
      naturalLimit.forall(limit => limit > 0 && limit <= explicit.graphLimit),
      explicit.copy(graphLimit = naturalLimit.getOrElse(explicit.graphLimit)),
      QueryIssue.InvalidRequest("requested ranking count exceeds retrieval bounds")
    )

  private def validate(request: QueryRequest): Either[QueryIssue, Unit] =
    val c = request.constraints
    val r = request.retrieval
    Either.cond(
      StableIds.isQueryId(request.queryId) &&
        QueryBounds.text(request.question, QueryBounds.MaxQuestionLength) &&
        QueryBounds.filters(c.filters) &&
        request.researcherSeeds.size <= QueryBounds.MaxSeeds &&
        r.graphLimit >= 1 && r.graphLimit <= QueryBounds.MaxGraphLimit &&
        r.vectorLimit >= 1 && r.vectorLimit <= QueryBounds.MaxVectorLimit &&
        r.maxPathDepth >= 1 && r.maxPathDepth <= QueryBounds.MaxPathDepth &&
        (Vector(c.yearFrom, c.yearTo).flatten ++ c.comparisonWindow.toVector.flatMap(window =>
          Vector(window.start, window.end)
        )).forall(QueryBounds.validYear),
      (),
      QueryIssue.InvalidRequest("query input exceeds supported bounds")
    )

  private def sharedRankingScope(
      clauses: Vector[Parsed],
      explicit: QueryConstraints,
      explicitSeeds: Vector[String],
      explicitOperations: Vector[QueryOperation]
  ): Either[QueryIssue, Option[OperationScope]] =
    val (rankings, otherClauses) = clauses.partition(_.independentRanking)
    // Additional ranked operations use only the request-wide scope, never a natural clause's scope.
    val scopeSources = rankings ++
      Option.when(explicitOperations.exists(RankedOperations))(Parsed(Vector.empty))
    val unsupported = QueryIssue.Unsupported("unsupported per-operation scope")
    // The plan carries one constraint and seed set for every operation.
    scopeSources
      .foldLeft[Either[QueryIssue, Option[OperationScope]]](Right(None)) { (acc, clause) =>
        for
          shared <- acc
          scope <- mergeScope(clause, explicit, explicitSeeds)
          _ <- Either.cond(shared.forall(_.equivalentTo(scope)), (), unsupported)
        yield shared.orElse(Some(scope))
      }
      .flatMap(shared =>
        Either
          .cond(shared.forall(scope => otherClauses.forall(_.repeats(scope))), shared, unsupported)
      )

  private def mergeScope(
      clause: Parsed,
      explicit: QueryConstraints,
      explicitSeeds: Vector[String]
  ): Either[QueryIssue, OperationScope] =
    for
      constraints <- mergeConstraints(clause, explicit)
      seeds <- mergeSeeds(clause.seeds, explicitSeeds)
    yield OperationScope(constraints, seeds)

  private def mergeConstraints(
      parsed: Parsed,
      givenConstraints: QueryConstraints
  ): Either[QueryIssue, QueryConstraints] =
    val natural = parsed.windows.headOption.getOrElse(Years(None, None))
    for
      _ <- Either.cond(
        parsed.windows.size <= 1 || (
          parsed.operations.contains(TemporalComparison) && parsed.windows.size == 2 &&
            parsed.windows.forall(_.closed.nonEmpty)
        ),
        (),
        QueryIssue.Unsupported("multiple year windows need an explicit temporal comparison")
      )
      start <- combine("start year", natural.start, givenConstraints.yearFrom)
      end <- combine("end year", natural.end, givenConstraints.yearTo)
      comparison <- combine(
        "comparison window",
        parsed.windows.lift(1).flatMap(_.closed),
        givenConstraints.comparisonWindow
      )
      bounds = (start.orElse(end.map(_ => 1000)), end.orElse(start.map(_ => currentYear)))
      _ <- Either.cond(
        bounds._1.zip(bounds._2).forall { (a, b) =>
          QueryBounds.validYear(a) && QueryBounds.validYear(b) && a <= b
        },
        (),
        QueryIssue.InvalidRequest("invalid year window")
      )
      _ <- Either.cond(
        comparison.forall(window =>
          bounds._1.zip(bounds._2).exists(_ != (window.start, window.end))
        ),
        (),
        QueryIssue.Unsupported("temporal comparison needs two different windows")
      )
      topics <- combineLabels("topics", parsed.filters.topics, givenConstraints.topics)
      institutions <- combineLabels(
        "institutions",
        parsed.filters.institutions,
        givenConstraints.institutions
      )
      venues <- combineLabels("venues", parsed.filters.venues, givenConstraints.venues)
      result = QueryConstraints(bounds._1, bounds._2, topics, institutions, venues, comparison)
      _ <- Either.cond(
        QueryBounds.filters(result.filters),
        (),
        QueryIssue.InvalidRequest("invalid query filters")
      )
    yield result

  private def operationsFor(
      natural: Vector[QueryOperation],
      constraints: QueryConstraints,
      explicit: Vector[QueryOperation],
      seeds: Vector[String],
      metric: Option[CollaborationMetric]
  ): Either[QueryIssue, Vector[QueryOperation]] =
    val operations =
      (Option.when(seeds.nonEmpty)(ResolveResearcher).toVector ++ natural ++ explicit ++ Vector(
        Option.when(constraints.comparisonWindow.nonEmpty)(TemporalComparison),
        Option.when(constraints.topics.nonEmpty)(TopicFilter),
        Option.when(constraints.institutions.nonEmpty)(InstitutionFilter)
      ).flatten).distinct
    val namedPath = natural.contains(ShortestPath)
    if (namedPath && seeds.size != 2) ||
      (natural.exists(Set(DirectCoauthors, ComponentLookup, ResolveResearcher)) && seeds.isEmpty)
    then
      Left(QueryIssue.Unsupported("the requested operation needs researcher names or identifiers"))
    else if operations.contains(TemporalComparison) != constraints.comparisonWindow.nonEmpty then
      Left(QueryIssue.Unsupported("temporal comparison requires two exact windows"))
    else if operations.contains(ResearcherRanking) && metric.isEmpty then
      Left(QueryIssue.Unsupported("researcher ranking needs a supported metric"))
    else Right(operations)

object QueryPlanner:
  import CollaborationMetric.*
  import QueryOperation.*

  val PolicyVersion = "query-planner-v1"

  private final case class Years(start: Option[Int], end: Option[Int]):
    def closed: Option[YearWindow] =
      start.zip(end).collect { case (a, b) if a <= b => YearWindow(a, b) }

  private final case class OperationScope(constraints: QueryConstraints, seeds: Vector[String]):
    def equivalentTo(other: OperationScope): Boolean =
      constraints.yearFrom == other.constraints.yearFrom &&
        constraints.yearTo == other.constraints.yearTo &&
        constraints.comparisonWindow == other.constraints.comparisonWindow &&
        labelKeys(constraints.topics) == labelKeys(other.constraints.topics) &&
        labelKeys(constraints.institutions) == labelKeys(other.constraints.institutions) &&
        labelKeys(constraints.venues) == labelKeys(other.constraints.venues) &&
        seeds.map(ResearcherResolver.lookup) == other.seeds.map(ResearcherResolver.lookup)

  private final case class Parsed(
      operations: Vector[QueryOperation],
      seeds: Vector[String] = Vector.empty,
      metric: Option[CollaborationMetric] = None,
      filters: QueryFilters = QueryFilters(),
      windows: Vector[Years] = Vector.empty,
      graphLimit: Option[Int] = None,
      primaryCohortOperations: Set[QueryOperation] = Set.empty,
      singularRanking: Boolean = false,
      continuesRanking: Boolean = false
  ):
    def requestedRankCount: Option[Int] = graphLimit.orElse(Option.when(singularRanking)(1))

    def independentRanking: Boolean =
      operations.exists(RankedOperations) && primaryCohortOperations.isEmpty && !continuesRanking

    def withoutScope: Parsed =
      copy(seeds = Vector.empty, filters = QueryFilters(), windows = Vector.empty)

    def repeats(scope: OperationScope): Boolean =
      val shared = scope.constraints
      def repeatsLabels(labels: Vector[String], allowed: Vector[String]): Boolean =
        labels.isEmpty || labelKeys(labels) == labelKeys(allowed)

      (seeds.isEmpty ||
        seeds.map(ResearcherResolver.lookup) == scope.seeds.map(ResearcherResolver.lookup)) &&
      repeatsLabels(filters.topics, shared.topics) &&
      repeatsLabels(filters.institutions, shared.institutions) &&
      repeatsLabels(filters.venues, shared.venues) &&
      windows.size <= 1 && windows.forall { window =>
        window.start.forall(shared.yearFrom.contains) && window.end.forall(shared.yearTo.contains)
      }

  private def ci(source: String): Regex = ("(?iu)" + source).r

  private val ClauseLead =
    """(?:which|who|find|show|explain|compare|describe|summarize|rank\s+(?:the\s+)?researchers|(?:the\s+)?top\s+\d+\s+researchers|largest (?:author )?teams|maximum team size|strongest bridges|bridge researchers|most important for connecting)\b"""
  private val ClauseBreak = ci(
    raw"""(?:\s*,?\s+and\s+|\s*,\s*|[?.]\s+)(?=$ClauseLead)"""
  )
  private val Time = ci(
    """\b(?:from\s+(\d{4})\s+(?:to|through)\s+(\d{4})|between\s+(\d{4})\s+and\s+(\d{4})|(since|after|until|before|in|during)\s+(\d{4}))\b"""
  )
  private val Filter = ci(
    """\s+(published\s+in|at\s+(?:the\s+)?institution|from\s+(?:the\s+)?institution|on\s+the\s+topic\s+of|topic|venue|at|in)\s+"""
  )
  private val Disallowed = ci(
    """[;{}\[\]`\r\n]|\b(?:except|excluding|exclude|restricted|outside|without|unless|only|ignore|instead|past decade|last \d+ years)\b"""
  )
  private val Rank = ci("""rank\s+(?:the\s+)?researchers\s+by\s+(.+)""")
  private val SingularRank = ci("""who\s+has(?:\s+the)?\s+(.+)""")
  private val WhichRank = ci(
    """which\s+(?:(ten|\d+)\s+)?researchers\s+have(?:\s+the)?\s+(.+)"""
  )
  private val RankUnspecified = ci("""rank\s+(?:the\s+)?researchers""")
  private val TopRank = ci("""(?:show\s+)?(?:the\s+)?top\s+(\d+)\s+researchers\s+by\s+(.+)""")
  private val Quoted = """"[^"]*"""".r
  private val Seed = """("[^"]*"|[^"]+?)"""
  private val PathLead =
    """(?:(?:find|show|what is)\s+)?(?:the\s+)?(?:shortest\s+)?(?:coauthorship\s+)?paths?\s+between"""
  private val ConnectionLead = """how\s+(?:are|is)"""
  private val PathQuestion = ci(raw"""(?:$PathLead|$ConnectionLead)\b""")
  private val Path = ci(raw"""$PathLead\s+$Seed\s+and\s+$Seed""")
  private val Connection = ci(
    raw"""$ConnectionLead\s+$Seed\s+(?:and\s+$Seed\s+connected|connected\s+to\s+$Seed)"""
  )
  private val Direct = ci(
    """(?:(?:find|show)\s+|who\s+are\s+|list\s+)?(?:the\s+)?(?:direct\s+)?(?:coauthors|collaborators)\s+of\s+(.+)"""
  )
  private val Component = ci(
    """(?:(?:find|show|which is)\s+)?(?:the\s+)?(?:connected\s+)?component\s+(?:of|for|containing)\s+(.+)|which\s+(?:connected\s+)?component\s+contains\s+(.+)"""
  )
  private val Communities = ci(
    raw"""(?:compare|show)\s+(?:the\s+)?(?:collaboration\s+)?communities\s+(?:of|for)\s+$Seed\s+and\s+$Seed"""
  )
  private val Community = ci(
    """(?:find|show|what is)\s+(?:the\s+)?(?:collaboration\s+)?communit(?:y|ies)\s+(?:of|for)\s+(.+)"""
  )
  private val MetricLookup = ci(
    """(?:show|find)\s+(?:the\s+)?(?:collaboration|coauthorship)\s+metrics\s+for\s+(.+)"""
  )
  private val Team = ci(
    """(?:which (of them|researchers) (?:participated in|have published papers with|publish papers with) (?:the )?)?(?:largest (?:author )?teams|maximum team size)"""
  )
  private val Bridges = ci(
    """(?:and )?(?:(?:(which)(?: (of them|researchers))? (?:are|act as)|who are|find|show) (?:the )?)?(?:strongest bridges(?: between (?:otherwise separate )?(?:collaboration )?communities)?|bridge researchers|most important for connecting otherwise separate collaboration communities)"""
  )
  private val Temporal = ci(
    """compare\s+(?:coauthorship|collaboration)\s+(breadth|intensity|(?:(?:average|maximum)\s+)?team\s+sizes?|metrics)(?:\s+over time)?"""
  )
  private val Semantic = ci(
    """(?:explain|describe|summarize)\s+(?:the\s+)?(?:(?:research|collaboration|coauthorship)(?:\s+context)?|related\s+work)"""
  )
  private val SupportingEvidence = ci(
    """(.+)\?\s+show\s+direct\s+collaboration\s+counts,\s+shortest-path\s+or\s+bridge\s+evidence,\s+representative\s+papers,\s+topics,\s+institutions,\s+and\s+uncertainty\s+in\s+researcher\s+identity\s+resolution"""
  )
  private val PathDepth = ci(
    """\b(?:hops?|steps?|edges?|(?:max(?:imum)?(?:path)?)?depth|degrees\s+of\s+separation|""" +
      """(?:path|route)\s+length|of\s+length|at\s+(?:most|least)|up\s+to|""" +
      """(?:no\s+)?(?:more|less|fewer)\s+than|capped\s+at|limit(?:ed)?\s+(?:to|of))\b"""
  )
  private val PathTraversal = ci(
    """\b(?:via|through|within|across|along|using|avoid(?:ing)?|""" +
      """intermedi(?:ate|ates|ary|aries)|by\s+way\s+of)\b"""
  )
  private val ConjoinedSeed = ci("""\b(?:and|or|whose|affiliated|where|when|with|using)\b""")
  private val CohortRankings = Set(MaximumTeamSize, BridgeRanking)
  private val RankedOperations = CohortRankings ++ Set(ResearcherRanking, TemporalComparison)
  private val TeamSizeMetrics = Set(AverageCoauthorsPerPaper, MaximumCoauthorsOnOnePaper)

  private def analysisOperations(
      natural: Set[QueryOperation],
      analysis: QueryAnalysis
  ): Vector[QueryOperation] =
    Vector(
      Option.when(analysis.rankingMetric.nonEmpty && !natural.contains(TemporalComparison))(
        ResearcherRanking
      ),
      Option.when(analysis.includeTeamSize)(MaximumTeamSize),
      Option.when(analysis.includeBridgeMetrics)(BridgeRanking),
      Option.when(analysis.includeCommunities)(CommunityComparison),
      Option.when(analysis.includePaths)(ShortestPath)
    ).flatten

  private val Ranking = Vector(
    "(?:publication count|number of publications|most publications)" -> PublicationCount,
    "(?:distinct coauthor(?:s| count)|most distinct coauthors|broadest (?:coauthorship|collaboration) networks|collaboration breadth)" -> DistinctCoauthorCount,
    "(?:total coauthor occurrences|most coauthor occurrences|collaboration intensity)" -> TotalCoauthorOccurrences,
    "(?:average coauthors per paper|largest average team size)" -> AverageCoauthorsPerPaper,
    "(?:maximum (?:team size|coauthors on one paper)|largest (?:author )?teams)" -> MaximumCoauthorsOnOnePaper,
    "(?:weighted degree|strongest repeated collaboration)" -> WeightedDegree,
    "(?:component size|largest (?:connected )?components)" -> ComponentSize,
    "(?:bridge score|strongest bridges)" -> BridgeScore,
    "(?:coreness|k-core)" -> Coreness
  ).map { (words, metric) => (ci(words), metric) }

  private def parse(
      question: String,
      explicitMetric: Option[CollaborationMetric]
  ): Either[QueryIssue, Vector[Parsed]] =
    val trimmed = question.strip.stripSuffix("?").stripSuffix(".").strip
    val bare = maskQuoted(trimmed)
    if bare.contains('"') || Disallowed.findFirstIn(bare).nonEmpty then
      Left(QueryIssue.Unsupported("unsupported query qualifier"))
    else
      bare match
        case SupportingEvidence(body) =>
          parseClauses(trimmed.take(body.length), explicitMetric).flatMap { clauses =>
            val operations = clauses.flatMap(_.operations)
            Either.cond(
              operations.contains(ResearcherRanking) &&
                operations.exists(Set(ShortestPath, BridgeRanking)),
              clauses :+ Parsed(Vector(SemanticExplanation)),
              QueryIssue.Unsupported(
                "supporting evidence needs a ranking and connectivity analysis"
              )
            )
          }
        case _ => parseClauses(trimmed, explicitMetric)

  private def parseClauses(
      body: String,
      explicitMetric: Option[CollaborationMetric]
  ): Either[QueryIssue, Vector[Parsed]] =
    val breaks = ClauseBreak.findAllMatchIn(maskQuoted(body)).toVector
    val starts = 0 +: breaks.map(_.end)
    val ends = breaks.map(_.start) :+ body.length
    starts
      .zip(ends)
      .map((start, end) => body.substring(start, end))
      .foldLeft[Either[QueryIssue, Vector[Parsed]]](Right(Vector.empty)) { (acc, clause) =>
        for
          prior <- acc
          next <- parseClause(clause.strip, explicitMetric)
        // "Which are" can continue an earlier researcher ranking with its subject omitted.
        yield prior :+ next.copy(
          continuesRanking = next.continuesRanking &&
            prior.exists(_.operations.contains(ResearcherRanking))
        )
      }

  private def mergeClauses(clauses: Vector[Parsed]): Either[QueryIssue, Parsed] =
    clauses.foldLeft[Either[QueryIssue, Parsed]](Right(Parsed(Vector.empty))) { (acc, next) =>
      for
        prior <- acc
        metric <- combineRanking(prior.metric, next.metric)
        _ <- combine("ranking count", prior.requestedRankCount, next.requestedRankCount)
        windows <- combine(
          "clause year windows",
          Option.when(prior.windows.nonEmpty)(prior.windows),
          Option.when(next.windows.nonEmpty)(next.windows)
        )
        filters <- combineFilters(prior.filters, next.filters)
        _ <- validateCohortReference(prior, next)
      yield Parsed(
        (prior.operations ++ next.operations).distinct,
        (prior.seeds ++ next.seeds).distinct,
        metric,
        filters,
        windows.getOrElse(Vector.empty),
        prior.graphLimit.orElse(next.graphLimit),
        prior.primaryCohortOperations ++ next.primaryCohortOperations,
        prior.singularRanking || next.singularRanking
      )
    }

  private def validateCohortReference(prior: Parsed, next: Parsed): Either[QueryIssue, Unit] =
    val repeated = CohortRankings.intersect(prior.operations.toSet).intersect(next.operations.toSet)
    if next.primaryCohortOperations.nonEmpty && !prior.operations.contains(ResearcherRanking) then
      Left(QueryIssue.Unsupported("a cohort ranking needs a preceding researcher ranking"))
    else if repeated.exists(op =>
        prior.primaryCohortOperations.contains(op) != next.primaryCohortOperations.contains(op)
      )
    then Left(QueryIssue.Unsupported("conflicting scopes for the same ranking operation"))
    else Right(())

  // Preserve character offsets so grammar matches can be applied to the original values.
  private def maskQuoted(text: String): String =
    Quoted.replaceAllIn(text, matched => "_" * matched.matched.length)

  private def years(m: Regex.Match): Years =
    if m.group(1) != null then Years(Some(m.group(1).toInt), Some(m.group(2).toInt))
    else if m.group(3) != null then Years(Some(m.group(3).toInt), Some(m.group(4).toInt))
    else
      val year = m.group(6).toInt
      m.group(5).toLowerCase(Locale.ROOT) match
        case "since"  => Years(Some(year), None)
        case "after"  => Years(Some(year + 1), None)
        case "before" => Years(None, Some(year - 1))
        case "until"  => Years(None, Some(year))
        case _        => Years(Some(year), Some(year))

  private def parseClause(
      clause: String,
      explicitMetric: Option[CollaborationMetric]
  ): Either[QueryIssue, Parsed] =
    val times = Time.findAllMatchIn(maskQuoted(clause)).toVector
    val text = times
      .foldRight(clause)((time, remaining) =>
        remaining.patch(time.start, "", time.end - time.start)
      )
      .replaceFirst("(?iu)\\s+and\\s*$", "")
      .strip
    val bare = maskQuoted(text)
    val qualifiers = Filter.findAllMatchIn(bare).toVector
    for
      _ <- validatePathQualifiers(bare)
      // A qualifier may occur inside an operation phrase, such as "participated in".
      boundary = qualifiers.indices.iterator
        .map(i => parseBody(text.take(qualifiers(i).start).strip, explicitMetric).map(_ -> i))
        .collectFirst { case Right(found) => found }
      result <- boundary match
        case Some(found) => Right(found)
        case None        =>
          parseBody(text, explicitMetric).flatMap { parsed =>
            Either.cond(
              qualifiers.isEmpty || parsed.seeds.isEmpty,
              parsed -> qualifiers.size,
              QueryIssue.Unsupported("unsupported researcher filter")
            )
          }
      (parsed, offset) = result
      filters <- qualifiers.zipWithIndex
        .drop(offset)
        .foldLeft[Either[QueryIssue, QueryFilters]](
          Right(QueryFilters())
        ) { case (acc, (qualifier, i)) =>
          val end = qualifiers.lift(i + 1).map(_.start).getOrElse(text.length)
          val raw = text.substring(qualifier.end, end).strip
          val label = unquote(raw)
          val key = qualifier.group(1).toLowerCase(Locale.ROOT)
          acc.flatMap { prior =>
            Either.cond(
              QueryBounds.label(label) && !label.contains('"') &&
                (isQuoted(raw) || (!label
                  .contains(",") && ConjoinedSeed.findFirstIn(label).isEmpty)),
              if key.startsWith("at") || key.startsWith("from") then
                prior.copy(institutions = prior.institutions :+ label)
              else if key == "published in" || key == "venue" then
                prior.copy(venues = prior.venues :+ label)
              else prior.copy(topics = prior.topics :+ label),
              QueryIssue.Unsupported("unsupported filter expression")
            )
          }
        }
    yield parsed.copy(filters = filters, windows = times.map(years))

  private def validatePathQualifiers(bare: String): Either[QueryIssue, Unit] =
    if PathQuestion.findPrefixOf(bare).isEmpty then Right(())
    else if PathDepth.findFirstIn(bare).nonEmpty then
      Left(QueryIssue.Unsupported("path depth must use the retrieval control"))
    else if PathTraversal.findFirstIn(bare).nonEmpty then
      Left(QueryIssue.Unsupported("unsupported path traversal qualifier"))
    else Right(())

  private def parseBody(
      body: String,
      explicitMetric: Option[CollaborationMetric]
  ): Either[QueryIssue, Parsed] =
    val unsupported = Left(
      QueryIssue.Unsupported("question does not match a supported collaboration operation")
    )
    def withSeeds(op: QueryOperation, names: String*): Either[QueryIssue, Parsed] =
      val raw = names.toVector.map(_.strip)
      val seeds = raw.map(unquote)
      Either.cond(
        raw.zip(seeds).forall { (value, seed) =>
          (isQuoted(value) || ConjoinedSeed.findFirstIn(seed).isEmpty) &&
          ResearcherResolver.lookup(seed).isRight
        },
        Parsed(Vector(op), seeds),
        QueryIssue.Unsupported("unsupported researcher expression")
      )
    def ranked(words: String, count: Option[String] = None): Either[QueryIssue, Parsed] =
      val limit = count.flatMap { word =>
        if word.equalsIgnoreCase("ten") then Some(10) else word.toIntOption
      }
      if count.nonEmpty && limit.isEmpty then
        Left(QueryIssue.InvalidRequest("invalid ranking count"))
      else
        Ranking
          .collectFirst {
            case (pattern, metric) if pattern.matches(words) =>
              val supplemental = metric match
                case MaximumCoauthorsOnOnePaper => Vector(MaximumTeamSize)
                case BridgeScore                => Vector(BridgeRanking)
                case _                          => Vector.empty
              Parsed(
                Vector(ResearcherRanking) ++ supplemental,
                metric = Some(metric),
                graphLimit = limit
              )
          }
          .toRight(QueryIssue.Unsupported("unsupported ranking metric"))
    body match
      case Rank(words)             => ranked(words)
      case SingularRank(words)     => ranked(words).map(_.copy(singularRanking = true))
      case WhichRank(count, words) => ranked(words, Option(count))
      case TopRank(count, words)   => ranked(words, Some(count))
      case RankUnspecified() if explicitMetric.nonEmpty => Right(Parsed(Vector(ResearcherRanking)))
      case Path(a, b)                                   => withSeeds(ShortestPath, a, b)
      case Connection(a, b, c) => withSeeds(ShortestPath, a, Option(b).getOrElse(c))
      case Direct(name)        => withSeeds(DirectCoauthors, name)
      case Component(a, b)     => withSeeds(ComponentLookup, Option(a).getOrElse(b))
      case Communities(a, b)   => withSeeds(CommunityComparison, a, b)
      case Community(name)     => withSeeds(CommunityComparison, name)
      case MetricLookup(name)  => withSeeds(ResolveResearcher, name)
      case Team(subject)       =>
        val cohort = Option(subject).exists(_.equalsIgnoreCase("of them"))
        Right(
          Parsed(
            Vector(MaximumTeamSize),
            primaryCohortOperations = Option.when(cohort)(MaximumTeamSize).toSet
          )
        )
      case Bridges(which, subject) =>
        Right(
          Parsed(
            Vector(BridgeRanking, CommunityComparison),
            primaryCohortOperations = Option
              .when(Option(subject).exists(_.equalsIgnoreCase("of them")))(BridgeRanking)
              .toSet,
            continuesRanking = which != null && subject == null
          )
        )
      case Temporal(kind) =>
        val preferred = kind.toLowerCase(Locale.ROOT).takeWhile(_ != ' ') match
          case "breadth"   => Some(DistinctCoauthorCount)
          case "intensity" => Some(TotalCoauthorOccurrences)
          case "average"   => Some(AverageCoauthorsPerPaper)
          case "maximum"   => Some(MaximumCoauthorsOnOnePaper)
          // For an unqualified team-size comparison, use the average coauthors per paper.
          case "team" =>
            Some(
              explicitMetric.filter(TeamSizeMetrics.contains).getOrElse(AverageCoauthorsPerPaper)
            )
          case _ => None
        Right(Parsed(Vector(TemporalComparison), metric = preferred))
      case Semantic() => Right(Parsed(Vector(SemanticExplanation)))
      case _          => unsupported

  private def isQuoted(value: String): Boolean =
    value.length > 2 && value.head == '"' && value.last == '"'

  private def unquote(value: String): String =
    if isQuoted(value) then value.substring(1, value.length - 1)
    else value

  private def combine[A](
      field: String,
      natural: Option[A],
      explicit: Option[A]
  ): Either[QueryIssue, Option[A]] =
    if natural.zip(explicit).exists(_ != _) then
      Left(QueryIssue.InvalidRequest(s"conflicting $field"))
    else Right(explicit.orElse(natural))

  private def combineRanking(
      natural: Option[CollaborationMetric],
      explicit: Option[CollaborationMetric]
  ): Either[QueryIssue, Option[CollaborationMetric]] =
    combine("ranking metric", natural, explicit).flatMap { metric =>
      Either.cond(
        metric.forall(CollaborationMetrics.supportedRanking),
        metric,
        QueryIssue.Unsupported("ranking metric is unavailable on researcher metrics")
      )
    }

  private def combineLabels(
      field: String,
      natural: Vector[String],
      explicit: Vector[String]
  ): Either[QueryIssue, Vector[String]] =
    if natural.nonEmpty && explicit.nonEmpty && labelKeys(natural) != labelKeys(explicit) then
      Left(QueryIssue.InvalidRequest(s"conflicting $field"))
    else Right(if explicit.nonEmpty then explicit.distinct else natural.distinct)

  private def labelKeys(values: Vector[String]): Set[String] =
    values.map(Normalization.label).toSet

  private def combineFilters(
      first: QueryFilters,
      second: QueryFilters
  ): Either[QueryIssue, QueryFilters] =
    for
      topics <- combineLabels("topics", first.topics, second.topics)
      institutions <- combineLabels("institutions", first.institutions, second.institutions)
      venues <- combineLabels("venues", first.venues, second.venues)
    yield QueryFilters(topics, institutions, venues)

  private def mergeSeeds(
      natural: Vector[String],
      explicit: Vector[String]
  ): Either[QueryIssue, Vector[String]] =
    val seeds = if explicit.nonEmpty then explicit else natural
    val keys = seeds.map(ResearcherResolver.lookup)
    if seeds.size > QueryBounds.MaxSeeds || keys.exists(_.isLeft) || keys.distinct.size != keys.size
    then Left(QueryIssue.InvalidRequest("invalid or duplicate researcher seeds"))
    else if natural.nonEmpty && explicit.nonEmpty && natural.map(ResearcherResolver.lookup) != keys
    then Left(QueryIssue.InvalidRequest("conflicting researcher seeds"))
    else Right(seeds)

  private def parameters(
      retrieval: QueryRetrieval,
      output: QueryOutput,
      constraints: QueryConstraints,
      seeds: Vector[String],
      cohortOperations: Set[QueryOperation],
      requestedRankCount: Option[Int]
  ): Map[String, String] =
    Map(
      "plannerVersion" -> PolicyVersion,
      "researcherSeeds" -> upickle.default.write(seeds),
      "primaryCohortOperations" -> upickle.default.write(
        QueryOperation.values.toVector.filter(cohortOperations.contains).map(_.wire)
      ),
      "topics" -> upickle.default.write(constraints.topics),
      "institutions" -> upickle.default.write(constraints.institutions),
      "venues" -> upickle.default.write(constraints.venues),
      "graphLimit" -> retrieval.graphLimit.toString,
      "vectorLimit" -> retrieval.vectorLimit.toString,
      "maxPathDepth" -> retrieval.maxPathDepth.toString,
      "includeEvidence" -> output.includeEvidence.toString,
      "includeScores" -> output.includeScores.toString,
      "includeUncertainty" -> output.includeUncertainty.toString
    ) ++ requestedRankCount.map(count => "requestedRankCount" -> count.toString) ++
      constraints.comparisonWindow.toVector.flatMap(window =>
        Vector(
          "comparisonYearFrom" -> window.start.toString,
          "comparisonYearTo" -> window.end.toString
        )
      )
