// ScholarChain build: executable policy. Versions live only in project/Versions.scala.
//
// Environment input surface. The build definition itself reads no environment variable.
// The tool layer around it does; a new input needs build-engineer approval and a line
// here:
//   - JAVA_HOME and PATH, which pick the JDK sbt runs on. toolchain/env.sh sets both (and
//     honours SCHOLARCHAIN_TOOLS for the tool directory). The bytecode level and Java API
//     are pinned by Versions.jvmRelease (-release), so the JDK cannot change the output;
//     a JDK that cannot enforce it fails the load.
//   - The sbt launcher and JVM inherit SBT_OPTS, JAVA_OPTS, JAVA_TOOL_OPTIONS,
//     JDK_JAVA_OPTIONS, _JAVA_OPTIONS and SBT_NATIVE_CLIENT.
//     They can override the pinned sbt version, resolvers and JVM flags; a reproducible
//     build needs them unset.
//   - dockerLocal only: the docker CLI's DOCKER_* variables (DOCKER_HOST, DOCKER_CONTEXT,
//     DOCKER_DEFAULT_PLATFORM and the rest).
// The build holds no secrets, cloud endpoints, bucket names, account IDs or deployment
// steps. Procedures belong in scripts/.
//
// Deliberate absences (one choice per concern, never a second):
//   - JSON: uPickle only. No circe, play-json, json4s, jackson-module-scala or spray-json
//     as a declared dependency. (Spark and Hadoop bring their own Jackson/json4s on the
//     cluster; application code must not use them.)
//   - Tests: MUnit only. No ScalaTest, specs2 or JUnit-style framework.
//   - Logging: slf4j-api everywhere, one implementation (logback) in Runtime scope.

import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.FileTime

val V = Versions

// Fail fast: compiling with --release N needs a full JDK (lib/ct.sym) of at least N. A
// JRE-only or too-old JDK would otherwise compile against its own, wrong, Java API.
val runningJdk = java.lang.Runtime.version().feature()
val hasCtSym = new File(sys.props("java.home"), "lib/ct.sym").exists
val jdkCheck: Unit =
  if (runningJdk < V.jvmRelease.toInt || !hasCtSym)
    throw new MessageOnlyException(
      s"JDK $runningJdk at ${sys.props("java.home")} cannot enforce --release ${V.jvmRelease} " +
        "(too old, or no lib/ct.sym); run `source toolchain/env.sh` to use the pinned JDK."
    )

ThisBuild / scalaVersion := V.scala3
ThisBuild / organization := "scholarchain"
ThisBuild / version := "0.1.0-SNAPSHOT"
ThisBuild / scalacOptions ++= Seq("-deprecation", "-feature", "-unchecked", "-Werror")
// Pin the target JVM: bytecode level and Java API, whatever JDK runs sbt.
ThisBuild / scalacOptions ++= Seq("-release", V.jvmRelease)
ThisBuild / Compile / compile / javacOptions ++= Seq("--release", V.jvmRelease)

// Run one test task at a time across modules to bound local memory use.
Global / concurrentRestrictions += Tags.limit(Tags.Test, 1)

// Paths ---------------------------------------------------------------------------

val unitTestRoot = Def.setting((ThisBuild / baseDirectory).value / "tests" / "module-unit")

// Test layout shared by every test root (module unit tests, contracts, adversarial).
// The folder itself is the test source root and <folder>/resources is the only resource
// root. Because resources/ sits inside the source root, it is excluded from source
// discovery, so a .scala or .java file placed there is never compiled (it is only copied
// as a resource). A leftover <folder>/target is excluded the same way. Owners put
// sources anywhere under the folder except resources/ and target/.
def testRootSettings(root: Def.Initialize[File]): Seq[Setting[_]] = Seq(
  // Never compile stray .scala files sitting in the project base folder in Compile (no
  // MUnit there); the test sources are the Test root only.
  sourcesInBase := false,
  Test / unmanagedSourceDirectories := Seq(root.value),
  Test / unmanagedResourceDirectories := Seq(root.value / "resources"),
  Test / unmanagedSources / excludeFilter := {
    val resDir = (root.value / "resources").getCanonicalFile.toPath
    val targetDir = (root.value / "target").getCanonicalFile.toPath // stale build output
    (Test / unmanagedSources / excludeFilter).value ||
    new SimpleFileFilter(f => {
      val p = f.getCanonicalFile.toPath
      p.startsWith(resDir) || p.startsWith(targetDir)
    })
  },
  // Test-only library (Test scope).
  libraryDependencies += "org.scalameta" %% "munit" % V.munit % Test
)

