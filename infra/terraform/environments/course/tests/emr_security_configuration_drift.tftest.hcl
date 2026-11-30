# P14-T16: plan B was refused (`Plan: 1 to add, 2 to change, 1 to destroy.`) because EMR stores
# the security configuration with `CACertificateSecretARN` in place of the `SecretTags` Terraform
# sends, and `configuration` forces replacement. The configuration ignores that rewrite and is
# replaced only when the intent record (the SHA-256 of the intended JSON) changes.
# A replace plans `configuration` from the intended JSON; an ignored diff keeps the stored value.
# https://developer.hashicorp.com/terraform/language/meta-arguments/lifecycle
mock_provider "aws" {
  mock_resource "aws_iam_role" {
    defaults = { arn = "arn:aws:iam::111122223333:role/course-fixture" }
  }

  mock_resource "aws_iam_policy" {
    defaults = { arn = "arn:aws:iam::111122223333:policy/course-fixture" }
  }

  mock_resource "aws_cloudwatch_log_group" {
    defaults = { arn = "arn:aws:logs:us-east-2:111122223333:log-group:course-fixture" }
  }

  mock_resource "aws_kms_key" {
    defaults = {
      arn    = "arn:aws:kms:us-east-2:111122223333:key/22222222-2222-2222-2222-222222222222"
      key_id = "22222222-2222-2222-2222-222222222222"
    }
  }
}

variables {
  aws_account_id                     = "111122223333"
  evidence_archive_operator_role_arn = "arn:aws:iam::111122223333:role/managed/OperatorFixture"
  owner                              = "offline-fixture"
  expiration_date                    = "2027-01-01"
  enable_private_egress              = true
  # Live plans know the key ARN, because the course key is already in state. A fixed ARN gives
  # the same known value here, so a planned replace shows the intended JSON instead of unknown.
  bounded_pipeline = {
    mode            = "spark-j09"
    revision        = "cccccccccccccccccccccccccccccccccccccccc"
    snapshot_label  = "sample"
    ebs_kms_key_arn = "arn:aws:kms:us-east-2:111122223333:key/22222222-2222-2222-2222-222222222222"
    spark = {
      jar                      = "sparkAnalytics-0.1.0-SNAPSHOT.jar"
      jar_checksum_sha256      = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee="
      hadoop_run_id            = "hadoop-before"
      hadoop_j09_run_id        = "run:ffffffffffffffffffffffffffffffff"
      publication_index_sha256 = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      j09_manifest_sha256      = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
      input_inventory_sha256   = "dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"
      start_year               = 1989
      end_year                 = 2026
    }
  }
}

# (a) The state as plan B found it (written before P14-T16): the live shape that
# `aws emr describe-security-configuration` printed for scholarchain-course-bounded-v1, and no
# intent record.
run "seed_the_state_emr_returned_before_the_fix" {
  module {
    source = "./tests/fixtures/emr_security_configuration_state"
  }
  state_key = "emr_rewritten"

  variables {
    name = "scholarchain-course-bounded-v1"
    configuration = jsonencode({
      EncryptionConfiguration = {
        EnableAtRestEncryption    = true
        EnableInTransitEncryption = true
        InTransitEncryptionConfiguration = {
          TLSCertificateConfiguration = {
            CertificateProviderType = "EMR"
            CACertificateSecretARN  = "arn:aws:secretsmanager:us-east-2:111122223333:secret:emr-ca-certificate-fixture-AbCdEf"
          }
        }
        AtRestEncryptionConfiguration = {
          S3EncryptionConfiguration = { EncryptionMode = "SSE-S3" }
          LocalDiskEncryptionConfiguration = {
            EnableEbsEncryption       = true
            EncryptionKeyProviderType = "AwsKms"
            AwsKmsKey                 = "arn:aws:kms:us-east-2:111122223333:key/22222222-2222-2222-2222-222222222222"
          }
        }
      }
      InstanceMetadataServiceConfiguration = {
        HttpPutResponseHopLimit               = 1
        MinimumInstanceMetadataServiceVersion = 2
      }
    })
  }
}

