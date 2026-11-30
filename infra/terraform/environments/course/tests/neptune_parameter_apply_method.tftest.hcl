# P15-T19: ModifyDBClusterParameterGroup rejects apply_method "immediate" on a static
# parameter with InvalidParameterCombination, which plan cannot catch (B'' apply at 67ea8b9).
# Static and dynamic per the neptune1.4 cluster group (describe-db-cluster-parameters) and
# https://docs.aws.amazon.com/neptune/latest/userguide/parameters.html
mock_provider "aws" {
  mock_resource "aws_iam_role" {
    defaults = { arn = "arn:aws:iam::111122223333:role/course-fixture" }
  }

  mock_resource "aws_cloudwatch_log_group" {
    defaults = { arn = "arn:aws:logs:us-east-2:111122223333:log-group:course-fixture" }
  }
}

variables {
  aws_account_id                     = "111122223333"
  evidence_archive_operator_role_arn = "arn:aws:iam::111122223333:role/managed/OperatorFixture"
  owner                              = "offline-fixture"
  expiration_date                    = "2027-01-01"
  enable_private_egress              = true
  enable_neptune                     = true
}

run "every_cluster_parameter_uses_an_apply_method_neptune_accepts" {
  command = plan

  # Every parameter must be one the neptune1.4 cluster parameter group carries.
  assert {
    condition = alltrue([
      for p in aws_neptune_cluster_parameter_group.graph[0].parameter : contains([
        "neptune_autoscaling_config", "neptune_dfe_query_engine", "neptune_enable_audit_log",
        "neptune_enable_inline_server_generated_edge_id", "neptune_enable_slow_query_log",
        "neptune_lab_mode", "neptune_lookup_cache", "neptune_ml_endpoint", "neptune_ml_iam_role",
        "neptune_query_timeout", "neptune_result_cache", "neptune_slow_query_log_threshold",
        "neptune_streams", "neptune_streams_expiry_days",
      ], p.name)
    ])
    error_message = "A cluster parameter is not in the neptune1.4 cluster parameter group."
  }

  # Static parameters accept only pending-reboot; immediate fails at apply time.
  assert {
    condition = alltrue([
      for p in aws_neptune_cluster_parameter_group.graph[0].parameter :
      p.apply_method == "pending-reboot" if contains([
        "neptune_autoscaling_config", "neptune_dfe_query_engine", "neptune_enable_audit_log",
        "neptune_enable_inline_server_generated_edge_id", "neptune_lab_mode",
        "neptune_lookup_cache", "neptune_ml_endpoint", "neptune_ml_iam_role",
        "neptune_query_timeout", "neptune_result_cache", "neptune_streams",
        "neptune_streams_expiry_days",
      ], p.name)
    ])
    error_message = "A static Neptune cluster parameter must use apply_method pending-reboot."
  }

  # The 30 s graph query bound stays in force.
  assert {
    condition = anytrue([
      for p in aws_neptune_cluster_parameter_group.graph[0].parameter :
      p.name == "neptune_query_timeout" && p.value == "30000"
    ])
    error_message = "Keep neptune_query_timeout at 30000 ms."
  }
}
