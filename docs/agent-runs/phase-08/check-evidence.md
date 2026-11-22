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
