# ScholarChain

ScholarChain is Talha's CS441 course project for answering collaboration questions
about scholarly authors with traceable publication and graph evidence.
The [canonical assignment](docs/spec/assignment.md) contains the specification
and rubric.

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

1. Check out the recorded source SHA for the phase you want to replay.
   Read [AGENTS.md][agents], [STATUS.md][status] and the matching phase work order.
   Install the harness and tools listed in the [toolchain ledger][tools].
2. The early phases used Claude Code from the repository root with `claude`.
   Confirm `CLAUDE.md`, the agent settings, generated roles and hooks are discoverable.
   From the C24 serial switch onward, use `codex` with the recorded Codex roles and
   read the active Track 1 section in `STATUS.md`. [Switch and routing][decisions].
3. Check the declared MCP tool names in `.mcp.json` and the role's allowed tools.
   Set any needed credentials outside the checkout.
   For local reproduction use the safe validation commands below.
   The [status record][hooks] identifies the guard ratification and earlier checks.
4. Give the orchestrator the exact phase work order and its named owner.
   Run tests and fresh reviews in the same harness, and route failures to the owner.
   Compare test outcomes and the diff with the phase evidence.
   The [Phase 11 work order][p11-prompt] and sample test above give a bounded exercise.
   See the [role catalog][roles] and [report format][reports] for names, ownership,
   tool fences and required evidence.

```sh
.claude/hooks/validate-agent-files.sh
.agents/render.sh --check
```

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
Manual cleanup re-review, automatic retirement and managed release evidence are open.
The final report has an [offline draft][final-report].
Cloud results and the demo video are pending. [Review and evidence limits][p11-current].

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
| D18 | [Final report][final-report] | Offline draft, cloud results open. |
| D19 | [Narrated run sheet][demo-run] | Human records and uploads the video. |
| D20 | [Retirement evidence plan][retirement] | Cloud inventory open. |

[agents]: AGENTS.md
[status]: STATUS.md
[tools]: toolchain/LEDGER.md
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
[benchmark]: modules/rag/evaluation/README.md
[retirement]: docs/agent-runs/phase-14/offline-handoff.md#teardown-and-cost-stop
