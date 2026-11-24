package scholarchain.spark

import java.io.IOException
import java.net.URI
import java.nio.file.Files
import scala.util.Using

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.{FSDataOutputStream, Path, RawLocalFileSystem}

final class CloudExportPublicationSuite extends munit.FunSuite:
  test("a failed inventory upload leaves copied payloads without a success marker") {
    val fs = new RawLocalFileSystem:
      override def create(path: Path, overwrite: Boolean): FSDataOutputStream =
        if path.getName == "_publication-index.ndjson" && path.getParent.getName == "published"
        then throw IOException("fixture inventory write failure")
        super.create(path, overwrite)
    fs.initialize(URI.create("file:///"), new Configuration())
    val root = new Path(Files.createTempDirectory("spark-cloud-publication-").toUri)
    Using.resource(fs) { local =>
      try
        val stage = new Path(root, "staging")
        val output = new Path(root, "published")
        val metadata = "_run-manifest.json"
        val required = Set(metadata)
        CloudExportPublication.writeText(local, new Path(stage, metadata), "manifest")
        CloudExportPublication.writeText(local, new Path(stage, "parquet/part-00000"), "payload")
        val failure = intercept[IOException] {
          CloudExportPublication.publish(local, stage, local, output, required)
        }
        assertEquals(failure.getMessage, "fixture inventory write failure")
        assert(local.exists(new Path(output, "parquet/part-00000")))
        assert(!local.exists(new Path(output, "_SUCCESS")))
        val incomplete = intercept[IllegalArgumentException] {
          CloudExportPublication.verify(local, output, required)
        }
        assert(incomplete.getMessage.contains("incomplete cloud export"))
      finally local.delete(root, true)
    }
  }
