package scholarchain.hadoop.source

import scala.io.Source
import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.hadoop.common.RunContext

class OrcidNormalizerSuite extends FunSuite:
  private val run = RunContext("run:" + "a" * 32, "snapshot:orcid:ORCID_2026_10", "v1", "J02")
  private def sample(id: String): String =
    val file = Source.fromFile(s"datasets/samples/orcid/$id.xml", "UTF-8")
    try file.mkString
    finally file.close()

  test("checked-in profiles preserve authors, works, provenance and valid wire records") {
    Vector("0000-0001-7348-5625", "0000-0002-0564-5719", "0000-0001-8274-9688")
      .foreach { id =>
        val raw = sample(id)
        val result = OrcidNormalizer.normalize(raw, run).toOption.get
        assertEquals(OrcidNormalizer.normalize(raw, run), Right(result))
        val author = result.authorObservations.head
        assertEquals(author.sourceRecordId, id)
        assert(author.identifiers.contains(SourceIdentifier("orcid", id)))
        assertEquals(author.provenance.runId, run.runId)
        assert(Validation.errors(author).isEmpty)
        assert(result.orcidWorkAssertions.nonEmpty)
        result.orcidWorkAssertions.foreach(a => assert(Validation.errors(a).isEmpty))
      }
    val result = OrcidNormalizer.normalize(sample("0000-0002-0564-5719"), run).toOption.get
    assert(result.authorObservations.head.nameVariants.contains("張耀文"))
    assert(
      result.authorObservations.head.identifiers.contains(
        SourceIdentifier("Scopus Author ID", "55501361300")
      )
    )
    assert(result.authorObservations.head.affiliationNames.nonEmpty)
  }

  test("work relationships are retained and part-of identifiers do not create work IDs") {
    val result = OrcidNormalizer.normalize(sample("0000-0001-7348-5625"), run).toOption.get
    val ids = result.orcidWorkAssertions.flatMap(_.identifiers)
    assert(ids.contains(OrcidWorkIdentifier("isbn", "978-1-4503-4236-0", Some("part-of"))))
    assert(result.orcidWorkAssertions.exists(_.workIds.exists(_.startsWith("work:doi:"))))
    result.orcidWorkAssertions.foreach { assertion =>
      assert(!assertion.workIds.exists(_.contains("978-1-4503-4236-0")))
    }
  }

  test("malformed, foreign and external-entity XML are rejected") {
    assert(OrcidNormalizer.normalize("<record>", run).isLeft)
    assert(OrcidNormalizer.normalize("<record/>", run).isLeft)
    assert(
      OrcidNormalizer
        .normalize(
          "<!DOCTYPE record [<!ENTITY x SYSTEM 'file:///etc/passwd'>]><record>&x;</record>",
          run
        )
        .isLeft
    )
    val raw = sample("0000-0001-7348-5625")
    assert(
      OrcidNormalizer.normalize(raw.replace("put-code=\"195389824\"", "put-code=\"0\""), run).isLeft
    )
  }
