# Spark and Scala compatibility on EMR 7.x

P05-T1 evidence reviewed on 2026-11-22 against Track 1 checkpoint `3579e1b`.

## Recommended Phase 6 candidate

Keep ScholarChain on Scala **3.3.9 LTS** and Java **17**.
Build a separate **Apache Spark 3.5.9 for Scala 2.13** distribution with YARN support
and Hadoop provided, and use it on **EMR 7.14.0** with its **Hadoop 3.4.2-amzn-2**.
Use Scala **2.13.18** as the one Scala standard library on the Spark job classpath.
Approve this candidate for local proof first, then decide on a bounded cloud run.

This is the lowest-cost candidate identified that preserves the Scala 3 requirement,
the existing `sparkAnalytics -> core` dependency, and the EMR 7.x Hadoop platform.
The project already resolves Spark `_2.13` artifacts and compiles Hadoop against
`hadoop-client-api` 3.4.1.
The proposed Spark distribution uses public upstream Hadoop 3.4.2 at build time and
the EMR Hadoop patch at runtime.
Building and testing on an existing Linux runner avoids a separate EMR build cluster.
An existing runner with sufficient disk and CPU is an assumption.
The local, YARN, and S3 compatibility of this exact combination remains untested.
[Version ledger][ledger], [sbt build][build], [assignment][spec], [EMR release][emr714].

## Published evidence and alternatives

- AWS's matrix lists 15 EMR 7.x releases, from 7.0.0 through 7.14.0, with Spark 3.5.
  It lists Scala 2.12.17 for 7.0.0 through 7.2.0 and 2.12.18 for the later releases.
  EMR 7.14.0 ships Spark `3.5.8-amzn-0`, Hadoop `3.4.2-amzn-2`, and defaults to
  Corretto 17 for both Spark and Hadoop.
  Regional availability in `us-east-2` is a preflight check for an approved run.
  [EMR 7.x matrix][emr-matrix], [EMR 7.14.0 release notes][emr714].
- Apache Spark 3.5.9 supports builds for either Scala 2.12 or 2.13 on Java 17.
  Scala 3.3.9 depends on `scala-library` 2.13.18, and its compiler consumes Scala 2.13
  libraries through sbt's `CrossVersion.for3Use2_13`.
  Spark 3.5.9's published `_2.13` core POM uses Scala 2.13.8 and the upstream
  compatibility guarantees cover loading its 2.13 binaries with 2.13.18.
  That guarantee covers the Scala ABI, with runtime integration still to prove.
  [Spark 3.5.9][spark35], [Scala 3.3.9 LTS][scala-lts],
  [Scala interoperability][scala-io], [Scala binary compatibility][scala-abi],
  [Scala library POM][scala-pom],
  [Spark core POM][spark-pom].
- **Stock EMR Spark 3.5 on Scala 2.12** uses the managed runtime and would save the
  distribution build, but it cannot load the existing Scala 3 job and core together.
  Spark's 2.12 and 2.13 Scala varargs signatures can link to different `Seq` classes
  and the application and Spark also expect different standard library ABIs.
  Using Java-style entry points leaves the Scala 3 job's runtime dependency in place.
  A job compiled for Scala 2.13 still mismatches stock EMR Spark 2.12.
  A separate 2.12 job or a Java or Python job using only serialized contracts would
  need a specification exception and its own versioned contract handling and tests.
  [Assignment][spec], [EMR 7.x matrix][emr-matrix], [Scala interoperability][scala-io].
- **Spark 4 on Scala 2.13** has the right Scala binary line, and upstream Spark 4.0.1
  supports Java 17.
  The published EMR 7.x matrix has no managed Spark 4 runtime.
  On EMR 7.x it still requires a custom distribution, plus a major upgrade and new
  validation of SQL, serialization, and graph dependencies.
  Revisit it if the approved platform changes or the Spark 3.5 route fails its gate.
  [Spark 4.0.1][spark40], [Spark migration guide][migration],
  [EMR 7.x matrix][emr-matrix].

## Packaging and deployment assumptions

Spark's published 3.5.9 Scala 2.13 tarball includes Hadoop 3.3.4 clients.
The published `without-hadoop` tarball is Scala 2.12, as shown by the release script.
Build the Scala 2.13, Hadoop-provided combination from the verified 3.5.9 source tag.
Apache documents the `scala-2.13`, `yarn`, and `hadoop-provided` build profiles.
Use the equivalent of the following flags and record the exact toolchain and output
SHA-256 after validating the resulting distribution.
[Apache release archive][archive], [release script][release-script],
[Spark build guide][spark-build], [Spark core POM][spark-pom].

```sh
./dev/make-distribution.sh --name scholarchain --tgz \
  -Pyarn -Pscala-2.13 -Phadoop-provided \
  -Dhadoop.version=3.4.2 -Dscala.version=2.13.18
```

- Have build-engineer verify the Spark assembly keeps core, uPickle, and the Scala 3
  library and excludes Scala 2.13's standard library, Spark, and Hadoop runtime JARs.
  The distribution supplies Scala 2.13.18 once to the driver and executors.
  The Hadoop and entity-resolution job assemblies keep their current packaging.
