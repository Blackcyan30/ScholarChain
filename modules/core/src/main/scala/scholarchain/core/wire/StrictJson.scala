package scholarchain.core.wire

import upickle.core.{Abort, Visitor}

/** The project's uPickle API. It differs from `upickle.default` only in its number and boolean
  * codecs, which follow the strict wire rule: an Int is an integral JSON number within Int range; a
  * Long is an integral JSON number of magnitude at most 2^53-1 (the exact range of a JSON double),
  * and writing a larger Long throws; a Double is a finite JSON number; a Boolean is true or false.
  * A JSON string never stands in for a number or boolean, and null is rejected here, so only Option
  * fields (whose reader handles null itself) accept it.
  */
object StrictJson extends upickle.AttributeTagged:
  /** Largest magnitude a Long may have on the wire: 2^53 - 1. */
  val MaxSafeLong: Long = (1L << 53) - 1

  private abstract class StrictReader[T](what: String) extends SimpleReader[T]:
    override def expectedMsg: String = what
    override def visitNull(index: Int): T = throw Abort("expected " + what + " got null")

    protected def fromInt64(l: Long): T
    protected def fromFloat64(d: Double): T

    override def visitInt64(l: Long, index: Int): T = fromInt64(l)
    override def visitFloat64(d: Double, index: Int): T = fromFloat64(d)

    /** Raw number text from a parser: plain digits are read exactly, anything else as a double. */
    override def visitFloat64StringParts(
        s: CharSequence,
        decIndex: Int,
        expIndex: Int,
        index: Int
    ): T =
      if decIndex < 0 && expIndex < 0 then
        val big = BigInt(s.toString)
        if big.isValidLong then fromInt64(big.toLong)
        else throw Abort(s"$s is outside the Long range")
      else fromFloat64(s.toString.toDouble)

  override implicit val IntReader: Reader[Int] =
    new StrictReader[Int]("an integral JSON number in Int range"):
      override def visitInt32(i: Int, index: Int): Int = i
      override protected def fromInt64(l: Long): Int =
        if l >= Int.MinValue && l <= Int.MaxValue then l.toInt
        else throw Abort(s"$l is outside the Int range")
      override protected def fromFloat64(d: Double): Int =
        if d.isWhole && d >= Int.MinValue && d <= Int.MaxValue then d.toInt
        else throw Abort(s"$d is not an integral Int")

  override implicit val LongReader: Reader[Long] =
    new StrictReader[Long]("an integral JSON number of magnitude at most 2^53-1"):
      override def visitInt32(i: Int, index: Int): Long = i.toLong
      override protected def fromInt64(l: Long): Long = checked(l)
      override protected def fromFloat64(d: Double): Long =
        if d.isWhole && math.abs(d) <= MaxSafeLong.toDouble then d.toLong
        else throw Abort(s"$d is not an integral Long of magnitude at most 2^53-1")

  override implicit val DoubleReader: Reader[Double] =
    new StrictReader[Double]("a finite JSON number"):
      override def visitInt32(i: Int, index: Int): Double = i.toDouble
      override protected def fromInt64(l: Long): Double = l.toDouble
      override protected def fromFloat64(d: Double): Double =
        if d.isNaN || d.isInfinite then throw Abort(s"$d is not finite") else d

  override implicit val BooleanReader: Reader[Boolean] = new StrictReader[Boolean]("true or false"):
    override protected def fromInt64(l: Long): Boolean = throw Abort("expected true or false")
    override protected def fromFloat64(d: Double): Boolean = throw Abort("expected true or false")
    override def visitTrue(index: Int): Boolean = true
    override def visitFalse(index: Int): Boolean = false

  override implicit val LongWriter: Writer[Long] = new Writer[Long]:
    override def write0[V](out: Visitor[?, V], v: Long): V = out.visitInt64(checked(v), -1)

  override implicit val DoubleWriter: Writer[Double] = new Writer[Double]:
    override def write0[V](out: Visitor[?, V], v: Double): V =
      if v.isNaN || v.isInfinite then
        throw new IllegalArgumentException(s"$v is not finite and has no JSON form")
      else out.visitFloat64(v, -1)

  private def checked(l: Long): Long =
    if math.abs(l) <= MaxSafeLong && l != Long.MinValue then l
    else throw Abort(s"$l exceeds the 2^53-1 magnitude limit of a wire Long")
