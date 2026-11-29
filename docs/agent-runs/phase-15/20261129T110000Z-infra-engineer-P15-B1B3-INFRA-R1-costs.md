HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5), per the work order

# P15-B1B3-INFRA-R1 worst-case cost per profile

Prices are the STATUS.md Ohio table: the On-Demand primary plus core pair is $0.386/h
plus $0.021/h EBS ($0.407/h), one Spot node is priced at On-Demand ($0.193/h plus $0.0105/h
EBS = $0.2035/h) and NAT is $0.050/h.
Worst case means every execution runs to its Step Functions timeout, so the cluster is
billed for the whole window (the 1440 s termination task sits inside it).

| Profile | Hadoop window | Spark window | Total | Spot | EMR | NAT | EMR + NAT |
| --- | ---: | ---: | ---: | --- | ---: | ---: | ---: |
| baseline (A) | 6000 s | 4800 s | 3 h | none | $1.221 | $0.150 | $1.371 |
| integrated | 7200 s | 7200 s | 4 h | none | $1.628 | $0.200 | $1.828 |
| burst (B) | 7200 s | 10800 s | 5 h | 2 nodes, Spark only | $3.256 | $0.250 | $3.506 |

Burst arithmetic: Hadoop 2 h x $0.407 = $0.814; Spark 3 h x ($0.407 + 2 x $0.2035) = $2.442.

Before this repair (full window on both executions, both able to scale): integrated $6.51
and burst $8.14 for EMR alone.

## Against the budget table

| Row | Table assumed | Worst case now | Change |
| --- | ---: | ---: | ---: |
| A. Baseline | $1.50 | $1.371 | within the row |
| Integrated run | $3.69 | $1.828 of its $1.878 EMR and NAT share | within the row |
| B. Burst | $3.34 | $3.747 (the row's $0.241 other cost plus $3.506) | +$0.407 |
| Combined | $15.62 | $16.03 | +$0.41 |

The combined worst case of $16.03 is under the $20 planning limit and the $25 cap.
The test `test_worst_case_cost_of_all_planned_runs_stays_within_the_planning_limit` in
`scripts/tests/test_bounded_workflow_render.py` recomputes these figures from the rendered
timeouts and fails if the total passes $20.

## Cheaper options kept

- Integrated and baseline stay on the fixed pair; only the burst Spark stage scales out.
- Hadoop (one reducer) never gets Spot nodes in any profile.
- Step limits are the window minus 3000 s, so a stuck step ends and terminates the cluster
  before the window; typical runs are far below the worst case.
