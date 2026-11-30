HARNESS: claude-code
MODEL: opus, effort high (rag-engineer, high tier)

Addendum to docs/agent-runs/inbox/20261130T205000Z-rag-engineer-P15-T71.md.
It records the Mac proof command the human asked for, and the full sbt check result.

Command for the Mac, run from /Users/talha/dev/ScholarChain-t1 (one line):

```text
eval "$(aws configure export-credentials --profile scholarchain-project --format env)" && source toolchain/env.sh && AWS_REGION=us-east-2 sbt -batch 'set rag / Test / run / fork := true' 'set rag / Test / run / javaOptions := Seq("-Xmx3g","-XX:+ExitOnOutOfMemoryError")' 'rag / Test / runMain scholarchain.rag.runtime.QueryLoadDiagnostic run=run:c328ffc9a8715ef1457d82ae4bd7c4fb metric=temporal-coauthorship-v1 from=1989 to=2026 snapshot=snapshot:dblp:2026-11-01 uri=s3://scholarchain-course-762197749394-us-east-2-graph/pipeline-work/p15-spark-100k-2/spark/run_id=c328ffc9a8715ef1457d82ae4bd7c4fb/window=1989-2026/_load-manifests.ndjson sha=9f2059e347b8aa64342b98be7e069ef2c31c2bca9f3486befb164a9079e98fee scope=metrics-only clientTimeoutMs=120100'
```

- The runMain compiles the working tree, so it runs the NEW BoundedGraphExport read path.
- clientTimeoutMs=120100 gives a 120 s attempt timeout, the same as service-engineer's replay client.
  The per-call cap stays 120 s within the 8 min deadline.
  Running again with clientTimeoutMs=3000 shows the client value now has an effect.
- Memory: sbt uses about 1.5 GB plus a 3 GB forked heap, which fits in 8 GB.
- Check metric and snapshot against SCHOLARCHAIN_GRAPH_CONFIG; they come from the export.
- Success prints `LOADED replayScope=MetricsOnly`.
  Failure prints `FAILED QueryIssue: ...` plus the first failing step.

What it proves, using the same read() as every shard:
- the _SUCCESS marker;
- the 34 MB index and the 322-entry load manifest;
- the _run-manifest snapshot and window checks;
- all 16 replay/runtime-metrics shards (the local manifest copy lists 16), decoded and checked in scope;
- the new timeouts and the chunked deadline read over the Mac link.

What it does not prove:
- the 16 replay/dynamodb shards and the 16 replay/graph shards (up to about 121 MB each);
- the time and byte budget at full scale;
- heap at full scale (6 to 7.5 GB);
- the 8 min deadline at ECS throughput;
- ProductionRuntime's new replay client wiring (service-engineer).

sbt check: pass or fail recorded in the digest. The fresh run started after the T71 edits.
