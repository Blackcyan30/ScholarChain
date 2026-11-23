# ScholarChain Terraform

The course root is `environments/course` in `us-east-2`.
Terraform `1.17.2` and AWS provider `6.73.0` are exact pins.
The provider lock records HashiCorp's signed distribution hashes.

## Remote state

Before live planning, supply a human-approved S3 backend in `us-east-2` using
[`backend.hcl.example`](environments/course/backend.hcl.example).
The backend is separate from this root and survives teardown of the course stack.
Use a distinct key for each environment and keep bucket versioning, default
encryption, blocked public access and a TLS-only bucket policy enabled.
The approved deployment principal needs `s3:ListBucket` restricted to the state
prefix and `s3:GetObject` and `s3:PutObject` on its state key.
Grant `s3:GetObject`, `s3:PutObject` and `s3:DeleteObject` on the adjacent `.tflock`
key for native S3 locking.
Application roles do not need backend access.
The backend and provider each check their explicit AWS account.
Supply credentials using the approved profile outside Terraform files.
Treat state, plans and lockfiles as access-controlled deployment artifacts.

The root enables lockfiles and encryption without storing credential material.
[`course.tfvars.example`](environments/course/course.tfvars.example) contains
placeholder values and zero paid network capacity.
Keep actual backend and variable files in an access-controlled local location
outside version control.
See [Terraform's S3 backend reference][s3-backend] for backend access details.

## Network and budget defaults

- Two private application subnets host runtime and EMR clients.
- Two private data subnets provide database placement and have no internet route.
- S3 and DynamoDB gateway endpoints attach to the private route tables without an
  hourly gateway endpoint charge.
  Workload IAM policies still govern resource access.
  [Gateway endpoint reference][gateway-endpoints].
- A public subnet pair exists only when the operator enables ingress or NAT.
  Runtime, worker and EMR instances use private placement.
- The ingress security group accepts TCP 443 from explicit IPv4 source networks.
  Its only downstream path is the runtime security group on the container port.
- Only named runtime and worker security groups reach Neptune on TCP 8182.
  Neptune's S3 bulk-loader path allows HTTPS to the regional S3 prefix list.
- EMR instance peers and the EMR service each have a dedicated group.
  EMR 7.x private ENI management uses 8443 and 9443.
  EMR 8.x service endpoint management uses 443.
  Confirm the selected runner and release compatibility before executing work.
  [EMR security group reference][emr-network].
- A single optional NAT gateway gives private application clients HTTPS egress.
  It is off by default and should be used only for the approved bounded run window.
  The second application AZ uses the same NAT to avoid a second hourly charge.
  This trades egress availability and possible cross-AZ traffic for lower idle cost.

The `Course`, `Project`, `Environment`, `Owner` and `Expiration` tags provide an
inventory and support cost allocation when enabled in the billing account.
The expiry tag is an inventory and cleanup reminder.
Optional AWS Budgets notifications use a $25 account-wide actual-cost budget in a
dedicated course account with 50%, 80% and 100% notifications.
The budget observes an annual period ending on the supplied expiry date and may
include earlier spend in that year.
Billing notifications can lag actual usage.
The human approval and recorded course spend enforce the $25 cap.
[AWS Budgets reference][budgets].

## Local validation

```bash
terraform fmt -check -recursive infra/terraform
terraform -chdir=infra/terraform/environments/course init -backend=false -input=false
terraform -chdir=infra/terraform/environments/course validate
```

[s3-backend]: https://developer.hashicorp.com/terraform/language/backend/s3
[gateway-endpoints]:
  https://docs.aws.amazon.com/vpc/latest/privatelink/gateway-endpoints.html
[emr-network]:
  https://docs.aws.amazon.com/emr/latest/ManagementGuide/emr-man-sec-groups.html
[budgets]:
  https://docs.aws.amazon.com/cost-management/latest/userguide/budgets-managing-costs.html
