# P14-T13 audit: Neptune validates the serverless capacity range on CreateDBCluster, which plan
# cannot catch. Minimum at least 1.0 NCU; maximum 2.5 to 128.0 NCU and at least the minimum;
# NCUs move in 0.5 steps.
# https://docs.aws.amazon.com/neptune/latest/userguide/neptune-serverless-capacity-scaling.html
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

run "the_serverless_capacity_range_is_one_neptune_accepts" {
  command = plan

  assert {
    condition = alltrue([
      for scaling in aws_neptune_cluster.graph[0].serverless_v2_scaling_configuration :
      scaling.min_capacity >= 1 && scaling.max_capacity >= 2.5 && scaling.max_capacity <= 128 &&
      scaling.max_capacity >= scaling.min_capacity &&
      scaling.min_capacity * 2 == floor(scaling.min_capacity * 2) &&
      scaling.max_capacity * 2 == floor(scaling.max_capacity * 2)
    ])
    error_message = "Neptune serverless needs a minimum of at least 1 NCU and a maximum of 2.5 to 128 NCU, in 0.5 steps."
  }

  # The cheapest accepted range: 1 NCU idle floor and the 2.5 NCU smallest allowed ceiling.
  assert {
    condition = (
      length(aws_neptune_cluster.graph[0].serverless_v2_scaling_configuration) == 1 &&
      one(aws_neptune_cluster.graph[0].serverless_v2_scaling_configuration).min_capacity == 1 &&
      one(aws_neptune_cluster.graph[0].serverless_v2_scaling_configuration).max_capacity == 2.5
    )
    error_message = "Keep the cheapest accepted range, 1 to 2.5 NCU."
  }
}
