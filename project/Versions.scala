/** The single version ledger: every library and sbt plugin pin lives here, exactly once.
  *
  * Rules: exact versions only, no ranges, no "latest", no "+" suffix. Library values are moved only
  * by dependency-updater; the structure of this file, the plugin pins and the Scala version belong
  * to build-engineer.
  *
  * Other pins, stated once elsewhere because their owner is not the build:
  *   - sbt itself: project/build.properties (sbt.version)
  *   - scalafmt-core: .scalafmt.conf (matches toolchain/versions.env)
  *   - Docker base image tag and digest: docker/services/Dockerfile (FROM line)
  *   - JDK, sbt launcher, scalafmt CLI: toolchain/
  *
  * project/plugins.sbt cannot see this object (it defines the classpath this file is compiled on),
  * so it reads the `plugin*` vals below as text. They are still pinned here and nowhere else.
  */
object Versions {

  // Language: Scala 3 LTS line. LTS keeps the Scala 2.13 library ABI that Spark's
  // CrossVersion.for3Use2_13 artifacts need.
  val scala3 = "3.3.9"

  // Target JVM release (scalac -release, javac --release): EMR 7.x and the Corretto 17
  // service image run Java 17, so bytecode and Java API are pinned to 17.
  val jvmRelease = "17"

  // Runtime-supplied platform (Provided). Spark 3.5.x and Hadoop 3.4.x are the lines
  // EMR 7.x ships (Java 17). Re-check against the target EMR release notes before deploy.
  val hadoop = "3.4.1"
  val spark = "3.5.9"

  // The only JSON library of the codebase.
  val upickle = "4.4.3"

  // The only test framework of the codebase.
  val munit = "1.3.6"

  // Typesafe Config (HOCON), plain Java artifact, core only.
  val typesafeConfig = "1.4.10"

  // AWS SDK Java v2 clients for the storage adapters.
  val awsSdk = "2.59.7"

  // Logging: API on the compile classpath, one implementation in Runtime scope.
  val slf4j = "2.0.20"
  val logback = "1.5.38"

  // sbt plugins (read as text by project/plugins.sbt, see the header).
  val pluginSbtScalafmt = "2.6.2"
  val pluginSbtAssembly = "2.5.0"
}
