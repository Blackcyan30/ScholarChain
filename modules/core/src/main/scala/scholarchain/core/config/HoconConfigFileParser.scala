package scholarchain.core.config

import scala.jdk.CollectionConverters.*

import com.typesafe.config.{
  ConfigException,
  ConfigFactory,
  ConfigObject,
  ConfigParseOptions,
  ConfigValue,
  ConfigValueType
}

/** [[ConfigFileParser]] over Typesafe Config (HOCON). It only parses: it never calls `resolve()`,
  * never merges system properties or the environment, and rejects what the loader cannot take: an
  * unquoted `${...}` substitution (a quoted `"${VAR}"` is plain text and passes through), a list,
  * and a null. Objects are flattened to dotted key paths; a scalar becomes its text (a number is
  * HOCON-rendered, so `0.50` reads as `0.5`).
  */
object HoconConfigFileParser extends ConfigFileParser:

  def parse(file: ConfigFile): Either[ConfigError, Map[String, String]] =
    try
      val root = ConfigFactory.parseString(file.text, ConfigParseOptions.defaults()).root()
      flatten(file, "", root)
    catch
      case e: ConfigException =>
        Left(ConfigError.ParseFailure(file.origin, firstLine(e.getMessage)))

  private def firstLine(s: String): String =
    Option(s).getOrElse("").linesIterator.nextOption().getOrElse("")

  private def flatten(
      file: ConfigFile,
      prefix: String,
      obj: ConfigObject
  ): Either[ConfigError, Map[String, String]] =
    obj.asScala.toVector
      .sortBy(_._1)
      .foldLeft[Either[ConfigError, Map[String, String]]](
        Right(Map.empty)
      ) { case (acc, (k, v)) =>
        acc.flatMap { m =>
          val path = if prefix.isEmpty then k else s"$prefix.$k"
          leaf(file, path, v).map(m ++ _)
        }
      }

  private def leaf(
      file: ConfigFile,
      path: String,
      v: ConfigValue
  ): Either[ConfigError, Map[String, String]] =
    def fail(why: String) = Left(ConfigError.ParseFailure(file.origin, s"$path: $why"))
    v.valueType match
      case ConfigValueType.OBJECT  => flatten(file, path, v.asInstanceOf[ConfigObject])
      case ConfigValueType.LIST    => fail("lists are not supported")
      case ConfigValueType.NULL    => fail("null is not supported")
      case ConfigValueType.STRING  => Right(Map(path -> v.unwrapped.toString))
      case ConfigValueType.BOOLEAN => Right(Map(path -> v.unwrapped.toString))
      case ConfigValueType.NUMBER  => Right(Map(path -> v.render()))
