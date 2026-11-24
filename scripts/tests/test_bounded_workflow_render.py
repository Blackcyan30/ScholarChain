"""Render the real course workflow expressions without an AWS provider or backend."""

import base64
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
from xml.sax.saxutils import escape

from scripts.lib.phase12_ops import verify_spark_publication


ROOT = Path(__file__).resolve().parents[2]
COURSE = ROOT / "infra/terraform/environments/course"
TERRAFORM = os.environ.get("SC_TERRAFORM") or shutil.which("terraform")
REVISION = "c" * 40
SAMPLE_SHA = "60070d172bf81e6afc44d8d1678e8a2ccb330a1713764cac1c21dca37c06a30f"


@unittest.skipUnless(TERRAFORM, "set SC_TERRAFORM to the pinned Terraform executable")
class BoundedWorkflowRenderTest(unittest.TestCase):
    def console_result(self, content, expression, variables=None):
        with TemporaryDirectory() as temporary:
            root = Path(temporary)
            (root / "fixture.tf").write_text(content, encoding="utf-8")
            if variables is not None:
                (root / "fixture.auto.tfvars.json").write_text(json.dumps(variables))
            output = subprocess.run(
                [TERRAFORM, f"-chdir={root}", "console", "-no-color"],
                input=expression + "\n", text=True, capture_output=True, timeout=20,
                env={name: value for name, value in os.environ.items()
                     if not name.startswith(("TF_CLI_ARGS", "TF_DATA_DIR", "TF_WORKSPACE"))},
            )
            if output.returncode:
                self.fail(output.stderr or output.stdout)
            return json.loads(json.loads(output.stdout))

    def render(self, settings, *, accepts_runs=True, emr_policy=False):
        # Resolve real workflow expressions against concrete fixture resource attributes.
        workflow = (COURSE / "workflow.tf").read_text().split('\nresource "aws_sfn_', 1)[0]
        emr = (COURSE / "emr.tf").read_text().split('\nresource "aws_iam_', 1)[0]
        emr = emr.replace('"${path.module}/../../../../scripts/lib"',
                          json.dumps(str(ROOT / "scripts/lib")))
        policy = (COURSE / "data_access.tf").read_text().split(
            'resource "aws_iam_policy" "data_emr"', 1)[1].split("\n}\n", 1)[0]
        policy = "locals {\n  emr_policy =" + policy.split("  policy =", 1)[1] + "\n}"
        for resource, local in {
            "aws_s3_bucket.lake": "local.fixture_lake",
            "aws_iam_role.emr_service": "local.fixture_named",
            "aws_iam_instance_profile.emr_ec2": "local.fixture_named",
            "aws_emr_security_configuration.bounded": "local.fixture_named",
            "aws_security_group.emr_primary": "local.fixture_group",
            "aws_security_group.emr_core": "local.fixture_group",
            "aws_security_group.emr_service": "local.fixture_group",
        }.items():
            workflow = workflow.replace(resource, local)
            emr = emr.replace(resource, local)
            policy = policy.replace(resource, local)

        fixture = emr + "\n" + workflow + "\n" + policy + """
variable "aws_account_id" { default = "111122223333" }
variable "region" { default = "us-east-2" }
variable "course_cleanup_enabled" { default = false }
locals {
  name_prefix = "fixture-course"
  tags = { Project = "ScholarChain" }
  fixture_lake = { for zone in ["raw", "artifact", "curated", "graph", "log"] :
    zone => { bucket = "fixture-${zone}", arn = "arn:aws:s3:::fixture-${zone}" }
  }
  fixture_named = [{ name = "fixture" }]
  fixture_group = { id = "sg-fixture" }
  emr_pipeline_work_prefix = "pipeline-work"
  app_subnet_ids = ["subnet-fixture"]
  emr_spark_proof_arn = "arn:aws:s3:::fixture-graph/pipeline-work/*/spark/*"
  emr_log_object_arn = "arn:aws:s3:::fixture-log/emr/*"
  emr_bucket_arns = []
  emr_hadoop_proof_arns = []
  emr_input_object_arns = []
  emr_work_object_arns = []
}
"""
        expression = "local.emr_policy" if emr_policy else "local.pipeline_states"
        return self.console_result(fixture, expression, {
            "bounded_pipeline": settings, "pipeline_accepts_new_runs": accepts_runs,
        })

    @staticmethod
    def settings():
        return {
            "revision": REVISION, "source_key": "bounded/dblp/sample/dblp-sample.xml",
            "source_etag": "a" * 32, "snapshot_label": "sample", "hadoop_jar": "hadoop.jar",
            "ebs_kms_key_arn": "arn:aws:kms:us-east-2:111122223333:key/" + "1" * 36,
        }

    def graph_settings(self):
        def digest(name):
            sha = hashlib.sha256((ROOT / "scripts/lib" / name).read_bytes()).digest()
            return base64.b64encode(sha).decode()

        return self.settings() | {
            "mode": "hadoop-j09",
            "hadoop_graph": {"source_sha256": SAMPLE_SHA, "jar_checksum_sha256": "e" * 43 + "=",
                             "publisher_checksum_sha256": digest("bounded_hadoop_publication.py"),
                             "ops_checksum_sha256": digest("phase12_ops.py")},
        }

    @staticmethod
    def spark_settings():
        return {
            "mode": "spark-j09", "revision": REVISION, "snapshot_label": "sample",
            "ebs_kms_key_arn": "arn:aws:kms:us-east-2:111122223333:key/" + "1" * 36,
            "spark": {"jar": "sparkAnalytics-0.1.0-SNAPSHOT.jar",
                      "jar_checksum_sha256": "e" * 43 + "=", "hadoop_run_id": "hadoop-before",
                      "hadoop_j09_run_id": "run:" + "f" * 32,
                      "publication_index_sha256": "a" * 64, "j09_manifest_sha256": "b" * 64,
                      "input_inventory_sha256": "d" * 64, "start_year": 1989, "end_year": 2026},
        }

    def assert_transitions_resolve(self, states):
        for name, state in states.items():
            transitions = [state, *state.get("Catch", []), *state.get("Choices", [])]
            for transition in transitions:
                for field in ("Next", "Default"):
                    if field in transition:
                        self.assertIn(transition[field], states, f"{name}.{field}")

    def test_hadoop_graph_uses_pinned_launcher_and_canonical_seal(self):
        states = self.render(self.graph_settings())
        self.assert_transitions_resolve(states)
        self.assertNotIn("ExtractDblp", states)
        self.assertNotIn("RunSpark", states)
        self.assertEqual(states["CreateCluster"].get("Output"), "{% $states.result %}")
        cluster = states["CreateCluster"]["Arguments"]
        self.assertEqual(cluster["ReleaseLabel"], "emr-7.14.0")
        self.assertEqual(cluster["Applications"], [{"Name": "Hadoop"}])
        self.assertEqual(cluster["AutoTerminationPolicy"], {"IdleTimeout": 300})
        self.assertNotIn("ManagedScalingPolicy", cluster)
        self.assertEqual(
            [(group["InstanceRole"], group["InstanceCount"])
             for group in cluster["Instances"]["InstanceGroups"]],
            [("MASTER", 1), ("CORE", 1)],
        )
        step = states["RunBoundedHadoop"]["Arguments"]["Step"]["HadoopJarStep"]
        self.assertGreaterEqual(states["RunBoundedHadoop"]["TimeoutSeconds"], 920)
        self.assertEqual(step["Jar"], "command-runner.jar")
        prefix, suffix = "{% $append(", ", $runId) %}"
        self.assertTrue(step["Args"].startswith(prefix) and step["Args"].endswith(suffix))
        launcher = json.loads(step["Args"][len(prefix):-len(suffix)])
        self.assertEqual(launcher[:2], ["bash", "-c"])
        self.assertIn(SAMPLE_SHA, launcher)
        self.assertIn("scholarchain.hadoop.graphoutput.BoundedDblpGraphPipeline", launcher[2])
        self.assertEqual(states["HeadPublicationSeal"]["Arguments"]["Key"],
                         "{% $workKey & '_PUBLICATION_SUCCESS' %}")
        self.assertEqual(states["CheckPublicationSeal"]["Default"], "TerminateFailed")
        self.assertEqual(states["TerminateSucceeded"]["Next"], "ReportSuccess")
        self.assertEqual(states["TerminateSucceeded"]["TimeoutSeconds"], 1440)
        self.assertEqual(states["TerminateFailed"]["TimeoutSeconds"], 1440)

    def test_all_three_release_checksums_are_required_before_cluster_creation(self):
        states = self.render(self.graph_settings())
        self.assertEqual(states["CheckInputSize"]["Choices"][0]["Next"], "CheckReleaseArtifacts")
        preflight = states["CheckReleaseArtifacts"]
        self.assertEqual(preflight["Type"], "Parallel")
        self.assertEqual(preflight["Next"], "CreateCluster")
        self.assertEqual(preflight["Catch"][0]["Next"], "InvalidInput")
        inspected = {
            branch["States"]["HeadAsset"]["Arguments"]["Key"].rsplit("/", 1)[-1]
            for branch in preflight["Branches"]
        }
        self.assertEqual(inspected, {"hadoop.jar", "bounded_hadoop_publication.py", "phase12_ops.py"})
        for branch in preflight["Branches"]:
            states = branch["States"]
            self.assert_transitions_resolve(states)
            self.assertEqual(states["HeadAsset"]["Arguments"]["ChecksumMode"], "ENABLED")
            self.assertIn("ChecksumSHA256", states["VerifyAsset"]["Choices"][0]["Condition"])
            self.assertEqual(states["VerifyAsset"]["Default"], "InvalidAsset")

    def test_curated_proof_remains_create_only_and_no_delete_without_pipeline(self):
        data = (COURSE / "data.tf").read_text()
        access = (COURSE / "data_access.tf").read_text()
        protection = "  pipeline_immutable_objects =" + data.split(
            "  pipeline_immutable_objects =", 1)[1].split("\n}", 1)[0]
        key_rules = "  emr_hadoop_proof_arns =" + access.split(
            "  emr_hadoop_proof_arns =", 1)[1].split("\n  emr_input_object_arns", 1)[0]
        policy = "  policy = " + data.split('resource "aws_s3_bucket_policy" "lake_tls"', 1
                                             )[1].split("  policy = ", 1
                                                        )[1].split("\n\n  depends_on", 1)[0]
        fixture = """
locals {
  fixture_lake = { for zone in ["curated", "raw", "artifact", "graph"] :
    zone => { arn = "arn:aws:s3:::fixture-${zone}" }
  }
  data_deletion_protection = false
  pipeline_four_stage = false
  emr_pipeline_work_prefix = "pipeline-work"
  emr_spark_proof_arn = "arn:aws:s3:::fixture-graph/pipeline-work/*/spark/*"
""" + "\n".join((protection, key_rules, policy)) + "\n}"
        fixture = (fixture.replace("aws_s3_bucket.lake", "local.fixture_lake")
                   .replace("each.value.arn", 'local.fixture_lake["curated"].arn')
                   .replace("each.key", '"curated"'))
        rendered = self.console_result(fixture, "local.policy")
        rules = {rule["Sid"]: rule for rule in rendered["Statement"]}
        root = "arn:aws:s3:::fixture-curated/pipeline-work/*/hadoop/"
        proof_objects = {root + key for key in (
            "j09/*", "stages/*", "_driver-result.json", "_publication-index.json",
            "_PUBLICATION_SUCCESS",
        )}
        self.assertEqual(set(rules["RequireCreateOnlyPipelineWrites"]["Resource"]), proof_objects)
        self.assertEqual(set(rules["ProtectApprovedPipelineObjects"]["Resource"]), proof_objects)

    def test_legacy_mode_retains_j01(self):
        states = self.render(self.settings())
        self.assert_transitions_resolve(states)
        self.assertNotIn("RunBoundedHadoop", states)
        self.assertNotIn("RunSpark", states)
        self.assertEqual(states["TerminateSucceeded"]["TimeoutSeconds"], 420)
        self.assertEqual(states["CreateCluster"]["Arguments"]["ManagedScalingPolicy"]
                         ["ComputeLimits"]["MaximumCapacityUnits"], 3)
        self.assertEqual(states["ExtractDblp"]["Arguments"]["Step"]["HadoopJarStep"]
                         ["MainClass"], "scholarchain.hadoop.dblp.DblpExtractJob")

    def test_disabled_mode_builds_no_workflow_tasks(self):
        for config, starts in ((None, True), (self.graph_settings(), False)):
            with self.subTest(configured=config is not None):
                self.assertEqual(set(self.render(config, accepts_runs=starts)),
                                 {"PipelineDisabled"})

    def test_enriched_spark_uses_compatible_runtime_and_completed_j09(self):
        settings = self.spark_settings()
        states = self.render(settings)
        self.assert_transitions_resolve(states)
        cluster = states["CreateCluster"]["Arguments"]
        self.assertEqual(cluster["ReleaseLabel"], "emr-spark-8.2.0")
        self.assertEqual(cluster["Applications"], [{"Name": "Spark"}])
        self.assertEqual(cluster["AutoTerminationPolicy"], {"IdleTimeout": 300})
        self.assertNotIn("ManagedScalingPolicy", cluster)
        self.assertEqual([group["Market"] for group in cluster["Instances"]["InstanceGroups"]],
                         ["ON_DEMAND", "ON_DEMAND"])
        self.assertNotIn("ExtractDblp", states)
        self.assertNotIn("RunBoundedHadoop", states)
        self.assertNotIn("HeadBoundedInput", states)
        self.assertEqual(states["UseRequest"]["Next"], "CheckReleaseArtifacts")
        preflight = states["CheckReleaseArtifacts"]
        pinned = {branch["States"]["HeadAsset"]["Arguments"]["Key"]:
                  branch["States"]["VerifyAsset"]["Choices"][0]["Condition"]
                  for branch in preflight["Branches"]}
        source = "pipeline-work/hadoop-before/hadoop/"
        seal_hash = base64.b64encode(hashlib.sha256(b"sha256:" + b"a" * 64 + b"\n")
                                    .digest()).decode()
        self.assertIn(seal_hash, pinned[source + "_PUBLICATION_SUCCESS"])
        self.assertIn(settings["spark"]["jar_checksum_sha256"],
                      pinned[f"releases/{REVISION}/jobs/{settings['spark']['jar']}"])
        command = states["RunSpark"]["Arguments"]["Step"]["HadoopJarStep"]
        argv = self.spark_command(states)
        j09 = "s3://fixture-curated/" + source + "j09/"
        self.assertEqual(argv[argv.index("--j09") + 1], j09)
        self.assertEqual(argv[argv.index("--input-inventory") + 1], j09 + "_input-inventory.json")
        self.assertEqual(argv[argv.index("--j09-manifest-sha256") + 1], "b" * 64)
        self.assertEqual(argv[argv.index("--input-inventory-sha256") + 1], "d" * 64)
        self.assertEqual(argv[argv.index("--code-version") + 1], REVISION)
        self.assertIn("'--publish-root', $sparkOutput]", command["Args"])
        self.assertEqual(states["HeadSparkSeal"]["Arguments"]["Key"], "{% $exportKey & '_SUCCESS' %}")
        self.assertEqual(states["CheckSparkSeal"]["Choices"][0]["Next"], "TerminateSucceeded")
        self.assertEqual(states["CheckSparkSeal"]["Default"], "TerminateFailed")

    def test_spark_role_can_identify_absent_input_markers_and_fresh_graph_output(self):
        statements = self.render(self.spark_settings(), emr_policy=True)["Statement"]
        graph_bucket = "arn:aws:s3:::fixture-graph"
        curated_bucket = "arn:aws:s3:::fixture-curated"
        for bucket in (curated_bucket, graph_bucket):
            with self.subTest(bucket=bucket):
                self.assertTrue(any(
                    rule["Action"] == "s3:ListBucket" and bucket in (
                        [rule["Resource"]] if isinstance(rule["Resource"], str) else rule["Resource"])
                    and "Condition" not in rule for rule in statements
                ), "HEAD on an absent Spark directory marker must be able to return 404")
        object_reads = {arn for rule in statements if rule["Action"] == "s3:GetObject"
                        for arn in rule["Resource"] if arn.startswith(curated_bucket)}
        self.assertEqual(object_reads, {curated_bucket + "/pipeline-work/hadoop-before/hadoop/j09/*"})
        for rule in statements:
            if "s3:PutObject" in rule["Action"]:
                self.assertIn(graph_bucket + "/pipeline-work/*/spark/*", rule["Resource"])
                self.assertNotIn(graph_bucket + "/*", rule["Resource"])

    @staticmethod
    def spark_command(states):
        args = states["RunSpark"]["Arguments"]["Step"]["HadoopJarStep"]["Args"]
        return json.loads(args.removeprefix("{% $append(").split(", ['--output-root'", 1)[0])

    @unittest.skipUnless(os.environ.get("SC_RUN_SPARK_REPLAY") == "1",
                         "set SC_RUN_SPARK_REPLAY=1 to run the packaged sample")
    def test_rendered_spark_command_replays_a_real_hadoop_export(self):
        with TemporaryDirectory(dir=ROOT / "target") as temporary:
            directory = Path(temporary)
            fixtures = Path(__file__).with_name("fixtures")
            self.run_local([str(ROOT / "scripts/locked-check.sh"), "hadoop/assembly",
                            "sparkAnalytics/assembly", "export hadoop/Test/dependencyClasspath",
                            "export sparkAnalytics/Test/dependencyClasspath"], 900)
            java = Path(os.environ.get("JAVA_HOME", "")) / "bin/java" if os.environ.get(
                "JAVA_HOME") else Path("java")
            javac = java.with_name("javac")
            connector = "scholarchain.fixture.LocalCloudFileSystem"
            hadoop_jar = ROOT / "target/jobs/hadoop-0.1.0-SNAPSHOT.jar"
            hadoop_classpath = self.job_classpath("hadoop", hadoop_jar, directory)
            self.run_local([str(javac), "-cp", hadoop_classpath, "-d", str(directory),
                            str(fixtures / "LocalCloudFileSystem.java")], 30)
            settings = {"fs.hdfs.impl": connector, "fs.s3.impl": connector,
                        "scholarchain.fixture.directory": str(directory)}
            (directory / "core-site.xml").write_text(
                "<configuration>" + "".join(
                    f"<property><name>{name}</name><value>{escape(value)}</value></property>"
                    for name, value in settings.items()
                ) + "</configuration>", encoding="utf-8",
            )
            receipt = directory / "hadoop.json"
            sample = ROOT / "datasets/samples/dblp/dblp-sample.xml"
            self.run_local([
                str(java), "-Xmx768m", "-XX:ActiveProcessorCount=2",
                "-cp", hadoop_classpath, "scholarchain.hadoop.graphoutput.BoundedDblpGraphPipeline",
                "--input", str(sample), "--source-sha256", SAMPLE_SHA, "--output-base",
                "hdfs://fixture-hdfs/tmp/scholarchain/fixture/hadoop", "--snapshot-label", "sample",
                "--code-version", REVISION, "--reducers", "1", "--result-file", str(receipt),
            ], 300)
            hadoop = json.loads(receipt.read_bytes())
            self.assertEqual(hadoop["sourceSha256"], SAMPLE_SHA)
            tools = directory / "bin"
            tools.mkdir()
            for command in ("aws", "hadoop"):
                launcher = tools / command
                launcher.write_text(
                    f'#!/bin/sh\nexec "{sys.executable}" -B "{fixtures / "bounded_hadoop_command.py"}"'
                    f' {command} "$@"\n', encoding="utf-8",
                )
                launcher.chmod(0o700)
            publisher = [sys.executable, "-B", str(ROOT / "scripts/lib/bounded_hadoop_publication.py")]
            args = ["--bucket", "fixture-curated", "--expected-bucket-owner", "123456789012",
                    "--run-id", "fixture", "--snapshot-label", "sample", "--code-version", REVISION]
            env = {"SC_FIXTURE_ROOT": str(directory),
                   "PATH": str(tools) + os.pathsep + os.environ["PATH"]}
            self.run_local([*publisher, "publish", *args, "--result-file", str(receipt)], 90, env=env)
            hadoop_readback = json.loads(self.run_local([*publisher, "verify", *args], 90, env=env))
            self.assertFalse(any(row["path"] == "works" for row in json.loads((
                directory / "s3/fixture-curated/pipeline-work/fixture/hadoop/j09/_input-inventory.json"
            ).read_bytes())["j09"]))
            settings = self.spark_settings()
            jar = ROOT / "target/jobs" / settings["spark"]["jar"]
            settings["spark"].update(
                hadoop_run_id=hadoop_readback["runId"],
                hadoop_j09_run_id=hadoop_readback["stageRunIds"][-1],
                publication_index_sha256=hadoop_readback["publicationIndexSha256"],
                j09_manifest_sha256=hadoop_readback["j09ManifestSha256"],
                input_inventory_sha256=hadoop_readback["inputInventorySha256"],
                jar_checksum_sha256=base64.b64encode(bytes.fromhex(self.sha(jar))).decode(),
            )
            states = self.render(settings)
            self.assertEqual(states["CreateCluster"]["Arguments"]["ReleaseLabel"], "emr-spark-8.2.0")
            argv = self.spark_command(states)
            jar_position = argv.index(next(arg for arg in argv if arg.endswith(".jar")))
            self.assertTrue(argv[jar_position].endswith("/" + jar.name))
            arguments = dict(zip(argv[jar_position + 1::2], argv[jar_position + 2::2], strict=True))
            self.assertEqual(arguments["--input-inventory-sha256"],
                             hadoop_readback["inputInventorySha256"])
            self.assertEqual(arguments["--input-inventory"], hadoop_readback["inputInventoryS3Uri"])
            self.assertEqual(arguments["--j09"], hadoop_readback["j09S3Uri"])
            arguments["--output-root"] = "hdfs://fixture-hdfs/tmp/scholarchain/spark/replay"
            arguments["--publish-root"] = "s3://fixture-graph/pipeline-work/replay/spark/"
            # The scheduler is local. Both remote URI schemes map to fixture directories.
            arguments["--master"] = "local[2]"
            spark_main = argv[argv.index("--class") + 1]
            launch = [str(java), "-Xmx768m", "-XX:ActiveProcessorCount=2",
                      "-Dspark.ui.enabled=false", "-Dspark.driver.host=127.0.0.1",
                      *self.spark_java_modules(), "-cp",
                      self.job_classpath("spark", jar, directory), spark_main]
            self.run_local([*launch, *(arg for pair in arguments.items() for arg in pair)], 300)
            outputs = directory / "s3/fixture-graph/pipeline-work/replay/spark"
            export, = outputs.glob("run_id=*/window=1989-2026")
            self.assertEqual((export / "_SUCCESS").read_text(),
                             "sha256:" + self.sha(export / "_publication-index.ndjson") + "\n")
            run = json.loads((export / "_run-manifest.json").read_bytes())
            self.assertEqual(run["inputRunIds"], [hadoop["stages"][-1]["runId"]])
            self.assertEqual(run["parameters"]["exportFormatVersion"], "4")
            self.assertEqual(run["parameters"]["j09ManifestSha256"], hadoop["j09ManifestSha256"])
            counts = json.loads((export / "_counters.json").read_bytes())
            for key, value in (("works", 24), ("coauthor-edges", 107), ("runtime-metrics", 59),
                               ("load-manifests", 42), ("integrity-violations", 0)):
                self.assertEqual(counts[key], value)
            def read(name, limit):
                content = (export / name).read_bytes()
                self.assertLessEqual(len(content), limit)
                return content

            binding = {
                "curatedBucket": "fixture-curated", "graphBucket": "fixture-graph",
                "hadoopRunId": hadoop_readback["runId"],
                "hadoopJ09RunId": hadoop_readback["stageRunIds"][-1],
                "j09ManifestSha256": hadoop_readback["j09ManifestSha256"],
                "inputInventorySha256": hadoop_readback["inputInventorySha256"],
                "snapshotLabel": settings["snapshot_label"], "revision": REVISION,
                "startYear": settings["spark"]["start_year"],
                "endYear": settings["spark"]["end_year"],
            }
            prefix = arguments["--publish-root"] + export.relative_to(outputs).as_posix() + "/"
            readback = verify_spark_publication(read, prefix, binding)
            self.assertEqual(readback["neptuneCsvFiles"], 4)
            self.assertEqual(readback["runtimeMetricShards"], 2)
            self.assertEqual(readback["runtimeMetrics"], 59)
            part = next((directory / "s3/fixture-curated/pipeline-work/fixture/hadoop/j09/works")
                        .glob("part-*"))
            contents = part.read_bytes()
            part.write_bytes(bytes([contents[0] ^ 1]) + contents[1:])
            arguments["--output-root"] = "hdfs://fixture-hdfs/tmp/scholarchain/spark/tampered"
            arguments["--publish-root"] = "s3://fixture-graph/pipeline-work/tampered/spark/"
            self.run_local([*launch, *(arg for pair in arguments.items() for arg in pair)], 300,
                           expected_failure="cloud input SHA-256 mismatch")
            self.assertFalse((directory / "s3/fixture-graph/pipeline-work/tampered").exists())
            print("Verified packaged sample: 24 works, 107 coauthor edges, 59 metrics,"
                  " 4 Neptune CSVs, 42 load manifests, tampered J09 part refused")

    def run_local(self, args, timeout, *, env=None, expected_failure=None):
        process = subprocess.run(
            args, cwd=ROOT, capture_output=True, text=True, timeout=timeout,
            env={**os.environ, "SPARK_LOCAL_IP": "127.0.0.1", **(env or {})},
        )
        logs = (process.stdout + process.stderr)[-9000:]
        if expected_failure is None:
            self.assertEqual(process.returncode, 0, logs)
        else:
            self.assertNotEqual(process.returncode, 0, logs)
            self.assertIn(expected_failure, logs)
        return process.stdout

    @staticmethod
    def sha(path):
        return hashlib.sha256(path.read_bytes()).hexdigest()

    def job_classpath(self, module, jar, fixture):
        exported = (
            ROOT / f"modules/{module}/target/streams/test/dependencyClasspath/_global/streams/export"
        )
        jars = [value for value in exported.read_text().strip().split(os.pathsep)
                if value.endswith(".jar")]
        scala_library = [path for path in jars if Path(path).name.startswith("scala-library-2.13.")]
        self.assertEqual(len(scala_library), 1)
        return os.pathsep.join([str(fixture), *scala_library, str(jar), *jars])

    @staticmethod
    def spark_java_modules():
        packages = (
            "java.base/java.lang", "java.base/java.lang.invoke", "java.base/java.lang.reflect",
            "java.base/java.io", "java.base/java.net", "java.base/java.nio",
            "java.base/java.util", "java.base/java.util.concurrent",
            "java.base/java.util.concurrent.atomic", "java.base/jdk.internal.ref",
            "java.base/sun.nio.ch", "java.base/sun.nio.cs", "java.base/sun.security.action",
            "java.base/sun.util.calendar", "java.security.jgss/sun.security.krb5",
        )
        return [f"--add-opens={package}=ALL-UNNAMED" for package in packages]

    def test_graph_mode_rejects_a_changed_publisher_digest_and_spark(self):
        config = self.graph_settings()
        bad_digest = config | {"hadoop_graph": config["hadoop_graph"] |
                               {"publisher_checksum_sha256": "A" * 43 + "="}}
        spark = self.spark_settings()["spark"]
        for rejected, message in (
            (bad_digest, "pin the tracked sample"),
            (config | {"spark": spark}, "configure only approved Hadoop inputs"),
            (self.spark_settings() | {"spark": spark | {"hadoop_run_id": "../other"}},
             "pinned Spark assembly"),
        ):
            with self.subTest(rejected=rejected), self.assertRaisesRegex(
                AssertionError, message,
            ):
                self.render(rejected)


if __name__ == "__main__":
    unittest.main()
