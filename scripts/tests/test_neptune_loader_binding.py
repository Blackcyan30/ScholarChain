"""Render the actual private Neptune loader binding without an AWS provider."""

from datetime import datetime, timedelta, timezone
from hashlib import sha256
import json
import os
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
import unittest

from scripts.tests import test_runtime_dashboards as dashboard


LOADER = dashboard.COURSE / "neptune_loader.tf"
RUN_ID = dashboard.VIEW["run_id"]
INDEX_SHA = "e" * 64
BUCKET_ARN = f"arn:aws:s3:::{dashboard.BUCKET}"
EXPORT_KEY = f"pipeline-work/sample-run/spark/run_id={RUN_ID[4:]}/window=2020-2025"
CSV_PREFIX = f"{EXPORT_KEY}/replay/neptune/"
PHYSICAL_TABLE = f"{dashboard.PREFIX}-ArtifactRegistry"
TABLE_ARN = f"arn:aws:dynamodb:us-east-2:{dashboard.ACCOUNT}:table/{PHYSICAL_TABLE}"
NEPTUNE_ARN = f"arn:aws:neptune-db:us-east-2:{dashboard.ACCOUNT}:{dashboard.CLUSTER}/*"
ROLE_ARN = f"arn:aws:iam::{dashboard.ACCOUNT}:role"
CLUSTER_ARN = f"arn:aws:ecs:us-east-2:{dashboard.ACCOUNT}:cluster/fixture-runtime"
FAMILY = f"{dashboard.PREFIX}-neptune-loader"
TASK_DEFINITION = f"arn:aws:ecs:us-east-2:{dashboard.ACCOUNT}:task-definition/{FAMILY}:8"


def body(text, block):
    return text.split(block + " {\n", 1)[1].split("\n}", 1)[0]


def fixture_source():
    source = LOADER.read_text(encoding="utf-8")
    expressions = source.split('\nresource "aws_iam_role"', 1)[0]
    task = body(source, 'resource "aws_ecs_task_definition" "neptune_loader"')
    task_args, preconditions = task.split("  lifecycle {", 1)
    task_args = task_args.split("\n\n  depends_on", 1)[0].splitlines()
    task_args = "\n".join(task_args[1:]).replace("  runtime_platform {", "  runtime_platform = {")
    readiness = ('resource "terraform_data" "loader" {\n' + task.splitlines()[0] +
                 "\n  input = {\n" + task_args + "\n  }\n  lifecycle {" + preconditions + "\n}")
    output = 'output "neptune_loader_launch" {\n' + body(source, 'output "neptune_loader_launch"') + "\n}"
    launch = output.split("\n  value =", 1)[1].rsplit("\n}", 1)[0]
    data = (dashboard.COURSE / "data.tf").read_text(encoding="utf-8")
    bucket_policy = body(data, 'resource "aws_s3_bucket_policy" "lake_tls"')
    bucket_policy = bucket_policy.split("  policy =", 1)[1].split("\n\n  depends_on", 1)[0]
    bucket_policy = bucket_policy.replace("each.value", "local.fixture_lake[var.fixture_bucket_zone]")
    bucket_policy = bucket_policy.replace("each.key", "var.fixture_bucket_zone")
    security = (dashboard.COURSE / "security_groups.tf").read_text(encoding="utf-8")
    groups = "locals {\n" + body(security, "locals") + "\n}"
    https = body(security, 'resource "aws_vpc_security_group_egress_rule" "private_https"')
    https = "locals { private_https_groups = " + https.split("for_each =", 1)[1].splitlines()[0] + " }"
    fixture = dashboard.fixture_source()
    fixture = fixture.replace('arn = "fixture-table-${table}"',
                              'arn = "arn:aws:dynamodb:us-east-2:${var.aws_account_id}:table/${local.name_prefix}-${table}"')
    loader = "\n".join([
        expressions, readiness, output, groups, https,
        f"locals {{\n graph_bucket_policy = {bucket_policy}\n loader_launch = {launch}\n }}",
    ])
    for original, replacement in {
        "aws_s3_bucket.lake": "local.fixture_lake",
        "aws_dynamodb_table.data": "local.fixture_tables",
        "aws_neptune_cluster.graph": "local.fixture_neptune",
        "aws_iam_role.neptune_bulk_read": "local.fixture_bulk_role",
        "aws_iam_role.neptune_loader_execution": "local.fixture_execution_role",
        "aws_iam_role.neptune_loader": "local.fixture_loader_role",
        "aws_cloudwatch_log_group.neptune_loader": "local.fixture_loader_logs",
        "aws_ecs_task_definition.neptune_loader": "local.fixture_loader_task",
        "aws_security_group.neptune_loader": "local.fixture_loader_security",
        "aws_security_group.runtime.id": '"sg-runtime"',
        "aws_security_group.worker.id": '"sg-worker"',
        "aws_security_group.emr_primary.id": '"sg-emr-primary"',
        "aws_security_group.emr_core.id": '"sg-emr-core"',
        "aws_ecr_repository.runtime.repository_url": '"fixture-image"',
        "aws_ecr_repository.runtime.arn": '"arn:aws:ecr:us-east-2:111122223333:repository/fixture-image"',
        "aws_ecs_cluster.runtime.arn": json.dumps(CLUSTER_ARN),
    }.items():
        loader = loader.replace(original, replacement)
    return fixture + "\n" + loader + f"""
variable "course_window_admission" {{ default = null }}
variable "course_window_neptune_deletion_waiver" {{ default = false }}
variable "fixture_bucket_zone" {{ default = "graph" }}
locals {{
  app_subnet_ids = ["subnet-b", "subnet-a"]
  private_nat_enabled = var.enable_private_egress && !var.course_retire_nat
  pipeline_immutable_objects = {{ graph = ["{BUCKET_ARN}/pipeline-work/*/spark/*"] }}
  fixture_bulk_role = var.enable_neptune ? [{{ arn = "{ROLE_ARN}/bulk" }}] : []
  fixture_loader_role = local.neptune_loader_configured ? [{{ arn = "{ROLE_ARN}/loader", name = "loader" }}] : []
  fixture_execution_role = local.neptune_loader_configured ? [{{ arn = "{ROLE_ARN}/execution", name = "execution" }}] : []
  fixture_loader_task = local.neptune_loader_configured ? [{{ arn = "{TASK_DEFINITION}" }}] : []
  fixture_loader_security = local.neptune_loader_configured ? [{{ id = "sg-loader" }}] : []
  fixture_loader_logs = local.neptune_loader_configured ? [{{ name = "fixture-loader", arn = "arn:fixture-log" }}] : []
}}
"""


