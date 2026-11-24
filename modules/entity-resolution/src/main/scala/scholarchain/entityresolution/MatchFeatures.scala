package scholarchain.entityresolution

import scholarchain.core.model.{AuthorMention, CandidateKind, MatchCandidate, SourceType}
import MatchEvidence.{Side, authorIds}
import MatchNormalization.{compatibleName, fullName, name, title, tokens}

private[entityresolution] object MatchFeatures:
  final case class Observations(values: Map[String, Double], exactBibliography: Boolean)
  val WrongAuthorSlot = "authorIdentifierBoundToOtherSlot"

  private val Reliability = Map(
    SourceType.Crossref -> 1.0,
    SourceType.Arxiv -> 1.0,
    SourceType.Orcid -> 1.0,
    SourceType.Dblp -> 0.95,
    SourceType.OpenAlex -> 0.85,
    SourceType.SemanticScholar -> 0.85,
    SourceType.ScholarChain -> 0.0
  )

  private val BinaryFeatures = Map(
    "affiliationOverlap" -> "affiliationCompatibility",
    "coauthorOverlap" -> "coauthorOverlap",
    "nameEqual" -> "nameSimilarity",
    "titleEqual" -> "titleSimilarity",
    "venueEqual" -> "venueCompatibility",
    "yearEqual" -> "yearProximity"
  )

  def validInput(candidate: MatchCandidate): Boolean =
    candidate.features.forall(f =>
      (!BinaryFeatures.contains(
        f.name
      ) && f.name != "sourceEqual" && f.name != "exactIdentifier") ||
        f.value == 0.0 || f.value == 1.0
    )

  private def jaccard(a: Set[String], b: Set[String]): Double =
    val total = (a union b).size
    if total == 0 then 0.0 else (a intersect b).size.toDouble / total

  private def same[T](a: T, b: T): Double = if a == b then 1.0 else 0.0

  private def comparableAuthorIds(a: AuthorMention, b: AuthorMention): Vector[(String, String)] =
    val right = authorIds(b).toMap
    authorIds(a).flatMap((family, value) => right.get(family).map(value -> _))

  private def authorCompatibility(a: AuthorMention, b: AuthorMention): (Boolean, Boolean) =
    val comparableIds = comparableAuthorIds(a, b)
    if comparableIds.exists(_ != _) then (false, false)
    else
      val exact = comparableIds.exists(_ == _)
      (
        exact || compatibleName(a.rawName, b.rawName),
        exact ||
          (fullName(a.rawName) && fullName(b.rawName) && compatibleName(a.rawName, b.rawName))
      )

  private def coauthorOverlap(
      left: Vector[AuthorMention],
      right: Vector[AuthorMention],
      excludedLeft: Set[Int],
      excludedRight: Set[Int]
  ): Double =
    def byId(peers: Vector[AuthorMention]) =
      peers.flatMap(a => authorIds(a).map(_ -> a)).groupMap(_._1)(_._2)
    def byName(peers: Vector[AuthorMention]) =
      peers.filter(a => fullName(a.rawName)).groupBy(a => name(a.rawName))

    val leftIds = byId(left)
    val rightIds = byId(right)
    val sharedIds = leftIds.keySet intersect rightIds.keySet
    val exactPairs = sharedIds.toVector.flatMap { key =>
      (leftIds(key), rightIds(key)) match
        case (Vector(a), Vector(b)) if authorCompatibility(a, b)._2 =>
          Some(a.position -> b.position)
        case _ => None
    }.distinct
    val exactByRight = exactPairs.groupMap(_._2)(_._1)
    val exact = exactPairs.groupMap(_._1)(_._2).iterator.count {
      case (leftPos, Vector(rightPos)) =>
        exactByRight(rightPos).size == 1 && !excludedLeft(leftPos) && !excludedRight(rightPos)
      case _ => false
    }

    // Slots with comparable exact matches cannot fall back to names if the ID evidence is
    // contradictory or ambiguous. Name-only matches must be unique on both source bylines.
    val leftReserved = sharedIds.iterator.flatMap(leftIds).map(_.position).toSet
    val rightReserved = sharedIds.iterator.flatMap(rightIds).map(_.position).toSet
    val rightNames = byName(right)
    val named = byName(left).iterator.count {
      case (key, Vector(a)) if !leftReserved(a.position) && !excludedLeft(a.position) =>
        rightNames.get(key).exists {
          case Vector(b) =>
            !rightReserved(b.position) && !excludedRight(b.position) && authorCompatibility(a, b)._2
          case _ => false
        }
      case _ => false
    }
    val matched = exact + named
    val total = left.size + right.size - matched
    if total == 0 then 0.0 else matched.toDouble / total

  private def wrongSlots(peers: Vector[AuthorMention], opposite: AuthorMention): Set[Int] =
    val selectedIds = authorIds(opposite).toSet
    peers.iterator
      .filter(peer => authorIds(peer).exists(selectedIds.contains))
      .map(_.position)
      .toSet

  def observe(candidate: MatchCandidate, left: Side, right: Side): Observations =
    val values = Map.newBuilder[String, Double]
    val sourceReliability = math.min(Reliability(left.source), Reliability(right.source))
    values += "sourceReliability" -> sourceReliability
    var exactBibliography = false
    for a <- left.evidence; b <- right.evidence do
      val x = a.work
      val y = b.work
      val titleA = title(x.title)
      val titleB = title(y.title)
      if titleA.nonEmpty && titleB.nonEmpty then
        values += "titleSimilarity" -> jaccard(tokens(titleA).toSet, tokens(titleB).toSet)

      for xa <- x.year; ya <- y.year do
        val distance = math.abs(xa.toLong - ya.toLong).toDouble
        values += "yearDistance" -> distance
        values += "yearProximity" -> (1.0 / (1.0 + distance))
      for xa <- x.venueId; ya <- y.venueId do values += "venueCompatibility" -> same(xa, ya)
      for xa <- a.citations; ya <- b.citations do values += "citationOverlap" -> jaccard(xa, ya)

      if candidate.kind == CandidateKind.Work && x.authors.nonEmpty && y.authors.nonEmpty then
        val compatible = x.authors.zip(y.authors).map(authorCompatibility)
        val matched = compatible.count(_._1)
        values += "authorOrder" -> (matched.toDouble / math.max(x.authors.size, y.authors.size))
        val authorsA = x.authors.iterator.map(a => name(a.rawName)).filter(_.nonEmpty).toSet
        val authorsB = y.authors.iterator.map(a => name(a.rawName)).filter(_.nonEmpty).toSet
        values += "authorOverlap" -> jaccard(authorsA, authorsB)
        exactBibliography = titleA.nonEmpty && titleA == titleB && x.year.nonEmpty &&
          x.year == y.year && matched == x.authors.size && matched == y.authors.size &&
          compatible.exists(_._2)

      for la <- left.mention; ra <- right.mention do
        val laName = name(la.rawName)
        val raName = name(ra.rawName)
        if laName.nonEmpty && raName.nonEmpty then
          values += "nameSimilarity" -> jaccard(tokens(laName).toSet, tokens(raName).toSet)
          values += "initialsCompatible" -> (if compatibleName(la.rawName, ra.rawName) then 1.0
                                             else 0.0)
        val coauthorsA = x.authors.filterNot(_.position == la.position)
        val coauthorsB = y.authors.filterNot(_.position == ra.position)
        val wrongSlotsA = wrongSlots(coauthorsA, ra)
        val wrongSlotsB = wrongSlots(coauthorsB, la)
        // The opposite selected slot on the same byline is part of the pair.
        val sameWork = x.workId == y.workId
        if wrongSlotsA.exists(pos => !sameWork || pos != ra.position) ||
          wrongSlotsB.exists(pos => !sameWork || pos != la.position)
        then values += WrongAuthorSlot -> 1.0
        values += "coauthorOverlap" -> coauthorOverlap(
          coauthorsA,
          coauthorsB,
          wrongSlotsA,
          wrongSlotsB
        )
        if la.institutionIds.nonEmpty && ra.institutionIds.nonEmpty then
          values += "affiliationCompatibility" -> jaccard(
            la.institutionIds.toSet,
            ra.institutionIds.toSet
          )

    // J06 v1 zeros mean either missing or unequal, so only its positive flags fill a gap.
    val upstream = candidate.features
      .flatMap(f => BinaryFeatures.get(f.name).filter(_ => f.value == 1.0).map(_ -> 1.0))
      .toMap
    val audit = candidate.features.map(f => s"input.${f.name}" -> f.value).toMap
    Observations(upstream ++ values.result() ++ audit, exactBibliography)
