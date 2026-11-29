"""Render course runtime inputs, permissions, and dashboards without AWS."""

import json
import os
from datetime import datetime, timedelta, timezone
from fnmatch import fnmatchcase
from pathlib import Path
import shutil
import subprocess
import unittest
from tempfile import TemporaryDirectory


COURSE = Path(__file__).resolve().parents[2] / "infra/terraform/environments/course"
TERRAFORM = os.environ.get("SC_TERRAFORM") or shutil.which("terraform")
ACCOUNT = "111122223333"
PREFIX = "scholarchain-course"
BUCKET = "fixture-graph"
TABLES = ["ArtifactRegistry", "EntityLinkCache", "EvidenceBundle", "QuerySession", "RunLedger"]
SECRET = f"arn:aws:secretsmanager:us-east-2:{ACCOUNT}:secret:fixture-api-abc123"
ANSWER = "amazon.nova-micro-v1:0"
EMBEDDING = "amazon.titan-embed-text-v2:0"
ENDPOINT = "scholarchain-course-graph.cluster-abcdef123456.us-east-2.neptune.amazonaws.com"
CLUSTER = "cluster-ABCDEF123456ABCDEF123456AB"
VIEW = {
    "workflow_run_id": "sample-run",
    "run_id": "run:" + "a" * 32,
    "snapshot_id": "snapshot:dblp:2026-11-01",
    "metric_version": "metric-v1",
    "year_from": 2020,
    "year_to": 2025,
    "manifest_sha256": "b" * 64,
    "additional_windows": [{"year_from": 2020, "year_to": 2022}],
}


