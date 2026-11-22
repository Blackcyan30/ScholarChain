# P08-G3 Bedrock adapter API

`BedrockEmbeddingConfig` provides model ID, revision, dimensions, input byte limit,
maximum attempts and backoff bounds.
Its defaults select `amazon.titan-embed-text-v2:0`, revision `v2`, 1024 dimensions,
8192 input bytes, three attempts and backoff from 100 to 1000 milliseconds.
Titan V2 permits dimensions 256, 512 and 1024.
The API permits explicit overrides for those settings.

`BedrockTitanEmbedder.create(builder, config)` accepts an AWS SDK runtime client
builder with caller-provided region, credentials and transport configuration.
It forces one SDK attempt per invocation so the adapter's configured attempt bound
is not multiplied by the SDK retry strategy.
It retries only throttling with bounded exponential delay.
Its `modelVersion` is `modelId@revision#dimensions`, and `embed` returns a vector.
The input must be nonempty NFC, valid Unicode and within the configured byte limit.
The Titan V2 50,000-character cap is also checked.
Bedrock validates the 8192-token limit; the adapter does not estimate token counts.
Responses must contain exactly the configured number of finite floats.

AWS references:

- https://docs.aws.amazon.com/bedrock/latest/userguide/model-parameters-titan-embed-text.html
- https://docs.aws.amazon.com/bedrock/latest/userguide/titan-embedding-models.html
- https://docs.aws.amazon.com/bedrock/latest/userguide/troubleshooting-api-error-codes.html

The caller must manage the SDK client's lifetime and configure timeouts on its builder.
No Bedrock invocation has run against AWS.
