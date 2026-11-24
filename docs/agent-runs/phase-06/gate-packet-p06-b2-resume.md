# Track 1 Phase 6 resume gate

1. Record the already approved Phase 4 and 6 local scopes on `main`.
2. Resolve the two parked verification operations and review the draft release scope.
3. Separately sign the AWS setup plan, immutable input staging and one bounded run.

## Revisions and local gate records

- `main` is `ea70a7d3fe21ab28d2713245a8975efd059a69d6`.
- `track-1` is `66d4c6dc0c8969a8aa83270505510d0b10d925fd`.
- The refs diverge, so a fast-forward in either direction is unavailable.
  `main` already contains the bounded local code and the C21 constitutional commit.
  Track 1 holds the Phase 6 evidence index and the verbatim C21 append.
  [Local checkpoint][cutoff] and [submission evidence index][evidence-index].

For the human's formal records, use these approved local revisions on `main`.
The [evidence format][evidence-format] and [assignment][submission] define the files.

| Phase | Approved code revision | Missing files in the phase folder |
| --- | --- | --- |
| 04 | `7a211b62b9f5b80bda66d58da4a8b42e129530a9` | `human-gate.md`, `commit.txt` |
| 06 | `609d520bd4ab7704d8bb25b490152999a549dbcd` | `human-gate.md`, `commit.txt` |

Run these read-only checks from the main checkout before recording the local gates.
Expect clean `main` and the SHA above from the first three commands.
The final command returns 1 while the refs diverge.
Pause if the state has changed and reconcile the new refs before recording a gate.

```bash
git branch --show-current
git status --short
git rev-parse HEAD
git merge-base --is-ancestor main track-1
```

The earlier local approvals and the [separate Phase 4/5 packet][phase-45] still apply.
Phase 5 remains `REQUEST_CHANGES` and its current draft still needs a gold replay.
The archived 200 labels yielded researcher precision 47/47, recall 47/51 and
coverage 47/100.
Work precision, recall and F1 were undefined, and work coverage was 0/100.
The 100 work pairs were all distinct, and the 11 unlabeled supplement cases are out.
[Archived evaluation][gold].

## Controlled offline checks

- The old P06 solo check passed 128 Hadoop tests and failed four.
  Three tests crossed their 30-second limits and one J01 run returned false.
  J08 had written all 125,250 pairs, and J09 had completed four sets of receipts.
  [Prior timeout readback][timeout] and [historical J01 trace][hadoop-detail].
- The Hadoop owner passed 25 focused bridge, J01 and LinkJobs tests with WARN logging.
  Three serial deadline cases passed in 7.588, 5.112 and 6.949 seconds.
  One extra suite selected by the glob had no matching case and was ignored.
  The J01 throwable from the earlier failure remains unknown under P04-B11.
  Keep the Hadoop job ID and task diagnostics if it recurs.
  [Focused controls][hadoop] and [case evidence][hadoop-detail].
- The clean P06-only aggregate on `b3c16fd` passed 1,182, ignored four and failed zero.
  All 10 project runs passed, including Hadoop 132/132, Spark 19/19 and
  adversarial 14/14.
  It took 179 seconds with the standard dependency pin, logging and 30-second limits.
  Only Hadoop suite scheduling was changed, with a session-only serial setting.
  [Aggregate report][aggregate] and [host log][aggregate-log].
- The check marker is in the scratch archive and the Phase 5 drafts were excluded.
  The mixed worktree keeps its stale marker and draft source, build and docs.
  The workflow and release still need scoped review and integration.
  [Shared marker observation][marker] and [draft inventory][track-notes].

## Exact Spark compatibility evidence

The retained jar ran against upstream Spark 4.1.3, Scala 2.13.17, Hadoop 3.4.2
and Java 17.0.21.1 with the file-backed HDFS and S3 fixture connector.
J09 `run:22b222d5ff10d5ecc7464cbe28212054` supplied 20 verified objects.
Archived Phase 5 `run:ad8dbcdda0e404ce4076772009c3f6f7` supplied three decision files
with 47 accepted, 13 conflicting and 12 unresolved rows.
Those 23 input files totaled 131,645 bytes.
Spark run `run:4df43f6d94afdf269b1a291282195ac2` covered 1989 to 2026.
The independent mirror readback verified the jar, input inventory and all five
output controls, plus 677 indexed files, 3,431,614 bytes and 42 load manifests.
[Package and inputs][package] and [host receipt][receipt].

The SHA-256 values below identify the retained local run.
See the [host receipt][receipt] for the three decision and five output control hashes.

| Item | SHA-256 |
| --- | --- |
| Spark jar | `74a923768c7e342268adf79d71d2809359dd2def35e13aa2bc7d47523188312f` |
| J09 manifest | `08953d7d3ca42c0444b822f24c39e57305ed3e42901b07f380031342c2a2c0e1` |
| Input index | `3167fa987737410edd238c81d1a59efa17d223f66350df1e6b71d6e8e6df1df9` |
| Output index | `8f09c630f53034d207c931144a62b6d71922984ed9ecd0fb0f794f43669c3189` |

## Parked operations and owners

- P05-B7, human. The combined locked check and gold replay command was denied.
  The aggregate and gold replay for the Phase 5 drafts stay parked pending clearance.
  [Verbatim denial][p05-denial].
