# Cleanup archive and receipt contract update

This updates the cleanup dispatcher contract in
`20261124T221515Z-infra-engineer-P11-CLEANUP-DISPATCH-api.md`.

`--archive-manifest` supplies the sealed `archive-manifest.json` from the durable
release evidence directory under `scripts/target/evidence`.
The `--archive` acceptance JSON has `schemaVersion`, `target`, `bucket`, `keyArn`
and `manifest`.
The manifest object has `key`, `bytes` and `sha256`.
Its S3 key ends in `/archive-manifest.json`.
The human gate still signs the acceptance JSON's exact bytes.
That acceptance binds the manifest digest and size.
The manifest binds the exact relative key, size and digest of every grading artifact.
Dashboard pairs are taken from the sealed manifest.

Read-only reuse for Phase 13 is `read_reviewed_archive(acceptance_bytes,
manifest_bytes)` followed by `AwsCleanupProvider.verify_archive(archive)`.
The returned `ReviewedArchive` exposes `run_id` and `outcome` for the approved-run
comparison.
The archive verifier compares the target account and checks the owner, exact object
key, size, full-object SHA-256 and exact KMS key of every object.

DynamoDB entries in observed inventories bind Terraform's logical address and
physical `name/TableId`.
The provider independently checks the live account and region ARN and requires an
active table with deletion protection enabled.
The independent inventory comparison detects a replacement even when the name stays
the same.

The dispatcher reserves three distinct output files before connection and writes
through the reserved file descriptors.
Existing paths, dangling symlinks and replaced path identities refuse cleanup or
leave the result unverified.
