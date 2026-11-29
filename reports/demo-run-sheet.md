# Narrated offline demo run sheet

Target length is 10 minutes 45 seconds.
Use a live terminal and open source and receipts as you narrate.
Identify each stand-in on screen before showing its result.
Use the [assignment demonstration list][demo-spec] to track coverage.
The human records, uploads, submits and checks instructor access.

## Preflight

Use the preserved clean checkout and the sealed sample listed below.
Open this sheet from the documentation checkout while using the release terminal.
If the sealed publication is absent, recreate it using the [producer replay][producer].
Keep the original release directory and archive for evidence.
Run these commands in one shell and carry the variables through the demo.
Use a fresh demo output directory for each recording.
Stop on a nonzero exit and keep the failing output.

```sh
set -e
cd ~/dev/ScholarChain-release
source toolchain/env.sh
demo_rev=bc1dec428de55db659b88cafbcedfbf2fcad7f95
demo_track=~/dev/ScholarChain-t1
demo_sample="$demo_track/target/p14-known-answer-v4"
demo_sample="$demo_sample/run_id=f3b4907d754a7b0c69d015d4c9e3ec8f/window=1989-2026"
demo_package="scripts/target/release/$demo_rev"
demo_jar="$demo_package/services/services-0.1.0-SNAPSHOT.jar"
demo_jar_sha=64b87aea3992b3024fb6390ef0a52612223b462796d784f7bd601caab7275732
git rev-parse HEAD | grep -Fx "$demo_rev"
printf '%s  %s\n' "$demo_jar_sha" "$demo_jar" | shasum -a 256 -c
cat "$demo_sample/_counters.json"
demo_out=$(mktemp -d scripts/target/demo.XXXXXX)
demo_archive="scripts/target/evidence/$demo_rev/offline-verified-release"
demo_digest=4391e1e4edc7503aa32bd63c980cfa490f18e6fb022a05504d82641ece3ac941
bash scripts/archive-evidence.sh verify --archive "$demo_archive" \
  --expect-sha256 "$demo_digest" > "$demo_out/archive.json"
```

The expected checkout is `bc1dec428de55db659b88cafbcedfbf2fcad7f95`.
The service JAR SHA-256 is
`64b87aea3992b3024fb6390ef0a52612223b462796d784f7bd601caab7275732`.
The package manifest SHA-256 is
`8f0fb3d42e6db3ca3d40244f95efe10d1c80d556e496073c00d3b7f13f349633`.
The verified local archive hash is the value in `demo_digest`.
Keep the package manifest, offline smoke receipt and archive verification visible.
All are under `scripts/target/` in the release checkout.

## 0:00 to 1:20 - repository and the agent factory

Show the private repository tree in the terminal and the [ownership map][ownership].
Open the [service role][role] and explain its write boundary.
Open the [Phase 11 review][phase11] and [repair record][repair] for the same workstream.
Say that the test owner exposes the defect and the independent reviewer closes it.
This covers demonstration items 1 to 3 and 6.

```sh
git status --short --branch
git ls-tree --name-only HEAD
```

## 1:20 to 2:30 - safe hook and deterministic gate

Run the existing hook test, which gives the hook inert fixture input as JSON.
It asserts exit 2 without executing the command described in the fixture.
Show the assertion in the [guard fixture][guard] and then its successful test output.
Open the [test-stop hook][stop] and the recorded check output that refreshed its marker.
The clean `d0fb346` rehearsal finished with 1,471 Scala passes and three ignored.
The later storage check recorded 1,482 passes, three ignored and zero failures.
Show the command summaries and exact revisions rather than waiting on a new build.
This covers items 4, 5 and 7. [Clean evidence][release], [later check][storage-check].

```sh
python3 -B .claude/hooks/test_guard_dangerous.py -v \
  -k test_real_flags_still_block > "$demo_out/guard.log" 2>&1
cat "$demo_out/guard.log"
```

## 2:30 to 4:20 - datasets, Hadoop and Spark

Show the [dataset manifest][datasets] and the tracked DBLP, OpenAlex, ORCID and
Crossref sample directories.
Display the DBLP bytes and SHA-256 and the local graph counters.
The four-stage Hadoop receipt records 25 inputs, one reject and 264 accepted J09 rows.
The Spark export contains 24 works, 107 coauthor edges, 59 metric rows and four CSVs.
The producer replay also rejected a tampered J09 shard.
Open the [Hadoop receipt][hadoop] and the [producer run evidence][producer].
This covers items 8 to 10 and the bounded producer half of item 17.

```sh
wc -c datasets/samples/dblp/dblp-sample.xml
shasum -a 256 datasets/samples/dblp/dblp-sample.xml
cat "$demo_sample/_counters.json"
rg --files --no-ignore "$demo_sample/replay/neptune" -g '*.csv'
```

## 4:20 to 7:00 - real-sample local query and evidence

Run the exact packaged service with its checked local publication.
The display wrapper prints selected fields from real loopback HTTP responses.
It calls the existing harness and keeps every assertion active.
The server should return HTTP 200 on query, evidence and explain.
Narrate the eight-way tie at seven distinct coauthors from 1989 to 2026.
Show one returned evidence ID and its metric source URI and record ID.
Match the explain query ID and snapshot to the query and sealed graph run.
The explain record comes from the loopback DynamoDB fixture.
The final receipt lists all eight IDs, each checked through both packaged roles.
S3, DynamoDB and Bedrock are loopback stand-ins for this replay.
This covers items 14 and 15 plus local evidence for item 12. [Replay report][producer].

