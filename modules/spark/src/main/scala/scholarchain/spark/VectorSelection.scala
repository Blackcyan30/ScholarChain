package scholarchain.spark

import org.apache.spark.rdd.RDD

import scholarchain.core.model.DocumentType

/** Bounded, deterministic choice of the S3_VECTORS embedding jobs.
  *
  * Inside each document type, documents order by ascending `(textHash, documentId)`. The selection
  * then deals rounds across the types: round `i` takes the `i`-th document of every type that still
  * has one, in the fixed `Priority` order. The result is the first `maximum` documents of that
  * total order, so every type is represented, a small type is kept whole, and researcher profiles
  * and paths take any remainder before abstracts. The content hash leads because a path document's
  * ID embeds its run-scoped evidence ID, and the run ID binds the partition count; the document ID
  * breaks ties between identical texts. Selection is all or nothing per document: it never shortens
  * a document or a line.
  *
  * The driver receives one count per document type and, for each type the cap cuts, the single
  * selection key at the cut. No document rows reach the driver.
  */
private[spark] object VectorSelection extends Serializable:
  val Policy = "vector-type-round-robin-text-hash-v1"

  /** Order inside every round: researcher profiles and paths first, abstracts last. */
  val Priority: Vector[DocumentType] = Vector(
    DocumentType.ResearcherProfile,
    DocumentType.CollaborationPath,
    DocumentType.CommunitySummary,
    DocumentType.TopicInstitutionSummary,
    DocumentType.PaperAbstract
  )

  private val rankByWire: Map[String, Int] = Priority.map(_.wire).zipWithIndex.toMap
  require(rankByWire.size == DocumentType.values.length, "every document type needs a rank")

  final case class Selection(
      documents: RDD[SemanticText],
      maximum: Int,
      totalByType: Vector[Long],
      keptByType: Vector[Long]
  ):
    def total: Long = totalByType.sum
    def kept: Long = keptByType.sum

    def counters: Map[String, Long] =
      Map("vector-documents-total" -> total, "vector-documents-kept" -> kept) ++
        Priority.zip(keptByType).map { (kind, count) =>
          s"vector-documents-kept-${kind.wire.toLowerCase.replace('_', '-')}" -> count
        }

  def parameters(maximum: Int): Vector[(String, String)] = Vector(
    "maxVectorDocuments" -> maximum.toString,
    "vectorSelectionPolicy" -> Policy,
    "vectorSelectionPriority" -> Priority.map(_.wire).mkString(",")
  )

  /** Documents kept per type when the first `maximum` round-robin positions are taken. */
  def shares(totals: Vector[Long], maximum: Long): Vector[Long] =
    require(totals.forall(_ >= 0L) && maximum >= 0L, "counts and cap must not be negative")
    def filled(level: Long): Long = totals.iterator.map(_.min(level)).sum
    if totals.sum <= maximum then totals
    else
      // Largest full round count `level` with filled(level) <= maximum < filled(totals.max).
      var low = 0L
      var high = totals.max
      while high - low > 1L do
        val middle = low + (high - low) / 2L
        if filled(middle) <= maximum then low = middle else high = middle
      // The remainder is smaller than the number of types longer than `low`.
      val remainder = maximum - filled(low)
      val extra = totals.indices.filter(totals(_) > low).take(remainder.toInt).toSet
      totals.indices.map(i => totals(i).min(low) + (if extra(i) then 1L else 0L)).toVector

  def select(documents: RDD[SemanticText], maximum: Int, partitions: Int): Selection =
    require(maximum >= 1, "vector document cap must be at least 1")
    val ranks = rankByWire
    def rank(row: SemanticText): Int = ranks(row.document.documentType.wire)
    def key(row: SemanticText): (String, String) =
      row.document.textHash -> row.document.documentId
    val counted = documents.map(rank).countByValue()
    val totals = Priority.indices.map(i => counted.getOrElse(i, 0L)).toVector
    val kept = shares(totals, maximum.toLong)
    if kept == totals then Selection(documents, maximum, totals, totals)
    else
      val cut = totals.indices.filter(i => kept(i) > 0L && kept(i) < totals(i)).toVector
      // Each cut type's documents follow the earlier cut types in one sort by (rank, key).
      val offsets = cut.zip(cut.scanLeft(0L)((sum, i) => sum + totals(i))).toMap
      val last: Map[Int, (String, String)] =
        if cut.isEmpty then Map.empty
        else
          val wanted = cut.toSet
          documents
            .filter(document => wanted(rank(document)))
            .map(document => rank(document) -> key(document))
            .sortBy(identity, ascending = true, numPartitions = partitions)
            .zipWithIndex()
            .filter { case ((r, _), index) => index - offsets(r) == kept(r) - 1L }
            .keys
            .collect()
            .toMap
      require(last.keySet == cut.toSet, "vector selection cut is not unique")
      val chosen = documents.filter { document =>
        val r = rank(document)
        kept(r) == totals(r) ||
        last.get(r).exists(Ordering[(String, String)].lteq(key(document), _))
      }
      Selection(chosen, maximum, totals, kept)
