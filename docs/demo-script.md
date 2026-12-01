# ScholarChain demo script

This is the script for the narrated demonstration video (deliverable D19).
It covers the 22 items of the [spec demonstration list][spec-demo], in spec order.
The spec sets no length or file format for the video in that section.
It says the demo must not rely only on prerecorded screenshots.
So items 11 to 16 are recorded live while the Phase 15 resources are up.

- Part A: record any time, no AWS needed.
- Part B: the live 45 minute window, after the last Phase 15 experiment and before the
  signed teardown ([recording window][window]).
- Part C: how to record on the Mac with Cmd+Shift+5.
- The table at the end lists all 22 items with their part, command and expected result.

Rules for every command here:
- "Observed" means documentation-engineer ran it on 2026-11-29 at `28c24aa` and saw the
  result written next to it.
- "Not yet observed" means documentation-engineer could not run it (most need the live
  Phase 15 resources), so the expected result is what the code and docs say.
- Run every sbt command through `bash scripts/locked-check.sh`, never plain sbt.
- The smoke token and the CA bundle path are typed off camera, never printed or shown.

## Part A: record any time (no AWS)

Open a terminal in `~/dev/ScholarChain-t1` (or the release checkout) and run
`source toolchain/env.sh` once, off camera.
Each item gives the command or file, what the viewer sees, and what to say.

### A1. Private repository structure (item 1)

```sh
git status --short --branch
git ls-tree --name-only HEAD
ls modules
```

- You see: the branch, the top-level folders (`modules`, `infra`, `datasets`, `scripts`,
  `docs`, `experiments`, `load-tests`) and the seven modules.
  Observed: `ls modules` and the folder list exist at HEAD.
- Say: "Okay so this is the private repo, it's one sbt build with seven modules.
  Like Hadoop, Spark, storage, RAG and the services each live in their own module."

### A2. Agent ownership map (item 2)

Open [docs/agents.md section 1][ownership] in the editor and scroll the table.
Then show the machine-read territory block in section 2 (line 108 onward).

- You see: one row per artifact class with exactly one owner.
- Say: "So every artifact class has exactly one owner agent.
  And the hooks read this territory block from disk, so it's not just a doc, it's
  actually enforced."

### A3. One agent role file (item 3)

Open [.agents/roles/service-engineer.md][role-src], then the generated
[.claude/agents/service-engineer.md][role-gen].

- You see: the role's name, description, `tools` fence and `tier: standard`.
  The second file is rendered from the first by `.agents/render.sh`.
- Say: "This is the service engineer role, basically the agent that owns the REST API.
  The roles are written once and rendered for both harnesses, so I never hand-edit the
  generated one."

### A4. A dangerous-command hook blocking a probe (item 4)

```sh
python3 -B .claude/hooks/test_guard_dangerous.py -v -k test_real_flags_still_block
python3 -B .claude/hooks/test_guard_dangerous.py -v \
  -k test_cleanup_execution_stays_blocked
```

Then open [.claude/hooks/test_guard_dangerous.py][guard-test] at line 109 to show the
probes, and [.claude/settings.json][settings] at line 131 to show the PreToolUse wiring.

- You see: `Ran 1 test ... OK` for each.
  The first test feeds 12 forbidden commands (force push, `--no-verify`, `rm -rf /` and
  others) as inert JSON and asserts exit 2, so nothing is executed.
  Observed: both tests pass (the full suite is 10 tests, OK, about 46 s).
- Say: "So these are safe probes, the hook only gets the command as JSON, it never runs
  it.
  Every one of them comes back exit 2, which means blocked."

### A5. Test-stop hook (item 5)

```sh
python3 -B .claude/hooks/test_verify_tests_ran.py
```

Open [.claude/hooks/verify-tests-ran.sh][stop-hook] and read its header comment.

- You see: `Ran 3 tests ... OK` (observed).
  The header says the Stop hook blocks a stop when source changed after the last
  `sbt check` marker.
- Say: "This is the stop gate, like if an agent changed Scala and didn't run the check,
  it can't just say it's done.
  It gets sent back to run `sbt check` first."

### A6. A phase report and a repair record (item 6)

Open [phase-11/phase-report-c14-offline.md][p11-report], then
[phase-11/repair-p11-f1.md][p11-repair].

- You see: the Phase 11 report and the repair record of finding F1 for the same
  workstream.
- Say: "So the test engineer found the defect, the owner repaired it, and a fresh
  reviewer closed it.
  Nobody approves their own work here."

### A7. A clean `sbt check` (item 7)

```sh
bash scripts/locked-check.sh check
```

- You see: the queue lines, then formatting, compile, module tests and local contract
  tests, ending in `[success]`.
  Observed on 2026-11-29 at `28c24aa`: exit 0, 14 test summaries with 0 failed, then
  `markTestRun: 10 project test runs passed` and `[success] Total time: 606 s`.
- Say: "This is the repo's definition of done, format, compile, all the tests and the
  contract tests, and it's clean."
- Tip: it takes minutes, so start it, pause the recording, and resume for the last lines.

### A8. Dataset manifest and actual source samples (item 8)

```sh
sed -n 1,40p datasets/dataset-manifest.yaml
ls datasets/samples/*
head -c 700 datasets/samples/dblp/dblp-sample.xml
shasum -a 256 datasets/samples/dblp/dblp-sample.xml
head -n 1 datasets/samples/openalex/openalex-works.jsonl | cut -c1-300
```

- You see: the manifest with sources, licenses and digests, and the DBLP, OpenAlex,
  ORCID, Crossref and linkage sample files.
  Observed: every sample path listed exists at HEAD.
- Say: "These are the real source samples, DBLP plus OpenAlex, ORCID and Crossref.
  The manifest pins each one by digest so we know exactly what went in."

### A9. Hadoop job execution evidence and counters (item 9)

Real EMR evidence, committed, no AWS call (run `p15-hadoop-100k-2`):

