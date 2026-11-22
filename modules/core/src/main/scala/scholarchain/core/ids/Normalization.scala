package scholarchain.core.ids

import java.text.Normalizer
import java.util.Locale

/** Text normalization shared by titles, names and labels.
  *
  * text(s):
  *   1. Unicode NFKD
  *   2. remove combining marks (\p{M})
  *   3. lowercase with Locale.ROOT
  *   4. replace every run of characters that are neither letters (\p{L}) nor digits (\p{N}) with
  *      one space
  *   5. trim
  *
  * Example: " Efficient Graph-Processing: Pregel!" -> "efficient graph processing pregel". Markup
  * removal (for example DBLP's inline <i> or <sub>) is the producer's job before this step.
  */
object Normalization:
  private val Marks = "\\p{M}+".r
  private val NonAlnum = "[^\\p{L}\\p{N}]+".r

  def text(s: String): String =
    val decomposed = Normalizer.normalize(s, Normalizer.Form.NFKD)
    val unmarked = Marks.replaceAllIn(decomposed, "")
    NonAlnum.replaceAllIn(unmarked.toLowerCase(Locale.ROOT), " ").trim

  def title(s: String): String = text(s)
  def name(s: String): String = text(s)
  def label(s: String): String = text(s)
