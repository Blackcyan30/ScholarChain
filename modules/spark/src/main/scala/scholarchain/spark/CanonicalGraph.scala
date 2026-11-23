package scholarchain.spark

import org.apache.spark.HashPartitioner
import org.apache.spark.rdd.RDD
import org.apache.spark.storage.StorageLevel

import scholarchain.core.ids.StableIds
import scholarchain.core.model.*

private[spark] final case class ResolvedMention(
    mention: AuthorMention,
    work: WorkRecord,
    researcherId: String,
    evidence: Option[LinkEvidence]
)

private[spark] final case class CanonicalGraph(
    works: RDD[(String, WorkRecord)],
    workSources: RDD[(String, Set[String])],
    authorship: RDD[((String, String), AuthorshipRecord)],
    mentions: RDD[ResolvedMention],
    mappedPairs: RDD[(String, (String, String))],
    metadata: RDD[(String, SourceWorkMetadata)],
    topics: RDD[(String, Topic)],
    institutions: RDD[(String, Institution)],
    researcherSources: RDD[(String, Set[String])],
    hadoopAuthorshipCount: Long,
    hadoopTeamCount: Long,
    hadoopPairCount: Long,
    acceptedLabels: Option[RDD[(String, String)]]
):
  def unpersist(): Unit =
    works.unpersist()
    authorship.unpersist()
    mentions.unpersist()
    acceptedLabels.foreach(_.unpersist())

