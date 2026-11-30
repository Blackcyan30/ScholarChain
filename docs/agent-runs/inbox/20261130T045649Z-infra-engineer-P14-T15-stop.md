# P14-T15 plan B stop: perpetual replace of the EMR security configuration

Report: `20261130T045649Z-infra-engineer-P14-T15.md`.
Nothing here is approved, and nothing here has written to AWS.

## 1. What plan B printed

Command: sheet T14 section 3, step B, in REL at e300ef7 (clean before and after).
`plan.sh` exit 1, verbatim:

```text
Plan: 1 to add, 2 to change, 1 to destroy.
==> plan failed: replacement/deletion requires human handling: aws_emr_security_configuration.bounded[0]
```

| Address | Action | Matches section 3 |
|---|---|---|
| `aws_emr_security_configuration.bounded[0]` | destroy and create (replace) | no, a stop |
| `aws_iam_policy.data_emr` | update in place: three `releases/034d2af.../jobs/` keys to e300ef7 | yes |
| `aws_iam_role_policy.pipeline_emr[0]` | update in place: same three keys; the deny Sid stays | yes |

- Output `pipeline_run_binding.revision` 034d2af to e300ef7, as expected.
- `IN/course-hadoop-e300ef7-b.tfplan` was saved by Terraform (SHA-256
  `9369d4d10b45c77a2421329b3d3bd9e6cf110a287d2fcf4ecc9b7927752db26d`), but `plan.sh` wrote
  no receipt, so `deploy.sh` can never apply it. It stays only as a record; never sign it.
- No NAT, EIP, KMS, S3 bucket, Neptune, load balancer, ECS or KMS grant line.

## 2. Cause (live, read-only)

The configuration sends `TLSCertificateConfiguration = { CertificateProviderType = "EMR",
SecretTags = [...] }` (`infra/terraform/environments/course/emr.tf:382-414`).
EMR creates the CA certificate secret with those tags and then returns the configuration
with `CACertificateSecretARN` in place of `SecretTags`.
`aws emr describe-security-configuration` on `scholarchain-course-bounded-v1` printed
`TLS keys ['CACertificateSecretARN', 'CertificateProviderType']`, IMDS
`{'HttpPutResponseHopLimit': 1, 'MinimumInstanceMetadataServiceVersion': 2}`.
`configuration` forces replacement (EMR has no update call), so the diff comes back on
every plan of this root module while the configuration exists: plan C, a NAT-off plan and
any later plan.
`plan.sh` refuses every replace or delete, so no further plan in this state can get a
receipt until the Terraform changes.

## 3. The fix (infra-engineer, needs a work order and a review; not done here)

Cheapest correct option first:

1. In `emr.tf`, move the configuration JSON into a local, add
   `terraform_data.emr_security_configuration_intent` with `input = sha256(<that local>)`,
   and give the configuration
   `lifecycle { ignore_changes = [configuration], replace_triggered_by = [terraform_data.emr_security_configuration_intent] }`.
   EMR's rewrite is then ignored, and a real change to the intended JSON still replaces
   the configuration.
   The first plan after the fix adds only the `terraform_data` (no cost) and must not
   replace the configuration; a `terraform test` case has to pin both behaviors.
2. Rejected: writing the live `CACertificateSecretARN` into the code (an EMR-generated
   name with a random suffix, so it breaks on any rebuild); plain `ignore_changes` without
   the trigger (it would hide a real IMDS or encryption change).

The fix is a new commit, so the revision moves again: staging again at that commit
($0.01, a new attempt ID), then plan B and plan C at that commit, each with its own gate.
Gate A does not need repeating: its deny and disabled definition are what the B fence
checks.

## 4. Cost while blocked

NAT `nat-06116516f4523961f` is `available` (04:56Z), with its public IPv4 address, the EMR
EBS key and the EMR CA certificate secret; together about $0.05 for each started hour.
A NAT-off apply also needs a plan, and that plan meets the same replace, so the fix comes
before NAT-off too.
No EMR cluster is active.
