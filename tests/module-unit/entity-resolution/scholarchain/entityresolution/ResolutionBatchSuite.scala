package scholarchain.entityresolution

import java.nio.file.Files
import scala.jdk.CollectionConverters.*
import scala.util.Using
import munit.FunSuite
import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.*
import scholarchain.core.wire.Wire

class ResolutionBatchSuite extends FunSuite:
  import BatchFixtures.*

  test("the CLI publishes decisions for two works and a single candidate") {
    val root = Files.createTempDirectory("resolution-small-batch")
    val works = root.resolve("works.jsonl")
    val candidates = root.resolve("candidates.jsonl")
    val output = root.resolve("output")
    try
      Files.write(works, Vector(Wire.write(first), Wire.write(second)).asJava)
      Files.write(candidates, Vector(Wire.write(pair(first, second))).asJava)
      ResolutionBatchMain.main(
        Array(
          output.toString,
          "review",
          "review-v1",
          "0.85",
          "0.55",
          "0.55",
          "0.8",
          "2026-11-22T15:13:00Z",
          works.toString,
          "-",
          candidates.toString
        )
      )
      val names = Vector("accepted", "rejected", "unresolved", "conflict")
      assert(names.forall(n => Files.isRegularFile(output.resolve(s"$n.jsonl"))))
      assertEquals(Files.readAllLines(output.resolve("unresolved.jsonl")).size, 1)
      assertEquals(Files.readAllLines(output.resolve("review-queue.jsonl")).size, 1)
      val goldOutput = root.resolve("gold.jsonl")
      intercept[IllegalArgumentException](
        GoldCandidatesMain.main(
          Array(goldOutput.toString, works.toString, candidates.toString)
        )
      )
      assert(!Files.exists(goldOutput))
      assert(Files.isRegularFile(output.resolve("unresolved.jsonl")))
    finally
      Using.resource(Files.walk(root))(_.iterator().asScala.toVector.reverse.foreach(Files.delete))
  }

  test("local input records track a completed shared upstream manifest") {
    val root = Files.createTempDirectory("resolution-input")
    val partition = Files.createDirectory(root.resolve("index"))
    val manifestFile = root.resolve("_run-manifest.json")
    val marker = root.resolve("_SUCCESS")
    val digest = IdHash.textHash("configuration")
    val job = "J03-exact-identifier-index"
    val manifest = RunManifest(
      StableIds.runId(job, "test", 1, digest, 1, Vector.empty, Vector(inputRun), Map.empty),
      job,
      "test",
      1,
      digest,
      1,
      Vector.empty,
      Vector(inputRun),
      Map.empty
    )
    try
      Files.writeString(manifestFile, Wire.write(manifest))
      intercept[IllegalArgumentException](LocalRecords.upstreamManifest(partition))
      Files.createFile(marker)
      assertEquals(LocalRecords.upstreamManifest(partition), Some(manifest))
    finally
      Files.deleteIfExists(marker)
      Files.deleteIfExists(manifestFile)
      Files.deleteIfExists(partition)
      Files.deleteIfExists(root)
  }

  test("emits all four outcomes, coalesces multiple blocks and queues unresolved and conflict") {
    val other = work("different", "Unrelated paper", "Sam North")
    val same = work("exact", first.title, "Aida Lee")
    val conflictLeft = work("conflict-a", "Shared title", "Aida Lee", Some("10.1234/one"))
    val conflictRight = work("conflict-b", "Shared title", "Aida Lee", Some("10.1234/two"))
    val works = Vector(first, second, other, same, conflictLeft, conflictRight)
    val candidates = Vector(
      pair(first, second),
      pair(first, second, "different-block"),
      pair(first, other),
      pair(first, same),
      pair(conflictLeft, conflictRight)
    )
    val batch = ResolutionBatch.run(policy, run, works, candidates).fold(fail(_), identity)
    assertEquals(batch.predictions.map(_.decision.decision).toSet, MatchOutcome.values.toSet)
    assertEquals(batch.predictions.size, 4)
    assertEquals(batch.reviewQueue.size, 2)
    assertEquals(
      batch.reviewQueue.map(_.decision.decision).toSet,
      Set(MatchOutcome.Unresolved, MatchOutcome.Conflict)
    )
    batch.predictions.foreach { p =>
      assertEquals(Wire.readValidated[MatchDecision](Wire.write(p.decision)), Right(p.decision))
    }
    assertEquals(ResolutionBatch.run(policy, run, works.reverse, candidates.reverse), Right(batch))
  }

  test("source bindings are required before any scoring or adjudication") {
    val candidate = pair(first, second)
    assert(ResolutionBatch.run(policy, run, Vector(first), Vector(candidate)).isLeft)
    assert(
      ResolutionBatch
        .run(policy, run, Vector(first, second, second.copy(title = "bad")), Vector(candidate))
        .isLeft
    )
  }

  test("a model port needs explicit enablement and cannot affect an exact conflict") {
    val candidate = pair(first, second)
    val port: AdjudicationPort =
      (_, _) => Right(reply(AdjudicationRequest.from(candidate, ambiguous, evidence)))
    val adjudicator =
      Adjudicator(AdjudicationPrompt.bundled, "test-model", port, AdjudicationCache.inMemory())
    val sources = Vector(first, second)
    val disabled = ResolutionBatch
      .run(policy, run, sources, Vector(candidate), adjudicator = Some(adjudicator))
      .toOption
      .get
    assertEquals(disabled.predictions.head.decision.decision, MatchOutcome.Unresolved)
    val enabled = ResolutionBatch
      .run(
        policy,
        run,
        sources,
        Vector(candidate),
        adjudicator = Some(adjudicator),
        adjudicationEnabled = true
      )
      .toOption
      .get
    assertEquals(enabled.predictions.head.path, PredictionPath.LlmAdjudicated)
    assertEquals(enabled.predictions.head.decision.decision, MatchOutcome.Accepted)
    assert(
      ResolutionBatch
        .run(policy, run, sources, Vector(candidate), adjudicationEnabled = true)
        .isLeft
    )

    val conflictSources =
      Vector(first.copy(doi = Some("10.1234/a")), second.copy(doi = Some("10.1234/b")))
    val conflict = ResolutionBatch
      .run(
        policy,
        run,
        conflictSources,
        Vector(candidate),
        adjudicator = Some(adjudicator),
        adjudicationEnabled = true
      )
      .toOption
      .get
    assertEquals(conflict.predictions.head.decision.decision, MatchOutcome.Conflict)
    assertEquals(conflict.predictions.head.decision.modelId, None)
  }

  test("candidate cohort has distinct, source-bound unlabeled rows in both kinds") {
    val works = Vector.tabulate(16)(n => work(s"cohort-$n", s"Source title $n", s"Author $n"))
    val prior = pair(works(0), works(1))
    val gold = GoldCandidates.select(works, Vector(prior), 100).fold(fail(_), identity)
    assertEquals(gold.size, 200)
    assertEquals(gold.map(_.pair).distinct.size, 200)
    assertEquals(
      gold.groupBy(_.pair.kind).view.mapValues(_.size).toMap,
      Map(CandidateKind.Work -> 100, CandidateKind.Researcher -> 100)
    )
    assertEquals(gold.count(_.selection == GoldSelection.PipelineCandidate), 1)
    assert(
      gold.forall(row =>
        row.json("label") == ujson.Null && row.left.nativeId.nonEmpty &&
          row.right.nativeId.nonEmpty && row.left.runId == inputRun && row.right.runId == inputRun
      )
    )
    assertEquals(GoldCandidates.select(works.reverse, Vector(prior), 100), Right(gold))
    val forged = works.head.authors.head.copy(
      provenance = works(1).authors.head.provenance
    )
    assert(
      GoldCandidates
        .select(works.updated(0, works.head.copy(authors = Vector(forged))), Vector(prior), 100)
        .isLeft
    )
  }
