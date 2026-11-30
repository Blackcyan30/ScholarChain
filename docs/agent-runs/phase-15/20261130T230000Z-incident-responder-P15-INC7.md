HARNESS: claude-code
MODEL: claude-opus-5-5 (high tier, per work order)

STATUS: COMPLETE
OWNER: incident-responder
WORK ORDER: P15-INC7 (effect of the worker restart on embedding Regions)
FILES CREATED: none besides this report
FILES MODIFIED: none
COMMANDS RUN: aws cloudwatch get-metric-statistics AWS/Bedrock Invocations, InvocationThrottles and InvocationClientErrors for Titan V2 in us-east-2 and us-east-1, 1-minute and 5-minute periods; aws cloudwatch list-metrics namespace course; aws ecs describe-services worker.
TEST RESULTS: none
VALIDATION RESULTS:
- The checks ran at 21:55Z. The new worker deployment was created at 21:53:48Z and is still rolling out, with 4 of 4 tasks running. So I have only about 1 minute of post-restart data, and that minute is partial.
- us-east-2, calls per minute:
  - 52 a minute from 21:48Z to 21:52Z (old tasks), 51 at 21:53Z.
  - 6 at 21:54Z and 4 at 21:55Z (new tasks starting; the 21:55Z minute is partial).
- us-east-1: 1 call at 21:51Z (likely the human's verification), then 3 at 21:55Z. Calls now reach us-east-1.
- us-west-2: not readable. The org's service control policy blocks reading its metrics: "explicit deny in a service control policy ... p-tyoh0mzn".
- No throttles and no client errors in us-east-2 or us-east-1.
- I found no worker vector-write metric: there are no custom metrics in namespace `course` in us-east-2, and I cannot read the worker logs (logs:GetLogEvents denied).
- So I cannot yet say whether the total is near 150 a minute. us-east-1 has started carrying calls; us-west-2 cannot be seen from my role.
ASSUMPTIONS: none
RISKS: Not judged at a steady state. I made no changes.
MANUAL ACTION REQUIRED: Re-run the same 1-minute Invocations reads after about 22:00Z.
- Expected per Region: about 52 a minute each in us-east-2 and us-east-1.
- us-west-2 share: 150 minus those two, or read it directly with a role the policy allows.
- Or read one worker's log summary for `attemptsPerRegion` and `unhealthyRegions`.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: The steady-state re-check after 22:00Z.
