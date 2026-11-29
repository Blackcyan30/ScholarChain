# P14-FALLBACK-SVC: what infra-engineer must add

Query task only (SCHOLARCHAIN_COMPONENT=query).
Nova Lite stays the default; none of the mantle items is needed unless the switch is on.

## Environment variables (query task)

- `SCHOLARCHAIN_ANSWER_PROVIDER=bedrock-mantle` (absent or empty means `bedrock-converse`).
- `SCHOLARCHAIN_ANSWER_MODEL=openai.gpt-5.6-luna` (no `:N` suffix for mantle).
- `SCHOLARCHAIN_ANSWER_MODEL_VERSION=<pinned label>` (existing key).
- Optional: `SCHOLARCHAIN_MANTLE_AUTH=sigv4` (the only accepted value),
  `SCHOLARCHAIN_MANTLE_TOKEN_PARAMETER=max_completion_tokens|max_tokens`,
  `SCHOLARCHAIN_MANTLE_REASONING_EFFORT=minimal|low|medium|high`.
- Keep `SCHOLARCHAIN_LLM_MAX_TOKENS` low: mantle quota counts requested output tokens.

## IAM (query task role)

- `bedrock-mantle:CreateInference` on
  `arn:aws:bedrock-mantle:us-east-2:<account>:project/*`.
- The existing `bedrock:InvokeModel` statement does not cover mantle.
- `api-key` auth is not wired (it needs a Secrets Manager SDK dependency from
  build-engineer), so no `CallWithBearerToken` or secret grant is needed.

## Terraform

- `runtime_answer_model_id` and `runtime_bedrock_model_ids` validate `^...:[0-9]+$` and
  reject `openai.gpt-5.6-luna`; relax them or add a mantle variable.
- Egress: HTTPS from the query task to `bedrock-mantle.us-east-2.api.aws`.
- Cost sign-off per AGENTS.md; Luna is $0.22 per 1M input and $1.32 per 1M output tokens.

## Metrics (observability.tf)

- Services print CloudWatch EMF lines to stdout (namespace `ScholarChain`, dimension
  `Environment`), the same way the Neptune interceptor does:
  `ApiErrors` (5xx, Count), `ApiClientErrors` (typed 4xx, Count), `VectorWrites`,
  `VectorRejected`, `VectorRetries` (Count) and `VectorQueryDurationMs` (Milliseconds).
- The `query-errors` alarm uses statistic `Maximum` with threshold 5, but each emission
  has value 1, so it can never fire. Change it to `Sum`.
- No extra IAM is needed for EMF; the awslogs driver ships stdout.
