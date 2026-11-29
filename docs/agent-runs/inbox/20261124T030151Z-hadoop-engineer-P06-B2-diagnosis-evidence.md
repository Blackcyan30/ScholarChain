# P06-B2 Hadoop diagnosis evidence

## Historical failure

Read-only archive `/tmp/scholarchain-t1-p06-clean-gate.HqAv77`.
The first `full-check.log` passed the three bridge cases then present, lines 928-930.
The retry `full-check-alone.log` failed the four-case suite at lines 169-179.
Its first bridge case failed after 2.408 seconds on 2026-11-24 UTC.
Hadoop totals for the retry were 128 passed and four failed, lines 77339-77350.
The archived Hadoop JUnit report preserves the wrapper stack and exact test timing.

The call path was `BoundedDblpGraphPipeline.run` -> `runJobs` -> `executeStage` ->
`DblpExtractJob.run` at line 127.
The J01 call to `job.waitForCompletion(false)` returned false.
The exception includes the ScholarChain run ID `run:846a3b4b82de1a5d84ed676032028e54`.
The wrapper drops Hadoop's job ID, status and task diagnostics.
It runs before J01 reconciles counters or writes a manifest.

The historical `$TMPDIR/bounded-dblp-graph6479453891500847942` workspace has a pinned
XML file with the exact expected sample SHA-256.
Its local-runner directory identifies `job_local433400436_0001`.
The J01 output directory is empty and the submit directory holds no job files.
Neither historical aggregate log contains this Hadoop job ID.
Hadoop's test classpath had no active SLF4J provider.
The adversarial project's DEBUG Hadoop lines cover different jobs.
The same retry's `$TMPDIR/bounded-dblp-cached-pairs5293165297307447478` committed
the same J01 run ID and finished J07, J08 and J09.
The failed job's internal phase and throwable are unknown.

The prior P04-B11 report records the same diagnostic gap for J01 and J04.
Its `scholarchain-track1-check.QcMwp4` archive was absent on this host.
The two earlier instrumented P04-B11 logs still exist under
`/tmp/p04-b11-20261123.SD4w8c` and `/tmp/scholarchain-p04-b11-aggregate.iPu0Ao`.
The invalid-recursive-boolean warning comes from an intentional configuration in
`LinkJobsSuite.scala:34` and also appears in passing J04 controls.

## Reproduction

New scratch archive `/tmp/scholarchain-t1-p06-b2-hadoop-diagnosis-20261124T0258Z`.
Its base is `66d4c6dc0c8969a8aa83270505510d0b10d925fd`.
The four Hadoop overlay files have the same SHA-256 hashes as the failed archive.
The archive `build.sbt` also matches the failed archive.
The probe reused the prior temporary `logback-test.xml` at WARN with stack traces.
C20 locked each invocation and the exit trap released it.

Both sbt runs loaded `toolchain/env.sh` and used `-Dsbt.task.cpus=1` with these
session-only settings:

```text
set hadoop / libraryDependencies += "ch.qos.logback" % "logback-classic" % "1.5.38" % Test
set hadoop / Test / unmanagedClasspath += Attributed.blank(file("<scratch archive>"))
```

The first invocation ran these test selectors and saved `bounded-bridge.log`:

```text
hadoop/testOnly *BoundedDblpGraphPipelineSuite *DblpExtractJobSuite *LinkJobsSuite
```

Exit 0, 25 passed, zero failed or ignored.
The exact P06 bridge case passed in 5.289 seconds and exercised fresh execution and
receipt-verified replay.
Standalone J01 passed 9/9 and LinkJobs passed 12/12.
Logback initialized and captured Hadoop warnings.
The historical LocalJobRunner failure did not recur.
JUnit XML is under `modules/hadoop/target/test-reports` in the scratch archive.

The second invocation added `set hadoop / Test / parallelExecution := false` and
ran `hadoop/testOnly` with the three suite selectors and their three `--tests`
selectors, in `deadline-serial.log`:

| Suite selector | Case selector | Historical case (s) | Serial case (s) |
|---|---|---:|---:|
| `*DblpXmlRecordReaderSuite` | `*every*possible*two-way*cut*` | 46.425 | 7.588 |
| `*TeamJobsSuite` | `*J08*streams*all*pairs*501-author*` | 32.092 | 5.112 |
| `*GraphExportSuite` | `*input*content*empty*pairs*explicit*extra*file*identity*` | 31.682 | 6.949 |

Exit 0 and three case passes, with the same 30-second time limits as the aggregate.
The graph suite glob also selected `StandaloneGraphExportSuite`, which had no matching
case and reported one ignore.
The serialized J08 case emitted and read back 125,250 pairs and one oversize team.
The three cases are sensitive to execution conditions.
The serial probe changes module load, suite scheduling and test logging together.
These results leave the relative impact of each factor unresolved.

## Bounded sample readback

`$TMPDIR/bounded-dblp-graph9557634024283690154/out/snapshot=dblp.sample` holds the
instrumented sample run whose counters and gzip partitions were read back.
Each row below identifies its `<run_id>/<job>/` under that base.
Mapper, shuffle and reducer contracts are in [JOBS.md](../../../modules/hadoop/JOBS.md).

| Job | Run ID | Reducers | Input / accepted / rejected | Gzip outputs and part counts |
|---|---|---:|---|---|
| J01-dblp-extract | `846a3b4b82de1a5d84ed676032028e54` | 2 | 25 / 24 / 1 | works 2, mentions 2, details 2, rejects 1 |
| J07-publication-team | `174ff1d3071ede3844848ade29d3eb13` | 2 | 24 / 24 / 0 | authorship 2, teams 2 |
| J08-coauthor-pair-expansion | `ed386ed6b7da2ff65b0d34e209eef795` | 0 | 15 / 15 / 0 | pairs 2 |
| J09-graph-candidate-export | `91455e4c31ad3c6573ead56c8006cb14` | 2 | 264 / 264 / 0 | works 2, mentions 2, authorship 2, teams 2, pairs 2 |

J01 consumes complete XML records by byte offset and reduces work or reject keys.
J07 takes JSON lines at byte offsets, reduces work or reject keys, and emits teams.
J08 maps JSON lines at byte offsets directly to named pair, oversize or reject outputs.
J09 maps JSON lines at byte offsets to type and stable ID keys and reduces by type.
J01, J07 and J09 use the shared hash partitioner on the full key.
The four stage counters show zero field drops and one total reject write.
J01 wrote 59 mentions, J07 wrote 59 authorships and 15 teams, and J08 wrote 107 pairs.
Both J08 and J09 contained 107 pair rows.
The largest team had eight researchers and its work emitted 28 pairs.
The four-stage bounded bridge has no blocking job.

## Diagnostic follow-up

The intermittent wrapper failure remains open under P04-B11.
An actionable observability change is to include Hadoop's job ID and available status
or task diagnostics in the J01 and J04 job-failure errors.
Retain one test-scoped WARN LocalJobRunner log for the next aggregate reproduction.
Capture the warning and throwable before any retry reuses the checkout.
The current evidence supports that diagnostic change and a scheduling experiment.
It supplies no deterministic production repair for the historical J01 failure.
