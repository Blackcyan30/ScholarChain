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
  runtime_components                 = ["query", "graph", "evidence", "worker"]
  runtime_image_git_sha              = "cccccccccccccccccccccccccccccccccccccccc"
  runtime_image_digest               = "sha256:dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"
  runtime_embedding_model_id         = "amazon.titan-embed-text-v2:0"
}

# Nova over bedrock:InvokeModel is the default and gets no bedrock-mantle permission.
run "nova_default_has_no_mantle_grant" {
  command = plan

  variables {
    runtime_answer_model_id      = "amazon.nova-lite-v1:0"
    runtime_answer_model_version = "course-v1"
  }

  assert {
    condition     = length(aws_iam_role_policy.runtime_mantle) == 0
    error_message = "A Converse release must not grant bedrock-mantle inference."
  }

  assert {
    condition = (
      jsondecode(aws_iam_role_policy.runtime_model["query"].policy).Statement[0].Action == "bedrock:InvokeModel" &&
      toset(jsondecode(aws_iam_role_policy.runtime_model["query"].policy).Statement[0].Resource) == toset([
        "arn:aws:bedrock:us-east-2::foundation-model/amazon.nova-lite-v1:0",
        "arn:aws:bedrock:us-east-2::foundation-model/amazon.titan-embed-text-v2:0",
      ])
    )
    error_message = "The Converse answer and embedding models stay on the InvokeModel statement."
  }
}

# Luna is a bedrock-mantle model: one CreateInference statement bounded by the model
# condition, on the query role only, and never on the InvokeModel statement.
run "luna_gets_one_model_bounded_mantle_grant_for_the_query_role" {
  command = plan

  variables {
    runtime_answer_provider      = "bedrock-mantle"
    runtime_answer_model_id      = "openai.gpt-5.6-luna"
    runtime_answer_model_version = "luna-v1"
  }

  assert {
    condition = (
      length(aws_iam_role_policy.runtime_mantle) == 1 &&
      jsondecode(aws_iam_role_policy.runtime_mantle[0].policy).Statement == [{
        Effect    = "Allow"
        Action    = "bedrock-mantle:CreateInference"
        Resource  = "*"
        Condition = { StringEquals = { "bedrock-mantle:Model" = "openai.gpt-5.6-luna" } }
      }]
    )
    error_message = "Luna needs exactly bedrock-mantle:CreateInference on Resource * bounded by the Model condition."
  }

  assert {
    condition = (
      jsondecode(aws_iam_role_policy.runtime_model["query"].policy).Statement[0].Resource == ["arn:aws:bedrock:us-east-2::foundation-model/amazon.titan-embed-text-v2:0"] &&
      !contains(keys(aws_iam_role_policy.runtime_model), "graph")
    )
    error_message = "The InvokeModel statement must not carry the mantle model."
  }
}

run "luna_is_refused_with_the_converse_provider" {
  command = plan

  variables {
    runtime_answer_model_id = "openai.gpt-5.6-luna"
  }

  expect_failures = [var.runtime_answer_model_id]
}

run "mantle_refuses_any_other_model" {
  command = plan

  variables {
    runtime_answer_provider = "bedrock-mantle"
    runtime_answer_model_id = "amazon.nova-lite-v1:0"
  }

  expect_failures = [var.runtime_answer_model_id]
}

run "luna_cannot_join_the_invoke_model_approval_list" {
  command = plan

  variables {
    runtime_bedrock_model_ids = ["openai.gpt-5.6-luna"]
  }

  expect_failures = [var.runtime_bedrock_model_ids]
}

run "mantle_tuning_needs_the_mantle_provider" {
  command = plan

  variables {
    runtime_mantle_reasoning_effort = "low"
  }

  expect_failures = [var.runtime_mantle_reasoning_effort]
}

# The provider alone cannot name the model the Condition must bound.
run "mantle_without_a_model_id_fails_at_plan" {
  command = plan

  variables {
    runtime_answer_provider = "bedrock-mantle"
  }

  expect_failures = [var.runtime_answer_model_id]
}

# R2 (P14-T2): the task role grants only arn:aws:bedrock:<region>::foundation-model/<id>, so a
# cross-Region inference profile ID (us., global. and the other geography prefixes) would pass
# the regex and then be denied at the first answer. Nova Lite is ON_DEMAND in us-east-2.
run "a_cross_region_inference_profile_id_is_refused_for_converse" {
  command = plan

  variables {
    runtime_answer_model_id      = "us.amazon.nova-lite-v1:0"
    runtime_answer_model_version = "course-v1"
  }

  expect_failures = [var.runtime_answer_model_id]
}

run "a_global_inference_profile_id_is_refused_for_converse" {
  command = plan

  variables {
    runtime_answer_model_id      = "global.amazon.nova-lite-v1:0"
    runtime_answer_model_version = "course-v1"
  }

  expect_failures = [var.runtime_answer_model_id]
}

run "an_inference_profile_id_cannot_join_the_approval_list" {
  command = plan

  variables {
    runtime_bedrock_model_ids = ["us.amazon.nova-lite-v1:0"]
  }

  expect_failures = [var.runtime_bedrock_model_ids]
}
