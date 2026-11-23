package scholarchain.hadoop.source

import java.io.{IOException, InputStream}

class WholeFileReaderSuite extends munit.FunSuite:
  test("storage read errors remain distinguishable from corrupt compressed bytes") {
    val failure = new IOException("storage unavailable")
    val input = new InputStream:
      override def read(): Int = throw failure
    val guarded = new WholeFileReader.StorageInputStream(input)
    val caught = intercept[WholeFileReader.StorageFailure] {
      guarded.read()
    }
    assertEquals(caught.getCause, failure)
  }

  test("a storage failure between gzip members is propagated") {
    val bytes = new java.io.ByteArrayOutputStream()
    val gzip = new java.util.zip.GZIPOutputStream(bytes)
    gzip.write("profile".getBytes(java.nio.charset.StandardCharsets.UTF_8))
    gzip.close()
    val member = bytes.toByteArray
    val input = new InputStream:
      private var position = 0
      override def read(): Int =
        if position == member.length then throw new IOException("storage unavailable")
        val value = member(position) & 0xff
        position += 1
        value
    val guarded = new WholeFileReader.StorageInputStream(input)
    intercept[WholeFileReader.StorageFailure] {
      WholeFileReader.gunzip(guarded, new java.io.ByteArrayOutputStream(), 100)
    }
  }
