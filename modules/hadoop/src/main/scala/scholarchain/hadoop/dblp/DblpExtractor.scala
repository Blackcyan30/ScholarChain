package scholarchain.hadoop.dblp

import java.nio.charset.Charset
import scala.util.matching.Regex
import scholarchain.core.ids.{ExternalIds, Normalization, StableIds}
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.wire.StrictJson.ReadWriter
import scholarchain.hadoop.common.{JobCounter, RejectFactory, RunContext}

/** One `ee` link of a DBLP record. */
final case class EeLink(url: String, eeType: Option[String]) derives ReadWriter

/** DBLP fields that WorkRecord has no place for. Hadoop-internal, written as the `details` output
  * of J01 with the envelope `recordType` "DblpWorkDetail", `schemaVersion` 1.
  *
  * @param venueLabelField
  *   `booktitle` or `journal`, the element that `venueLabel` came from
  */
final case class DblpWorkDetail(
    workId: String,
    dblpKey: String,
    dblpElement: String,
    publtype: Option[String],
    mdate: Option[String],
    venueLabel: Option[String],
    venueLabelField: Option[String],
    streamKey: Option[String],
    crossref: Option[String],
    ees: Vector[EeLink],
    url: Option[String],
    editors: Vector[String],
    provenance: Provenance
) derives ReadWriter

/** Mapper to reducer value of J01: one accepted record. */
final case class DblpExtraction(work: WorkRecord, detail: DblpWorkDetail, inputLocation: String)
    derives ReadWriter

enum ExtractOutcome:
  /** A valid work; `fieldRejects` are the dropped fields, to be written to the reject output.
    * `repeatedAuthors` and `editorsSkipped` feed the counters of the same names.
    */
  case Accepted(
      extraction: DblpExtraction,
      fieldRejects: Vector[RejectRecord],
      repeatedAuthors: Long,
      editorsSkipped: Long
  )

  /** A rejected record; `counter` is the reason counter to increment besides REJECTED_RECORDS. */
  case Rejected(reject: RejectRecord, counter: JobCounter)

object DblpExtractor:
  /** Record elements kept as works (Q-DBLP-4, manifest `dblp.functional`). */
  val WorkElements: Set[String] = Set(
    "article",
    "inproceedings",
    "proceedings",
    "book",
    "incollection",
    "phdthesis",
    "mastersthesis"
  )

  private val ElementName: Regex = "^<([A-Za-z][A-Za-z0-9_.:-]*)".r
  private val KeyAttr: Regex = "key\\s*=\\s*\"([^\"]*)\"".r
  private val HomonymSuffix: Regex = "\\s+[0-9]{4}$".r
  private val FourDigits: Regex = "^[0-9]{4}$".r

  /** Author name without DBLP's homonym number (`Bing Li 0005` gives `Bing Li`). */
  def plainName(raw: String): String = HomonymSuffix.replaceFirstIn(raw, "")

/** The pure core of J01: record bytes in, an [[ExtractOutcome]] out. No Hadoop types, so every rule
  * is unit-testable. Not thread-safe (it owns an XML parser); one per task.
  */
