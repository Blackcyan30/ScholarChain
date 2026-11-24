# Step 7 Spark 4.1.3 pin

The human changed `Versions.spark` from 3.5.9 to 4.1.3 for EMR Spark 8.2.0.
The human made the edit because the dependency-updater role leaves major bumps to them.
The dependency-updater verified the edit and fresh C22 review approved the local pin.
It landed separately at `9b0c00a7d54846cc9f2d0e41b1163b4c792136d1`.
[Queued verification][verify].

## Queued results

Both scopes used the C23 queue for Spark tests, assembly, and the full check.

```sh
scripts/locked-check.sh 'sparkAnalytics/test' 'sparkAnalytics/assembly' check
```

| Verified scope | Spark | Assembly | Aggregate |
| --- | ---: | --- | --- |
| Isolated archive plus the manual pin | 19 passed | Exit 0 | 1,418 passed, 3 ignored |
| Worktree pin and P11 producer draft | 25 passed | Exit 0 | 1,424 passed, 3 ignored |

Both aggregates had zero failures.
The dependency-updater recorded the [worktree run][verify].
The orchestrator built the isolated archive and the fresh C22 reviewer read its results.
The archive base was `02ee268e8dd9ae9ecb1d80bdbd190d645c12764b`.
The archive's `project/Versions.scala` matches the file at the pin commit byte for byte.
The isolated test marker records 08:43:13 CST on November 24.
The retained module and contract reports contain 1,418 passes, three ignores,
and zero failures or errors.

## Package evidence and release boundary

- The isolated JAR is 10,936,197 bytes.
  SHA-256 `74a923768c7e342268adf79d71d2809359dd2def35e13aa2bc7d47523188312f`.
  `cmp` exited 0 against the retained preview. [Prior offline hash][offline].
- The combined JAR includes the pending Phase 11 producer's bytecode.
  SHA-256 `d87a01d3d35e65cb80bfed43990fab9c02d3f6eb45d01fcfaa730a830ea9cdfd`.
  [Queued worktree evidence][verify].
- The build resolved `spark-sql_2.13:4.1.3` and Scala 2.13.18.
  The isolated JAR includes Scala 2.13.18 and leaves Spark and Hadoop provided.
  EMR Spark 8.2.0 supplies Spark 4.1.3-amzn-0 and Scala 2.13.17.
  [Build evidence][verify], [EMR Spark 8.2.0][emr], and [offline replay][offline].
- The separate Hadoop J09 mode excludes Spark.
  The legacy optional Spark route still targets EMR 7.14.0 with Scala 2.12.18.
  Use of the new Spark JAR on that route remains an infra-engineer release issue.
  [EMR 7.14.0][legacy].

The C22 approval covers the local pin and package evidence.
Managed class loading and S3 execution remain unverified.
The earlier offline replay verified 677 artifacts and 42 manifests. [Replay][offline].
Managed rollout requires its own approved plan and run evidence.

## Optional local artifacts

These ignored paths identify the original checkout's retained outputs.
A fresh clone uses the tracked evidence links above and rebuilds from the pin commit
with the queued command if it needs the binaries and test reports.

| Retained output | Path relative to repository root |
| --- | --- |
| Isolated module reports | `target/c24-spark-pin-02ee268/modules/` |
| Isolated contract reports | `target/c24-spark-pin-02ee268/target/tests/` |
| Combined JAR | `target/jobs/sparkAnalytics-0.1.0-SNAPSHOT.jar` |

The two comparison JARs were retained at these optional local paths.

```text
target/c24-spark-pin-02ee268/target/jobs/sparkAnalytics-0.1.0-SNAPSHOT.jar
target/c24-p05-aggregate/target/jobs/sparkAnalytics-0.1.0-SNAPSHOT.jar
```

[verify]: ../inbox/20261124T143551Z-dependency-updater-C24-STEP7-VERIFY.md
[offline]: ../inbox/20261124T022538Z-build-engineer-P06-B2-inventory-bridge.md
[emr]: https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-spark820-release.html
[legacy]: https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-7140-release.html
