# Phase 10 follow-up for Phase 11

- P10-T5-D1, MINOR, `HttpQueryLifecycleContractSuite.scala:239`: The black-box async
  poll could pass without `stage`, while P10-T2 already tests assignment line 1603.
  [Test][test], [review](read-routes-and-lifecycle.md#p10-t5-final-review).

[test]:
  ../../../tests/contracts/scholarchain/contracts/HttpQueryLifecycleContractSuite.scala
