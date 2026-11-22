package scholarchain.entityresolution

import java.net.URI
import java.util.Locale
import java.util.regex.Matcher
import scala.util.Try
import scholarchain.core.ids.Normalization

object MatchNormalization:
  private val InlineMarkup =
    "(?i)</?(?:i|b|em|strong|sup|sub|tt|span|sc|small|italic|bold|monospace)(?:\\s+[^<>]*?)?\\s*/?>".r
  private val Entity = "&(#x[0-9a-fA-F]{1,6}|#[0-9]{1,7}|[a-zA-Z]{2,8});".r
  private val NamedEntities = Map(
    "amp" -> "&",
    "lt" -> "<",
    "gt" -> ">",
    "apos" -> "'",
    "quot" -> "\"",
    "nbsp" -> " "
  )

  def title(raw: String): String =
    val text = InlineMarkup.replaceAllIn(raw, "")
    Normalization.title(
      Entity.replaceAllIn(
        text,
        hit =>
          val key = hit.group(1)
          val decoded = if key.startsWith("#") then numericEntity(key) else NamedEntities.get(key)
          Matcher.quoteReplacement(decoded.getOrElse(hit.matched))
      )
    )

  private def numericEntity(key: String): Option[String] =
    val hex = key.startsWith("#x")
    Try(Integer.parseInt(key.drop(if hex then 2 else 1), if hex then 16 else 10)).toOption
      .filter(cp => Character.isValidCodePoint(cp) && !(cp >= 0xd800 && cp <= 0xdfff))
      .map(cp => new String(Character.toChars(cp)))

  def name(raw: String): String =
    raw.split(",", -1).map(Normalization.name) match
      case Array(last, first) if last.nonEmpty && first.nonEmpty => s"$first $last"
      case _                                                     => Normalization.name(raw)

  private[entityresolution] def tokens(normalized: String): Vector[String] =
    normalized.split(' ').iterator.filter(_.nonEmpty).toVector

  private def initial(token: String): Boolean = token.codePointCount(0, token.length) == 1

  def compatibleName(left: String, right: String): Boolean =
    val a = tokens(name(left))
    val b = tokens(name(right))
    def aligned(x: Vector[String], y: Vector[String]): Boolean =
      x.size >= 2 && x.size == y.size && x.last == y.last &&
        x.init.zip(y.init).forall { (l, r) =>
          l == r || ((initial(l) || initial(r)) && l.codePointAt(0) == r.codePointAt(0))
        }
    a.nonEmpty && (a == b || aligned(a, b) ||
      (a.size == 2 && b.size == 2 && (aligned(a.reverse, b) || aligned(a, b.reverse))))

  private[entityresolution] def fullName(raw: String): Boolean =
    tokens(name(raw)).count(token => !initial(token)) >= 2

  private val Zenodo = "/records?/([1-9][0-9]*)/?".r
  private val Hal = "/([a-z][a-z0-9]*-[0-9]+(?:v[1-9][0-9]*)?)/?".r
  private val Handle = "/([1-9][0-9]*(?:\\.[0-9]+)*/[a-zA-Z0-9._~-]+)".r

  /** Accepts item URLs on supported persistent repositories. Host and known route aliases are
    * normalized, whereas item IDs retain their case and version. No redirects are followed.
    */
  def repositoryUrl(raw: String): Option[String] =
    Try(URI.create(raw.strip())).toOption.flatMap { uri =>
      val scheme = Option(uri.getScheme).map(_.toLowerCase(Locale.ROOT))
      val host = Option(uri.getHost).map(_.toLowerCase(Locale.ROOT))
      val clean = Set("http", "https").exists(scheme.contains) && uri.getRawUserInfo == null &&
        uri.getPort == -1 && uri.getRawQuery == null && uri.getRawFragment == null
      Option.when(clean)(host).flatten.flatMap { h =>
        (h, uri.getRawPath) match
          case ("zenodo.org", Zenodo(id)) => Some(s"https://zenodo.org/records/$id")
          case ("hal.science" | "hal.archives-ouvertes.fr", Hal(id)) =>
            Some(s"https://hal.science/$id")
          case ("hdl.handle.net", Handle(id)) => Some(s"https://hdl.handle.net/$id")
          case _                              => None
      }
    }
