# Offline release commands

Run `bash scripts/check.sh --clean --terraform /absolute/path/to/terraform`.
The wrapper runs repository checks, isolates Terraform metadata and uses the sbt queue.

Run `bash scripts/package.sh` in the same clean checkout.
It writes `target/release/<commit>/package.json`, four checksummed assemblies and a local
`scholarchain-services:<commit>` image for Linux ARM64.
The manifest records the image configuration digest and Buildx manifest digest.
The package command never pushes an image.
Use `--jars-only` for a separate package with no image and a `-jars-only` path suffix.

Run `bash scripts/archive-evidence.sh create --source DIR --spec FILE --output DIR`.
Paths resolve inside `target/` and the output directory is `target/evidence/<commit>/<run>`.
The explicit selection has `schemaVersion: 1`, `commit`, `runId`, `outcome`, and `artifacts`.
Allowed outcomes are `succeeded`, `failed`, and `not-started`.
An artifact selection has `kind` and `path`, with `dashboard` required on both dashboard kinds.
Use `dashboard-definition` for the dashboard body JSON and `dashboard-screenshot` for PNG.
Copy only reviewed artifacts into the staging directory before sealing.

Run `bash scripts/archive-evidence.sh verify --archive DIR --expect-sha256 DIGEST`.
The command compares the exact files and digests against `archive-manifest.json`.
The receipt contains the Git commit, run ID, outcome, manifest SHA-256 and dashboard hashes.
An authorized cloud uploader must read back the protected S3 objects and verify their
digests before issuing its archive acceptance for teardown.
