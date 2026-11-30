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
  description = "Explicit course release counts at the start of the approved window; each stays within its scaling bounds."
  type        = map(number)
  default     = {}

  validation {
    condition = alltrue([
      for component, count in var.runtime_desired_counts :
      contains(var.runtime_components, component) && count == floor(count) && count >= 0 && count <= 4
    ])
    error_message = "Set each selected runtime component to a whole number of tasks from zero to four."
  }
}

variable "runtime_scaling_bounds" {
  description = "Optional per-component task bounds that override the defaults of query 1-3, graph 1-2, worker 0-2 and evidence 0-1. They apply only while the component has a nonzero desired count inside the stop-timed window; otherwise both bounds render as zero."
  type = map(object({
    min_capacity = number
    max_capacity = number
  }))
  default  = {}
  nullable = false

  validation {
    condition = alltrue([
      for component, bounds in var.runtime_scaling_bounds :
      contains(["query", "evidence", "graph", "worker"], component) &&
      bounds.min_capacity == floor(bounds.min_capacity) && bounds.max_capacity == floor(bounds.max_capacity) &&
      bounds.min_capacity >= 0 && bounds.min_capacity <= bounds.max_capacity && bounds.max_capacity <= 4
    ])
    error_message = "Bound only query, evidence, graph and worker with whole numbers where 0 <= min_capacity <= max_capacity <= 4."
  }
}

variable "runtime_worker_embedding_rpm" {
  description = "Optional Titan embedding requests per minute for each worker task (SCHOLARCHAIN_EMBEDDING_RPM). Unset, the worker binary paces at its default of 50. At least 4, because each Titan call has a 17 s deadline and below 4 rpm the paced gap between calls (60 / rpm s) outlasts it. The 60 rpm Titan V2 quota is account-wide and cannot be raised, so while the worker can run tasks its max_capacity times this rate must stay at most 55, which leaves 5 rpm for the query path."
  type        = number
  default     = null

  validation {
    condition = var.runtime_worker_embedding_rpm == null || try(
      var.runtime_worker_embedding_rpm == floor(var.runtime_worker_embedding_rpm) &&
      var.runtime_worker_embedding_rpm >= 4 && var.runtime_worker_embedding_rpm <= 60, false
    )
    error_message = "Pace each worker at a whole number of embedding requests per minute from 4 to 60; below 4 the gap between calls outlasts the 17 s Titan call deadline."
  }
}

variable "runtime_graph_replay_scope" {
  description = "Replay scope of the query service's startup graph export replay (P15-T49; rag P15-T47-R1): full replays the whole export (paths need it), metrics-only replays the runtime metrics alone as a fallback. Reaches only the query task, as SCHOLARCHAIN_GRAPH_REPLAY_SCOPE (the service treats an absent value as full)."
  type        = string
  default     = "full"
  nullable    = false

  validation {
    condition     = contains(["full", "metrics-only"], var.runtime_graph_replay_scope)
    error_message = "Set the query graph replay scope to full or metrics-only."
  }
}

variable "runtime_worker_embedding_regions" {
  description = "Optional ordered list of Regions the ingestion worker embeds in with Titan V2 (P15-T32, human-approved multi-Region embedding; all data stays in var.region). It reaches the worker as SCHOLARCHAIN_EMBEDDING_REGIONS (comma-separated, storage P15-T31 contract) and must start with var.region, the primary. runtime_worker_embedding_rpm (SCHOLARCHAIN_EMBEDDING_RPM) is the per-task rate in every listed Region. Each Region has its own 60 rpm Titan V2 quota that cannot be raised, and the worker's max_capacity times that rate must stay at most 55 in each Region. The list alone drives the worker's InvokeModel ARNs, so adding a Region the organization SCP allows is a tfvars change. Unset, the worker embeds only in var.region."
  type        = list(string)
  default     = null

  validation {
    condition = var.runtime_worker_embedding_regions == null || try(
      length(var.runtime_worker_embedding_regions) >= 1 &&
      var.runtime_worker_embedding_regions[0] == var.region &&
      length(distinct(var.runtime_worker_embedding_regions)) == length(var.runtime_worker_embedding_regions) &&
      alltrue([for region in var.runtime_worker_embedding_regions : can(regex("^[a-z]{2}(-gov)?-[a-z]+-[1-9]$", region))]),
      false
    )
    error_message = "List distinct AWS Region codes for worker embedding, starting with var.region (the primary), such as [\"us-east-2\", \"us-east-1\", \"us-west-2\"]."
  }
}

variable "runtime_cpu_target_percent" {
  description = "Average CPU percentage that the query and graph services track."
  type        = number
  default     = 60

  validation {
    condition     = var.runtime_cpu_target_percent >= 20 && var.runtime_cpu_target_percent <= 90
    error_message = "Track an average CPU percentage from 20 to 90."
  }
}

