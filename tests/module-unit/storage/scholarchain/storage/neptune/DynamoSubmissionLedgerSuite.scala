package scholarchain.storage.neptune

import java.lang.reflect.Proxy
import java.nio.file.{Files, Path}
import java.util.concurrent.{Callable, CountDownLatch, Executors, TimeUnit}
import scala.collection.mutable
import munit.FunSuite
import scholarchain.core.model.LoadManifest
import scholarchain.core.wire.Wire
import scholarchain.storage.dynamodb.{DynamoPort, DynamoStore, StoredItem, TableKey}
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.neptunedata.model.StartLoaderJobResponse

class DynamoSubmissionLedgerSuite extends FunSuite:
  private val manifest = Wire
    .readValidated[LoadManifest](
      Files.readString(Path.of("tests/module-unit/core/resources/export-v1/LoadManifest.v1.json"))
    )
    .toOption
    .get
    .copy(recordCount = 0)

  private val graph = GraphBatch(Vector.empty, Vector.empty, Vector.empty, Vector.empty)
  private val config = LoaderConfig("role", "us-east-2")

  private def ledger(port: DynamoPort): SubmissionLedger =
    new DynamoSubmissionLedger(new DynamoStore(port))

  private def coordinator(port: DynamoPort, submit: () => StartLoaderJobResponse): LoadCoordinator =
    val client = Proxy
      .newProxyInstance(
        getClass.getClassLoader,
        Array(classOf[NeptunedataClient]),
        (_, method, _) =>
          assertEquals(method.getName, "startLoaderJob")
          submit()
      )
      .asInstanceOf[NeptunedataClient]
    val artifact = new ArtifactVerifier:
      def verify(expected: LoadManifest): VerifiedArtifact =
        VerifiedArtifact(manifest.artifactUri, manifest.contentHash, 0, graph)
    new LoadCoordinator(new NeptuneAdapter(client), artifact, ledger(port))

  private val successful = StartLoaderJobResponse
    .builder()
    .payload(java.util.Map.of("loadId", "loader-job-01"))
    .build()

  test("one concurrent process acquires the claim and a restart preserves the submitted job") {
    val port = new MemoryPort
    val start = new CountDownLatch(1)
    val pool = Executors.newFixedThreadPool(2)
    try
      val tasks = Vector.fill(2)(pool.submit(new Callable[Claim]:
        override def call(): Claim =
          assert(start.await(5, TimeUnit.SECONDS))
          ledger(port).claim(manifest)))
      start.countDown()
      val claims = tasks.map(_.get(5, TimeUnit.SECONDS))
      assertEquals(claims.count(_ == Claim.Acquired), 1)
      assertEquals(claims.count(_ == Claim.InProgress), 1)
    finally pool.shutdownNow()

    ledger(port).submitted(manifest, Map("loadId" -> "loader-job-01"))
    ledger(port).submitted(manifest, Map("loadId" -> "loader-job-01"))
    ledger(port).unknown(manifest)
    assertEquals(ledger(port).claim(manifest), Claim.Submitted)
    intercept[IllegalStateException] {
      ledger(port).submitted(manifest, Map("loadId" -> "another-job"))
    }
  }

  test("an already claimed URI cannot switch to another manifest") {
    val port = new MemoryPort
    val changed = manifest.copy(contentHash = "sha256:" + "0" * 64)
    assertEquals(ledger(port).claim(manifest), Claim.Acquired)
    assertEquals(ledger(port).claim(changed), Claim.Conflict)
    intercept[IllegalStateException] {
      ledger(port).submitted(changed, Map("loadId" -> "wrong-manifest"))
    }
    assertEquals(ledger(port).claim(manifest), Claim.InProgress)
  }

  test("one caller reacquires a known-unsent claim and the old receipt cannot settle it") {
    val port = new MemoryPort
    val original = ledger(port).reserve(manifest).toOption.get
    original.releaseUnsent()
    val changed = manifest.copy(contentHash = "sha256:" + "0" * 64)
    assertEquals(ledger(port).claim(changed), Claim.Conflict)

    val start = new CountDownLatch(1)
    val pool = Executors.newFixedThreadPool(2)
    try
      val tasks = Vector.fill(2)(pool.submit(new Callable[Either[Claim, SubmissionAttempt]]:
        override def call(): Either[Claim, SubmissionAttempt] =
          assert(start.await(5, TimeUnit.SECONDS))
          ledger(port).reserve(manifest)))
      start.countDown()
      val reservations = tasks.map(_.get(5, TimeUnit.SECONDS))
      assertEquals(reservations.flatMap(_.left.toOption), Vector(Claim.InProgress))
      val current = reservations.flatMap(_.toOption).head
      intercept[IllegalStateException](original.releaseUnsent())
      intercept[IllegalStateException](original.unknown())
      current.submitted(Map("loadId" -> "loader-job-02"))
      assertEquals(ledger(port).claim(manifest), Claim.Submitted)
    finally pool.shutdownNow()
  }

  test("an uncertain Neptune submission survives restart without another request") {
    val port = new MemoryPort
    var calls = 0
    val lostReply = () =>
      calls += 1
      throw new IllegalStateException("Neptune acknowledgement lost")

    assertEquals(
      coordinator(port, lostReply).submit(manifest, graph, config),
      SubmitOutcome.Unknown
    )
    assertEquals(
      coordinator(port, lostReply).submit(manifest, graph, config),
      SubmitOutcome.Unknown
    )
    assertEquals(calls, 1)
    intercept[IllegalStateException] {
      ledger(port).submitted(manifest, Map("loadId" -> "unconfirmed"))
    }
  }

  test("a committed Dynamo claim with a lost reply never authorizes Neptune submission") {
    val port = new MemoryPort
    port.loseClaimReply = true
    var calls = 0
    val submit = () =>
      calls += 1
      successful

    intercept[IllegalStateException](coordinator(port, submit).submit(manifest, graph, config))
    assertEquals(
      coordinator(port, submit).submit(manifest, graph, config),
      SubmitOutcome.InProgress
    )
    assertEquals(calls, 0)
  }

  test("a committed success receipt with a lost reply cannot be downgraded") {
    val port = new MemoryPort
    port.loseReceiptReply = true
    var calls = 0
    val submit = () =>
      calls += 1
      successful

    assertEquals(coordinator(port, submit).submit(manifest, graph, config), SubmitOutcome.Unknown)
    assertEquals(
      coordinator(port, submit).submit(manifest, graph, config),
      SubmitOutcome.AlreadySubmitted
    )
    assertEquals(calls, 1)
  }

  test("missing or corrupt durable state never permits settlement or another submission") {
    val port = new MemoryPort
    intercept[IllegalStateException](ledger(port).unknown(manifest))
    assertEquals(ledger(port).claim(manifest), Claim.Acquired)
    port.corruptClaimRevision()
    var calls = 0
    val submit = () =>
      calls += 1
      successful
    intercept[IllegalStateException](coordinator(port, submit).submit(manifest, graph, config))
    assertEquals(calls, 0)
  }

  private final class MemoryPort extends DynamoPort:
    private val rows = mutable.Map.empty[TableKey, StoredItem]
    var loseClaimReply = false
    var loseReceiptReply = false

    def get(key: TableKey): Option[StoredItem] = synchronized { rows.get(key) }

    def putIfAbsent(item: StoredItem): Boolean = synchronized {
      if rows.contains(item.key) then false
      else
        rows.update(item.key, item)
        if loseClaimReply then throw new IllegalStateException("claim acknowledgement lost")
        true
    }

    def putIfRevision(item: StoredItem, revision: Long): Boolean = synchronized {
      if !rows.get(item.key).exists(_.revision == revision) then false
      else
        rows.update(item.key, item)
        if loseReceiptReply then throw new IllegalStateException("receipt acknowledgement lost")
        true
    }

    def corruptClaimRevision(): Unit = synchronized {
      val claim = rows.values.head
      rows.update(claim.key, claim.copy(revision = 2))
    }