run "the_first_plan_after_the_fix_keeps_the_live_configuration" {
  command   = plan
  state_key = "emr_rewritten"

  # A replace would plan the intended JSON (with SecretTags); keeping the stored value proves
  # neither an update nor a replace is planned.
  assert {
    condition     = aws_emr_security_configuration.bounded[0].configuration == run.seed_the_state_emr_returned_before_the_fix.configuration
    error_message = "EMR's CACertificateSecretARN rewrite must not plan a replace of the security configuration."
  }

  assert {
    condition     = aws_emr_security_configuration.bounded[0].name == "scholarchain-course-bounded-v1"
    error_message = "The name in state must match, or the name alone forces a replace."
  }

  # The intent is the SHA-256 of the full intended JSON, so the IMDS hop limit is inside it.
  assert {
    condition = (
      length(terraform_data.emr_security_configuration_intent) == 1 &&
      terraform_data.emr_security_configuration_intent[0].input == sha256(local.pipeline_security_configuration_json) &&
      jsondecode(local.pipeline_security_configuration_json).InstanceMetadataServiceConfiguration.HttpPutResponseHopLimit == 1 &&
      jsondecode(local.pipeline_security_configuration_json).EncryptionConfiguration.InTransitEncryptionConfiguration.TLSCertificateConfiguration.CertificateProviderType == "EMR"
    )
    error_message = "The intent record holds sha256 of the intended configuration JSON."
  }
}

run "the_first_apply_after_the_fix_only_adds_the_intent_record" {
  state_key = "emr_rewritten"

  assert {
    condition     = aws_emr_security_configuration.bounded[0].configuration == run.seed_the_state_emr_returned_before_the_fix.configuration
    error_message = "The first apply after the fix must keep the live security configuration."
  }

  assert {
    condition     = terraform_data.emr_security_configuration_intent[0].input == sha256(local.pipeline_security_configuration_json)
    error_message = "The first apply records the intent."
  }
}

run "every_later_plan_keeps_the_live_configuration" {
  command   = plan
  state_key = "emr_rewritten"

  assert {
    condition     = aws_emr_security_configuration.bounded[0].configuration == run.seed_the_state_emr_returned_before_the_fix.configuration
    error_message = "With the intent unchanged, later plans (C, NAT-off) must not replace the security configuration."
  }
}

# (b1) A revision that sent hop limit 2 recorded the hash of that JSON; the current JSON (hop
# limit 1) has another hash, so the intent record updates and the configuration is replaced.
run "seed_the_state_of_a_revision_with_hop_limit_2" {
  module {
    source = "./tests/fixtures/emr_security_configuration_state"
  }
  state_key = "emr_hop_limit_change"

  variables {
    name          = "scholarchain-course-bounded-v1"
    configuration = run.seed_the_state_emr_returned_before_the_fix.configuration
    intent_input = sha256(jsonencode(merge(
      jsondecode(run.seed_the_state_emr_returned_before_the_fix.configuration),
      { InstanceMetadataServiceConfiguration = { HttpPutResponseHopLimit = 2, MinimumInstanceMetadataServiceVersion = 2 } },
    )))
  }
}

run "a_hop_limit_change_replaces_the_configuration" {
  command   = plan
  state_key = "emr_hop_limit_change"

  assert {
    condition = (
      aws_emr_security_configuration.bounded[0].configuration == local.pipeline_security_configuration_json &&
      jsondecode(aws_emr_security_configuration.bounded[0].configuration).InstanceMetadataServiceConfiguration.HttpPutResponseHopLimit == 1
    )
    error_message = "A change to the intended JSON (here the hop limit) must replace the security configuration."
  }
}

# (b2) The same through the real module: after an apply, a change of the secret tags (Owner)
# replaces the configuration instead of being hidden by ignore_changes.
run "apply_the_intended_configuration" {
  state_key = "emr_tag_change"

  assert {
    condition     = aws_emr_security_configuration.bounded[0].configuration == local.pipeline_security_configuration_json
    error_message = "A new security configuration is created from the intended JSON."
  }
}

run "a_secret_tag_change_replaces_the_configuration" {
  command   = plan
  state_key = "emr_tag_change"

  variables {
    owner = "offline-fixture-next"
  }

  assert {
    condition = contains(
      jsondecode(aws_emr_security_configuration.bounded[0].configuration).EncryptionConfiguration.InTransitEncryptionConfiguration.TLSCertificateConfiguration.SecretTags,
      { Key = "Owner", Value = "offline-fixture-next" },
    )
    error_message = "A change to the intended JSON (here a secret tag) must replace the security configuration."
  }
}
