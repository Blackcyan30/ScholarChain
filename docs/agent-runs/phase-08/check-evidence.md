# Local check evidence

The orchestrator supplied the logs and reported successful exit for both checks.
These are selected lines from the logs, not complete raw logs.

## Committed source at 1e6bf7d

The source was a temporary archive of the committed tree, with profile unset.
The original log was `/tmp/scholarchain-t2-committed-check.log`.

```text
[info] Passed: Total 9, Failed 0, Errors 0, Passed 9
[info] Passed: Total 107, Failed 0, Errors 0, Passed 107
[info] Passed: Total 58, Failed 0, Errors 0, Passed 58, Ignored 1
[info] Passed: Total 351, Failed 0, Errors 0, Passed 351, Ignored 2
[info] markTestRun: 10 project test runs passed
```

## Reopened local candidates

The orchestrator reports a successful offline check with the live property and
dummy fixture values inherited, and a profile-unset dedicated suite check.
The [test report](../inbox/20261123T020114Z-test-engineer-P08-G2.md) and
[build addendum](../inbox/20261123T020129Z-build-engineer-P08-G2-G3-addendum.md)
describe the setup and discovery check.
The raw local logs are `/tmp/sc-t2-reopened-check.log` and
`/tmp/sc-t2-reopened-aws-skip.log`, respectively.
The former contains discovery output as well as the ordinary check.
Selected result lines follow.

```text
[info] Passed: Total 107, Failed 0, Errors 0, Passed 107
[info] Passed: Total 71, Failed 0, Errors 0, Passed 71, Ignored 1
[info] Passed: Total 9, Failed 0, Errors 0, Passed 9
[info] Passed: Total 355, Failed 0, Errors 0, Passed 355, Ignored 2
[info] markTestRun: 10 project test runs passed
[info] Passed: Total 1, Failed 0, Errors 0, Passed 1, Ignored 4
```

No AWS connection or provisioning was needed for this local reproduction.
The orchestrator reports no spend for it; paid live Phase 15 work remains parked.
These checks do not establish live service behavior or independent review approval.

## Resumed local check

The orchestrator reports exit zero for the combined check with inherited live opt-in,
valid-shaped dummy fixtures and credential and configuration files disabled.
Only the dedicated configuration discovered the live suite.
The raw logs are `/tmp/sc-t2-resume-final-check.log` and
`/tmp/sc-t2-resume-final-skip.log`.
Selected results are:

```text
[info] Passed: Total 107, Failed 0, Errors 0, Passed 107
[info] Passed: Total 9, Failed 0, Errors 0, Passed 9
[info] Passed: Total 72, Failed 0, Errors 0, Passed 72, Ignored 1
[info] Passed: Total 355, Failed 0, Errors 0, Passed 355, Ignored 2
[info] markTestRun: 10 project test runs passed
[info] Passed: Total 1, Failed 0, Errors 0, Passed 1, Ignored 4
```

The combined check covers the uncommitted G3 repair and committed G2 and build work.
The dedicated profile-unset check ignored all four live cases.
The orchestrator reports no AWS calls or cost for this local work.

## Final receipt repair check

The orchestrator reports exit zero for the offline check with inherited live opt-in
and dummy fixtures, and for the dedicated suite with its profile unset.
Raw logs are `/tmp/sc-t2-receipt-final-check.log` and
`/tmp/sc-t2-receipt-final-skip.log`.
Selected output:

```text
[info] Passed: Total 107, Failed 0, Errors 0, Passed 107
[info] Passed: Total 9, Failed 0, Errors 0, Passed 9
[info] Passed: Total 73, Failed 0, Errors 0, Passed 73, Ignored 1
[info] Passed: Total 355, Failed 0, Errors 0, Passed 355, Ignored 2
[info] markTestRun: 10 project test runs passed
[info] Passed: Total 1, Failed 0, Errors 0, Passed 1, Ignored 4
```

The orchestrator reports no live AWS calls or cost.

## Candidate worktree

The source included uncommitted G2 and G3 candidates and the profile was unset.
The original log was `/tmp/scholarchain-t2-final-review-check.log`.

```text
[info] Passed: Total 9, Failed 0, Errors 0, Passed 9
[info] Passed: Total 107, Failed 0, Errors 0, Passed 107
[info] Passed: Total 69, Failed 0, Errors 0, Passed 69, Ignored 1
[info] Passed: Total 353, Failed 0, Errors 0, Passed 353, Ignored 6
[info] markTestRun: 10 project test runs passed
```