def fixture_source():
    def source(filename, before=None):
        contents = (COURSE / filename).read_text(encoding="utf-8")
        return contents.split(before, 1)[0] if before else contents

    access = source("runtime_access.tf", '\nresource "aws_iam_role" "runtime_execution"')
    data = source("data_access.tf")
    loader_arns = data.split("  neptune_data_arns =", 1)[1].split("\n  emr_pipeline_work_prefix", 1)[0]
    loader = data.split('resource "aws_iam_policy" "data_graph_loader" {', 1)[1]
    loader = loader.split("\n}", 1)[0]
    loader_body, *loader_lifecycle = loader.split("\n  lifecycle {", 1)
    loader_policy = loader_body.split("  policy =", 1)[1]
    loader_readiness = ('resource "terraform_data" "graph_loader" {\n  lifecycle {'
                        + loader_lifecycle[0] + "\n}") if loader_lifecycle else ""
    bulk_reader = data.split('resource "aws_iam_role_policy" "neptune_bulk_read" {', 1)[1]
    bulk_reader_policy = bulk_reader.split("  policy =", 1)[1].split("\n}", 1)[0]
    query_policy = data.split("  runtime_query_data_policy =", 1)[1].split("\n}\n", 1)[0]
    worker = data.split('resource "aws_iam_policy" "data_worker"', 1)[1]
    worker_policy = worker.split("  policy =", 1)[1].split("\n}\n", 1)[0]
    policies = f"""locals {{
  neptune_data_arns = {loader_arns}
  runtime_policy = {query_policy}
  worker_policy = {worker_policy}
  loader_policy = {loader_policy}
  bulk_reader_policy = {bulk_reader_policy}
}}
{loader_readiness}"""
    observability = source("observability.tf", '\nresource "aws_cloudwatch_metric_alarm"')
    # Keep dashboard variables and locals together but replace the CloudWatch log resources.
    start = observability.index('resource "aws_cloudwatch_log_group"')
    end = observability.index("locals {", start)
    observability = observability[:start] + observability[end:]
    runtime_source = source("runtime.tf")
    runtime = runtime_source.split('\nresource "aws_ecr_repository"', 1)[0]
    definition = runtime_source.split("  container_definitions =", 1)[1]
    definition = definition.split("\n}\n", 1)[0].replace("each.value", "component")
    definitions = "locals { test_containers = { for component in local.runtime_roles :\n"
    definitions += "  component => " + definition + "\n} }"
    cluster = runtime_source.split('resource "aws_ecs_cluster" "runtime"', 1)[1]
    lifecycle = cluster.split("  lifecycle {", 1)[1].split("\n}\n", 1)[0]
    readiness = 'resource "terraform_data" "runtime" {\n  lifecycle {' + lifecycle + "\n}"
    autoscale = runtime_source.split('resource "aws_appautoscaling_target" "runtime"', 1)[1]
    limit = autoscale.split("  max_capacity       = ", 1)[1].splitlines()[0]
    capacity = "locals { test_capacity = " + limit + " }"
    for resource, stand_in in {
        "aws_s3_bucket.lake": "local.fixture_lake",
        "aws_s3vectors_vector_bucket.semantic.vector_bucket_name": '"fixture-vectors"',
        "aws_sqs_queue.embedding_dead_letter": "local.fixture_dead_letter",
        "aws_sqs_queue.embedding": "local.fixture_queue",
        "aws_dynamodb_table.data": "local.fixture_tables",
        "aws_ecr_repository.runtime.repository_url": '"fixture-image"',
        "aws_cloudwatch_log_group.runtime": "local.fixture_log_groups",
        "aws_ecs_cluster.runtime.name": "local.runtime_name",
        "aws_neptune_cluster.graph": "local.fixture_neptune",
        "aws_sfn_state_machine.bounded.arn": '"fixture-workflow"',
    }.items():
        runtime = runtime.replace(resource, stand_in)
        access = access.replace(resource, stand_in)
        definitions = definitions.replace(resource, stand_in)
        observability = observability.replace(resource, stand_in)
        policies = policies.replace(resource, stand_in)
        readiness = readiness.replace(resource, stand_in)
    return "\n".join([runtime, access, definitions, observability, policies, readiness, capacity,
                      source("runtime_variables.tf"), f"""
variable "region" {{ default = "us-east-2" }}
variable "environment" {{ default = "course" }}
variable "aws_account_id" {{ default = "{ACCOUNT}" }}
variable "service_port" {{ default = 8080 }}
variable "vector_dimension" {{ default = 1024 }}
variable "enable_public_ingress" {{ default = false }}
variable "enable_private_egress" {{ default = false }}
variable "enable_neptune" {{ default = false }}
variable "ephemeral" {{ default = true }}
variable "course_cleanup_enabled" {{ default = false }}
variable "course_unlock_neptune_deletion" {{ default = false }}
variable "course_window_retirement_enabled" {{ default = false }}
variable "course_retire_nat" {{ default = false }}
variable "course_retire_neptune" {{ default = false }}
locals {{
  name_prefix = "{PREFIX}"
  fixture_neptune = var.enable_neptune && !var.course_retire_neptune ? [{{ endpoint = "{ENDPOINT}", cluster_resource_id = "{CLUSTER}" }}] : []
  neptune_endpoint = one(local.fixture_neptune[*].endpoint)
  emr_pipeline_work_prefix = "pipeline-work"
  vector_index_arns = ["fixture-vector-index"]
  fixture_lake = {{ for zone in ["graph", "curated", "rag"] :
    zone => {{ bucket = "fixture-${{zone}}", arn = "arn:aws:s3:::fixture-${{zone}}" }}
  }}
  fixture_queue = {{ name = "fixture-queue", url = "https://sqs.us-east-2.amazonaws.com/{ACCOUNT}/fixture-queue" }}
  fixture_dead_letter = {{ name = "fixture-dlq" }}
  fixture_tables = {{ for table in {json.dumps(TABLES)} : table => {{
    name = "{PREFIX}-${{table}}", arn = "fixture-table-${{table}}"
  }} }}
  fixture_log_groups = {{ for component in ["query", "evidence", "graph", "worker"] :
    component => {{ name = "fixture-log-${{component}}" }}
  }}
}}
"""])