@unittest.skipUnless(dashboard.TERRAFORM, "set SC_TERRAFORM to the pinned Terraform executable")
class NeptuneLoaderBindingTest(unittest.TestCase):
    @staticmethod
    def ts(hours):
        return (datetime.now(timezone.utc) + timedelta(hours=hours)).strftime("%Y-%m-%dT%H:%M:%SZ")

    @staticmethod
    def loader(window="sample-run", launch_by=None, image="sha256:" + "d" * 64):
        return {"tenant": "course", "publication_index_sha256": INDEX_SHA, "window_run_id": window,
                "launch_by": launch_by, "image_digest": image}

    def release(self):
        launch_by = self.ts(2)
        return dashboard.RuntimeDashboardsTest.release() | {
            "enable_private_egress": True,
            "course_window_retirement_enabled": True,
            "course_window_neptune_deletion_waiver": True,
            "course_window_admission": {"run_id": "sample-run", "launch_by": launch_by},
            "runtime_neptune_loader": self.loader(launch_by=launch_by),
        }

    def window(self, hours, run_id="sample-run"):
        launch_by = self.ts(hours)
        return {"course_window_admission": {"run_id": run_id, "launch_by": launch_by},
                "runtime_neptune_loader": self.loader(launch_by=launch_by)}

    def terraform(self, command, settings, stdin=None):
        with TemporaryDirectory() as temp:
            path = Path(temp)
            (path / "fixture.tf").write_text(fixture_source(), encoding="utf-8")
            (path / "fixture.auto.tfvars.json").write_text(json.dumps(settings), encoding="utf-8")
            return subprocess.run(
                [dashboard.TERRAFORM, f"-chdir={path}", *command, "-no-color"],
                input=stdin, text=True, capture_output=True, timeout=20,
                env={key: value for key, value in os.environ.items()
                     if not key.startswith(("TF_CLI_ARGS", "TF_DATA_DIR", "TF_WORKSPACE"))},
            )

    def render(self, expression, settings):
        result = self.terraform(["console"], settings, f"jsonencode({expression})\n")
        self.assertEqual(result.returncode, 0, result.stderr)
        return json.loads(json.loads(result.stdout))

    def test_unconfigured_pins_neither_a_launch_nor_a_freeze(self):
        self.assertEqual(self.render(
            "[local.neptune_loader_configured, local.neptune_loader_launch_eligible]",
            {},
        ), [False, False])
        policy = self.render("jsondecode(local.graph_bucket_policy)", {})
        self.assertNotIn("FreezeApprovedNeptuneCsv", [s["Sid"] for s in policy["Statement"]])
        plan = self.terraform(["plan", "-refresh=false", "-input=false"], {})
        self.assertEqual(plan.returncode, 0, plan.stderr)
        self.assertNotIn("terraform_data.loader", plan.stdout)
        self.assertNotIn("neptune_loader_launch", plan.stdout)

    def test_task_config_has_only_approved_inputs_for_the_bounded_runner(self):
        settings = self.release()
        result = self.render("local.neptune_loader_container", settings)
        self.assertEqual(result["command"], ["neptune-load"])
        self.assertEqual(result["user"], "10001:10001")
        self.assertTrue(result["readonlyRootFilesystem"])
        self.assertEqual(result["image"], "fixture-image@" + settings["runtime_image_digest"])
        self.assertTrue({"portMappings", "secrets"}.isdisjoint(result))
        env = {item["name"]: item["value"] for item in result["environment"]}
        self.assertEqual(set(env), {"AWS_REGION", "SCHOLARCHAIN_NEPTUNE_LOAD_CONFIG"})
        self.assertEqual(env["AWS_REGION"], "us-east-2")
        self.assertEqual(json.loads(env["SCHOLARCHAIN_NEPTUNE_LOAD_CONFIG"]), {
            "version": 1,
            "accountId": dashboard.ACCOUNT,
            "clusterResourceId": dashboard.CLUSTER,
            "writerEndpoint": dashboard.ENDPOINT,
            "bulkRoleArn": f"{ROLE_ARN}/bulk",
            "dynamoTables": {name: f"{dashboard.PREFIX}-{name}" for name in dashboard.TABLES},
            "runId": RUN_ID,
            "exportUri": f"s3://{dashboard.BUCKET}/{EXPORT_KEY}",
            "publicationIndexHash": "sha256:" + INDEX_SHA,
            "loadManifestsHash": "sha256:" + dashboard.VIEW["manifest_sha256"],
        })

    def test_task_permissions_pin_csv_table_key_physical_cluster_and_deadline(self):
        settings = self.release()
        policy = self.render("local.neptune_loader_app_policy", settings)
        statements = {s["Sid"]: s for s in policy["Statement"]}
        self.assertEqual(set(statements), {"ListCsv", "ReadSparkPublication", "RecordSubmission", "LoadGraph"})
        self.assertTrue(all(s["Effect"] == "Allow" for s in statements.values()))
        self.assertTrue(all(s["Condition"]["DateLessThan"]["aws:CurrentTime"]
                            == settings["course_window_admission"]["launch_by"]
                            for s in statements.values()))
        listing = statements["ListCsv"]
        self.assertEqual(listing["Action"], ["s3:ListBucket"])
        self.assertEqual(listing["Resource"], BUCKET_ARN)
        self.assertEqual(listing["Condition"]["StringEquals"], {"s3:prefix": CSV_PREFIX})
        read = statements["ReadSparkPublication"]
        self.assertEqual(read["Action"], ["s3:GetObject"])
        self.assertEqual(set(read["Resource"]), {
            f"{BUCKET_ARN}/{EXPORT_KEY}/{key}" for key in (
                "_SUCCESS", "_publication-index.ndjson", "_load-manifests.ndjson",
                "replay/neptune-files.ndjson", "replay/graph/part-*",
                "replay/neptune/vertices-part-*.csv", "replay/neptune/edges-part-*.csv",
            )
        })
        ledger = statements["RecordSubmission"]
        digest = sha256(f"{dashboard.BUCKET}/{CSV_PREFIX}".encode()).hexdigest()
        key = f"neptune:{dashboard.ACCOUNT}:us-east-2:{dashboard.CLUSTER}:{digest}"
        self.assertEqual(ledger["Action"], ["dynamodb:GetItem", "dynamodb:PutItem"])
        self.assertEqual(ledger["Resource"], TABLE_ARN)
        self.assertEqual(ledger["Condition"]["ForAllValues:StringEquals"], {"dynamodb:LeadingKeys": [key]})
        self.assertEqual(ledger["Condition"]["Null"], {"dynamodb:LeadingKeys": "false"})
        graph = statements["LoadGraph"]
        self.assertEqual(graph["Action"], ["neptune-db:StartLoaderJob", "neptune-db:GetLoaderJobStatus"])
        self.assertEqual(graph["Resource"], NEPTUNE_ARN)

    def test_execution_role_only_pulls_the_image_and_writes_loader_logs(self):
        policy = self.render("local.neptune_loader_execution_policy", self.release())
        statements = {s["Sid"]: s["Resource"] for s in policy["Statement"]}
        actions = {action for s in policy["Statement"] for action in s["Action"]}
        self.assertEqual(statements, {
            "EcrLogin": "*",
            "PullRuntimeImage": f"arn:aws:ecr:us-east-2:{dashboard.ACCOUNT}:repository/fixture-image",
            "WriteLoaderLogs": "arn:fixture-log:log-stream:loader/*",
        })
        self.assertEqual(actions, {
            "ecr:GetAuthorizationToken", "ecr:BatchCheckLayerAvailability", "ecr:BatchGetImage",
            "ecr:GetDownloadUrlForLayer", "logs:CreateLogStream", "logs:PutLogEvents",
        })

    def test_private_descriptor_requires_exact_released_task_and_preserves_frozen_csv_on_retirement(self):
        settings = self.release()
        result = self.terraform(["plan", "-refresh=false", "-input=false"], settings)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertRegex(result.stdout, r'cpu_architecture\s*=\s*"ARM64"')
        # P14-T22: 1 vCPU and 6 GB, so the 75 % heap (4.5 GiB) covers the 102,000-work bound.
        self.assertRegex(result.stdout, r'\bcpu\s*=\s*"1024"')
        self.assertRegex(result.stdout, r'\bmemory\s*=\s*"6144"')
        self.assertRegex(result.stdout, r'requires_compatibilities\s*=\s*\[\s*\+ "FARGATE"')
        launch = self.render("local.loader_launch", settings)
        self.assertEqual(launch["taskDefinitionArn"], TASK_DEFINITION)
        self.assertEqual(launch["clusterArn"], CLUSTER_ARN)
        self.assertEqual(launch["taskRoleArn"], f"{ROLE_ARN}/loader")
        self.assertEqual(launch["executionRoleArn"], f"{ROLE_ARN}/execution")
        self.assertEqual(launch["launchType"], "FARGATE")
        self.assertEqual(launch["taskCount"], 1)
        self.assertEqual(launch["launchBy"], settings["course_window_admission"]["launch_by"])
        self.assertEqual(launch["networkConfiguration"], {"awsvpcConfiguration": {
            "assignPublicIp": "DISABLED", "securityGroups": ["sg-loader"], "subnets": ["subnet-a", "subnet-b"],
        }})
        for flags in ({"course_retire_nat": True}, {"course_retire_neptune": True},
                      {"course_retire_nat": True, "course_retire_neptune": True}):
            retired = settings | flags
            self.assertIsNone(self.render("local.loader_launch", retired))
            policy = self.render("jsondecode(local.graph_bucket_policy)", retired)
            freeze = next(s for s in policy["Statement"] if s["Sid"] == "FreezeApprovedNeptuneCsv")
            self.assertEqual(freeze, {
                "Sid": "FreezeApprovedNeptuneCsv",
                "Effect": "Deny",
                "Principal": "*",
                "Action": ["s3:PutObject", "s3:DeleteObject", "s3:DeleteObjectVersion",
                           "s3:ReplicateObject", "s3:ReplicateDelete"],
                "Resource": f"{BUCKET_ARN}/{CSV_PREFIX}*",
            })
        self.assertEqual(
            self.render("local.neptune_loader_app_policy", settings),
            self.render("local.neptune_loader_app_policy", settings | {"course_retire_neptune": True}),
        )
        unrelated = self.render("jsondecode(local.graph_bucket_policy)", settings | {"fixture_bucket_zone": "curated"})
        self.assertNotIn("FreezeApprovedNeptuneCsv", [s["Sid"] for s in unrelated["Statement"]])

    def test_loader_reuses_the_scoped_network_and_nat_retirement_families(self):
        settings = self.release()
        expression = "[local.graph_client_groups, local.gateway_egress_routes, local.private_https_groups]"
        connected, gateways, egress = self.render(expression, settings)
        self.assertEqual(connected["neptune_loader"], "sg-loader")
        self.assertEqual({
            route["service"] for route in gateways.values() if route["role"] == "neptune_loader"
        }, {"s3", "dynamodb"})
        self.assertEqual(egress["neptune_loader"], "sg-loader")
        retired = self.render(expression, settings | {"course_retire_nat": True})
        self.assertEqual(retired, [connected, gateways, {}])

    def test_invalid_view_or_window_cannot_publish_a_task(self):
        settings = self.release()
        for change, message in [
            ({"enable_private_egress": False}, "requires a private course window"),
            ({"course_window_neptune_deletion_waiver": False}, "requires a private course window"),
            ({"runtime_image_digest": None, "runtime_image_git_sha": None}, "requires a private course window"),
            ({"runtime_neptune_loader": settings["runtime_neptune_loader"] | {"tenant": "unknown"}},
             "requires a private course window"),
            ({"runtime_neptune_loader": settings["runtime_neptune_loader"] | {"image_digest": "sha256:" + "a" * 64}},
             "requires a private course window"),
            ({"runtime_neptune_loader": settings["runtime_neptune_loader"] | {"window_run_id": "other-run"}},
             "match the approved Spark workflow run"),
            ({"runtime_neptune_loader": settings["runtime_neptune_loader"] | {"launch_by": self.ts(1)}},
             "match the approved Spark workflow run"),
            (self.window(-1), "must end within the next eight hours"),
            (self.window(9), "must end within the next eight hours"),
            ({"course_window_admission": {"run_id": "other-run", "launch_by": self.ts(1)}},
             "outside its own window must hold a lease that has ended"),
            ({"course_window_admission": None}, "outside its own window must hold a lease that has ended"),
            # P14-T22, the review case: a loader for another run, born with a live lease that
            # ends inside the current window, outside a private course window.
            ({"course_window_admission": {"run_id": "other-run", "launch_by": self.ts(2)},
              "runtime_neptune_loader": self.loader(launch_by=self.ts(1)), "enable_private_egress": False},
             "live lease outside its own window requires a private course window"),
            ({"course_window_admission": {"run_id": "other-run", "launch_by": self.ts(3)},
              "course_window_neptune_deletion_waiver": False},
             "live lease outside its own window requires a private course window"),
            ({"runtime_neptune_connection": {"endpoint": dashboard.ENDPOINT,
                                               "cluster_resource_id": "cluster-THEWRONGCLUSTER"}},
             "must match the provisioned Neptune writer"),
        ]:
            with self.subTest(change=change):
                result = self.terraform(["plan", "-refresh=false", "-input=false"], settings | change)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(message, " ".join(result.stderr.split()))


    def test_a_stale_loader_outside_its_window_keeps_its_image_config_and_lease(self):
        """P14-T21: a later admission, or none with the runtime image variables gone, leaves
        the loader's pinned definition as it is and publishes no launch descriptor."""
        settings = self.release()
        container = self.render("local.neptune_loader_container", settings)
        policy = self.render("local.neptune_loader_app_policy", settings)
        settled = self.loader(launch_by=self.ts(-1))
        for label, change in {
            "later admission": {"course_window_admission": {"run_id": "other-run", "launch_by": self.ts(3)}},
            "later admission and release image": {
                "course_window_admission": {"run_id": "other-run", "launch_by": self.ts(3)},
                "runtime_image_digest": "sha256:" + "a" * 64},
            "no admission, no image, lease ended": {
                "course_window_admission": None, "runtime_image_digest": None, "runtime_image_git_sha": None,
                "runtime_neptune_loader": settled},
        }.items():
            with self.subTest(label):
                stale = settings | change
                result = self.terraform(["plan", "-refresh=false", "-input=false"], stale)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual(self.render("local.neptune_loader_container", stale), container)
                self.assertIsNone(self.render("local.loader_launch", stale))
                if "runtime_neptune_loader" not in change:
                    self.assertEqual(self.render("local.neptune_loader_app_policy", stale), policy)


if __name__ == "__main__":
    unittest.main()
