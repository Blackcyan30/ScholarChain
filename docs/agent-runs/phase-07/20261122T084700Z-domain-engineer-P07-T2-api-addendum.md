# P07-T2 export API repair

This amends `20261122T084110Z-domain-engineer-P07-T2-api.md`.

Spark producers call `PathEvidence.stableId(researcherIds, coauthorEdgeIds, sourceUri,
windowStartYear, windowEndYear, policyVersion, promptVersion)`.
The result is `evidence:` followed by `IdHash.digest` under the domain
`scholarchain/path-evidence/v1`.
The fields, in order, are source URI, start year, end year, policy version or empty,
prompt version or empty, researcher count, ordered researcher IDs, edge count, and
ordered coauthor edge IDs.
Numbers use decimal strings and the existing `IdHash.digest` U+001F separator.
Each provided version and the source URI must be free of U+001F.
Changing the path, window, policy, prompt or source changes the ID.
This formula replaces the earlier attachment's GRAPH_PATH evidence formula statement.

Community membership checks that the representative sorts no later than its member.
The producer still verifies the representative is the minimum over the whole community.
Semantic entities use researcher IDs for researcher and community profiles, work IDs
for paper abstracts, evidence IDs for path summaries, and topic or institution IDs for
topic-institution summaries.
Text and artifact S3 URIs must contain a valid DNS-style bucket and a nonempty object
path, without user info, port, query or fragment.
`sourceVersion` rejects U+001F.
