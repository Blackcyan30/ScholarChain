"""Render course runtime inputs, permissions, and dashboards without AWS."""

import json
import os
import re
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
PLAN = ["plan", "-input=false", "-refresh=false"]
TABLES = ["ArtifactRegistry", "EntityLinkCache", "EvidenceBundle", "QuerySession", "RunLedger"]
SECRET = f"arn:aws:secretsmanager:us-east-2:{ACCOUNT}:secret:fixture-api-abc123"
ANSWER = "amazon.nova-micro-v1:0"
LUNA = "openai.gpt-5.6-luna"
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

# PutDashboard validates the body server-side, so plan cannot catch these limits.
# Body: https://docs.aws.amazon.com/AmazonCloudWatch/latest/monitoring/CloudWatch-Dashboard-Body-Structure.html
# Name: https://docs.aws.amazon.com/AmazonCloudWatch/latest/APIReference/API_PutDashboard.html
DASHBOARD_NAME = re.compile(r"[A-Za-z0-9_-]{1,255}")
VARIABLE_ID = re.compile(r"[0-9A-Za-z_-]{1,32}")
STATISTIC = re.compile(r"SampleCount|Average|Sum|Minimum|Maximum|p(100|\d{1,2}(\.\d+)?)")
WIDGET_TYPES = {"metric", "text", "log", "alarm", "explorer", "chart"}


