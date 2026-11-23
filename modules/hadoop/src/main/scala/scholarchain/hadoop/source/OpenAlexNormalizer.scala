package scholarchain.hadoop.source

import scala.util.control.NonFatal
import scholarchain.core.ids.{ExternalIds, Normalization, StableIds}
import scholarchain.core.model.*
import scholarchain.hadoop.common.RunContext

/** Pure normalization of one OpenAlex JSON entity. */
object OpenAlexNormalizer:
  private case class Bad(reason: RejectReason, detail: String) extends RuntimeException(detail)
  private def fail(message: String): Nothing = throw Bad(RejectReason.MalformedRecord, message)
  private def field(v: ujson.Value, key: String): Option[ujson.Value] = v match
    case o: ujson.Obj => o.value.get(key).filter(_ != ujson.Null)
    case _            => fail("expected object")
  private def string(v: ujson.Value): String = v match
    case ujson.Str(s) if s.trim.nonEmpty => s.trim
    case _                               => fail("expected nonempty string")
  private def text(v: ujson.Value, key: String): Option[String] = field(v, key).map(string)
  private def array(v: ujson.Value, key: String): Vector[ujson.Value] = field(v, key) match
    case None               => Vector.empty
    case Some(a: ujson.Arr) => a.value.toVector
    case _                  => fail(s"$key must be an array")
  private def required(v: ujson.Value, key: String): String = text(v, key).getOrElse(
    throw Bad(RejectReason.MissingRequiredField, s"missing $key")
  )
  private def id(raw: String, kind: Char): String =
    ExternalIds
      .normalizeOpenAlex(raw, Set(kind))
      .fold(
        e => throw Bad(RejectReason.InvalidIdentifier, e.message),
        identity
      )
  private def optId(v: ujson.Value, key: String, kind: Char): Option[String] =
    text(v, key).map(id(_, kind))
  private def orcid(s: String): String = ExternalIds
    .normalizeOrcid(s)
    .fold(
      e => throw Bad(RejectReason.InvalidIdentifier, e.message),
      identity
    )
  private def prov(key: String, run: RunContext): Provenance =
    Provenance(
      SourceType.OpenAlex,
      Vector(key),
      Some(run.snapshotId),
      run.runId,
      Some(run.policyVersion),
      None
    )
  private def institution(v: ujson.Value, p: Provenance): Institution =
    val key = id(required(v, "id"), 'I')
    val ror = text(v, "ror").map(s =>
      ExternalIds
        .normalizeRor(s)
        .fold(e => throw Bad(RejectReason.InvalidIdentifier, e.message), identity)
    )
    Institution(
      StableIds.institutionIdFromOpenAlex(key).toOption.get,
      required(v, "display_name"),
      ror,
      text(v, "country_code"),
      p
    )
  private def topic(v: ujson.Value, p: Provenance): Topic =
    val key = id(required(v, "id"), 'T')
    val label = required(v, "display_name")
    Topic(
      StableIds.topicIdFromOpenAlex(key).toOption.get,
      label,
      Normalization.label(label),
      None,
      p
    )
  private def ids(v: ujson.Value): Vector[SourceIdentifier] = field(v, "ids") match
    case None               => Vector.empty
    case Some(o: ujson.Obj) =>
      o.value.toVector.sortBy(_._1).flatMap {
        case (k, ujson.Str(s)) if s.trim.nonEmpty => Vector(SourceIdentifier(k, s.trim))
        case _                                    => Vector.empty
      }
    case _ => fail("ids must be an object")
  private def abstractText(v: ujson.Value): Option[String] =
    field(v, "abstract_inverted_index") match
      case None               => None
      case Some(o: ujson.Obj) =>
        val words = o.value.toVector
          .flatMap { (word, positions) =>
            if word.trim.isEmpty then fail("empty abstract word")
            positions match
              case a: ujson.Arr =>
                a.value.toVector.map {
                  case ujson.Num(n) if n.isWhole && n >= 0 && n <= 1000000 => (n.toInt, word)
                  case _ => fail("invalid abstract position")
                }
              case _ => fail("invalid abstract positions")
          }
          .sortBy(_._1)
        if words.map(_._1) != words.indices.toVector then fail("noncontiguous abstract positions")
        Option(words.map(_._2).mkString(" ")).filter(_.nonEmpty)
      case _ => fail("invalid abstract inverted index")
  private def parse(raw: String)(
      f: ujson.Value => NormalizedSource
  ): Either[NormalizationFailure, NormalizedSource] =
    try Right(f(ujson.read(raw)))
    catch
      case b: Bad      => Left(NormalizationFailure(b.reason, b.detail))
      case NonFatal(e) =>
        Left(
          NormalizationFailure(
            RejectReason.MalformedRecord,
            Option(e.getMessage).getOrElse("invalid JSON")
          )
        )

  def work(raw: String, run: RunContext): Either[NormalizationFailure, NormalizedSource] =
    parse(raw) { v =>
      val key = id(required(v, "id"), 'W')
      val p = prov(key, run)
      val workId = StableIds.workId(SourceType.OpenAlex, key).toOption.get
      val title = required(v, "title")
      val year = field(v, "publication_year").map {
        case ujson.Num(n) if n.isWhole && n >= 0 && n <= 9999 => n.toInt
        case _                                                => fail("invalid publication_year")
      }
      val doi = text(v, "doi").map(s =>
        ExternalIds
          .normalizeDoi(s)
          .fold(e => throw Bad(RejectReason.InvalidIdentifier, e.message), identity)
      )
      val affiliations = array(v, "authorships").map(a => array(a, "institutions"))
      val institutions = affiliations.flatten.map(institution(_, p)).distinctBy(_.institutionId)
      val authors = array(v, "authorships").zipWithIndex.map { (a, position) =>
        val author = field(a, "author").getOrElse(fail("missing author"))
        val name = text(a, "raw_author_name")
          .orElse(text(author, "display_name"))
          .getOrElse(throw Bad(RejectReason.MissingRequiredField, "missing author name"))
        AuthorMention(
          StableIds.mentionId(SourceType.OpenAlex, key, position),
          workId,
          position,
          name,
          Normalization.name(name),
          text(author, "orcid").map(orcid),
          None,
          optId(author, "id", 'A'),
          affiliations(position).map(i =>
            StableIds.institutionIdFromOpenAlex(id(required(i, "id"), 'I')).toOption.get
          ),
          p
        )
      }
      val workAffiliations = array(v, "authorships").zipWithIndex.flatMap { (a, position) =>
        val names = array(a, "raw_affiliation_strings").map(string)
        Option.when(names.nonEmpty)(
          SourceWorkAffiliation(
            workId,
            authors(position).mentionId,
            position,
            SourceType.OpenAlex,
            key,
            names,
            p
          )
        )
      }
      val topics = array(v, "topics").map(topic(_, p)).distinctBy(_.topicId)
      val venue = field(v, "primary_location")
        .flatMap(field(_, "source"))
        .flatMap(text(_, "id"))
        .map(s =>
          StableIds
            .venueIdFromOpenAlex(s)
            .fold(e => throw Bad(RejectReason.InvalidIdentifier, e.message), identity)
        )
      val w = WorkRecord(
        workId,
        SourceType.OpenAlex,
        key,
        title,
        Normalization.title(title),
        year,
        venue,
        doi,
        None,
        authors,
        None,
        p
      )
      val alternateDois = array(v, "locations")
        .flatMap(text(_, "landing_page_url"))
        .flatMap(s => ExternalIds.normalizeDoi(s).toOption.map(SourceIdentifier("doi", _)))
      val metadata = SourceWorkMetadata(
        workId,
        SourceType.OpenAlex,
        key,
        (ids(v) ++ alternateDois).distinct,
        topics.map(_.topicId),
        abstractText(v),
        p
      )
      NormalizedSource(
        works = Vector(w),
        workMetadata = Vector(metadata),
        workAffiliations = workAffiliations,
        institutions = institutions,
        topics = topics
      )
    }

  def author(raw: String, run: RunContext): Either[NormalizationFailure, NormalizedSource] =
    parse(raw) { v =>
      val key = id(required(v, "id"), 'A')
      val p = prov(key, run)
      val institutions = (array(v, "last_known_institutions") ++
        array(v, "affiliations").flatMap(field(_, "institution")))
        .map(institution(_, p))
        .distinctBy(_.institutionId)
      val topics = array(v, "topics").map(topic(_, p)).distinctBy(_.topicId)
      val identifiers = (Vector(SourceIdentifier("openalex", key)) ++ ids(v) ++
        text(v, "orcid").map(s => SourceIdentifier("orcid", orcid(s)))).distinct
      val names = (array(v, "display_name_alternatives") ++ array(v, "raw_author_names"))
        .map(string)
        .distinct
      val observation = SourceAuthorObservation(
        SourceAuthorObservation.id(SourceType.OpenAlex, key),
        SourceType.OpenAlex,
        key,
        text(v, "display_name"),
        names,
        identifiers,
        institutions.map(_.name),
        institutions.map(_.institutionId),
        topics.map(_.topicId),
        Vector.empty,
        p
      )
      NormalizedSource(
        authorObservations = Vector(observation),
        institutions = institutions,
        topics = topics
      )
    }
