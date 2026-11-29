HARNESS: claude-code
MODEL: claude-sonnet-5-5 (Sonnet), per work order P14-FALLBACK-RAG-R1

Addendum to `20261129T104500Z-rag-engineer-P14-FALLBACK-RAG-wiring.md`.
It replaces only the IAM resource note under "infra-engineer must add", item 1.

## IAM for the query task role (review finding 6)

- Action: `bedrock-mantle:CreateInference`.
- Resource: `"*"`, narrowed by `Condition: StringEquals { "bedrock-mantle:Model":
  "openai.gpt-5.6-luna" }`.
  This replaces the earlier `arn:aws:bedrock-mantle:us-east-2:<account-id>:project/*`.
- The condition key `bedrock-mantle:Model` is listed for `CreateInference`, `CountTokens`
  and `CreateFineTuningJob`, so the model is the scoping axis, not the project:
  https://docs.aws.amazon.com/service-authorization/latest/reference/list_bedrock-mantle.html
- Doc discrepancy to settle at the live smoke:
  that reference table lists `project*` as the required resource type of `CreateInference`,
  and the managed policies use `arn:aws:bedrock-mantle:*:*:project/*`:
  https://docs.aws.amazon.com/aws-managed-policy/latest/reference/AmazonBedrockMantleInferenceAccess.html
  I found no AWS page that shows `"Resource": "*"` for this action.
  If `"*"` is denied at the first approved smoke, use
  `arn:aws:bedrock-mantle:us-east-2:<account-id>:project/*` with the same `Model` condition.
- Unchanged: `bedrock-mantle:CallWithBearerToken` on `"*"` and `secretsmanager:GetSecretValue`
  only for `api-key` auth; the existing `bedrock:InvokeModel` statement is not reused.

## Other wiring changes from R1

- `MantleAnswerConfig.reasoningEffort` now defaults to `Some("low")`.
  `SCHOLARCHAIN_MANTLE_REASONING_EFFORT` may still override it; `none` is now accepted.
  An absent env var means the adapter default `low`, no longer "field omitted".
- A new typed failure `MantleFailure.Truncated` (finish reason `length`) surfaces as
  `QueryIssue.Unavailable("Mantle synthesis output was cut off by the completion token limit")`.
