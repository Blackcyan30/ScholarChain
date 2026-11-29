package scholarchain.spark

import java.io.OutputStream
import java.net.URI
import java.nio.charset.StandardCharsets.UTF_8
import java.security.{DigestInputStream, MessageDigest}
import java.util.HexFormat
import scala.reflect.ClassTag

import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.{LongWritable, Text}
import org.apache.hadoop.mapred.{FileInputFormat, JobConf, TextInputFormat}
import org.apache.spark.SparkContext
import org.apache.spark.rdd.RDD

import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, Validator}
import scholarchain.core.wire.{RecordCodec, Wire}

final case class GraphWindow(startYear: Int, endYear: Int):
  require(startYear <= endYear, "window start must precede or equal its end")
  def includes(year: Option[Int]): Boolean = year.exists(y => startYear <= y && y <= endYear)

private[spark] object SparkRecords extends Serializable:
  val Policy = "temporal-coauthorship-v1"

  def provenance(runId: String, sourceIds: String*): Provenance =
    Provenance(
      SourceType.ScholarChain,
      sourceIds.distinct.sorted.toVector,
      None,
      runId,
      Some(Policy),
      None
    )

  def checked[T: Validator](value: T): T =
    val issues = Validation.errors(value)
    require(issues.isEmpty, issues.mkString("invalid Spark record: ", ", ", ""))
    value

  def decode[T: RecordCodec: Validator](line: String): T =
    Wire
      .readValidated[T](line)
      .fold(
        error => throw IllegalArgumentException(s"invalid Spark input: $error"),
        identity
      )

private[spark] final case class SparkInputs(
    manifest: RunManifest,
    works: RDD[WorkRecord],
    mentions: RDD[AuthorMention],
    authorship: RDD[AuthorshipRecord],
    teams: RDD[PublicationTeam],
    pairs: RDD[CoauthorPairCandidateV3],
    topics: RDD[Topic],
    institutions: RDD[Institution],
    metadata: RDD[SourceWorkMetadata],
    affiliations: RDD[SourceWorkAffiliation],
    decisions: RDD[MatchDecision],
    externalDecisions: RDD[MatchDecision],
    decisionArtifacts: Vector[DecisionArtifact]
)

private[spark] final case class DecisionArtifact(uri: String, sha256: String)

