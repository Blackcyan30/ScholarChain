package scholarchain.hadoop.dblp

import java.io.ByteArrayOutputStream
import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.{FSDataInputStream, Path}
import org.apache.hadoop.io.{LongWritable, Text}
import org.apache.hadoop.io.compress.CompressionCodecFactory
import org.apache.hadoop.mapreduce.{InputSplit, JobContext, RecordReader, TaskAttemptContext}
import org.apache.hadoop.mapreduce.lib.input.{FileInputFormat, FileSplit}

/** Input format for the DBLP XML file. Splits are plain byte ranges; the record reader synchronizes
  * on complete top-level records, so no record is ever split across mappers.
  *
  * Key: byte offset of the record's `<`. Value: the record's bytes, from `<name` to the closing `>`
  * of `</name>` (raw, not decoded). Rules in [[DblpXmlRecordReader]]. A compressed input file is
  * rejected: it cannot be split, and the DBLP release must be decompressed first.
  */
final class DblpXmlInputFormat extends FileInputFormat[LongWritable, Text]:

  override def isSplitable(context: JobContext, file: Path): Boolean =
    new CompressionCodecFactory(context.getConfiguration).getCodec(file) == null

  override def createRecordReader(
      split: InputSplit,
      context: TaskAttemptContext
  ): RecordReader[LongWritable, Text] = new DblpXmlRecordReader

object DblpXmlInputFormat:
  /** Record elements of the DBLP 2023-06-28 DTD (the `dblp` content model). */
  val DefaultRecordElements: Vector[String] = Vector(
    "article",
    "inproceedings",
    "proceedings",
    "book",
    "incollection",
    "phdthesis",
    "mastersthesis",
    "www",
    "person",
    "data"
  )
  val RecordElementsKey = "scholarchain.dblp.record.elements"
  val MaxRecordBytesKey = "scholarchain.dblp.max.record.bytes"
  val DefaultMaxRecordBytes: Int = 16 * 1024 * 1024
  val RootElement = "dblp"

/** Reads the top-level records whose opening `<` lies in `[start, end)` of the split; the last such
  * record is read to its end even beyond `end`. A record belongs to exactly one split, the one
  * containing its first byte, so the union over all splits is each record once, whatever the split
  * size.
  *
  * Synchronization:
  *   - a split starting at byte 0 starts "between records" and accepts any top-level element except
  *     the root `<dblp>`, skipping the XML declaration, DOCTYPE, comments and processing
  *     instructions;
  *   - a split starting later is mid-record by assumption and scans forward to the first `<` that
  *     opens one of the configured record elements; the record straddling `start` belongs to the
  *     previous split. After its first record it works "between records" as above, so an element
  *     name outside the configured set there is still handed to the mapper (and rejected as an
  *     unsupported type, never lost).
  *
  * Malformed input never swallows later records: a record start inside a record (an unclosed
  * record), a record longer than `maxRecordBytes`, or end of file yields the bytes read so far
  * without a closing tag (the mapper rejects it as malformed) and reading resumes at the next
  * record start.
  *
  * Known limitation: at a split start the configured set decides what a record start is, so a
  * top-level element with an unconfigured name whose first byte lies after `start` and before the
  * split's first configured record is skipped silently. The default set equals the DTD's `dblp`
  * content model and a test pins that.
  *
  * Byte oriented: `<` and `>` are single bytes in ASCII, ISO-8859-1 and UTF-8; UTF-16 is not
  * supported.
  */
