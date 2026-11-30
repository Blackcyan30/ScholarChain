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
               launch_policy=False, pointer=False, retired=False, timeout=False, binding=False,
               cleanup=False, definition=False, extra=None):
        # Resolve real workflow expressions against concrete fixture resource attributes.
        workflow_source = (COURSE / "workflow.tf").read_text()
        workflow = workflow_source.split('\nresource "aws_sfn_', 1)[0]
        if definition:
            # The whole definition exactly as the state machine resource encodes it.
            machine = workflow_source.split('resource "aws_sfn_state_machine" "bounded" {', 1)[1]
            workflow += "\nlocals {\n  test_definition =" + machine.split(
                "\n  definition =", 1)[1].split("\n\n  logging_configuration", 1)[0] + "\n}\n"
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
        expression = "local.test_definition" if definition else (
            "local.pipeline_run_binding") if binding else (
            "jsonencode(local.pipeline_execution_timeout)") if timeout else (
            "jsonencode(local.test_pointer)") if pointer else (
            "local.launch_policy" if launch_policy else
            "local.emr_policy" if emr_policy else "local.pipeline_states"
        )
        return self.console_result(fixture, expression, {
            "bounded_pipeline": settings, "pipeline_accepts_new_runs": accepts_runs,
            "course_window_admission": window, "course_retire_nat": retired,
            "course_retire_neptune": retired, "course_cleanup_enabled": cleanup,
        } | (extra or {}))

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

    SITTING_WINDOW = {"run_id": "p14-spark-1", "launch_by": "2026-11-30T12:00:00Z"}

    def sitting_modes(self):
        """Every state machine input a Phase 14 or 15 sitting plans, by sitting."""
        window = self.SITTING_WINDOW
        spark = {"window": window}
        return {
            "foundation idle (S1)": (None, {}),
            "Hadoop enable (S2, S3)": (self.graph_settings(), {}),
            "Hadoop integrated (Phase 15)": (self.large_settings("integrated"), {}),
            "Hadoop burst (Phase 15)": (self.large_settings("burst"), {}),
            "Spark window (S4, S5)": (self.spark_settings(), spark),
            "Spark burst window (Phase 15)": (self.spark_settings() | {"run_size": "burst"}, spark),
            # workflow.tf reads no runtime variable, so the release renders the S4 machine.
            "release (S6)": (self.spark_settings(), spark),
            "window and teardown (S7)": (self.spark_settings(), spark | {"retired": True}),
            "cleanup": (self.spark_settings(), {"accepts_runs": False, "cleanup": True}),
            "legacy sample": (self.settings(), {}),
        }

    @classmethod
    def state_names(cls, machine):
        """All state names in a machine, its Parallel branches and its Map processors."""
        names = []
        for name, state in machine["States"].items():
            names.append(name)
            scopes = [*state.get("Branches", []),
                      *(state[key] for key in ("ItemProcessor", "Iterator") if key in state)]
            for scope in scopes:
                names += cls.state_names(scope)
        return names

    def assert_scopes_resolve(self, machine, where):
        """Each scope starts and moves only within its own states (Step Functions scoping)."""
        states = machine["States"]
        self.assertIn(machine["StartAt"], states, f"{where}.StartAt")
        self.assert_transitions_resolve(states)
        for name, state in states.items():
            scopes = [*state.get("Branches", []),
                      *(state[key] for key in ("ItemProcessor", "Iterator") if key in state)]
            for index, scope in enumerate(scopes):
                self.assert_scopes_resolve(scope, f"{where}.{name}[{index}]")

    def test_every_sitting_renders_a_machine_with_unique_state_names(self):
        # P14-T10: the S2 plan failed with DUPLICATE_STATE_NAME, because Step Functions needs
        # state names unique across the whole machine, Parallel branches included.
        for sitting, (settings, options) in self.sitting_modes().items():
            with self.subTest(sitting=sitting):
                machine = self.render(settings, definition=True, **options)
                self.assertEqual(machine["QueryLanguage"], "JSONata")
                names = self.state_names(machine)
                duplicates = sorted({name for name in names if names.count(name) > 1})
                self.assertEqual(duplicates, [], f"duplicate state names in {sitting}")
                self.assertTrue(all(0 < len(name) <= 80 for name in names), names)
                self.assert_scopes_resolve(machine, sitting)

    def test_idle_and_cleanup_sittings_render_only_the_disabled_state(self):
        modes = self.sitting_modes()
        for sitting, error in (("foundation idle (S1)", "NoApprovedPipelineConfiguration"),
                               ("cleanup", "CourseCleanupMode")):
            with self.subTest(sitting=sitting):
                settings, options = modes[sitting]
                machine = self.render(settings, definition=True, **options)
                self.assertEqual(machine["StartAt"], "PipelineDisabled")
                self.assertEqual(machine["States"], {
                    "PipelineDisabled": {"Type": "Fail", "Error": error}})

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
            branch["States"][branch["StartAt"]]["Arguments"]["Key"].rsplit("/", 1)[-1]
            for branch in preflight["Branches"]
        }
        self.assertEqual(inspected, {"hadoop.jar", "bounded_hadoop_publication.py", "phase12_ops.py"})
        for index, branch in enumerate(preflight["Branches"]):
            states = branch["States"]
            self.assert_transitions_resolve(states)
            self.assertEqual(set(states), {f"HeadAsset{index}", f"VerifyAsset{index}",
                                           f"VerifiedAsset{index}", f"InvalidAsset{index}"})
            self.assertEqual(branch["StartAt"], f"HeadAsset{index}")
            head, verify = states[f"HeadAsset{index}"], states[f"VerifyAsset{index}"]
            self.assertEqual(head["Arguments"]["ChecksumMode"], "ENABLED")
            self.assertEqual(head["Next"], f"VerifyAsset{index}")
            self.assertIn("ChecksumSHA256", verify["Choices"][0]["Condition"])
            self.assertEqual(verify["Choices"][0]["Next"], f"VerifiedAsset{index}")
            self.assertEqual(verify["Default"], f"InvalidAsset{index}")
            self.assertEqual(states[f"VerifiedAsset{index}"], {"Type": "Succeed"})
            self.assertEqual(states[f"InvalidAsset{index}"],
                             {"Type": "Fail", "Error": "PinnedReleaseAssetUnavailable"})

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
        pinned = {}
        for branch in preflight["Branches"]:
            head = branch["States"][branch["StartAt"]]
            pinned[head["Arguments"]["Key"]] = branch["States"][head["Next"]]["Choices"][0]["Condition"]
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

    LARGE_KEY = ("dblp-subset/snapshot_date=2026-11-01/integrated-100k/"
                 "dblp-2026-11-01.integrated-100k.xml")
    LARGE_SHA = hashlib.sha256(b"approved larger subset").hexdigest()
    LARGE_BOUND = 104857600

    def large_settings(self, run_size="integrated", manifest=None, label=None, **graph):
        base = self.graph_settings()
        if run_size == "burst":
            manifest = {"works": 255000, "records": 255500} | (manifest or {})
        signed = {
            "snapshot_label": "dblp-2026-11-01-integrated-100k",
            "source_uri": "https://dblp.org/xml/release/dblp-2026-11-01.xml.gz",
            "source_sha256": "c" * 64, "subset_rule": "first 100000 complete works in stream order",
            "works": 100000, "records": 100123, "bytes": 73400320, "sha256": self.LARGE_SHA,
            "s3_key": self.LARGE_KEY,
        } | (manifest or {})
        return base | {
            "run_size": run_size, "snapshot_label": label or signed["snapshot_label"],
            "source_key": self.LARGE_KEY,
            "hadoop_graph": base["hadoop_graph"] | {
                "source_sha256": self.LARGE_SHA, "input_max_bytes": self.LARGE_BOUND,
                "input_manifest": signed,
            } | graph,
        }

    @staticmethod
    def worst_case_seconds(states):
        """Conservative longest path: one terminate task, 24 cluster polls, every other task."""
        skipped = {"DescribeCluster", "TerminateSucceeded", "TerminateFailed"}
        tasks = sum(state["TimeoutSeconds"] for name, state in states.items()
                    if state.get("Type") == "Task" and name not in skipped)
        polls = 24 * (states["WaitForCluster"]["Seconds"]
                      + states["DescribeCluster"]["TimeoutSeconds"])
        return (tasks + polls + states["DescribeCluster"]["TimeoutSeconds"]
                + states["TerminateFailed"]["TimeoutSeconds"] + 20)

    def test_sample_route_keeps_todays_fixed_capacity_and_timeouts(self):
        graph = self.render(self.graph_settings())
        cluster = graph["CreateCluster"]["Arguments"]
        self.assertNotIn("ManagedScalingPolicy", cluster)
        self.assertEqual([(g["InstanceType"], g["Market"]) for g in cluster["Instances"]["InstanceGroups"]],
                         [("m5.xlarge", "ON_DEMAND")] * 2)
        self.assertEqual(graph["RunBoundedHadoop"]["TimeoutSeconds"], 960)
        self.assertEqual(self.render(self.graph_settings(), timeout=True), 3420)
        self.assertEqual(self.render(self.spark_settings(), timeout=True), 3420)
        self.assertEqual(self.render(self.settings(), timeout=True), 2700)
        self.assertEqual(self.launch_limits(graph), {
            "bytes": "12587", "max": "12587", "works": "0", "handoffBytes": "2147483648",
            "handoffObjects": "8192", "hadoopTimeout": "360", "publishTimeout": "150",
        })
        condition = graph["CheckInputSize"]["Choices"][0]["Condition"]
        self.assertNotIn("<=", condition)
        spark = self.render(self.spark_settings())
        argv = self.spark_command(spark)
        self.assertIn("spark.dynamicAllocation.enabled=false", argv)
        self.assertEqual(argv[argv.index("--num-executors") + 1], "2")
        self.assertEqual(argv[argv.index("--executor-memory") + 1], "2g")
        self.assertEqual(argv[argv.index("--deploy-mode") + 1], "cluster")
        self.assertNotIn("--driver-memory", argv)
        self.assertEqual(argv[argv.index("--partitions") + 1], "2")
        self.assertEqual(spark["RunSpark"]["TimeoutSeconds"], 600)
        self.assertEqual(argv[argv.index("--max-input-bytes") + 1], "2147483648")
        self.assertEqual(argv[argv.index("--max-input-objects") + 1], "8192")
        self.assertNotIn("ManagedScalingPolicy", spark["CreateCluster"]["Arguments"])

    def launch_limits(self, states):
        names = ("bytes", "max", "works", "handoffBytes", "handoffObjects",
                 "hadoopTimeout", "publishTimeout")
        return dict(zip(names, self.launcher_args(states)[-7:]))

    @staticmethod
    def launcher_args(states):
        args = states["RunBoundedHadoop"]["Arguments"]["Step"]["HadoopJarStep"]["Args"]
        return json.loads(args.removeprefix("{% $append(").removesuffix(", $runId) %}"))

    # Run window per size: (Hadoop execution, Hadoop step, Hadoop job, Spark execution, Spark step).
    WINDOWS = {
        "baseline": (6000, 3000, "2000", 4800, 1800),
        # P15-T26: the integrated Spark step timed out at 4200 s, so it gets 6600 s (window 9600 s).
        "integrated": (7200, 4200, "3200", 9600, 6600),
        "burst": (7200, 4200, "3200", 10800, 7800),
    }
    TOTAL_WINDOW = {"baseline": 10800, "integrated": 16800, "burst": 18000}
    # Fixed executors per size: (count, memory, deploy mode, driver memory, AM memory). The
    # integrated core node is one m6g.xlarge (11712 MiB NodeManager): with the driver in client
    # mode on the primary, the 512m + 384m ExecutorLauncher AM plus 4 x (2304 + 384) MiB is
    # 11648 MiB, 64 MiB spare (P15-T26-R2; 2400m would need 12032 and start only 3).
    EXECUTORS = {"sample": ("2", "2g", "cluster", None, None),
                 "baseline": ("2", "2g", "cluster", None, None),
                 "integrated": ("4", "2304m", "client", "3g", "512m")}
    CORE_NODE_MIB = 11712
    OVERHEAD_MIB = 384

    def test_the_integrated_core_node_fits_the_am_and_every_executor(self):
        count, memory, _, _, am = self.EXECUTORS["integrated"]
        mib = {"512m": 512, "2304m": 2304}
        total = (mib[am] + self.OVERHEAD_MIB) + int(count) * (mib[memory] + self.OVERHEAD_MIB)
        self.assertEqual(total, 11648)
        self.assertLessEqual(total, self.CORE_NODE_MIB)
        self.assertGreater((mib[am] + self.OVERHEAD_MIB) + int(count) * (2400 + self.OVERHEAD_MIB),
                           self.CORE_NODE_MIB)
    FLOOR = {"baseline": "100000", "integrated": "100000", "burst": "250000"}

    def settings_for(self, size, mode):
        return (self.large_settings(size) if mode == "hadoop"
                else self.spark_settings() | {"run_size": size})

    def test_hadoop_and_spark_get_separate_windows_that_sum_to_the_run_window(self):
        for size, (hadoop_exec, hadoop_step, hadoop_job, spark_exec, spark_step) in self.WINDOWS.items():
            with self.subTest(size=size):
                self.assertEqual(hadoop_exec + spark_exec, self.TOTAL_WINDOW[size])
                for mode, execution, step in (("hadoop", hadoop_exec, hadoop_step),
                                              ("spark", spark_exec, spark_step)):
                    states = self.render(self.settings_for(size, mode))
                    self.assert_transitions_resolve(states)
                    step_state = states["RunBoundedHadoop" if mode == "hadoop" else "RunSpark"]
                    self.assertEqual(step_state["TimeoutSeconds"], step)
                    self.assertEqual(step_state["Catch"], [{"ErrorEquals": ["States.ALL"],
                                                            "Next": "TerminateFailed"}])
                    self.assertLess(self.worst_case_seconds(states) + 600, execution)
                    self.assertEqual(self.render(self.settings_for(size, mode), timeout=True),
                                     execution)
                    cluster = states["CreateCluster"]["Arguments"]
                    self.assertEqual(cluster["AutoTerminationPolicy"], {"IdleTimeout": 300})
                    self.assertFalse(cluster["Instances"]["TerminationProtected"])
                    for name in ("TerminateSucceeded", "TerminateFailed"):
                        self.assertEqual(states[name]["Resource"],
                                         "arn:aws:states:::elasticmapreduce:terminateCluster.sync")
                    if mode == "hadoop":
                        self.assertEqual(self.launch_limits(states)["hadoopTimeout"], hadoop_job)
                        self.assertEqual(self.launch_limits(states)["publishTimeout"], "600")
                        self.assertEqual(self.launch_limits(states)["works"], self.FLOOR[size])

    def test_only_the_burst_spark_stage_scales_out_to_spot_task_nodes(self):
        for size in self.WINDOWS:
            for mode in ("hadoop", "spark"):
                with self.subTest(size=size, mode=mode):
                    states = self.render(self.settings_for(size, mode))
                    cluster = states["CreateCluster"]["Arguments"]
                    groups = cluster["Instances"]["InstanceGroups"]
                    expected_groups = [("MASTER", 1, "ON_DEMAND", "m6g.xlarge"),
                                       ("CORE", 1, "ON_DEMAND", "m6g.xlarge")]
                    if mode == "spark" and size == "burst":
                        # An explicit empty Spot task group: managed scaling could create one
                        # itself (AWS scenario 4), but the explicit group makes the scale-out
                        # target certain and auditable.
                        expected_groups.append(("TASK", 0, "SPOT", "m6g.xlarge"))
                    self.assertEqual([(g["InstanceRole"], g["InstanceCount"], g["Market"],
                                       g["InstanceType"]) for g in groups], expected_groups)
                    self.assertNotIn("EbsConfiguration", [key for g in groups for key in g])
                    if mode == "spark" and size == "burst":
                        self.assertEqual(cluster["ManagedScalingPolicy"]["ComputeLimits"], {
                            "UnitType": "Instances", "MinimumCapacityUnits": 1,
                            "MaximumCapacityUnits": 3, "MaximumCoreCapacityUnits": 1,
                            "MaximumOnDemandCapacityUnits": 1,
                        })
                        argv = self.spark_command(states)
                        self.assertIn("spark.dynamicAllocation.enabled=true", argv)
                        self.assertIn("spark.dynamicAllocation.minExecutors=1", argv)
                        self.assertIn("spark.dynamicAllocation.initialExecutors=2", argv)
                        self.assertIn("spark.dynamicAllocation.maxExecutors=8", argv)
                        self.assertNotIn("--num-executors", argv)
                    else:
                        self.assertNotIn("ManagedScalingPolicy", cluster)
                    if mode == "spark":
                        argv = self.spark_command(states)
                        self.assertEqual(argv[argv.index("--partitions") + 1], "16")
                        if size != "burst":
                            self.assertIn("spark.dynamicAllocation.enabled=false", argv)
                            count, memory, mode_flag, driver, am = self.EXECUTORS[size]
                            self.assertEqual(argv[argv.index("--num-executors") + 1], count)
                            self.assertEqual(argv[argv.index("--executor-memory") + 1], memory)
                            self.assertEqual(argv[argv.index("--executor-cores") + 1], "1")
                            self.assertEqual(argv[argv.index("--deploy-mode") + 1], mode_flag)
                            am_conf = [value for value in argv if value.startswith("spark.yarn.am.memory=")]
                            if driver is None:
                                self.assertNotIn("--driver-memory", argv)
                                self.assertEqual(am_conf, [])
                            else:
                                self.assertEqual(argv.count("--driver-memory"), 1)
                                self.assertEqual(argv[argv.index("--driver-memory") + 1], driver)
                                self.assertEqual(am_conf, [f"spark.yarn.am.memory={am}"])
                        else:
                            self.assertEqual(argv[argv.index("--executor-memory") + 1], "2g")
                            self.assertEqual(argv[argv.index("--deploy-mode") + 1], "cluster")
                            self.assertNotIn("--driver-memory", argv)

    def test_accepted_work_floors_match_the_dataset_manifest(self):
        text = (ROOT / "datasets" / "dataset-manifest.yaml").read_text()
        block = text.split("accepted_floors:\n", 1)[1].split("\n        script:", 1)[0]
        floors = {k.strip(): int(v) for k, v in
                  (line.split(":") for line in block.splitlines() if line.strip())}
        self.assertEqual(floors, {"integrated-100k": 100000, "burst-250k": 250000})
        self.assertEqual({size: int(self.FLOOR[size]) for size in self.FLOOR},
                         {"baseline": floors["integrated-100k"], "integrated": floors["integrated-100k"],
                          "burst": floors["burst-250k"]})

    # Worst case is every execution running to its timeout: the billed cluster hours are the
    # execution windows. Prices are the STATUS.md Ohio table, with Spot priced at On-Demand.
    PAIR_PER_HOUR = 0.386 + 0.021
    SPOT_NODE_PER_HOUR = 0.193 + 0.0105
    NAT_PER_HOUR = 0.050

    def worst_case_dollars(self, size):
        total = 0.0
        for mode in ("hadoop", "spark"):
            hours = self.render(self.settings_for(size, mode), timeout=True) / 3600
            spot = 2 * self.SPOT_NODE_PER_HOUR if (mode == "spark" and size == "burst") else 0
            total += hours * (self.PAIR_PER_HOUR + spot + self.NAT_PER_HOUR)
        return total

    def test_worst_case_cost_of_all_planned_runs_stays_within_the_planning_limit(self):
        worst = {size: self.worst_case_dollars(size) for size in self.WINDOWS}
        # STATUS.md assumed EMR plus NAT of 3 h (A), 4 h with 5 h NAT (integrated), and 5 h with
        # 4 Spot node-hours (B); the combined estimate was $15.62 against a $20 planning limit.
        # P15-T26: the integrated Spark window grew by 40 min (step 4200 to 6600 s), so the
        # integrated row now assumes 4 h 40 min of EMR, and the $15.62 base grows by the same
        # amount, so the $20 guard still counts the longer window (review P15-T26 MINOR 1).
        planned_integrated = 4 * self.PAIR_PER_HOUR + 5 * self.NAT_PER_HOUR
        assumed = {
            "baseline": 3 * (self.PAIR_PER_HOUR + self.NAT_PER_HOUR),
            "integrated": (4 + 2 / 3) * self.PAIR_PER_HOUR + 5 * self.NAT_PER_HOUR,
            "burst": 5 * self.PAIR_PER_HOUR + 4 * self.SPOT_NODE_PER_HOUR + 5 * self.NAT_PER_HOUR,
        }
        base = 15.62 + (assumed["integrated"] - planned_integrated)
        self.assertAlmostEqual(base, 15.62 + 2 / 3 * self.PAIR_PER_HOUR)
        self.assertGreaterEqual(base - 15.62, worst["integrated"] - planned_integrated)
        combined = base + sum(max(0.0, worst[size] - assumed[size]) for size in worst)
        self.assertLessEqual(combined, 20.0)
        # Each profile on its own stays close to what the budget table assumed.
        self.assertLessEqual(worst["integrated"], assumed["integrated"] + 1e-9)
        self.assertLessEqual(worst["baseline"], assumed["baseline"] + 1e-9)
        self.assertLess(worst["burst"] - assumed["burst"], 0.5)

    def test_every_accepted_works_floor_comes_from_the_run_size_not_the_manifest(self):
        for size, floor in self.FLOOR.items():
            with self.subTest(size=size):
                states = self.render(self.large_settings(size))
                self.assertEqual(self.launch_limits(states)["works"], floor)
        # A manifest whose own work count is above 1 but below the floor can never pass the gate.
        cases = {"integrated": 99999, "baseline": 99999, "burst": 249999}
        for size, works in cases.items():
            with self.subTest(refused=size), self.assertRaisesRegex(AssertionError, "pin the tracked sample"):
                self.render(self.large_settings(size, manifest={"works": works, "records": works + 1}))

    def test_the_signed_binding_carries_the_floor_and_the_run_window(self):
        for size in self.WINDOWS:
            for mode in ("hadoop", "spark"):
                with self.subTest(size=size, mode=mode):
                    rendered = self.render(self.settings_for(size, mode), binding=True)
                    execution = self.WINDOWS[size][0 if mode == "hadoop" else 3]
                    self.assertEqual(rendered["executionSeconds"], execution)
                    self.assertEqual(rendered["maxInputBytes"], 2147483648)
                    if mode == "hadoop":
                        self.assertEqual(rendered["minAcceptedWorks"], int(self.FLOOR[size]))
                        self.assertEqual(rendered["sourceSha256"], self.LARGE_SHA)
                    else:
                        self.assertNotIn("minAcceptedWorks", rendered)
                    # The operator validator accepts exactly what Terraform signs.
                    from scripts.lib.phase12_ops import pipeline_binding, pipeline_wait_limit
                    signed = pipeline_binding(rendered | {"revision": REVISION}, REVISION)
                    self.assertEqual(pipeline_wait_limit(signed), execution + 480)

    def test_scaled_capacity_can_fall_back_to_m5_but_the_sample_cannot_change(self):
        settings = self.large_settings() | {"instance_type": "m5.xlarge"}
        groups = self.render(settings)["CreateCluster"]["Arguments"]["Instances"]["InstanceGroups"]
        self.assertEqual({g["InstanceType"] for g in groups}, {"m5.xlarge"})
        for rejected in (self.large_settings() | {"instance_type": "m6g.2xlarge"},
                         self.graph_settings() | {"instance_type": "m6g.xlarge"}):
            with self.subTest(rejected=rejected["instance_type"]), self.assertRaisesRegex(
                AssertionError, "run size sample, baseline, integrated or burst",
            ):
                self.render(rejected)

    def test_larger_input_is_pinned_by_signed_bytes_checksum_and_its_own_bound(self):
        states = self.render(self.large_settings())
        raw = base64.b64encode(bytes.fromhex(self.LARGE_SHA)).decode()
        self.assertEqual(states["HeadBoundedInput"]["Arguments"]["Key"], self.LARGE_KEY)
        self.assertEqual(states["CheckInputSize"]["Choices"][0]["Condition"], (
            "{% $states.input.ContentLength = 73400320 and $states.input.ContentLength <= "
            f"{self.LARGE_BOUND} and $states.input.ChecksumType = 'FULL_OBJECT' "
            f"and $states.input.ChecksumSHA256 = '{raw}' %}}"
        ))
        launcher = self.launcher_args(states)
        # Hadoop reads only this exact object, never the producer prefix or its manifest sibling.
        self.assertEqual(launcher[launcher.index("fixture-raw") + 1], self.LARGE_KEY)
        self.assertEqual(launcher[launcher.index("fixture-raw") + 2:launcher.index("fixture-raw") + 4],
                         [self.LARGE_SHA, "dblp-2026-11-01-integrated-100k"])
        self.assertEqual(self.launch_limits(states), {
            "bytes": "73400320", "max": str(self.LARGE_BOUND), "works": "100000",
            "handoffBytes": "2147483648", "handoffObjects": "8192",
            "hadoopTimeout": "3200", "publishTimeout": "600",
        })
        read = [row for row in self.render(self.large_settings(), launch_policy=True)["Statement"]
                if row["Sid"] == "ReadApprovedSampleMetadata"]
        self.assertEqual(read[0]["Resource"], "arn:aws:s3:::fixture-raw/" + self.LARGE_KEY)

    def test_only_the_final_xml_object_is_an_approved_larger_input_key(self):
        stem = self.LARGE_KEY.removesuffix(".xml")
        # The producer also writes a .manifest.json sibling and a .xml.staging temporary key.
        for suffix in (".manifest.json", ".xml.staging", ".xml.gz", ".xml/", ".xml.xml.staging"):
            key = stem + suffix
            with self.subTest(key=key), self.assertRaisesRegex(AssertionError, "approved Hadoop inputs"):
                self.render(self.large_settings(manifest={"s3_key": key}) | {"source_key": key})
        for key in ("dblp-subset/snapshot_date=2026-11-01/", "dblp-subset/../x.xml",
                    "dblp-subset/snapshot_date=2026-11-01/integrated-100k/*.xml",
                    "dblp/snapshot_date=2026-11-01/dblp-2026-11-01.xml"):
            with self.subTest(key=key), self.assertRaisesRegex(AssertionError, "approved Hadoop inputs"):
                self.render(self.large_settings(manifest={"s3_key": key}) | {"source_key": key})

    def test_the_whole_producer_prefix_is_create_only_and_undeletable_in_the_raw_bucket(self):
        data = (COURSE / "data.tf").read_text()
        raw = data.split("  pipeline_immutable_objects = {", 1)[1].split("\n    curated", 1)[0]
        self.assertIn('${aws_s3_bucket.lake["raw"].arn}/bounded/dblp/*', raw)
        self.assertIn('${aws_s3_bucket.lake["raw"].arn}/dblp-subset/*', raw)

    def test_larger_input_is_refused_without_a_consistent_signed_manifest(self):
        cases = {
            "over its bound": {"manifest": {"bytes": self.LARGE_BOUND + 1}},
            "digest differs": {"manifest": {"sha256": "d" * 64}},
            "key differs": {"manifest": {"s3_key": self.LARGE_KEY.replace("100k", "250k")}},
            "label differs": {"label": "other-label"},
            "records below works": {"manifest": {"records": 99999}},
            "zero works": {"manifest": {"works": 0}},
            "bound over ceiling": {"input_max_bytes": 536870913},
            "no bound": {"input_max_bytes": None},
            "sample run size": {"run_size": "sample"},
        }
        for name, change in cases.items():
            with self.subTest(name), self.assertRaisesRegex(AssertionError, "pin the tracked sample"):
                run_size = change.pop("run_size", "integrated")
                self.render(self.large_settings(run_size, **change))
        edge = self.large_settings(manifest={"bytes": 536870912}, input_max_bytes=536870912)
        self.assertEqual(self.launch_limits(self.render(edge))["max"], "536870912")
        with self.assertRaisesRegex(AssertionError, "pin the tracked sample"):
            sample = self.graph_settings() | {"run_size": "integrated"}
            self.render(sample)
        with self.assertRaisesRegex(AssertionError, "pin the tracked sample"):
            self.render(self.graph_settings() | {"hadoop_graph": self.graph_settings()["hadoop_graph"]
                                                 | {"input_max_bytes": 20000}})

    # The producer writes this exact text when the full release publishes no SHA-256
    # (datasets/scripts/fetch-dblp-subset.sh:34, datasets/scripts/dblp_subset.py:259).
    UNVERIFIED_SOURCE = "UNVERIFIED: not published for the release"

    def test_larger_input_source_digest_is_hex_or_the_exact_producer_sentinel(self):
        for name, value in {"hex": "c" * 64, "sentinel": self.UNVERIFIED_SOURCE}.items():
            with self.subTest(name):
                settings = self.large_settings(manifest={"source_sha256": value})
                states = self.render(settings)
                launcher = self.launcher_args(states)
                # The fetched object's digest stays the only integrity binding.
                self.assertEqual(launcher[launcher.index("fixture-raw") + 2], self.LARGE_SHA)
                self.assertEqual(self.render(settings, binding=True)["sourceSha256"], self.LARGE_SHA)
        refused = {
            "empty": "",
            "other text": "not published for the release",
            "UNVERIFIED alone": "UNVERIFIED",
            "hex with trailing text": "c" * 64 + " (full file)",
            "uppercase hex": "C" * 64,
            "sentinel with trailing text": self.UNVERIFIED_SOURCE + ".",
            "sentinel with leading space": " " + self.UNVERIFIED_SOURCE,
            "dataset manifest wording": self.UNVERIFIED_SOURCE + "; recorded by hand after the first --full run",
        }
        for name, value in refused.items():
            with self.subTest(name), self.assertRaisesRegex(AssertionError, "pin the tracked sample"):
                self.render(self.large_settings(manifest={"source_sha256": value}))
        # The sentinel never stands in for the fetched object's own digest.
        with self.assertRaisesRegex(AssertionError, "pin the tracked sample"):
            self.render(self.large_settings(manifest={"sha256": self.UNVERIFIED_SOURCE},
                                            source_sha256=self.UNVERIFIED_SOURCE))

    def test_signed_handoff_bounds_reach_spark_the_publisher_and_the_binding(self):
        settings = self.spark_settings() | {
            "run_size": "integrated", "handoff": {"max_bytes": 1073741824, "max_objects": 4096},
        }
        argv = self.spark_command(self.render(settings))
        self.assertEqual(argv[argv.index("--max-input-bytes") + 1], "1073741824")
        self.assertEqual(argv[argv.index("--max-input-objects") + 1], "4096")
        graph = self.large_settings() | {"handoff": {"max_bytes": 536870912, "max_objects": 512}}
        limits = self.launch_limits(self.render(graph))
        self.assertEqual((limits["handoffBytes"], limits["handoffObjects"]), ("536870912", "512"))
        for bad in ({"max_bytes": 2147483649}, {"max_objects": 8193}, {"max_objects": 0}):
            with self.subTest(bad=bad), self.assertRaisesRegex(AssertionError, "handoff bounds"):
                self.render(settings | {"handoff": bad})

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

    def test_signed_vector_document_cap_reaches_spark_only_when_set(self):
        # P15-T10: the integrated run signs --max-vector-documents 11000 (spark P15-T6).
        argv = self.spark_command(self.render(self.spark_settings()))
        self.assertNotIn("--max-vector-documents", argv)
        settings = self.spark_settings() | {"run_size": "integrated"}

        def capped(value):
            return settings | {"spark": settings["spark"] | {"max_vector_documents": value}}

        argv = self.spark_command(self.render(capped(11000)))
        self.assertEqual(argv.count("--max-vector-documents"), 1)
        self.assertEqual(argv[argv.index("--max-vector-documents") + 1], "11000")
        self.assertEqual(argv[-2:], ["--max-vector-documents", "11000"])
        self.assertEqual(self.spark_command(self.render(capped(50000)))[-1], "50000")
        # P15-T14: a larger run must keep at least the spec's 10,000 vectors, so a typo such as
        # 1100 fails the plan instead of the ingestion check after the Spark spend.
        self.assertEqual(self.spark_command(self.render(capped(10000)))[-1], "10000")
        burst = self.spark_settings() | {"run_size": "burst"}
        for bad in (0, -1, 1.5, 50001, 1100, 9999):
            for base in (settings, burst):
                with self.subTest(bad=bad, size=base["run_size"]), self.assertRaisesRegex(
                    AssertionError, "vector document cap",
                ):
                    self.render(base | {"spark": base["spark"] | {"max_vector_documents": bad}})
        sample = self.spark_settings()
        sample_argv = self.spark_command(self.render(
            sample | {"spark": sample["spark"] | {"max_vector_documents": 1100}}))
        self.assertEqual(sample_argv[-2:], ["--max-vector-documents", "1100"])
        graph = self.graph_settings()
        with self.assertRaisesRegex(AssertionError, "configure only approved Hadoop inputs"):
            self.render(graph | {"spark": capped(11000)["spark"]})

    def test_the_vector_floor_is_a_reviewed_variable_with_the_spec_default(self):
        # P15-T26: an instructor-approved smaller corpus lowers this Terraform floor by tfvars.
        # The experiment drafts also pin minChunks 10000 (experiments/phase15-course
        # validate_drafts.py and integrated.json, experiment-engineer), so they change too.
        settings = self.spark_settings() | {"run_size": "integrated"}

        def capped(value):
            return settings | {"spark": settings["spark"] | {"max_vector_documents": value}}

        lowered = {"pipeline_min_vector_documents": 9000}
        self.assertEqual(self.spark_command(self.render(capped(9000), extra=lowered))[-1], "9000")
        for bad, floor in ((8999, lowered), (9999, None)):
            with self.subTest(bad=bad, floor=floor), self.assertRaisesRegex(
                AssertionError, "vector document cap",
            ):
                self.render(capped(bad), extra=floor)
        for floor in (0, 50001, 9000.5):
            with self.subTest(floor=floor), self.assertRaisesRegex(
                AssertionError, "reviewed vector document floor",
            ):
                self.render(capped(10000), extra={"pipeline_min_vector_documents": floor})

    def test_the_signed_binding_carries_the_vector_cap_only_when_set(self):
        # P15-T14: the independent readback compares the Spark manifest with this value.
        from scripts.lib.phase12_ops import pipeline_binding

        settings = self.spark_settings() | {"run_size": "integrated"}
        plain = self.render(settings, binding=True)
        self.assertNotIn("maxVectorDocuments", plain)
        capped = self.render(
            settings | {"spark": settings["spark"] | {"max_vector_documents": 11000}}, binding=True)
        self.assertIs(type(capped["maxVectorDocuments"]), int)
        self.assertEqual(capped, plain | {"maxVectorDocuments": 11000})
        signed = pipeline_binding(capped | {"revision": REVISION}, REVISION)
        self.assertEqual(signed["maxVectorDocuments"], 11000)
        self.assertNotIn("maxVectorDocuments", self.render(self.large_settings(), binding=True))



class WorkflowDependencyTest(unittest.TestCase):
    def test_the_state_machine_waits_for_the_emr_security_configuration(self):
        # P14-SWEEP-INFRA item 5: CreateCluster names the configuration through a local, which
        # carries no dependency, so a first apply could publish a workflow whose clusters fail.
        source = (COURSE / "workflow.tf").read_text()
        body = source.split('resource "aws_sfn_state_machine" "bounded" {', 1)[1].split("\n}\n", 1)[0]
        depends = body.split("  depends_on = [", 1)[1].split("\n  ]", 1)[0]
        self.assertIn("SecurityConfiguration = local.pipeline_security_configuration", source)
        self.assertIn("aws_emr_security_configuration.bounded,", depends.split())


if __name__ == "__main__":
    unittest.main()
