# Phase 6A final v3 reproduction

This addendum supplies the exact local inputs and arguments for the accepted fixture
in the [Phase 6A run log](run-log-codex-6a.md).
The forked invocation appears on line 6 of the archived Spark log:
`/private/tmp/scholarchain-p06-export-v3.kpwNQw/run.log`.
See the [producer report][producer] for the observed result.

## Observed paths

- J09 base: `/private/tmp/scholarchain-p04-locale.pATlou/ordinary`.
- J09 suffix: `snapshot=dblp.sample/run_id=22b222d5ff10d5ecc7464cbe28212054/`
  followed by `J09-graph-candidate-export`.
- Output root: `/private/tmp/scholarchain-p06-export-v3.kpwNQw`.
- Event log directory: `/private/tmp/scholarchain-p06-export-v3.kpwNQw/events`.
- Export suffix: `run_id=43f9a07f25def8d752aa4e6f312d3e04/window=1989-2026`.

## Producer command

Run from the repository root using the completed J09 input above.
The recorded output root contains the completed run. For a cold replay, use a fresh
output root and create its `events` directory before invoking Spark.

```bash
source toolchain/env.sh
spark_j09=/private/tmp/scholarchain-p04-locale.pATlou/ordinary
spark_j09="$spark_j09/snapshot=dblp.sample/run_id=22b222d5ff10d5ecc7464cbe28212054"
spark_j09="$spark_j09/J09-graph-candidate-export"
spark_output=/private/tmp/scholarchain-p06-export-v3.kpwNQw
spark_events="$spark_output/events"
sbt -Dsbt.task.cpus=1 "sparkAnalytics/Test/runMain scholarchain.spark.SparkExportMain \
  --master local[2] --j09 $spark_j09 --output-root $spark_output \
  --bucket scholarchain-spark-fixture --start-year 1989 --end-year 2026 \
  --partitions 2 --code-version p06-local-v3 --event-log-dir $spark_events"
```

## Consumer replay

The [final T3 addendum][t3-final] applies the [recorded T3 commands][t3-commands]
with `fixture` set to the observed v3 output root plus export suffix above.
The final fixture had 29 load manifests.
The archived `_load-manifests.ndjson` SHA-256 is
`8f22938a4eebb45446c4fc900d17a58cf871a5c7474420b3abf56a8e62cdfef8`.

[producer]: ../inbox/20261123T172437Z-spark-engineer-P06-T2.md
[t3-final]: ../inbox/20261123T172210Z-test-engineer-P06-T3-addendum.md
[t3-commands]: ../inbox/20261123T170508Z-test-engineer-P06-T3.md