final class DblpXmlRecordReader extends RecordReader[LongWritable, Text]:
  private var in: FSDataInputStream = null
  private var start = 0L
  private var end = 0L
  private var names: Set[String] = Set.empty
  private var maxBytes = DblpXmlInputFormat.DefaultMaxRecordBytes
  private val buf = new Array[Byte](64 * 1024)
  private var bufBase = 0L // stream position of buf(0)
  private var bufLen = 0
  private var bufPos = 0
  private var gapMode = false
  private var finished = false
  private val key = new LongWritable
  private val value = new Text

  override def initialize(genericSplit: InputSplit, context: TaskAttemptContext): Unit =
    val split = genericSplit.asInstanceOf[FileSplit]
    val conf = context.getConfiguration
    start = split.getStart
    end = start + split.getLength
    val configured = conf.getStrings(DblpXmlInputFormat.RecordElementsKey)
    names =
      if configured == null || configured.isEmpty then
        DblpXmlInputFormat.DefaultRecordElements.toSet
      else configured.map(_.trim).filter(_.nonEmpty).toSet
    maxBytes =
      conf.getInt(DblpXmlInputFormat.MaxRecordBytesKey, DblpXmlInputFormat.DefaultMaxRecordBytes)
    val path = split.getPath
    in = path.getFileSystem(conf).open(path)
    seekTo(start)
    gapMode = start == 0L

  override def nextKeyValue(): Boolean =
    if finished then false
    else
      findRecordStart() match
        case None =>
          finished = true
          false
        case Some((pos, name)) =>
          readRecord(pos, name)
          true

  override def getCurrentKey: LongWritable = key
  override def getCurrentValue: Text = value

  override def getProgress: Float =
    if end == start then 1.0f
    else math.min(1.0f, math.max(0.0f, (position - start).toFloat / (end - start).toFloat))

  override def close(): Unit = if in != null then in.close()

  // Byte source ---------------------------------------------------------------------------------

  private def position: Long = bufBase + bufPos

  private def seekTo(p: Long): Unit =
    in.seek(p)
    bufBase = p
    bufLen = 0
    bufPos = 0

  /** Next byte, or -1 at end of file. */
  private def read(): Int =
    if bufPos >= bufLen then
      bufBase += bufLen
      bufPos = 0
      bufLen = in.read(buf, 0, buf.length)
      if bufLen <= 0 then
        bufLen = 0
        return -1
    val b = buf(bufPos) & 0xff
    bufPos += 1
    b

  private def isNameByte(b: Int): Boolean =
    (b >= 'a' && b <= 'z') || (b >= 'A' && b <= 'Z') || (b >= '0' && b <= '9') ||
      b == '_' || b == '-' || b == '.' || b == ':'

  private def isDelimiter(b: Int): Boolean =
    b == ' ' || b == '\t' || b == '\n' || b == '\r' || b == '>' || b == '/' || b == -1

  // Record start --------------------------------------------------------------------------------

  /** Position of the next record's `<` (below `end`) and its element name; the stream is left just
    * after the name, on its delimiter byte unconsumed.
    */
  private def findRecordStart(): Option[(Long, String)] =
    var result: Option[(Long, String)] = None
    var done = false
    while !done do
      var b = read()
      while b != -1 && b != '<' do b = read()
      if b == -1 then done = true
      else
        val pos = position - 1
        if pos >= end then done = true
        else
          val c = read()
          if c == '?' then skipUntil("?>")
          else if c == '!' then skipDeclaration()
          else if c == '/' then skipTagEnd()
          else if isNameByte(c) then
            val nameBuf = new StringBuilder
            nameBuf.append(c.toChar)
            var d = read()
            while isNameByte(d) do
              nameBuf.append(d.toChar)
              d = read()
            if d != -1 then bufPos -= 1 // unread the delimiter (always within the current buffer)
            val name = nameBuf.toString
            if gapMode then
              if name == DblpXmlInputFormat.RootElement then skipTagEnd()
              else
                result = Some((pos, name))
                done = true
            else if names.contains(name) && isDelimiter(d) then
              result = Some((pos, name))
              done = true
          else if c == -1 then done = true
          else if c == '<' then bufPos -= 1
    result

  /** Match length after byte `b` for the terminators `?>`, `-->`, `]]>` and `>`. */
  private def advance(t: Array[Byte], matched: Int, b: Int): Int =
    if b == (t(matched) & 0xff) then matched + 1
    else if b == (t(0) & 0xff) then (if matched >= 2 && t(1) == t(0) then 2 else 1)
    else 0

  /** Skips to just after `terminator` (or end of file). */
  private def skipUntil(terminator: String): Unit =
    val t = terminator.getBytes("US-ASCII")
    var matched = 0
    var b = read()
    while b != -1 && matched < t.length do
      matched = advance(t, matched, b)
      if matched < t.length then b = read()

  /** After `<!`: a comment, or a declaration such as DOCTYPE with an optional `[...]` subset. */
  private def skipDeclaration(): Unit =
    val b = read()
    if b == '-' then
      val b2 = read()
      if b2 == '-' then skipUntil("-->") else skipTagEnd()
    else
      var bracket = 0
      var c = b
      while c != -1 && !(c == '>' && bracket == 0) do
        if c == '[' then bracket += 1
        else if c == ']' then bracket -= 1
        c = read()

  /** Skips to just after the next `>`, honouring quoted attribute values. */
  private def skipTagEnd(): Unit =
    var quote = 0
    var b = read()
    while b != -1 && !(b == '>' && quote == 0) do
      if quote == 0 && (b == '"' || b == '\'') then quote = b
      else if quote != 0 && b == quote then quote = 0
      b = read()

  // Record body ---------------------------------------------------------------------------------

  private def readRecord(pos: Long, name: String): Unit =
    val out = new ByteArrayOutputStream(1024)
    out.write('<')
    name.foreach(ch => out.write(ch.toInt))
    var closed = false
    var resumeAt = -1L // set when the record is cut short and reading must resume elsewhere
    var dropLast = false // the last byte copied is the '<' of the record that follows
    var eof = false

    def put(b: Int): Unit = out.write(b)

    // Start tag: up to its '>', quotes honoured; "/>" closes the record at once.
    var quote = 0
    var prev = 0
    var b = read()
    while b != -1 && !(b == '>' && quote == 0) do
      put(b)
      if quote == 0 && (b == '"' || b == '\'') then quote = b
      else if quote != 0 && b == quote then quote = 0
      if b != ' ' && b != '\t' && b != '\n' && b != '\r' then prev = b
      b = read()
    if b == -1 then eof = true
    else
      put('>')
      if prev == '/' then closed = true

    val closeName = name.getBytes("US-ASCII")
    while !closed && !eof && resumeAt < 0 do
      if out.size() > maxBytes then resumeAt = pos + 1
      else
        b = read()
        if b == -1 then eof = true
        else
          put(b)
          if b == '<' then
            val c = read()
            if c == -1 then eof = true
            else if c == '/' then
              put(c)
              val matches = readClosingName(out, closeName)
              if matches then closed = true
            else if c == '!' || c == '?' then
              put(c)
              copySpecial(out, c)
            else if isNameByte(c) then
              val nameStart = position - 1
              val sb = new StringBuilder
              sb.append(c.toChar)
              var d = read()
              while isNameByte(d) do
                sb.append(d.toChar)
                d = read()
              if d != -1 then bufPos -= 1
              if names.contains(sb.toString) && isDelimiter(d) then
                resumeAt = nameStart - 1 // the '<' just before the name
                dropLast = true
              else
                put(c)
                sb.toString.drop(1).foreach(ch => put(ch.toInt))
            else put(c)

    key.set(pos)
    if closed then
      gapMode = true
      value.set(out.toByteArray)
    else
      // Unterminated record: hand the bytes read so far to the mapper (which rejects it), then
      // resynchronize on the next record start.
      val bytes = out.toByteArray
      value.set(if dropLast then bytes.take(bytes.length - 1) else bytes)
      if resumeAt >= 0 then
        seekTo(resumeAt)
        gapMode = false
      else finished = true

  /** After `</`: copies the name and the tag end; true when the name equals the record's. */
  private def readClosingName(out: ByteArrayOutputStream, closeName: Array[Byte]): Boolean =
    var i = 0
    var ok = true
    var b = read()
    while isNameByte(b) do
      out.write(b)
      if i >= closeName.length || b != (closeName(i) & 0xff) then ok = false
      i += 1
      b = read()
    if i != closeName.length then ok = false
    while b != -1 && b != '>' do
      out.write(b)
      b = read()
    if b == '>' then out.write('>')
    ok && b == '>'

  /** After `<!` or `<?` inside a record: copies a comment, CDATA section or processing instruction
    * verbatim so a `<` inside them is not taken for markup.
    */
  private def copySpecial(out: ByteArrayOutputStream, kind: Int): Unit =
    val terminator =
      if kind == '?' then "?>"
      else
        // Peek "--" or "[CDATA[".
        val b1 = read()
        if b1 == -1 then ">"
        else
          out.write(b1)
          if b1 == '-' then
            val b2 = read()
            if b2 != -1 then out.write(b2)
            "-->"
          else if b1 == '[' then "]]>"
          else ">"
    val t = terminator.getBytes("US-ASCII")
    var matched = 0
    var b = 0
    while matched < t.length && b != -1 do
      b = read()
      if b != -1 then
        out.write(b)
        matched = advance(t, matched, b)
