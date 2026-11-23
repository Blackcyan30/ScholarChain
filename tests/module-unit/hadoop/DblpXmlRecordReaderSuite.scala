package scholarchain.hadoop

import java.nio.charset.StandardCharsets.ISO_8859_1
import java.nio.file.Files
import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.mapreduce.TaskAttemptID
import org.apache.hadoop.mapreduce.lib.input.FileSplit
import org.apache.hadoop.mapreduce.task.TaskAttemptContextImpl
import scholarchain.hadoop.dblp.{DblpXmlInputFormat, DblpXmlRecordReader}

class DblpXmlRecordReaderSuite extends munit.FunSuite:
  import HadoopTestSupport.*

  private def readSplit(
      file: java.nio.file.Path,
      start: Long,
      len: Long,
      conf: Configuration = new Configuration(false)
  ): Vector[(Long, String)] =
    val reader = new DblpXmlRecordReader
    reader.initialize(
      new FileSplit(new Path(file.toUri), start, len, Array.empty[String]),
      new TaskAttemptContextImpl(conf, new TaskAttemptID())
    )
    val b = Vector.newBuilder[(Long, String)]
    try
      while reader.nextKeyValue() do
        b += ((
          reader.getCurrentKey.get,
          new String(reader.getCurrentValue.copyBytes(), ISO_8859_1)
        ))
    finally reader.close()
    b.result()

  /** Reads `file` as consecutive splits of `size` bytes and concatenates the records. */
  private def readAll(
      file: java.nio.file.Path,
      size: Long,
      conf: Configuration = new Configuration(false)
  ) =
    val total = Files.size(file)
    (0L until total by size)
      .flatMap(s => readSplit(file, s, math.min(size, total - s), conf))
      .toVector

  private def write(xml: String): java.nio.file.Path =
    val f = Files.createTempFile("dblp-reader", ".xml")
    Files.write(f, xml.getBytes(ISO_8859_1))
    f

  private val Wrap = (body: String) =>
    s"""<?xml version="1.0" encoding="ISO-8859-1"?>\n<!DOCTYPE dblp SYSTEM "dblp.dtd">\n<dblp>$body</dblp>\n"""

  private lazy val sampleBaseline = readSplit(sampleXml, 0, Files.size(sampleXml))

  test("the whole sample is 25 complete records, each starting at a record start tag") {
    assertEquals(sampleBaseline.size, 25)
    sampleBaseline.foreach { (offset, text) =>
      assert(text.startsWith("<"), text.take(40))
      val name = "[a-z]+".r.findFirstIn(text.drop(1)).get
      assert(text.endsWith(s"</$name>"), s"record at $offset does not end with its closing tag")
    }
    val starts =
      "(?m)<(article|inproceedings|proceedings|book|incollection|phdthesis|mastersthesis|www|data|person)[ >]".r
    val raw = new String(Files.readAllBytes(sampleXml), ISO_8859_1)
    assertEquals(starts.findAllMatchIn(raw).size, 25)
  }

  test("every possible two-way cut of the sample yields the same records exactly once") {
    val total = Files.size(sampleXml)
    val conf = new Configuration(false)
    (1L until total).foreach { cut =>
      val parts = readSplit(sampleXml, 0, cut, conf) ++ readSplit(sampleXml, cut, total - cut, conf)
      assertEquals(parts, sampleBaseline, s"cut at $cut")
    }
  }

  test("tiny split sizes (1 to 600 bytes) give the same records exactly once") {
    Seq(1L, 2L, 3L, 7L, 50L, 64L, 100L, 333L, 600L).foreach { size =>
      assertEquals(readAll(sampleXml, size), sampleBaseline, s"split size $size")
    }
  }

  test("a split that lies wholly inside one record yields nothing") {
    val (offset, text) = sampleBaseline(3)
    assertEquals(readSplit(sampleXml, offset + 5, 20), Vector.empty)
    assert(text.length > 30)
  }

  test("records straddling the boundary belong to the split holding their first byte") {
    val (offset, text) = sampleBaseline(4)
    val rest = Files.size(sampleXml) - offset
    // cut one byte after the '<' of the record: the first split owns it.
    val first = readSplit(sampleXml, 0, offset + 1)
    val second = readSplit(sampleXml, offset + 1, rest - 1)
    assertEquals(first.last, (offset, text))
    assert(!second.exists(_._1 == offset))
    // cut exactly at the '<': the second split owns it.
    val atFirst = readSplit(sampleXml, 0, offset)
    val atSecond = readSplit(sampleXml, offset, rest)
    assert(!atFirst.exists(_._1 == offset))
    assertEquals(atSecond.head, (offset, text))
  }

  test("comments, CDATA and processing instructions inside a record do not end or start records") {
    val xml = Wrap(
      "<article key=\"a/b/1\"><title>T<!-- </article> <article key=\"x\"> --></title>" +
        "<note><![CDATA[ </article> <article key=\"y\"> ]]></note><?pi </article> ?></article>" +
        "<article key=\"a/b/2\"><title>U</title></article>"
    )
    val f = write(xml)
    // Known limitation (see the reader doc): a split that starts inside a comment or CDATA
    // section cannot know it, so this is checked for one split only; DBLP records hold neither.
    val recs = readAll(f, Files.size(f))
    assertEquals(recs.size, 2)
    assert(recs(0)._2.contains("<![CDATA["))
  }

  test("a comment between records is skipped and a self-closing record is one record") {
    val f = write(
      Wrap(
        "<!-- <article key=\"c\"> --><www key=\"homepages/a/b\"/><article key=\"a/b/1\"><title>T</title></article>"
      )
    )
    val recs = readAll(f, 7L)
    assertEquals(recs.map(_._2.take(8)), Vector("<www key", "<article"))
    assertEquals(recs.head._2, "<www key=\"homepages/a/b\"/>")
  }

  test("an element name outside the record set is handed over, not lost, between records") {
    val f =
      write(Wrap("<article key=\"a/b/1\"><title>T</title></article><thing key=\"z\">x</thing>"))
    val recs = readSplit(f, 0, Files.size(f))
    assertEquals(recs.map(_._2.take(6)), Vector("<artic", "<thing"))
  }

  test("an unclosed record yields its bytes and does not swallow the next record") {
    val f = write(
      Wrap(
        "<article key=\"a/b/1\"><title>T</title><article key=\"a/b/2\"><title>U</title></article>"
      )
    )
    Seq(Files.size(f), 20L, 1L).foreach { size =>
      val recs = readAll(f, size)
      assertEquals(recs.size, 2, s"split size $size")
      assertEquals(recs(0)._2, "<article key=\"a/b/1\"><title>T</title>")
      assertEquals(recs(1)._2, "<article key=\"a/b/2\"><title>U</title></article>")
    }
  }

  test("a record longer than the cap is cut and reading resumes at the next record") {
    val conf = new Configuration(false)
    conf.setInt(DblpXmlInputFormat.MaxRecordBytesKey, 100)
    val big = "<article key=\"a/b/1\"><title>" + ("x" * 500) + "</title></article>"
    val f = write(Wrap(big + "<article key=\"a/b/2\"><title>U</title></article>"))
    val recs = readSplit(f, 0, Files.size(f), conf)
    assertEquals(recs.size, 2)
    assert(recs(0)._2.length > 100 && recs(0)._2.length < 200)
    assert(recs(1)._2.endsWith("<title>U</title></article>"))
  }

  test("oversize tag and comment bytes remain bounded and the next record survives") {
    val conf = new Configuration(false)
    conf.setInt(DblpXmlInputFormat.MaxRecordBytesKey, 64)
    val huge = "x" * 8192
    val records = Seq(
      "<article key=\"a/b/1\" note=\"" + huge + "\"></article>",
      "<article key=\"a/b/2\"><!--" + huge + "--></article>",
      "<article key=\"a/b/3\"></article" + (" " * 8192) + ">"
    )
    val file = write(Wrap(records.mkString + "<article key=\"a/b/4\"/>"))
    val read = readSplit(file, 0, Files.size(file), conf)
    assertEquals(read.size, 4)
    assert(read.take(3).forall(_._2.length <= 66))
    assert(read.take(3).forall(_._2.endsWith("<")))
    assertEquals(read.last._2, "<article key=\"a/b/4\"/>")
  }

  test("a truncated last record is handed over and reading stops at end of file") {
    val f = write(
      "<dblp><article key=\"a/b/1\"><title>T</title></article><article key=\"a/b/2\"><title>U"
    )
    val recs = readSplit(f, 0, Files.size(f))
    assertEquals(recs.size, 2)
    assertEquals(recs(1)._2, "<article key=\"a/b/2\"><title>U")
  }

  test("a quoted '>' in an attribute does not end the start tag") {
    val f = write(Wrap("<article key=\"a/b/1\" note=\"a>b/\"><title>T</title></article>"))
    val recs = readAll(f, 5L)
    assertEquals(recs.size, 1)
    assert(recs.head._2.endsWith("</article>"))
  }

  test("a name that only starts like a record name is not a record start") {
    val f = write(
      Wrap("<articles key=\"x\"></articles><article key=\"a/b/1\"><title>T</title></article>")
    )
    val total = Files.size(f)
    val whole = readSplit(f, 0, total)
    val inside = new String(Files.readAllBytes(f), ISO_8859_1).indexOf("<articles") + 1L
    (inside until total).foreach { cut =>
      assertEquals(readSplit(f, 0, cut) ++ readSplit(f, cut, total - cut), whole, s"cut $cut")
    }
    assertEquals(whole.map(_._2.take(9)), Vector("<articles", "<article "))
  }

  test("a compressed input file is not splittable") {
    val f = Files.createTempFile("dblp", ".xml.gz")
    val fmt = new DblpXmlInputFormat
    val job = org.apache.hadoop.mapreduce.Job.getInstance(new Configuration(false))
    assert(!fmt.isSplitable(job, new Path(f.toUri)))
    assert(fmt.isSplitable(job, new Path(sampleXml.toUri)))
  }
