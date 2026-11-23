package scholarchain.hadoop.source

import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.{LongWritable, Text}
import org.apache.hadoop.io.compress.CompressionCodecFactory
import org.apache.hadoop.mapreduce.{InputSplit, JobContext, RecordReader, TaskAttemptContext}
import org.apache.hadoop.mapreduce.lib.input.{FileInputFormat, FileSplit}
import java.io.{
  ByteArrayOutputStream,
  FilterInputStream,
  IOException,
  InputStream,
  PushbackInputStream,
  EOFException
}
import java.nio.charset.{CharacterCodingException, StandardCharsets}
import java.util.zip.{CRC32, DataFormatException, Inflater}

/** Each profile is one record; cap decompressed bytes before materializing it. */
final class WholeFileInputFormat extends FileInputFormat[LongWritable, Text]:
  override def isSplitable(context: JobContext, filename: Path): Boolean = false
  override def createRecordReader(
      split: InputSplit,
      context: TaskAttemptContext
  ): RecordReader[LongWritable, Text] =
    new WholeFileReader

final class WholeFileReader extends RecordReader[LongWritable, Text]:
  private var value = new Text()
  private val key = new LongWritable(0L)
  private var done = false
  override def initialize(split: InputSplit, ctx: TaskAttemptContext): Unit =
    val path = split.asInstanceOf[FileSplit].getPath
    val conf = ctx.getConfiguration
    val max = conf.getInt("scholarchain.source.max.file.bytes", 16777216)
    val codec = new CompressionCodecFactory(conf).getCodec(path)
    if codec != null && !path.getName.toLowerCase(java.util.Locale.ROOT).endsWith(".gz") then
      key.set(WholeFileReader.UnsupportedCompression)
    else
      val stream = path.getFileSystem(conf).open(path)
      try
        val source = new WholeFileReader.StorageInputStream(stream)
        try
          val out = new ByteArrayOutputStream()
          val size = if codec == null then WholeFileReader.copyBounded(source, out, max)
          else WholeFileReader.gunzip(source, out, max)
          val bytes = out.toByteArray
          if size > max then
            key.set(WholeFileReader.Oversize)
            value.set(new String(bytes, StandardCharsets.UTF_8))
          else value.set(Text.decode(bytes, 0, bytes.length, false))
        catch
          case _: CharacterCodingException       => key.set(WholeFileReader.InvalidEncoding)
          case _: WholeFileReader.StorageFailure => key.set(WholeFileReader.StorageReadFailure)
          case _: IOException if codec != null   => key.set(WholeFileReader.MalformedCompression)
      finally stream.close()
  override def nextKeyValue(): Boolean =
    if done then false else { done = true; true }
  override def getCurrentKey: LongWritable = key
  override def getCurrentValue: Text = value
  override def getProgress: Float = if done then 1.0f else 0.0f
  override def close(): Unit = ()

object WholeFileReader:
  // Plain profiles use offset zero. Negative keys carry reader status, never source text.
  val Oversize = -1L
  val UnsupportedCompression = -2L
  val MalformedCompression = -3L
  val StorageReadFailure = -4L
  val InvalidEncoding = -5L
  val MaxFileBytes = 64 * 1024 * 1024

  private[source] def copyBounded(in: InputStream, out: ByteArrayOutputStream, max: Int): Long =
    val buffer = new Array[Byte](8192)
    var size = 0L
    var n = in.read(buffer)
    while n >= 0 && size <= max do
      out.write(buffer, 0, math.min(n.toLong, max.toLong + 1 - size).toInt)
      size += n
      if size <= max then n = in.read(buffer)
    size

  private[source] def gunzip(input: InputStream, out: ByteArrayOutputStream, max: Int): Long =
    val in = new PushbackInputStream(input, 8192)
    def byte(): Int =
      val b = in.read()
      if b < 0 then throw new EOFException("truncated gzip member")
      b
    def little(count: Int): Long =
      var value = 0L
      for i <- 0 until count do value |= byte().toLong << (8 * i)
      value
    var total = 0L
    var first = in.read()
    if first < 0 then throw new EOFException("empty gzip input")
    while first >= 0 && total <= max do
      val headerCrc = new CRC32()
      headerCrc.update(first)
      def headerByte(): Int =
        val b = byte()
        headerCrc.update(b)
        b
      def headerZeroTerminated(): Unit = while headerByte() != 0 do ()
      if first != 0x1f || headerByte() != 0x8b || headerByte() != 8 then
        throw new IOException("invalid gzip header")
      val flags = headerByte()
      if (flags & 0xe0) != 0 then throw new IOException("invalid gzip flags")
      for _ <- 0 until 6 do headerByte()
      if (flags & 4) != 0 then
        val length = headerByte() | (headerByte() << 8)
        for _ <- 0 until length do headerByte()
      if (flags & 8) != 0 then headerZeroTerminated()
      if (flags & 16) != 0 then headerZeroTerminated()
      if (flags & 2) != 0 && little(2) != (headerCrc.getValue & 0xffff) then
        throw new IOException("invalid gzip header CRC")
      val inflater = new Inflater(true)
      val compressed = new Array[Byte](8192)
      val decoded = new Array[Byte](8192)
      val crc = new CRC32()
      var memberSize = 0L
      var lastRead = 0
      try
        while !inflater.finished() && total <= max do
          if inflater.needsInput() then
            lastRead = in.read(compressed)
            if lastRead < 0 then throw new EOFException("truncated gzip deflate stream")
            inflater.setInput(compressed, 0, lastRead)
          val n = try inflater.inflate(decoded)
          catch case e: DataFormatException => throw new IOException("invalid deflate stream", e)
          if n > 0 then
            crc.update(decoded, 0, n)
            memberSize += n
            out.write(decoded, 0, math.min(n.toLong, max.toLong + 1 - total).toInt)
            total += n
          else if inflater.needsDictionary() then throw new IOException("gzip needs dictionary")
        if total <= max then
          val remaining = inflater.getRemaining
          if remaining > 0 then in.unread(compressed, lastRead - remaining, remaining)
          if little(4) != crc.getValue || little(4) != (memberSize & 0xffffffffL) then
            throw new IOException("invalid gzip trailer")
      finally inflater.end()
      if total <= max then first = in.read()
    total

  private[source] class StorageFailure(cause: IOException) extends IOException(cause)
  private[source] class StorageInputStream(input: InputStream) extends FilterInputStream(input):
    override def read(): Int =
      try in.read()
      catch case e: IOException => throw new StorageFailure(e)
    override def read(bytes: Array[Byte], offset: Int, length: Int): Int =
      try in.read(bytes, offset, length)
      catch case e: IOException => throw new StorageFailure(e)