@unittest.skipUnless(TERRAFORM, "set SC_TERRAFORM to the pinned Terraform executable")
class RuntimeDashboardsTest(unittest.TestCase):
    def terraform(self, command, settings, stdin=None):
        with TemporaryDirectory() as temporary:
            root = Path(temporary)
            (root / "fixture.tf").write_text(fixture_source(), encoding="utf-8")
            (root / "fixture.auto.tfvars.json").write_text(json.dumps(settings), encoding="utf-8")
            return subprocess.run(
                [TERRAFORM, f"-chdir={root}", *command, "-no-color"],
                input=stdin, text=True, capture_output=True, timeout=20,
                env={name: value for name, value in os.environ.items()
                     if not name.startswith(("TF_CLI_ARGS", "TF_DATA_DIR", "TF_WORKSPACE"))},
            )

    def console(self, expression, settings):
        return self.terraform(["console"], settings, f"jsonencode({expression})\n")

    def render(self, expression, **settings):
        output = self.console(expression, settings)
        self.assertEqual(output.returncode, 0, output.stderr)
        self.assertEqual(output.stderr, "")
        return json.loads(json.loads(output.stdout.splitlines()[-1]))

    @staticmethod
    def release():
        return {
            "enable_course_dashboards": True,
            "enable_neptune": True,
            "runtime_api_secret_arn": SECRET,
            "runtime_components": ["query", "graph", "evidence", "worker"],
            "runtime_image_git_sha": "c" * 40,
            "runtime_image_digest": "sha256:" + "d" * 64,
            "runtime_graph_views": {"course": VIEW},
            "runtime_neptune_connection": {"endpoint": ENDPOINT, "cluster_resource_id": CLUSTER},
            "runtime_answer_model_id": ANSWER,
            "runtime_answer_model_version": "course-v1",
            "runtime_embedding_model_id": EMBEDDING,
        }

    def test_production_container_contract_uses_real_resource_names_and_secret_reference(self):
        definitions = self.render("local.test_containers", **self.release())
        containers = {key: json.loads(data)[0] for key, data in definitions.items()}
        env = {key: {item["name"]: item["value"] for item in container["environment"]}
               for key, container in containers.items()}
        self.assertEqual(set(env), {"query", "graph", "evidence", "worker"})
        for role in env:
            self.assertEqual(env[role]["SCHOLARCHAIN_COMPONENT"], role)
            self.assertNotIn("SCHOLARCHAIN_API_CONFIG", env[role])
        for role in ("query", "graph", "evidence"):
            self.assertEqual(containers[role]["secrets"], [
                {"name": "SCHOLARCHAIN_API_CONFIG", "valueFrom": SECRET},
            ])
        self.assertNotIn("secrets", containers["worker"])
        self.assertNotIn("portMappings", containers["worker"])
        self.assertEqual(env["query"]["SCHOLARCHAIN_ANSWER_MODEL"], ANSWER)
        self.assertEqual(env["query"]["SCHOLARCHAIN_ANSWER_MODEL_VERSION"], "course-v1")
        self.assertEqual(env["query"]["SCHOLARCHAIN_NEPTUNE_ENDPOINT"], ENDPOINT)
        self.assertEqual(env["graph"]["SCHOLARCHAIN_NEPTUNE_ENDPOINT"], ENDPOINT)
        self.assertEqual(env["query"]["SCHOLARCHAIN_GRAPH_CONFIG"],
                         env["graph"]["SCHOLARCHAIN_GRAPH_CONFIG"])
        self.assertEqual(json.loads(env["query"]["SCHOLARCHAIN_GRAPH_CONFIG"]), {
            "version": 1,
            "tenants": {"course": {
                "runId": VIEW["run_id"], "snapshotId": VIEW["snapshot_id"],
                "metricVersion": VIEW["metric_version"], "yearFrom": 2020, "yearTo": 2025,
                "additionalWindows": [[2020, 2022]],
                "manifestUri": (f"s3://{BUCKET}/pipeline-work/sample-run/spark/"
                                f"run_id={'a' * 32}/window=2020-2025/_load-manifests.ndjson"),
                "manifestSha256": "sha256:" + VIEW["manifest_sha256"],
            }},
        })
        for role in ("query", "worker"):
            self.assertEqual(env[role]["SCHOLARCHAIN_EMBEDDING_MODEL"], EMBEDDING)
            self.assertEqual(env[role]["SCHOLARCHAIN_RAG_BUCKET"], BUCKET)
            self.assertEqual(env[role]["SCHOLARCHAIN_VECTOR_BUCKET"], "fixture-vectors")
            self.assertEqual(env[role]["SCHOLARCHAIN_VECTOR_DIMENSION"], "1024")
        self.assertNotIn("SCHOLARCHAIN_ANSWER_MODEL", env["worker"])
        self.assertNotIn("SCHOLARCHAIN_EMBEDDING_MODEL", env["evidence"])
        self.assertEqual(env["worker"]["SCHOLARCHAIN_EMBEDDING_QUEUE"],
                         f"https://sqs.us-east-2.amazonaws.com/{ACCOUNT}/fixture-queue")
        self.assertEqual(json.loads(env["worker"]["SCHOLARCHAIN_DYNAMO_TABLES"]),
                         {table: f"{PREFIX}-{table}" for table in TABLES})

    def test_active_neptune_pin_matches_cluster_and_retirement_keeps_env_and_grants(self):
        release = self.release()
        future = datetime.now(timezone.utc) + timedelta(hours=1)
        active = release | {
            "enable_private_egress": True,
            "runtime_desired_counts": {"query": 1, "graph": 1},
            "runtime_stop_at": future.strftime("%Y-%m-%dT%H:%M:%SZ"),
        }
        command = ["plan", "-input=false", "-refresh=false"]
        output = self.terraform(command, active)
        self.assertEqual(output.returncode, 0, output.stderr)
        for pin in ({"endpoint": ENDPOINT.replace("abcdef123456", "otherregionid"),
                     "cluster_resource_id": CLUSTER},
                    {"endpoint": ENDPOINT, "cluster_resource_id": CLUSTER.replace("A", "B")}):
            with self.subTest(pin=pin):
                output = self.terraform(command, active | {"runtime_neptune_connection": pin})
                self.assertNotEqual(output.returncode, 0)
                self.assertIn("must pin the actual course Neptune writer", output.stderr)
        retire_flags = {"course_retire_nat": True, "course_retire_neptune": True}
        retired = release | retire_flags
        output = self.terraform(command, retired)
        self.assertEqual(output.returncode, 0, output.stderr)
        output = self.terraform(command, active | retire_flags)
        self.assertNotEqual(output.returncode, 0)
        self.assertIn("requires every ECS task count to be zero", output.stderr)
        self.assertEqual(self.render("local.test_capacity", **release), 1)
        self.assertEqual(self.render("local.test_capacity", **retired), 0)
        for expression in ("local.test_containers", "local.runtime_policy",
                           "local.runtime_neptune_data_arns"):
            self.assertEqual(self.render(expression, **retired), self.render(expression, **release))

    def test_runtime_policies_permit_only_required_model_and_graph_objects(self):
        release = self.release() | {"runtime_bedrock_model_ids": [ANSWER, EMBEDDING, "other.model:0"]}
        models = self.render("local.bedrock_model_arns", **release)
        root = "arn:aws:bedrock:us-east-2::foundation-model/"
        self.assertEqual(models, {"query": sorted([root + ANSWER, root + EMBEDDING]),
                                  "worker": [root + EMBEDDING]})
        for role in ("runtime", "worker"):
            policies = json.loads(self.render(f"local.{role}_policy", **release))["Statement"]
            graph = [statement["Resource"] for statement in policies
                     if statement["Action"] == "s3:GetObject"]
            self.assertEqual(len(graph), 1)
            prefix = f"arn:aws:s3:::{BUCKET}/pipeline-work/"
            if role == "runtime":
                prefix += f"sample-run/spark/run_id={'a' * 32}/window=2020-2025/"
                self.assertEqual(set(graph[0]), {prefix + suffix for suffix in (
                    "_SUCCESS", "_publication-index.ndjson", "_run-manifest.json",
                    "_load-manifests.ndjson",
                    "replay/runtime-metrics/part-*", "replay/runtime-researchers/part-*",
                    "replay/dynamodb/part-*", "replay/graph/part-*", "texts/*.txt",
                    "texts/*.txt.sources.json",
                )})
            else:
                prefix += "*/spark/run_id=*/window=*/"
                self.assertEqual(set(graph[0]), {prefix + suffix for suffix in (
                    "replay/vector-jobs/part-*", "texts/*.txt", "texts/*.txt.sources.json",
                )})

    def test_dashboard_bodies_stay_stable_through_runtime_shutdown(self):
        expression = "local.course_dashboards"
        release = self.release()
        dashboards = self.render(expression, **release)
        self.assertEqual(self.render(expression), dashboards)
        self.assertEqual(self.render(expression, enable_course_dashboards=True), dashboards)
        self.assertEqual({purpose: dashboard["name"] for purpose, dashboard in dashboards.items()}, {
            "service-health": PREFIX, "pipeline": PREFIX + "-pipeline",
            "elasticity": PREFIX + "-elasticity",
        })
        for purpose, dashboard in dashboards.items():
            metrics = [row for widget in dashboard["body"]["widgets"]
                       for row in widget["properties"].get("metrics", [])]
            self.assertTrue(0 < len(metrics) <= 50, purpose)
            self.assertTrue(all(isinstance(row, list) and len(row) >= 2 and row[0] != "."
                                and row[1] != "." for row in metrics), purpose)
        self.assertEqual(self.render(expression, enable_course_dashboards=True,
                                     course_cleanup_enabled=True), dashboards)
        self.assertEqual(self.render(expression, enable_course_dashboards=True,
                                     course_cleanup_enabled=True, delete_course_dashboards=True), {})

    def test_dashboard_retirement_requires_explicit_course_cleanup(self):
        output = self.console("local.course_dashboards", {
            "enable_course_dashboards": True, "delete_course_dashboards": True,
        })
        self.assertNotEqual(output.returncode, 0)
        self.assertIn("Dashboard deletion requires explicit course cleanup", output.stderr)

        output = self.console("local.course_dashboards", {"enable_course_dashboards": False})
        self.assertNotEqual(output.returncode, 0)
        self.assertIn("Keep dashboards enabled", output.stderr)

    def test_service_dashboard_uses_application_neptune_duration_and_error_metrics(self):
        widgets = self.render('local.course_dashboards["service-health"].body.widgets',
                              enable_course_dashboards=True)
        metric_widgets = [widget["properties"] for widget in widgets if widget["type"] == "metric"]
        for metric, statistic in (("QueryDurationMs", "p95"), ("QueryErrors", "Sum")):
            with self.subTest(metric=metric):
                row = ["ScholarChain/Neptune", metric, "Environment", "course"]
                self.assertEqual([widget["stat"] for widget in metric_widgets
                                  if row in widget["metrics"]], [statistic])

    def test_loader_permissions_are_stable_across_window_retirement_and_removed_in_manual_prep(self):
        def submit_grants(settings):
            policy = json.loads(self.render("local.loader_policy", **settings))
            return [statement["Resource"] for statement in policy["Statement"]
                    if statement["Sid"] == "SubmitAndPollLoad"]

        release = self.release()
        target = [f"arn:aws:neptune-db:us-east-2:{ACCOUNT}:{CLUSTER}/*"]
        manual = release | {"course_unlock_neptune_deletion": True, "course_cleanup_enabled": True}
        window = release | {"course_window_retirement_enabled": True}
        unpinned = window | {"runtime_neptune_connection": None}
        retired = {"course_retire_neptune": True}
        for phase, settings, expected in (
            ("regular release", release, [target]),
            ("manual preparation", manual, []),
            ("manual retirement", manual | retired, []),
            ("pinned window", window, [target]),
            ("pinned window retirement", window | retired, [target]),
            ("unpinned window", unpinned, []),
            ("unpinned window retirement", unpinned | retired, []),
        ):
            with self.subTest(phase=phase):
                self.assertEqual(submit_grants(settings), expected)

    def test_window_loader_pin_is_checked_without_an_active_runtime(self):
        release = self.release() | {"course_window_retirement_enabled": True}
        pin = {"endpoint": ENDPOINT, "cluster_resource_id": CLUSTER.replace("A", "B")}
        command = ["plan", "-input=false", "-refresh=false"]
        valid = self.terraform(command, release)
        self.assertEqual(valid.returncode, 0, valid.stderr)
        invalid = self.terraform(command, release | {"runtime_neptune_connection": pin})
        self.assertNotEqual(invalid.returncode, 0)
        self.assertIn("pin must match the configured Neptune writer", invalid.stderr)

    def test_loader_can_list_only_the_approved_dedicated_csv_prefixes(self):
        expression = "local.loader_policy"
        settings = self.release() | {"course_window_retirement_enabled": True}
        before = self.render(expression, **settings)
        after = self.render(expression, **(settings | {"course_retire_neptune": True}))
        self.assertEqual(before, after)
        list_statements = [statement for statement in json.loads(before)["Statement"]
                           if statement["Action"] == "s3:ListBucket"]
        self.assertEqual(list_statements, [{
            "Sid": "ListApprovedNeptuneCsvPrefixes",
            "Effect": "Allow",
            "Action": "s3:ListBucket",
            "Resource": f"arn:aws:s3:::{BUCKET}",
            "Condition": {"StringEquals": {"s3:prefix": [
                f"pipeline-work/sample-run/spark/run_id={'a' * 32}/window=2020-2025/"
                "replay/neptune/",
            ]}},
        }])
        foundation = self.render(expression, enable_neptune=True,
                                 course_window_retirement_enabled=True)
        self.assertTrue(all(s["Action"] != "s3:ListBucket"
                            for s in json.loads(foundation)["Statement"]))

    def test_loader_principals_read_only_their_approved_publication_artifacts(self):
        settings = self.release() | {"course_window_retirement_enabled": True}
        bucket_arn = f"arn:aws:s3:::{BUCKET}"
        prefix = f"pipeline-work/sample-run/spark/run_id={'a' * 32}/window=2020-2025/"
        csvs = {prefix + f"replay/neptune/{kind}-part-*.csv" for kind in ("vertices", "edges")}
        verifier_objects = {prefix + name for name in (
            "_SUCCESS", "_publication-index.ndjson", "_load-manifests.ndjson",
            "replay/neptune-files.ndjson", "replay/graph/part-*",
        )}
        for principal, permitted in (("bulk_reader", csvs),
                                     ("loader", csvs | verifier_objects)):
            with self.subTest(principal=principal):
                expression = f"local.{principal}_policy"
                policy = self.render(expression, **settings)
                retired = self.render(expression, **(settings | {"course_retire_neptune": True}))
                self.assertEqual(policy, retired)
                statements = [row for row in json.loads(policy)["Statement"]
                              if row["Effect"] == "Allow"]
                reads = [row["Resource"] for row in statements if row["Action"] == "s3:GetObject"]
                self.assertEqual(len(reads), 1)
                self.assertEqual(set(reads[0]), {f"{bucket_arn}/{key}" for key in permitted})
                csv = prefix + "replay/neptune/vertices-part-00000.csv"
                self.assertTrue(any(fnmatchcase(f"{bucket_arn}/{csv}", pattern)
                                    for pattern in reads[0]))
                for disallowed in (csv.replace("sample-run", "other-run"),
                                   csv.replace("a" * 32, "f" * 32),
                                   csv.replace("/replay/neptune/", "/unrelated/")):
                    self.assertFalse(any(fnmatchcase(f"{bucket_arn}/{disallowed}", pattern)
                                         for pattern in reads[0]), disallowed)
                listed = [row for row in statements if row["Action"] == "s3:ListBucket"]
                self.assertEqual(len(listed), 1)
                self.assertEqual(listed[0]["Resource"], bucket_arn)
                self.assertEqual(listed[0]["Condition"], {"StringEquals": {
                    "s3:prefix": [prefix + "replay/neptune/"],
                }})
                foundation = self.render(expression, enable_neptune=True)
                self.assertTrue(all(row["Effect"] != "Allow"
                                    for row in json.loads(foundation)["Statement"]))

    def test_invalid_graph_view_is_rejected_before_launch(self):
        for view in (VIEW | {"workflow_run_id": "sample/*"},
                     VIEW | {"manifest_sha256": "b" * 63},
                     VIEW | {"additional_windows": [{"year_from": 2020, "year_to": 2025}]}):
            with self.subTest(view=view):
                output = self.terraform(["plan", "-input=false", "-refresh=false"], self.release() | {
                    "runtime_graph_views": {"course": view},
                })
                self.assertNotEqual(output.returncode, 0)
                self.assertIn("Supply pinned Spark graph views", output.stderr)
