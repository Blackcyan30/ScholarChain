variable "pipeline_accepts_new_runs" {
  description = "Allow new bounded pipeline runs without changing the configured EMR roles."
  type        = bool
  default     = true
  nullable    = false
}

locals {
  pipeline_runs_enabled = local.pipeline_on && var.pipeline_accepts_new_runs && !var.course_cleanup_enabled
  # Each execution has its own window (Hadoop or Spark); the sample and legacy route keep theirs.
  pipeline_execution_timeout = (
    local.pipeline_spark_stage ? local.pipeline_profile.spark_execution_timeout :
    local.pipeline_four_stage ? local.pipeline_profile.hadoop_execution_timeout : 2700
  )
  pipeline_error_cleanup = [{ ErrorEquals = ["States.ALL"], Next = "TerminateFailed" }]
  # AmazonEMRServicePolicy_v2 launches only instances, volumes and launch templates that carry
  # this tag, which EMR propagates from the cluster tags (emr-managed-iam-policies.html, P14-T23).
  pipeline_launch_labels = merge(local.pipeline_labels, {
    "for-use-with-amazon-emr-managed-policies" = "true"
    }, var.course_window_admission == null ? {} : {
    ScholarChainRun = var.course_window_admission.run_id
  })
  pipeline_window_predicate = var.course_window_admission == null ? [] : [
    "and $states.input.runId = '${var.course_window_admission.run_id}'",
    "and $states.context.Execution.Name = '${var.course_window_admission.run_id}'",
    "and $toMillis($states.context.Execution.StartTime) < $toMillis('${var.course_window_admission.launch_by}')",
  ]
  pipeline_window_version_parameter = "/${local.name_prefix}/pipeline/window-version"
  pipeline_window_read_failure      = [{ ErrorEquals = ["States.ALL"], Next = "WindowAdmissionUnavailable" }]
  pipeline_window_states = var.course_window_admission == null ? "{}" : jsonencode({
    DescribeWindowExecution = {
      Type     = "Task"
      Resource = "arn:aws:states:::aws-sdk:sfn:describeExecution"
      Arguments = {
        ExecutionArn = "{% $states.context.Execution.Id %}"
        IncludedData = "METADATA_ONLY"
      }
      TimeoutSeconds = 15
      # DescribeExecution is eventually consistent for a newly started execution.
      Retry  = [{ ErrorEquals = ["Sfn.ExecutionDoesNotExistException"], IntervalSeconds = 1, MaxAttempts = 2, BackoffRate = 2 }]
      Catch  = local.pipeline_window_read_failure
      Assign = { windowExecution = "{% $states.result %}" }
      Output = "{% $states.input %}"
      Next   = "ReadWindowVersion"
    }
    ReadWindowVersion = {
      Type     = "Task"
      Resource = "arn:aws:states:::aws-sdk:ssm:getParameter"
      Arguments = {
        Name           = local.pipeline_window_version_parameter
        WithDecryption = false
      }
      TimeoutSeconds = 15
      Catch          = local.pipeline_window_read_failure
      Assign         = { approvedWindowVersion = "{% $exists($states.result.Parameter.Value) ? $states.result.Parameter.Value : '' %}" }
      Output         = "{% $states.input %}"
      Next           = "VerifyWindowVersion"
    }
    VerifyWindowVersion = {
      Type = "Choice"
      Choices = [{
        Condition = join(" ", [
          "{% $windowExecution.ExecutionArn = $states.context.Execution.Id",
          "and $windowExecution.Name = $states.context.Execution.Name",
          "and $windowExecution.StateMachineArn = '${local.pipeline_arn}'",
          "and $windowExecution.Status = 'RUNNING'",
          "and ($not($exists($windowExecution.StateMachineAliasArn)) or $type($windowExecution.StateMachineAliasArn) = 'null')",
          "and ($type($windowExecution.StateMachineVersionArn) = 'string' ? $contains($windowExecution.StateMachineVersionArn, /^${local.pipeline_arn}:[1-9][0-9]*$/) : false)",
          "and $windowExecution.StateMachineVersionArn = $approvedWindowVersion %}",
        ])
        Next = "UseRequest"
      }]
      Default = "UnapprovedWindowVersion"
    }
    WindowAdmissionUnavailable = { Type = "Fail", Error = "WindowAdmissionUnavailable" }
    UnapprovedWindowVersion    = { Type = "Fail", Error = "UnapprovedWindowVersion" }
  })
  pipeline_hadoop_args_before = local.pipeline_on && !local.pipeline_spark_stage ? [
    "--input", "s3://${aws_s3_bucket.lake["raw"].bucket}/${var.bounded_pipeline.source_key}",
    "--output-base",
  ] : []
  pipeline_hadoop_args_after = local.pipeline_on && !local.pipeline_spark_stage ? [
    "--snapshot-label", var.bounded_pipeline.snapshot_label,
    "--code-version", var.bounded_pipeline.revision,
    "--config-version", "1",
    "--config-digest", "sha256:${sha256(jsonencode(var.bounded_pipeline))}",
    "--reducers", "1", "--max-record-bytes", "1048576", "--max-split-bytes", "8388608",
  ] : []
  pipeline_spark_args = local.pipeline_spark_stage ? concat([
    "spark-submit", "--master", "yarn", "--deploy-mode", local.pipeline_profile.spark_deploy_mode,
    "--class", "scholarchain.spark.SparkExportMain",
    ], local.pipeline_profile.spark_driver_memory == null ? [] : [
    # Integrated only: the client-mode driver on the primary node and the core node's
    # ExecutorLauncher AM, both sized explicitly (emr.tf).
    "--driver-memory", local.pipeline_profile.spark_driver_memory,
    "--conf", "spark.yarn.am.memory=${local.pipeline_profile.spark_am_memory}",
    ], local.pipeline_profile.spot_tasks ? [
    "--conf", "spark.dynamicAllocation.enabled=true",
    "--conf", "spark.dynamicAllocation.minExecutors=${local.pipeline_scaling.min_executors}",
    "--conf", "spark.dynamicAllocation.initialExecutors=${local.pipeline_scaling.initial_executors}",
    "--conf", "spark.dynamicAllocation.maxExecutors=${local.pipeline_scaling.max_executors}",
    "--conf", "spark.shuffle.service.enabled=true",
    "--conf", "spark.shuffle.service.removeShuffle=true",
    "--executor-cores", "1", "--executor-memory", local.pipeline_profile.spark_executor_memory,
    ] : [
    # Fixed sizes: the run size's executor count and memory, sized to the core node (emr.tf).
    "--conf", "spark.dynamicAllocation.enabled=false",
    "--num-executors", tostring(local.pipeline_profile.spark_executors),
    "--executor-cores", "1", "--executor-memory", local.pipeline_profile.spark_executor_memory,
    ], [
    "s3://${aws_s3_bucket.lake["artifact"].bucket}/${local.pipeline_spark_jar}",
    "--j09", "s3://${aws_s3_bucket.lake["curated"].bucket}/${local.pipeline_spark_input}j09/",
    "--j09-manifest-sha256", local.pipeline_spark.j09_manifest_sha256,
    "--input-inventory", "s3://${aws_s3_bucket.lake["curated"].bucket}/${local.pipeline_spark_input}j09/_input-inventory.json",
    "--input-inventory-sha256", local.pipeline_spark.input_inventory_sha256,
    "--bucket", aws_s3_bucket.lake["graph"].bucket,
    "--start-year", tostring(local.pipeline_spark.start_year),
    "--end-year", tostring(local.pipeline_spark.end_year),
    "--partitions", tostring(local.pipeline_profile.spark_partitions),
    "--code-version", var.bounded_pipeline.revision,
    "--max-input-bytes", tostring(local.pipeline_handoff.max_bytes),
    "--max-input-objects", tostring(local.pipeline_handoff.max_objects),
    ], try(local.pipeline_spark.max_vector_documents, null) == null ? [] : [
    "--max-vector-documents", tostring(local.pipeline_spark.max_vector_documents),
  ]) : []
  pipeline_graph_launcher_args = local.pipeline_four_stage ? [
    "bash", "-c", file("${local.pipeline_script_dir}/run_bounded_hadoop_step.sh"),
    "scholarchain-bounded-hadoop",
    aws_s3_bucket.lake["artifact"].bucket, aws_s3_bucket.lake["curated"].bucket,
    var.aws_account_id, var.bounded_pipeline.revision,
    var.bounded_pipeline.hadoop_jar, var.bounded_pipeline.hadoop_graph.jar_checksum_sha256,
    var.bounded_pipeline.hadoop_graph.publisher_checksum_sha256,
    var.bounded_pipeline.hadoop_graph.ops_checksum_sha256,
    aws_s3_bucket.lake["raw"].bucket, var.bounded_pipeline.source_key,
    var.bounded_pipeline.hadoop_graph.source_sha256, var.bounded_pipeline.snapshot_label,
    tostring(local.pipeline_input_bytes), tostring(local.pipeline_input_max_bytes),
    tostring(local.pipeline_profile.min_accepted_works),
    tostring(local.pipeline_handoff.max_bytes), tostring(local.pipeline_handoff.max_objects),
    tostring(local.pipeline_profile.hadoop_run_timeout), tostring(local.pipeline_profile.publish_timeout),
  ] : []
  pipeline_verified_assets = concat(
    local.pipeline_four_stage ? [
      { bucket = "artifact", key = local.pipeline_hadoop, checksum = var.bounded_pipeline.hadoop_graph.jar_checksum_sha256, limit = 134217728 },
      { bucket = "artifact", key = local.pipeline_hadoop_script_keys[0], checksum = var.bounded_pipeline.hadoop_graph.publisher_checksum_sha256, limit = 1048576 },
      { bucket = "artifact", key = local.pipeline_hadoop_script_keys[1], checksum = var.bounded_pipeline.hadoop_graph.ops_checksum_sha256, limit = 1048576 },
    ] : [],
    local.pipeline_spark_stage ? [
      { bucket = "artifact", key = local.pipeline_spark_jar, checksum = local.pipeline_spark.jar_checksum_sha256, limit = 134217728 },
      { bucket = "curated", key = "${local.pipeline_spark_input}_PUBLICATION_SUCCESS", checksum = base64sha256("sha256:${local.pipeline_spark.publication_index_sha256}\n"), limit = 72 },
    ] : []
  )
  # Encode each binding on its own: a conditional between two different object shapes would
  # unify to map(string) and turn the numbers (years, floor, window) into strings.
  pipeline_run_binding_base = {
    mode             = try(var.bounded_pipeline.mode, null)
    revision         = try(var.bounded_pipeline.revision, null)
    snapshotLabel    = try(var.bounded_pipeline.snapshot_label, null)
    curatedBucket    = aws_s3_bucket.lake["curated"].bucket
    logBucket        = aws_s3_bucket.lake["log"].bucket
    maxInputBytes    = local.pipeline_handoff.max_bytes
    maxInputObjects  = local.pipeline_handoff.max_objects
    executionSeconds = local.pipeline_execution_timeout
  }
  pipeline_run_binding = (
    local.pipeline_four_stage ? jsonencode(merge(local.pipeline_run_binding_base, {
      sourceSha256     = var.bounded_pipeline.hadoop_graph.source_sha256
      minAcceptedWorks = local.pipeline_profile.min_accepted_works
    })) :
    local.pipeline_spark_stage ? jsonencode(merge(local.pipeline_run_binding_base, {
      graphBucket          = aws_s3_bucket.lake["graph"].bucket
      hadoopRunId          = local.pipeline_spark.hadoop_run_id
      hadoopJ09RunId       = local.pipeline_spark.hadoop_j09_run_id
      j09ManifestSha256    = local.pipeline_spark.j09_manifest_sha256
      inputInventorySha256 = local.pipeline_spark.input_inventory_sha256
      startYear            = local.pipeline_spark.start_year
      endYear              = local.pipeline_spark.end_year
      # The signed vector cap joins only when set, so an uncapped binding stays byte-identical.
      }, try(local.pipeline_spark.max_vector_documents, null) == null ? {} : {
      maxVectorDocuments = local.pipeline_spark.max_vector_documents
    })) : "null"
  )
  pipeline_terminate = {
    Type           = "Task"
    Resource       = "arn:aws:states:::elasticmapreduce:terminateCluster.sync"
    Arguments      = { ClusterId = "{% $clusterId %}" }
    TimeoutSeconds = local.pipeline_four_stage || local.pipeline_spark_stage ? 1440 : 420
    Catch          = [{ ErrorEquals = ["States.ALL"], Next = "CleanupUnconfirmed" }]
  }

  pipeline_states = local.pipeline_runs_enabled ? jsonencode(merge({
    ValidateRequest = {
      Type = "Choice"
      Choices = [{
        Condition = join(" ", concat([
          "{% $type($states.input) = 'object' and $count($keys($states.input)) = 1",
          "and $type($states.input.runId) = 'string'",
          "and $contains($string($states.input.runId), /^[a-z0-9][a-z0-9-]{0,47}$/)",
        ], local.pipeline_window_predicate, ["%}"]))
        Next = var.course_window_admission == null ? "UseRequest" : "DescribeWindowExecution"
      }]
      Default = "InvalidRequest"
    }
    InvalidRequest = { Type = "Fail", Error = "InvalidRunId" }
    UseRequest = {
      Type = "Pass"
      Assign = {
        runId        = "{% $states.input.runId %}"
        workKey      = "{% '${local.emr_pipeline_work_prefix}/' & $states.input.runId & '/hadoop/' %}"
        hadoopOutput = "{% '${local.pipeline_work_uri}' & $states.input.runId & '/hadoop/' %}"
        sparkOutput  = "{% 's3://${aws_s3_bucket.lake["graph"].bucket}/${local.emr_pipeline_work_prefix}/' & $states.input.runId & '/spark/' %}"
        sparkKey     = "{% '${local.emr_pipeline_work_prefix}/' & $states.input.runId & '/spark/' %}"
        nodePolls    = 0
      }
      Next = local.pipeline_spark_stage ? "CheckReleaseArtifacts" : "HeadBoundedInput"
    }
    InvalidInput = { Type = "Fail", Error = "ApprovedInputUnavailableOrOversize" }
    CreateCluster = {
      Type     = "Task"
      Resource = "arn:aws:states:::elasticmapreduce:createCluster"
      Arguments = merge({
        Name                  = "{% '${local.pipeline_name}-' & $runId %}"
        ReleaseLabel          = local.pipeline_release_label
        Applications          = [{ Name = local.pipeline_spark_stage ? "Spark" : "Hadoop" }]
        LogUri                = local.pipeline_log_uri
        ServiceRole           = aws_iam_role.emr_service[0].name
        JobFlowRole           = aws_iam_instance_profile.emr_ec2[0].name
        SecurityConfiguration = local.pipeline_security_configuration
        StepConcurrencyLevel  = 1
        VisibleToAllUsers     = true
        Tags                  = [for tag, value in local.pipeline_launch_labels : { Key = tag, Value = value }]
        AutoTerminationPolicy = { IdleTimeout = 300 }
        Instances = {
          Ec2SubnetId                   = local.app_subnet_ids[0]
          EmrManagedMasterSecurityGroup = aws_security_group.emr_primary.id
          EmrManagedSlaveSecurityGroup  = aws_security_group.emr_core.id
          ServiceAccessSecurityGroup    = aws_security_group.emr_service.id
          KeepJobFlowAliveWhenNoSteps   = true
          TerminationProtected          = false
          # The burst Spark profile also renders an explicit Spot TASK group that starts empty:
          # managed scaling could also create a Spot task group when needed (AWS scenario 4), but
          # the explicit empty group makes the scale-out target certain and auditable: it grows
          # this one to the 2-node cap and shrinks it back. EBS encryption and its KMS key come from the cluster-wide
          # security configuration, so the task group needs no EbsConfiguration of its own.
          InstanceGroups = concat([
            { Name = "Primary", InstanceRole = "MASTER", InstanceType = local.pipeline_instance_type, InstanceCount = 1, Market = "ON_DEMAND" },
            { Name = "Core", InstanceRole = "CORE", InstanceType = local.pipeline_instance_type, InstanceCount = 1, Market = "ON_DEMAND" },
            ], local.pipeline_spot_on ? [
            { Name = "SpotTask", InstanceRole = "TASK", InstanceType = local.pipeline_instance_type, InstanceCount = 0, Market = "SPOT" },
          ] : [])
        }
        }, local.pipeline_four_stage || local.pipeline_spark_stage ? (local.pipeline_spot_on ? {
          # Burst Spark only: one On-Demand core is the floor; at most two Spot task nodes are added
          # on demand, into the explicit SpotTask group above (RunJobFlow InstanceGroupConfig,
          # https://docs.aws.amazon.com/emr/latest/APIReference/API_InstanceGroupConfig.html).
          # Termination releases every group.
          ManagedScalingPolicy = {
            ComputeLimits = {
              UnitType                     = "Instances"
              MinimumCapacityUnits         = local.pipeline_scaling.min_units
              MaximumCapacityUnits         = local.pipeline_scaling.max_units
              MaximumCoreCapacityUnits     = local.pipeline_scaling.max_core_units
              MaximumOnDemandCapacityUnits = local.pipeline_scaling.max_on_demand_units
            }
          }
        } : {}) : {
        ManagedScalingPolicy = {
          ComputeLimits = {
            UnitType                     = "Instances"
            MinimumCapacityUnits         = 1
            MaximumCapacityUnits         = 3
            MaximumCoreCapacityUnits     = 3
            MaximumOnDemandCapacityUnits = 3
          }
        }
        }, local.pipeline_bootstrap_key == null ? {} : {
        BootstrapActions = [{
          Name = "Approved bootstrap"
          ScriptBootstrapAction = {
            Path = "s3://${aws_s3_bucket.lake["artifact"].bucket}/${local.pipeline_bootstrap_key}"
          }
        }]
      })
      TimeoutSeconds = 40
      Assign         = { clusterId = "{% $states.result.ClusterId %}" }
      Output         = "{% $states.result %}"
      Catch          = [{ ErrorEquals = ["States.ALL"], Next = "CreationUnconfirmed" }]
      Next           = "DescribeCluster"
    }
    CreationUnconfirmed = { Type = "Fail", Error = "ClusterCreationUnconfirmed" }
    DescribeCluster = {
      Type           = "Task"
      Resource       = "arn:aws:states:::aws-sdk:emr:describeCluster"
      Arguments      = { ClusterId = "{% $clusterId %}" }
      TimeoutSeconds = 15
      Catch          = local.pipeline_error_cleanup
      Next           = "CheckCluster"
    }
    CheckCluster = {
      Type = "Choice"
      Choices = [
        { Condition = "{% $states.input.Cluster.Status.State = 'WAITING' %}", Next = local.pipeline_spark_stage ? "RunSpark" : local.pipeline_four_stage ? "RunBoundedHadoop" : "ExtractDblp" },
        {
          Condition = join(" ", [
            "{% $nodePolls < 24 and $states.input.Cluster.Status.State",
            "in ['STARTING', 'BOOTSTRAPPING', 'RUNNING'] %}",
          ])
          Next = "IncrementClusterPoll"
        },
      ]
      Default = "TerminateFailed"
    }
    IncrementClusterPoll = {
      Type   = "Pass"
      Assign = { nodePolls = "{% $nodePolls + 1 %}" }
      Next   = "WaitForCluster"
    }
    WaitForCluster     = { Type = "Wait", Seconds = 15, Next = "DescribeCluster" }
    TerminateSucceeded = merge(local.pipeline_terminate, { Next = "ReportSuccess" })
    TerminateFailed    = merge(local.pipeline_terminate, { Next = "PipelineFailed" })
    PipelineFailed     = { Type = "Fail", Error = "PipelineFailedAfterTermination" }
    CleanupUnconfirmed = { Type = "Fail", Error = "ClusterTerminationUnconfirmed" }
    }, jsondecode(local.pipeline_window_states), jsondecode(local.pipeline_spark_stage ? "{}" : jsonencode({
      HeadBoundedInput = {
        Type     = "Task"
        Resource = "arn:aws:states:::aws-sdk:s3:headObject"
        Arguments = merge({
          Bucket              = aws_s3_bucket.lake["raw"].bucket
          Key                 = var.bounded_pipeline.source_key
          IfMatch             = "\"${var.bounded_pipeline.source_etag}\""
          ExpectedBucketOwner = var.aws_account_id
        }, local.pipeline_four_stage ? { ChecksumMode = "ENABLED" } : {})
        TimeoutSeconds = 20
        Catch          = [{ ErrorEquals = ["States.ALL"], Next = "InvalidInput" }]
        Next           = "CheckInputSize"
      }
      CheckInputSize = {
        Type = "Choice"
        Choices = [{
          Condition = local.pipeline_four_stage ? join(" ", concat(
            ["{% $states.input.ContentLength = ${local.pipeline_input_bytes}"],
            local.pipeline_input == null ? [] : ["and $states.input.ContentLength <= ${local.pipeline_input_max_bytes}"],
            [
              "and $states.input.ChecksumType = 'FULL_OBJECT'",
              "and $states.input.ChecksumSHA256 = '${local.pipeline_source_b64}' %}",
            ],
          )) : "{% $states.input.ContentLength > 0 and $states.input.ContentLength <= 67108864 %}"
          Next = local.pipeline_four_stage ? "CheckReleaseArtifacts" : "CreateCluster"
        }]
        Default = "InvalidInput"
      }
      })), jsondecode(local.pipeline_four_stage || local.pipeline_spark_stage ? "{}" : jsonencode({
      ExtractDblp = {
        Type     = "Task"
        Resource = "arn:aws:states:::elasticmapreduce:addStep.sync"
        Arguments = {
          ClusterId = "{% $clusterId %}"
          Step = {
            Name            = "Bounded DBLP extraction"
            ActionOnFailure = "CONTINUE"
            HadoopJarStep = {
              Jar       = "s3://${aws_s3_bucket.lake["artifact"].bucket}/${local.pipeline_hadoop}"
              MainClass = "scholarchain.hadoop.dblp.DblpExtractJob"
              Args = join(" ", [
                "{% $append($append(${jsonencode(local.pipeline_hadoop_args_before)}, $hadoopOutput),",
                "${jsonencode(local.pipeline_hadoop_args_after)}) %}",
              ])
            }
          }
        }
        TimeoutSeconds = 600
        Catch          = local.pipeline_error_cleanup
        Next           = "InspectOutput"
      }
      InspectOutput = {
        Type     = "Task"
        Resource = "arn:aws:states:::aws-sdk:s3:listObjectsV2"
        Arguments = {
          Bucket  = aws_s3_bucket.lake["curated"].bucket
          Prefix  = "{% $workKey %}"
          MaxKeys = 100
        }
        TimeoutSeconds = 20
        Catch          = local.pipeline_error_cleanup
        Next           = "CheckOutput"
      }
      CheckOutput = {
        Type = "Choice"
        Choices = [{
          Condition = "{% $count($states.input.Contents[$contains(Key, /_run-manifest[.]json$/)]) = 1 %}"
          Next      = "RecordManifest"
        }]
        Default = "TerminateFailed"
      }
      RecordManifest = {
        Type = "Pass"
        Assign = {
          manifestKey = "{% $states.input.Contents[$contains(Key, /_run-manifest[.]json$/)].Key %}"
        }
        Next = "TerminateSucceeded"
      }
      ReportSuccess = {
        Type = "Pass"
        Output = {
          runId          = "{% $runId %}"
          clusterId      = "{% $clusterId %}"
          logUri         = local.pipeline_log_uri
          evidencePrefix = "{% $hadoopOutput %}"
          manifestS3Uri  = "{% 's3://${aws_s3_bucket.lake["curated"].bucket}/' & $manifestKey %}"
        }
        End = true
      }
      })), jsondecode(local.pipeline_four_stage || local.pipeline_spark_stage ? jsonencode({
      CheckReleaseArtifacts = {
        Type = "Parallel"
        # Step Functions needs state names unique across the whole machine, Parallel branches
        # included, so each branch suffixes its four names with its asset index.
        Branches = [for index, asset in local.pipeline_verified_assets : {
          StartAt = "HeadAsset${index}"
          States = {
            "HeadAsset${index}" = {
              Type     = "Task"
              Resource = "arn:aws:states:::aws-sdk:s3:headObject"
              Arguments = {
                Bucket              = aws_s3_bucket.lake[asset.bucket].bucket
                ExpectedBucketOwner = var.aws_account_id
                Key                 = asset.key
                ChecksumMode        = "ENABLED"
              }
              TimeoutSeconds = 20
              Next           = "VerifyAsset${index}"
            }
            "VerifyAsset${index}" = {
              Type = "Choice"
              Choices = [{
                Condition = join(" ", [
                  "{% $states.input.ContentLength > 0 and $states.input.ContentLength <= ${asset.limit}",
                  "and $states.input.ChecksumType = 'FULL_OBJECT'",
                  "and $states.input.ChecksumSHA256 = '${asset.checksum}' %}",
                ])
                Next = "VerifiedAsset${index}"
              }]
              Default = "InvalidAsset${index}"
            }
            "VerifiedAsset${index}" = { Type = "Succeed" }
            "InvalidAsset${index}"  = { Type = "Fail", Error = "PinnedReleaseAssetUnavailable" }
          }
        }]
        Catch = [{ ErrorEquals = ["States.ALL"], Next = "InvalidInput" }]
        Next  = "CreateCluster"
      }
      }) : "{}"), jsondecode(local.pipeline_four_stage ? jsonencode({
      RunBoundedHadoop = {
        Type     = "Task"
        Resource = "arn:aws:states:::elasticmapreduce:addStep.sync"
        Arguments = {
          ClusterId = "{% $clusterId %}"
          Step = {
            Name            = "Bounded DBLP J01 J07 J08 J09"
            ActionOnFailure = "CONTINUE"
            HadoopJarStep = {
              Jar  = "command-runner.jar"
              Args = "{% $append(${jsonencode(local.pipeline_graph_launcher_args)}, $runId) %}"
            }
          }
        }
        TimeoutSeconds = local.pipeline_profile.hadoop_step_timeout
        Catch          = local.pipeline_error_cleanup
        Next           = "HeadPublicationSeal"
      }
      HeadPublicationSeal = {
        Type     = "Task"
        Resource = "arn:aws:states:::aws-sdk:s3:headObject"
        Arguments = {
          Bucket              = aws_s3_bucket.lake["curated"].bucket
          ExpectedBucketOwner = var.aws_account_id
          Key                 = "{% $workKey & '_PUBLICATION_SUCCESS' %}"
        }
        TimeoutSeconds = 20
        Catch          = local.pipeline_error_cleanup
        Next           = "CheckPublicationSeal"
      }
      CheckPublicationSeal = {
        Type = "Choice"
        Choices = [{
          Condition = "{% $states.input.ContentLength = 72 %}"
          Next      = "TerminateSucceeded"
        }]
        Default = "TerminateFailed"
      }
      ReportSuccess = {
        Type = "Pass"
        Output = {
          mode                 = "hadoop-j09"
          releaseLabel         = "emr-7.14.0"
          codeVersion          = var.bounded_pipeline.revision
          datasetSnapshot      = var.bounded_pipeline.snapshot_label
          runId                = "{% $runId %}"
          clusterId            = "{% $clusterId %}"
          logUri               = "{% '${local.pipeline_log_uri}' & $clusterId & '/' %}"
          evidencePrefix       = "{% $hadoopOutput %}"
          manifestS3Uri        = "{% $hadoopOutput & 'j09/_run-manifest.json' %}"
          publicationSealS3Uri = "{% $hadoopOutput & '_PUBLICATION_SUCCESS' %}"
        }
        End = true
      }
      }) : "{}"), jsondecode(local.pipeline_spark_stage ? jsonencode({
      RunSpark = {
        Type     = "Task"
        Resource = "arn:aws:states:::elasticmapreduce:addStep.sync"
        Arguments = {
          ClusterId = "{% $clusterId %}"
          Step = {
            Name            = "Approved bounded Spark analytics"
            ActionOnFailure = "CONTINUE"
            HadoopJarStep = {
              Jar = "command-runner.jar"
              Args = join(" ", [
                "{% $append(${jsonencode(local.pipeline_spark_args)},",
                "['--output-root', 'hdfs:///tmp/scholarchain/spark/' & $runId,",
                "'--publish-root', $sparkOutput]) %}",
              ])
            }
          }
        }
        TimeoutSeconds = local.pipeline_profile.spark_step_timeout
        Catch          = local.pipeline_error_cleanup
        Next           = "ListSparkExports"
      }
      ListSparkExports = {
        Type     = "Task"
        Resource = "arn:aws:states:::aws-sdk:s3:listObjectsV2"
        Arguments = {
          Bucket              = aws_s3_bucket.lake["graph"].bucket
          ExpectedBucketOwner = var.aws_account_id
          Prefix              = "{% $sparkKey %}"
          Delimiter           = "/"
          MaxKeys             = 2
        }
        TimeoutSeconds = 20
        Catch          = local.pipeline_error_cleanup
        Next           = "CheckSparkExport"
      }
      CheckSparkExport = {
        Type = "Choice"
        Choices = [{
          Condition = join(" ", [
            "{% $states.input.IsTruncated = false and $states.input.KeyCount = 1",
            "and $count($states.input.CommonPrefixes) = 1",
            "and $contains($substringAfter($states.input.CommonPrefixes[0].Prefix, $sparkKey), /^run_id=[a-f0-9]{32}[/]$/) %}",
          ])
          Next = "RecordSparkExport"
        }]
        Default = "TerminateFailed"
      }
      RecordSparkExport = {
        Type = "Pass"
        Assign = {
          exportKey = "{% $states.input.CommonPrefixes[0].Prefix & 'window=${try(local.pipeline_spark.start_year, 0)}-${try(local.pipeline_spark.end_year, 0)}/' %}"
        }
        Next = "HeadSparkSeal"
      }
      HeadSparkSeal = {
        Type     = "Task"
        Resource = "arn:aws:states:::aws-sdk:s3:headObject"
        Arguments = {
          Bucket              = aws_s3_bucket.lake["graph"].bucket
          ExpectedBucketOwner = var.aws_account_id
          Key                 = "{% $exportKey & '_SUCCESS' %}"
        }
        TimeoutSeconds = 20
        Catch          = local.pipeline_error_cleanup
        Next           = "CheckSparkSeal"
      }
      CheckSparkSeal = {
        Type = "Choice"
        Choices = [{
          Condition = "{% $states.input.ContentLength = 72 %}"
          Next      = "TerminateSucceeded"
        }]
        Default = "TerminateFailed"
      }
      ReportSuccess = {
        Type = "Pass"
        Output = {
          mode                 = "spark-j09"
          releaseLabel         = local.pipeline_release_label
          codeVersion          = var.bounded_pipeline.revision
          datasetSnapshot      = var.bounded_pipeline.snapshot_label
          runId                = "{% $runId %}"
          clusterId            = "{% $clusterId %}"
          logUri               = "{% '${local.pipeline_log_uri}' & $clusterId & '/' %}"
          evidencePrefix       = "{% 's3://${aws_s3_bucket.lake["graph"].bucket}/' & $exportKey %}"
          manifestS3Uri        = "{% 's3://${aws_s3_bucket.lake["graph"].bucket}/' & $exportKey & '_run-manifest.json' %}"
          publicationSealS3Uri = "{% 's3://${aws_s3_bucket.lake["graph"].bucket}/' & $exportKey & '_SUCCESS' %}"
        }
        End = true
      }
    }) : "{}"))) : jsonencode({
    PipelineDisabled = {
      Type = "Fail"
      Error = (
        var.course_cleanup_enabled ? "CourseCleanupMode" :
        local.pipeline_on ? "PipelineStartsDisabled" : "NoApprovedPipelineConfiguration"
      )
    }
  })
}

