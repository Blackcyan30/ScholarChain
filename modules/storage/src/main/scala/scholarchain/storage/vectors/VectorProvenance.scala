package scholarchain.storage.vectors

import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.HexFormat
import scholarchain.core.ids.ExportHashFields

object VectorProvenance:
  def sourcePointersHash(sources: Vector[String]): String =
    require(
      sources != null && sources.nonEmpty && sources.forall(s =>
        s != null && s.trim.nonEmpty && ExportHashFields.valid(s)
      ) && sources.distinct.size == sources.size,
      "invalid source pointers"
    )
    val digest = MessageDigest.getInstance("SHA-256")
    sources.sorted.foreach { source =>
      val bytes = source.getBytes(StandardCharsets.UTF_8)
      digest.update(ByteBuffer.allocate(4).putInt(bytes.length).array())
      digest.update(bytes)
    }
    "sha256:" + HexFormat.of().formatHex(digest.digest())
