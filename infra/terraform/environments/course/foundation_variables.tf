variable "region" {
  description = "Region approved for all ScholarChain course resources."
  type        = string
  default     = "us-east-2"

  validation {
    condition     = var.region == "us-east-2"
    error_message = "ScholarChain course infrastructure uses us-east-2."
  }
}

variable "aws_account_id" {
  description = "Explicit AWS account guard for provider operations."
  type        = string

  validation {
    condition     = can(regex("^[0-9]{12}$", var.aws_account_id))
    error_message = "The AWS account ID must contain exactly twelve digits."
  }
}

variable "environment" {
  description = "Short environment name for resources and state isolation."
  type        = string
  default     = "course"

  validation {
    condition     = can(regex("^[a-z][a-z0-9-]{0,15}$", var.environment))
    error_message = "Use a lowercase environment name of 1 to 16 characters."
  }
}

variable "owner" {
  description = "Non-secret project owner label used for resource inventory."
  type        = string

  validation {
    condition     = can(regex("^[A-Za-z0-9][A-Za-z0-9_.-]{0,63}$", var.owner))
    error_message = "The owner tag must be a 1 to 64 character team or project label."
  }
}

variable "expiration_date" {
  description = "UTC expiration date for course-resource review and the optional budget."
  type        = string

  validation {
    condition = can(regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$", var.expiration_date)) && can(
      formatdate("YYYY-MM-DD", "${var.expiration_date}T00:00:00Z")
    )
    error_message = "The expiration date must be a valid date in YYYY-MM-DD format."
  }
}

variable "ephemeral" {
  description = "Use short-lived course-resource retention settings."
  type        = bool
  default     = true

  validation {
    condition     = !var.ephemeral || var.environment == "course"
    error_message = "Ephemeral retention is available only in the course environment."
  }
}

variable "course_cleanup_enabled" {
  description = "Explicitly opt an ephemeral course environment into cleanup mode."
  type        = bool
  default     = false

  validation {
    condition     = !var.course_cleanup_enabled || (var.ephemeral && var.environment == "course")
    error_message = "Cleanup mode requires an ephemeral course environment."
  }
}

variable "course_window_retirement_enabled" {
  description = "Enable a separately approved ephemeral course retirement window."
  type        = bool
  default     = false
  nullable    = false

  validation {
    condition = !var.course_window_retirement_enabled || (
      var.ephemeral && var.environment == "course" && !var.course_cleanup_enabled
    )
    error_message = "Automatic window retirement requires an ephemeral course and human cleanup disabled."
  }
}

variable "course_window_admission" {
  description = "Allow exactly one named workflow execution to begin before this UTC deadline."
  type = object({
    run_id    = string
    launch_by = string
  })
  default = null

  validation {
    condition = var.course_window_admission == null ? true : (
      var.course_window_retirement_enabled &&
      can(regex("^[a-z0-9][a-z0-9-]{0,47}$", var.course_window_admission.run_id)) &&
      can(regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z$", var.course_window_admission.launch_by)) &&
      can(timecmp(var.course_window_admission.launch_by, var.course_window_admission.launch_by))
    )
    error_message = "Provide one exact run ID and valid launch-by UTC timestamp only for an approved retirement window."
  }
}

variable "course_retire_nat" {
  description = "Retire the course NAT, EIP and private egress routes while retaining public network wiring."
  type        = bool
  default     = false
  nullable    = false

  validation {
    condition = !var.course_retire_nat || (
      var.enable_private_egress && (var.course_cleanup_enabled || var.course_window_retirement_enabled)
    )
    error_message = "Retire configured NAT only in approved course cleanup or an approved retirement window."
  }
}

variable "course_unlock_neptune_deletion" {
  description = "Allow Neptune deletion only after separate human-approved preparation."
  type        = bool
  default     = false
  nullable    = false

  validation {
    condition     = !var.course_unlock_neptune_deletion || (var.course_cleanup_enabled && var.enable_neptune)
    error_message = "Human Neptune preparation requires configured Neptune and approved course cleanup."
  }
}

variable "course_window_neptune_deletion_waiver" {
  description = "Opt into a pre-approved Neptune deletion-protection waiver for the approved retirement window."
  type        = bool
  default     = false
  nullable    = false

  validation {
    condition = !var.course_window_neptune_deletion_waiver || (
      var.course_window_retirement_enabled && var.enable_neptune && var.course_window_admission != null
    )
    error_message = "The Neptune waiver requires configured Neptune and an exact approved run window."
  }
}

variable "course_retire_neptune" {
  description = "Retire the Neptune writer and cluster, retaining the encrypted final snapshot and network groups."
  type        = bool
  default     = false
  nullable    = false

  validation {
    condition = !var.course_retire_neptune || (
      var.enable_neptune && (var.course_unlock_neptune_deletion || var.course_window_neptune_deletion_waiver)
    )
    error_message = "Neptune retirement requires a separate unlock or the approved window waiver."
  }
}

variable "budget_notification_email" {
  description = "Optional AWS Budgets notification contact for a dedicated course account."
  type        = string
  default     = null

  validation {
    condition = var.budget_notification_email == null ? true : can(
      regex("^[^@[:space:]]+@[^@[:space:]]+\\.[^@[:space:]]+$", var.budget_notification_email)
    )
    error_message = "Use a valid budget notification email address."
  }
}

variable "availability_zones" {
  description = "Exactly two distinct Availability Zones in us-east-2."
  type        = set(string)
  default     = ["us-east-2a", "us-east-2b"]

  validation {
    condition = length(var.availability_zones) == 2 && alltrue([
      for zone in var.availability_zones : can(regex("^us-east-2[a-z]$", zone))
    ])
    error_message = "Select exactly two us-east-2 Availability Zones."
  }
}

variable "enable_private_egress" {
  description = "Enable one paid NAT gateway for private application HTTPS egress."
  type        = bool
  default     = false
}

variable "enable_public_ingress" {
  description = "Enable public subnets and the HTTPS ingress security-group chain."
  type        = bool
  default     = false

  validation {
    condition     = !var.enable_public_ingress || length(var.ingress_ipv4_cidrs) > 0
    error_message = "Public ingress requires explicit approved IPv4 CIDRs."
  }
}

variable "ingress_ipv4_cidrs" {
  description = "Canonical IPv4 source networks approved for HTTPS ingress."
  type        = set(string)
  default     = []

  validation {
    condition = length(var.ingress_ipv4_cidrs) <= 16 && alltrue([
      for cidr in var.ingress_ipv4_cidrs : try(
        can(cidrnetmask(cidr)) && tonumber(split("/", cidr)[1]) > 0 &&
        split("/", cidr)[0] == cidrhost(cidr, 0), false
      )
    ])
    error_message = "Supply at most 16 canonical IPv4 CIDRs, each narrower than /0."
  }
}

variable "service_port" {
  description = "Container HTTP port reachable from the HTTPS ingress security group."
  type        = number
  default     = 8080

  validation {
    condition     = floor(var.service_port) == var.service_port && var.service_port >= 1024 && var.service_port <= 65535
    error_message = "The container port must be an integer between 1024 and 65535."
  }
}
