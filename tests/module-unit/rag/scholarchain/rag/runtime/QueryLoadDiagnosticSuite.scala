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

/** P15-T67: the startup-load diagnostic prints the discarded QueryIssue and its first failing step,
  * using a fake S3 and no AWS.
  */
class QueryLoadDiagnosticSuite extends munit.FunSuite:
  private val snapshot = "snapshot:dblp:2024"
  private val inputRun = "run:" + "b" * 32
  private val parameters = Map("windowStartYear" -> "2015", "windowEndYear" -> "2020")
  private val job = "S01-temporal-collaboration-export"
  private val config = hash("diagnostic configuration")
  private val run =
    StableIds.runId(job, "fixture", 1, config, 1, Vector(snapshot), Vector(inputRun), parameters)
  private val runManifest =
    RunManifest(run, job, "fixture", 1, config, 1, Vector(snapshot), Vector(inputRun), parameters)
  private val alpha = "researcher:sc1:" + "a" * 32
  private val view = GraphScope(run, "metrics-v1", YearWindow(2015, 2020))
  private val provenance =
    Provenance(
      SourceType.ScholarChain,
      Vector(inputRun),
      Some(snapshot),
      run,
      Some("metrics-v1"),
      None
    )
  private val bucket = "course-graph"
  private val prefix = "graph/export-1/"
  private val manifestUri = s"s3://$bucket/${prefix}_load-manifests.ndjson"
  private val metricFile = "replay/runtime-metrics/part-00000"

  private def hash(value: String): String = StoredObject.contentHash(value.getBytes(UTF_8).toVector)

  private val payloads: Map[String, String] =
    val metric = ResearcherMetrics(
      alpha,
      2,
      2,
      2,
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
    val metrics = Wire.write(metric) + "\n"
    val manifest = Wire.write(
      LoadManifest(
        run,
        "S3",
        s"s3://$bucket/$prefix$metricFile",
        hash(metrics),
        1,
        Vector(inputRun),
        provenance
      )
    ) + "\n"
    val files = Map(
      "_load-manifests.ndjson" -> manifest,
      metricFile -> metrics,
      "_run-manifest.json" -> (Wire.write(runManifest) + "\n")
    )
    val index = files.toVector
      .sortBy(_._1)
      .map((path, body) =>
        ujson.write(ujson.Obj("path" -> path, "sha256" -> hash(body).stripPrefix("sha256:")))
      )
      .mkString("", "\n", "\n")
    files ++ Map("_publication-index.ndjson" -> index, "_SUCCESS" -> (hash(index) + "\n"))

  private class FakeS3(files: Map[String, String]) extends S3Client:
    def serviceName(): String = "s3"
    def close(): Unit = ()
    override def getObject(request: GetObjectRequest): ResponseInputStream[GetObjectResponse] =
      val key = request.key().stripPrefix(prefix)
      val bytes = files
        .getOrElse(
          key,
          throw S3Exception.builder().statusCode(404).message(s"missing $key").build()
        )
        .getBytes(UTF_8)
      new ResponseInputStream(
        GetObjectResponse.builder().contentLength(bytes.length.toLong).build(),
        new ByteArrayInputStream(bytes)
      )

  private def args(sha: String, snapshotId: String = snapshot): Vector[String] =
    Vector(
      s"run=$run",
      "metric=metrics-v1",
      "from=2015",
      "to=2020",
      s"snapshot=$snapshotId",
      s"uri=$manifestUri",
      s"sha=$sha"
    )

  private def diagnose(files: Map[String, String], arguments: Vector[String]): (Boolean, String) =
    val lines = Vector.newBuilder[String]
    val inputs = QueryLoadDiagnostic.parse(arguments).fold(error => fail(error), identity)
    val loaded = QueryLoadDiagnostic.run(new FakeS3(files), inputs, lines += _)
    (loaded, lines.result().mkString("\n"))

  private val digest = hash(payloads("_load-manifests.ndjson"))

  test("defaults to metrics-only and accepts the bare hex digest the work order gives") {
    val inputs = QueryLoadDiagnostic.parse(args(digest.stripPrefix("sha256:"))).toOption.get
    assertEquals(inputs.replayScope, ReplayScope.MetricsOnly)
    assertEquals(inputs.manifestSha256, digest)
    assertEquals(inputs.view, view)
  }

  test("refuses missing, unknown and malformed arguments instead of guessing") {
    assert(QueryLoadDiagnostic.parse(args(digest).dropRight(1)).left.exists(_.contains("sha")))
    assert(QueryLoadDiagnostic.parse(args(digest) :+ "tenant=x").left.exists(_.contains("tenant")))
    assert(QueryLoadDiagnostic.parse(args(digest) :+ "scope=paths").isLeft)
    assert(QueryLoadDiagnostic.parse(args(digest) :+ "loose").isLeft)
  }

  test("prints LOADED for a valid export") {
    val (loaded, output) = diagnose(payloads, args(digest))
    assert(loaded, output)
    assert(output.contains("LOADED replayScope=MetricsOnly"), output)
  }

  test("prints the full QueryIssue and the snapshot step for a foreign snapshot") {
    val (loaded, output) = diagnose(payloads, args(digest, "snapshot:dblp:2023"))
    assert(!loaded)
    assert(
      output.contains(
        "FAILED QueryIssue: InvalidData(configured snapshot is not an input of the graph export)"
      ),
      output
    )
    assert(output.contains("probe ok: _SUCCESS"), output)
    assert(output.contains("probe FAILED at: _run-manifest.json"), output)
  }

  test("names the S3 error behind an Unavailable issue") {
    val (loaded, output) = diagnose(payloads - "_publication-index.ndjson", args(digest))
    assert(!loaded)
    assert(
      output.contains("FAILED QueryIssue: Unavailable(approved graph export could not be read)"),
      output
    )
    assert(output.contains("probe FAILED at: _SUCCESS"), output)
    assert(output.contains("missing _publication-index.ndjson"), output)
    assert(output.contains("status=404"), output)
  }

  test("a wrong manifest digest fails at the manifest checksum, same as full scope") {
    val wrong = "sha256:" + "0" * 64
    val (loaded, output) = diagnose(payloads, args(wrong))
    assert(!loaded)
    assert(output.contains("InvalidData(graph export manifest checksum mismatch)"), output)
    val (_, full) = diagnose(payloads, args(wrong) :+ "scope=full")
    assert(full.contains("InvalidData(graph export manifest checksum mismatch)"), full)
  }

  test("client timeout defaults to production's 3000 ms and can be raised for the comparison") {
    assertEquals(QueryLoadDiagnostic.parse(args(digest)).toOption.get.clientTimeoutMs, 3000L)
    val raised = QueryLoadDiagnostic.parse(args(digest) :+ "clientTimeoutMs=180000").toOption.get
    assertEquals(raised.clientTimeoutMs, 180000L)
    assert(QueryLoadDiagnostic.parse(args(digest) :+ "clientTimeoutMs=50").isLeft)
    val settings = QueryLoadDiagnostic.clientSettings(180000)
    assertEquals(settings.apiCallTimeout().get(), java.time.Duration.ofMillis(180000))
  }
