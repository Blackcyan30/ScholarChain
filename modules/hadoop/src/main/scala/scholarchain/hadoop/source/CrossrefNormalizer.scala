package scholarchain.hadoop.source

import scholarchain.core.ids.{ExternalIds, Normalization, StableIds}
import scholarchain.core.model.*
import scholarchain.hadoop.common.RunContext
import scala.util.control.NonFatal

object CrossrefNormalizer:
  def normalize(raw: String, run: RunContext): Either[NormalizationFailure, NormalizedSource] =
    try
      val root = ujson.read(raw)
      def string(v: ujson.Value, key: String): Option[String] =
        v.objOpt.flatMap(_.get(key)).filter(_ != ujson.Null).map(_.str.trim).filter(_.nonEmpty)
      def array(v: ujson.Value, key: String): Vector[ujson.Value] =
        v.objOpt
          .flatMap(_.get(key))
          .filter(_ != ujson.Null)
          .map(_.arr.toVector)
          .getOrElse(Vector.empty)
      val doiRaw = string(root, "DOI").getOrElse(throw new IllegalArgumentException("missing DOI"))
      val doi = ExternalIds
        .normalizeDoi(doiRaw)
        .fold(e => throw new IllegalArgumentException(e.message), identity)
      val title = array(root, "title")
        .map(_.str.trim)
        .find(_.nonEmpty)
        .getOrElse(throw new IllegalArgumentException("missing title"))
      val normalizedTitle = Normalization.title(title)
      require(normalizedTitle.nonEmpty, "empty normalized title")
      val id = StableIds
        .workId(SourceType.Crossref, doi)
        .fold(e => throw new IllegalArgumentException(e.message), identity)
      val prov = Provenance(
        SourceType.Crossref,
        Vector(doi),
        Some(run.snapshotId),
        run.runId,
        Some(run.policyVersion),
        None
      )
      val institutions = Vector.newBuilder[Institution]
      val authors = array(root, "author").zipWithIndex.map { (author, pos) =>
        val name =
          Vector(string(author, "given"), string(author, "family")).flatten.mkString(" ") match
            case "" =>
              string(author, "name").getOrElse(
                throw new IllegalArgumentException("missing author name")
              )
            case s => s
        val normalized = Normalization.name(name)
        require(normalized.nonEmpty, "empty normalized author name")
        val orcid = string(author, "ORCID").map(s =>
          ExternalIds
            .normalizeOrcid(s)
            .fold(e => throw new IllegalArgumentException(e.message), identity)
        )
        val affiliations = array(author, "affiliation")
          .flatMap(a => string(a, "name"))
          .map { name =>
            val norm = Normalization.name(name)
            require(norm.nonEmpty, "empty normalized affiliation")
            val instId = StableIds.scholarChainInstitutionId(norm, None)
            institutions += Institution(instId, name, None, None, prov)
            instId
          }
          .distinct
        AuthorMention(
          StableIds.mentionId(SourceType.Crossref, doi, pos),
          id,
          pos,
          name,
          normalized,
          orcid,
          None,
          None,
          affiliations,
          prov
        )
      }
      val year = Vector("issued", "published", "published-print", "published-online").iterator
        .flatMap { key =>
          root.objOpt
            .flatMap(_.get(key))
            .iterator
            .flatMap(v =>
              array(v, "date-parts").headOption.iterator
                .flatMap(_.arr.headOption.iterator.map(_.num.toInt))
            )
        }
        .take(1)
        .toVector
        .headOption
      val work = WorkRecord(
        id,
        SourceType.Crossref,
        doi,
        title,
        normalizedTitle,
        year,
        None,
        Some(doi),
        None,
        authors,
        None,
        prov
      )
      val metadata = SourceWorkMetadata(
        id,
        SourceType.Crossref,
        doi,
        Vector(SourceIdentifier("doi", doi)) ++ array(root, "alternative-id").map(v =>
          SourceIdentifier("alternative-id", v.str.trim)
        ),
        Vector.empty,
        string(root, "abstract"),
        prov
      )
      Right(
        NormalizedSource(
          works = Vector(work),
          workMetadata = Vector(metadata),
          institutions = institutions.result().distinct
        )
      )
    catch
      case NonFatal(e) =>
        Left(
          NormalizationFailure(
            RejectReason.MalformedRecord,
            Option(e.getMessage).getOrElse("invalid Crossref record")
          )
        )