```sh
python3 -B - "$demo_sample" "$JAVA_HOME/bin/java" "$demo_jar" \
  > "$demo_out/known-answer.log" <<'PY'
import importlib.util
import json
import sys

spec = importlib.util.spec_from_file_location(
    "sample", "tests/integration/known_answer_sample.py"
)
sample = importlib.util.module_from_spec(spec)
spec.loader.exec_module(sample)
send = sample.SMOKE.request
seen = set()

def trace(base, path, **kwargs):
    status, body = send(base, path, **kwargs)
    route = "/".join(path.split("/")[:3])
    if route in seen or status != 200:
        return status, body
    if route == "/v1/query":
        fields = {"question": sample.QUESTION, "queryId": body["queryId"],
                  "claims": body["claims"]}
    elif route == "/v1/evidence":
        fields = {name: body[name] for name in
                  ("evidenceId", "sourceRecordId", "sourceUri")}
    elif route == "/v1/explain":
        fields = {name: body["plan"][name] for name in
                  ("queryId", "windowStartYear", "windowEndYear", "provenance")}
    else:
        return status, body
    seen.add(route)
    print(path, status, json.dumps(fields, sort_keys=True))
    return status, body

sample.SMOKE.request = trace
publication, java, jar = sys.argv[1:]
sys.argv = ["known_answer_sample.py", "--publication", publication,
            "--java", java, "--jar", jar]
sample.main()
PY
cat "$demo_out/known-answer.log"
```

## 7:00 to 8:40 - unsupported claim and failure recovery

Show the [claim test][claim-test] and run its suite.
If the build queue is occupied, run it before recording and show the terminal log.
The test pairs a plausible citation with a wrong count, subject and window.
The verifier flags the conflicting or unsupported proposals and publishes no claims.
The suite passed 25 tests in the detached release checkout.
Then show the packaged smoke's Neptune graph paging and vector retrieval scenes.
The loopback queue redelivery yielded nine unique vectors and one acknowledgement.
The smoke also rejects a bad publication hash before listening.
Label these as local stand-ins for items 11, 13, 16 and 21. [Smoke source][smoke-fixture].

```sh
bash scripts/locked-check.sh 'rag/testOnly *GroundedAnswerSuite' \
  > "$demo_out/claims.log" 2>&1
cat "$demo_out/claims.log"
python3 -B tests/module-unit/services/packaged_smoke.py \
  --java "$JAVA_HOME/bin/java" --jar "$demo_jar" > "$demo_out/fixture.log" 2>&1
cat "$demo_out/fixture.log"
```

## 8:40 to 10:45 - release, archives and AWS evidence boundary

Show the [reproduction instructions][reproduce] and [operator scripts][scripts].
Show the exact package manifest and verified local archive in the terminal.
The full backend-free Terraform check applies to `d0fb346`.
At `bc1dec4`, packaging, local smoke, archive and 174 provider-free operation cases
passed, with three operation cases skipped.
Revised provider validation and the saved live plan remain open.
Show the [Phase 12 review][terraform] and [offline handoff][handoff].
This supports item 17 and shows the status of items 18 to 20 and 22.

```sh
cat "$demo_package/package.json"
cat "$demo_out/archive.json"
```

The offline fallback has no native Neptune, DynamoDB or S3 Vectors trace.
It has no live dashboard, scaling observation or before-and-after cloud inventory.
Managed experiment results, load drivers and derived plots are still missing.
Say which local tests used stand-ins and which evidence still needs approval.
Use the [deliverable index][index] to end on the exact remaining submission items.

### Optional managed footage after separate approval

Replace the matching local scenes only after the signed work completes.
For items 11 to 13, show a real Neptune graph query, the matching DynamoDB record
and S3 Vectors source pointers with IDs and UTC timestamps.
For item 18, capture the signed plan digest and the deployed revision or resources.
For items 19 to 21, capture the dashboard window, scale-out and scale-in data,
a real recovery event and their archived run receipts.
For item 22, show the verified archive plus the before and after inventories.
Keep the identities and UTC window consistent across footage and receipts.

## Human submission

Keep the demo private to the course audience and record your narration.
Upload the actual video and add its link to the submission.
Confirm instructor access to the private repository.
Review and merge the agreed release into main, record its gates, and submit the
final tag and exact commit SHA before November 25, 2026 at 11 PM CST.
The [submission logistics][submission] lists the required URLs and inventory.

[demo-spec]: ../docs/spec/assignment.md#demonstration-requirements
[submission]: ../docs/spec/assignment.md#submission-logistics
[ownership]: ../docs/agents.md#1-artifact-ownership-map-one-writer-per-artifact-class
[role]: ../.claude/agents/service-engineer.md
[phase11]: ../docs/agent-runs/phase-11/phase-report-c14-offline.md
[repair]: ../docs/agent-runs/phase-11/repair-p11-f1.md
[guard]: ../.claude/hooks/test_guard_dangerous.py
[stop]: ../.claude/hooks/verify-tests-ran.sh
[release]: ../docs/agent-runs/phase-13/offline-release-rehearsal.md
[storage-check]: ../docs/agent-runs/phase-14/offline-handoff.md
[datasets]: ../datasets/dataset-manifest.yaml
[hadoop]:
 ../docs/agent-runs/inbox/20261124T111602Z-hadoop-engineer-C24-STEP9-receipt-contract.md
[producer]:
 ../docs/agent-runs/phase-14/offline-handoff.md#smallest-deployed-sample-proof
[claim-test]: ../tests/module-unit/rag/scholarchain/rag/runtime/GroundedAnswerSuite.scala
[smoke-fixture]: ../tests/module-unit/services/packaged_smoke.py
[reproduce]: ../README.md#reproducing-the-agentic-workflow
[scripts]: ../scripts/
[terraform]: ../docs/agent-runs/phase-12/runtime-retirement-c14-checkpoint.md
[handoff]: ../docs/agent-runs/phase-14/offline-handoff.md
[index]: ../README.md#deliverable-index
