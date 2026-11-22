package scholarchain.core.ids

import java.nio.charset.StandardCharsets

/** Fields in a versioned export ID must encode unambiguously. */
object ExportHashFields:
  def valid(value: String): Boolean =
    !value.contains(IdHash.Separator) && StandardCharsets.UTF_8.newEncoder().canEncode(value)
