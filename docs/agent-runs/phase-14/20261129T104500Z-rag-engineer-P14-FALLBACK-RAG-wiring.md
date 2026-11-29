# P14-FALLBACK-RAG wiring list

Companion to `20261129T104500Z-rag-engineer-P14-FALLBACK-RAG.md`.
Nothing in `modules/services` or `infra` was edited.

## Verified facts (AWS docs, read 2026-11-29)

- Model card: https://docs.aws.amazon.com/bedrock/latest/userguide/model-card-openai-gpt-56-luna.html
  - Model ID on bedrock-mantle: `openai.gpt-5.6-luna` (no `:N` suffix).
  - Base URL: `https://bedrock-mantle.{region}.api.aws/openai/v1`, so us-east-2 is
    `https://bedrock-mantle.us-east-2.api.aws/openai/v1`.
  - Both Responses and Chat Completions are supported on bedrock-mantle.
    Path is `/openai/v1/chat/completions` (not `/v1`).
  - Luna is in-Region on bedrock-mantle in us-east-2.
- Chat Completions page:
  https://docs.aws.amazon.com/bedrock/latest/userguide/inference-chat-completions.html
  - bedrock-mantle accepts a Bedrock API key (`Authorization: Bearer`) or AWS credentials.
  - A wrong path prefix is rejected with `model ... isn't supported on this route`.
- Endpoints page: https://docs.aws.amazon.com/bedrock/latest/userguide/endpoints.html
  - SigV4 and API keys both work on bedrock-mantle.
  - IAM action for inference is `bedrock-mantle:CreateInference`.
- SigV4 signing name `bedrock-mantle` plus the endpoint Region:
  https://docs.aws.amazon.com/bedrock/latest/userguide/bedrock-managed-agents-openai-security.html
  (stated for the same endpoint family; not repeated on the Chat Completions page).
- IAM resource type `project`: `arn:${Partition}:bedrock-mantle:${Region}:${Account}:project/${ResourceId}`
  https://docs.aws.amazon.com/service-authorization/latest/reference/list_bedrock-mantle.html
  Managed policy `AmazonBedrockMantleInferenceAccess` grants `bedrock-mantle:CreateInference`,
  `Get*`, `List*` on `arn:aws:bedrock-mantle:*:*:project/*` plus
  `bedrock-mantle:CallWithBearerToken` on `*`:
  https://docs.aws.amazon.com/aws-managed-policy/latest/reference/AmazonBedrockMantleInferenceAccess.html
- Throttling: mantle has token quotas only (no RPM), the input check includes the requested
  max tokens, and 429 means not admitted:
  https://docs.aws.amazon.com/bedrock/latest/userguide/scaling-throughput-best-practices.html

## rag API added (package `scholarchain.rag.runtime`)

- `AnswerProvider` with `BedrockConverse` (default, wire `bedrock-converse`) and
  `BedrockMantle` (wire `bedrock-mantle`); `AnswerProvider.parse(Option[String])`.
- `MantleAnswerModel(transport: MantleTransport, auth: MantleAuth, config: MantleAnswerConfig)`
  implements `AnswerModel`.
- `MantleAnswerConfig(modelId, modelVersion, endpoint, timeout, maxInFlight = 1,
  maxResponseBytes = 262144, tokenParameter = MaxCompletionTokens, reasoningEffort = None)`.
  `MantleAnswerConfig.LunaModelId = "openai.gpt-5.6-luna"`.
- `MantleEndpoint.forRegion(region)` (validates the Region string).
- `JdkMantleTransport.default(connectTimeout)` (JDK `HttpClient`, no redirects).
- `MantleAuth.sigV4(credentialsProvider, region)` and `MantleAuth.bearer(() => apiKey)`.

## service-engineer must wire

Composition point: `ProductionRuntime.bindQuery` (the `BedrockAnswerModel` block) and the
`case "query"` branch of `ServiceConfig` / `ServiceBinding.Query`.

1. New optional key `SCHOLARCHAIN_ANSWER_PROVIDER`.
   Absent or empty selects `bedrock-converse` (Nova Lite path, unchanged).
   Parse with `AnswerProvider.parse`; an unknown value is `InvalidModelConfig`.
   Add `provider: AnswerProvider` to `ServiceBinding.Query`.
