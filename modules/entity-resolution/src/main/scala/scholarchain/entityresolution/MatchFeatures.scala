package scholarchain.entityresolution

import scholarchain.core.model.{AuthorMention, CandidateKind, MatchCandidate, SourceType}
import MatchEvidence.Side
import MatchNormalization.{compatibleName, fullName, name, title, tokens}

private[entityresolution] object MatchFeatures:
  final case class Observations(values: Map[String, Double], exactBibliography: Boolean)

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

  private def authorCompatibility(a: AuthorMention, b: AuthorMention): (Boolean, Boolean) =
    val comparableIds = Vector(
      (a.orcid, b.orcid),
      (a.openAlexAuthorId, b.openAlexAuthorId),
      (a.dblpPersonKey, b.dblpPersonKey)
    ).collect { case (Some(x), Some(y)) => (x, y) }
    if comparableIds.exists(_ != _) then (false, false)
    else
      val exact = comparableIds.exists(_ == _)
      (
        exact || compatibleName(a.rawName, b.rawName),
        exact ||
          (fullName(a.rawName) && fullName(b.rawName) && compatibleName(a.rawName, b.rawName))
      )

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
        val coauthorsA = x.authors.iterator
          .filterNot(_.position == la.position)
          .map(a => name(a.rawName))
          .filter(_.nonEmpty)
          .toSet
        val coauthorsB = y.authors.iterator
          .filterNot(_.position == ra.position)
          .map(a => name(a.rawName))
          .filter(_.nonEmpty)
          .toSet
        values += "coauthorOverlap" -> jaccard(coauthorsA, coauthorsB)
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
