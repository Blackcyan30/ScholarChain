package scholarchain.rag.semantic

import scholarchain.core.ids.ExportHashFields
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, Validator}

/** Supply an abstract only after checking the source's text-use permissions. */
final case class PermittedAbstract(sourcePointer: String, text: String)

/** Deterministic Phase 8 templates, with exact statistics supplied as graph records. */
final class SemanticTemplates(maxEntries: Int):
  require(maxEntries > 0, "section limit must be positive")

  private def validate[T: Validator](record: T): Unit =
    require(record != null && Validation.errors(record).isEmpty, "invalid source record")

  private def ordered[T: Validator](records: Vector[T], id: T => String): Vector[T] =
    require(records != null && records.size <= maxEntries, "source section exceeds limit")
    records.foreach(validate(_))
    require(records.map(id).distinct.size == records.size, "duplicate source ID")
    records.sortBy(id)

  private def quoted(text: String): String = ujson.write(ujson.Str(SemanticText.normalize(text)))

  private def period(window: YearWindow): String = s"Period ${window.start} to ${window.end}."

  private def paperLabel(work: WorkRecord): String =
    s"${quoted(work.title)}${work.year.fold("")(year => s" ($year)")}"

  private def section(title: String, values: Vector[String]): Vector[String] =
    if values.isEmpty then Vector.empty else Vector(s"$title ${values.mkString("; ")}.")

  private def worksWithin(works: Vector[WorkRecord], window: YearWindow): Vector[WorkRecord] =
    val records = ordered(works, _.workId)
    require(records.forall(_.year.forall(window.contains)), "work outside the selected period")
    records

  private def rendered(
      kind: DocumentType,
      entityId: String,
      window: YearWindow,
      version: String,
      lines: Vector[String],
      sources: Vector[Provenance],
      extraPointers: Vector[String] = Vector.empty
  ): RenderedDocument =
    val pointers = (sources.flatMap(_.sourceRecordIds) ++ extraPointers).distinct.sorted
    require(
      pointers.nonEmpty && pointers.forall(p =>
        p != null && !p.isBlank && ExportHashFields.valid(p)
      ),
      "invalid source pointers"
    )
    RenderedDocument(
      kind,
      entityId,
      window,
      version,
      SemanticText.normalize(lines.mkString("\n")),
      pointers
    )

  def researcher(
      researcher: CanonicalResearcher,
      window: YearWindow,
      works: Vector[WorkRecord],
      topics: Vector[Topic],
      institutions: Vector[Institution],
      metrics: Option[ResearcherMetrics]
  ): RenderedDocument =
    validate(researcher)
    val papers = worksWithin(works, window)
    val subjects = ordered(topics, _.topicId)
    val affiliations = ordered(institutions, _.institutionId)
    metrics.foreach { metric =>
      validate(metric)
      require(
        metric.researcherId == researcher.researcherId && metric.windowStartYear == window.start &&
          metric.windowEndYear == window.end,
        "researcher metrics do not match the profile and period"
      )
    }
    val counts = metrics.toVector.map(m =>
      s"Graph run ${m.provenance.runId} records ${m.publicationCount} publications and ${m.distinctCoauthorCount} distinct coauthors."
    )
    rendered(
      DocumentType.ResearcherProfile,
      researcher.researcherId,
      window,
      "researcher-profile-v1",
      Vector(s"Researcher ${quoted(researcher.displayName)}.", period(window)) ++
        section("Selected topics", subjects.map(t => quoted(t.label))) ++
        section("Selected institutions", affiliations.map(i => quoted(i.name))) ++
        section("Representative publications", papers.map(paperLabel)) ++ counts,
      Vector(researcher.provenance) ++ papers.map(_.provenance) ++ subjects.map(_.provenance) ++
        affiliations.map(_.provenance) ++ metrics.map(_.provenance)
    )

  def community(
      size: CommunitySize,
      works: Vector[WorkRecord],
      topics: Vector[Topic],
      institutions: Vector[Institution]
  ): RenderedDocument =
    validate(size)
    val window = YearWindow(size.windowStartYear, size.windowEndYear)
    val papers = worksWithin(works, window)
    val subjects = ordered(topics, _.topicId)
    val affiliations = ordered(institutions, _.institutionId)
    rendered(
      DocumentType.CommunitySummary,
      size.communityId,
      window,
      "collaboration-community-v1",
      Vector(
        s"Collaboration community ${size.communityId}.",
        period(window),
        s"Graph run ${size.provenance.runId} records ${size.memberCount} members."
      ) ++ section("Selected topics", subjects.map(t => quoted(t.label))) ++
        section("Selected institutions", affiliations.map(i => quoted(i.name))) ++
        section("Representative publications", papers.map(paperLabel)),
      Vector(size.provenance) ++ papers.map(_.provenance) ++ subjects.map(_.provenance) ++
        affiliations.map(_.provenance)
    )

  def path(
      path: PathEvidence,
      supportingEdges: Vector[CoauthorEdge],
      researchers: Vector[CanonicalResearcher]
  ): RenderedDocument =
    validate(path)
    require(path.researcherIds.size <= maxEntries, "path exceeds section limit")
    val edges = ordered(supportingEdges, _.edgeId).map(e => e.edgeId -> e).toMap
    require(
      edges.keySet == path.coauthorEdgeIds.toSet,
      "path support must match its referenced edges"
    )
    val people = ordered(researchers, _.researcherId).map(r => r.researcherId -> r).toMap
    require(people.keySet.subsetOf(path.researcherIds.toSet), "unrelated researcher label")
    path.coauthorEdgeIds.zip(path.researcherIds.zip(path.researcherIds.drop(1))).foreach {
      case (edgeId, (from, to)) =>
        val edge = edges(edgeId)
        require(
          Set(edge.researcherA, edge.researcherB) == Set(from, to) &&
            edge.windowStartYear == path.windowStartYear && edge.windowEndYear == path.windowEndYear,
          "path edge endpoints or window do not match"
        )
    }
    val labels = path.researcherIds.map(id => people.get(id).fold(id)(r => quoted(r.displayName)))
    val window = YearWindow(path.windowStartYear, path.windowEndYear)
    rendered(
      DocumentType.CollaborationPath,
      path.evidenceId,
      window,
      "collaboration-path-v1",
      Vector(s"Verified coauthor path ${labels.mkString(" -> ")}.", period(window)),
      Vector(path.provenance) ++ supportingEdges.map(_.provenance) ++ researchers.map(_.provenance),
      Vector(path.sourceUri)
    )

  def paper(
      work: WorkRecord,
      window: YearWindow,
      abstractText: Option[PermittedAbstract]
  ): RenderedDocument =
    worksWithin(Vector(work), window)
    abstractText.foreach(a =>
      require(work.abstractTextRef.contains(a.sourcePointer), "abstract source does not match work")
    )
    rendered(
      DocumentType.PaperAbstract,
      work.workId,
      window,
      "paper-abstract-v1",
      Vector(s"Representative publication ${paperLabel(work)}.", period(window)) ++
        abstractText.map(a => s"Permitted abstract ${quoted(a.text)}."),
      Vector(work.provenance),
      abstractText.toVector.map(_.sourcePointer)
    )

  def topicOrInstitution(
      subject: Either[Topic, Institution],
      window: YearWindow,
      works: Vector[WorkRecord]
  ): RenderedDocument =
    val (id, description, provenance) = subject match
      case Left(topic) =>
        validate(topic)
        (topic.topicId, s"Topic ${quoted(topic.label)}.", topic.provenance)
      case Right(institution) =>
        validate(institution)
        (
          institution.institutionId,
          s"Institution ${quoted(institution.name)}.",
          institution.provenance
        )
    val papers = worksWithin(works, window)
    rendered(
      DocumentType.TopicInstitutionSummary,
      id,
      window,
      "topic-institution-summary-v1",
      Vector(description, period(window)) ++ section(
        "Representative publications",
        papers.map(paperLabel)
      ),
      Vector(provenance) ++ papers.map(_.provenance)
    )
