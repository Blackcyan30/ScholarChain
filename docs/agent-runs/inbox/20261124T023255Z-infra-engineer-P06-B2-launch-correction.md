# P06-B2 launch correction

This addendum supersedes the checkout instruction in
`20261124T022706Z-infra-engineer-P06-B2-launch.md`.
The release revision **R** and the human gate commit **G** are different commits.
The wrapper reads clean HEAD from its own checkout and requires that SHA to be R.
It reads the approval from `refs/heads/main`, where G records `APPROVED-COMMIT: R`.
Running from main at G would fail the release identity check.
Run from a clean detached checkout at R that shares the existing repository refs.
The independent output verifier also expects the Spark manifest code version to be R.

## Human commands after the required approvals

Use the actual reviewed full SHA for `APPROVED_REVISION`.
Main must contain the human-written gate before launch.
The JAR and input inventory must already be published at the signed plan's exact keys.
The approved plan must already be deployed with the matching plan SHA-256.
Use an external backend-config file and keep the receipt outside the release worktree.

```bash
main_repo=/Users/talha/dev/ScholarChain
release_dir=/Users/talha/dev/ScholarChain-p06-release
gate=docs/agent-runs/phase-14/human-gate.md
git -C "$main_repo" worktree add --detach "$release_dir" "$APPROVED_REVISION"
cd "$release_dir"
test "$(git rev-parse HEAD)" = "$APPROVED_REVISION"
test -z "$(git status --porcelain --untracked-files=all)"
git show "refs/heads/main:$gate" |
  grep -Fx "APPROVED-COMMIT: $APPROVED_REVISION"
```

Initialize the approved course backend in this detached release worktree.
Use the approved named profile and the default Terraform workspace.
Do this only under the approved setup or run scope.

```bash
env -u AWS_ACCESS_KEY_ID -u AWS_SECRET_ACCESS_KEY -u AWS_SESSION_TOKEN \
  -u AWS_WEB_IDENTITY_TOKEN_FILE -u AWS_ROLE_ARN -u TF_WORKSPACE \
  AWS_PROFILE="$APPROVED_AWS_PROFILE" AWS_REGION=us-east-2 \
  AWS_DEFAULT_PROFILE="$APPROVED_AWS_PROFILE" AWS_DEFAULT_REGION=us-east-2 \
  terraform -chdir=infra/terraform/environments/course init -input=false \
    -reconfigure -backend-config="$APPROVED_BACKEND_CONFIG"
terraform -chdir=infra/terraform/environments/course workspace show
test -z "$(git status --porcelain --untracked-files=all)"
scripts/run-bounded-pipeline.sh \
  --environment course --account "$APPROVED_AWS_ACCOUNT" \
  --profile "$APPROVED_AWS_PROFILE" --human-gate "$gate" \
  --state-machine-arn "$APPROVED_STATE_MACHINE_ARN" \
  --run-id "$P06_RUN_ID" --wait-seconds 1800 \
  --receipt "$proof_dir/spark-cloud-receipt.json"
jq -e '.status == "SUCCEEDED"
  and .sparkReadback.clusterState == "TERMINATED"
  and .sparkReadback.releaseLabel == "emr-spark-8.2.0"' \
  "$proof_dir/spark-cloud-receipt.json"
```

Expect the workspace check to print `default`.
Pause if any checkout, gate, backend, workspace or receipt check fails.
Live launch remains parked pending the exact deployment and paid-run approvals.
The guard-denied patch check remains parked.

## Evidence correction

The infra-engineer checked the earlier local mirror at 3,429,985 indexed bytes.
The orchestrator separately ran the independent verifier on the exact final mirror.
It verified 677 indexed artifacts, 3,431,614 bytes and 42 load manifests.
The final publication index SHA-256 was
`8f09c630f53034d207c931144a62b6d71922984ed9ecd0fb0f794f43669c3189`.
Both checks ran against local mirrors.