- P06-B2, human. The isolated workflow patch application check was denied.
  The patch awaits clearance before integration and review.
  [Verbatim denial and isolated validation][workflow].
- P06-B2, orchestrator. The optional build-owner `javap` probe was denied.
  The deadline timings and artifact readback remain available without that probe.
  [Verbatim denial][timeout].
- P06-B2, human. The optional cleanup probe hit the human-only script guard.
  The eventual setup approval still needs an approved teardown and retention path.
  [Verbatim denial][readiness].

## Release and AWS gates

- Build-engineer owns a source-controlled release build for Spark 4.1.3 and
  Scala 2.13.17, plus a reproducible assembly and exact jar digest.
  The repository build currently pins Spark 3.5.9.
  The retained jar used a scratch override and supplies offline compatibility evidence.
  An assignment or required-version deviation would need instructor approval.
  [Version ledger][ledger], [package][package] and [managed release][emr-release].
- Infra-engineer owns the workflow patch review, scoped setup design and staging role.
  Track 2 must integrate the approved change with its infrastructure base.
  A Spark-only proof consumes staged J09 and archived Phase 5 data.
  The proposed Hadoop mode executes J01 only.
  Hadoop-engineer owns the `BoundedDblpGraphPipeline` application and infra-engineer
  owns the eventual live route for J01, J07, J08 and J09 on pinned input.
  That live route needs its own review and run evidence.
  [Workflow scope][workflow-patch] and [local four-stage run][hadoop-detail].
- Under C13 the human signs the scoped setup plan SHA-256 and priced cost first.
  The staging writer and immutable release and input keys need separate approval.
  Bind the exact release, jar checksum, J09 and decision files and real inventory hash.
  The fixture inventory points at fixture URIs and needs regeneration for real S3.
  [C13][decisions] and [readiness and staging gaps][readiness].
- The human separately signs one run for the `course` environment, named account and
  profile in `us-east-2`, deployed state machine, fresh run ID and immutable artifacts.
  Record the exact SHA, estimate, incremental limit and remaining course balance.
  The $0.75 estimate assumes the existing foundation and NAT.
  A short-lived endpoint example gives $0.78, an illustrative figure.
  Endpoint persistence and deletion remain unverified.
  Infra-engineer owns scoped teardown design, and the course cleanup is human-only.
  The proposed $2 ceiling is procedural, and setup and retention require repricing.
  Managed EMR 8.2 and real S3 readback remain open, with zero AWS spend in this group.
  [Itemized proposal][launch] and [readiness][readiness].
- Deploy-engineer uses the approved runner from detached clean release R after the
  gate commit on `main` names R and the approved Terraform plan is deployed.
  The current wrapper has tracked mode `100644`, so launch the approved runner with
  `bash scripts/run-bounded-pipeline.sh` and the signed arguments.
  The wrapper polls for at most 30 minutes while the workflow can run for 45 minutes.
  Retain the execution ARN and reconcile that same execution to terminal status.
  Require observed cluster termination and independent output readback.
  [Launch procedure][launch-correction] and [poll and cleanup limits][launch].

[aggregate]: ../inbox/20261124T030942Z-build-engineer-P06-B2.md
[aggregate-log]: </tmp/scholarchain-t1-p06-controlled.0brFLl/controlled-serial-check.log>
[cutoff]: ../inbox/20261124T023850Z-documentation-engineer-P06-B2-cutoff.md
[decisions]: ../human-decisions-2026-11-23.md
[emr-release]:
 https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-spark820-release.html
[evidence-format]: ../README.md#human-gatemd
[evidence-index]: submission-evidence-index.md
[gold]: ../../../modules/entity-resolution/evaluation/p05-b5-reviewed-evaluation.md
[hadoop]: ../inbox/20261124T030250Z-hadoop-engineer-P06-B2.md
[hadoop-detail]: ../inbox/20261124T030151Z-hadoop-engineer-P06-B2-diagnosis-evidence.md
[launch]: ../inbox/20261124T022706Z-infra-engineer-P06-B2-launch.md
[launch-correction]: ../inbox/20261124T023255Z-infra-engineer-P06-B2-launch-correction.md
[ledger]: ../../../project/Versions.scala
[marker]: ../inbox/20261124T030350Z-hadoop-engineer-P06-B2-addendum.md
[p05-denial]: ../inbox/20261123T234350Z-entity-resolution-engineer-P05-B7.md
[package]: ../inbox/20261124T022538Z-build-engineer-P06-B2-inventory-bridge-handoff.md
[phase-45]: ../phase-05/gate-packet-codex-current.md
[readiness]: ../inbox/20261124T025554Z-infra-engineer-P06-B2-readiness.md
[receipt]: ../../../target/p06-b2-handoff/readback-evidence.json
[submission]: ../../spec/assignment.md#agent-generated-deliverable-evidence
[timeout]: ../inbox/20261124T025354Z-build-engineer-P06-B2-timeouts.md
[track-notes]: ../../../PROJECT_MEMORY.md#track-1-resume-handoff
[workflow]: ../inbox/20261124T022706Z-infra-engineer-P06-B2.md
[workflow-patch]: ../inbox/20261124T022706Z-infra-engineer-P06-B2-workflow.diff