```sh
R=experiments/p15-hadoop-100k-2/raw
jq -r '.Cluster|.Id,.ReleaseLabel,(.InstanceGroups[]|[.InstanceGroupType,.InstanceType,.RequestedInstanceCount]|@tsv)' $R/cluster-summary.json
jq -r '.Steps[]|[.Name,.Status.State]|@tsv' $R/steps.json
cat $R/s3-curated/stages/J01-dblp-extract/_counters.json
cat $R/s3-curated/stages/J07-publication-team/_counters.json
cat $R/s3-curated/stages/J08-coauthor-pair-expansion/_counters.json
cat $R/s3-curated/j09/_counters.json
gzip -dc $R/emr-logs/steps/s-06131571FRYCVDULM1SX/controller.gz | tail -1
cat $R/s3-curated/_PUBLICATION_SUCCESS
```

- You see: cluster `j-0476320106TQFZCU2QHB`, `emr-7.14.0`, one primary and one core
  `m6g.xlarge`, and the step "Bounded DBLP J01 J07 J08 J09" COMPLETED.
- You see the counters: works 101,999 (J01 `WORKS_WRITTEN`), mentions 301,597 (J01
  `MENTIONS_WRITTEN`), teams 90,105 (J07 `TEAMS_WRITTEN`), coauthor pairs 609,304
  (J08 `EMITTED_PAIRS`) and rejects 30,632 (J01 `REJECTED_RECORDS`, of 132,631 input).
  The J09 export read and accepted 1,404,602 records with 0 rejects.
- You see the step log: "Step succeeded with exitCode 0 and took 490 seconds".
  The publication SHA is
  `ba24d73ab263f1f60e5ae40fc8f06ad34fd366c0727ca3eac7b9ddd2d0758d24`
  (the `_PUBLICATION_SUCCESS` file), and the index SHA `be4509d2...3259446` is inside it.
  (the `_PUBLICATION_SUCCESS` file), and the index SHA `be4509d2...3259446` is inside it.
- Note: the committed counter files exist for the four stages the step ran, J01, J07,
  J08 and J09; the other jobs of the chain ran inside them.
  The numbers come from the run report
  `docs/agent-runs/phase-15/20261130T123000Z-experiment-engineer-P15-RUN-H2.md`.
  Observed: the cluster, step and counter files were read on 2026-11-30 and match.
- Say: "This is the real EMR run, 101,999 works, 301,597 mentions, 90,105 teams, 609,304
  coauthor pairs, and 30,632 rejected records, all kept with their counters and logs."

Reproduce locally, any time:

```sh
bash scripts/locked-check.sh 'hadoop/testOnly *BoundedDblpGraphPipelineSuite'
```

Observed inside the A7 run: the suite passed 13 tests; the focused command alone is not
yet observed.

### A10. Spark job execution evidence and graph outputs (item 10)

Real EMR evidence for the integrated Spark run `p15-spark-100k-2` is filed.
Everything below is read from `experiments/p15-spark-100k-2/raw/` (same layout as the
Hadoop run above) and from the experiment report
`docs/agent-runs/phase-15/20261130T173500Z-experiment-engineer-P15-RUN-S2.md`.

| Value | Source file under `raw/` | Observed value |
|---|---|---|
| Cluster, release, nodes | `cluster-summary.json` | `j-0024586DJ4W50SFQTJF`, `emr-spark-8.2.0`, 1 primary + 1 core `m6g.xlarge` |
| Spark step and state | `steps.json` | `Approved bounded Spark analytics`, COMPLETED |
| Step run time | `steps.json` timeline | 10:36:40 to 11:04:52 CST, 28.2 min |
| Executors | `steps.json` args | `--num-executors 4`, driver on the primary |
| Vector documents | `s3-graph/_counters.json` | 734,551 total, 10,500 kept |
| Edges, nodes | `s3-graph/_counters.json` | 1,002,991 edges, 695,412 nodes |
| Components | `s3-graph/_counters.json` | 88,182 component sizes, largest 62 |
| Communities | `s3-graph/_counters.json` | 227,553 community sizes |
| Integrity violations | `s3-graph/_counters.json` | 0 |
| Index SHA-256 | `s3-graph/_publication-index.sha256` | `fef2f9bc...0e84853`, equal to the seal |

The publication prefix is
`s3://scholarchain-course-762197749394-us-east-2-graph/pipeline-work/p15-spark-100k-2/`
`spark/run_id=c328ffc9a8715ef1457d82ae4bd7c4fb/window=1989-2026/`.
The index file is 34,365,456 bytes and 220,290 lines (`s3-listing.txt`, `.linecount`).
The kept 10,500 documents are 3,500 each of researcher-profile, collaboration-path and
community-summary.

Be honest about one thing on camera.
The Spark step and the workflow both succeeded, but the experiment runner's local
readback refused the 34 MB index (its cap is 4 MiB) and reported
"oversized or incomplete Spark object _publication-index.ndjson".
The experiment engineer then hashed the index from S3 by hand and got the sealed SHA.
The cap fix is a separate commit, not yet made at the time of writing (hash to add).

What to put on screen, in this order:

```sh
python3 -B -c "import json;[print(s['Name'],s['Status']['State'],s['Status']['Timeline']['EndDateTime']) for s in json.load(open('experiments/p15-spark-100k-2/raw/steps.json'))['Steps']]"
cat experiments/p15-spark-100k-2/raw/s3-graph/_counters.json
cat experiments/p15-spark-100k-2/raw/s3-graph/_publication-index.sha256
```

Or the console pages (us-east-2): EMR, Clusters, `j-0024586DJ4W50SFQTJF`, Steps tab;
Step Functions, `scholarchain-course-bounded-pipeline`, execution `p15-spark-100k-2`
(graph view); S3, the publication prefix above.

Reproduce locally, any time:

