HARNESS: claude-code
MODEL: opus (claude-opus-5-5), effort high

My verdict is REQUEST_CHANGES, for one small leftover in F9: a comment that is not true.

**F9: OPEN, MINOR (infra-engineer).** The code is right; only the comment is wrong.
- Burst Spark renders `SpotTask` (TASK, SPOT, m6g.xlarge, count 0). Its limits are max 3, max core 1 and max On-Demand 1, so at most 2 Spot nodes. That is AWS Scenario 5 in managed-scaling-allocation-strategy.html.
- Baseline, integrated and every Hadoop stage render two groups and no scaling policy.
- `course_experiment` accepts only that exact group, and only for B. Its tests reject `False`, count 1, On-Demand, the wrong type and the wrong name.
- The comment at `workflow.tf:224` says "managed scaling only resizes groups that exist". AWS Scenario 4 says the opposite: "managed scaling creates a task group using Spot Instances when needed". The InstanceGroupConfig link it cites does not support the claim. Fix: say the explicit group makes the scale-out target certain. The test comment at `test_bounded_workflow_render.py:760` needs the same fix.

**Not confirmed:**
- No AWS doc says RunJobFlow or the Step Functions createCluster accepts count 0 at launch. InstanceGroupConfig gives no minimum.
- The docs do say a task group can be resized to 0 and kept (emr-manage-resize). Scenario 2 also says task nodes scale "between 0 to 18".
- Cheapest fallback: start with 1 Spot node at the On-Demand price cap, $0.2035/h, so at most $0.61 for 3 h. That fits inside the worst case already priced, which assumes 2 Spot nodes for the whole window, so it adds $0.

**R1: CLOSED.** The comment at `emr.tf:211` matches `accepted_floors`, and a test checks the values. The worst-case costs still hold: $3.506 burst and $16.03 combined.

**Regressions:** none found.

**Deferred:** `b-burst.json:27` still says `accepted_works_floor` 100000 (experiment-engineer). Nothing reads that field.

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P15-B1B3-INFRA-R2
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: git diff; curl of public AWS docs; unittest; terraform init/validate/fmt/test
TEST RESULTS: unittest discover - OK, 415 tests (skipped=3); terraform test - 18 passed, 0 failed
VALIDATION RESULTS: REQUEST_CHANGES (F9 comment); validate - Success; fmt -check - rc 0
ASSUMPTIONS: none
RISKS: count 0 is still unproven against AWS. My first Terraform call used a variable and the guard-ownership hook blocked it. I then ran the literal path, as the work order and the hook said.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: comment fix, then a re-review
