# Course cleanup core integration

`scripts/lib/course_cleanup.py` accepts data and returns a gate decision.
Import it in the future human-only dispatcher.
Failure raises `CleanupError`, a `ValueError` subclass.

1. Authenticate the account with the explicitly approved profile and find the
   reviewed release commit to make `CleanupTarget(account, commit)`.
   `course` and `us-east-2` are fixed in this gate.
2. Decode the saved plan and call `planned_deletions(plan, target)` to get a sorted
   tuple of `ResourceIdentity(address, physical_id)` records for review.
   The plan must have cleanup enabled as a literal boolean and list only permitted
   course deletes, managed no-ops and data reads.
3. Build `CleanupInventory(account, protected, resources)` from a full independent
   inventory of managed resources plus the external protected identities.
   `ProtectedResources` carries archive bucket and key ARN, backend bucket and
   state object key, and its KMS key ARN if the backend uses a customer-managed key.
   Resolve the backend identity from the approved backend config and independently
   confirm that the state object, archive bucket and keys are present.
4. Verify the archive manifest SHA-256 and its files before constructing
   `ArchiveAcceptance(target, bucket, key_arn, manifest_sha256, dashboards)`.
   Each `DashboardEvidence(name, definition_sha256, screenshot_sha256)` represents
   two verified objects belonging to a single named dashboard.
   The approval binds the archive receipt as well as the actual saved plan bytes,
   deletion list and before inventory.
5. Use `deletion_digest`, `inventory_digest` and `archive_digest` to show the exact
   digests for the human gate.
   Construct `CleanupApproval` only from authenticated human-gate fields on `main`.
   Supply the decoded plan, `target`, `plan_sha256`, `approval`, `reviewed_deletions`,
   `before`, the expected `protected` identities and `archive` as keyword arguments
   to `authorize_cleanup`.
   It returns an immutable `AuthorizedCleanup` with the exact approved deletion
   tuple and before snapshot.
6. Pin the saved plan file through the final identity check and invocation.
   After the separately approved human operation, collect the independent after
   inventory and call `verify_after(authorized, after)`.
   Document the reason for each retained identity from the returned tuple and
   archive the raw inventory and any service-side effects with the operation receipt.

The backend and archive controls, KMS, S3, DynamoDB and S3 Vectors remain outside the
permitted deletion set.
The scoped Terraform targets include the course NAT, runtime resources, dashboards
and Neptune resources.
Automatic EMR termination and ECS scale-to-zero are prior, separate run operations.
The dispatcher must verify the launch fence and drained runtime before deletion.
No broad Terraform destroy should pass this candidate review.
Neptune's deletion protection must have been disabled in a separately approved step
before its deletion plan can pass.
The configured final snapshot remains required and should appear as retained evidence
with its storage cost in the operation receipt.

Plan document shape and physical IDs were checked against the pinned upstream code.
[Terraform plan JSON][plan-json] · [AWS Terraform provider v6.73.0][provider]

[plan-json]:
 https://github.com/hashicorp/terraform/blob/v1.17.2/internal/command/jsonplan/plan.go
[provider]: https://github.com/hashicorp/terraform-provider-aws/tree/v6.73.0