```sh
bash scripts/locked-check.sh 'sparkAnalytics/test'
```

Observed inside the A7 run: `SparkExportSuite` passed 28 tests; the focused command is
not yet observed.

- Say: "Spark builds the coauthorship graph and the metrics, like degree, components,
  k-core.
  These are the outputs that get loaded into Neptune.
  This run took 28 minutes on four executors, and the index hash matches the seal."

### A16. Unsupported claim test, the fixture half of item 16

Record this right before or after Part B, so item 16 reads as one scene in the edit.

```sh
bash scripts/locked-check.sh 'rag/testOnly *GroundedAnswerSuite'
```

Open [GroundedAnswerSuite.scala][claim-test] at line 76 (test `1570`) and line 183
(test `1571`).

- You see: the suite passing.
  Test `1570` gives the verifier one cited count claim and the same claim with no
  citation, and asserts `Verified, Unsupported`; only the cited claim is published.
  Test `1571` asserts `Conflicting, Unsupported, Unsupported, PartiallySupported` for a
  plausible citation with a wrong count, subject or window.
  Inside the A7 run `GroundedAnswerSuite` passed 33 tests, 0 failed (observed); the
  focused command alone is not yet observed.
- Say: "So here's the unsupported claim test, same claim, one with a citation and one
  without.
  The one without evidence gets flagged unsupported and it never reaches the answer."

### A17. Reproduction scripts, agent replay and a clean-checkout bounded run (item 17)

Open [README.md][readme] at "Local quickstart", "Offline release rehearsal" and
"Reproducing the agentic workflow".
Then open the recorded clean-checkout run,
[phase-13/offline-release-rehearsal.md][rehearsal] and its output
[phase-13/output-offline-release-rehearsal.txt][rehearsal-out].

```sh
ls scripts
bash scripts/smoke-test.sh --help
```

- You see: the scripts folder, and the smoke help naming `--offline` and `--query`.
  The rehearsal record shows the clean checkout, `check.sh --clean`, `package.sh` and
  `smoke-test.sh --offline` with the exact revision and archive hash.
  Observed: `ls scripts` at HEAD; the help line is read from `scripts/smoke-test.sh`.
- Say: "Everything is scripted, you don't need to remember anything.
  And this is a clean checkout run from scratch, bounded, no AWS, with the hash of what
  it produced."

### A18. Terraform plan or deployed-resource evidence (item 18)

```sh
git show main:docs/agent-runs/phase-14/human-gate.md | sed -n 1,14p
ls infra/terraform/environments/course
```

Then open the S1 inventory read:

```sh
less docs/agent-runs/*/20261130T030951Z-deploy-engineer-P14-S1-R2-addendum.md
```

The glob finds it in `inbox/` today and in `phase-14/` after it is filed.

- You see: the signed `APPROVED-COMMIT`, `APPROVED-PLAN-SHA256` and cost lines of the
  latest signed sitting on `main`, and the inventory: ECS cluster
  `scholarchain-course-runtime`, three dashboards, the state machine.
  Observed: on 2026-11-29 the `main` gate showed the S2 lines for `034d2af`, and the
  addendum exists.
- Say: "Nothing in AWS is done by hand, it's all Terraform, and I sign the exact plan
  digest before anything gets applied.
  This is the signed plan and what actually got deployed."

### A21. One failure and recovery example (item 21)

The real failure and recovery is the Spark run, `p15-spark-100k-1` then `-2`.

- Failure: `p15-spark-100k-1` ran the Spark step on 2 executors until Step Functions
  hit `States.Timeout` at the 4200 s step.
  The step was cancelled, the cluster `j-012568932YV76HLTLDLT` terminated and nothing was
  published.
  Evidence:
  `docs/agent-runs/phase-15/20261130T134000Z-experiment-engineer-P15-RUN-S.md` and
  `experiments/p15-spark-100k-1/raw/`.
- Diagnosis: the spark-engineer found about 200,000 small files written to HDFS and then
  published to S3 one at a time, so the run could not finish even without the timeout.
  Evidence: `docs/agent-runs/phase-15/20261130T144500Z-spark-engineer-P15-T24.md` and its
  `-complexity.md`.
- Fix, with a throughput test: `76b58b1` (write and publish export files
  concurrently) and `60a0984` (4 executors, driver on the primary).
- Recovery: `p15-spark-100k-2` succeeded, step 28.2 min (see A10).

```sh
git show --stat --format='%h %s' 76b58b1 60a0984
```

- Say: "The first Spark run timed out and published nothing.
  We did not just give it more time.
  The Spark agent found the job wrote and published about 200,000 files one by one, fixed
  that, and the rerun finished in 28 minutes."
- Optional second example: the Phase 14 foundation apply that failed at 153 of 154
  resources on a dashboard label over 30 characters; fix `4341029` shortened it with a
  test (`git show --stat --format='%h %s' 083eb7a 4341029 94bb815`, reports
  `docs/agent-runs/*/20261130T022940Z-deploy-engineer-P14-S1.md` and
  `docs/agent-runs/*/20261130T030831Z-deploy-engineer-P14-S1-R2.md`).

### A22. Cleanup or resource inventory evidence (item 22)

Record this after the signed Phase 15 teardown.
Open the teardown receipt and the before and after inventory that deploy-engineer files
for the Phase 15 retirement (gap G2: path not known yet).
Then show the cleanup script's help text from your own shell; the script itself is
human-only and agents never run it.

- You see: ECS at zero, NAT and Neptune gone, EMR terminated, and the retained items with
  their cost.
  Not yet observed.
- Say: "After the runs everything shuts itself down, EMR terminates, ECS goes to zero,
  NAT and Neptune get deleted.
  This is the inventory before and after, so you can see nothing is left billing."

## Part B: live window (AWS up, 45 minutes)