final class DblpExtractor(run: RunContext, charset: Charset):
  import DblpExtractor.*
  private val parser = new DblpXmlParser
  private val rejects = new RejectFactory(run, SourceType.Dblp)

  private def provenance(dblpKey: String): Provenance =
    Provenance(
      SourceType.Dblp,
      Vector(dblpKey),
      Some(run.snapshotId),
      run.runId,
      Some(run.policyVersion),
      None
    )

  /** @param location
    *   `<file name>@<byte offset>` of the record, independent of the split layout
    */
  def extract(bytes: Array[Byte], length: Int, location: String): ExtractOutcome =
    val text = new String(bytes, 0, length, charset)
    def rej(reason: RejectReason, detail: String, nativeKey: Option[String], c: JobCounter) =
      ExtractOutcome.Rejected(rejects.reject(reason, detail, location, nativeKey, Some(text)), c)

    val startTag = text.take(4000).takeWhile(_ != '>')
    val keyFromTag = KeyAttr.findFirstMatchIn(startTag).map(_.group(1).trim).filter(_.nonEmpty)
    ElementName.findFirstMatchIn(text).map(_.group(1)) match
      case None =>
        rej(
          RejectReason.MalformedRecord,
          "record does not start with an element",
          None,
          JobCounter.MalformedRecords
        )
      case Some(element) if !WorkElements.contains(element) =>
        rej(
          RejectReason.UnsupportedRecordType,
          s"record element <$element> is not a retained work type",
          keyFromTag,
          JobCounter.UnsupportedRecords
        )
      case Some(_) =>
        parser.parse(text) match
          case Left(why) =>
            rej(RejectReason.MalformedRecord, why, keyFromTag, JobCounter.MalformedRecords)
          case Right(raw) => build(raw, text, location)

  /** The element name of a record, for the per-type counters; empty when there is none. */
  def elementOf(bytes: Array[Byte], length: Int): String =
    ElementName
      .findFirstMatchIn(new String(bytes, 0, math.min(length, 100), charset))
      .fold("")(_.group(1))

  private def build(raw: RawRecord, text: String, location: String): ExtractOutcome =
    def rej(reason: RejectReason, detail: String, c: JobCounter) =
      ExtractOutcome.Rejected(
        rejects.reject(reason, detail, location, raw.recordKey, Some(text)),
        c
      )

    raw.recordKey match
      case None =>
        rej(
          RejectReason.MissingRequiredField,
          "key attribute is missing",
          JobCounter.MissingKeyRecords
        )
      case Some(dblpKey) if !ExternalIds.isDblpRecordKey(dblpKey) =>
        rej(
          RejectReason.InvalidIdentifier,
          s"key '$dblpKey' is not a DBLP record key",
          JobCounter.InvalidIdentifierRecords
        )
      case Some(dblpKey) =>
        val title = raw.title.getOrElse("")
        val normalizedTitle = Normalization.title(title)
        if normalizedTitle.isEmpty then
          rej(
            RejectReason.MissingRequiredField,
            "title is missing or empty",
            JobCounter.MissingFieldRecords
          )
        else if raw.authors.exists(a => Normalization.name(plainName(a.name)).isEmpty) then
          rej(
            RejectReason.MissingRequiredField,
            "an author name is empty",
            JobCounter.MissingFieldRecords
          )
        else buildValid(raw, dblpKey, title, normalizedTitle, text, location)

  private def buildValid(
      raw: RawRecord,
      dblpKey: String,
      title: String,
      normalizedTitle: String,
      text: String,
      location: String
  ): ExtractOutcome =
    val prov = provenance(dblpKey)
    val drops = Vector.newBuilder[RejectRecord]
    def drop(reason: RejectReason, detail: String, what: String): Unit =
      drops += rejects.reject(reason, detail, s"$location#$what", Some(dblpKey), None)

    val workId = StableIds
      .workId(SourceType.Dblp, dblpKey)
      .fold(e => throw new IllegalStateException(e.message), identity)
    val year = raw.year.flatMap {
      case y if FourDigits.matches(y) => Some(y.toInt)
      case y                          =>
        drop(
          RejectReason.ContractViolation,
          s"year '$y' is not four digits; kept as absent",
          "year"
        )
        None
    }
    val venueId = StableIds.venueIdFromDblpRecordKey(dblpKey).toOption.flatten
    val doi =
      raw.ees.iterator.map(e => ExternalIds.normalizeDoi(e.url)).collectFirst { case Right(d) => d }
    val arxiv = raw.ees.iterator
      .filter(e => e.url.toLowerCase(java.util.Locale.ROOT).contains("arxiv.org/abs/"))
      .map(e => ExternalIds.normalizeArxiv(e.url))
      .collectFirst { case Right(a) => a }

    val seen = scala.collection.mutable.Set.empty[String]
    var repeated = 0L
    val mentions = raw.authors.zipWithIndex.map { (a, i) =>
      if !seen.add(a.name) then repeated += 1
      val orcid = a.orcid.flatMap { o =>
        ExternalIds.normalizeOrcid(o) match
          case Right(n)  => Some(n)
          case Left(err) =>
            drop(
              RejectReason.InvalidIdentifier,
              s"ORCID dropped from author $i: ${err.message}",
              s"author$i"
            )
            None
      }
      AuthorMention(
        mentionId = StableIds.mentionId(SourceType.Dblp, dblpKey, i),
        workId = workId,
        position = i,
        rawName = a.name,
        normalizedName = Normalization.name(plainName(a.name)),
        orcid = orcid,
        dblpPersonKey = None,
        openAlexAuthorId = None,
        institutionIds = Vector.empty,
        provenance = prov
      )
    }
    val work = WorkRecord(
      workId = workId,
      source = SourceType.Dblp,
      sourceRecordId = dblpKey,
      title = title,
      normalizedTitle = normalizedTitle,
      year = year,
      venueId = venueId,
      doi = doi,
      arxivId = arxiv,
      authors = mentions,
      abstractTextRef = None,
      provenance = prov
    )
    val (label, labelField) = (raw.booktitle, raw.journal) match
      case (Some(b), _)    => (Some(b), Some("booktitle"))
      case (None, Some(j)) => (Some(j), Some("journal"))
      case _               => (None, None)
    val detail = DblpWorkDetail(
      workId = workId,
      dblpKey = dblpKey,
      dblpElement = raw.element,
      publtype = raw.publtype,
      mdate = raw.mdate,
      venueLabel = label,
      venueLabelField = labelField,
      streamKey = raw.stream,
      crossref = raw.crossref,
      ees = raw.ees.map(e => EeLink(e.url, e.eeType)),
      url = raw.url,
      editors = raw.editors,
      provenance = prov
    )
    Validation.validate(work) match
      case Left(errs) =>
        ExtractOutcome.Rejected(
          rejects.reject(
            RejectReason.ContractViolation,
            "WorkRecord failed validation: " + errs.take(5).map(_.render).mkString("; "),
            location,
            Some(dblpKey),
            Some(text)
          ),
          JobCounter.SchemaFailureRecords
        )
      case Right(valid) =>
        ExtractOutcome.Accepted(
          DblpExtraction(valid, detail, location),
          drops.result(),
          repeated,
          raw.editors.size.toLong
        )
