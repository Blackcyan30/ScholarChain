package scholarchain.hadoop.source

import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.xml.sax.{InputSource, SAXParseException}
import org.xml.sax.helpers.DefaultHandler
import scala.util.control.NonFatal
import scholarchain.core.ids.{ExternalIds, StableIds}
import scholarchain.core.model.*
import scholarchain.hadoop.common.RunContext

/** Normalizes a single public ORCID record without treating it as a resolved identity. */
object OrcidNormalizer:
  private val base = "http://www.orcid.org/ns/"
  private case class Bad(reason: RejectReason, detail: String) extends RuntimeException(detail)

  private def children(e: Element, ns: String, name: String): Vector[Element] =
    val nodes = e.getChildNodes
    (0 until nodes.getLength).iterator
      .map(nodes.item)
      .collect {
        case x: Element if x.getNamespaceURI == base + ns && x.getLocalName == name => x
      }
      .toVector
  private def child(e: Element, ns: String, name: String): Option[Element] =
    children(e, ns, name).headOption
  private def value(e: Element): Option[String] =
    Option(e.getTextContent).map(_.trim).filter(_.nonEmpty)
  private def text(e: Element, ns: String, name: String): Option[String] =
    child(e, ns, name).flatMap(value)
  private def descendants(e: Element, ns: String, name: String): Vector[Element] =
    val nodes = e.getElementsByTagNameNS(base + ns, name)
    (0 until nodes.getLength).iterator.map(nodes.item).collect { case x: Element => x }.toVector

  private def parse(raw: String): Element =
    val f = DocumentBuilderFactory.newInstance()
    f.setNamespaceAware(true)
    f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    f.setFeature("http://xml.org/sax/features/external-general-entities", false)
    f.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
    f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
    f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
    f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
    f.setXIncludeAware(false)
    f.setExpandEntityReferences(false)
    val builder = f.newDocumentBuilder()
    builder.setErrorHandler(new DefaultHandler:
      override def error(e: SAXParseException): Unit = throw e
      override def fatalError(e: SAXParseException): Unit = throw e)
    builder.parse(new InputSource(new StringReader(raw))).getDocumentElement

  def normalize(raw: String, run: RunContext): Either[NormalizationFailure, NormalizedSource] =
    try
      val root = parse(raw)
      if root.getNamespaceURI != base + "record" || root.getLocalName != "record" then
        throw Bad(RejectReason.MalformedRecord, "expected ORCID record")
      val rawId = child(root, "common", "orcid-identifier")
        .flatMap(text(_, "common", "path"))
        .getOrElse(throw Bad(RejectReason.MissingRequiredField, "missing ORCID path"))
      val id = ExternalIds
        .normalizeOrcid(rawId)
        .fold(
          e => throw Bad(RejectReason.InvalidIdentifier, e.message),
          identity
        )
      val provenance = Provenance(
        SourceType.Orcid,
        Vector(id),
        Some(run.snapshotId),
        run.runId,
        Some(run.policyVersion),
        None
      )
      val person = child(root, "person", "person")
      val name = person.flatMap(child(_, "person", "name"))
      val givenName = name.flatMap(text(_, "personal-details", "given-names"))
      val family = name.flatMap(text(_, "personal-details", "family-name"))
      val combined = Option(Vector(givenName, family).flatten.mkString(" ")).filter(_.nonEmpty)
      val credit = name.flatMap(text(_, "personal-details", "credit-name"))
      val variants = (combined.toVector ++ credit.toVector ++ person.toVector.flatMap(p =>
        descendants(p, "other-name", "other-name").flatMap(text(_, "other-name", "content"))
      )).distinct
      val identifiers = Vector(SourceIdentifier("orcid", id)) ++ person.toVector.flatMap(p =>
        descendants(p, "external-identifier", "external-identifier").flatMap { x =>
          for
            kind <- text(x, "common", "external-id-type")
            value <- text(x, "common", "external-id-value")
          yield SourceIdentifier(kind, value)
        }
      )
      val activities = child(root, "activities", "activities-summary")
      val organizations = activities.toVector.flatMap(a =>
        descendants(a, "employment", "employment-summary")
          .flatMap(x => child(x, "common", "organization"))
      )
      val affiliations = organizations.flatMap(text(_, "common", "name")).distinct
      val organizationIdentifiers = organizations.flatMap { org =>
        child(org, "common", "disambiguated-organization").toVector.flatMap { d =>
          for
            kind <- text(d, "common", "disambiguation-source").toVector
            value <- text(d, "common", "disambiguated-organization-identifier").toVector
            if !kind.equalsIgnoreCase("ROR")
          yield SourceIdentifier("organization:" + kind.toLowerCase(java.util.Locale.ROOT), value)
        }
      }.distinct
      val institutions = organizations
        .flatMap { org =>
          child(org, "common", "disambiguated-organization").toVector.flatMap { d =>
            if text(d, "common", "disambiguation-source").exists(_.equalsIgnoreCase("ROR")) then
              val rawRor = text(d, "common", "disambiguated-organization-identifier")
                .getOrElse(throw Bad(RejectReason.MissingRequiredField, "missing ROR"))
              val ror = ExternalIds
                .normalizeRor(rawRor)
                .fold(e => throw Bad(RejectReason.InvalidIdentifier, e.message), identity)
              val name = text(org, "common", "name")
                .getOrElse(
                  throw Bad(RejectReason.MissingRequiredField, "missing organization name")
                )
              Vector(
                Institution(
                  StableIds.institutionIdFromRor(ror).toOption.get,
                  name,
                  Some(ror),
                  child(org, "common", "address").flatMap(text(_, "common", "country")),
                  provenance
                )
              )
            else Vector.empty
          }
        }
        .distinctBy(_.institutionId)
      val assertions = activities.toVector.flatMap(a =>
        descendants(a, "work", "work-summary").map { w =>
          val code = w.getAttribute("put-code").trim
          if !code.matches("[1-9][0-9]*") then
            throw Bad(RejectReason.InvalidIdentifier, "invalid work put-code")
          val workIdentifiers = child(w, "common", "external-ids").toVector
            .flatMap(ids =>
              children(ids, "common", "external-id").flatMap { x =>
                for
                  kind <- text(x, "common", "external-id-type")
                  value <- text(x, "common", "external-id-value")
                yield OrcidWorkIdentifier(
                  kind,
                  value,
                  text(x, "common", "external-id-relationship")
                )
              }
            )
            .distinct
          val workIds = workIdentifiers
            .filter(_.relationship.contains("self"))
            .flatMap { i =>
              i.kind.toLowerCase(java.util.Locale.ROOT) match
                case "doi"   => StableIds.workId(SourceType.Crossref, i.value).toOption
                case "arxiv" => StableIds.workId(SourceType.Arxiv, i.value).toOption
                case _       => None
            }
            .distinct
          OrcidWorkAssertion(
            OrcidWorkAssertion.id(id, code),
            id,
            code,
            child(w, "work", "title").flatMap(text(_, "common", "title")),
            workIdentifiers,
            workIds,
            provenance
          )
        }
      )
      if assertions.map(_.putCode).distinct.size != assertions.size then
        throw Bad(RejectReason.MalformedRecord, "duplicate work put-code")
      val author = SourceAuthorObservation(
        SourceAuthorObservation.id(SourceType.Orcid, id),
        SourceType.Orcid,
        id,
        credit.orElse(combined),
        variants,
        (identifiers ++ organizationIdentifiers).distinct,
        affiliations,
        institutions.map(_.institutionId),
        Vector.empty,
        assertions.flatMap(_.workIds).distinct,
        provenance
      )
      Right(
        NormalizedSource(
          authorObservations = Vector(author),
          orcidWorkAssertions = assertions,
          institutions = institutions
        )
      )
    catch
      case b: Bad      => Left(NormalizationFailure(b.reason, b.detail))
      case NonFatal(e) =>
        Left(
          NormalizationFailure(
            RejectReason.MalformedRecord,
            Option(e.getMessage).getOrElse("invalid XML")
          )
        )
