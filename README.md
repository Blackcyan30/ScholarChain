# ScholarChain

ScholarChain is Talha Adnan's CS441 course project for answering collaboration questions
about scholarly authors with traceable publication and graph evidence.
The [canonical assignment](docs/spec/assignment.md) contains the specification
and rubric.

## Setup and commands

Run every command from the repository root.
Each group lists only scripts that exist in this repository.

Tool install (user space, pinned versions in the [toolchain ledger][tools]):

```sh
bash toolchain/install.sh
source toolchain/env.sh
```

Format, compile, test and package:

```sh
scripts/locked-check.sh fmt
scripts/locked-check.sh check
scripts/locked-check.sh packageJobs
bash scripts/check.sh --clean
bash scripts/package.sh
```

Bounded local sample and offline smoke (no AWS):

```sh
scripts/locked-check.sh 'hadoop/testOnly *BoundedDblpGraphPipelineSuite'
bash scripts/smoke-test.sh --offline
```

AWS prerequisites for the cloud steps:

- An AWS account with the region `us-east-2`.
- The profile `scholarchain-project`, signed in with `aws login`.
- Titan Text Embeddings V2 model access in `us-east-2`, `us-east-1` and `us-west-2`.
- The $25 course budget is a hard cap.
- Secrets come only from AWS Secrets Manager, never from files in the repository.

Terraform checks (no cloud access) and the plan helper:

```sh
terraform -chdir=infra/terraform/environments/course fmt -check -recursive
terraform -chdir=infra/terraform/environments/course init -backend=false
terraform -chdir=infra/terraform/environments/course validate
bash scripts/plan.sh --help
```

Deploy, smoke, pipeline and experiments touch AWS and cost money.
Read each script's help first:

```sh
bash scripts/push-image.sh --help
bash scripts/deploy.sh --help
bash scripts/smoke-test.sh --query --help
bash scripts/run-bounded-pipeline.sh --help
bash scripts/launch-neptune-loader.sh --help
bash scripts/run-experiment.sh --help
bash scripts/archive-evidence.sh --help
```

For one API query example, see `docs/demo-script.md` Part B, steps B0 and B14.
It keeps tokens and secrets out of the text.

Cleanup is human only.
First write the delete-only plan with `bash scripts/plan.sh --cleanup --help` for
the options.
The human then runs the cleanup script (`scripts/cleanup.sh`) with
`--inventory --out <folder>`, a read-only step that never applies.
Its `--help` lists the confirmation value and the human gate fields.

## Architecture