Run this only inside the [recording window][window], after the last Phase 15 experiment
and before the signed teardown.
Every AWS command here is not yet observed.
The B16 test command is local and was observed.
Demo queries come after the experiments, so they never mix into D or E raw data.

Replanned on 2026-11-30 after the release at `950e631` and its query fixes.
What the live service can answer today:

- Neptune graph neighbors (B11), once the loader has verified its load.
  The graph service crash-looped on a missing cursor key in the shared secret; the key was
  added, and the service needs a fresh deployment to read it.
- Metric-based collaboration queries with evidence-backed claims (B11b, B14 to B16), for
  example "Who has the most distinct coauthors?".
  The live query runs with the metrics-only replay scope and the metric version
  `researcher-graph-analytics-v1`, so it answers over the Spark metric rows.
- Shortest paths and communities are not in the live query today.
  They are shown from the Spark export on S3 (BS), run `p15-spark-100k-2`.
  A per-kind reader that would serve them live is future work.

Items marked **[needs ingestion]** depend on today's embedding ingestion having filled
S3 Vectors.
Items marked **[needs loader]** depend on the Neptune loader rerun, which had ended
held-unknown at its first attempt (see the final report).
If a dependency did not complete, skip that item and say so on camera; never fake it.

### Minute budget

| Step | Items | Minutes |
| --- | --- | ---: |
| B0 preflight (off camera) | none | 4 |
| B11 Neptune graph neighbors [needs loader] | 11 | 5 |
| B11b metric query | 14 | 3 |
| BS Spark path and community outputs from S3 | 10 | 3 |
| B12 DynamoDB record | 12 | 3 |
| B13 S3 Vectors query [needs ingestion] | 13 | 4 |
| B14 full user query | 14 | 4 |
| B15 evidence and explain | 15 | 4 |
| B16 live claim verification | 16 | 5 |
| B19 elasticity dashboard | 19 | 4 |
| B20 scale-out and scale-in | 20 | 3 |
| Slack | | 3 |
| Total | | 45 |

### B0. Preflight (off camera, 4 minutes)

Pause the recording or do this before you start it.
Your public IP must still be the signed ingress CIDR, or the load balancer drops you.

```sh
cd ~/dev/ScholarChain-t1
export AWS_PROFILE=scholarchain-project AWS_REGION=us-east-2 AWS_PAGER=""
export CURL_CA_BUNDLE='<CA bundle path>'
export SCHOLARCHAIN_SMOKE_BEARER_TOKEN="$(aws secretsmanager get-secret-value \
  --secret-id '<smoke token secret ARN from STATUS.md>' \
  --query SecretString --output text)"
SC_ORIGIN="https://$(aws elbv2 describe-load-balancers \
  --names scholarchain-course-runtime --query 'LoadBalancers[0].DNSName' --output text)"
demo=$(mktemp -d)
sc_api() {
  printf 'Authorization: Bearer %s\n' "$SCHOLARCHAIN_SMOKE_BEARER_TOKEN" |
    curl --disable --silent --show-error --proto =https --max-time 25 \
      --cacert "$CURL_CA_BUNDLE" --header @- "$@"
}
sc_post() {
  sc_api --request POST --header 'Content-Type: application/json' \
    --header "Idempotency-Key: demo-$(date -u +%Y%m%dT%H%M%SZ)-$1" \
    --data-binary "$2" "$SC_ORIGIN/v1/query"
}
sc_field() { python3 -c 'import json,sys
d=json.load(open(sys.argv[1]))
for k in sys.argv[2].split("."):
    d=d[int(k)] if k.isdigit() else d[k]
print(d)' "$@"; }
curl --silent --cacert "$CURL_CA_BUNDLE" "$SC_ORIGIN/healthz"
curl --silent --cacert "$CURL_CA_BUNDLE" "$SC_ORIGIN/readyz"
sc_post warm '{"question":"Who has the most distinct coauthors from 1989 to 2026?",
  "retrieval":{"mode":"graph-only"}}' > "$demo/warm.json"
node=$(sc_field "$demo/warm.json" answer.researchers.0.researcherId)
warm_query=$(sc_field "$demo/warm.json" queryId)
```

- This reads the token the same way the smoke does: it lives only in
  `SCHOLARCHAIN_SMOKE_BEARER_TOKEN`, and curl gets the header on stdin, so it never
  shows in the process list or on screen.
  The read itself is the same `secretsmanager get-secret-value --query SecretString`
  call that `load-tests/phase15-query-load/loadgen.py` makes.
- `--cacert "$CURL_CA_BUNDLE"` is the `--cacert <CA bundle path>` rule of P15-B1: the ALB
  certificate is self-signed, so the system trust store rejects it.
- Expect `{"status":"ok"}` and `{"status":"ready"}`.
- A sync query answers 200, or 202 while pending; on 202, read
  `sc_api "$SC_ORIGIN/v1/jobs/<jobId>/result"` after a few seconds.
- If `answer.researchers` is empty, take a researcher ID from a cited evidence record
  instead (`sourceRecordId` in item 15).
- The warm query is a metric question, so it needs only the Spark metric rows, not the
  ingestion and not the loader.
  If it returns 503, the query task is not ready; check `/readyz` before going on.
- Also run the B16 `locked-check.sh` test command once here, so it is warm on camera.

### B11. Neptune graph neighbors (item 11, 5 minutes) [needs loader]

The graph routes read Neptune live, so they work only after the loader has verified its
load and the graph service runs with the cursor key.
Check first, off camera: `sc_api "$SC_ORIGIN/v1/graph/nodes/$node"` must answer 200.
A 404 or 503 means the load or the service is not ready; skip B11 and say so.

```sh
aws neptune describe-db-clusters \
  --query 'DBClusters[].{id:DBClusterIdentifier,status:Status,engine:Engine}'
sc_api "$SC_ORIGIN/v1/graph/nodes/$node" | python3 -m json.tool
sc_api "$SC_ORIGIN/v1/graph/nodes/$node/neighbors?depth=1&limit=10" \
  | python3 -m json.tool | head -60
```

