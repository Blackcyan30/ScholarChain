# P15-T27: a second core node versus today's pair, and the primary node (infra-engineer)

Report: `20261130T150500Z-infra-engineer-P15-T27.md`.
This is read-only: no edits, no plan, and the only AWS call was a read of the vCPU quota.

## 1. What refuses a core count of 2 for the integrated Spark stage

The Terraform side has no binding, data fence or release-view field that carries the core count.
The scripts and the experiment contract refuse it in four places:

| Where | What it enforces | Change needed |
|---|---|---|
| `infra/terraform/environments/course/workflow.tf:241` | `Core` group `InstanceCount = 1` | a profile field (for example `spark_core_nodes`) used only by the integrated Spark stage |
| `scripts/lib/course_experiment.py:51, 75-76` | `FIXED_PAIR` `coreOnDemand` 1 is written into the attempt limits (`:575`) | capacity per experiment and mode: integrated Spark gets core 2 |
| `scripts/lib/course_experiment.py:440-445` | `check_fixed_capacity`: MASTER and CORE `InstanceCount == 1`, "expected one primary and one core instance"; refused before the launch (`:588`) | allow CORE 2 for the integrated Spark stage only |
| `scripts/lib/course_window.py:487-493` | experiment A (trace reuse) requires both integrated stages at `coreOnDemand == 1` and at the same capacity ("the integrated stages ran at different capacities") | a contract change: the Hadoop stage ran at 1 core, so A's fixed-capacity baseline would need a human ruling |
| `experiments/phase15-course/integrated.json:93`, `validate_drafts.py:76, 84` | `on_demand_core_nodes: 1` (experiment-engineer) | experiment-engineer changes it |

- Also unaffected: the `data_emr` fence (S3 keys only), `pipeline_run_binding`
  (`workflow.tf:147-170`, no capacity), the release graph view and the loader (they bind
  the run ID and SHAs), and the IAM launch conditions (tags and time only).
- vCPU quota: On-Demand Standard is 16 (read today); 3 x m6g.xlarge is 12, so it fits.
- Tests to change: the render tests (`test_only_the_burst_spark_stage...`, the cost test),
  `test_course_experiment.py`, `test_course_window.py`.

## 2. Cost

- Second core node: m6g.xlarge $0.154 plus EMR $0.0385 plus EBS about $0.0105 = about
  +$0.20 an hour; the stage costs $0.58 an hour instead of $0.386.
- Worst-case run limit with the 9600 s window: 2.83 h x 0.579 = 1.64, EBS 0.10, NAT 0.15,
  other 0.03 = 1.92, so the limit is 1.95 (against 1.40 for the pair).
- Expected cost is about flat: 6 executors over 16 partitions take 3 task waves
  instead of 6. If the step halves, the shorter hours offset the higher hourly rate.

## 3. The primary node

- EMR runs no YARN NodeManager on the primary node, so it cannot host executors.
  The one useful job it can take is the Spark driver: `--deploy-mode client` (`workflow.tf:89-90`).
- That frees the driver's 2432 MiB and 1 vCore on the core node, so 4 executors fit:
  4 x (2400m + 384) = 11136 of 11712 MiB, 576 spare. That is 33% more executors for $0.
- No script pins `--deploy-mode` or the executor flags (grep of `scripts/lib`), so it is a
  Terraform and render-test change only. Driver logs move from the first YARN container
  to the step stderr.
- Combined with a second core node and client mode: 8 executors.

## 4. Can it join commit X without another cycle?

- Terraform cycle: yes. A, B and C at X are unchanged in shape, and B's `data_emr` is the
  same; there is no extra plan or apply.
- Second core node: it adds 3 more files of scripts and contract code, the experiment-engineer
  files, their tests and a fresh review. It also changes experiment A's contract (the integrated
  stages at different capacities), which needs a human ruling. Expect about 45 to 60 min more
  before X merges.
- Client-mode driver plus 4 executors: it touches only `workflow.tf`, `emr.tf` and the render
  test, the files P15-T26 already changed, so it fits the same review as one small addendum
  (about 10 to 15 min).
- Cheapest correct option first: client mode with 4 x 1 core x 2400m on the pair ($0 more,
  run limit stays 1.40). Add the second core node only if spark-engineer's diagnosis says the
  stage is CPU-bound and the human accepts the experiment A ruling.
