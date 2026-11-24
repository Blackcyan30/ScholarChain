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
  description = "Optional release approval list of exact regional Bedrock models. Task roles allow only their configured models."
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
  description = "Exact regional Titan V2 embedding model shared by the query and worker."
  type        = string
  default     = null

  validation {
    condition     = var.runtime_embedding_model_id == null || var.runtime_embedding_model_id == "amazon.titan-embed-text-v2:0"
    error_message = "Use the regional amazon.titan-embed-text-v2:0 embedding model."
  }
}

variable "runtime_answer_model_id" {
  description = "Exact regional Bedrock foundation model ID for query synthesis."
  type        = string
  default     = null

  validation {
    condition     = var.runtime_answer_model_id == null || can(regex("^[a-z0-9][a-z0-9.-]{1,158}:[0-9]+$", var.runtime_answer_model_id))
    error_message = "Use a regional versioned Bedrock foundation model ID."
  }
}

variable "runtime_answer_model_version" {
  description = "Approved synthesis model version recorded with query evidence."
  type        = string
  default     = null

  validation {
    condition     = var.runtime_answer_model_version == null || can(regex("^[A-Za-z0-9][A-Za-z0-9._@:-]{0,127}$", var.runtime_answer_model_version))
    error_message = "Use a valid synthesis model version label."
  }
}

variable "runtime_neptune_connection" {
  description = "Writer endpoint and cluster resource ID read from the verified course foundation. Retain these pins after scaling the runtime to zero."
  type = object({
    endpoint            = string
    cluster_resource_id = string
  })
  default = null

  validation {
    condition = var.runtime_neptune_connection == null || try(
      can(regex("^[a-z0-9-]+\\.cluster-[a-z0-9]+\\.${var.region}\\.neptune\\.amazonaws\\.com$", var.runtime_neptune_connection.endpoint)) &&
      can(regex("^cluster-[A-Z0-9]{10,64}$", var.runtime_neptune_connection.cluster_resource_id)), false,
    )
    error_message = "Pin the regional Neptune writer DNS name and its cluster resource ID."
  }
}

variable "runtime_graph_views" {
  description = "Approved graph publication metadata and year windows keyed by tenant. Use the verified Spark load manifest SHA-256."
  type = map(object({
    workflow_run_id = string
    run_id          = string
    snapshot_id     = string
    metric_version  = string
    year_from       = number
    year_to         = number
    manifest_sha256 = string
    additional_windows = optional(list(object({
      year_from = number
      year_to   = number
    })), [])
  }))
  default  = {}
  nullable = false

  validation {
    condition = length(var.runtime_graph_views) <= 32 && alltrue([
      for tenant, view in var.runtime_graph_views : try(
        can(regex("^[A-Za-z0-9][A-Za-z0-9._@:-]{0,127}$", tenant)) &&
        can(regex("^[a-z0-9][a-z0-9-]{0,47}$", view.workflow_run_id)) &&
        can(regex("^run:[0-9a-f]{32}$", view.run_id)) &&
        can(regex("^snapshot:[a-z0-9]+(-[a-z0-9]+)*:[A-Za-z0-9][A-Za-z0-9._-]*$", view.snapshot_id)) &&
        can(regex("^[A-Za-z0-9][A-Za-z0-9._@:-]{0,127}$", view.metric_version)) &&
        can(regex("^[0-9a-f]{64}$", view.manifest_sha256)) &&
        length(view.additional_windows) <= 63 &&
        length(distinct(concat(
          ["${view.year_from}-${view.year_to}"],
          [for window in view.additional_windows : "${window.year_from}-${window.year_to}"]
        ))) == length(view.additional_windows) + 1 &&
        alltrue([for window in concat([{ year_from = view.year_from, year_to = view.year_to }], view.additional_windows) :
          window.year_from >= 1000 && window.year_to <= 9999 &&
          window.year_from <= window.year_to && floor(window.year_from) == window.year_from &&
          floor(window.year_to) == window.year_to
        ]), false,
      )
    ])
    error_message = "Supply pinned Spark graph views with valid IDs, a bare SHA-256, and unique ordered year windows."
  }
}
