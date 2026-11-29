package scholarchain.services.runtime

import scholarchain.services.http.EmfMetricSink

class ProductionWiringSuite extends munit.FunSuite:
  test("every production service role reports metrics through the EMF sink") {
    val settings = Seq(
      ProductionRuntime.evidenceSettings("course"),
      ProductionRuntime.graphSettings("course"),
      ProductionRuntime.querySettings("course", 2)
    )
    settings.foreach(setting => assert(setting.metrics.isInstanceOf[EmfMetricSink], clues(setting)))
    assertEquals(settings(2).query.workerCount, 2)
  }