resource "aws_sfn_state_machine" "bounded" {
  name     = local.pipeline_name
  role_arn = aws_iam_role.pipeline.arn
  type     = "STANDARD"
  publish  = local.pipeline_on
  definition = jsonencode({
    Comment        = "Bounded ScholarChain EMR workflow pinned by its reviewed Terraform plan."
    QueryLanguage  = "JSONata"
    StartAt        = local.pipeline_runs_enabled ? "ValidateRequest" : "PipelineDisabled"
    States         = jsondecode(local.pipeline_states)
    TimeoutSeconds = local.pipeline_execution_timeout
  })

  logging_configuration {
    log_destination        = "${aws_cloudwatch_log_group.pipeline.arn}:*"
    include_execution_data = false
    level                  = "ERROR"
  }

  lifecycle {
    precondition {
      condition     = !local.pipeline_on || !var.course_cleanup_enabled || !var.pipeline_accepts_new_runs
      error_message = "Disable new pipeline runs before enabling human course cleanup."
    }

    precondition {
      condition     = !local.pipeline_runs_enabled || (var.enable_private_egress && var.ephemeral)
      error_message = "Bounded course runs require explicit ephemeral mode and private egress."
    }

    precondition {
      condition = !local.pipeline_runs_enabled || !var.course_window_retirement_enabled || try(
        timecmp(var.course_window_admission.launch_by, plantimestamp()) > 0 &&
        timecmp(var.course_window_admission.launch_by, timeadd(plantimestamp(), "8h")) <= 0, false
      )
      error_message = "Windowed pipeline launches require one approved run and a launch deadline in the next eight hours."
    }
  }

  depends_on = [
    aws_iam_role_policy.pipeline_logs,
    aws_iam_role_policy.pipeline_emr,
    aws_iam_role_policy.emr_bootstrap,
    aws_iam_role_policy.emr_ec2_pass,
    aws_iam_role_policy.emr_storage_key,
    # CreateCluster names it through a local (so key retirement leaves the definition unchanged),
    # which carries no implicit dependency.
    aws_emr_security_configuration.bounded,
    aws_iam_role_policy_attachment.emr_service,
    aws_iam_role_policy_attachment.emr_ec2,
    aws_s3_bucket_policy.lake_tls["raw"],
    aws_s3_bucket_policy.lake_tls["artifact"],
    aws_s3_bucket_policy.lake_tls["curated"],
    aws_s3_bucket_policy.lake_tls["graph"],
  ]
}

# Terraform publishes the version after configuring the guard. The guard refers only
# to the fixed parameter name, so the value depends on the version in one direction.
resource "aws_ssm_parameter" "pipeline_window_version" {
  count = var.course_window_admission != null && local.pipeline_on ? 1 : 0

  name            = local.pipeline_window_version_parameter
  description     = "Course window's admitted immutable Step Functions version ARN."
  type            = "String"
  tier            = "Standard"
  allowed_pattern = "^${local.pipeline_arn}:[1-9][0-9]*$"
  insecure_value  = aws_sfn_state_machine.bounded.state_machine_version_arn
}

output "pipeline_state_machine_arn" {
  value = aws_sfn_state_machine.bounded.arn
}

output "pipeline_state_machine_version_arn" {
  value = aws_sfn_state_machine.bounded.state_machine_version_arn
}

output "pipeline_run_binding" {
  description = "Approved publication scope for the independent operator readback."
  value       = local.pipeline_run_binding
}
