# Spark known-graph verification

The DBLP fixture has two three-author publications, one edge from the triangle to a
tail, one separate dyad and one singleton.
An earlier collaboration would shorten the tested path if the export included it.
A later collaboration joins the triangle and dyad in the comparison window.
The fixture authors and the identity decisions are synthetic.
The decisions reference the real mention IDs emitted by Hadoop for this fixture.
Run the fixture once with `decision_style=dblp` for native DBLP provenance and again
with `decision_style=scholarchain` for ScholarChain-generated decision provenance.
Each variant uses its own output directory and expects the same graph metrics.

Run from the repository root on the pinned local toolchain.
Keep the generated artifacts and event logs in the temporary directory for inspection.

```bash
source toolchain/env.sh
fixture=$(mktemp -d /tmp/scholarchain-p06-known.XXXXXX)
fixture=$(cd "$fixture" && pwd -P)
root=$(pwd -P)
oracle=tests/end-to-end/spark_known_graph.py
decision_style=dblp
driver='hadoop/Test/runMain scholarchain.hadoop.graphoutput.LocalBoundedPipeline'
scripts/locked-check.sh 'set hadoop / Test / run / fork := true' \
  "$driver --input $root/tests/end-to-end/spark-known-graph.xml \
   --output-base $fixture/hadoop"
j09=$(find "$fixture/hadoop" -type d -name J09-graph-candidate-export)
python3 "$oracle" decisions "$j09" "$fixture/decisions.ndjson" \
  --provenance "$decision_style" | \
  tee "$fixture/decisions.log"
ids=$(tail -n 1 "$fixture/decisions.log")
id_a=$(python3 -c 'import json,sys; print(json.load(sys.stdin)["A"])' <<< "$ids")
id_d=$(python3 -c 'import json,sys; print(json.load(sys.stdin)["D"])' <<< "$ids")
id_f=$(python3 -c 'import json,sys; print(json.load(sys.stdin)["F"])' <<< "$ids")
mkdir "$fixture/events"
producer='sparkAnalytics/Test/runMain scholarchain.spark.SparkExportMain'
args="--master local[2] --j09 $j09 --decisions $fixture/decisions.ndjson"
args="$args --bucket scholarchain-known-graph --start-year 2000 --end-year 2002"
args="$args --partitions 2 --code-version p06-t6-known"
scripts/locked-check.sh "$producer $args --output-root $fixture/spark \
  --path-pairs \"$id_d,$id_a;$id_f,$id_a\" --path-max-hops 2 \
  --comparison-start-year 2001 --comparison-end-year 2003 \
  --event-log-dir $fixture/events"
window=$(find "$fixture/spark" -type d -name window=2000-2002)
classpath=$(cat modules/spark/target/streams/test/fullClasspath/_global/streams/export)
python3 "$oracle" check "$window" --classpath "$classpath" \
  --j09 "$j09" --decisions "$fixture/decisions.ndjson"
```

The path bound should reject the same two-hop query when configured for one hop.
The public CLI exits nonzero with `path hop limit` and leaves no completed export.

```bash
if scripts/locked-check.sh "$producer $args --output-root $fixture/hop-limit \
     --path-pairs $id_d,$id_a --path-max-hops 1" > "$fixture/hop-limit.log" 2>&1
then
  printf '%s\n' 'Unexpected success with path bound 1' >&2
  exit 1
fi
if ! rg -q 'path hop limit' "$fixture/hop-limit.log"; then
  printf '%s\n' 'Missing path hop limit diagnostic' >&2
  exit 1
fi
if [[ -d "$fixture/hop-limit" ]]; then
  completed=$(find "$fixture/hop-limit" -name _SUCCESS) || exit 1
  if [[ -n "$completed" ]]; then
    printf '%s\n' 'Unexpected completed export after path rejection' >&2
    exit 1
  fi
fi
```

Replay a completed Spark export of the four-source sample with the independent
offline loader and physical artifact checks from Group 6A.
The sample production command is in the [Spark export contract][export].

```bash
scripts/locked-check.sh \
  "contractTests/Test/runMain scholarchain.contracts.SparkFixtureReplay $sample_window"
python3 tests/contracts/python/spark_fixture_physical.py "$sample_window" \
  --classpath "$classpath"
```

[export]: ../../modules/spark/EXPORT.md#reproduce-the-bounded-replay-fixture
