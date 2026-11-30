package scholarchain.rag.runtime

import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets.UTF_8

import scholarchain.core.ids.StableIds
import scholarchain.core.model.*
import scholarchain.core.wire.Wire
import scholarchain.rag.semantic.YearWindow
import scholarchain.storage.s3.StoredObject
import software.amazon.awssdk.core.ResponseInputStream
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.{GetObjectRequest, GetObjectResponse, S3Exception}

class BoundedGraphReadersSuite extends munit.FunSuite:
  private val snapshot = "snapshot:dblp:2024"
  private val foreignSnapshot = "snapshot:dblp:2023"
  private val inputRun = "run:" + "b" * 32
  private val parameters = Map("windowStartYear" -> "2015", "windowEndYear" -> "2020")
  private val runJob = "S01-temporal-collaboration-export"
  private val runConfig = hash("bounded replay configuration")
  private def runId(attempt: Int): String =
    StableIds.runId(
      runJob,
      "fixture",
      1,
      runConfig,
      attempt,
      Vector(snapshot),
      Vector(inputRun),
      parameters
    )
  private val run = runId(1)
  private val runManifest = RunManifest(
    run,
    runJob,
    "fixture",
    1,
    runConfig,
    1,
    Vector(snapshot),
    Vector(inputRun),
    parameters
  )
  private val alpha = "researcher:sc1:" + "a" * 32
  private val beta = "researcher:sc1:" + "b" * 32
  private val gamma = "researcher:sc1:" + "c" * 32
  private val scope = GraphScope(run, "metrics-v1", YearWindow(2015, 2020))
  private val provenance = Provenance(
    SourceType.ScholarChain,
    Vector(inputRun),
    Some(snapshot),
    run,
    Some(scope.metricVersion),
    None
  )
  private val prefix = "graph/export-1/"
  private val bucket = "course-graph"
  private val base = s"s3://$bucket/$prefix"
  private val metricFile = "replay/runtime-metrics/part-00000"
  private val manifestFile = "_load-manifests.ndjson"
  private val runManifestFile = "_run-manifest.json"
  private val indexFile = "_publication-index.ndjson"

  private def metric(id: String, breadth: Long): ResearcherMetrics =
    ResearcherMetrics(
      id,
      2,
      breadth,
      breadth,
      1.0,
      2,
      Vector.empty,
      1.0,
      s"component:$alpha",
      3,
      Some(alpha),
      None,
      Some(1),
      2015,
      2020,
      provenance
    )

  private def hash(value: String): String = StoredObject.contentHash(value.getBytes(UTF_8).toVector)

  private def frozen(
      rows: Vector[ResearcherMetrics],
      expectedCount: Option[Long] = None,
      alternateUri: Option[String] = None,
      extraIndexedMetric: Boolean = false,
      otherShards: Vector[(String, String, Vector[String])] = Vector.empty,
      runRecord: Option[RunManifest] = None
  ): Map[String, String] =
    val metrics = rows.map(Wire.write(_)).mkString("", "\n", "\n")
    def declare(destination: String, uri: String, contents: String, count: Long): String =
      Wire.write(
        LoadManifest(run, destination, uri, hash(contents), count, Vector(inputRun), provenance)
      )
    val metricsManifest = declare(
      "S3",
      alternateUri.getOrElse(base + metricFile),
      metrics,
      expectedCount.getOrElse(rows.size.toLong)
    )
    val others = otherShards.map { (path, destination, records) =>
      val contents = records.mkString("", "\n", "\n")
      (declare(destination, base + path, contents, records.size.toLong), path -> contents)
    }
    val manifest = (metricsManifest +: others.map(_._1)).mkString("", "\n", "\n")
    val payloads = Map(manifestFile -> manifest, metricFile -> metrics) ++ others.map(_._2) ++
      Option.when(extraIndexedMetric)("replay/runtime-metrics/part-00001" -> metrics) ++
      runRecord.map(record => runManifestFile -> (Wire.write(record) + "\n"))
    val index = payloads.toVector
      .sortBy(_._1)
      .map { (name, contents) =>
        ujson.write(ujson.Obj("path" -> name, "sha256" -> hash(contents).stripPrefix("sha256:")))
      }
      .mkString("", "\n", "\n")
    payloads ++ Map(indexFile -> index, "_SUCCESS" -> (hash(index) + "\n"))

  private class S3Fixture(payloads: Map[String, String]) extends S3Client:
    var opened = Vector.empty[String]
    def serviceName(): String = "s3"
    def close(): Unit = ()
    override def getObject(request: GetObjectRequest): ResponseInputStream[GetObjectResponse] =
      assertEquals(request.bucket(), bucket)
      assert(request.key().startsWith(prefix))
      val key = request.key().stripPrefix(prefix)
      opened :+= key
      val bytes = payloads
        .getOrElse(
          key,
          throw S3Exception.builder().statusCode(404).message("missing").build()
        )
        .getBytes(UTF_8)
      new ResponseInputStream(
        GetObjectResponse.builder().contentLength(bytes.length.toLong).build(),
        new ByteArrayInputStream(bytes)
      )

  private def load(
      contents: Map[String, String],
      expected: Option[String] = None
  ): Either[QueryIssue, BoundedGraphReaders] =
    BoundedGraphReaders.load(
      new S3Fixture(contents),
      scope,
      base + manifestFile,
      expected.getOrElse(hash(contents(manifestFile)))
    )

  test("pinned replay serves a complete bounded breadth ranking with deterministic ties") {
    val content = frozen(Vector(metric(beta, 2), metric(gamma, 1), metric(alpha, 2)))
    val client = new S3Fixture(content)
    val readers = BoundedGraphReaders
      .load(client, scope, base + manifestFile, hash(content(manifestFile)))
      .toOption
      .get
    val selected = MetricSelection(
      scope,
      rankingMetric = Some(CollaborationMetric.DistinctCoauthorCount),
      limit = 2
    )
    val result = new CollaborationMetrics(readers.metrics).retrieve(selected).toOption.get
    assertEquals(
      result.records.map(row => row.researcherId -> row.distinctCoauthorCount),
      Vector(alpha -> 2L, beta -> 2L)
    )
    assertEquals(result.unscoredCount, Some(0L))
    assertEquals(result.sourceUris, Map(alpha -> (base + metricFile), beta -> (base + metricFile)))
    val bundle = EvidenceBuilder(EvidenceLimits(10, 16000, 500))
      .build(
        StableIds.queryId("bounded-replay-ranking"),
        provenance,
        EvidenceInputs(metrics = Vector(result))
      )
      .toOption
      .get
    val evidence = bundle.bundle.items
    assertEquals(evidence.size, 2)
    assertEquals(evidence.map(_.evidenceId).distinct.size, 2)
    assert(
      evidence.forall(
        _.sourceUri.startsWith(s"urn:scholarchain:researcher-metric:$base$metricFile:")
      )
    )
    val breadth = ClaimField.Metric(CollaborationMetric.DistinctCoauthorCount)
    val claims = ClaimVerificationAgent.catalog(bundle).map(_.proposal).filter(_.field == breadth)
    assertEquals(claims.map(_.subjects.head).toSet, Set(alpha, beta))
    val verified = ClaimVerificationAgent.verify(bundle, claims)
    assertEquals(verified.statuses, Vector.fill(2)(VerificationStatus.Verified))
    assertEquals(verified.claims.flatMap(_.evidenceIds).toSet, evidence.map(_.evidenceId).toSet)
    assertEquals(client.opened.toSet, Set(indexFile, manifestFile, "_SUCCESS", metricFile))
    assert(
      readers.metrics
        .read(selected.copy(filters = QueryFilters(topics = Vector("no index"))))
        .isLeft
    )
    assert(
      readers.metrics
        .read(selected.copy(scope = scope.copy(window = YearWindow(2016, 2020))))
        .isLeft
    )
    assert(readers.identity.find(IdentityLookup.ExactName("unknown"), 5).isLeft)
    assert(!readers.supportsPaths(scope))
    assert(readers.pathSupport.read(scope, Vector.empty, 10).isLeft)
    assert(
      readers.communities.read(CommunitySelection(scope, researcherIds = Vector(alpha))).isLeft
    )
  }

  test("rejects tampering at marker, manifest and metric shard boundaries") {
    val content = frozen(Vector(metric(alpha, 2)))
    assert(load(content - "_SUCCESS").isLeft)
    assert(load(content.updated("_SUCCESS", "\n")).isLeft)
    assert(load(content.updated(indexFile, content(indexFile) + "\n")).isLeft)
    assert(load(content, Some("sha256:" + "0" * 64)).isLeft)
    assert(load(content.updated(metricFile, content(metricFile) + "\n")).isLeft)
  }

  test("a verified load receipt cannot relabel the publication's input snapshot") {
    val content = frozen(Vector(metric(alpha, 2)), runRecord = Some(runManifest))
    val digest = hash(content(manifestFile))
    val matching = new S3Fixture(content)
    assert(
      BoundedGraphReaders.load(matching, scope, base + manifestFile, digest, Some(snapshot)).isRight
    )
    assert(matching.opened.contains(runManifestFile))

    val foreign = new S3Fixture(content)
    assertEquals(
      BoundedGraphReaders
        .load(foreign, scope, base + manifestFile, digest, Some(foreignSnapshot))
        .swap
        .toOption,
      Some(QueryIssue.InvalidData("configured snapshot is not an input of the graph export"))
    )
    assert(!foreign.opened.contains(metricFile))
  }

  test("snapshot proof requires an indexed, stable run manifest for the selected window") {
    val rows = Vector(metric(alpha, 2))
    val content = frozen(rows, runRecord = Some(runManifest))
    val altered = runManifest.copy(inputSnapshotIds = Vector(foreignSnapshot))
    val rebased = frozen(rows, runRecord = Some(altered))
    val corrupted = content.updated(runManifestFile, Wire.write(altered) + "\n")
    val unindexed = frozen(rows) + (runManifestFile -> content(runManifestFile))
    val digest = hash(content(manifestFile))
    for broken <- Vector(rebased, corrupted, unindexed) do
      assert(
        BoundedGraphReaders
          .load(new S3Fixture(broken), scope, base + manifestFile, digest, Some(foreignSnapshot))
          .isLeft
      )

    val otherRun = frozen(rows, runRecord = Some(runManifest.copy(runId = runId(2), attempt = 2)))
    assertEquals(
      BoundedGraphReaders
        .load(new S3Fixture(otherRun), scope, base + manifestFile, digest, Some(snapshot))
        .swap
        .toOption,
      Some(QueryIssue.InvalidData("graph export run manifest identifies a different run"))
    )

    val otherWindow = scope.copy(window = YearWindow(2016, 2020))
    assertEquals(
      BoundedGraphReaders
        .load(new S3Fixture(content), otherWindow, base + manifestFile, digest, Some(snapshot))
        .swap
        .toOption,
      Some(
        QueryIssue.InvalidData("graph export run manifest window differs from the approved view")
      )
    )
  }

  test("rejects duplicate, wrong-window, wrong-count and extra indexed metric shards") {
    val row = metric(alpha, 2)
    assert(load(frozen(Vector(row, row))).isLeft)
    assert(load(frozen(Vector(row.copy(windowStartYear = 2014)))).isLeft)
    assert(load(frozen(Vector(row), expectedCount = Some(2L))).isLeft)
    assert(load(frozen(Vector(row), extraIndexedMetric = true)).isLeft)
    val other = frozen(Vector(row), alternateUri = Some(s"s3://other-bucket/$prefix$metricFile"))
    assert(load(other).isLeft)
  }

  test("the export caps are 4 GiB, 512 MiB per object, 400,000 entries and 5,000,000 rows") {
    assertEquals(BoundedGraphExport.MaxExportBytes, 4L * 1024 * 1024 * 1024)
    assertEquals(BoundedGraphExport.MaxObjectBytes, 512L * 1024 * 1024)
    assertEquals(BoundedGraphExport.MaxIndexEntries, 400000)
    assertEquals(BoundedGraphExport.MaxReplayRows, 5000000L)
    assertEquals(BoundedGraphExport.LoadDeadline, java.time.Duration.ofMinutes(8))
  }

  private def replay(
      content: Map[String, String],
      byteBudget: Long,
      entryLimit: Int,
      rowLimit: Long = BoundedGraphExport.MaxReplayRows
  ): Vector[ResearcherMetrics] =
    new BoundedGraphExport(
      new S3Fixture(content),
      scope,
      base + manifestFile,
      hash(content(manifestFile)),
      byteBudget,
      entryLimit,
      rowLimit
    ).records("replay/runtime-metrics", "S3") { (row, _) =>
      BoundedGraphExport.decode[ResearcherMetrics](row)
    }.get

  private def refused(run: => Unit): String =
    intercept[BoundedGraphExport.InvalidExport](run).getMessage

  test("the byte budget admits exactly its size and refuses one byte more") {
    val content = frozen(Vector(metric(alpha, 2), metric(beta, 1)))
    val read = Vector("_SUCCESS", indexFile, manifestFile, metricFile)
    val total = read.map(content(_).getBytes(UTF_8).length).sum
    assertEquals(replay(content, total, 10).map(_.researcherId), Vector(alpha, beta))
    assertEquals(refused(replay(content, total - 1, 10)), "graph export exceeds its byte limit")
  }

  test("the index and load manifests admit exactly the entry limit and refuse one more") {
    // The index lists the manifest and the metric shard: 2 entries.
    val one = frozen(Vector(metric(alpha, 2)))
    assertEquals(replay(one, 1 << 20, 2).map(_.researcherId), Vector(alpha))
    assertEquals(
      refused(replay(one, 1 << 20, 1)),
      "invalid graph export inventory size or duplicate paths"
    )
    // Three index entries and two load manifest lines: the manifest limit is not the binding one.
    val other = ("replay/runtime-researchers/part-00000", "S3", Vector(Wire.write(metric(beta, 1))))
    val two = frozen(Vector(metric(alpha, 2)), otherShards = Vector(other))
    assertEquals(replay(two, 1 << 20, 3).map(_.researcherId), Vector(alpha))
    assertEquals(
      refused(replay(two, 1 << 20, 2)),
      "invalid graph export inventory size or duplicate paths"
    )
  }

  test("the replay row budget admits exactly its row count and refuses one more") {
    val content = frozen(Vector(metric(alpha, 2), metric(beta, 1)))
    assertEquals(replay(content, 1 << 20, 10, 2L).size, 2)
    assertEquals(
      refused(replay(content, 1 << 20, 10, 1L)),
      "invalid graph export replay shard manifest"
    )
  }

  private val communityShard = (
    "replay/dynamodb/part-00000",
    "DYNAMODB",
    Vector(
      Wire.write(CommunityMembership(alpha, alpha, 2015, 2020, provenance)),
      Wire.write(CommunitySize(alpha, 1, 2015, 2020, provenance))
    )
  )
  // A record type no reader understands: any load that opens this shard is refused.
  private val graphShard =
    ("replay/graph/part-00000", "S3", Vector("""{"recordType":"Unreplayed"}"""))

  private def metricsOnly(
      content: Map[String, String],
      expected: Option[String] = None
  ): (S3Fixture, Either[QueryIssue, BoundedGraphReaders]) =
    val client = new S3Fixture(content)
    (
      client,
      BoundedGraphReaders.load(
        client,
        scope,
        base + manifestFile,
        expected.getOrElse(hash(content(manifestFile))),
        replayScope = ReplayScope.MetricsOnly
      )
    )

  test("metrics-only replay serves metrics and identity and never opens the other shards") {
    val content = frozen(
      Vector(metric(beta, 2), metric(alpha, 1)),
      otherShards = Vector(communityShard, graphShard)
    )
    val (client, loaded) = metricsOnly(content)
    val readers = loaded.toOption.get
    assertEquals(readers.replayScope, ReplayScope.MetricsOnly)
    assertEquals(client.opened.toSet, Set("_SUCCESS", indexFile, manifestFile, metricFile))
    val ranked =
      MetricSelection(scope, rankingMetric = Some(CollaborationMetric.DistinctCoauthorCount))
    assertEquals(
      new CollaborationMetrics(readers.metrics).retrieve(ranked).toOption.get.records.size,
      2
    )
    assertEquals(
      readers.identity.find(IdentityLookup.ExactName("alex"), 5).swap.toOption.map(_.getClass),
      Some(classOf[QueryIssue.Unsupported])
    )
  }

  test("metrics-only replay reports community and path support as not replayed") {
    val content = frozen(
      Vector(metric(alpha, 2)),
      otherShards = Vector(communityShard, graphShard)
    )
    val readers = metricsOnly(content)._2.toOption.get
    assertEquals(
      readers.communities.read(CommunitySelection(scope, researcherIds = Vector(alpha))),
      Left(QueryIssue.Unsupported("community replay was not loaded (metrics-only replay scope)"))
    )
    assertEquals(
      readers.pathSupport.read(scope, Vector.empty, 10),
      Left(QueryIssue.Unsupported("path support was not loaded (metrics-only replay scope)"))
    )
    assert(!readers.supportsPaths(scope))
    // Without any community or graph shard the answer is the same refusal, never an empty success.
    val bare = metricsOnly(frozen(Vector(metric(alpha, 2))))._2.toOption.get
    assert(
      bare.communities
        .read(CommunitySelection(scope, researcherIds = Vector(alpha)))
        .swap
        .toOption
        .exists(_.isInstanceOf[QueryIssue.Unsupported])
    )
  }

  test("metrics-only replay still verifies the index, manifest and metric shard") {
    val content = frozen(Vector(metric(alpha, 2)), otherShards = Vector(graphShard))
    assert(metricsOnly(content - "_SUCCESS")._2.isLeft)
    assert(metricsOnly(content.updated(metricFile, content(metricFile) + "\n"))._2.isLeft)
    assert(metricsOnly(content, Some("sha256:" + "0" * 64))._2.isLeft)
    assert(metricsOnly(frozen(Vector(metric(alpha, 2), metric(alpha, 2))))._2.isLeft)
  }

  test("full replay is the default and still opens and validates the other shards") {
    val content = frozen(Vector(metric(alpha, 2)), otherShards = Vector(graphShard))
    assert(load(content).isLeft)
    val withCommunities = frozen(Vector(metric(alpha, 2)), otherShards = Vector(communityShard))
    val client = new S3Fixture(withCommunities)
    val readers = BoundedGraphReaders
      .load(client, scope, base + manifestFile, hash(withCommunities(manifestFile)))
      .toOption
      .get
    assertEquals(readers.replayScope, ReplayScope.Full)
    assert(client.opened.contains("replay/dynamodb/part-00000"))
    assert(
      readers.communities.read(CommunitySelection(scope, researcherIds = Vector(alpha))).isRight
    )
  }

  test("canonical identity records resolve exactly and preserve ambiguity") {
    def researcher(id: String) = CanonicalResearcher(
      id,
      "Alex Kim",
      "alex kim",
      None,
      Vector.empty,
      Vector.empty,
      Vector.empty,
      Vector.empty,
      provenance.copy(runId = inputRun, policyVersion = Some("identity-v1"))
    )
    val identity = (
      "replay/runtime-researchers/part-00000",
      "S3",
      Vector(researcher(alpha), researcher(beta)).map(Wire.write(_))
    )
    val readers =
      load(frozen(Vector(metric(alpha, 2)), otherShards = Vector(identity))).toOption.get
    val result =
      new ResearcherResolver(readers.identity).resolve(Vector("Alex Kim", alpha)).toOption.get
    assertEquals(
      result.seeds.map(_.status),
      Vector(IdentityStatus.Ambiguous, IdentityStatus.Resolved)
    )
    assertEquals(result.seeds.head.candidates.map(_.researcher.researcherId), Vector(alpha, beta))
  }

  test("community replay is scoped to the approved version rather than interpreting absence") {
    def communities(policy: String) =
      val source = provenance.copy(policyVersion = Some(policy))
      (
        "replay/dynamodb/part-00000",
        "DYNAMODB",
        Vector(
          Wire.write(CommunityMembership(alpha, alpha, 2015, 2020, source)),
          Wire.write(CommunitySize(alpha, 1, 2015, 2020, source))
        )
      )
    def reader(policy: String) = load(
      frozen(Vector(metric(alpha, 2)), otherShards = Vector(communities(policy)))
    ).toOption.get.communities
    val selection = CommunitySelection(scope, researcherIds = Vector(alpha))
    val result = new CommunityAnalyst(reader(scope.metricVersion)).retrieve(selection).toOption.get
    assertEquals(result.records.memberships.map(_.researcherId), Vector(alpha))
    assertEquals(result.records.sizes.map(_.memberCount), Vector(1L))
    new CommunityAnalyst(reader("reciprocal-strongest-influence-v1")).retrieve(selection) match
      case Left(QueryIssue.Unsupported(_)) => ()
      case result => fail(s"unexpected cross-policy community result: $result")
  }
