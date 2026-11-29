package scholarchain.services.runtime

import java.time.Duration
import scholarchain.rag.runtime.*
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient

/** Builds the answer adapter the binding selects. Nova Lite through Converse is the default. */
private[runtime] object AnswerModels:
  private val ConverseTimeout = Duration.ofSeconds(4)
  // Luna reasons before it answers; the first approved live smoke may tune this. It stays below
  // the 15 s synchronous deadline so a late reply is never billed and then answered with a 504.
  private[runtime] val MantleTimeout = Duration.ofSeconds(12)
  private val MantleConnectTimeout = Duration.ofSeconds(2)

  def create(
      region: Region,
      binding: ServiceBinding.Query,
      own: [A <: AutoCloseable] => A => A
  ): AnswerModel =
    val label = s"${binding.model}/${binding.version}"
    binding.provider match
      case AnswerProvider.BedrockConverse =>
        val bedrock = own(
          BedrockRuntimeClient
            .builder()
            .region(region)
            .overrideConfiguration(ProductionRuntime.sdkSettings(4000))
            .build()
        )
        new BedrockAnswerModel(bedrock, BedrockAnswerConfig(binding.model, label, ConverseTimeout))
      case AnswerProvider.BedrockMantle =>
        val credentials = own(DefaultCredentialsProvider.builder().build())
        new MantleAnswerModel(
          JdkMantleTransport.default(MantleConnectTimeout),
          MantleAuth.sigV4(credentials, region.id),
          MantleAnswerConfig(
            binding.model,
            label,
            MantleEndpoint.forRegion(region.id),
            MantleTimeout,
            binding.maxInFlight,
            tokenParameter = binding.mantle.tokenParameter,
            reasoningEffort = binding.mantle.reasoningEffort
          )
        )
