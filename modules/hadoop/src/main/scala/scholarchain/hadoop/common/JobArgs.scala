package scholarchain.hadoop.common

/** `--name value` argument pairs of a job driver `main`. */
object JobArgs:
  def parse(args: Array[String]): Map[String, String] =
    args.toList
      .grouped(2)
      .map {
        case List(k, v) if k.startsWith("--") => k.drop(2) -> v
        case other                            =>
          throw new IllegalArgumentException(
            s"expected --name value pairs, got ${other.mkString(" ")}"
          )
      }
      .toMap
