# Test-only stand-in for the course root module's state (P14-T16). The state sits under a shared
# `state_key`, so a later run of the course root module plans against it. It holds the EMR
# security configuration at the same address and, when `intent_input` is set, the intent record.
# The real configuration cannot be seeded through an override, because overrides set computed
# attributes only and `configuration` is a required argument.
terraform {
  required_providers {
    aws = {
      source = "hashicorp/aws"
    }
  }
}

variable "name" {
  type = string
}

# The configuration as EMR returns it from DescribeSecurityConfiguration, not as Terraform sent it.
variable "configuration" {
  type = string
}

# null: state written before P14-T16, with no intent record yet.
variable "intent_input" {
  type    = string
  default = null
}

resource "aws_emr_security_configuration" "bounded" {
  count = 1

  name          = var.name
  configuration = var.configuration
}

resource "terraform_data" "emr_security_configuration_intent" {
  count = var.intent_input == null ? 0 : 1

  input = var.intent_input
}

output "configuration" {
  value = aws_emr_security_configuration.bounded[0].configuration
}
