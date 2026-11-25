# Private Neptune loader Terraform binding

## Release inputs

Leave `runtime_neptune_loader` null to omit the task, roles, logging and CSV freeze.
After the approved Spark publication exists, set the loader to a tenant already in
`runtime_graph_views` and supply its independently verified publication index digest.
The task derives the export root and load manifest digest from that signed view.

```hcl
runtime_neptune_loader = {
  tenant                   = "<approved tenant>"
  publication_index_sha256 = "<bare lowercase SHA-256 from the Spark receipt>"
}
```

Keep the exact approved course admission run ID equal to the view's workflow run ID.
The course must use private egress, the signed Neptune retirement waiver, and a
future UTC launch deadline at most eight hours after planning.
Pin the runtime Git SHA and immutable image digest alongside the verified writer DNS
and physical Neptune cluster resource ID.
The separate application policy expires at the same instant as the launch lease.
The associated Neptune service role reads CSV files, while the task reads proofs
and CSV files and records one exact DynamoDB submission key.

## Deployment sequence

1. Finish the approved Spark run and verify its receipt and publication hashes.
2. Review the Terraform plan that binds the task and freezes only the verified
   `replay/neptune/` prefix against writes and deletes.
   Apply this change through the normal signed release path after verifying readback.
3. Review and sign a fresh saved retirement plan before starting the loader.
   The preceding state change invalidates any retirement plan saved before the freeze.
   Keep window protection in force during the transition and keep the exact pins.
4. Use the separately approved launcher to read `neptune_loader_launch` and verify
   the current time, signed releases, physical AWS bindings and available budget.
   Launch exactly one task by its revision ARN, using the listed private subnets,
   loader security group and `assignPublicIp=DISABLED`.
   Preserve the provided image, task role and execution role on every advance.
5. After a pending response, repeat the same signed advance within the caller's
   bounded lease.
   Leave ambiguous submissions held for reconciliation.
   Before archive and retirement, verify task termination and record the native
   load result, signed pins and any failure evidence.

The descriptor includes the lease deadline, task and cluster ARNs, exact roles,
immutable image URI, release revision, publication inputs and private network.
It is an output from authenticated Terraform state and must be verified at launch.
Each application invocation allows at most 35 seconds after container startup.
The launcher must budget time for ECS startup, application execution and readback.
There is no service, desired count, public IP, listening port or API secret.
The new task definition uses the same ARM64 release image and a 7-day log group.
Fargate execution and log use require their own signed cost approval.

## Retirement and limits

The Terraform retirement flags withhold the launch output.
The task definition, IAM and source freeze retain their approved inputs.
The dedicated HTTPS rule disappears with the existing NAT egress rule family.
Lease expiry makes the retained data-plane application permissions unusable.
The exact freeze protects the approved CSV prefix and leaves other buckets alone.
Any later removal uses a separately reviewed human cleanup plan.

A future retained-output window needs a reviewed way to bind the retained Spark
receipt to its signed lease and confirm no competing pipeline starts.
This binding enforces the currently approved workflow-run equality.
The signed launcher and teardown reconciliation for one-shot tasks remain open.
Managed provider validation, saved plan review and AWS execution remain gated.

[Runner interface](20261125T003934Z-service-engineer-P14-NEPTUNE-RUNNER-interface.md)
[ECS task definition documentation](https://registry.terraform.io/providers/hashicorp/aws/6.73.0/docs/resources/ecs_task_definition)