// One runtime module: sources in modules/<folder>, unit tests in
// tests/module-unit/<folder>. Test sources and resources come ONLY from the tests/ tree,
// never from src/test.
def module(id: String, folder: String): Project =
  Project(id, file(s"modules/$folder"))
    .settings(testRootSettings(Def.setting(unitTestRoot.value / folder)))

// Packaging ----------------------------------------------------------------------
// No deployment, upload, registry or S3 path here: these tasks only write under target/.
//
// Job jars (packageJobs): hadoop, entityResolution and sparkAnalytics are the EMR jobs.
// storage is NOT a job: it is a library bundled into the services jar (through rag and
// services). If storage loaders later run as their own EMR step or task, give that
// project the assembly settings below and add it to packageJobs. assembly packages the
// Runtime classpath, so Provided Hadoop and Spark stay out; the Scala 3 library and
// uPickle go in. Job jars land in target/jobs/ with deterministic names.

val jarsDir = Def.setting((ThisBuild / baseDirectory).value / "target" / "jobs")
// The services jar is not a job: it goes to target/services/ (the dockerLocal input).
val servicesJarDir = Def.setting((ThisBuild / baseDirectory).value / "target" / "services")

def packagingSettings(outDir: Def.Initialize[File]) = Seq(
  assembly / assemblyJarName := s"${name.value}-${version.value}.jar",
  assembly / assemblyOutputPath := outDir.value / (assembly / assemblyJarName).value,
  assembly / test := {}, // `check` owns testing; packaging never reruns tests
  assembly / assemblyMergeStrategy := {
    val default = (assembly / assemblyMergeStrategy).value // plugin default as fallback
    (path: String) =>
      path match {
        case PathList("META-INF", "services", _*) => MergeStrategy.concat
        // Netty loads each module's distinct version properties through one classloader.
        case "META-INF/io.netty.versions.properties" => MergeStrategy.concat
        case PathList("META-INF", xs @ _*)
            if xs.lastOption.exists(_.toLowerCase.matches(".*\\.(sf|dsa|rsa)")) =>
          MergeStrategy.discard
        case PathList("META-INF", "MANIFEST.MF")                        => MergeStrategy.discard
        case "module-info.class" | PathList("META-INF", "versions", _*) => MergeStrategy.discard
        case other                                                      => default(other)
      }
  }
)

// Local image (dockerLocal): plain Dockerfile in docker/services/, driven by this task.
// Chosen over sbt-native-packager: the Dockerfile is the reviewable pinned-base, non-
// root, percentage memory policy, with no generated layers and no plugin to keep in
// step. Local daemon only: no push, no registry, no account IDs. Not part of `check`;
// it needs a Docker daemon.
val dockerLocalBuild = taskKey[Unit]("Build the local services image with the docker CLI")
val dockerImageName = "scholarchain-services:local"

val dockerSettings = Seq(
  dockerLocalBuild := Def.taskDyn {
    val log = streams.value.log
    val dockerOk =
      try
        scala.sys.process
          .Process(Seq("docker", "info"))
          .!(scala.sys.process.ProcessLogger(_ => ())) == 0
      catch { case _: java.io.IOException => false }
    if (!dockerOk)
      throw new MessageOnlyException(
        "dockerLocal needs the docker CLI on PATH and a running daemon; `docker` was not found " +
          "or failed. Install Docker locally and rerun. Nothing was built."
      )
    Def.task {
      val jar = (assembly).value
      val root = (ThisBuild / baseDirectory).value
      val ctx = root / "target" / "docker" / "services"
      IO.delete(ctx)
      IO.createDirectory(ctx)
      IO.copyFile(jar, ctx / "app.jar")
      IO.copyFile(root / "docker" / "services" / "Dockerfile", ctx / "Dockerfile")
      val code =
        scala.sys.process.Process(Seq("docker", "build", "-t", dockerImageName, ctx.getPath)).!
      if (code != 0) sys.error(s"docker build failed with exit code $code")
      log.info(s"built local image $dockerImageName")
    }
  }.value
)

