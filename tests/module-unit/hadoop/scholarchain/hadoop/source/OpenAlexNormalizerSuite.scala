package scholarchain.hadoop.source

import java.nio.file.{Files, Paths}
import scala.jdk.CollectionConverters.*
import scholarchain.core.model.RejectReason
import scholarchain.hadoop.common.RunContext

class OpenAlexNormalizerSuite extends munit.FunSuite:
  private val run =
    RunContext("run:0123456789abcdef0123456789abcdef", "snapshot:openalex:test", "policy-v1", "J02")
  private def sample(name: String): Vector[String] =
    Files.readAllLines(Paths.get("datasets/samples/openalex", name)).asScala.toVector

  test("checked-in OpenAlex works and authors normalize deterministically") {
    val works = sample("openalex-works.jsonl")
    val authors = sample("openalex-authors.jsonl")
    assertEquals(works.size, 20)
    assertEquals(authors.size, 3)
    works.foreach { raw =>
      val result = OpenAlexNormalizer.work(raw, run)
      assert(result.isRight, result.toString)
      assertEquals(result, OpenAlexNormalizer.work(raw, run))
    }
    authors.foreach { raw =>
      val result = OpenAlexNormalizer.author(raw, run)
      assert(result.isRight, result.toString)
      assertEquals(result, OpenAlexNormalizer.author(raw, run))
    }
  }

  test("preserves ordered authors, source identifiers, topics and abstract") {
    val raw = """{"id":"https://openalex.org/W1","title":"Example",
      "ids":{"mag":"123"},"publication_year":2020,
      "authorships":[{"author":{"id":null,"display_name":"A"},"institutions":[]}],
      "topics":[{"id":"https://openalex.org/T1","display_name":"Topic"}],
      "abstract_inverted_index":{"world":[1],"Hello":[0]}}"""
    val result = OpenAlexNormalizer.work(raw, run).toOption.get
    assertEquals(result.works.head.authors.head.position, 0)
    assertEquals(result.works.head.authors.head.openAlexAuthorId, None)
    assert(result.workMetadata.head.identifiers.exists(i => i.kind == "mag" && i.value == "123"))
    assertEquals(result.workMetadata.head.abstractText, Some("Hello world"))
    assertEquals(result.topics.size, 1)
  }

  test("rejects malformed records and invalid required IDs") {
    assertEquals(
      OpenAlexNormalizer.work("{", run).swap.toOption.get.reason,
      RejectReason.MalformedRecord
    )
    assertEquals(
      OpenAlexNormalizer.author("""{"id":"W1"}""", run).swap.toOption.get.reason,
      RejectReason.InvalidIdentifier
    )
    assertEquals(
      OpenAlexNormalizer.work("""{"id":"W1"}""", run).swap.toOption.get.reason,
      RejectReason.MissingRequiredField
    )
  }