private[spark] object SparkInputs extends Serializable:
  import SparkRecords.decode
  private val MaximumDecisionFiles = 4096
  val ConsumedPartitions = Vector(
    "works",
    "mentions",
    "authorship",
    "teams",
    "pairs",
    "topics",
    "institutions",
    "metadata",
    "affiliations",
    "decisions"
  )

  private def selectDecisionArtifacts(
      sc: SparkContext,
      paths: Vector[String],
      partitions: Int
  ): Vector[DecisionArtifact] =
    if paths.isEmpty then Vector.empty
    else
      val artifacts = sc
        .union(paths.map(sc.binaryFiles(_, partitions)))
        .map { (path, file) =>
          val digest = MessageDigest.getInstance("SHA-256")
          val stream = new DigestInputStream(file.open(), digest)
          try stream.transferTo(OutputStream.nullOutputStream())
          finally stream.close()
          DecisionArtifact(
            new Path(path).toUri.toASCIIString,
            s"sha256:${HexFormat.of().formatHex(digest.digest())}"
          )
        }
        .take(MaximumDecisionFiles + 1)
        .toVector
        .sortBy(_.uri)
      require(artifacts.size <= MaximumDecisionFiles, "too many selected decision artifacts")
      require(artifacts.map(_.uri).distinct.size == artifacts.size, "duplicate decision artifact")
      artifacts

  private def readDecisionPaths(
      sc: SparkContext,
      inputPaths: Vector[String],
      partitions: Int
  ): RDD[MatchDecision] =
    if inputPaths.isEmpty then sc.emptyRDD[MatchDecision]
    else
      val configuration = new JobConf(sc.hadoopConfiguration)
      val paths = inputPaths.map { path =>
        val uri = URI.create(path)
        // Hadoop treats even a concrete input file path as a glob expression.
        val literal = uri.getPath.flatMap { c =>
          if "\\*?{[".contains(c) then s"\\$c" else c.toString
        }
        new Path(uri.getScheme, uri.getAuthority, literal)
      }
      FileInputFormat.setInputPaths(configuration, paths*)
      sc.hadoopRDD(
        configuration,
        classOf[TextInputFormat],
        classOf[LongWritable],
        classOf[Text],
        partitions
      ).values
        .map(line => decode[MatchDecision](line.toString))

  private def assertSource(p: Provenance, expected: RunManifest): Unit =
    require(
      expected.inputRunIds.contains(p.runId) || p.runId == expected.runId,
      s"undeclared Hadoop source run ${p.runId}"
    )
    require(
      p.snapshotId.forall(expected.inputSnapshotIds.contains),
      s"undeclared Hadoop source snapshot ${p.snapshotId}"
    )

  def read(
      sc: SparkContext,
      directory: String,
      decisionPaths: Vector[String],
      partitions: Int,
      manifestSha256: Option[String] = None,
      verifiedDecisions: Option[Vector[StagedDecision]] = None
  ): SparkInputs =
    val root = new Path(directory)
    val fs = root.getFileSystem(sc.hadoopConfiguration)
    require(fs.exists(new Path(root, "_SUCCESS")), s"incomplete J09 input at $root")
    val manifestPath = new Path(root, "_run-manifest.json")
    val manifestLimit = 1024 * 1024
    val stream = fs.open(manifestPath)
    val bytes = try stream.readNBytes(manifestLimit + 1)
    finally stream.close()
    require(bytes.length <= manifestLimit, "oversized J09 run manifest")
    manifestSha256.foreach { expected =>
      val actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
      require(actual == expected, s"J09 manifest SHA-256 mismatch at $manifestPath")
    }
    val manifest = decode[RunManifest](String(bytes, UTF_8))
    require(
      manifest.jobName == "J09-graph-candidate-export" &&
        manifest.parameters.get("policyVersion").contains("graph-export-v2"),
      "expected a J09 graph-export-v2 run manifest"
    )
    require(fs.exists(new Path(root, "works")), "missing J09 works partition")

    def partition[T: ClassTag](name: String, parse: String => T, source: T => Provenance): RDD[T] =
      require(ConsumedPartitions.contains(name), s"undeclared J09 partition $name")
      val path = new Path(new Path(root, name), "part-*")
      if Option(fs.globStatus(path)).exists(_.nonEmpty) then
        sc.textFile(path.toString, partitions).map { line =>
          val value = parse(line)
          assertSource(source(value), manifest)
          value
        }
      else sc.emptyRDD[T]

    val (artifacts, externalPaths) = verifiedDecisions match
      case Some(verified) =>
        (verified.map(_.artifact), verified.map(_.path.toUri.toASCIIString))
      case None =>
        val selected = selectDecisionArtifacts(sc, decisionPaths.sorted, partitions)
        (selected, selected.map(_.uri))
    val external = readDecisionPaths(sc, externalPaths, partitions)
    val inlineDecisions = partition[MatchDecision]("decisions", decode[MatchDecision], _.provenance)
    SparkInputs(
      manifest,
      partition[WorkRecord]("works", decode[WorkRecord], _.provenance),
      partition[AuthorMention]("mentions", decode[AuthorMention], _.provenance),
      partition[AuthorshipRecord]("authorship", decode[AuthorshipRecord], _.provenance),
      partition[PublicationTeam]("teams", decode[PublicationTeam], _.provenance),
      partition[CoauthorPairCandidateV3]("pairs", decode[CoauthorPairCandidateV3], _.provenance),
      partition[Topic]("topics", decode[Topic], _.provenance),
      partition[Institution]("institutions", decode[Institution], _.provenance),
      partition[SourceWorkMetadata]("metadata", decode[SourceWorkMetadata], _.provenance),
      partition[SourceWorkAffiliation]("affiliations", decode[SourceWorkAffiliation], _.provenance),
      inlineDecisions.union(external),
      external,
      artifacts
    )