// Modules and the dependency graph (AGENTS.md boundary table) -----------------------
//   core -> (external libraries only)
//   hadoop, entityResolution, sparkAnalytics, storage -> core
//   rag -> core, storage
//   services -> core, rag, storage
// Pipeline stages exchange data through versioned core contracts on S3, never by code
// imports. No module depends on services. The graph is acyclic by construction.

lazy val core = module("core", "core")
  .settings(
    libraryDependencies ++= Seq(
      "com.lihaoyi" %% "upickle" % V.upickle, // the only JSON library
      "org.slf4j" % "slf4j-api" % V.slf4j,
      // Plain Java artifact (single %, no Scala cross-version); config loading for core.
      "com.typesafe" % "config" % V.typesafeConfig
    )
  )

// Hadoop: the shaded client API is Java and Scala-version independent, and EMR supplies
// it, so it is Provided (compile and test classpath, not packaged).
lazy val hadoop = module("hadoop", "hadoop")
  .dependsOn(core)
  .settings(packagingSettings(jarsDir))
  .settings(
    libraryDependencies ++= Seq(
      "org.apache.hadoop" % "hadoop-client-api" % V.hadoop % Provided,
      // Test only: the shaded client runtime carries common, mapreduce-client-core, -common and
      // -jobclient, so LocalJobRunner (mapreduce.framework.name=local) runs real MapReduce jobs
      // in unit tests with no native libs, no cluster and no second Hadoop version; it brings no
      // log4j binding, so no slf4j clash. Never packaged: EMR supplies Hadoop at runtime.
      "org.apache.hadoop" % "hadoop-client-runtime" % V.hadoop % Test
    )
  )

lazy val entityResolution = module("entityResolution", "entity-resolution")
  .dependsOn(core)
  .settings(packagingSettings(jarsDir))
  .settings(
    // The optional live adjudicator needs the SDK in its job jar.
    libraryDependencies += "software.amazon.awssdk" % "bedrockruntime" % V.awsSdk
  )

// Spark compatibility: OPEN BLOCKING PROBLEM, not a mitigated risk. Scala 3 can consume
// only Scala 2.13 artifacts (CrossVersion.for3Use2_13), and Scala 3 code needs the 2.13
// standard library at runtime. EMR 7.x runs Spark 3.5 built for Scala 2.12, so its
// scala-library 2.12 is what loads on the cluster. Even with no Scala collections
// crossing the Spark boundary, the job's own code (uPickle, contracts, lambdas)
// runs against the wrong standard library, and Spark's Scala varargs methods (select,
// groupBy, agg) erase to different Seq types in 2.12 and 2.13 and fail at link time with
// NoSuchMethodError. Compiling here against spark-sql_2.13 proves only that it compiles,
// not that a job runs on EMR. Keeping calls DataFrame/SQL-shaped does not fix this.
// Resolution needs a human decision before phase 6 cloud runs: a Spark runtime built for
// Scala 2.13 (Spark 4.x), a self-shipped 2.13 Spark distribution, or the Spark module on
// Scala 2.13. The Spark line and Scala version are deliberately left unchanged here.
lazy val sparkAnalytics = module("sparkAnalytics", "spark")
  .dependsOn(core)
  .settings(packagingSettings(jarsDir))
  .settings(
    libraryDependencies +=
      ("org.apache.spark" %% "spark-sql" % V.spark % Provided).cross(CrossVersion.for3Use2_13)
  )
  .settings(
    // Spark tests and fixture mains share the bounded JVM settings. Run suites serially
    // because Spark permits only one active SparkContext per JVM.
    Test / fork := true,
    Test / parallelExecution := false,
    Test / javaOptions ++= Seq(
      "-Xms128m",
      "-Xmx768m",
      "-XX:ActiveProcessorCount=2",
      // Match the Java 17 access and reflection options in Spark's JavaModuleOptions.
      "--add-opens=java.base/java.lang=ALL-UNNAMED",
      "--add-opens=java.base/java.lang.invoke=ALL-UNNAMED",
      "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED",
      "--add-opens=java.base/java.io=ALL-UNNAMED",
      "--add-opens=java.base/java.net=ALL-UNNAMED",
      "--add-opens=java.base/java.nio=ALL-UNNAMED",
      "--add-opens=java.base/java.util=ALL-UNNAMED",
      "--add-opens=java.base/java.util.concurrent=ALL-UNNAMED",
      "--add-opens=java.base/java.util.concurrent.atomic=ALL-UNNAMED",
      "--add-opens=java.base/jdk.internal.ref=ALL-UNNAMED",
      "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED",
      "--add-opens=java.base/sun.nio.cs=ALL-UNNAMED",
      "--add-opens=java.base/sun.security.action=ALL-UNNAMED",
      "--add-opens=java.base/sun.util.calendar=ALL-UNNAMED",
      "--add-opens=java.security.jgss/sun.security.krb5=ALL-UNNAMED",
      "-Djdk.reflect.useDirectMethodHandle=false"
    )
  )