- Have infra-engineer deliver the pinned distribution once and invoke its own
  `spark-submit` by absolute path through an EMR step in YARN cluster mode.
  Localize its JARs through YARN, keep cluster Hadoop settings and S3A available,
  and keep managed Spark 2.12 JARs and defaults out of the custom classpaths.
  The upstream Hadoop-free launcher documents `SPARK_DIST_CLASSPATH` and Spark on
  YARN documents `spark.yarn.populateHadoopClasspath` and `spark.yarn.archive`.
  Use the EMR platform's matching Hadoop and S3A artifacts, and check which filesystem
  and committer actually load in the custom runtime.
  The smoke can use fixed executor counts without the managed external shuffle service.
  Any later use of that service needs a separately tested compatible configuration.
  [EMR step runner][step-runner], [Spark on YARN][spark-yarn],
  [Hadoop-free launcher guide][spark-hadoop], [EMR S3A guide][emr-s3a].
- Confirm exact EMR label availability and instance prices in `us-east-2` before cost
  approval.
  Run the local checks first, then combine the classpath smoke and bounded fixture run
  in one approved cluster lifecycle where possible.
  A single node is sufficient for the classpath smoke only if a distinct YARN driver
  and executor actually start and run tasks there.
  Use the smallest topology meeting the approved evidence goal, including separate
  workers if testing cross-host shuffle.
  Estimate EMR, EC2, EBS, S3 operations, and any network costs over a bounded lifetime
  including bootstrap and teardown.
  Fit the estimate within the remaining $25 course budget, obtain human approval,
  and use the approved `/run-pipeline` path with auto-termination and archived logs.
  No dollar estimate has been measured or approved for this candidate.
  [EMR cluster topology][emr-nodes], [EMR pricing][pricing].

## Phase 6 acceptance evidence

1. **Local build and integration.** Run `sbt check`, package the job, and inspect the
   JAR and runtime inventory for duplicate Scala, Spark, Hadoop, and S3A artifacts.
   Run the packaged entry point on Java 17 with upstream Spark 3.5.9 `_2.13` and the
   selected standard library, with multiple partitions and a real shuffle.
   Exercise core/uPickle decoding, Scala collections and executor closures, the Spark
   SQL operations used by the job, iterative checkpointing, and Parquet readback.
   Record Hadoop and JVM versions and distinguish a localhost proof from EMR evidence.
2. **Known graph and contract.** Read bounded J09 versioned inputs and accepted
   entity-resolution outputs when available.
   Check canonical pair deduplication by work, self-pair removal after resolution,
   unresolved mentions, isolates, year windows, and rejected inputs.
   Use a three-author paper plus a second two-author paper for the same pair to
   verify exact `jointPublicationCount = 2` and a separate D3 fractional weight
   `1/(3-1) + 1/(2-1) = 1.5` for community and bridge analysis.
   Include a triangle with a pendant edge and an isolated vertex to check component
   sizes 4 and 1, coreness 2/1/0, and a two-hop shortest path.
   Check community and bridge behavior against declared parameters on a hand-checkable
   graph and prove metric provenance and run-window fields on every output.
   Inspect execution plans for distributed transforms and keep the graph and any
   all-pairs results off the driver.
   If a producer path is parked, label fixture-backed coverage and retain that gap.
3. **Approved EMR proof.** Run the same immutable job and fixture on the named EMR
   release, with a YARN `cluster` driver and executor JVMs.
   Capture Spark, Scala, JVM, and Hadoop versions and representative Spark SQL,
   Scala 2 and 3 library, Hadoop, and S3A class origins from both execution roles.
   Demonstrate distributed task and shuffle execution with event logs, S3A read and
   authorized output commit, checkpoint creation and use, and Parquet readback.
   Confirm a retry with the same inputs preserves the logical outputs and manifest
   identity as specified, including handling of partial output.
   Archive release label, artifact hashes, application ID, stage DAG, partition and
   shuffle evidence, graph counts and distributions, window, paths, and manifests.
   Record class-loading, S3A, or runtime failure as an open compatibility blocker.

[Phase 6 and detailed Spark requirements][spec], [J09 contract][j09].

[archive]: https://archive.apache.org/dist/spark/spark-3.5.9/
[build]: ../../../build.sbt
[emr714]: https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-7140-release.html
[emr-matrix]:
  https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-release-app-versions-7.x.html
[emr-nodes]:
  https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-plan-instances.html
[emr-s3a]: https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-s3a-migrate.html
[j09]: ../../../modules/hadoop/J09.md
[ledger]: ../../../project/Versions.scala
[migration]: https://spark.apache.org/docs/4.0.1/sql-migration-guide.html
[pricing]: https://aws.amazon.com/emr/pricing/
[release-script]:
  https://github.com/apache/spark/blob/v3.5.9/dev/create-release/release-build.sh
[scala-abi]:
  https://docs.scala-lang.org/overviews/core/binary-compatibility-of-scala-releases.html
[scala-io]: https://docs.scala-lang.org/scala3/guides/migration/interoperability.html
[scala-lts]: https://www.scala-lang.org/news/3.3.9/
[scala-pom]: https://central.sonatype.com/artifact/org.scala-lang/scala3-library_3/3.3.9
[spark35]: https://spark.apache.org/docs/3.5.9/
[spark40]: https://spark.apache.org/docs/4.0.1/
[spark-build]: https://spark.apache.org/docs/3.5.9/building-spark.html
[spark-hadoop]: https://spark.apache.org/docs/3.5.9/hadoop-provided.html
[spark-pom]: https://central.sonatype.com/artifact/org.apache.spark/spark-core_2.13/3.5.9
[spark-yarn]: https://spark.apache.org/docs/3.5.9/running-on-yarn.html
[spec]: ../../spec/assignment.md
[step-runner]: https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-commandrunner.html
