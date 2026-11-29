# Updated window retirement operator contract

This addendum updates the original window guide's failure handling, recovery and
required grading receipts.
The plan, deploy, and dashboard capture commands retain the previous flag names.

## Archive and recovery

For a new archive, the watcher runs the signed dashboard camera against the live
approved definitions and the exact terminal execution.
It checks the camera request digest, canonical per-name dashboard definition hashes,
artifact digests and terminal proof before uploading.
The watcher accepts an existing local seal only when all its bytes and the manifest
already verify under the protected S3 window prefix.
If local capture or archive material exists without a verified remote seal, the watcher
holds the retirement and retains those files for review before any new capture approval.

The application lease expires 24 hours after its approved launch cutoff.
Read-only `--reconcile --watch-seconds 0` can still verify the immutable S3 attempt,
archived proof, protected inventory and physical results after the application lease
expires.
Use a new receipt path and keep the exact sealed local archive and original phase gate.
The read-only command writes local receipts and never publishes or applies again.

An explicit EMR authorization rejection recorded by the exact `CreateCluster` Task,
its documented catch and terminal failure can be archived as a failed run.
Ambiguous failures, retries in the creation branch, and timeouts require reconciliation.
When the run was submitted with an unapproved qualifier, the watcher requires the
exact execution-associated definition, the dedicated qualification guard failure, and
two empty EMR inventory observations.
That archive explicitly identifies the rejected qualifier and failed outcome.
The signed numeric version and SSM pointer stay unchanged through retirement.

## Required deployed smoke evidence

The `--extra-evidence-spec` file selects the successful deployment receipt already
emitted by `scripts/deploy.sh`.
An automated producer stages that receipt at the approved per-run `grading/` path.
The watcher waits for the file on a successful workflow and verifies its `READY`
status, course account and Region, release commit, runtime revision, signed active plan
and image digests, and nested smoke response with a collaboration evidence ID.

```json
{
  "schemaVersion": 1,
  "artifacts": [
    {
      "kind": "release-smoke",
      "path": "grading/deployed-smoke.json",
      "deploymentPlanSha256": "<SHA-256 of the active deployment plan>",
      "imageDigest": "sha256:<reviewed deployed image digest>"
    }
  ]
}
```

Experiment companions await an approved live result producer and receipt contract.
The failed and never-started workflow cases archive their own evidence without requiring
a successful deployment receipt.
