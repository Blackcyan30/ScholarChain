variable "runtime_image_git_sha" {
  description = "Immutable ECR Git SHA tag of the reviewed runtime image."
  type        = string
  default     = null

  validation {
    condition     = var.runtime_image_git_sha == null || can(regex("^[0-9a-f]{40}$", var.runtime_image_git_sha))
    error_message = "Use a full lowercase Git SHA."
  }
}

variable "runtime_image_digest" {
  description = "Approved ECR image digest; supplying the digest enables task definitions."
  type        = string
  default     = null

  validation {
    condition     = var.runtime_image_digest == null || can(regex("^sha256:[0-9a-f]{64}$", var.runtime_image_digest))
    error_message = "Use an immutable sha256 image digest."
  }
}

variable "runtime_components" {
  description = "Independently deployable components implemented by the approved image."
  type        = set(string)
  default     = ["query", "evidence", "graph"]

  validation {
    condition     = length(setsubtract(var.runtime_components, ["query", "evidence", "graph", "worker"])) == 0
    error_message = "Select only query, evidence, graph, and worker components."
  }
}

variable "runtime_desired_counts" {
  description = "Explicit course release counts; each selected service is limited to one task."
  type        = map(number)
  default     = {}

  validation {
    condition = alltrue([
      for component, count in var.runtime_desired_counts : contains(var.runtime_components, component) && contains([0, 1], count)
    ])
    error_message = "Set each selected runtime component to zero or one task."
  }
}

variable "runtime_stop_at" {
  description = "UTC end of the approved course runtime window (YYYY-MM-DDThh:mm:ssZ)."
  type        = string
  default     = null

  validation {
    condition = var.runtime_stop_at == null || (
      can(regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z$", var.runtime_stop_at)) &&
      can(timeadd(var.runtime_stop_at, "0s"))
    )
    error_message = "Provide an RFC3339 timestamp in UTC, without fractional seconds."
  }
}

variable "runtime_api_secret_arn" {
  description = "Existing regional Secrets Manager ARN containing the approved API configuration."
  type        = string
  default     = null

  validation {
    condition = var.runtime_api_secret_arn == null || can(regex(
      "^arn:aws:secretsmanager:${var.region}:${var.aws_account_id}:secret:[A-Za-z0-9/_+=.@-]+$",
      var.runtime_api_secret_arn,
    ))
    error_message = "Provide only a Secrets Manager ARN in this account and region."
  }
}

variable "runtime_ingress_certificate_arn" {
  description = "Existing regional ACM certificate ARN for approved HTTPS ingress."
  type        = string
  default     = null

  validation {
    condition = var.runtime_ingress_certificate_arn == null || can(regex(
      "^arn:aws:acm:${var.region}:${var.aws_account_id}:certificate/[0-9a-f-]{36}$",
      var.runtime_ingress_certificate_arn,
    ))
    error_message = "Provide only an ACM certificate ARN in this account and region."
  }
}

variable "runtime_bedrock_model_ids" {
  description = "Explicit regional Bedrock foundation model IDs allowed for query synthesis and embeddings."
  type        = set(string)
  default     = []

  validation {
    condition = length(var.runtime_bedrock_model_ids) <= 4 && alltrue([
      for id in var.runtime_bedrock_model_ids : can(regex("^[a-z0-9][a-z0-9.-]+:[0-9]+$", id))
    ])
    error_message = "Supply up to four regional foundation model IDs with exact versions."
  }
}

variable "runtime_embedding_model_id" {
  description = "Exact regional embedding model ID approved for the worker."
  type        = string
  default     = null

  validation {
    condition     = var.runtime_embedding_model_id == null || can(regex("^[a-z0-9][a-z0-9.-]+:[0-9]+$", var.runtime_embedding_model_id))
    error_message = "Supply one regional versioned foundation model ID."
  }
}