Then open [NeptuneGraphBrowser.scala][neptune-browser] at lines 146 and 185.
These are the two parameterized openCypher templates the `/v1/graph` routes run.
Node read, `NodeQuery`, lines 146 to 150 (leading indentation removed):

```scala
private val NodeQuery =
  """MATCH (n)
    |WHERE id(n) = $nodeId AND coalesce(n.graphRunId, n.runId) = $runId
    |RETURN id(n) AS nodeId, labels(n) AS nodeClasses, properties(n) AS properties
    |LIMIT 2""".stripMargin
```

Neighbors, the string `Neighborhood.statement` (line 185) returns, lines 190 to 208
(indentation removed):

```scala
s"""MATCH (origin) WHERE id(origin) = $$nodeId
|  AND coalesce(origin.graphRunId, origin.runId) = $$runId
|MATCH p=(origin)-[*1..$depth]-(n)
|WHERE id(n) <> $$nodeId AND id(n) > $$afterId
|WITH n, length(p) AS depth, nodes(p) AS vertices, relationships(p) AS hops
|WHERE size([v IN vertices WHERE coalesce(v.graphRunId, v.runId) = $$runId]) = depth + 1
|  AND size([i IN range(0, depth - 1) WHERE type(hops[i]) IN $$edgeTypes
|    AND coalesce(hops[i].graphRunId, hops[i].runId) = $$runId$orientation]) = depth
|WITH n, min(toString(depth) + ':' + join([r IN hops | id(r)], ',')) AS winner
|ORDER BY id(n) LIMIT ${limit + 1}
|WITH n, split(substring(winner, 2), ',') AS edgeIds
|UNWIND range(0, size(edgeIds) - 1) AS position
|MATCH (source)-[r]->(target) WHERE id(r) = edgeIds[position]
|  AND coalesce(r.graphRunId, r.runId) = $$runId
|WITH n, position, {edgeId: id(r), fromId: id(source), toId: id(target),
|  edgeType: type(r), properties: properties(r)} AS edge ORDER BY id(n), position
|WITH n, collect(edge) AS chosen
|RETURN {nodeId: id(n), nodeClasses: labels(n), properties: properties(n)} AS node,
|  chosen AS path, id(n) AS sortId ORDER BY sortId""".stripMargin
```

- `$nodeId` and `$runId` in `NodeQuery`, and `$$name` in the interpolated neighbors
  string, are openCypher parameters (`nodeId`, `runId`, `afterId`, `edgeTypes`).
  They are sent as JSON parameters, never spliced into the text.
  `$depth`, `${limit + 1}` and `$orientation` are bounded, validated values.
- Line 133 sends each statement through `executeOpenCypherQuery` with the prefix
  `USING QUERY:TIMEOUTMILLISECONDS <ms>`.

Neptune load status, from the loader rerun with the 60 second submit timeout (the first
attempt ended `held-unknown` and was ruled by the human not to have loaded anything).
The loader launcher writes its receipt to
`target/deploy-engineer/p14/loader.json` (one `loader.task-N.json` per launch attempt
next to it).
Open it with this local read, no AWS call:

```sh
python3 -I -c 'import json,sys
last=json.load(open(sys.argv[1]))["attempts"][-1]["loader"]
print(last["outcome"], last["loadId"], last["loadStatus"])' \
  target/deploy-engineer/p14/loader.json
```

- You see: the cluster `available`; the researcher node; up to 10 coauthor neighbors
  with their paths and a `nextCursor`; the two templates; then `verified <loadId>
  LOAD_COMPLETED` from the loader receipt.
- `loadStatus` is the field of the loader's one outcome document
  (`modules/services/src/main/scala/scholarchain/services/runtime/`
  `NeptuneLoadCommand.scala` line 153).
  `scripts/lib/phase12_ops.py` line 917 accepts only `verified` and `LOAD_COMPLETED`.
- If the loader did not write a `verified` receipt, skip the load status line and say so
  on camera.
- Say: "So this goes through the API to Neptune, it's this openCypher query on the real
  graph, and the loader says the load completed.
  Like these are this researcher's actual coauthors, one hop out."

### B11b. Metric-based collaboration queries (item 14, 3 minutes)

These need only the Spark metric rows, so they work without the loader or the ingestion.

```sh
sc_post m1 '{"question":"Who has the most distinct coauthors from 1989 to 2026?",
  "retrieval":{"mode":"graph-only"}}' > "$demo/m1.json"
python3 -m json.tool "$demo/m1.json" | head -60
sc_post m2 '{"question":"Who publishes with the largest teams from 1989 to 2026?",
  "retrieval":{"mode":"graph-only"}}' > "$demo/m2.json"
python3 -m json.tool "$demo/m2.json" | head -60
```

- You see: for each question an answer summary, the ranked researchers, and claims with
  `verificationStatus` and `evidenceIds`.
  Both questions use the published window 1989 to 2026; the export has no other window.
- The second question is the largest-team measure of research question 1; if the planner
  abstains on it, say so and keep the first answer.
- Say: "These are the metric questions. The numbers come from the Spark metric rows, and
  every claim carries the evidence it was checked against."

### BS. Spark path and community outputs from S3 (item 10, 3 minutes)

Path and community views are not in the live query today (see the top of Part B), so
show what Spark published for run `p15-spark-100k-2`.

```sh
python3 -B -c "import json
c=json.load(open('experiments/p15-spark-100k-2/raw/s3-graph/_counters.json'))
for k in ('path-evidence','path-queries','component-sizes','community-sizes',
          'cross-community-edges','bridges'): print(k, c[k])"
prefix=s3://scholarchain-course-762197749394-us-east-2-graph
prefix=$prefix/pipeline-work/p15-spark-100k-2/spark
prefix=$prefix/run_id=c328ffc9a8715ef1457d82ae4bd7c4fb/window=1989-2026
aws s3 ls "$prefix/parquet/path-evidence/" | head -5
aws s3 ls "$prefix/parquet/community-memberships/" | head -5
```

