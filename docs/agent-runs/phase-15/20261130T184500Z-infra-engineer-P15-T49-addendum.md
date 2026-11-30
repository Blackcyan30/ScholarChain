HARNESS: claude-code
MODEL: claude-opus-5-5, effort per work order

Addendum to `20261130T183500Z-infra-engineer-P15-T49.md` (review MINOR 1, tfvars only).

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P15-T49 review MINOR 1 and the release cost
FILES CREATED: none
FILES MODIFIED: target/infra-engineer/p14/p15-draft-release.tfvars and p15-draft-retire.tfvars (gitignored)
COMMANDS RUN: terraform fmt -check (both drafts); shasum
TEST RESULTS: none (no code change; the code defaults are untouched)
VALIDATION RESULTS:
- `runtime_scaling_bounds = { query = { min_capacity = 1, max_capacity = 1 }, worker = { min_capacity = 0, max_capacity = 4 } }`
  in both drafts (within the 0 to 4 bound). fmt - FMT-PASS.
  Release `3ff48cd3...4f8b`... SHA-256 `3ff48cd3998dd6cf5912a27e3288245c577fdee8dd8b161d21364aca139bf171`;
  retire `bcd38b907b8286af745c21c2ac41eb20ddb29be5dc0460d2cfb66c4e9d924f8b`.
- Stack rate, worst, with one query task: Neptune 2.5 NCU $0.402, NAT and EIP $0.050, ALB $0.0405,
  query $0.1217, graph and evidence $0.0198, four workers $0.0396. Total $0.674 an hour.
- Release `COST-ESTIMATE-USD: 1.65`: from an apply as early as 12:15 to the 16:30 stop is 4.25 h;
  less the 110 min ingestion window (1.83 h) that is 2.42 h x $0.674 = 1.63.
  Expected about 1.29 for an apply at 12:45.
- Ingestion: 1.83 h x $0.674 = 1.23, Titan 0.21 and S3 Vectors 0.02 = 1.46. Raise
  `APPROVED-EXPERIMENT-COST-LIMIT-USD` and the manifest `maxCostUsd` from 1.30 to 1.50.
- Budget chain: 20.80 at the release; - 1.65 - 0.01 (push) = 19.14 at the loader and ingestion
  sign; - 1.50 = 17.64.
ASSUMPTIONS: The P15-T40 rate basis, with the query row replaced (us-east-2 ARM Fargate).
RISKS: none new
MANUAL ACTION REQUIRED: sign the release at 1.65 and the ingestion at 1.50.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Z merge, then the image and the release plan.
