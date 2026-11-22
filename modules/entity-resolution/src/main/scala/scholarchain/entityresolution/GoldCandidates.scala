package scholarchain.entityresolution

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scholarchain.core.ids.IdHash
import scholarchain.core.model.{CandidateKind, MatchCandidate, WorkRecord}
import scholarchain.core.validation.Validation

enum GoldSelection(val wire: String):
  case PipelineCandidate extends GoldSelection("PIPELINE_CANDIDATE")
  case NormalizedRecordAudit extends GoldSelection("NORMALIZED_RECORD_AUDIT")

final case class GoldEndpoint(
    stableId: String,
    dataset: String,
    nativeId: String,
    snapshotId: String,
    runId: String,
    title: String,
    year: Option[Int],
    name: Option[String],
    position: Option[Int]
):
  def json: ujson.Obj = ujson.Obj(
    "stableId" -> stableId,
    "dataset" -> dataset,
    "nativeId" -> nativeId,
    "snapshotId" -> snapshotId,
    "runId" -> runId,
    "title" -> title,
    "year" -> year.fold[ujson.Value](ujson.Null)(n => ujson.Num(n)),
    "name" -> name.fold[ujson.Value](ujson.Null)(ujson.Str(_)),
    "position" -> position.fold[ujson.Value](ujson.Null)(n => ujson.Num(n))
  )

final case class GoldCandidate(
    pair: PairKey,
    left: GoldEndpoint,
    right: GoldEndpoint,
    selection: GoldSelection,
    candidates: Vector[MatchCandidate]
):
  def json: ujson.Obj = ujson.Obj(
    "schemaVersion" -> 1,
    "pair" -> pair.json,
    "left" -> left.json,
    "right" -> right.json,
    "selection" -> selection.wire,
    "candidateIds" -> ujson.Arr.from(candidates.map(_.candidateId)),
    "candidateRunIds" -> ujson.Arr.from(candidates.map(_.provenance.runId).distinct.sorted),
    "label" -> ujson.Null
  )

/** Takes real bounded normalized records and pairs to label by hand. Supplemental pairs are audit
  * observations outside the candidate policy and are never scored by the batch.
  */