- You see: the counters (observed in the committed raw file: 209,408 path-evidence rows,
  0 path queries, 88,182 component sizes, 227,553 community sizes, 395,953 cross-community
  edges, 297,590 bridge rows), then the Parquet parts of both outputs in S3.
  The listing is not yet observed; if your role cannot list the graph bucket, use
  `experiments/p15-spark-100k-2/raw/s3-listing.txt`, which holds the same 16 parts for
  each.
- Say: "Spark also stores the path evidence and the community memberships. The live
  query does not read those two yet, so here they are straight from S3. The run had no
  path queries configured, so these are evidence rows, not answered paths."

### B12. DynamoDB run or query record (item 12, 3 minutes)

```sh
aws dynamodb get-item --table-name scholarchain-course-query-session \
  --key "{\"pk\":{\"S\":\"$warm_query\"},\"sk\":{\"S\":\"audit-v1\"}}" \
  --query 'Item.payload.S' --output text | python3 -m json.tool | head -50
aws dynamodb get-item --table-name scholarchain-course-query-session \
  --key "{\"pk\":{\"S\":\"$warm_query\"},\"sk\":{\"S\":\"service-query-v1\"}}" \
  --projection-expression 'pk, sk, revision'
```

- You see: the query audit record for the warm query: plan, stages, retrieval modes,
  prompt and model versions and `claimStatuses`; then the session row with its revision.
- Key layout source: `DynamoQueryAuditWriter` writes `pk` = query ID, `sk` = `audit-v1`
  (`modules/rag/src/main/scala/scholarchain/rag/runtime/QueryAudit.scala` line 114).
- Say: "Every query leaves a record in DynamoDB, the plan, the stages, which prompt and
  model versions ran.
  So you can go back and see exactly how an answer was made."

### B13. S3 Vectors query returning source pointers (item 13, 4 minutes)

**[needs ingestion]** Skip this item if the ingestion did not finish filling the index.

```sh
sc_post vec '{"question":"Which papers discuss distributed consensus or recovery?",
  "retrieval":{"mode":"vector-only","vectorLimit":5}}' > "$demo/vec.json"
python3 -m json.tool "$demo/vec.json" | head -40
vec_query=$(sc_field "$demo/vec.json" queryId)
sc_api "$SC_ORIGIN/v1/explain/$vec_query" | python3 -m json.tool | grep -A8 '"indexes"'
sc_api "$SC_ORIGIN/v1/queries/$vec_query/evidence" | python3 -m json.tool | head -40
aws s3vectors list-vectors \
  --vector-bucket-name scholarchain-course-762197749394-vectors \
  --index-name paper-abstract-v1 --return-metadata --max-items 3
```

- You see: the vector-only answer, the explain record naming the S3 Vectors indexes it
  queried, the evidence bundle with `sourceUri` and `sourceRecordId`, and three stored
  vectors whose metadata carries `textS3Uri`, `source`, `runId` and `sourcePointersHash`.
- If `paper-abstract-v1` lists nothing, run `aws s3vectors list-indexes` with the same
  `--vector-bucket-name` and use the index that Phase 15 ingestion filled.
- A vector-only question can abstain; then the explain and `list-vectors` lines still
  show the index and the source pointers.
- Say: "This one only uses S3 Vectors, no graph.
  And every hit points back to the source, like the S3 object of the text and the run
  that made it."

### B14. A complete user query through the API (item 14, 4 minutes)

The pinned D cohort question `DQ-04` asks for 2010 to 2019, but the only published
window is 1989 to 2026, so the live question below uses that window.
Fused retrieval needs the vectors **[needs ingestion]**; without them use
`"mode":"graph-only"` and say so.

```sh
sc_post q14 '{"question":"Who has the most distinct coauthors from 1989 to 2026?",
  "retrieval":{"mode":"fused"}}' > "$demo/q14.json"
python3 -m json.tool "$demo/q14.json"
q14=$(sc_field "$demo/q14.json" queryId)
ev14=$(sc_field "$demo/q14.json" claims.0.evidenceIds.0)
```

- You see: HTTP 200 with `queryId`, `answer.summary`, `answer.researchers`, `claims` each
  with `verificationStatus` and `evidenceIds`, and `links.explain`.
  The question is `DQ-04` of the pinned D cohort
  (`load-tests/phase15-query-load/d-query-cohort.json`) moved to the published window.
- Say: "Okay so this is the full thing, a real question, fused retrieval, graph plus
  vectors, and the model writes the answer.
  But every claim comes back with its evidence IDs, so nothing is just made up."

### B15. Evidence and explain endpoints (item 15, 4 minutes)

```sh
sc_api "$SC_ORIGIN/v1/evidence/$ev14" | python3 -m json.tool
sc_api "$SC_ORIGIN/v1/explain/$q14" | python3 -m json.tool | head -80
```

- You see: the evidence record with `evidenceId`, `sourceUri` and `sourceRecordId`; the
  explain record with the plan, `retrievalModes`, `stagesExecuted` with latencies,
  `indexes`, `promptVersions`, `modelVersions` and per-claim `verificationStatus`.
- Say: "So I can click through any claim to the exact source record.
  And explain shows the whole plan, which stages ran, how long each took, which model."

### B16. Claim verification behavior, live (item 16, 5 minutes)

Warm the test off camera in B0 once: run the `locked-check.sh` command below a single
time before you start recording.
Warm, it took 6 seconds wall time (observed); a cold start that compiles first takes
longer.

First the live query from B14 and its explain statuses:

