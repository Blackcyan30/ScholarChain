HARNESS: claude-code
MODEL: Sonnet 5.5, effort low (work order)

STATUS: FAILED
OWNER: experiment-engineer
WORK ORDER: P15-RUN-S, run p15-spark-100k-1
FILES CREATED: experiments/p15-spark-100k-1/raw/ (122 files: runner/ (attempt, manifest, pipeline, result json), cluster-summary.json, steps.json, execution-history-tail.json, emr-logs/ step and container logs)
FILES MODIFIED: none; REL status was empty before the run
COMMANDS RUN: cd REL; source toolchain/env.sh; PATH=<t2 phase-12-tools>:$PATH bash scripts/run-experiment.sh --course --execute --manifest <main>/docs/agent-runs/phase-15/approved/p15-spark-100k-1.json --run-gate docs/agent-runs/phase-15/human-gate.md --plan .../course-p15-6cc9fcf-c2.tfplan --deployment-receipt .../hadoop-6cc9fcf-c2.json; read-only aws emr describe-cluster, list-steps, list-clusters, s3 sync of logs, stepfunctions get-execution-history
TEST RESULTS: none
VALIDATION RESULTS:
- run-experiment.sh --execute - FAIL. Verbatim: "==> experiment failed: pipeline failed: FAILED; see evidence for its execution ARN". Workflow error PipelineFailedAfterTermination, version :7, execution scholarchain-course-bounded-pipeline:p15-spark-100k-1.
- Cause from the execution history: the Spark step (s-0793448CBT537NLY9JY, SparkExportMain) was still RUNNING (YARN app application_1796044764771_0001, last report 14:31:44Z) when the workflow hit States.Timeout; the step was CANCELLED ("Job terminated") and the cluster terminated. No Spark logic error appears in the step stderr tail; the cause of the slow run was not diagnosed.
- Cluster j-012568932YV76HLTLDLT (emr-spark-8.2.0, 1 primary + 1 core m6g.xlarge on demand): created 13:16:29Z, ready 13:20:44Z, ended 2026-11-30T14:32:17Z TERMINATED; up 4548 s (1.26 h); NormalizedInstanceHours 32. Estimated cost about $0.50 (2 x 1.26 h x about 0.19 per instance-hour plus EBS), an estimate not billing data, under the 1.05 limit.
- Active EMR clusters after the run: none.
- Nothing published: no vector documents, edges, components, communities, publication index or seal, load manifests, loadManifestsSha256 or vector line count. s3 ls of the publish prefix returned no objects.
ASSUMPTIONS: manifest path form as for -2 (approved path on main); gate repo-relative.
RISKS: About $0.50 spent for no result. The run was not retried (work order). A relaunch needs a new run ID and sign-off, and likely a look at why SparkExportMain exceeded the step window (spark-hadoop j09 input 1,404,602 records, 2 executors x 1 core x 2g). The REL attempt directory scripts/target/experiments/6cc9fcf.../p15-spark-100k-1 is kept untouched. Raw files here are uncommitted.
MANUAL ACTION REQUIRED: human and spark-engineer decide whether to diagnose the Spark job (executor sizing or partitions) before a new manifest and run ID.
BLOCKED-ON OWNER: spark-engineer (job runtime) with the human (new sign-off)
BLOCKED-ON EVIDENCE: "==> experiment failed: pipeline failed: FAILED; see evidence for its execution ARN" and the history event {"Error":"States.Timeout"}
NEXT GATE: human decision on a Spark rerun
