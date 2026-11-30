# P14-T13: the S2 apply failed with CreateSecurityConfiguration 400 ("MinimumInstanceMetadataServiceVersion
# and HttpPutResponseHopLimit is required"). Plan cannot catch server-side validation, so this test
# renders the configuration and checks every field against the EMR security configuration JSON
# reference: https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-create-security-configuration.html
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
  bounded_pipeline = {
    mode           = "spark-j09"
    revision       = "cccccccccccccccccccccccccccccccccccccccc"
    snapshot_label = "sample"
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

run "the_security_configuration_carries_every_field_the_emr_reference_requires" {
  command = apply

  # IMDS: once the block is present, both fields are required; version 1 or 2, hop limit 1 to 64.
  assert {
    condition = (
      sort(keys(jsondecode(aws_emr_security_configuration.bounded[0].configuration).InstanceMetadataServiceConfiguration)) ==
      tolist(["HttpPutResponseHopLimit", "MinimumInstanceMetadataServiceVersion"]) &&
      jsondecode(aws_emr_security_configuration.bounded[0].configuration).InstanceMetadataServiceConfiguration.MinimumInstanceMetadataServiceVersion == 2 &&
      jsondecode(aws_emr_security_configuration.bounded[0].configuration).InstanceMetadataServiceConfiguration.HttpPutResponseHopLimit == 1
    )
    error_message = "IMDS needs MinimumInstanceMetadataServiceVersion 2 and HttpPutResponseHopLimit 1 (the EMR default), both required."
  }

  # Only documented top-level blocks; no authentication or authorization block (Kerberos would
  # need cluster Kerberos attributes, EMRFS role mappings and Lake Formation are not used).
  assert {
    condition = (
      sort(keys(jsondecode(aws_emr_security_configuration.bounded[0].configuration))) ==
      tolist(["EncryptionConfiguration", "InstanceMetadataServiceConfiguration"])
    )
    error_message = "Render only the encryption and IMDS blocks."
  }

  assert {
    condition = (
      sort(keys(jsondecode(aws_emr_security_configuration.bounded[0].configuration).EncryptionConfiguration)) ==
      tolist(["AtRestEncryptionConfiguration", "EnableAtRestEncryption", "EnableInTransitEncryption", "InTransitEncryptionConfiguration"]) &&
      jsondecode(aws_emr_security_configuration.bounded[0].configuration).EncryptionConfiguration.EnableAtRestEncryption == true &&
      jsondecode(aws_emr_security_configuration.bounded[0].configuration).EncryptionConfiguration.EnableInTransitEncryption == true
    )
    error_message = "Both encryption switches are booleans set to true, each with its configuration block."
  }

  # In transit: EMR-managed certificates (EMR 7.11.0 or later) take only the optional AwsKmsKey,
  # SecretTags, ValidityInDays and WildcardDnsSuffix; S3Object and CertificateProviderClass are
  # for PEM and Custom only.
  assert {
    condition = (
      sort(keys(jsondecode(aws_emr_security_configuration.bounded[0].configuration).EncryptionConfiguration.InTransitEncryptionConfiguration)) == tolist(["TLSCertificateConfiguration"]) &&
      sort(keys(jsondecode(aws_emr_security_configuration.bounded[0].configuration).EncryptionConfiguration.InTransitEncryptionConfiguration.TLSCertificateConfiguration)) ==
      tolist(["CertificateProviderType", "SecretTags"]) &&
      jsondecode(aws_emr_security_configuration.bounded[0].configuration).EncryptionConfiguration.InTransitEncryptionConfiguration.TLSCertificateConfiguration.CertificateProviderType == "EMR"
    )
    error_message = "Use EMR-managed TLS certificates with only the documented optional SecretTags."
  }

  # SecretTags are Secrets Manager tags: {Key, Value} pairs, key 1 to 128 and value 0 to 256 of
  # the allowed characters, no aws: prefix, at most 50 tags.
  assert {
    condition = (
      length(jsondecode(aws_emr_security_configuration.bounded[0].configuration).EncryptionConfiguration.InTransitEncryptionConfiguration.TLSCertificateConfiguration.SecretTags) <= 50 &&
      alltrue([
        for tag in jsondecode(aws_emr_security_configuration.bounded[0].configuration).EncryptionConfiguration.InTransitEncryptionConfiguration.TLSCertificateConfiguration.SecretTags :
        sort(keys(tag)) == tolist(["Key", "Value"]) &&
        can(regex("^[A-Za-z0-9 _.:/=+@-]{1,128}$", tag.Key)) && !startswith(lower(tag.Key), "aws:") &&
        can(regex("^[A-Za-z0-9 _.:/=+@-]{0,256}$", tag.Value))
      ])
    )
    error_message = "Every secret tag is a valid Secrets Manager tag."
  }

  # At rest: SSE-S3 needs no further S3 value; AwsKms local disk needs AwsKmsKey, and
  # EnableEbsEncryption requires AwsKms as the provider.
  assert {
    condition = (
      sort(keys(jsondecode(aws_emr_security_configuration.bounded[0].configuration).EncryptionConfiguration.AtRestEncryptionConfiguration)) ==
      tolist(["LocalDiskEncryptionConfiguration", "S3EncryptionConfiguration"]) &&
      jsondecode(aws_emr_security_configuration.bounded[0].configuration).EncryptionConfiguration.AtRestEncryptionConfiguration.S3EncryptionConfiguration == { EncryptionMode = "SSE-S3" } &&
      sort(keys(jsondecode(aws_emr_security_configuration.bounded[0].configuration).EncryptionConfiguration.AtRestEncryptionConfiguration.LocalDiskEncryptionConfiguration)) ==
      tolist(["AwsKmsKey", "EnableEbsEncryption", "EncryptionKeyProviderType"]) &&
      jsondecode(aws_emr_security_configuration.bounded[0].configuration).EncryptionConfiguration.AtRestEncryptionConfiguration.LocalDiskEncryptionConfiguration.EncryptionKeyProviderType == "AwsKms" &&
      jsondecode(aws_emr_security_configuration.bounded[0].configuration).EncryptionConfiguration.AtRestEncryptionConfiguration.LocalDiskEncryptionConfiguration.EnableEbsEncryption == true &&
      can(regex("^arn:aws:kms:us-east-2:111122223333:key/[a-f0-9-]{36}$", jsondecode(aws_emr_security_configuration.bounded[0].configuration).EncryptionConfiguration.AtRestEncryptionConfiguration.LocalDiskEncryptionConfiguration.AwsKmsKey))
    )
    error_message = "At rest: SSE-S3 for EMRFS and AwsKms local disk plus EBS encryption with a full regional key ARN."
  }

  # The workflow launches clusters with exactly this configuration name.
  assert {
    condition = (
      aws_emr_security_configuration.bounded[0].name == local.pipeline_security_configuration &&
      jsondecode(local.pipeline_states).CreateCluster.Arguments.SecurityConfiguration == aws_emr_security_configuration.bounded[0].name
    )
    error_message = "CreateCluster names the security configuration Terraform creates."
  }
}