2. `SCHOLARCHAIN_ANSWER_MODEL` for Luna is `openai.gpt-5.6-luna`.
   The current `modelPattern` is `[a-z0-9][a-z0-9.-]{1,158}:[0-9]+` and will reject it.
   Validate per provider: keep the pattern for Converse, accept
   `[a-z0-9][a-z0-9._-]{1,127}` for Mantle.
3. Reuse `SCHOLARCHAIN_ANSWER_MODEL_VERSION`, `SCHOLARCHAIN_LLM_MAX_TOKENS` and
   `SCHOLARCHAIN_LLM_MAX_INFLIGHT`.
   Pass the model version as `s"${binding.model}/${binding.version}"`, as for Nova, so the
   audit `answer` model version names the model and version.
   Pass `maxInFlight` to `MantleAnswerConfig.maxInFlight` (same value as the service gate).
4. New optional keys, only read when the provider is `bedrock-mantle`:
   - `SCHOLARCHAIN_MANTLE_AUTH`: `sigv4` (default) or `api-key`.
   - `SCHOLARCHAIN_MANTLE_API_KEY_SECRET`: Secrets Manager id, required only for `api-key`;
     the secret value is read at runtime, never from an env var, never logged.
   - `SCHOLARCHAIN_MANTLE_TOKEN_PARAMETER`: `max_completion_tokens` (default) or `max_tokens`.
   - `SCHOLARCHAIN_MANTLE_REASONING_EFFORT`: optional `minimal|low|medium|high`.
   - Timeout: Nova uses 4 s; the adapter allows up to 30 s.
     Luna reasons before answering, so choose the timeout (and whether to set
     `reasoningEffort=low`) after the first approved live smoke.
5. In the Mantle branch build:
   `new MantleAnswerModel(JdkMantleTransport.default(connectTimeout),
   MantleAuth.sigV4(DefaultCredentialsProvider.create(), region.id) or MantleAuth.bearer(...),
   MantleAnswerConfig(binding.model, versionLabel, MantleEndpoint.forRegion(region.id),
   timeout, binding.maxInFlight, tokenParameter = ..., reasoningEffort = ...))`.
   Skip the `BedrockRuntimeClient` for answers in that branch; the Titan embedder client is
   separate and unchanged.
6. Do not make the Titan embedder a startup or readiness requirement.
   With a throttled or zero-quota embedder a graph query still answers (tests below);
   only semantic-only mode needs embeddings.
7. Keep `semantic = None` (or an embedder that fails) valid for graph queries;
   nothing else in the workflow needs the embedding client.

## infra-engineer must add

1. Task role policy for the `query` component (not the worker):
   - Action `bedrock-mantle:CreateInference`.
   - Resource `arn:aws:bedrock-mantle:us-east-2:<account-id>:project/*`
     (inference authorizes on the Mantle project; the default project is used when no
     project is named, so scope to the account's default project ARN once it is known).
   - Only for `api-key` auth: `bedrock-mantle:CallWithBearerToken` on `*` is required by
     the managed policy for bearer tokens.
     Plus `secretsmanager:GetSecretValue` on the one key secret.
2. Environment variables on the query task:
   `SCHOLARCHAIN_ANSWER_PROVIDER=bedrock-mantle`,
   `SCHOLARCHAIN_ANSWER_MODEL=openai.gpt-5.6-luna`,
   `SCHOLARCHAIN_ANSWER_MODEL_VERSION=<pinned label>`,
   `SCHOLARCHAIN_MANTLE_AUTH=sigv4`.
   Optional `SCHOLARCHAIN_MANTLE_TOKEN_PARAMETER`, `SCHOLARCHAIN_MANTLE_REASONING_EFFORT`.
3. `runtime_answer_model_id` and `runtime_bedrock_model_ids` validate against
   `^[a-z0-9][a-z0-9.-]+:[0-9]+$`, which rejects `openai.gpt-5.6-luna`.
   Relax or add a separate mantle variable; the existing `bedrock:InvokeModel` statement on
   `foundation-model/<id>` does not grant mantle inference and must not be reused for it.
4. Egress: the query task needs HTTPS egress to `bedrock-mantle.us-east-2.api.aws`.
   Check whether a VPC endpoint for bedrock-mantle exists or the task has NAT/public egress.
5. Cost and quota: sign-off needed per AGENTS.md; mantle quota is token-based
   (input plus requested max tokens), so keep `SCHOLARCHAIN_LLM_MAX_TOKENS` low.
   Luna short-context in-Region price: $0.22 per 1M input, $1.32 per 1M output tokens.
