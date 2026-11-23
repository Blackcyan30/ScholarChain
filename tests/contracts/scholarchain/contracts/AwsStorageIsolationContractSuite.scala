package scholarchain.contracts

import scholarchain.contracts.AwsStorageIntegrationGuards.{cleanupVectorAndSource, phase15Profile}

class AwsStorageIsolationContractSuite extends munit.FunSuite {
  test("the ordinary contract test classpath excludes the live AWS suite") {
    val liveClass = "scholarchain/contracts/AwsStorageIntegrationSuite.class"
    assertEquals(Option(getClass.getClassLoader.getResource(liveClass)), None)
  }

  test("Phase 15 profile is only read after the explicit live opt-in") {
    def unexpectedProfileRead: Option[String] = fail("The AWS profile must stay unread")

    assertEquals(phase15Profile(None, unexpectedProfileRead), None)
    assertEquals(phase15Profile(Some("other"), unexpectedProfileRead), None)
    assertEquals(phase15Profile(Some("phase15"), None), None)
    assertEquals(phase15Profile(Some("phase15"), Some(" ")), None)
    assertEquals(
      phase15Profile(Some("phase15"), Some(" phase15-profile ")),
      Some("phase15-profile")
    )
  }

  test("Phase 15 cleanup preserves the source object when vector removal is unresolved") {
    val source = "s3://scholarchain-it-fixture/source"
    val locator = "scholarchain-it-vectors/paper-abstract-v1/fixture-key"
    val detail = new IllegalStateException("Vector delete timed out")
    var sourceDeleted = false
    val error = intercept[IllegalStateException] {
      cleanupVectorAndSource(locator, source)(throw detail) { sourceDeleted = true }
    }
    assert(!sourceDeleted, "Unresolved vector deletion must preserve its source")
    assert(error.getMessage.contains(locator))
    assert(error.getMessage.contains(source))
    assert(error.getCause eq detail)
  }

  test("Phase 15 cleanup removes the source after successful vector removal") {
    val source = "s3://scholarchain-it-fixture/source"
    val locator = "scholarchain-it-vectors/paper-abstract-v1/fixture-key"
    var vectorDeleted = false
    var sourceDeleted = false
    cleanupVectorAndSource(locator, source) { vectorDeleted = true } {
      assert(vectorDeleted)
      sourceDeleted = true
    }
    assert(sourceDeleted)
  }
}
