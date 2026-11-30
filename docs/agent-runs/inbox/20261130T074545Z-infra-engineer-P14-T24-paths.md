# P14-T24 answers: the ScholarChainRun tag, and the path after A' (infra-engineer)

Report: `20261130T074545Z-infra-engineer-P14-T24.md`.

## 1. ScholarChainRun on j-00956921DRGBBL6MPZHJ

- `workflow.tf:18-22`: `pipeline_launch_labels` adds `ScholarChainRun` only when
  `var.course_window_admission != null`.
- The C tfvars sets no admission; the admission belongs to the Spark window (B'' in the
  schedule), not to a Hadoop run.
- The live cluster tags (read-only `describe-cluster`) are exactly the five common tags plus
  `ScholarChainWorkflow`, which is what the code renders without an admission.
- So: no, it should not have carried it, and its absence is not a defect.
  A' does not add it, and must not.
- The tag that mattered was `for-use-with-amazon-emr-managed-policies=true`
  (P14-T23 part 2).
  A' adds it to `pipeline_launch_labels` and to the two RunJobFlow tag conditions in
  `pipeline_emr[0]`.
  The cluster definition that sends it lands only with C', because A' swaps in the
  disabled definition.

## 2. The path after A'

The pipeline refuses a binding whose revision is not the clean HEAD
(`phase12_ops.py:1035`), so both paths need B' at bd2e574.
One A/B/C cycle is about 85 minutes from A' to a running start (schedule section 6:
A' 01:30, B' 02:05, C' 02:32, start about 02:55).
Times below assume the A' apply lands about 08:00Z.

| | (a) sample rerun, then 100k | (b) straight to 100k |
|---|---|---|
| Applies | 6: A', B' sample, C', A'', B'' 100k, C'' | 3: A', B' 100k, C' |
| Staging | 1 (bd2e574 serves both) | 1 |
| Runs | 2: S3 sample, then integrated Hadoop | 1: integrated Hadoop |
| Integrated Hadoop starts | about 11:45Z | about 09:25Z |
| Extra money over (b) | about $0.60 worst case: EMR up to $0.46, NAT and IPv4 about 3 h at $0.05 | $0 |
| Integrated cost | $2.40 expected, $4.59 limit (schedule) | same |

- A validation failure like p14-hadoop-1 costs $0 (0 instance hours), so (b) risks one
  sitting, not money, on the unproved trust cause.
- The phase 14 gate needs EMR counters and logs and a smoke on loaded data; the
  integrated run gives both, and the schedule counts the 100,000-work load as meeting it.
  A sample run adds only a smaller copy of the same evidence.
- The sample buys early proof of the EMR launch path at $0.46 or less, but it does not
  prove anything the 100k run would not prove first.

Recommendation: (b).
It is the cheapest correct path, saves three applies and about 2 h 20 min, and keeps
(a) as the fallback: if the 100k Hadoop run fails after launch, A'' and a sample B'' are
still open from the same staging.
Cost of (b) through C': $0.05 A', $0.01 staging, about $0.05 each for B' and C' (NAT
time), then the integrated run.
