# Service limits

Region: Ohio, `us-east-2`, for every resource.
Budget: $25 for the whole course, a hard cap.
This file records limits that the repository states.
Account quotas and Region availability are live facts: each is a TODO until the
read-only checks in the [Phase 14 handoff][preflight] have an approved output.

## Limits set by the implementation

| Limit | Value | Source |
| --- | --- | --- |
| Enriched EMR workflow, Step Functions execution | 57 minutes | [handoff, launch and scaling limits][lim] |
| Spark step | 10 minutes | same |
| EMR enriched route | 1 On-Demand primary, 1 On-Demand core, 2 fixed executors | same |
| ECS tasks per service | 0 or 1, no load-driven scaling yet | same |
| Idempotency-Key length | 128 characters | [services MODULE.md](../modules/services/MODULE.md#public-api) |
| Embedding model | `amazon.titan-embed-text-v2:0`, dimensions 256, 512 or 1024 | [rationale](configuration-rationale.md) |
| Bounded DBLP input of the `hadoop-j09` launcher | 12,587 bytes | [handoff, dataset and export limits][lim2] |
| Pinned DBLP source | 1,116,142,729 compressed bytes | same |

## Account quotas and Region availability

| Item | Check | Result |
| --- | --- | --- |
| EC2 vCPU quotas for EMR | `service-quotas get-service-quota` for `L-1216C47A` and `L-34B43A08` | TODO(P14 or P15 preflight record) |
| EMR quotas | `service-quotas list-service-quotas --service-code elasticmapreduce` | TODO(same) |
| Neptune, S3 Vectors, Bedrock model access in `us-east-2` | read-only calls named in the handoff | TODO(same) |

The commands are written in the [handoff][preflight] with `SC_PREFLIGHT_PROFILE`; they
were not replayed here because they need AWS credentials.

[preflight]: agent-runs/phase-14/offline-handoff.md#read-only-preflight-after-confirmation
[lim]: agent-runs/phase-14/offline-handoff.md#launch-and-scaling-limits
[lim2]: agent-runs/phase-14/offline-handoff.md#dataset-and-export-limits
