# P14-T21: S7 retire tfvars template (infra-engineer)

Report: `20261130T064445Z-infra-engineer-P14-T21.md`.
This is the `IN/course-retire.tfvars` that the S7 sheet uses with
`bash scripts/teardown-window.sh plan ... --var-file IN/course-retire.tfvars`.
`teardown-window.sh` passes only `--var-file`, while `plan.sh` passed both image pins by
`-var`, so this file must carry them itself (F3).
`teardown-window.sh plan` now refuses, before Terraform runs, a file that keeps the loader
or the ECS services and lacks either pin.
Proof that it plans: the run `c2_retire_file_with_image_keeps_the_loader_unchanged` in
`infra/terraform/environments/course/tests/loader_window_sequence.tftest.hcl` sets these
fields with fixture values on top of the S6 release inputs.

## How to build it

1. Copy `IN/course-release.tfvars` (the S6 file, after the P14-T21 loader fields) verbatim.
2. Replace `runtime_desired_counts` and add the lines below; change nothing else.
3. The two pins are exactly the S6 `plan.sh` arguments: `--runtime-revision` and
   `--image-digest` (`imageDigest` in `OUT/image.json`).
4. `runtime_image_digest` and `runtime_neptune_loader.image_digest` must be the same value.

## Template (placeholders in angle brackets)

```hcl
# The release image pins (plan.sh passed these by -var at S6).
runtime_image_git_sha = "<S6 --runtime-revision, 40 lowercase hex>"
runtime_image_digest  = "<S6 --image-digest, sha256:64 lowercase hex>"

# Every desired count 0 (one entry per role in runtime_components).
runtime_desired_counts = { query = 0, graph = 0, evidence = 0 }

# The window retirement.
course_retire_nat     = true
course_retire_neptune = true
```

The loader block stays exactly as in the S6 file, which after P14-T21 reads:

```hcl
runtime_neptune_loader = {
  tenant                   = "course"
  publication_index_sha256 = "<as at S6>"
  window_run_id            = "p14-spark-1"
  launch_by                = "<the S4 course_window_admission.launch_by, unchanged>"
  image_digest             = "<the same value as runtime_image_digest>"
}
```

## Checks before signing

- `grep -c '^runtime_image_' IN/course-retire.tfvars` prints 2.
- The file keeps `course_window_admission` and the loader `launch_by` equal to S4's.
- The saved plan deletes only NAT, EIP, Neptune, writer, routes and the private HTTPS
  rules, and updates only capacity; `teardown-window.sh plan` refuses anything else.
