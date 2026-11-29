package scholarchain.entityresolution

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}
import munit.FunSuite
import scholarchain.core.ids.{IdHash, StableIds}
import scholarchain.core.model.*
import scholarchain.core.wire.Wire

class ResolutionBatchSuite extends FunSuite:
  import BatchFixtures.*

  private def runCli(output: Path, works: Path, candidates: Path): Unit =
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

  test("the CLI publishes decisions for two works and a single candidate") {
    val root = Files.createTempDirectory("resolution-small-batch")
    val works = root.resolve("works.jsonl")
    val candidates = root.resolve("candidates.jsonl")
    val output = root.resolve("output")
    try
      Files.write(works, Vector(Wire.write(first), Wire.write(second)).asJava)
      Files.write(candidates, Vector(Wire.write(pair(first, second))).asJava)
      runCli(output, works, candidates)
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

  private def withCandidateFileBesideSuccessMarker[A](use: (Path, Path, Path) => A): A =
    val root = Files.createTempDirectory("resolution-explicit-candidates")
    try
      val works = root.resolve("works.jsonl")
      val sample = Vector(first, second) ++
        Vector.tabulate(16)(n => work(s"extra-$n", s"Source title $n", s"Author $n"))
      Files.write(works, sample.map(Wire.write(_)).asJava)
      val exportDirectory = Files.createDirectory(root.resolve("export"))
      Files.createFile(exportDirectory.resolve("_SUCCESS"))
      val candidates =
        Files.writeString(exportDirectory.resolve("candidates"), Wire.write(pair(first, second)))
      use(root, works, candidates)
    finally
      Using.resource(Files.walk(root))(_.iterator().asScala.toVector.reverse.foreach(Files.delete))

  test("resolution CLI reads an explicit candidates file beside a success marker") {
    withCandidateFileBesideSuccessMarker { (root, works, candidates) =>
      val output = root.resolve("batch")
      runCli(output, works, candidates)
      val summary = ujson.read(Files.readString(output.resolve("summary.json")))
      assertEquals(summary("inputCandidateRows").num, 1.0)
      assertEquals(Files.readAllLines(output.resolve("predictions.jsonl")).size, 1)
    }
  }

  test("gold CLI reads an explicit candidates file beside a success marker") {
    withCandidateFileBesideSuccessMarker { (root, works, candidates) =>
      val output = root.resolve("gold.jsonl")
      GoldCandidatesMain.main(Array(output.toString, works.toString, candidates.toString))
      val rows = Files.readAllLines(output).asScala
      assertEquals(rows.size, 200)
      assertEquals(rows.count(row => ujson.read(row)("selection").str == "PIPELINE_CANDIDATE"), 1)
    }
  }

  test("a completed J06 partition must contain the number of rows its counters report") {
    val root = Files.createTempDirectory("resolution-j06")
    val works = root.resolve("works.jsonl")
    val job = "J06-candidate-join"
    val jobDir = Files.createDirectory(root.resolve(job))
    val partition = Files.createDirectory(jobDir.resolve("candidates"))
    val digest = IdHash.textHash("configuration")
    val params = Map("policyVersion" -> "candidate-features-v1")
    val runId = StableIds.runId(job, "test", 1, digest, 1, Vector.empty, Vector(inputRun), params)
    val manifest = RunManifest(
      jobName = job,
      runId = runId,
      codeVersion = "test",
      configVersion = 1,
      configDigest = digest,
      attempt = 1,
      inputSnapshotIds = Vector.empty,
      inputRunIds = Vector(inputRun),
      parameters = params
    )
    val counters = jobDir.resolve("_counters.json")
    val twoRows = """{"INPUT_RECORDS":2,"ACCEPTED_RECORDS":2,"REJECTED_RECORDS":0,
      "FIELD_DROPS":0,"REJECTS_WRITTEN":0,"CANDIDATES_WRITTEN":2}"""
    def writePart(n: Int, block: String): Path =
      val p = pair(first, second, block)
      val row = p.copy(provenance = p.provenance.copy(runId = runId))
      Files.write(partition.resolve(f"part-r-$n%05d"), Vector(Wire.write(row)).asJava)
    try
      val sample = Vector(first, second) ++
        Vector.tabulate(16)(n => work(s"extra-$n", s"Source title $n", s"Author $n"))
      Files.write(works, sample.map(Wire.write(_)).asJava)
      Files.writeString(jobDir.resolve("_run-manifest.json"), Wire.write(manifest))
      Files.createFile(jobDir.resolve("_SUCCESS"))
      Files.writeString(counters, twoRows)
      val part1 = writePart(0, "first-block")
      val part2 = writePart(1, "other-block")
      val complete = root.resolve("complete")
      runCli(complete, works, partition)
      val summary = ujson.read(Files.readString(complete.resolve("summary.json")))
      assertEquals(summary("inputCandidateRows").num, 2.0)
      val goldPartition = root.resolve("gold-partition.jsonl")
      GoldCandidatesMain.main(Array(goldPartition.toString, works.toString, partition.toString))
      assertEquals(Files.readAllLines(goldPartition).size, 200)

      def assertJobRootMatchesPartition(candidateRoot: Path, prefix: String): Unit =
        val batchOutput = root.resolve(s"$prefix-batch")
        val goldOutput = root.resolve(s"$prefix-gold.jsonl")
        runCli(batchOutput, works, candidateRoot)
        GoldCandidatesMain.main(Array(goldOutput.toString, works.toString, candidateRoot.toString))
        for name <- Vector("summary.json", "run-manifest.json", "predictions.jsonl") do
          assertEquals(Files.mismatch(batchOutput.resolve(name), complete.resolve(name)), -1L)
        assertEquals(Files.mismatch(goldOutput, goldPartition), -1L)

      assertJobRootMatchesPartition(jobDir, "canonical-root")
      val renamedJobDir = Files.move(jobDir, root.resolve("archived-job"))
      try
        assertJobRootMatchesPartition(renamedJobDir, "archived-root")
        assertJobRootMatchesPartition(renamedJobDir.resolve("candidates"), "archived-partition")
        val parentAlias = Files.createSymbolicLink(root.resolve("archive-parent"), root)
        val archivedRoot = parentAlias.resolve(renamedJobDir.getFileName)
        assertJobRootMatchesPartition(archivedRoot, "aliased-parent-root")
        assertJobRootMatchesPartition(
          archivedRoot.resolve("candidates"),
          "aliased-parent-partition"
        )
      finally Files.move(renamedJobDir, jobDir)

      Files.delete(part1)
      val partial = root.resolve("partial")
      val error = intercept[IllegalArgumentException](runCli(partial, works, partition))
      assert(error.getMessage.contains("expected 2") && error.getMessage.contains("read 1"))
      assert(!Files.exists(partial))
      val gold = root.resolve("gold.jsonl")
      val goldError = intercept[IllegalArgumentException](
        GoldCandidatesMain.main(Array(gold.toString, works.toString, partition.toString))
      )
      assertEquals(goldError.getMessage, error.getMessage)
      assert(!Files.exists(gold))
      val partialRoot = intercept[IllegalArgumentException](runCli(partial, works, jobDir))
      assertEquals(partialRoot.getMessage, error.getMessage)
      val partialGoldRoot = intercept[IllegalArgumentException](
        GoldCandidatesMain.main(Array(gold.toString, works.toString, jobDir.toString))
      )
      assertEquals(partialGoldRoot.getMessage, error.getMessage)
      assert(!Files.exists(partial))
      assert(!Files.exists(gold))
      runCli(root.resolve("explicit-part"), works, part2)

      val archived = Files.move(jobDir, root.resolve("incomplete-archive"))
      try
        val archivedManifest = archived.resolve("_run-manifest.json")
        Files.delete(archivedManifest)
        val archivedPartition = archived.resolve("candidates")
        def assertMissingManifest(input: Path): Unit =
          val failures = Vector(
            Try(runCli(partial, works, input)),
            Try(GoldCandidatesMain.main(Array(gold.toString, works.toString, input.toString)))
          ).map(_.failed.toOption.map(_.getMessage))
          assert(
            failures.forall(_.exists(_.contains("missing completed J06 manifest"))),
            clues(input, failures)
          )
          assert(!Files.exists(partial))
          assert(!Files.exists(gold))
        val selectors = Vector(archived, archivedPartition)
        selectors.foreach(assertMissingManifest)
        val archivedCounters = archived.resolve("_counters.json")
        val success = archived.resolve("_SUCCESS")
        Files.delete(archivedCounters)
        selectors.foreach(assertMissingManifest)
        val explicitPart = archivedPartition.resolve(part2.getFileName)
        runCli(root.resolve("archived-explicit-part"), works, explicitPart)
        val goldPart = root.resolve("archived-explicit-part-gold.jsonl")
        GoldCandidatesMain.main(Array(goldPart.toString, works.toString, explicitPart.toString))
        assertEquals(Files.readAllLines(goldPart).size, 200)
        Files.delete(success)
        Vector("_counters.json", "_run-manifest.json.pending", "oversize", "rejects").foreach {
          name =>
            val artifact = archived.resolve(name)
            if name.startsWith("_") then Files.createFile(artifact)
            else Files.createDirectory(artifact)
            try selectors.foreach(assertMissingManifest)
            finally Files.delete(artifact)
        }
        Files.writeString(archivedManifest, Wire.write(manifest))
        for input <- selectors do
          val incomplete = intercept[IllegalArgumentException](runCli(partial, works, input))
          assert(incomplete.getMessage.contains("selected upstream run is incomplete"))
          val goldIncomplete = intercept[IllegalArgumentException](
            GoldCandidatesMain.main(Array(gold.toString, works.toString, input.toString))
          )
          assertEquals(goldIncomplete.getMessage, incomplete.getMessage)
        Files.createFile(success)
        for input <- selectors do
          intercept[java.nio.file.NoSuchFileException](runCli(partial, works, input))
          intercept[java.nio.file.NoSuchFileException](
            GoldCandidatesMain.main(Array(gold.toString, works.toString, input.toString))
          )
        assert(!Files.exists(partial))
        assert(!Files.exists(gold))
      finally
        Files.writeString(archived.resolve("_run-manifest.json"), Wire.write(manifest))
        Files.writeString(archived.resolve("_counters.json"), twoRows)
        if !Files.exists(archived.resolve("_SUCCESS")) then
          Files.createFile(archived.resolve("_SUCCESS"))
        Files.move(archived, jobDir)

      Files.writeString(counters, twoRows.replace("\"INPUT_RECORDS\":2", "\"INPUT_RECORDS\":3"))
      val mismatchedCounters = intercept[IllegalArgumentException](runCli(partial, works, jobDir))
      assert(mismatchedCounters.getMessage.contains("J06 counters do not reconcile"))
      assert(!Files.exists(partial))

      Files.delete(part2)
      val empty = root.resolve("empty")
      Files.writeString(
        counters,
        """{"INPUT_RECORDS":0,"ACCEPTED_RECORDS":0,
        "REJECTED_RECORDS":0,"FIELD_DROPS":0,"REJECTS_WRITTEN":0}"""
      )
      runCli(empty, works, partition)
      assertEquals(Files.size(empty.resolve("predictions.jsonl")), 0L)
      val emptyRoot = root.resolve("empty-root")
      runCli(emptyRoot, works, jobDir)
      assertEquals(
        Files.mismatch(empty.resolve("summary.json"), emptyRoot.resolve("summary.json")),
        -1L
      )
      val emptyArchive = Files.move(jobDir, root.resolve("empty-archive"))
      try
        val emptyGoldOutputs = Vector(emptyArchive, emptyArchive.resolve("candidates")).zipWithIndex
          .map { (input, index) =>
            val batchOutput = root.resolve(s"empty-archive-batch-$index")
            val goldOutput = root.resolve(s"empty-archive-gold-$index.jsonl")
            runCli(batchOutput, works, input)
            assertEquals(
              Files.mismatch(batchOutput.resolve("summary.json"), empty.resolve("summary.json")),
              -1L
            )
            GoldCandidatesMain.main(Array(goldOutput.toString, works.toString, input.toString))
            assertEquals(Files.readAllLines(goldOutput).size, 200)
            goldOutput
          }
        assertEquals(Files.mismatch(emptyGoldOutputs(0), emptyGoldOutputs(1)), -1L)
      finally Files.move(emptyArchive, jobDir)

      Files.delete(jobDir.resolve("_SUCCESS"))
      val incomplete = intercept[IllegalArgumentException](runCli(partial, works, jobDir))
      assert(incomplete.getMessage.contains("selected upstream run is incomplete"))
      Files.createFile(jobDir.resolve("_SUCCESS"))

      Files.delete(partition)
      val missingPartition = intercept[IllegalArgumentException](runCli(partial, works, jobDir))
      assert(missingPartition.getMessage.contains("missing J06 candidates partition"))
      assert(!Files.exists(partial))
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

  test(
    "archive markers apply to both directory selectors even if only one candidate part survives"
  ) {
    val markerSets = Vector(
      Vector("_manifest.json"),
      Vector("_SUCCESS"),
      Vector("_counters.json"),
      Vector("_run-manifest.json.pending"),
      Vector("oversize"),
      Vector("rejects"),
      Vector("_manifest.json", "_SUCCESS"),
      Vector("_manifest.json", "_counters.json", "_SUCCESS")
    )
    val results = markerSets.map(markers => markers -> archiveRejections(markers, linked = false))
    assert(
      results.forall { (_, attempts) =>
        attempts.forall { (published, error) => !published && error.nonEmpty } &&
        attempts.flatMap(_._2).distinct.size == 1
      },
      clues(results)
    )
  }

  test("candidate CLIs reject a partition symlink selected directly or by its archive root") {
    val attempts = archiveRejections(Vector("_SUCCESS"), linked = true)
    assert(attempts.forall { (published, error) => !published && error.nonEmpty }, clues(attempts))
    val (byRoot, byPartition) = attempts.splitAt(2)
    assert(byRoot.forall(_._2.exists(_.contains("missing J06 candidates partition"))))
    assert(
      byPartition.forall(_._2.exists(_.contains("candidate symlink must select a regular file")))
    )
  }

  test("candidate CLIs reject direct and normalized two-hop directory aliases") {
    val attempts = archiveRejections(Vector("_SUCCESS"), linked = true, viaAlias = true)
    assert(
      attempts.forall { (published, error) =>
        !published && error.exists(_.contains("candidate symlink must select a regular file"))
      },
      clues(attempts)
    )
  }

  private def archiveRejections(
      markers: Vector[String],
      linked: Boolean,
      viaAlias: Boolean = false
  ): Vector[(Boolean, Option[String])] =
    val root = Files.createTempDirectory("resolution-archived-job")
    try
      val works = root.resolve("works.jsonl")
      val sample = Vector(first, second) ++
        Vector.tabulate(16)(n => work(s"extra-$n", s"Source title $n", s"Author $n"))
      Files.write(works, sample.map(Wire.write(_)).asJava)
      val archive = Files.createDirectory(root.resolve("archived-job"))
      val partition = archive.resolve("candidates")
      val parts =
        if linked then
          val flat = Files.createDirectory(root.resolve("standalone-parts"))
          Files.createSymbolicLink(partition, flat)
          flat
        else Files.createDirectory(partition)
      markers.foreach { marker =>
        val artifact = archive.resolve(marker)
        marker match
          case "_counters.json" =>
            Files.writeString(
              artifact,
              """{"INPUT_RECORDS":2,"ACCEPTED_RECORDS":2,"REJECTED_RECORDS":0,
                "FIELD_DROPS":0,"REJECTS_WRITTEN":0,"CANDIDATES_WRITTEN":2}"""
            )
          case "_manifest.json"       => Files.writeString(artifact, "{}")
          case "oversize" | "rejects" => Files.createDirectory(artifact)
          case _                      => Files.createFile(artifact)
      }
      val lost = Files.writeString(parts.resolve("part-r-00000"), Wire.write(pair(first, second)))
      Files.writeString(parts.resolve("part-r-00001"), Wire.write(pair(first, second, "surviving")))
      Files.delete(lost)

      val selectors =
        if viaAlias then
          val archiveAlias = Files.createSymbolicLink(root.resolve("current-candidates"), partition)
          val flatAlias = Files.createSymbolicLink(root.resolve("current-flat"), parts)
          Vector(
            archiveAlias,
            archiveAlias.resolve("."),
            archiveAlias.resolve("unneeded/.."),
            flatAlias
          )
        else Vector(archive, partition)
      selectors.zipWithIndex.flatMap { (selector, index) =>
        val batch = root.resolve(s"batch-$index")
        val gold = root.resolve(s"gold-$index.jsonl")
        val batchAttempt = Try(runCli(batch, works, selector))
        val goldAttempt = Try(
          GoldCandidatesMain.main(Array(gold.toString, works.toString, selector.toString))
        )
        Vector(batch -> batchAttempt, gold -> goldAttempt).map { (output, attempt) =>
          val error = attempt.failed.toOption.collect { case e: IllegalArgumentException =>
            e.getMessage
          }
          Files.exists(output) -> error
        }
      }
    finally
      Using.resource(Files.walk(root))(_.iterator().asScala.toVector.reverse.foreach(Files.delete))

  test("candidate CLIs reject incomplete renamed stages and still read flat part files") {
    val root = Files.createTempDirectory("resolution-renamed-stage")
    val works = root.resolve("works.jsonl")
    try
      val sample = Vector(first, second) ++
        Vector.tabulate(16)(n => work(s"extra-$n", s"Source title $n", s"Author $n"))
      Files.write(works, sample.map(Wire.write(_)).asJava)

      val countersOnly = Files.createDirectory(root.resolve("counters-only"))
      Files.writeString(countersOnly.resolve("_counters.json"), "{\"CANDIDATES_WRITTEN\":1}")
      val stageLayout = Files.createDirectory(root.resolve("side-output-only"))
      Files.createDirectory(stageLayout.resolve("oversize"))
      val markerOnly = Files.createDirectory(root.resolve("marker-only"))
      Files.createFile(markerOnly.resolve("_SUCCESS"))
      val mixed = Files.createDirectory(root.resolve("mixed"))
      Files.createDirectory(mixed.resolve("rejects"))
      Files.write(mixed.resolve("part-00000"), Vector(Wire.write(pair(first, second))).asJava)
      val rejected = Vector(countersOnly, stageLayout, markerOnly, mixed).map { input =>
        val batch = root.resolve(s"${input.getFileName}-batch")
        val gold = root.resolve(s"${input.getFileName}-gold.jsonl")
        val results = Vector(
          Try(runCli(batch, works, input)),
          Try(GoldCandidatesMain.main(Array(gold.toString, works.toString, input.toString)))
        )
        Vector(Files.exists(batch), Files.exists(gold)) -> results.map(_.failed.toOption)
      }
      assert(
        rejected.forall((paths, errors) =>
          !paths.contains(true) && errors.forall(_.exists(_.isInstanceOf[IllegalArgumentException]))
        ),
        clues(rejected)
      )

      val exportDirectory = Files.createDirectory(root.resolve("export"))
      val flat = Files.createDirectory(exportDirectory.resolve("candidates"))
      Files.createFile(flat.resolve("_SUCCESS"))
      val part =
        Files.write(flat.resolve("part-00000"), Vector(Wire.write(pair(first, second))).asJava)
      val parentAlias = Files.createSymbolicLink(root.resolve("current-export"), exportDirectory)
      val partAlias = Files.createSymbolicLink(root.resolve("current-part"), part)
      val selectors = Vector(flat, parentAlias.resolve("./candidates"), part, partAlias)
      for (selector, index) <- selectors.zipWithIndex do
        val batch = root.resolve(s"flat-batch-$index")
        val gold = root.resolve(s"flat-gold-$index.jsonl")
        runCli(batch, works, selector)
        GoldCandidatesMain.main(Array(gold.toString, works.toString, selector.toString))
        assertEquals(Files.readAllLines(batch.resolve("predictions.jsonl")).size, 1)
        assertEquals(Files.readAllLines(gold).size, 200)
        assertEquals(
          Files
            .readAllLines(gold)
            .asScala
            .count(row => ujson.read(row)("selection").str == "PIPELINE_CANDIDATE"),
          1
        )
    finally
      Using.resource(Files.walk(root))(_.iterator().asScala.toVector.reverse.foreach(Files.delete))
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
