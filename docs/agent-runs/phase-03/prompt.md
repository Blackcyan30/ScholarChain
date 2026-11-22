# Phase 03 work orders

Verbatim, in the order they were given.

## 1. Phase 3 work order (human)

```text
Okay so this is phase 3, contracts, configuration and dataset manifests.
Phase 1 and 2 are done, ratified and committed, phase 2 was accepted at e243a81 and
the gate is in docs/agent-runs/phase-02/human-gate.md, so read that and STATUS.md first.

You're the orchestrator, so dont do any of this inline, route every task to its owner
per AGENTS.md and docs/agents.md.
STATUS.md is stale, it still says phase 2 is waiting on the gate and the model
amendment is pending, and it's like 28K chars. So the first task is
documentation-engineer: prune it down to around 5K, drop the finished phase 2 detail
(it lives in the phase-02 records now), keep the open decisions and carried items,
and write the phase 3 task list. After that it updates STATUS.md only at milestones.
Save this prompt word for word to docs/agent-runs/phase-03/prompt.md and keep a
run-log.md there like the last phases.

Here's the work order from the spec, word for word:

Use the dataset-engineer and domain-engineer, in separate delegated work orders, to create the ScholarChain data contracts and dataset manifest.

Dataset-engineer work:
- Create datasets/dataset-manifest.yaml for DBLP and every selected enrichment dataset.
- Include source, license, snapshot, format, size estimate, S3 prefixes, checksums, subset rule, schema, linkage keys, update method, limitations, privacy notes, and validation commands.
- Create bounded download and sample-generation scripts under datasets/scripts.
- Create representative legal sample files under datasets/samples, small enough for the repository.
- Create schema notes under datasets/schemas.
- Scripts must be idempotent and must not download a full corpus by default.

Domain-engineer work:
- Create immutable Scala domain records for WorkRecord, AuthorMention, CanonicalResearcher, AuthorshipRecord, PublicationTeam, CoauthorPairCandidate, CoauthorEdge, ResearcherMetrics, Venue, Institution, Topic, Provenance, MatchDecision, GraphNode, GraphEdge, EvidenceItem, EvidenceBundle, QueryPlan, AnswerClaim, and AnswerResponse.
- Define stable researcher, work, edge, evidence, and run ID functions.
- Define enums for source type, match outcome, evidence type, collaboration metric, query operation, and verification status.
- Define a configuration loader using environment variables plus versioned HOCON or YAML files. Do not hardcode bucket names, endpoints, thresholds, model IDs, AWS account IDs, graph windows, or bridge-algorithm parameters.
- Create serialization and schema-version tests.
- Freeze representative JSON wire examples in contract tests.
- Add validation that rejects missing provenance, invalid confidence ranges, unsupported schema versions, malformed stable IDs, invalid undirected pair ordering, and time windows where start year exceeds end year.

Run sbt check.
Report sample serialized records, stable ID formulas, pair canonicalization rule, configuration precedence, schema versions, and known unresolved dataset questions.

Stable ID principles (from the spec, word for word):
work ID: namespace plus authoritative source ID when available
researcher ID: canonical external identifier when validated, otherwise a versioned ScholarChain identity ID
coauthor edge ID: hash of canonical ordered researcher IDs plus graph-window and policy version
chunk or profile ID: hash of entity ID, source version, document type, ordinal when needed, and text hash
graph edge ID: hash of edge type, canonical endpoints, policy version, and source evidence
run ID: timestamp-independent unique identifier stored with an immutable run manifest

Gate (from the spec):
- Every record has provenance.
- Wire-format contract tests pass.
- Dataset manifest validation passes.
- Sample scripts do not silently fetch large files.
- Pair ordering and time-window tests pass.
- The reviewer verifies that no dataset license, identifier, or source is invented.

Some stuff on top of the spec:

1. Datasets: DBLP XML plus its DTD is required, plus at least three enrichments. The
   spec recommends OpenAlex, ORCID and either Crossref or Semantic Scholar.
   dataset-engineer picks them and writes down why. Every license, snapshot date and
   checksum has to come from the real source page and be cited in the manifest. If
   something can't be verified, mark it UNVERIFIED and list it under the unresolved
   questions, dont make it up.
2. Samples have to be legal to redistribute and small (keep the whole samples folder
   to a few MB). Fetching a small sample over the network is fine, but no script
   downloads a full corpus unless an explicit flag asks for it, and the default run
   prints what it would fetch and how big it is.
3. Dataset work and domain work are independent, so spawn them together. The linkage
   keys in the manifest and the ID functions in core have to agree though, so once
   both are back check that they line up and route any mismatch back to its owner.
4. The JSON library is uPickle, no second one. If the config loader needs a new
   library (typesafe config for HOCON or a YAML parser), domain-engineer says so in
   its report, build-engineer wires it and dependency-updater pins the version in
   project/Versions.scala. Dont let a module owner edit the build.
5. Unit tests in modules/core belong to domain-engineer. The cross-module wire
   contract tests in tests/contracts belong to test-engineer, written black box from
   the public API section of modules/core/MODULE.md. Manifest validation has to be a
   command anyone can run, and if it goes into sbt check that's build-engineer's call.
6. No AWS at all in this phase, nothing that costs money. S3 prefixes in the manifest
   are just names, nothing gets created.
7. Run sbt on blackpanther, source toolchain/env.sh first. The Mac has no sbt.
8. Dont touch the carried items this phase: the Spark Scala 2.12 vs 2.13 decision
   (that's before phase 6), the unverified docker build, and the factory-engineer
   follow-ups in STATUS.md.
9. When everything is done get a fresh code-reviewer on the whole phase diff with the
   phase 3 spec section, including the no-invented-license check, run the repair loop
   if it asks for changes, then give me one phase report.
   Run /handoff between task groups.
   Dont ask me anything mid phase unless it's actually mine (cost, a spec question,
   a loop that failed 3 times, or something only I can do).
   Dont commit, I'll do the human gate and the commit.
```
