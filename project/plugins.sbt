// Plugin versions are pinned once, in project/Versions.scala (the `plugin*` vals).
// This file cannot import that object, because it defines the classpath the object is
// compiled on, so it reads the pins from the ledger text. Never write a version here.
def ledgerPin(name: String): String = {
  val text = scala.io.Source.fromFile(new java.io.File("project/Versions.scala")).mkString
  val Pattern = ("""val\s+""" + name + """\s*=\s*"([^"]+)"""").r
  Pattern
    .findFirstMatchIn(text)
    .map(_.group(1))
    .getOrElse(
      sys.error(s"project/Versions.scala has no pin named $name")
    )
}

// Formatter: `fmt` and the format check inside `check` (Scala 3 dialect, .scalafmt.conf).
addSbtPlugin("org.scalameta" % "sbt-scalafmt" % ledgerPin("pluginSbtScalafmt"))

// Packaging: sbt-assembly builds the fat jars for `packageJobs` (EMR job jars) and the
// services jar that `dockerLocal` puts in the image. One plugin for both, so Provided
// exclusion and merge rules live in one place. Chosen over sbt-native-packager because
// EMR needs a single self-contained jar, and the image is a plain Dockerfile (docker/).
addSbtPlugin("com.eed3si9n" % "sbt-assembly" % ledgerPin("pluginSbtAssembly"))