```sh
python3 -c 'import json,sys
for c in json.load(open(sys.argv[1]))["claims"]:
    print(c["verificationStatus"], c["evidenceIds"])' "$demo/q14.json"
sc_api "$SC_ORIGIN/v1/explain/$q14" | python3 -c 'import json,sys
for c in json.load(sys.stdin)["verificationStatus"]:
    print(c["status"], c["claimId"], c["evidenceIds"])'
```

- You see: every published claim is `VERIFIED`, each with its evidence IDs, in both the
  answer and `/v1/explain`.
- The verifier publishes only claims it rebuilt from a matching evidence fact, and marks
  them `VERIFIED` (`modules/rag/src/main/scala/scholarchain/rag/runtime/`
  `ClaimVerificationAgent.scala` line 116).
  `/v1/explain` lists the published claims only
  (`modules/services/src/main/scala/scholarchain/services/read/ReadDocuments.scala`
  line 290).

Then the claim verification test, live on camera (local, no AWS):

```sh
bash scripts/locked-check.sh 'rag/testOnly scholarchain.rag.runtime.GroundedAnswerSuite -- -v "*forged claim proposed by the Luna model is dropped by verification"'
```

- You see: `+ a forged claim proposed by the Luna model is dropped by verification`, then
  `[info] Passed: Total 1, Failed 0, Errors 0, Passed 1` (observed, exit 0).
- The test ([GroundedAnswerSuite.scala][claim-test] line 1181) has the model propose a
  count of 999 that no evidence backs, and asserts that neither the answer nor any claim
  contains it.
- Use `-v "*<name>"`, not `-z "<name>"`: under MUnit `-z` matched no test (observed
  `Ignored 1`, `Total 0`).

Then the audit record, which keeps the status of every proposed claim:

```sh
aws dynamodb get-item --no-cli-pager --table-name scholarchain-course-query-session \
  --key "{\"pk\":{\"S\":\"$q14\"},\"sk\":{\"S\":\"audit-v1\"}}" \
  --query 'Item.payload.S' --output text | python3 -c 'import json,sys
s=json.load(sys.stdin)["claimStatuses"]
print(s)
print("not published:", sum(1 for x in s if x != "VERIFIED"), "of", len(s))'
```

- You see: the `claimStatuses` list, one status per claim the model proposed,
  `UNSUPPORTED` and `CONFLICTING` included, and how many of them were not published.
- Key: `pk` = query ID, `sk` = `audit-v1`
  (`modules/rag/src/main/scala/scholarchain/rag/runtime/QueryAudit.scala` line 114).
  The list is written from the verifier's result
  (`modules/rag/src/main/scala/scholarchain/rag/runtime/QueryWorkflow.scala` line 605).
- It is a list, not a counter; the count above is computed on screen from it.
  If the model proposed only supported claims, every entry is `VERIFIED`; the forged
  claim test is the deterministic unsupported case.
- There is no CloudWatch metric for dropped or unsupported claims; the service metrics
  are `ApiErrors`, `VectorWrites`, `VectorQueryDurationMs`, `VectorRejected`,
  `VectorRetries`, `QueryDurationMs` and `QueryErrors`.
- Say: "The verifier checks every claim against the evidence before it goes out.
  Here the model made up a number, and the test shows it never reaches the answer.
  And the audit in DynamoDB keeps every claim's status, so you can see what got dropped."

### B19. CloudWatch elasticity dashboard (item 19, 4 minutes)

Open the CloudWatch console in us-east-2, Dashboards, `scholarchain-course-elasticity`,
time range covering the Phase 15 runs; then `scholarchain-course` and
`scholarchain-course-pipeline`.

```sh
aws cloudwatch list-dashboards --dashboard-name-prefix scholarchain-course
```

- You see: the three dashboards (names from the S1 inventory); EMR capacity, ECS task
  counts, SQS backlog and age, DynamoDB usage, workflow outcomes.
- Say: "This is the live elasticity dashboard.
  You can see the queue backlog go up during ingestion and the workers follow it."

### B20. Scale-out and scale-in evidence (item 20, 3 minutes)

```sh
aws application-autoscaling describe-scaling-activities --service-namespace ecs \
  --resource-id service/scholarchain-course-runtime/worker --max-items 10 \
  --query 'ScalingActivities[].[StartTime,Description,StatusCode]' --output table
aws ecs describe-services --cluster scholarchain-course-runtime \
  --services query worker --query 'services[].[serviceName,desiredCount,runningCount]'
```

- You see: worker activities from 0 to 1 (wake), 1 to 2 (backlog) and back down on
  drain, with UTC times; then the current counts.
- Say: "So here's the actual scale-out and scale-in, with timestamps.
  The worker woke up from zero, went to two, and came back down when the queue drained."

### When the live part ends

Stop the recording and type "recording done" to the orchestrator.
Only then does the signed teardown start ([recording window][window]).
Unset the secrets in the shell:
`unset SCHOLARCHAIN_SMOKE_BEARER_TOKEN CURL_CA_BUNDLE`.

## Part C: how to record

1. Before you start: close notifications (Focus, Do Not Disturb), close other windows,
   and check the token and CA path are set off camera (B0).
2. Terminal: font size 18 or more, a dark or light theme with high contrast, window
   about 120 columns by 35 rows, and nothing personal in the prompt.
   Put the editor on the left and the terminal on the right, or use one full-screen
   window and switch with Cmd+Tab.
3. Press Cmd+Shift+5.
   Pick "Record Selected Portion" and drag the box around the terminal and editor.
4. Click Options: Microphone, pick your mic (MacBook Pro Microphone if nothing else);
   Save to, pick Desktop or Movies; Timer, 5 seconds; turn on "Show Mouse Clicks".
5. Click Record.
   Stop with the stop button in the menu bar, or Cmd+Ctrl+Esc.
   The file saves as `Screen Recording <date> at <time>.mov` in the folder you picked.
6. One take per part: one file for Part A (pause between items is fine), one file for
   the 45 minute Part B window.
   A16 can be its own short file to cut into B16.