lazy val storage = module("storage", "storage")
  .dependsOn(core)
  .settings(
    // Storage owns the AWS adapters, including SQS for the embedding work queue.
    // The SDK's shaded JSON codec is internal; application JSON continues to use uPickle.
    libraryDependencies ++=
      Seq("s3", "neptunedata", "dynamodb", "s3vectors", "bedrockruntime", "sqs").map { service =>
        "software.amazon.awssdk" % service % V.awsSdk
      }
  )

lazy val rag = module("rag", "rag")
  .dependsOn(core, storage)
  .settings(
    Compile / resourceGenerators += Def.task {
      val root = (ThisBuild / baseDirectory).value.toPath.toRealPath()
      val managed = (Compile / resourceManaged).value
      val semantic = "prompts/schemas/semantic-context-v1.json"
      val synthesis = Seq(
        "prompts/runtime/answer-synthesis-v1.txt",
        "prompts/schemas/answer-claims-v1.json"
      )
      // Older checkouts can package the semantic schema alone if both synthesis paths are absent.
      val legacy = synthesis.forall(path => Files.notExists(root.resolve(path), NOFOLLOW_LINKS))
      val required = if (legacy) Seq(semantic) else semantic +: synthesis
      val resources = required.map { path =>
        val source = root.resolve(path)
        if (!Files.isRegularFile(source, NOFOLLOW_LINKS) || source.toRealPath() != source)
          throw new MessageOnlyException(s"RAG packaging requires a regular canonical asset: $path")
        (source.toFile, managed / path)
      }
      resources.map { case (source, target) =>
        val destination = target.toPath
        if (!target.isFile || Files.mismatch(source.toPath, destination) != -1L) {
          val previousMtime = target.lastModified()
          IO.copyFile(source, target)
          // sbt's resource sync uses mtimes. A same-tick write must still invalidate it.
          if (target.lastModified() == previousMtime)
            Files.setLastModifiedTime(destination, FileTime.fromMillis(previousMtime + 1L))
        }
        target
      }
    }.taskValue
  )

// Only the service image runs a long-lived JVM that owns its logging, so the logback
// implementation lives here, in Runtime scope. Hadoop and Spark jobs use the cluster's
// own log4j binding, so no second slf4j binding is added to the other modules.
lazy val services = module("services", "services")
  .dependsOn(core, rag, storage)
  .settings(packagingSettings(servicesJarDir))
  .settings(dockerSettings)
  .settings(
    libraryDependencies += "ch.qos.logback" % "logback-classic" % V.logback % Runtime
  )