object GoldCandidates:
  private val MaxSubjectsPerKind = 512

  def select(
      works: Vector[WorkRecord],
      candidates: Vector[MatchCandidate],
      perKind: Int
  ): Either[String, Vector[GoldCandidate]] =
    for
      _ <- Either.cond(perKind > 0, (), "gold review size must be positive")
      sourceWorks <- ResolutionBatch.index(works)
      _ <- Either.cond(
        candidates.forall(c => Validation.validate(c).isRight && MatchEvidence.candidateBound(c)),
        (),
        "invalid source binding in gold candidate input"
      )
      endpoints = endpointIndex(sourceWorks.valuesIterator.toVector)
      _ <- Either.cond(
        endpoints.valuesIterator.forall(_.size <= MaxSubjectsPerKind),
        (),
        s"gold selection requires at most $MaxSubjectsPerKind subjects per kind"
      )
      grouped = candidates.distinct.groupBy(PairKey.from)
      selected <- ResolutionBatch.sequence(CandidateKind.values.toVector) { kind =>
        val kindEndpoints = endpoints.getOrElse(kind, Vector.empty)
        val known = grouped.iterator.filter(_._1.kind == kind).toMap
        selectKind(kind, kindEndpoints, known, perKind)
      }
    yield selected.flatten.sortBy(_.pair)

  private def endpointIndex(works: Vector[WorkRecord]): Map[CandidateKind, Vector[GoldEndpoint]] =
    val workEndpoints = works.map { work =>
      GoldEndpoint(
        work.workId,
        work.source.wire,
        work.sourceRecordId,
        work.provenance.snapshotId.get,
        work.provenance.runId,
        work.title,
        work.year,
        None,
        None
      )
    }
    val authors = works.zip(workEndpoints).flatMap { (work, endpoint) =>
      work.authors.map { author =>
        endpoint.copy(
          stableId = author.mentionId,
          runId = author.provenance.runId,
          name = Some(author.rawName),
          position = Some(author.position)
        )
      }
    }
    Map(CandidateKind.Work -> workEndpoints, CandidateKind.Researcher -> authors)

  private def selectKind(
      kind: CandidateKind,
      endpoints: Vector[GoldEndpoint],
      candidates: Map[PairKey, Vector[MatchCandidate]],
      size: Int
  ): Either[String, Vector[GoldCandidate]] =
    val byId = endpoints.map(e => e.stableId -> e).toMap
    val invalid = candidates.iterator.exists { (pair, rows) =>
      rows.exists(c =>
        !byId
          .get(pair.leftId)
          .exists(e =>
            e.dataset == c.leftSource.wire && e.nativeId == c.leftSourceRecordId
          ) || !byId
          .get(pair.rightId)
          .exists(e => e.dataset == c.rightSource.wire && e.nativeId == c.rightSourceRecordId)
      )
    }
    if invalid then Left(s"unbound ${kind.wire} gold candidate")
    else
      def rank(p: PairKey): String =
        IdHash.digest("scholarchain/gold-review-cohort/v1", Seq(p.kind.wire, p.leftId, p.rightId))
      val fromPipeline = candidates.keys.toVector.sortBy(p => (rank(p), p)).take(size)
      val ids = byId.keys.toVector.sorted
      val supplemental =
        if fromPipeline.size == size then Vector.empty
        else
          ids
            .combinations(2)
            .map(ids => PairKey(kind, ids.head, ids.last))
            .filterNot(candidates.contains)
            .toVector
            .sortBy(p => (rank(p), p))
            .take(size - fromPipeline.size)
      val keys = fromPipeline ++ supplemental
      if keys.size != size then
        Left(s"only ${keys.size} distinct ${kind.wire} pairs for gold review")
      else
        Right(keys.map { pair =>
          val rows = candidates.getOrElse(pair, Vector.empty).sortBy(_.candidateId)
          val selection = if rows.nonEmpty then GoldSelection.PipelineCandidate
          else GoldSelection.NormalizedRecordAudit
          GoldCandidate(pair, byId(pair.leftId), byId(pair.rightId), selection, rows)
        })

/** Build a labeled-review input only when the explicitly selected cohort supports 200 pairs. */
object GoldCandidatesMain:
  private val CohortPerKind = 100

  def main(args: Array[String]): Unit =
    require(
      args.length >= 3,
      "usage: GoldCandidatesMain <output-jsonl> <works> <candidates> [candidates ...]"
    )
    val output = Path.of(args.head).toAbsolutePath.normalize()
    val sources = args.drop(1).toVector.map(s => Path.of(s).toAbsolutePath.normalize())
    LocalRecords.upstreamManifest(sources.head)
    val works = LocalRecords.read[WorkRecord](sources.head)
    val candidates = sources.tail.flatMap(path => LocalRecords.readCandidates(path)._1)
    val gold = GoldCandidates
      .select(works, candidates, CohortPerKind)
      .fold(error => throw IllegalArgumentException(error), identity)
    val staging = Files.createTempFile(output.getParent, ".gold-candidates-", ".jsonl")
    try
      Files.write(staging, gold.map(row => ujson.write(row.json)).asJava, UTF_8)
      Files.move(staging, output)
    finally Files.deleteIfExists(staging)
    println(
      ujson.write(
        ujson.Obj(
          "goldCandidates" -> gold.size,
          "goldFromPipeline" -> gold.count(_.selection == GoldSelection.PipelineCandidate),
          "goldFromNormalizedRecords" -> gold.count(
            _.selection == GoldSelection.NormalizedRecordAudit
          )
        )
      )
    )