private[spark] object CanonicalGraph extends Serializable:
  import SparkRecords.{checked, provenance}

  def build(
      input: SparkInputs,
      window: GraphWindow,
      runId: String,
      partitions: Int
  ): CanonicalGraph =
    val hash = new HashPartitioner(partitions)
    val sourceWorks = input.works
      .map(w => w.workId -> w)
      .reduceByKey(hash, same[WorkRecord]("work"))
    val mentions = sourceWorks.values
      .flatMap(_.authors)
      .union(input.mentions)
      .map(m => m.mentionId -> m)
      .reduceByKey(hash, same[AuthorMention]("author mention"))
    val sourceMentions = mentions.values
      .map(m => m.workId -> m)
      .leftOuterJoin(sourceWorks, hash)
      .mapValues { (mention, work) =>
        val source = work.getOrElse(
          throw IllegalArgumentException(s"missing source work for ${mention.mentionId}")
        )
        require(
          mention.provenance.sourceType == source.source &&
            mention.provenance.snapshotId == source.provenance.snapshotId &&
            mention.provenance.sourceRecordIds.contains(source.sourceRecordId) &&
            mention.mentionId == StableIds
              .mentionId(source.source, source.sourceRecordId, mention.position),
          s"source work and mention disagree for ${mention.mentionId}"
        )
        mention
      }

    val (authorshipCount, teamCount, pairCount) =
      validateHadoop(input, sourceWorks, mentions, hash)
    val resolution = AcceptedIdentity.resolve(input, sourceWorks, mentions, hash)
    val assignments = resolution match
      case Some(accepted) =>
        sourceWorks
          .leftOuterJoin(accepted.workAliases, hash)
          .mapValues { (work, linked) =>
            linked.fold((work, Set.empty[String]))((canonical, evidence) =>
              (canonical, evidence.sourceRuns)
            )
          }
      case None => sourceWorks.mapValues(w => (w, Set.empty[String]))
    val aliases = assignments.mapValues(_._1)
    val currentWorks = aliases.filter((_, w) => window.includes(w.year))
    val works = currentWorks
      .filter((source, canonical) => source == canonical.workId)
      .persist(StorageLevel.MEMORY_AND_DISK)
    val workSources = resolution match
      case Some(_) =>
        assignments
          .filter((_, row) => window.includes(row._1.year))
          .map { case (source, (canonical, runs)) => canonical.workId -> (runs + source) }
          .reduceByKey(hash, _ ++ _)
      case None => works.mapValues(w => Set(w.workId))

    val activeMentions = sourceMentions.join(currentWorks, hash).values
    val assignedMentions = resolution match
      case Some(accepted) =>
        activeMentions
          .map((m, work) => m.mentionId -> (m, work))
          .leftOuterJoin(accepted.authors, hash)
          .values
          .map { case ((mention, work), assignment) =>
            assignment.fold(unresolved(mention, work))((researcher, evidence) =>
              ResolvedMention(mention, work, researcher, Some(evidence))
            )
          }
      case None => activeMentions.map(unresolved)
    val linkedMentions = assignedMentions.persist(StorageLevel.MEMORY_AND_DISK)

    val authorship = linkedMentions
      .map { row =>
        (row.work.workId, row.researcherId) -> row
      }
      .reduceByKey(hash, selectAuthorship)
      .mapValues { row =>
        val m = row.mention
        val sources = Vector(row.work.workId, m.workId, m.mentionId) ++
          row.evidence.toVector.flatMap(_.sourceRuns)
        checked(
          AuthorshipRecord(
            row.researcherId,
            row.work.workId,
            m.mentionId,
            m.position,
            row.work.year,
            row.evidence.fold(0.0)(_.confidence),
            provenance(runId, sources*)
          )
        )
      }
      .persist(StorageLevel.MEMORY_AND_DISK)

    val metadata = input.metadata
      .map(m => m.workId -> m)
      .leftOuterJoin(aliases, hash)
      .flatMap { case (source, (m, canonical)) =>
        require(canonical.nonEmpty, s"metadata refers to missing work $source")
        canonical.filter(w => window.includes(w.year)).map(w => w.workId -> m)
      }
    val topics = input.topics
      .map(t => t.topicId -> t)
      .reduceByKey(
        hash,
        (a, b) => selectObservation(a, b, a.provenance, b.provenance, a.label, b.label)
      )
    val institutions = input.institutions
      .map(i => i.institutionId -> i)
      .reduceByKey(
        hash,
        (a, b) => selectObservation(a, b, a.provenance, b.provenance, a.name, b.name)
      )

    val mentionsById = linkedMentions.map(m => m.mention.mentionId -> m)
    val mappedPairs = input.pairs
      .map(p => p.mentionIdA -> p)
      .join(mentionsById, hash)
      .map { case (_, (p, first)) =>
        p.mentionIdB -> (first.work.workId, first.researcherId)
      }
      .join(mentionsById, hash)
      .values
      .flatMap { case ((work, a), second) =>
        require(work == second.work.workId, "canonical pair endpoints disagree on the work")
        Option.when(a != second.researcherId)(
          work -> StableIds.canonicalPair(a, second.researcherId)
        )
      }
    CanonicalGraph(
      works,
      workSources,
      authorship,
      linkedMentions,
      mappedPairs,
      metadata,
      topics,
      institutions,
      resolution.fold(works.sparkContext.emptyRDD[(String, Set[String])])(_.researcherSources),
      authorshipCount,
      teamCount,
      pairCount,
      resolution.map(_.checkpointedLabels)
    )

  private def same[T](kind: String)(a: T, b: T): T =
    require(a == b, s"conflicting copies of a Hadoop $kind")
    a

  private def unresolved(mention: AuthorMention, work: WorkRecord): ResolvedMention =
    ResolvedMention(mention, work, AcceptedIdentity.unresolvedId(mention.mentionId), None)

  private def selectAuthorship(a: ResolvedMention, b: ResolvedMention): ResolvedMention =
    val rank = Ordering[(Boolean, Int, String)]
    def key(m: ResolvedMention) =
      (m.mention.workId != m.work.workId, m.mention.position, m.mention.mentionId)
    if rank.lteq(key(a), key(b)) then a else b

  private def selectObservation[T](
      a: T,
      b: T,
      pa: Provenance,
      pb: Provenance,
      labelA: String,
      labelB: String
  ): T =
    val rank = Ordering[(String, String, String, String)]
    def key(p: Provenance, label: String) =
      (label, p.runId, p.snapshotId.getOrElse(""), p.sourceRecordIds.mkString("\u001f"))
    if rank.lteq(key(pa, labelA), key(pb, labelB)) then a else b

  private def validateHadoop(
      input: SparkInputs,
      works: RDD[(String, WorkRecord)],
      mentions: RDD[(String, AuthorMention)],
      hash: HashPartitioner
  ): (Long, Long, Long) =
    val sourceAuthorship = input.authorship
      .map(a => a.mentionId -> a)
      .leftOuterJoin(mentions, hash)
      .map { case (id, (a, mention)) =>
        require(
          mention.exists(m => m.workId == a.workId && m.position == a.position),
          s"Hadoop authorship disagrees with mention $id"
        )
        a.workId -> a
      }
      .leftOuterJoin(works, hash)
      .mapValues { (a, work) =>
        require(work.exists(_.year == a.year), s"Hadoop authorship year disagrees for ${a.workId}")
        a
      }
    val sourceTeams = input.teams
      .map(t => t.workId -> t)
      .reduceByKey(hash, same[PublicationTeam]("team"))
      .leftOuterJoin(works, hash)
      .mapValues { (team, work) =>
        require(work.exists(_.year == team.year), s"Hadoop team year disagrees for ${team.workId}")
        team
      }
    val slots = sourceTeams.flatMap { (workId, team) =>
      team.researcherIds.indices.map { i =>
        (workId, team.mentionIds(i)) -> (team.researcherIds(i), team.positions(i))
      }
    }
    val teamChecks = slots
      .leftOuterJoin(
        sourceAuthorship.map { (work, a) => (work, a.mentionId) -> (a.researcherId, a.position) },
        hash
      )
      .map { case ((work, mention), (slot, author)) =>
        require(author.contains(slot), s"Hadoop team slot $mention disagrees for $work")
        1L
      }
    val pairChecks = input.pairs
      .map(p => p.workId -> p)
      .leftOuterJoin(sourceTeams, hash)
      .map { case (workId, (p, team)) =>
        val t =
          team.getOrElse(throw IllegalArgumentException(s"no Hadoop team for pair on $workId"))
        val a = t.mentionIds.indexOf(p.mentionIdA)
        val b = t.mentionIds.indexOf(p.mentionIdB)
        require(
          p.teamSize == t.teamSize && p.year == t.year && a >= 0 && b >= 0 &&
            p.researcherA == t.researcherIds(a) && p.researcherB == t.researcherIds(b) &&
            p.positionA == t.positions(a) && p.positionB == t.positions(b),
          s"Hadoop pair disagrees with team on $workId"
        )
        1L
      }
    val affiliationChecks = input.affiliations
      .map(a => a.mentionId -> a)
      .leftOuterJoin(mentions, hash)
      .map { case (id, (a, m)) =>
        require(
          m.exists(m => m.workId == a.workId && m.position == a.position),
          s"Hadoop affiliation disagrees with mention $id"
        )
        1L
      }
    affiliationChecks.union(teamChecks).count()
    (sourceAuthorship.count(), sourceTeams.count(), pairChecks.count())
