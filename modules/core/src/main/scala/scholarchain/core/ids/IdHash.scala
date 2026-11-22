package scholarchain.core.ids

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.Normalizer
import java.util.HexFormat

/** The one hashing scheme behind every hashed stable ID.
  *
  * digest(domain, fields):
  *   1. input = domain + U+001F + fields.mkString(U+001F)
  *   2. bytes = UTF-8 encoding of input
  *   3. SHA-256 over bytes
  *   4. lowercase hexadecimal, first 32 characters (128 bits)
  *
  * The domain tag (for example `scholarchain/coauthor-edge/v1`) separates ID families and carries
  * the formula version. No field may contain U+001F. Optional fields are encoded as the empty
  * string, so a present optional value must never be empty. Variable-length lists are encoded as
  * their element count followed by the elements, so no two field lists share an encoding.
  */
object IdHash:
  val Separator: Char = '\u001f'
  val HexLength: Int = 32

  def digest(domain: String, fields: Seq[String]): String =
    require(!domain.contains(Separator), "domain must not contain U+001F")
    fields.foreach(f =>
      require(!f.contains(Separator), s"ID field must not contain U+001F: '${f.take(40)}'")
    )
    val input = (domain +: fields).mkString(Separator.toString)
    sha256Hex(input).take(HexLength)

  /** Full 64-character lowercase hex SHA-256 of the UTF-8 bytes of s. */
  def sha256Hex(s: String): String =
    val md = MessageDigest.getInstance("SHA-256")
    HexFormat.of().formatHex(md.digest(s.getBytes(StandardCharsets.UTF_8)))

  /** Text hash used by chunk and claim IDs: `sha256:` + 64 lowercase hex of the UTF-8 bytes of the
    * Unicode NFC form of the text. No other normalization (case and whitespace are kept).
    */
  def textHash(text: String): String =
    "sha256:" + sha256Hex(Normalizer.normalize(text, Normalizer.Form.NFC))

  val TextHashPattern: scala.util.matching.Regex = "^sha256:[0-9a-f]{64}$".r

  def isHex32(s: String): Boolean =
    s.length == HexLength && s.forall(c => (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))