def dashboard_body_violations(name, body):
    """Return AWS-style data paths that break a documented PutDashboard body limit."""
    problems = []

    def check(condition, path, message):
        if not condition:
            problems.append(f"{path}: {message}")

    def integer(value, low, high=None):
        return (isinstance(value, int) and not isinstance(value, bool)
                and value >= low and (high is None or value <= high))

    def period(value):
        return integer(value, 60) and value % 60 == 0

    check(isinstance(name, str) and DASHBOARD_NAME.fullmatch(name), "DashboardName",
          "use 1 to 255 of A-Z a-z 0-9 - _")
    variables = body.get("variables", [])
    check(isinstance(variables, list) and len(variables) <= 25, "/variables", "at most 25")
    for index, variable in enumerate(variables):
        path = f"/variables/{index}"
        check(variable.get("type") in {"property", "pattern"}, f"{path}/type", "property or pattern")
        check(isinstance(variable.get(variable.get("type")), str) and variable.get(variable.get("type")),
              f"{path}/{variable.get('type')}", "name the property or pattern")
        check(variable.get("inputType") in {"input", "select", "radio"}, f"{path}/inputType",
              "input, select or radio")
        check(isinstance(variable.get("id"), str) and VARIABLE_ID.fullmatch(variable["id"]),
              f"{path}/id", "1 to 32 of 0-9 A-Z a-z - _")
        if "label" in variable:
            check(isinstance(variable["label"], str) and len(variable["label"]) <= 30,
                  f"{path}/label", "Should NOT be longer than 30 characters")
        if variable.get("inputType") == "input" and isinstance(variable.get("defaultValue"), str):
            check(len(variable["defaultValue"]) <= 255, f"{path}/defaultValue", "at most 255")
        if variable.get("inputType") in {"select", "radio"}:
            values = variable.get("values")
            check(values is not None or (variable.get("search") and variable.get("populateFrom")),
                  path, "select and radio need values or search with populateFrom")
            if values is not None:
                check(isinstance(values, list) and 1 <= len(values) <= 500, f"{path}/values", "1 to 500")
                for position, item in enumerate(values or []):
                    check("value" in item and all(len(str(item[key])) <= 255 for key in item
                                                  if key in {"value", "label"}),
                          f"{path}/values/{position}", "value required, value and label at most 255")
            if "search" in variable:
                check(len(variable["search"]) <= 2048, f"{path}/search", "at most 2048")
        if "visible" in variable:
            check(isinstance(variable["visible"], bool), f"{path}/visible", "boolean")
    ids = [variable.get("id") for variable in variables]
    check(len(ids) == len(set(ids)), "/variables", "unique ids")

    widgets = body.get("widgets")
    check(isinstance(widgets, list) and len(widgets) <= 500, "/widgets", "required, at most 500")
    for index, widget in enumerate(widgets or []):
        path = f"/widgets/{index}"
        check(widget.get("type") in WIDGET_TYPES, f"{path}/type", "a documented widget type")
        check(("x" in widget) == ("y" in widget), path, "x and y together")
        if "x" in widget:
            check(integer(widget["x"], 0, 23), f"{path}/x", "0 to 23")
            check(integer(widget["y"], 0), f"{path}/y", "0 or higher")
        check(integer(widget.get("width", 6), 1, 24), f"{path}/width", "1 to 24")
        check(integer(widget.get("height", 6), 1, 1000), f"{path}/height", "1 to 1000")
        if integer(widget.get("x"), 0) and integer(widget.get("width", 6), 1):
            check(widget["x"] + widget.get("width", 6) <= 24, path, "inside the 24-column grid")
        properties = widget.get("properties")
        check(isinstance(properties, dict), f"{path}/properties", "required object")
        properties = properties if isinstance(properties, dict) else {}
        if widget.get("type") == "text":
            check(isinstance(properties.get("markdown"), str), f"{path}/properties/markdown", "required")
        if widget.get("type") != "metric":
            continue
        check(isinstance(properties.get("region"), str) and properties["region"],
              f"{path}/properties/region", "required")
        if "period" in properties:
            check(period(properties["period"]), f"{path}/properties/period", "a multiple of 60")
        if "stat" in properties:
            check(STATISTIC.fullmatch(str(properties["stat"])), f"{path}/properties/stat",
                  "a CloudWatch statistic")
        metrics = properties.get("metrics")
        check(isinstance(metrics, list) and len(metrics) <= 500 or "annotations" in properties,
              f"{path}/properties/metrics", "required without annotations, at most 500")
        for position, row in enumerate(metrics or []):
            row_path = f"{path}/properties/metrics/{position}"
            options = row[-1] if row and isinstance(row[-1], dict) else {}
            names = row[:-1] if options else row
            if options and "expression" in options:
                check(len(row) == 1 and isinstance(options["expression"], str), row_path,
                      "an expression row is one object")
            else:
                check(len(names) >= 2 and len(names) % 2 == 0
                      and all(isinstance(item, str) and item for item in names), row_path,
                      "namespace, metric name and dimension name and value pairs")
            if "id" in options:
                check(isinstance(options["id"], str) and re.fullmatch(r"[a-z]\w*", options["id"]),
                      f"{row_path}/id", "start with a lowercase letter")
            if "period" in options:
                check(period(options["period"]), f"{row_path}/period", "a multiple of 60")
            if "stat" in options:
                check(STATISTIC.fullmatch(str(options["stat"])), f"{row_path}/stat",
                      "a CloudWatch statistic")
            if "yAxis" in options:
                check(options["yAxis"] in {"left", "right"}, f"{row_path}/yAxis", "left or right")
            if "visible" in options:
                check(isinstance(options["visible"], bool), f"{row_path}/visible", "boolean")
        row_ids = [row[-1]["id"] for row in metrics or [] if row and isinstance(row[-1], dict)
                   and "id" in row[-1]]
        check(len(row_ids) == len(set(row_ids)), f"{path}/properties/metrics", "unique ids")
    return problems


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
    return "\n".join([runtime, access, definitions, observability, policies, readiness,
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

    def test_nova_stays_the_default_and_adds_no_mantle_variable(self):
        query = self.render("local.runtime_component_env.query", **self.release())
        self.assertEqual(query["SCHOLARCHAIN_ANSWER_MODEL"], ANSWER)
        self.assertEqual([name for name in query if "MANTLE" in name or name.endswith("ANSWER_PROVIDER")], [])
        self.assertEqual(self.render("local.runtime_mantle_env", **self.release()), {})

    def test_luna_runs_through_mantle_with_sigv4_and_a_model_bounded_grant(self):
        mantle = self.release() | {"runtime_answer_provider": "bedrock-mantle",
                                   "runtime_answer_model_id": LUNA}
        query = self.render("local.runtime_component_env.query", **mantle)
        self.assertEqual({name: value for name, value in query.items()
                          if name.startswith(("SCHOLARCHAIN_ANSWER", "SCHOLARCHAIN_MANTLE"))}, {
            "SCHOLARCHAIN_ANSWER_MODEL": LUNA, "SCHOLARCHAIN_ANSWER_MODEL_VERSION": "course-v1",
            "SCHOLARCHAIN_ANSWER_PROVIDER": "bedrock-mantle", "SCHOLARCHAIN_MANTLE_AUTH": "sigv4",
        })
        tuned = self.render("local.runtime_mantle_env", **mantle | {
            "runtime_mantle_token_parameter": "max_tokens", "runtime_mantle_reasoning_effort": "low"})
        self.assertEqual(tuned["SCHOLARCHAIN_MANTLE_TOKEN_PARAMETER"], "max_tokens")
        self.assertEqual(tuned["SCHOLARCHAIN_MANTLE_REASONING_EFFORT"], "low")
        for role in ("graph", "evidence", "worker"):
            self.assertFalse([name for name in self.render(f"local.runtime_component_env.{role}", **mantle)
                              if "MANTLE" in name or name.endswith("ANSWER_PROVIDER")], role)
        # The Converse statement carries only the embedding model; Luna has its own statement.
        root = "arn:aws:bedrock:us-east-2::foundation-model/"
        self.assertEqual(self.render("local.bedrock_model_arns", **mantle),
                         {"query": [root + EMBEDDING], "worker": [root + EMBEDDING]})
        # A mantle release approves only versioned foundation models, never the Luna id.
        approved = mantle | {"runtime_bedrock_model_ids": [EMBEDDING]}
        output = self.terraform(PLAN, approved)
        self.assertEqual(output.returncode, 0, output.stderr)

    def test_luna_is_accepted_only_with_the_mantle_provider(self):
        converse = self.release() | {"runtime_answer_model_id": LUNA}
        output = self.terraform(PLAN, converse)
        self.assertNotEqual(output.returncode, 0)
        self.assertIn("only with the bedrock-mantle provider", " ".join(output.stderr.split()))
        for settings in ({"runtime_answer_provider": "bedrock-mantle", "runtime_answer_model_id": ANSWER},
                         {"runtime_answer_provider": "bedrock-mantle", "runtime_answer_model_id": LUNA + ":0"},
                         {"runtime_answer_provider": "bedrock-mantle", "runtime_answer_model_id": "openai.gpt-5.6-sol"},
                         {"runtime_answer_provider": "openai"},
                         {"runtime_mantle_reasoning_effort": "low"},
                         {"runtime_mantle_token_parameter": "max_tokens"},
                         {"runtime_answer_provider": "bedrock-mantle", "runtime_mantle_reasoning_effort": "extreme"},
                         {"runtime_answer_provider": "bedrock-mantle", "runtime_mantle_token_parameter": "tokens"},
                         {"runtime_bedrock_model_ids": [LUNA]}):
            with self.subTest(settings=settings):
                output = self.terraform(PLAN, self.release() | settings)
                self.assertNotEqual(output.returncode, 0)
        valid = self.release() | {"runtime_answer_provider": "bedrock-mantle", "runtime_answer_model_id": LUNA,
                                  "runtime_mantle_reasoning_effort": "minimal"}
        output = self.terraform(PLAN, valid)
        self.assertEqual(output.returncode, 0, output.stderr)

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
        limits = {role: {"min_capacity": 0, "max_capacity": 0}
                  for role in ("query", "graph", "evidence", "worker")}
        self.assertEqual(self.render("local.runtime_scaling_limits", **release), limits)
        self.assertEqual(self.render("local.runtime_scaling_limits", **retired), limits)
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
            self.assertTrue(all(isinstance(row, list) and (
                (len(row) >= 2 and row[0] != "." and row[1] != ".")
                or (len(row) == 1 and isinstance(row[0], dict) and "expression" in row[0])
            ) for row in metrics), purpose)
        self.assertEqual(self.render(expression, enable_course_dashboards=True,
                                     course_cleanup_enabled=True), dashboards)
        self.assertEqual(self.render(expression, enable_course_dashboards=True,
                                     course_cleanup_enabled=True, delete_course_dashboards=True), {})

    @staticmethod
    def window(**extra):
        stop = datetime.now(timezone.utc) + timedelta(hours=1)
        return RuntimeDashboardsTest.release() | {
            "enable_private_egress": True,
            "runtime_stop_at": stop.strftime("%Y-%m-%dT%H:%M:%SZ"),
            "runtime_desired_counts": {"query": 1, "graph": 1, "worker": 1},
            # P15-T16: an open worker window signs its Titan share; two workers x 27 <= 55 rpm.
            "runtime_worker_embedding_rpm": 27,
        } | extra

    def test_scaling_bounds_apply_only_to_active_services_and_override_defaults(self):
        expression = "local.runtime_scaling_limits"
        self.assertEqual(self.render(expression, **self.window()), {
            "query": {"min_capacity": 1, "max_capacity": 3},
            "graph": {"min_capacity": 1, "max_capacity": 2},
            "worker": {"min_capacity": 0, "max_capacity": 2},
            "evidence": {"min_capacity": 0, "max_capacity": 0},
        })
        override = {"worker": {"min_capacity": 0, "max_capacity": 1}}
        limits = self.render(expression, **self.window(runtime_scaling_bounds=override))
        self.assertEqual(limits["worker"], {"min_capacity": 0, "max_capacity": 1})
        self.assertEqual(limits["query"], {"min_capacity": 1, "max_capacity": 3})
        # A service without an approved count never gets a range a policy could use.
        partial = self.window(runtime_desired_counts={"worker": 1})
        limits = self.render(expression, **partial)
        self.assertEqual(limits["worker"], {"min_capacity": 0, "max_capacity": 2})
        for role in ("query", "graph", "evidence"):
            self.assertEqual(limits[role], {"min_capacity": 0, "max_capacity": 0})
        self.assertEqual(self.render(expression, **self.window(
            course_retire_nat=True, course_retire_neptune=True, runtime_desired_counts={},
        )), {role: {"min_capacity": 0, "max_capacity": 0}
             for role in ("query", "graph", "evidence", "worker")})

    def test_scaling_bounds_and_desired_counts_are_validated(self):
        for bounds in ({"query": {"min_capacity": 2, "max_capacity": 1}},
                       {"query": {"min_capacity": 0, "max_capacity": 5}},
                       {"query": {"min_capacity": 0.5, "max_capacity": 2}},
                       {"unknown": {"min_capacity": 0, "max_capacity": 1}}):
            with self.subTest(bounds=bounds):
                output = self.console("local.runtime_scaling_limits", self.window(
                    runtime_scaling_bounds=bounds))
                self.assertNotEqual(output.returncode, 0)
                self.assertIn("Bound only query, evidence, graph and worker",
                              " ".join(output.stderr.split()))
        command = ["plan", "-input=false", "-refresh=false"]
        self.assertEqual(self.terraform(command, self.window(enable_course_alarms=True)).returncode, 0)
        for counts in ({"query": 4}, {"worker": 3}, {"graph": 3}):
            with self.subTest(counts=counts):
                output = self.terraform(command, self.window(
                    enable_course_alarms=True, runtime_desired_counts=counts))
                self.assertNotEqual(output.returncode, 0)
                self.assertIn("within its scaling bounds", " ".join(output.stderr.split()))
        output = self.terraform(command, self.window(runtime_desired_counts={"query": 5}))
        self.assertNotEqual(output.returncode, 0)
        self.assertIn("whole number of tasks from zero to four", " ".join(output.stderr.split()))

    def test_scheduled_stop_zeroes_every_scalable_service_and_cannot_be_relaunched(self):
        settings = self.window()
        stop = settings["runtime_stop_at"]
        actions = self.render("local.runtime_stop_actions", **settings)
        self.assertEqual(actions, {role: {
            "name": f"{role}-course-stop", "schedule": f"at({stop.rstrip('Z')})",
            "min_capacity": 0, "max_capacity": 0,
        } for role in ("query", "graph", "worker")})
        limits = self.render("local.runtime_scaling_limits", **settings)
        self.assertTrue(all(role in actions for role, bound in limits.items()
                            if bound["max_capacity"] > 0))
        # Policies never write bounds and attach to the same target the stop action zeroes.
        source = (COURSE / "runtime.tf").read_text(encoding="utf-8")
        for name in ("runtime_cpu", "runtime_backlog", "runtime_wake"):
            body = source.split(f'resource "aws_appautoscaling_policy" "{name}"', 1)[1]
            body = body.split("\n}\n", 1)[0]
            self.assertIn("aws_appautoscaling_target.runtime[each.key].resource_id", body)
            self.assertNotIn("min_capacity", body.replace("scaling_adjustment", ""))
            self.assertNotIn("max_capacity", body)
        # After the window the plan fails, so no apply can raise the bounds again.
        past = (datetime.now(timezone.utc) - timedelta(minutes=5)).strftime("%Y-%m-%dT%H:%M:%SZ")
        output = self.terraform(["plan", "-input=false", "-refresh=false"],
                                settings | {"runtime_stop_at": past})
        self.assertNotEqual(output.returncode, 0)
        self.assertIn("stop time within eight hours", " ".join(output.stderr.split()))

    def test_load_policies_render_bounded_targets_with_scale_in_cooldowns(self):
        settings = self.window()
        cpu = self.render("local.runtime_cpu_policies", **settings)
        self.assertEqual(set(cpu), {"query", "graph"})
        for role, policy in cpu.items():
            self.assertEqual(policy, {
                "name": f"{role}-cpu-target", "metric": "ECSServiceAverageCPUUtilization",
                "target_value": 60, "scale_out_cooldown": 60, "scale_in_cooldown": 120,
            })
        backlog = self.render("local.runtime_backlog_policies", **settings)
        self.assertEqual(backlog, {"worker": {
            "name": "worker-backlog-target", "wake_name": "worker-wake-from-zero",
            "target_value": 100, "scale_out_cooldown": 60, "scale_in_cooldown": 120,
            "queue_name": "fixture-queue", "cluster_name": f"{PREFIX}-runtime",
            "service_name": "worker", "backlog_expression": "m1 / m2",
            "wake_expression": "IF(FILL(m2, 0) < 1, m1, 0)",
        }})
        tuned = self.window(runtime_cpu_target_percent=50, runtime_worker_backlog_target=250,
                            runtime_scale_in_cooldown_seconds=300)
        self.assertEqual(self.render("local.runtime_backlog_policies", **tuned)["worker"]
                         ["scale_in_cooldown"], 300)
        self.assertEqual(self.render("local.runtime_cpu_policies", **tuned)["query"]["target_value"], 50)
        # Two workers are reachable: the default 100 messages per task is crossed by a
        # 1,000-message backlog on one task and the worker bound allows two tasks.
        self.assertLess(backlog["worker"]["target_value"] * 2, 1000)
        for variable, value, local in (
                ("runtime_scale_in_cooldown_seconds", 0, "runtime_cpu_policies"),
                ("runtime_cpu_target_percent", 99, "runtime_cpu_policies"),
                ("runtime_worker_backlog_target", 0, "runtime_backlog_policies")):
            with self.subTest(variable=variable):
                output = self.console(f"local.{local}", self.window(**{variable: value}))
                self.assertNotEqual(output.returncode, 0)
        evidence = self.window(runtime_components=["evidence"], runtime_desired_counts={"evidence": 1})
        self.assertEqual(self.render("local.runtime_cpu_policies", **evidence), {})
        self.assertEqual(self.render("local.runtime_backlog_policies", **evidence), {})
        self.assertEqual(self.render("local.runtime_cpu_policies"), {})

    def test_graph_latency_alarm_uses_the_metric_the_service_emits(self):
        alarm = self.render('local.course_alarms["graph-retrieval-p95"]')
        self.assertEqual(alarm, {
            "namespace": "ScholarChain/Neptune", "metric_name": "QueryDurationMs",
            "dimensions": {"Environment": "course"}, "statistic": None,
            "extended_statistic": "p95", "threshold": 2000,
            "evaluation_periods": 3, "datapoints_to_alarm": 2,
        })
        source = (Path(__file__).resolve().parents[2] / "modules/services/src/main/scala/"
                  "scholarchain/services/runtime/NeptuneQueryMetrics.scala").read_text(encoding="utf-8")
        for emitted in (alarm["namespace"], alarm["metric_name"], '"Dimensions" -> Arr(Arr("Environment")'):
            self.assertIn(emitted, source)
        self.assertEqual(self.render('local.course_alarms["graph-retrieval-p95"].threshold',
                                     course_graph_p95_latency_ms=750), 750)
        for name, entry in self.render("local.course_alarms").items():
            with self.subTest(alarm=name):
                self.assertEqual(entry["statistic"] is None, entry["extended_statistic"] is not None)

    def test_query_error_alarm_sums_the_count_the_services_emit(self):
        alarm = self.render('local.course_alarms["query-errors"]')
        self.assertEqual(alarm, {
            "namespace": "ScholarChain", "metric_name": "ApiErrors",
            "dimensions": {"Environment": "course"}, "statistic": "Sum",
            "extended_statistic": None, "threshold": 5,
            "evaluation_periods": 1, "datapoints_to_alarm": 1,
        })
        services = Path(__file__).resolve().parents[2] / "modules/services/src/main/scala/scholarchain/services/http"
        sink = (services / "MetricSink.scala").read_text(encoding="utf-8")
        for emitted in (f'val ApiErrors = "{alarm["metric_name"]}"',
                        f'val Namespace = "{alarm["namespace"]}"', '"Dimensions" -> Arr(Arr("Environment"))'):
            self.assertIn(emitted, sink)

    def test_wake_alarm_follows_the_alarm_opt_in_and_a_nonzero_worker_range(self):
        settings = self.window()
        self.assertEqual(self.render("local.runtime_wake_policies", **settings), {})
        wake = self.render("local.runtime_wake_policies", enable_course_alarms=True, **settings)
        self.assertEqual(set(wake), {"worker"})
        self.assertEqual(wake["worker"]["wake_name"], "worker-wake-from-zero")
        for bounds in ({"min_capacity": 0, "max_capacity": 0}, {"min_capacity": 0, "max_capacity": 1}):
            with self.subTest(bounds=bounds):
                tuned = settings | {"runtime_scaling_bounds": {"worker": bounds}}
                rendered = self.render("local.runtime_wake_policies", enable_course_alarms=True, **tuned)
                self.assertEqual(set(rendered), {"worker"} if bounds["max_capacity"] else set())
        # A window that opens or retires must not create or delete the alarm.
        retired = self.render("local.runtime_wake_policies", enable_course_alarms=True,
                              **self.window(runtime_desired_counts={}, course_retire_nat=True))
        self.assertEqual(set(retired), {"worker"})
        self.assertEqual(self.render("local.runtime_wake_policies", enable_course_alarms=True,
                                     **self.window(runtime_components=["query"],
                                                   runtime_desired_counts={"query": 1})), {})

    def test_an_active_worker_that_can_scale_to_zero_needs_the_wake_alarm(self):
        command = ["plan", "-input=false", "-refresh=false"]
        # Target tracking can drain a min-0 worker to 0 and only the wake alarm restarts it.
        output = self.terraform(command, self.window())
        self.assertNotEqual(output.returncode, 0)
        self.assertIn("worker that may scale to zero needs enable_course_alarms",
                      " ".join(output.stderr.split()))
        for allowed in (self.window(enable_course_alarms=True),
                        self.window(runtime_scaling_bounds={"worker": {"min_capacity": 1, "max_capacity": 2}}),
                        self.window(runtime_desired_counts={"query": 1, "graph": 1})):
            with self.subTest(allowed=allowed):
                output = self.terraform(command, allowed)
                self.assertEqual(output.returncode, 0, output.stderr)

    def test_an_open_worker_window_keeps_its_titan_share_under_55_rpm(self):
        # The 60 rpm Titan V2 quota is account-wide; the worker fleet may use 55 of it.
        refused = (self.window(runtime_worker_embedding_rpm=None, enable_course_alarms=True),
                   self.window(runtime_worker_embedding_rpm=28, enable_course_alarms=True))
        for settings in refused:
            with self.subTest(rpm=settings["runtime_worker_embedding_rpm"]):
                output = self.terraform(PLAN, settings)
                self.assertNotEqual(output.returncode, 0)
                self.assertIn("must be at most 55 rpm of the 60 rpm Titan quota", " ".join(output.stderr.split()))
        one = {"worker": {"min_capacity": 0, "max_capacity": 1}}
        for settings in (self.window(enable_course_alarms=True),
                         self.window(runtime_worker_embedding_rpm=55, runtime_scaling_bounds=one,
                                     enable_course_alarms=True),
                         self.window(runtime_worker_embedding_rpm=None, runtime_scaling_bounds=one,
                                     enable_course_alarms=True),
                         self.window(runtime_worker_embedding_rpm=None, runtime_desired_counts={"query": 1})):
            with self.subTest(settings={key: settings.get(key) for key in (
                    "runtime_worker_embedding_rpm", "runtime_scaling_bounds", "runtime_desired_counts")}):
                output = self.terraform(PLAN, settings)
                self.assertEqual(output.returncode, 0, output.stderr)
        # The unset rate mirrors the worker binary's default.
        self.assertEqual(self.render("local.runtime_worker_embedding_rpm",
                                     **self.window(runtime_worker_embedding_rpm=None)), 50)
        config = (Path(__file__).resolve().parents[2] / "modules/services/src/main/scala/scholarchain/"
                  "services/runtime/ServiceConfig.scala").read_text(encoding="utf-8")
        self.assertRegex(config, r'get\("SCHOLARCHAIN_EMBEDDING_RPM"\) match\s+case None\s+=> Right\(50\)')
        env = json.loads(self.render("local.test_containers", **self.window())["worker"])[0]["environment"]
        self.assertIn({"name": "SCHOLARCHAIN_EMBEDDING_RPM", "value": "27"}, env)
        env = json.loads(self.render("local.test_containers", **self.window(
            runtime_worker_embedding_rpm=None))["worker"])[0]["environment"]
        self.assertNotIn("SCHOLARCHAIN_EMBEDDING_RPM", {item["name"] for item in env})

    def test_mantle_policy_needs_the_model_id_it_bounds(self):
        mantle = self.release() | {"runtime_answer_provider": "bedrock-mantle"}
        output = self.terraform(PLAN, mantle | {"runtime_answer_model_id": None})
        self.assertNotEqual(output.returncode, 0)
        self.assertIn("bedrock-mantle provider needs runtime_answer_model_id", " ".join(output.stderr.split()))
        output = self.terraform(PLAN, mantle | {"runtime_answer_model_id": LUNA})
        self.assertEqual(output.returncode, 0, output.stderr)

    def test_elasticity_dashboard_tracks_task_counts_and_backlog_per_task(self):
        dashboards = self.render("local.course_dashboards", **self.window())
        widgets = {widget["properties"]["title"]: widget["properties"]
                   for widget in dashboards["elasticity"]["body"]["widgets"] if widget["type"] == "metric"}
        rows = widgets["ECS task status by service"]["metrics"]
        for role in ("query", "evidence", "graph", "worker"):
            for metric in ("DesiredTaskCount", "RunningTaskCount"):
                self.assertIn(["ECS/ContainerInsights", metric, "ClusterName",
                               f"{PREFIX}-runtime", "ServiceName", role], rows)
        backlog = widgets["Worker backlog per running task"]["metrics"]
        self.assertEqual(backlog[-1], [{"expression": "m1 / m2",
                                        "label": "Backlog per running worker task", "id": "e1"}])
        self.assertEqual({row[-1]["id"] for row in backlog[:-1]}, {"m1", "m2"})
        self.assertEqual(widgets["Graph retrieval duration (p95)"]["stat"], "p95")
        self.assertLessEqual(len(dashboards), 3)
        for purpose, dashboard in dashboards.items():
            count = sum(len(widget["properties"].get("metrics", []))
                        for widget in dashboard["body"]["widgets"])
            self.assertLessEqual(count, 50, purpose)

    def test_every_dashboard_body_meets_the_put_dashboard_schema_limits(self):
        for case, settings in (("default", {}), ("release", self.release()), ("window", self.window())):
            dashboards = self.render("local.course_dashboards", **settings)
            self.assertEqual(set(dashboards), {"service-health", "pipeline", "elasticity"}, case)
            for purpose, dashboard in dashboards.items():
                with self.subTest(case=case, dashboard=purpose):
                    self.assertEqual(dashboard_body_violations(dashboard["name"], dashboard["body"]), [])
                    labels = [variable["label"] for variable in dashboard["body"]["variables"]]
                    self.assertTrue(labels and all(label.strip() for label in labels), purpose)

    def test_dashboard_schema_check_reports_the_limits_put_dashboard_enforces(self):
        body = {"variables": [{"type": "property", "property": "LoadBalancer", "id": "LoadBalancer",
                               "inputType": "input", "label": "x" * 31},
                              {"type": "property", "property": "ModelId", "id": "m" * 33,
                               "inputType": "select"}],
                "widgets": [{"type": "metric", "x": 18, "y": 0, "width": 12, "height": 5,
                             "properties": {"period": 90, "stat": "Mean", "metrics": [
                                 ["AWS/SQS", "Q", {"id": "M1", "yAxis": "up"}]]}},
                            {"type": "text", "properties": {}}]}
        self.assertEqual({problem.split(":", 1)[0] for problem in
                          dashboard_body_violations("bad name", body)}, {
            "DashboardName", "/variables/0/label", "/variables/1/id", "/variables/1",
            "/widgets/0", "/widgets/0/properties/region", "/widgets/0/properties/period",
            "/widgets/0/properties/stat", "/widgets/0/properties/metrics/0/id",
            "/widgets/0/properties/metrics/0/yAxis", "/widgets/1/properties/markdown",
        })
        self.assertIn("/variables/0/label: Should NOT be longer than 30 characters",
                      dashboard_body_violations("ok", body))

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