Hadoop extracts DBLP records and builds publication teams, expands coauthor pairs
and exports typed candidates.
Entity resolution links researchers and works using source identifiers and a
versioned scoring policy.
Spark builds temporal coauthorship edges, graph metrics and semantic exports.
Neptune, DynamoDB and S3 Vectors are storage targets for the Scala Graph-RAG service.
The REST modules cover queries, jobs, evidence, graph lookup and explanations.
See the [architecture and schemas](docs/spec/assignment.md#high-level-architecture)
and the [dataset manifest](datasets/dataset-manifest.yaml).

The four-stage local DBLP fixture produces 264 accepted J09 rows and 107 v3 pairs.
The fixture begins with 25 records, including one J01 reject.
The [receipt contract][hadoop] records the inputs, counters and file hashes.

## Local quickstart

Use the pinned JDK 17 and sbt from the [toolchain ledger][tools] on macOS arm64
or Linux x86-64.
The toolchain installer documents the user-space setup and checks.
From the repository root, the C23 queue loads the toolchain and runs these targets.

```sh
scripts/locked-check.sh check
scripts/locked-check.sh 'hadoop/testOnly *BoundedDblpGraphPipelineSuite'
scripts/locked-check.sh 'sparkAnalytics/test' 'sparkAnalytics/assembly' check
```

The first command checks formatting, compilation, module tests and local contracts.
The second replays the sample Hadoop job chain in the focused suite.
The third reproduces the Spark pin's test and package targets.
Run each queue command as a plain command.
Keep local data at sample scale.
See the [Phase 11 check and test matrix][p11] and the [Spark pin evidence][pin]
for the exact revisions and observed counts.

## Offline release rehearsal

Use a clean checkout of the recorded revision, the pinned toolchain and a local
Docker builder for the ARM64 service image.
Set `SC_TERRAFORM` to the pinned Terraform executable if it is outside `PATH`.

```sh
source toolchain/env.sh
bash scripts/check.sh --clean
bash scripts/package.sh
bash scripts/smoke-test.sh --offline
```

The smoke uses loopback stand-ins and records the evidence returned by the package.
The [rehearsal record][offline-release] gives the exact revision, counts, archive hash
and later changes that still need validation.

## Reproducing the agentic workflow

The agent system lives in this repository: [AGENTS.md][agents], `CLAUDE.md`,
[docs/agents.md][roles], `.agents/` (roles, models, render script), the generated
`.claude/agents/`, `.claude/commands/` and `.codex/agents/`, `.claude/settings.json`,
`.claude/hooks/` and `.mcp.json`.
Phase work orders are in `docs/agent-runs/phase-NN/prompt.md`.
Reports, review records and human gates are in the same phase folders, filed from
`docs/agent-runs/inbox/` ([evidence format][reports]).
Track 1 ran in Claude Code and Track 2 in Codex ([decisions][decisions]).
This section replays the Claude Code path.

### Steps

1. Clone the private repository and check out the submitted tag.
   Phase folders record the accepted commit in `commit.txt`.
2. Install the Claude Code version in the version record below and the local toolchain
   with `bash toolchain/install.sh` ([ledger][tools]).
3. Set only the variables in the environment table below.
   Never place secrets in the repository.
   The `aws-api` server needs read-only AWS access; the other servers need none.
4. From the repository root, start Claude Code with `claude`.
5. Confirm the control plane is loaded or discoverable.
   Run `/agents` to list the 19 agents, `/mcp` to list the MCP servers, and
   `/permissions` to see the rules from `.claude/settings.json`.
   Hooks are listed by `/hooks`.
6. Run the safe validation commands and the dangerous-command probe.
7. To replay a phase, open a fresh session or run `/clear`.
   Copy the work order from `docs/agent-runs/phase-NN/prompt.md` and tell the
   orchestrator to use the owning agent named in it.
8. After the owner returns, run test-engineer or code-reviewer exactly when the phase
   record requires it.
9. Send every BLOCKED-ON finding through the orchestrator to the artifact owner.
   Never edit another owner's files directly.
10. Compare the new report, tests and diff with the archived evidence.
    Wording differs; required artifacts, contracts, tests, gates and observable results
    must match.
11. Start a fresh session before the next phase, so the ratified repository state is
    the starting point.

Safe validation commands (no AWS, no credentials):

```sh
source toolchain/env.sh
.claude/hooks/validate-agent-files.sh
.agents/render.sh --check
python3 -I -m unittest discover -s .claude/hooks -p 'test_guard_dangerous.py'
python3 -I -m unittest discover -s .claude/hooks -p 'test_guard_ownership.py'
```

The first two print `validate-agent-files OK` and `render --check OK`.
The third is the dangerous-command probe: it feeds inert command strings to
`guard-dangerous.sh` through its normal JSON input and checks what the hook blocks.
The fourth probes the ownership guard against the territory block of `docs/agents.md`.

### Version record

| Tool | Version | How to check |
| --- | --- | --- |
| Claude Code | 2.1.329 pinned in `toolchain/versions.env` | `claude --version` |
| Codex (Track 2) | 0.171.0 | `codex --version` |
| Orchestrator model | `opus`, effort high ([models][models]) | `/model` |
| Standard-tier model | `sonnet`, effort medium | agent file `model:` line |
| Low-tier model | `haiku`, effort high | routing suite only |
| JDK | Corretto 17.0.21.1.2 | `java -version` after `source toolchain/env.sh` |
| sbt | 1.13.1 | `sbt --version` |
| Scala | 3.3.9 (`project/Versions.scala`) | `grep scala3 project/Versions.scala` |
| scalafmt | 3.11.5 | `scalafmt --version` |
| Terraform | `= 1.17.2` (`versions.tf`) | `terraform version` |
| AWS CLI | 2.34.0 pinned, 2.32.21 observed on the Mac | `aws --version` |
| uv, uvx | 0.13.5 pinned | `uvx --version` |
| terraform-mcp-server | 1.4.1 | `terraform-mcp-server --version` |
| aws-api MCP server | 1.6.1 | `.mcp.json` args |
| aws-docs MCP server | 1.2.6 | `.mcp.json` args |

The model line shows the models named by `.agents/models.json`.
The Mac that replayed these commands on 2026-11-30 had Claude Code 2.1.326, not the
pinned 2.1.329; `install.sh` only warns on drift.
The Terraform binary is not part of the user-space installer; set `SC_TERRAFORM` to a
1.17.2 executable before any Terraform check.

### Environment, tools, MCP servers and permissions

| Item | Needed for | How the grader checks it |
| --- | --- | --- |
| `SCHOLARCHAIN_TOOLS` | Optional tool directory | Leave unset; `echo "${SCHOLARCHAIN_TOOLS:-unset}"` |
| `SCHOLARCHAIN_ROLE` | Running one role as a main session | `echo "${SCHOLARCHAIN_ROLE:-unset}"` |
| `SC_TERRAFORM` | Pinned Terraform path | `"$SC_TERRAFORM" version` |
| `AWS_API_MCP_PROFILE_NAME` | Read-only AWS profile for `aws-api` | `aws --profile scholarchain-readonly sts get-caller-identity` |
| `GITHUB_PAT` | `github` server, disabled in settings | not needed |
| `uvx` | Starts `aws-api` and `aws-docs` | `uvx --version` |
| `terraform-mcp-server` | `terraform` server, registry toolset only | `terraform-mcp-server --version` |
| `aws-docs` server | Public AWS documentation, no credentials | `/mcp` shows it connected |
| `.claude/settings.json` | Allow and deny rules and hooks | `/permissions`, validate command above |

The `aws-api` server is read-only and asks consent for any mutation.
The settings deny reading `.env` files, keys and state files, and deny Terraform
`apply` and `destroy`, forced pushes and destructive AWS deletes.
Local replay needs no AWS access; leave the profile variable alone and skip `aws-api`.

### Bounded exercise (no AWS)

This replays the validation and one module test phase without the cloud.

```sh
source toolchain/env.sh
.claude/hooks/validate-agent-files.sh
bash scripts/locked-check.sh 'core/test'
```

The agent replay itself needs a Claude Code session.
On a scratch branch, open a fresh session, name a small test-only change in
`modules/core` and tell the orchestrator to use the domain-engineer agent.
Run `bash scripts/locked-check.sh check`, then compare the new report fields and the
test counts with the [Phase 11 report][p11].
The archived Phase 11 work order is not a replay target: it was written for a Codex
session and names later decisions.
A grader without a session can stop after the three commands above.
Their expected output is the validation line, then an sbt run ending in
`Failed 0, Errors 0` for the core module.

### Agent catalog

Tool fence abbreviations: `B` is Read, Grep, Glob, Write, Edit, Bash.
`B+W` adds WebFetch and WebSearch.
`B+D` adds the four `aws-docs` tools (the read-only subset for reading AWS pages).
`B+A` adds the two `aws-api` tools.
`B+T` adds Terraform registry tools, `aws-api` and `aws-docs`.
Every agent writes its report file to `docs/agent-runs/inbox/` with the fields
STATUS, OWNER, WORK ORDER, FILES CREATED, FILES MODIFIED, COMMANDS RUN, TEST RESULTS,
VALIDATION RESULTS, ASSUMPTIONS, RISKS, MANUAL ACTION REQUIRED, BLOCKED-ON OWNER,
BLOCKED-ON EVIDENCE and NEXT GATE, then returns an 8-line digest.
The code-reviewer has no write tool, so its final message is its report.
All agents need `source toolchain/env.sh`; extra prerequisites are in the table.

| Agent | Purpose | Owned paths | Fence | Prerequisites | Example instruction | Check |
| --- | --- | --- | --- | --- | --- | --- |
| factory-engineer | Builds the agent control plane | `AGENTS.md`, `docs/agents.md`, `.agents/**`, `.claude/**`, `.codex/**`, `.mcp.json` | B | Human ratification | Use the factory-engineer agent to add a deny rule for X. | `.claude/hooks/validate-agent-files.sh` |
| build-engineer | sbt build structure | `build.sbt`, `project/**`, `.scalafmt.conf`, `.gitignore`, `docker/**` | B | JDK, sbt | Use the build-engineer agent to add a module alias. | `bash scripts/locked-check.sh compile` |
| dependency-updater | Library version bumps | `project/Versions.scala` (values) | B+W | JDK, sbt | Use the dependency-updater agent to bump uPickle. | `bash scripts/locked-check.sh check` |
| toolchain-engineer | Machine tool pins and installer | `toolchain/**` | B+W | Network for downloads | Use the toolchain-engineer agent to pin a tool. | `bash toolchain/install.sh` |
| domain-engineer | Shared records and contracts | `modules/core/**`, `tests/module-unit/core/**` | B | JDK, sbt | Use the domain-engineer agent to add a record field. | `bash scripts/locked-check.sh 'core/test'` |
| dataset-engineer | Datasets, samples, licences | `datasets/**`, `tests/module-unit/datasets/**` | B+W | Python 3 | Use the dataset-engineer agent to add a sample. | `python3 -I -m unittest discover -s tests/module-unit/datasets -p 'test_*.py'` |
| hadoop-engineer | MapReduce jobs | `modules/hadoop/**`, `tests/module-unit/hadoop/**` | B | JDK, sbt | Use the hadoop-engineer agent to add a counter. | `bash scripts/locked-check.sh 'hadoop/test'` |
| entity-resolution-engineer | Identity matching and policy | `modules/entity-resolution/**` and its unit tests | B | JDK, sbt | Use the entity-resolution-engineer agent to tune a threshold. | `bash scripts/locked-check.sh 'entityResolution/test'` |
| spark-engineer | Graph and metric jobs | `modules/spark/**`, `tests/module-unit/spark/**` | B | JDK, sbt | Use the spark-engineer agent to add k-core. | `bash scripts/locked-check.sh 'sparkAnalytics/test'` |
| storage-engineer | Store adapters and loaders | `modules/storage/**`, `tests/module-unit/storage/**` | B+D | JDK, sbt | Use the storage-engineer agent to add a key schema test. | `bash scripts/locked-check.sh 'storage/test'` |
| rag-engineer | Graph-RAG workflow, prompts | `modules/rag/**`, `prompts/**`, `tests/module-unit/rag/**` | B+D | JDK, sbt | Use the rag-engineer agent to tighten claim verification. | `bash scripts/locked-check.sh 'rag/test'` |
| service-engineer | REST services | `modules/services/**`, `tests/module-unit/services/**` | B | JDK, sbt | Use the service-engineer agent to add a route test. | `bash scripts/locked-check.sh 'services/test'` |
| test-engineer | Black-box cross-module tests | `tests/**` except module-unit | B | JDK, sbt | Use the test-engineer agent to test duplicate DOIs. | `bash scripts/locked-check.sh check` |
| code-reviewer | Read-only adversarial review | none | Read, Grep, Glob, Bash | A diff, the spec sections | Use the code-reviewer agent to review this diff. | `.agents/render.sh --check` |
| infra-engineer | Terraform, scripts, workflows | `infra/**`, `scripts/**`, `.github/workflows/**` | B+T | Terraform 1.17.2 for plans | Use the infra-engineer agent to validate the course root. | `python3 -B -m unittest scripts.tests.test_release_smoke` |
| deploy-engineer | Approved deploy, rollback, runs | `releases/**` (create only) | Read, Grep, Glob, Write, Bash, `aws-api` | Human gate, AWS profile | Use the deploy-engineer agent to run the approved plan. | `python3 -B -m unittest scripts.tests.test_release_smoke` |
| experiment-engineer | Experiments, load tests, raw data | `experiments/**`, `load-tests/**` | B+A | Live window, AWS profile | Use the experiment-engineer agent to run experiment A. | `python3 -I -m unittest discover -s experiments/phase15-course -p 'test_validate_drafts.py'` |
| documentation-engineer | Docs, notes, phase records | `README.md`, `docs/**` (not control plane), `reports/**`, `STATUS.md`, `MODULE.md` files | B+D | Inbox reports | Use the documentation-engineer agent to file the inbox. | `.claude/hooks/validate-agent-files.sh` |
| incident-responder | Runtime incident diagnosis | `docs/incidents/**` | B+A | Deployed runtime | Use the incident-responder agent to diagnose the alarm. | `.claude/hooks/validate-agent-files.sh` (no offline incident test exists) |

The `claude` commands `/deploy`, `/rollback`, `/run-pipeline`, `/experiment`,
`/incident` and `/handoff` are in `.claude/commands/`.
The ownership source for any path is the territory block in [docs/agents.md][roles].

## Cloud scope and deliverables

| Artifact | Evidence |
| --- | --- |
| Phase history and decisions | [Agent runs][reports], [decisions][decisions] |
| Local Hadoop, linkage and Spark | [Hadoop][hadoop], [Phase 5][p05], [Spark][pin] |
| Runtime composition and adversarial coverage | [Phase 10][p10], [Phase 11][p11] |
| Infrastructure | [Terraform][tf], [Phase 12][p12], [Phase 13][offline-release] |
| Deployed sample and cost estimates | [Phase 14 handoff][aws] |

Cloud work uses the named AWS profile and account in Ohio with separate signed
spend gates.
The handoff lists the environment variable names, checks and shutdown sequence.
Local testing uses neither AWS credentials nor a live service.
Spark, Neptune loader sealing and packaged runtime have local evidence.
The automatic window retirement did not run on 2026-11-30;
cleanup is planned for 2026-12-01 (see Resource inventory).
The [final report][final-report] records the November 30 cloud runs, the manual steps and
the failures with their root causes.
The raw run evidence is under [experiments/][experiments-dir] and in
[docs/evaluation.md][evaluation].
The [demo video][video] is in the shared folder.
[Review and evidence limits][p11-current].

### Known limitations

- The Neptune bulk load did not complete, so the graph routes are not backed by a
  loaded graph.
- The live query is metrics-only: it answers metric questions, and paths and
  communities are shown from the Spark export in S3.
- Experiments D (query load) and E (retrieval modes) were not run; B and F were cut.
- Several steps were manual (release, state recovery, secret edit, claim clearing,
  worker redeploy); the final report lists them under "Manual interventions and
  rulings".

### Resource inventory

- Up: the NAT gateway and the load balancer.
- Stopped or at zero: Neptune is stopped and ECS services are at 0.
- Cleanup is planned for 2026-12-01 through the human-only cleanup path, once its
  archive step is fixed.

## Deliverable index

Use the [requirements][deliverable-spec] for the full list of contents.
Use the [narrated run sheet][demo-run] to record the offline fallback.

| ID | Repository pointer | Evidence status |
| --- | --- | --- |
| D01 | [Private repo and submission][submit] | Human verifies access and final tag. |
| D02 | [Constitution][claude] and [agent files][agent-files] | Source available. |
| D03 | [Phase records][phase-records] | Remaining human gates are open. |
| D04 | [sbt build][build] and [toolchain][tools] | Local check recorded. |
| D05 | [Dataset package][data-package] | Manifest, schemas and samples. |
| D06 | [Hadoop jobs][hadoop-jobs] | Bounded local proof. |
| D07 | [Identity module][entity] and [gold evaluation][gold] | Local cohort. |
| D08 | [Spark exports][spark-exports] | Bounded local proof. |
| D09 | [Storage package][storage] | Native AWS readback pending. |
| D10 | [Runtime collaboration][rag] | Local claim verification. |
| D11 | [REST services and API][services] | Packaged loopback proof. |
| D12 | [Terraform][tf] and [review][p12] | Live plan and security scan open. |
| D13 | [Operator scripts][scripts] and [rehearsal][offline-release] | Partial. |
| D14 | [Verified local release][demo-preflight] | Deployed and rollback proof open. |
| D15 | [Experiment plans][experiments] | Load drivers, metrics and plots open. |
| D16 | [Gold evaluation][gold] and [benchmark][benchmark] | Cloud evaluation open. |
| D17 | [Architecture and report][final-report], [handoff][aws] | Offline drafts. |
| D18 | [Final report][final-report] | Cloud runs of Nov 30 recorded; D and E not run. |
| D19 | [Demo video][video] and [run sheet][demo-run] | Video in the shared folder. |
| D20 | [Retirement evidence plan][retirement] | Cleanup planned 2026-12-01. |

[agents]: AGENTS.md
[status]: STATUS.md
[tools]: toolchain/LEDGER.md
[models]: .agents/models.json
[roles]: docs/agents.md#4-authority-matrix
[reports]: docs/agent-runs/README.md
[decisions]: docs/agent-runs/human-decisions-2026-11-23.md
[hooks]: STATUS.md#step-3-hook-gate-historical
[hadoop]:
 docs/agent-runs/inbox/20261124T111602Z-hadoop-engineer-C24-STEP9-receipt-contract.md
[p05]: docs/agent-runs/phase-05/gate-packet-c24-accepted.md
[pin]: docs/agent-runs/phase-06/spark-4.1.3-pin.md
[p10]: docs/agent-runs/phase-10/gate-packet-corrected.md
[p11]: docs/agent-runs/phase-11/phase-report.md
[p11-current]: docs/agent-runs/phase-11/phase-report-c14-offline.md
[p11-prompt]: docs/agent-runs/phase-11/prompt.md
[tf]: infra/terraform/README.md
[p12]: docs/agent-runs/phase-12/runtime-retirement-c14-checkpoint.md
[offline-release]: docs/agent-runs/phase-13/offline-release-rehearsal.md
[aws]: docs/agent-runs/phase-14/offline-handoff.md
[final-report]: reports/final-report.md
[deliverable-spec]: docs/spec/assignment.md#required-deliverables
[submit]: docs/spec/assignment.md#submission-logistics
[claude]: CLAUDE.md
[agent-files]: .claude/agents/
[phase-records]: docs/agent-runs/
[build]: build.sbt
[data-package]: datasets/README.md
[hadoop-jobs]: modules/hadoop/JOBS.md
[entity]: modules/entity-resolution/MODULE.md
[gold]: modules/entity-resolution/evaluation/p05-b5-reviewed-evaluation.md
[spark-exports]: modules/spark/EXPORT.md
[storage]: modules/storage/MODULE.md
[rag]: modules/rag/MODULE.md
[services]: modules/services/MODULE.md#public-api
[scripts]: scripts/
[demo-preflight]: reports/demo-run-sheet.md#preflight
[demo-run]: reports/demo-run-sheet.md
[experiments]: experiments/phase15-course/README.md
[experiments-dir]: experiments/
[evaluation]: docs/evaluation.md
[video]:
 https://drive.google.com/drive/folders/1SeGMtxyl5OORFG_b4Xz1J5FT5Miryi3T?usp=sharing
[benchmark]: modules/rag/evaluation/README.md
[retirement]: docs/agent-runs/phase-14/offline-handoff.md#teardown-and-cost-stop
