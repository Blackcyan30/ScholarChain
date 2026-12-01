HARNESS: claude-code
MODEL: opus, effort high (rag-engineer, high tier)

Addendum to docs/agent-runs/inbox/20261130T210500Z-rag-engineer-P15-T74.md.
It answers the coordinator's questions (a), (b) and (c), using spark-engineer P15-T75 as input.

(a) Yes: the reader matches ONE policyVersion, GraphScope.metricVersion, for every kind (QueryRequest.scala:73).
- runtime-metrics rows (hard check at startup): Spark writes researcher-graph-analytics-v1.
- community memberships, sizes and cross edges (soft check): Spark writes reciprocal-strongest-influence-v1 (CommunityAnalysis.scala:36, 95, 111).
- replay/graph CoauthorEdge rows (soft check): Spark writes temporal-coauthorship-v1 (TemporalGraph.scala:127, SparkInputs.provenance).
- replay/graph COAUTHORED_WITH GraphEdge rows (soft check): Spark writes temporal-coauthorship-v1.
- Neptune path queries: `r.policyVersion = $metricVersion` (NeptunePathReader.scala:149).
- The raw samples hold only manifests, not rows, so this comes from the producer code and the run manifest.
  The run manifest names each policy:
  - graphPolicy=temporal-coauthorship-v1
  - researcherMetricsPolicy=researcher-graph-analytics-v1
  - communityPolicy=reciprocal-strongest-influence-v1

(b) Setting metric_version to researcher-graph-analytics-v1 in config alone is NOT fully correct.
- Startup and metric answers would work.
- Community answers become Unsupported.
- Path answers become Unsupported, from replay and from Neptune, since the COAUTHORED_WITH edges carry temporal-coauthorship-v1.
- No single value fits all kinds.

(c) Minimal reader fix (rag-engineer, about 30 min with tests, no Spark rerun, no config change):
- Keep metricVersion = temporal-coauthorship-v1 as the graph policy, so the live config stays right.
- BoundedGraphExport takes the per-kind policies from the run manifest, which is already checksum-verified:
  - require parameters.graphPolicy == scope.metricVersion;
  - match runtime-metrics rows against researcherMetricsPolicy;
  - match community rows against communityPolicy;
  - check coauthor edges against metricVersion as today.
- A missing run manifest or policy fails closed with InvalidData.
- GraphScope.matches is split into runId plus window plus an explicit policy.
- Tests:
  - a fixture with the three real policies loads in full scope;
  - each kind with the wrong policy is refused;
  - a missing policy parameter is refused;
  - the existing suites keep passing.
- Owner: rag-engineer.
  Then service-engineer repackages the image (Z3); no Terraform change is needed.
