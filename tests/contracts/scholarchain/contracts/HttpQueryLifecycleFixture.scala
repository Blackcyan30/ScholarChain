package scholarchain.contracts

import java.time.Instant
import java.util.concurrent.{ConcurrentLinkedQueue, CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.AtomicInteger

import scala.collection.concurrent.TrieMap
import scala.jdk.CollectionConverters.*

import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.services.http.{ApiError, Authorization, Caller, RouteAccess}
import scholarchain.services.query.{QueryExecutionInput, QueryExecutionResult}
import scholarchain.services.read.*
import scholarchain.storage.dynamodb.{DynamoPort, StoredItem, TableKey}

private[contracts] object HttpQueryLifecycleFixture {
  val owner = Caller("fixture-alice", "fixture-campus")
  val otherSubject = Caller("fixture-bob", owner.tenant)
  val otherTenant = Caller(owner.subject, "fixture-external")
  val ownerCredential = "Test fixture-owner-canary"
  val otherSubjectCredential = "Test fixture-subject-canary"
  val otherTenantCredential = "Test fixture-tenant-canary"
  val forbiddenCredential = "Test fixture-forbidden-canary"

  val auth: Authorization = new Authorization {
    override val challenge: String = "Test"

    override def authorize(credentials: String, route: RouteAccess): Either[ApiError, Caller] =
      credentials match {
        case `ownerCredential`        => Right(owner)
        case `otherSubjectCredential` => Right(otherSubject)
        case `otherTenantCredential`  => Right(otherTenant)
        case `forbiddenCredential`    => Left(ApiError.Forbidden)
        case _                        => Left(ApiError.Unauthorized)
      }
  }

  val runId = "run:535233386a6df95447b5b963f725c981"
  val snapshot = "snapshot:dblp:2024-06-01"
  val policyVersion = "fixture-path-v1"
  val promptVersion = "fixture-coauthors-v1"
  val modelVersion = "fixture-model-v1"
  val templateId = "fixture-direct-coauthors-v1"
  val coauthored = ContractSupport.wireEnum(EdgeClass.values, "COAUTHORED_WITH")
  private val graphPath = ContractSupport.wireEnum(EvidenceType.values, "GRAPH_PATH")
  private val derivedSource = ContractSupport.wireEnum(SourceType.values, "SCHOLARCHAIN")
  private val verified = ContractSupport.wireEnum(VerificationStatus.values, "VERIFIED")
  private val operations = Vector("RESOLVE_RESEARCHER", "DIRECT_COAUTHORS").map(
    ContractSupport.wireEnum(QueryOperation.values, _)
  )

  private def researcherId(openAlexId: String): String =
    StableIds.Anchor.openAlexAuthor(openAlexId).flatMap(StableIds.scholarChainResearcherId) match {
      case Right(id)   => id
      case Left(error) => throw new AssertionError(s"bad fabricated researcher: $error")
    }

  val leadName = "Inés Valdés"
  val leadId = researcherId("A90001")
  val unknownQueryId = StableIds.queryId("missing-query-fixture")
  val unknownEvidenceId = "evidence:b656d4458e32cb970b7aa6289ee1bb7a"
  val unknownNodeId = researcherId("A99999")

  final case class JointWork(authorId: String, author: String, year: Int, recordId: String) {
    val workId = s"work:dblp:$recordId"
    val path = Vector(leadId, workId, authorId)
    val claimText = s"$leadName coauthored with $author in $year."
    val support: EvidenceItem = {
      val uri = s"urn:scholarchain:graph:$recordId"
      EvidenceItem(
        StableIds.evidenceId(graphPath, None, uri, None, Some(path)),
        graphPath,
        None,
        Vector(leadId, authorId),
        uri,
        None,
        Some(path),
        1.0,
        None,
        Provenance(
          SourceType.Dblp,
          Vector(recordId),
          Some(snapshot),
          runId,
          Some(policyVersion),
          None
        )
      )
    }
  }

  val works = Vector(
    JointWork(researcherId("A90002"), "Elena Müller", 2021, "conf/fixture/ValdesM21"),
    JointWork(researcherId("A90003"), "Søren Xu", 2023, "conf/fixture/ValdesX23")
  )

  private def derived(recordIds: Vector[String]): Provenance =
    Provenance(
      derivedSource,
      recordIds,
      None,
      runId,
      Some(policyVersion),
      Some(promptVersion)
    )

  val leadNode =
    GraphNode(leadId, NodeClass.Researcher, leadName, Map.empty, derived(Vector(leadId)))

  def coauthorNode(work: JointWork): GraphNode =
    GraphNode(
      work.authorId,
      NodeClass.Researcher,
      work.author,
      Map.empty,
      work.support.provenance
    )

  private def facts(input: QueryExecutionInput): AuditedQueryResult = {
    val queryId = input.queryId
    val provenance = derived(Vector(queryId))
    val evidence = works.map(_.support)
    val evidenceIds = evidence.map(_.evidenceId)
    val claims = works.zipWithIndex.map { case (work, ordinal) =>
      val citation = Vector(work.support.evidenceId)
      AnswerClaim(
        StableIds.claimId(queryId, ordinal, work.claimText),
        work.claimText,
        citation,
        verified,
        None,
        derived(citation)
      )
    }
    val summary = s"$leadName coauthored with " + works
      .map(work => s"${work.author} in ${work.year}")
      .mkString(" and ") + "."
    val answer = AnswerResponse(queryId, summary, claims, evidenceIds, false, None, provenance)
    val bundle =
      EvidenceBundle(
        StableIds.evidenceBundleId(queryId, evidenceIds),
        queryId,
        evidence,
        provenance
      )
    val plan = QueryPlan(
      queryId,
      input.request.question,
      operations,
      Vector(leadId),
      None,
      input.request.constraints.yearFrom,
      input.request.constraints.yearTo,
      Map("graphLimit" -> input.request.retrieval.graphLimit.toString),
      provenance
    )
    val audit = QueryAudit(
      plan = plan,
      stages =
        Vector(AuditStage("graph", 7, retries = 1), AuditStage("verification", 3, cacheHits = 1)),
      queryTemplateIds = Vector(templateId),
      scoreComponents = Vector(AuditScore("graph", 1.0, 1.0)),
      promptVersions = Map("answer" -> promptVersion),
      modelVersions = Map("answer" -> modelVersion),
      metadataFilters = Vector(
        plan.windowStartYear.map(year => "windowStartYear" -> year.toString),
        plan.windowEndYear.map(year => "windowEndYear" -> year.toString)
      ).flatten.toMap
    )
    AuditedQueryResult(QueryExecutionResult(answer, Vector.empty), bundle, audit)
  }

  final class FixtureExecution(
      gate: Option[ExecutionGate] = None,
      failure: Option[ApiError] = None
  ) extends AuditedQueryExecution {
    val calls = new AtomicInteger

    override def execute(input: QueryExecutionInput): Either[ApiError, AuditedQueryResult] = {
      calls.incrementAndGet()
      failure match {
        case Some(error) => Left(error)
        case None        =>
          gate.fold[Either[ApiError, Unit]](Right(()))(_.awaitRelease(input.deadline)).map { _ =>
            facts(input)
          }
      }
    }
  }

  def coauthorEdge(work: JointWork): GraphEdge = {
    val (fromId, toId) = StableIds.canonicalPair(leadId, work.authorId)
    val provenance = derived(Vector(work.workId))
    val edgeId =
      StableIds.graphEdgeId(coauthored, fromId, toId, policyVersion, provenance.sourceRecordIds)
    val coauthorId = StableIds.coauthorEdgeId(fromId, toId, 2021, 2023, policyVersion)
    GraphEdge(
      edgeId,
      fromId,
      coauthored,
      toId,
      Map(
        "coauthorEdgeId" -> coauthorId,
        "jointPublicationCount" -> "1",
        "firstCollaborationYear" -> work.year.toString,
        "lastCollaborationYear" -> work.year.toString,
        "windowStartYear" -> "2021",
        "windowEndYear" -> "2023"
      ),
      provenance
    )
  }

  val backendCursor = "fixture-backend-second-page"

  final class FixtureGraph extends GraphReader {
    private val observedPages = new ConcurrentLinkedQueue[(GraphNeighborhood, GraphReadContext)]()
    def pageCalls: Vector[(GraphNeighborhood, GraphReadContext)] =
      observedPages.iterator.asScala.toVector

    override def node(id: String, context: GraphReadContext): Either[ApiError, Option[GraphNode]] =
      Right(Option.when(id == leadId && context.request.caller == owner)(leadNode))

    override def neighbors(
        input: GraphNeighborhood,
        context: GraphReadContext
    ): Either[ApiError, Option[GraphPage]] = {
      observedPages.add((input, context))
      if (input.nodeId != leadId || context.request.caller != owner) Right(None)
      else {
        val offset = if (input.cursor.contains(backendCursor)) 1 else 0
        val page = works.drop(offset).take(input.limit)
        val next = Option.when(offset + page.size < works.size)(backendCursor)
        Right(
          Some(
            GraphPage(
              page.map(work => GraphNeighbor(coauthorNode(work), Vector(coauthorEdge(work)))),
              next
            )
          )
        )
      }
    }
  }

  final class MemoryDynamo extends DynamoPort {
    private val rows = TrieMap.empty[TableKey, StoredItem]

    override def get(key: TableKey): Option[StoredItem] = rows.get(key)

    override def putIfAbsent(item: StoredItem): Boolean =
      rows.putIfAbsent(item.key, item).isEmpty

    override def putIfRevision(item: StoredItem, expected: Long): Boolean =
      rows
        .get(item.key)
        .exists(prior => prior.revision == expected && rows.replace(item.key, prior, item))
  }

  final class ExecutionGate(honorDeadline: Boolean = true) {
    val entered = new CountDownLatch(1)
    val release = new CountDownLatch(1)

    def awaitRelease(deadline: Instant): Either[ApiError, Unit] = {
      entered.countDown()
      val maxWait = TimeUnit.SECONDS.toNanos(8)
      val waitNanos =
        if (honorDeadline)
          java.time.Duration.between(Instant.now(), deadline).toNanos.max(0L).min(maxWait)
        else maxWait
      Either.cond(
        release.await(waitNanos, TimeUnit.NANOSECONDS),
        (),
        ApiError.Timeout
      )
    }
  }
}
