# Collaboration benchmark v1

[collaboration-v1.json](collaboration-v1.json) contains 30 questions and their
expected evidence for a bounded, offline benchmark.
The labels come from tracked records and independent fixture expectations.
They describe the reference answers and abstentions.
Managed-service retrieval, latency and scaling results are pending.

## Fixtures and labels

| Fixture | Cases | Source of expected results |
| --- | --- | --- |
| `knownGraph` | 01-22, 28, 30 | Hand-checkable DBLP graph and Spark replay oracle |
| `runtimeFixture` | 23-25 | Runtime contract people and descriptive text fixture |
| `linkedSample` | 26-27, 29 | Tracked DBLP records and OpenAlex DOI crosswalk |

The manifest pins each input by SHA-256 and records fixture windows and versions.
The known graph has synthetic researchers and publications.
Use the pinned stable researcher IDs to resolve the short names in the cases.
The 2000-2002 and 2001-2003 windows include both endpoints.
The known graph replay emits the matching run ID and scoped records.
Use those values from the generated manifest, since they depend on the replay inputs.

The linked sample uses the 2026-11-01 DBLP snapshot and a 2026-11-21 OpenAlex API capture.
See the [dataset manifest](../../../datasets/dataset-manifest.yaml) for redistribution
terms and sample construction.
The DOI joins DBLP work `conf/dac/LuoWH10` to OpenAlex work `W2143114052`.
The institution label comes from this work's author-specific <code>authorships</code>
entry, which records an affiliation for the publication.

## Expected evidence and scoring

- `id`, `fixture`, `windows` and `question` identify the input.
- `disposition` distinguishes a supported answer, an evidence-grounded abstention
  and a bounded no-match.
- `expected` specifies case-specific facts or a reason and expected claim absence.
- `requiredEvidence` lists the positive labels for response citations or retrieval.
- `oracleEvidence` names records used to judge results such as rankings, absences
  and disambiguation.
- `nonRelevantEvidence` names judged negatives.
- `forbiddenEvidence` identifies invalid support, such as an out-of-window
  publication or an obsolete embedding.

The labels select facts and source records, so a runner can resolve the actual
runtime evidence ID from the response.
For every cited claim, fetch its evidence, then check its type, scope, provenance
and source against the corresponding label.
For a path, follow its ordered hop citations and each hop's publication citations.
Compare sets for tied works or researchers, and compare path endpoints in order.
For the average in SCB-04, compare with `5 / 3` using a tolerance of `1e-9`.

| Selector | Record to match |
| --- | --- |
| `metric:<window>:<person>` | `ResearcherMetrics` by researcher and window |
| `component:<window>:<person>` | Component member or metric row by researcher |
| `community:<window>:<person>` | `CommunityMembership` by researcher |
| `community-size:<window>:<person>` | `CommunitySize` by representative |
| `edge:<window>:<a>><b>` | `CoauthorEdge` by canonical pair and window |
| `path:<window>:<a>><b>...` | Path by ordered researchers and window |
| `cross-community:<window>:<a>><b>` | `CrossCommunityEdge` by representative pair |
| `bridge:<window>:<person>` | Bridge row by researcher, using fractional cross degree |
| `temporal:<person>` | Temporal comparison row across both named windows |
| `cohort:<window>:<table>` | Scoped rows from the specified Spark replay table |
| `identity:benchmark:<slot>` | Candidate by the Scala fixture's slot |
| `work:<source>:<source key>` | Stable work ID and underlying source record |
| `text:<URI>` | Semantic passage containing the specified source pointer |
| `openalex-work:<work>` | Work ID in the OpenAlex API capture |
| `openalex-topic:<work>:<topic>` | Captured work's primary topic by ID |
| `openalex-affiliation:<work>:<author>:<institution>` | Captured author's affiliation |

Within a selector, `>` separates adjacent researchers or communities.
Verify graph selectors against the declared graph run and windows.
An edge lookup uses a canonical endpoint pair, while a path retains query direction.
In SCB-17 the cross-community row cites the coauthor edge, which cites the work.
SCB-11's two-hop oracle explains why a one-hop limit excludes the path.
For SCB-12, the different component records establish disconnection in the fixture.
The expected answer still observes the requested depth bound.
SCB-22 expects a missing comparison row, which differs from a recorded zero.
SCB-23 expects both candidates without attributing a result to either.

For SCB-24, consensus and recovery are binary positive labels.
Geometry is a judged negative and the stale document is disallowed by model version.
The passages can support source descriptions.
Exact graph claims require graph or metric evidence.
Score semantic Recall@K and MRR against the two named positives and report evaluated K.
Calculate precision among judged hits, and report the size of the unjudged set.
Evaluate verifiability, claim accuracy and abstention separately for the other cases.

## Reproduction

From the repository root, verify the JSON, label count and pinned input bytes.

```sh
python3 - <<'PY'
import hashlib
import json
from pathlib import Path

manifest = Path("modules/rag/evaluation/collaboration-v1.json")
benchmark = json.loads(manifest.read_text())
cases = benchmark["cases"]
assert benchmark["schemaVersion"] == 1
assert [case["id"] for case in cases] == [f"SCB-{n:02d}" for n in range(1, 31)]
assert len({case["question"] for case in cases}) == 30
for fixture in benchmark["sources"].values():
    for pin in fixture["inputs"]:
        assert hashlib.sha256(Path(pin["path"]).read_bytes()).hexdigest() == pin["sha256"]
for case in cases:
    fixture = benchmark["sources"][case["fixture"]]
    assert set(case["windows"]) <= fixture["windows"].keys()
print("30 unique benchmark questions, fixture references and input hashes verified")
PY
```

Follow the [known graph replay](../../../tests/end-to-end/spark-known-graph.md)
to regenerate the graph and verify its analytical rows and provenance.
The [runtime fixture][runtime-fixture] defines the retrieval and ambiguity controls.
The matching contract suite is runnable through the build queue.

```sh
scripts/locked-check.sh 'contractTests/testOnly *RuntimeBenchmarkContractSuite'
```

The contract suite exercises a subset of the underlying behaviors with local ports.
A full 30-case run needs an evaluator that selects the fixture and bounded query mode.
Pass the requested year windows, depth limits and researcher aliases as fixture inputs.
For SCB-23, keep the ambiguous name as the query input.
The expected reason strings are benchmark labels.
Map the evaluator's actual API and audit outcomes to those labels explicitly.
Check graph-only, vector-only and fused runs against the same reference labels.
Preserve unsupported cases and typed abstentions as distinct outcomes.
Cases with no relevant evidence are excluded from positive-only retrieval scores.
When live execution is separately approved, record the benchmark version and digest,
commit, actual inputs, graph run, prompts, model versions and retrieval mode.
Keep raw responses and evidence fetches, including failures, before deriving metrics.
A run over a different corpus needs its own versioned labels.

[runtime-fixture]:
  ../../../tests/contracts/scholarchain/contracts/RuntimeBenchmarkFixture.scala
