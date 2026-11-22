package scholarchain.core.config

/** Typed ScholarChain configuration, schema version 1. Every value comes from a versioned file or
  * the environment (see [[ConfigLoader]]); none has a default in code.
  */
final case class ScholarChainConfig(
    configVersion: Int,
    application: ApplicationConfig,
    storage: StorageConfig,
    neptune: NeptuneConfig,
    s3Vectors: S3VectorsConfig,
    entityResolution: EntityResolutionConfig,
    graph: GraphConfig,
    retrieval: RetrievalConfig,
    models: ModelsConfig,
    operations: OperationsConfig
)

final case class ApplicationConfig(environment: String, region: String)

final case class StorageConfig(
    rawBucket: String,
    curatedBucket: String,
    graphBucket: String,
    ragBucket: String
)

final case class NeptuneConfig(endpoint: String, port: Int, queryTimeoutMs: Long)

final case class VectorIndexesConfig(
    researchers: String,
    communities: String,
    abstracts: String,
    paths: String,
    topicInstitutions: String
)

final case class S3VectorsConfig(vectorBucket: String, indexes: VectorIndexesConfig)

/** Score bands: below rejectThreshold REJECTED, at or above acceptThreshold ACCEPTED, inside
  * [llmBandMin, llmBandMax) eligible for LLM adjudication. Constraint: 0 <= rejectThreshold <=
  * llmBandMin <= llmBandMax <= acceptThreshold <= 1.
  */
final case class EntityResolutionConfig(
    policyVersion: String,
    acceptThreshold: Double,
    rejectThreshold: Double,
    llmBandMin: Double,
    llmBandMax: Double
)

/** Bridge-measure parameters: the algorithm name, its sample size (for example source vertices of
  * sampled betweenness) and its random seed.
  */
final case class BridgeConfig(algorithm: String, sampleSize: Int, randomSeed: Long)

/** The graph window [windowStartYear, windowEndYear] (inclusive) and graph policy version. */
final case class GraphConfig(
    policyVersion: String,
    windowStartYear: Int,
    windowEndYear: Int,
    bridge: BridgeConfig
)

final case class RetrievalConfig(
    graphLimit: Int,
    vectorLimit: Int,
    contextTokenBudget: Int,
    maxPathDepth: Int,
    fusionPolicyVersion: String
)

final case class ModelsConfig(
    embeddingModel: String,
    synthesisModel: String,
    verificationModel: String
)

final case class OperationsConfig(
    synchronousDeadlineMs: Long,
    maxWorkflowRetries: Int,
    maxConcurrentLlmCalls: Int
)