// AWS-free test projects, owned by test-engineer, test-only and never a dependency of any
// module. Each sees every module's public API.
//   tests/contracts   contract tests (fakes and frozen fixtures, no AWS)
//   tests/adversarial adversarial black-box tests built on fakes and fixtures, no AWS
// Both are separate projects with the same layout (testRootSettings) and both sit in the
// root aggregate, so `check` runs them. Chosen over a single combined project so each
// suite keeps its own folder, report and failure scope.
// Live AWS tests have a separate configuration on contractTests, never selected by
// ordinary Test/test or check. End-to-end tests remain outside the sbt projects.
def blackBoxTests(id: String, folder: String): Project =
  Project(id, file(s"tests/$folder"))
    .dependsOn(core, hadoop, entityResolution, sparkAnalytics, storage, rag, services)
    .settings(testRootSettings(Def.setting((ThisBuild / baseDirectory).value / "tests" / folder)))
    .settings(
      // Output goes outside the test source root, so generated files under target/ are
      // never discovered as test sources.
      target := (ThisBuild / baseDirectory).value / "target" / "tests" / folder,
      Compile / unmanagedSourceDirectories := Nil,
      publish / skip := true
    )

lazy val AwsIntegration = config("awsIntegration") extend Test

lazy val contractTests = blackBoxTests("contractTests", "contracts")
  .configs(AwsIntegration)
  .settings(inConfig(AwsIntegration)(Defaults.testSettings))
  .settings(
    AwsIntegration / unmanagedSourceDirectories :=
      Seq((ThisBuild / baseDirectory).value / "tests" / "integration" / "scala"),
    AwsIntegration / unmanagedResourceDirectories :=
      Seq((ThisBuild / baseDirectory).value / "tests" / "integration" / "resources"),
    // Share compiled offline helpers and fixtures, never Test's test task or sources.
    AwsIntegration / dependencyClasspath ++= (Test / exportedProducts).value
  )
lazy val adversarialTests = blackBoxTests("adversarialTests", "adversarial")
  .settings(
    // LocalJobRunner exercises Hadoop jobs in black-box tests without packaging Hadoop.
    libraryDependencies ++= Seq(
      "org.apache.hadoop" % "hadoop-client-api" % V.hadoop % Test,
      "org.apache.hadoop" % "hadoop-client-runtime" % V.hadoop % Test
    )
  )

// Root: aggregates everything, so `test` and `Test/compile` cover all modules and the
// contract and adversarial tests. Holds no sources.
lazy val root = (project in file("."))
  .aggregate(
    core,
    hadoop,
    entityResolution,
    sparkAnalytics,
    storage,
    rag,
    services,
    contractTests,
    adversarialTests
  )
  .settings(
    name := "scholarchain",
    publish / skip := true
  )

// markTestRun and aliases ---------------------------------------------------------

val markTestRun = taskKey[Unit](
  "Touch .claude/.last-test-run, only after every test in every project has passed"
)

ThisBuild / markTestRun := {
  // Depending on the aggregated test results makes a failing test abort this task before
  // the body runs, so the marker is untouched on any failure.
  val results = (Test / test).all(ScopeFilter(inAnyProject)).value
  val marker = (ThisBuild / baseDirectory).value / ".claude" / ".last-test-run"
  IO.createDirectory(marker.getParentFile)
  IO.touch(marker, setModified = true)
  streams.value.log.info(s"markTestRun: ${results.size} project test runs passed, touched $marker")
}

// validateDatasets: dataset manifest check. Deliberately NOT part of `check`: it needs
// network on first run (uv fetches pinned pyyaml) plus uv, xmllint and jq, while `check`
// stays offline. Run it with `sbt validateDatasets`.
val validateDatasets = taskKey[Unit]("Run datasets/scripts/validate-manifest.sh")
ThisBuild / validateDatasets := {
  val script = (ThisBuild / baseDirectory).value / "datasets" / "scripts" / "validate-manifest.sh"
  val code = scala.sys.process.Process(Seq("bash", script.getPath)).!
  if (code != 0) sys.error(s"validate-manifest.sh failed with exit code $code")
}

addCommandAlias("fmt", "scalafmtAll; scalafmtSbt")
// check = format check, compile (main and test), all tests including tests/contracts
// and tests/adversarial (no AWS), then the marker. markTestRun runs every project's
// Test/test itself (once), so the alias has no separate `test` step. The alias stops at
// the first failure.
addCommandAlias(
  "check",
  "scalafmtCheckAll; scalafmtSbtCheck; compile; Test/compile; markTestRun"
)

addCommandAlias(
  "packageJobs",
  "hadoop/assembly; entityResolution/assembly; sparkAnalytics/assembly"
)
addCommandAlias("dockerLocal", "services/dockerLocalBuild")
