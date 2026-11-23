package scholarchain.hadoop.dblp

import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.{Attributes, InputSource, SAXException}
import org.xml.sax.helpers.DefaultHandler
import scala.util.matching.Regex

final case class RawAuthor(name: String, orcid: Option[String])
final case class RawEe(url: String, eeType: Option[String])

/** The fields of one DBLP record, as text, in document order. Text is whitespace-collapsed; mixed
  * content (for example `<i>` inside a title) is flattened to its text.
  */
final case class RawRecord(
    element: String,
    recordKey: Option[String],
    mdate: Option[String],
    publtype: Option[String],
    authors: Vector[RawAuthor],
    editors: Vector[String],
    title: Option[String],
    year: Option[String],
    booktitle: Option[String],
    journal: Option[String],
    ees: Vector[RawEe],
    url: Option[String],
    crossref: Option[String],
    stream: Option[String]
)

/** Parses one DBLP record (one top-level element, no DOCTYPE) without any network access and
  * without any DTD or external entity processing.
  *
  * The DTD's character entities (`&ouml;` and the 64 others) are replaced by numeric character
  * references from the bundled table `dblp-entities.tsv` (generated from the DBLP DTD of
  * 2023-06-28) before the text reaches the XML parser, so no DTD is ever loaded. The parser itself
  * runs with DOCTYPE declarations disallowed, external entities and external DTD loading off and
  * secure processing on, so a record carrying `<!DOCTYPE` or `<!ENTITY` (an XXE attempt) is
  * malformed, never expanded. An entity name outside the table is left alone and the parser reports
  * it as undefined.
  *
  * Not thread-safe: create one parser per task.
  */
final class DblpXmlParser:
  private val parser =
    val f = SAXParserFactory.newDefaultInstance()
    f.setNamespaceAware(false)
    f.setValidating(false)
    f.setXIncludeAware(false)
    f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
    f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    f.setFeature("http://xml.org/sax/features/external-general-entities", false)
    f.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
    f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
    f.newSAXParser()

  /** Right(record), or Left(reason) when the text is not a well-formed record. */
  def parse(text: String): Either[String, RawRecord] =
    val handler = new RecordHandler
    parser.reset()
    try
      parser.parse(
        new InputSource(new StringReader(DblpXmlParser.resolveEntities(text))),
        handler
      )
      handler.result.toRight("no record element")
    catch
      case e: SAXException        => Left(DblpXmlParser.describe(e))
      case e: java.io.IOException => Left(DblpXmlParser.describe(e))

object DblpXmlParser:
  /** Entity name to code point, from the bundled DBLP DTD table. */
  val Entities: Map[String, Int] =
    val in = getClass.getResourceAsStream("/scholarchain/hadoop/dblp-entities.tsv")
    require(in != null, "resource dblp-entities.tsv is missing")
    try
      scala.io.Source
        .fromInputStream(in, "UTF-8")
        .getLines()
        .filter(_.nonEmpty)
        .map { l =>
          val Array(n, c) = l.split('\t')
          n -> c.toInt
        }
        .toMap
    finally in.close()

  private val EntityRef: Regex = "&([A-Za-z][A-Za-z0-9]*);".r

  /** Replaces each DTD entity reference by its numeric character reference. */
  def resolveEntities(text: String): String =
    if text.indexOf('&') < 0 then text
    else
      EntityRef.replaceAllIn(
        text,
        m => Regex.quoteReplacement(Entities.get(m.group(1)).fold(m.matched)(cp => s"&#$cp;"))
      )

  private def describe(e: Exception): String =
    val m = Option(e.getMessage).getOrElse(e.getClass.getSimpleName)
    "XML parse error: " + m.linesIterator.take(1).mkString.take(300)

  private val Space: Regex = "\\s+".r
  def collapse(s: String): String = Space.replaceAllIn(s, " ").trim

private final class RecordHandler extends DefaultHandler:
  private var depth = 0
  private var element: String = null
  private var recordKey, mdate, publtype: Option[String] = None
  private var field: String = null
  private var fieldAttrs: Attributes = null
  private val text = new StringBuilder
  private var orcid: Option[String] = None
  private var eeType: Option[String] = None
  private val authors = Vector.newBuilder[RawAuthor]
  private val editors = Vector.newBuilder[String]
  private val ees = Vector.newBuilder[RawEe]
  private var title, year, booktitle, journal, url, crossref, stream: Option[String] = None

  def result: Option[RawRecord] =
    if element == null then None
    else
      Some(
        RawRecord(
          element,
          recordKey,
          mdate,
          publtype,
          authors.result(),
          editors.result(),
          title,
          year,
          booktitle,
          journal,
          ees.result(),
          url,
          crossref,
          stream
        )
      )

  private def attr(a: Attributes, name: String): Option[String] =
    Option(a.getValue(name)).map(_.trim).filter(_.nonEmpty)

  override def startElement(uri: String, local: String, qName: String, a: Attributes): Unit =
    depth += 1
    if depth == 1 then
      element = qName
      recordKey = Option(a.getValue("key")).map(_.trim).filter(_.nonEmpty)
      mdate = attr(a, "mdate")
      publtype = attr(a, "publtype")
    else if depth == 2 then
      field = qName
      text.clear()
      orcid = attr(a, "orcid")
      eeType = attr(a, "type")

  override def characters(ch: Array[Char], s: Int, n: Int): Unit =
    if depth >= 2 then text.appendAll(ch, s, n)

  override def endElement(uri: String, local: String, qName: String): Unit =
    if depth == 2 then
      val v = DblpXmlParser.collapse(text.toString)
      def first(cur: Option[String]): Option[String] = cur.orElse(Some(v).filter(_.nonEmpty))
      field match
        case "author"    => authors += RawAuthor(v, orcid)
        case "editor"    => editors += v
        case "title"     => title = first(title)
        case "year"      => year = first(year)
        case "booktitle" => booktitle = first(booktitle)
        case "journal"   => journal = first(journal)
        case "url"       => url = first(url)
        case "crossref"  => crossref = first(crossref)
        case "stream"    => stream = first(stream)
        case "ee"        => if v.nonEmpty then ees += RawEe(v, eeType)
        case _           => ()
    depth -= 1

  // Anything the parser reports other than well-formedness is a hard failure of the record.
  override def error(e: org.xml.sax.SAXParseException): Unit = throw e
