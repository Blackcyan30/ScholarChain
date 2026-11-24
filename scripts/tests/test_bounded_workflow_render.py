"""Render the real course workflow expressions without an AWS provider or backend."""

import base64
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
from tempfile import TemporaryDirectory
import unittest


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

    def render(self, settings, *, accepts_runs=True):
        # Resolve real workflow expressions against concrete fixture resource attributes.
        workflow = (COURSE / "workflow.tf").read_text().split('\nresource "aws_sfn_', 1)[0]
        emr = (COURSE / "emr.tf").read_text().split('\nresource "aws_iam_', 1)[0]
        emr = emr.replace('"${path.module}/../../../../scripts/lib"',
                          json.dumps(str(ROOT / "scripts/lib")))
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

        fixture = emr + "\n" + workflow + """
variable "aws_account_id" { default = "111122223333" }
variable "region" { default = "us-east-2" }
variable "course_cleanup_enabled" { default = false }
locals {
  name_prefix = "fixture-course"
  tags = { Project = "ScholarChain" }
  fixture_lake = { for zone in ["raw", "artifact", "curated", "log"] :
    zone => { bucket = "fixture-${zone}" }
  }
  fixture_named = [{ name = "fixture" }]
  fixture_group = { id = "sg-fixture" }
  emr_pipeline_work_prefix = "pipeline-work"
  app_subnet_ids = ["subnet-fixture"]
}
"""
        return self.console_result(fixture, "local.pipeline_states", {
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
  fixture_lake = { for zone in ["curated", "raw", "artifact"] :
    zone => { arn = "arn:aws:s3:::fixture-${zone}" }
  }
  data_deletion_protection = false
  pipeline_four_stage = false
  emr_pipeline_work_prefix = "pipeline-work"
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

    def test_legacy_mode_retains_j01_and_optional_legacy_spark(self):
        for spark in (None, {"jar": "spark.jar", "main_class": "scholarchain.spark.Legacy",
                              "arguments": ["@HADOOP_OUTPUT@"]}):
            with self.subTest(spark=spark):
                states = self.render(self.settings() | {"spark": spark})
                self.assert_transitions_resolve(states)
                self.assertNotIn("RunBoundedHadoop", states)
                self.assertEqual("RunSpark" in states, spark is not None)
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

    def test_graph_mode_rejects_a_changed_publisher_digest_and_spark(self):
        config = self.graph_settings()
        bad_digest = config | {"hadoop_graph": config["hadoop_graph"] |
                               {"publisher_checksum_sha256": "A" * 43 + "="}}
        spark = {"jar": "spark.jar", "main_class": "scholarchain.spark.Legacy", "arguments": []}
        for rejected in (bad_digest, config | {"spark": spark}):
            with self.subTest(rejected=rejected), self.assertRaisesRegex(
                AssertionError, "Use legacy mode or pin the tracked DBLP sample",
            ):
                self.render(rejected)


if __name__ == "__main__":
    unittest.main()