7. If a live command fails on camera: keep recording, read the error out loud, and say
   what it means.
   Rerun it once.
   A 202 is not a failure, read the job result.
   If it fails again, move on to the next item and come back in the slack time.
   A real error with a trace ID is also evidence (item 21), so never cut it out to hide
   it.
8. Upload the files privately and put the link in the submission, as the
   [spec submission section][spec-submit] asks.

## All 22 items

Commands are short forms; the full command is in the step named in the Part column.

| # | Title | Part | AWS up | Command | Expected result |
| ---: | --- | --- | --- | --- | --- |
| 1 | Repo structure | A1 | no | `git ls-tree --name-only HEAD` | top folders, 7 modules |
| 2 | Ownership map | A2 | no | `docs/agents.md` section 1 | one owner per class |
| 3 | Role file | A3 | no | `.agents/roles/service-engineer.md` | tools fence, tier |
| 4 | Hook blocks probe | A4 | no | `test_guard_dangerous.py -k ...` | OK, exit 2 each |
| 5 | Test-stop hook | A5 | no | `test_verify_tests_ran.py` | 3 tests OK |
| 6 | Report and repair | A6 | no | `phase-11/repair-p11-f1.md` | found, fixed, closed |
| 7 | Clean `sbt check` | A7 | no | `locked-check.sh check` | `[success]` |
| 8 | Manifest, samples | A8 | no | `datasets/dataset-manifest.yaml` | pinned sources |
| 9 | Hadoop counters | A9 | no | `p15-hadoop-100k-2/raw` files | J01 to J09, counters |
| 10 | Spark outputs | A10, BS | BS yes | `_counters.json`, `s3 ls` | path, community |
| 11 | Neptune query | B11 | yes | `/v1/graph`, `loader.json` | neighbors, load done |
| 12 | DynamoDB record | B12 | yes | `dynamodb get-item` `audit-v1` | query audit record |
| 13 | S3 Vectors query | B13 | yes | vector-only query, `list-vectors` | pointers |
| 14 | Full API query | B11b, B14 | yes | `POST /v1/query` (DQ-04) | cited claims |
| 15 | Evidence, explain | B15 | yes | `GET /v1/evidence`, `/v1/explain` | URI, plan |
| 16 | Claim check | B16, A16 | B16 yes | explain, forged test, `audit-v1` | dropped |
| 17 | Reproduction | A17 | no | `README.md`, rehearsal record | clean bounded run |
| 18 | Terraform plan | A18 | no | `git show main:.../human-gate.md` | signed digest |
| 19 | Dashboard | B19 | yes | `scholarchain-course-elasticity` | live metrics |
| 20 | Scale out and in | B20 | yes | `describe-scaling-activities` | 0 to 2 to 0 |
| 21 | Failure, recovery | A21 | no | `git show --stat 4341029` | fail, fix, apply |
| 22 | Cleanup, inventory | A22 | no | teardown receipt (G2) | nothing left billing |

## Open gaps (for the orchestrator)

- G1: item 9 now shows the committed `p15-hadoop-100k-2` evidence.
  The Spark logs of `p15-spark-100k-1` (item 10) and experiment F raw data (item 21
  option) are not committed yet; P17-T8 files them.
  Until then item 10 has only the local replay.
- G2: the Phase 15 teardown receipt and after-inventory path (item 22) is not known
  until deploy-engineer runs the signed retirement.
- G3: closed.
  The human ruled that `/v1/graph` is enough, with no raw Neptune path (P17-T-DEMO-2).
  B11 quotes the two openCypher templates the route runs and reads the Neptune load
  status from the S7 `loader.json`, which exists only after S7 runs.
- G4: narrowed, nothing new built.
  B16 shows the live explain statuses, runs the forged claim test live, and reads the
  audit `claimStatuses` list, which keeps unsupported and conflicting proposals.
  No CloudWatch metric counts dropped or unsupported claims, and the deployed API still
  cannot flag one on demand, because it publishes only verified claims.
- G5: the Phase 15 `runtime_stop_at` and any retirement watcher must leave the 45 minute
  window after the last experiment, or ECS scales to zero mid-recording
  ([recording window][window]).
- G7 (2026-11-30): live Part B depends on today's work.
  Neptune neighbors need the loader rerun and a graph deployment with the cursor key.
  Vector and fused items need the ingestion.
  Paths and communities are not live; BS shows them from S3.
- G8 (2026-11-30): the final-run values for the live items (HTTP results, evidence IDs,
  loader receipt) are TODO(live) until Part B is recorded.
- G6: the graph component must have a nonzero desired count in the Phase 15 release, or
  `/v1/graph` returns nothing (the Phase 14 runbook sets query 1, graph 1, evidence 1).

[spec-demo]: spec/assignment.md#demonstration-requirements
[spec-submit]: spec/assignment.md#submission-logistics
[window]: agent-runs/phase-15/recording-window.md
[ownership]: agents.md#1-artifact-ownership-map-one-writer-per-artifact-class
[role-src]: ../.agents/roles/service-engineer.md
[role-gen]: ../.claude/agents/service-engineer.md
[guard-test]: ../.claude/hooks/test_guard_dangerous.py
[settings]: ../.claude/settings.json
[stop-hook]: ../.claude/hooks/verify-tests-ran.sh
[p11-report]: agent-runs/phase-11/phase-report-c14-offline.md
[p11-repair]: agent-runs/phase-11/repair-p11-f1.md
[claim-test]: ../tests/module-unit/rag/scholarchain/rag/runtime/GroundedAnswerSuite.scala
[readme]: ../README.md
[rehearsal]: agent-runs/phase-13/offline-release-rehearsal.md
[rehearsal-out]: agent-runs/phase-13/output-offline-release-rehearsal.txt
[neptune-browser]:
 ../modules/rag/src/main/scala/scholarchain/rag/runtime/NeptuneGraphBrowser.scala
