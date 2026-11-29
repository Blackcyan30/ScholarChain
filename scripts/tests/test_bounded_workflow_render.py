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
JSONATA_MODULE = os.environ.get("SC_JSONATA_MODULE")
NODE = shutil.which("node")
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
            if output.returncode or output.stderr:
                self.fail(output.stderr or output.stdout)
            return json.loads(json.loads(output.stdout))

    def render(self, settings, *, accepts_runs=True, emr_policy=False, window=None,
               launch_policy=False, pointer=False, retired=False):
        # Resolve real workflow expressions against concrete fixture resource attributes.
        workflow_source = (COURSE / "workflow.tf").read_text()
        workflow = workflow_source.split('\nresource "aws_sfn_', 1)[0]
        if pointer:
            pointer_body = workflow_source.split(
                'resource "aws_ssm_parameter" "pipeline_window_version" {', 1,
            )[1].split("\n}", 1)[0]
            pointer_body = pointer_body.replace(
                "aws_sfn_state_machine.bounded.state_machine_version_arn",
                '"arn:aws:states:us-east-2:111122223333:stateMachine:fixture-course-bounded-pipeline:9"',
            )
            workflow += "\nlocals { test_pointer = {" + pointer_body + "\n} }"
        emr = (COURSE / "emr.tf").read_text().split('\nresource "aws_iam_', 1)[0]
        emr = emr.replace('"${path.module}/../../../../scripts/lib"',
                          json.dumps(str(ROOT / "scripts/lib")))
        policy = (COURSE / "data_access.tf").read_text().split(
            'resource "aws_iam_policy" "data_emr"', 1)[1].split("\n}\n", 1)[0]
        policy = "locals {\n  emr_policy =" + policy.split("  policy =", 1)[1] + "\n}"
        if launch_policy:
            workflow_access = (COURSE / "workflow_access.tf").read_text().split(
                "locals {\n  pipeline_create_tag_conditions", 1,
            )[1]
            tag_conditions, workflow_access = workflow_access.split('\nresource "aws_iam_role_policy"', 1)
            statement = workflow_access.split("  policy =", 1)[1].split("\n}\n", 1)[0]
            policy += "\nlocals {\n  pipeline_create_tag_conditions" + tag_conditions
            policy += "\nlocals {\n  launch_policy =" + statement + "\n}\n"
        for resource, local in {
            "aws_s3_bucket.lake": "local.fixture_lake",
            "aws_iam_role.emr_service": "local.fixture_named",
            "aws_iam_role.emr_ec2": "local.fixture_named",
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
variable "course_window_admission" { default = null }
variable "course_retire_nat" { default = false }
variable "course_retire_neptune" { default = false }
locals {
  name_prefix = "fixture-course"
  tags = { Project = "ScholarChain" }
  fixture_lake = { for zone in ["raw", "artifact", "curated", "graph", "log"] :
    zone => { bucket = "fixture-${zone}", arn = "arn:aws:s3:::fixture-${zone}" }
  }
  fixture_named = [{ name = "fixture", arn = "arn:aws:iam::111122223333:role/fixture" }]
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
        expression = "jsonencode(local.test_pointer)" if pointer else (
            "local.launch_policy" if launch_policy else
            "local.emr_policy" if emr_policy else "local.pipeline_states"
        )
        return self.console_result(fixture, expression, {
            "bounded_pipeline": settings, "pipeline_accepts_new_runs": accepts_runs,
            "course_window_admission": window, "course_retire_nat": retired,
            "course_retire_neptune": retired,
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
  fixture_lake = { for zone in ["curated", "raw", "artifact", "graph", "report"] :
    zone => { arn = "arn:aws:s3:::fixture-${zone}" }
  }
  data_deletion_protection = false
  pipeline_four_stage = false
  neptune_loader_csv_prefix = null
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

    def test_window_binds_exact_run_and_deadline_before_cluster_creation(self):
        window = {"run_id": "approved-run", "launch_by": "2026-11-25T02:30:00Z"}
        settings = self.graph_settings()
        states = self.render(settings, window=window)
        self.assert_transitions_resolve(states)
        check = states["ValidateRequest"]
        predicate = check["Choices"][0]["Condition"]
        self.assertIn("$states.input.runId = 'approved-run'", predicate)
        self.assertIn("$states.context.Execution.Name = 'approved-run'", predicate)
        self.assertIn("$toMillis($states.context.Execution.StartTime) < ", predicate)
        self.assertIn("$toMillis('2026-11-25T02:30:00Z')", predicate)
        self.assertEqual(check["Choices"][0]["Next"], "DescribeWindowExecution")
        self.assertEqual(states[check["Default"]]["Type"], "Fail")
        self.assertEqual([tag for tag in states["CreateCluster"]["Arguments"]["Tags"]
                          if tag["Key"] == "ScholarChainRun"],
                         [{"Key": "ScholarChainRun", "Value": "approved-run"}])

        policy = self.render(settings, window=window, launch_policy=True)
        statements = {row["Sid"]: row for row in policy["Statement"]}
        self.assertEqual(statements["DenyExpiredWindowClusterStarts"], {
            "Sid": "DenyExpiredWindowClusterStarts", "Effect": "Deny",
            "Action": "elasticmapreduce:RunJobFlow", "Resource": "*",
            "Condition": {"DateGreaterThanEquals": {"aws:CurrentTime": window["launch_by"]}},
        })
        self.assertEqual(statements["CreateOnlyProjectClusters"]["Condition"]["StringEquals"]
                         ["aws:RequestTag/ScholarChainRun"], "approved-run")
        self.assertEqual(statements["DenyUnapprovedWindowClusterStarts"]["Condition"],
                         {"StringNotEquals": {"aws:RequestTag/ScholarChainRun": "approved-run"}})

        policy = self.render(settings, launch_policy=True)
        ordinary = {row["Sid"] for row in policy["Statement"]}
        self.assertNotIn("DenyExpiredWindowClusterStarts", ordinary)
        self.assertNotIn("DenyUnapprovedWindowClusterStarts", ordinary)

    def test_window_reads_only_its_own_execution_and_exact_published_version_before_emr(self):
        window = {"run_id": "approved-run", "launch_by": "2026-11-25T02:30:00Z"}
        settings = self.graph_settings()
        states = self.render(settings, window=window)
        describe = states["DescribeWindowExecution"]
        self.assertEqual(describe["Resource"], "arn:aws:states:::aws-sdk:sfn:describeExecution")
        self.assertEqual(describe["Arguments"], {
            "ExecutionArn": "{% $states.context.Execution.Id %}", "IncludedData": "METADATA_ONLY",
        })
        self.assertEqual(describe["Next"], "ReadWindowVersion")
        self.assertEqual(describe["Retry"], [{
            "ErrorEquals": ["Sfn.ExecutionDoesNotExistException"], "IntervalSeconds": 1,
            "MaxAttempts": 2, "BackoffRate": 2,
        }])
        pointer = states["ReadWindowVersion"]
        self.assertEqual(pointer["Resource"], "arn:aws:states:::aws-sdk:ssm:getParameter")
        self.assertEqual(pointer["Arguments"], {
            "Name": "/fixture-course/pipeline/window-version", "WithDecryption": False,
        })
        self.assertEqual(pointer["Next"], "VerifyWindowVersion")
        for task in (describe, pointer):
            self.assertLessEqual(task["TimeoutSeconds"], 15)
            self.assertEqual(task["Catch"], [{
                "ErrorEquals": ["States.ALL"], "Next": "WindowAdmissionUnavailable",
            }])
            self.assertEqual(task["Output"], "{% $states.input %}")
        choice = states["VerifyWindowVersion"]
        self.assertEqual(choice["Default"], "UnapprovedWindowVersion")
        self.assertEqual(choice["Choices"][0]["Next"], "UseRequest")
        self.assertEqual(states["UnapprovedWindowVersion"]["Type"], "Fail")
        self.assertEqual(states["WindowAdmissionUnavailable"]["Type"], "Fail")
        for proof in ("$windowExecution.ExecutionArn = $states.context.Execution.Id",
                      "$windowExecution.StateMachineVersionArn = $approvedWindowVersion",
                      "$not($exists($windowExecution.StateMachineAliasArn))"):
            self.assertIn(proof, choice["Choices"][0]["Condition"])

        policy = self.render(settings, window=window, launch_policy=True)
        by_action = {row["Action"]: row["Resource"] for row in policy["Statement"]
                     if isinstance(row["Action"], str) and row["Effect"] == "Allow"}
        self.assertEqual(by_action["states:DescribeExecution"],
                         "arn:aws:states:us-east-2:111122223333:execution:"
                         "fixture-course-bounded-pipeline:approved-run")
        self.assertEqual(by_action["ssm:GetParameter"],
                         "arn:aws:ssm:us-east-2:111122223333:parameter/"
                         "fixture-course/pipeline/window-version")
        ordinary = self.render(settings)
        self.assertEqual(ordinary["ValidateRequest"]["Choices"][0]["Next"], "UseRequest")
        self.assertNotIn("DescribeWindowExecution", ordinary)

    def test_window_retirement_preserves_standard_pointer_to_the_published_numeric_version(self):
        window = {"run_id": "approved-run", "launch_by": "2026-11-25T02:30:00Z"}
        settings = self.graph_settings()
        active = self.render(settings, window=window, pointer=True)
        self.assertEqual(active["count"], 1)
        self.assertEqual(active["tier"], "Standard")
        self.assertEqual(active["type"], "String")
        self.assertEqual(active["name"], "/fixture-course/pipeline/window-version")
        self.assertEqual(active["insecure_value"],
                         "arn:aws:states:us-east-2:111122223333:stateMachine:"
                         "fixture-course-bounded-pipeline:9")
        self.assertEqual(self.render(settings, window=window, pointer=True, retired=True), active)
        self.assertEqual(self.render(settings, pointer=True)["count"], 0)

    @unittest.skipUnless(JSONATA_MODULE and NODE,
                         "set SC_JSONATA_MODULE to a local JSONata 2.0.6 module")
    def test_rendered_jsonata_allows_only_the_approved_numeric_launch(self):
        name = "approved-run"
        window = {"run_id": name, "launch_by": "2026-11-25T02:30:00Z"}
        states = self.render(self.graph_settings(), window=window)
        choice = states["VerifyWindowVersion"]["Choices"][0]["Condition"]
        base = "arn:aws:states:us-east-2:111122223333:stateMachine:fixture-course-bounded-pipeline"
        execution = base.replace(":stateMachine:", ":execution:") + ":" + name
        approved = base + ":9"
        metadata = {"ExecutionArn": execution, "Name": name, "Status": "RUNNING",
                    "StateMachineArn": base}
        direct = metadata | {"StateMachineVersionArn": approved}
        cases = [
            (direct, approved, True),
            (direct | {"StateMachineAliasArn": None}, approved, True),
            (metadata, approved, False),
            (metadata | {"StateMachineVersionArn": None}, approved, False),
            (direct | {"StateMachineAliasArn": base + ":PROD"}, approved, False),
            (metadata | {"StateMachineVersionArn": base + ":8"}, approved, False),
            (direct, None, False),
            (direct | {"ExecutionArn": execution + "-other"}, approved, False),
        ]
        script = """
const fs = require('node:fs')
const jsonata = require(process.argv[1])
const { choice, cases, name, execution } = JSON.parse(fs.readFileSync(0, 'utf8'))
async function evaluate() {
    const predicate = jsonata(choice)
    const actual = []
    for (const [windowExecution, approvedWindowVersion] of cases) {
        const context = { Execution: { Id: execution, Name: name } }
        actual.push(await predicate.evaluate({}, {
            windowExecution, approvedWindowVersion, states: { context }
        }))
    }
    console.log(JSON.stringify(actual))
}
evaluate().catch(error => { console.error(error); process.exitCode = 1 })
"""
        output = subprocess.run([NODE, "-e", script, JSONATA_MODULE], input=json.dumps({
            "choice": choice[2:-2].strip(), "cases": cases, "name": name, "execution": execution,
        }), text=True, capture_output=True, timeout=10)
        self.assertEqual(output.returncode, 0, output.stderr)
        self.assertEqual(json.loads(output.stdout), [expected for _, _, expected in cases])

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
