# Phase 13 work order: offline release rehearsal

Verbatim from the November 24 C14 direction in Track 1 `STATUS.md`.
See the Phase 13 section of [the assignment](../../spec/assignment.md).

```text
2. Close the offline Phase 12 and 13 work: re-review the new infrastructure changes and
   rehearse check, packaging, smoke, evidence archive and teardown from the clean
   checkout I created at ~/dev/ScholarChain-release. Teardown is automatic after
   evidence is archived: EMR auto-terminates, NAT is removed, ECS scales to zero, and
   Neptune is deleted (stopping it still bills storage and it restarts after 7 days).
   Test teardown for success, failure and a launch that never starts.
   CloudWatch: at most 3 dashboards of at most 50 metrics each, so they stay in the
   free tier, organized by purpose (service health for the Phase 14 smoke, pipeline,
   and elasticity for Phase 15). Create them once at deploy and keep them through the
   final run; export each as JSON and a screenshot into the evidence archive before
   cleanup deletes them.
   Then give me the command to merge track-1 into main and the gate-record command for
   Phases 5, 11 and 13, plus an updated Phase 12 record if its scope changed, and list
   any gate evidence that still needs AWS.
```