variable "runtime_worker_backlog_target" {
  description = "Visible embedding messages per running worker task that the backlog policy tracks."
  type        = number
  default     = 100

  validation {
    condition     = var.runtime_worker_backlog_target >= 1 && var.runtime_worker_backlog_target <= 10000
    error_message = "Track between 1 and 10000 visible messages per running worker task."
  }
}

variable "runtime_worker_backlog_counts_in_flight" {
  description = "Also count in-flight (not visible) embedding messages in the backlog per running worker task. This delays scale-in and keeps the last task while it holds a shard, but target tracking can still stop one of two busy tasks. Off keeps the visible-only metric."
  type        = bool
  default     = false
  nullable    = false
}

variable "runtime_scale_out_cooldown_seconds" {
  description = "Seconds after a scale-out activity before another scale-out may start."
  type        = number
  default     = 60

  validation {
    condition     = var.runtime_scale_out_cooldown_seconds >= 30 && var.runtime_scale_out_cooldown_seconds <= 3600
    error_message = "Use a scale-out cooldown from 30 to 3600 seconds."
  }
}

variable "runtime_scale_in_cooldown_seconds" {
  description = "Seconds after a scale-in activity before another scale-in may start; target tracking also waits for its own evaluation window."
  type        = number
  default     = 120

  validation {
    condition     = var.runtime_scale_in_cooldown_seconds >= 60 && var.runtime_scale_in_cooldown_seconds <= 3600
    error_message = "Use a scale-in cooldown from 60 to 3600 seconds so scale-in stays observable."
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
      for id in var.runtime_bedrock_model_ids :
      can(regex("^[a-z0-9][a-z0-9.-]+:[0-9]+$", id)) && !can(regex(local.bedrock_profile_prefix, id))
    ])
    error_message = "Supply up to four regional foundation model IDs with exact versions, not inference profile IDs."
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

variable "runtime_answer_provider" {
  description = "Synthesis provider of the query service. bedrock-converse (Nova, the default) uses bedrock:InvokeModel; bedrock-mantle serves openai.gpt-5.6-luna through bedrock-mantle:CreateInference."
  type        = string
  default     = "bedrock-converse"
  nullable    = false

  validation {
    condition     = contains(["bedrock-converse", "bedrock-mantle"], var.runtime_answer_provider)
    error_message = "Use the synthesis provider bedrock-converse or bedrock-mantle."
  }
}

variable "runtime_answer_model_id" {
  description = "Exact Bedrock model ID for query synthesis: a versioned regional foundation model for bedrock-converse, or openai.gpt-5.6-luna (no version suffix) for bedrock-mantle."
  type        = string
  default     = null

  validation {
    condition = var.runtime_answer_model_id == null || (
      var.runtime_answer_provider == "bedrock-mantle" ?
      var.runtime_answer_model_id == "openai.gpt-5.6-luna" :
      can(regex("^[a-z0-9][a-z0-9.-]{1,158}:[0-9]+$", var.runtime_answer_model_id)) &&
      !can(regex(local.bedrock_profile_prefix, var.runtime_answer_model_id))
    )
    error_message = "Use a regional versioned Bedrock foundation model ID such as amazon.nova-lite-v1:0 (the task role grants only foundation-model ARNs in this Region, never a us. or global. inference profile), or openai.gpt-5.6-luna only with the bedrock-mantle provider."
  }

  validation {
    condition     = var.runtime_answer_provider != "bedrock-mantle" || var.runtime_answer_model_id != null
    error_message = "The bedrock-mantle provider needs runtime_answer_model_id set to openai.gpt-5.6-luna, because its IAM grant is bounded by that exact model."
  }
}

variable "runtime_mantle_token_parameter" {
  description = "Optional output-token request field for bedrock-mantle. Leave null for the service default (max_completion_tokens)."
  type        = string
  default     = null

  validation {
    condition = var.runtime_mantle_token_parameter == null || (
      var.runtime_answer_provider == "bedrock-mantle" &&
      contains(["max_completion_tokens", "max_tokens"], coalesce(var.runtime_mantle_token_parameter, "max_tokens"))
    )
    error_message = "Set max_completion_tokens or max_tokens only with the bedrock-mantle provider."
  }
}

variable "runtime_mantle_reasoning_effort" {
  description = "Optional reasoning effort for bedrock-mantle (minimal, low, medium or high). Leave null for the model default."
  type        = string
  default     = null

  validation {
    condition = var.runtime_mantle_reasoning_effort == null || (
      var.runtime_answer_provider == "bedrock-mantle" &&
      contains(["minimal", "low", "medium", "high"], coalesce(var.runtime_mantle_reasoning_effort, "high"))
    )
    error_message = "Set the reasoning effort to minimal, low, medium or high only with the bedrock-mantle provider."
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

locals {
  # Cross-Region inference profile IDs start with a geography (us., global. and so on). The task
  # roles grant only arn:aws:bedrock:<region>::foundation-model/<id>, which never covers a
  # profile, so a profile ID is refused at plan time instead of denied at the first answer.
  bedrock_profile_prefix = "^(us|us-gov|eu|apac|au|ca|jp|global)[.]"
}
