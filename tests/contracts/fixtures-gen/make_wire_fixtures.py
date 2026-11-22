#!/usr/bin/env python3
"""Generate the frozen wire examples under tests/contracts/resources/wire/.

Owner: test-engineer. Written from the public API of modules/core/MODULE.md only
(field names, envelope, stable ID formulas), never from core sources, so the hashed IDs
inside the fixtures are an independent, second-language recomputation of the documented
formulas. The Scala contract tests check that core decodes, re-encodes, validates and
recomputes the same IDs.

Run from the repository root: python3 -I tests/contracts/fixtures-gen/make_wire_fixtures.py
The output is frozen: regenerate only on a deliberate contract change (schema bump).

Schema versions (MODULE.md "Schema versions", P04-T6a): every record is at v1 except the
ones in SCHEMA_VERSIONS. Each record's current shape is written to <name>.v<version>.json.
The superseded shape of a bumped record is kept in HISTORY and written to <name>.v1.json
unchanged, so the contract suites can check that a reader rejects it as unsupported.
"""

import hashlib
import json
import pathlib
import unicodedata

SEP = "\u001f"
OUT = pathlib.Path(__file__).resolve().parent.parent / "resources" / "wire"


def h(domain, fields):
    """H(domain, fields): first 32 lowercase hex chars of SHA-256(UTF-8(domain SEP fields))."""
    for f in fields:
        assert SEP not in f
    data = domain + SEP + SEP.join(fields)
    return hashlib.sha256(data.encode("utf-8")).hexdigest()[:32]


def text_hash(t):
    nfc = unicodedata.normalize("NFC", t)
    return "sha256:" + hashlib.sha256(nfc.encode("utf-8")).hexdigest()


def opt(v):
    return "" if v is None else v


# World ------------------------------------------------------------------------------

DBLP_KEY = "conf/kdd/SmithJ19"
WORK_ID = "work:dblp:" + DBLP_KEY
VENUE_ID = "venue:dblp:conf/kdd"
SNAPSHOT_ID = "snapshot:dblp:2024-06-01"
ORCID = "0000-0002-1825-0097"
RES_A = "researcher:orcid:" + ORCID
PERSON_KEY_A = "homepages/12/3456"
PERSON_KEY_B = "homepages/m/JoseMuller"
RES_B = "researcher:sc1:" + h("scholarchain/researcher/v1", ["dblp-person:" + PERSON_KEY_B])
assert RES_A < RES_B
OA_AUTHOR_B = "A5023888391"
MENTION_0 = "mention:" + h("scholarchain/mention/v1", ["DBLP", DBLP_KEY, "0"])
MENTION_1 = "mention:" + h("scholarchain/mention/v1", ["DBLP", DBLP_KEY, "1"])
INSTITUTION_ID = "institution:sc1:" + h("scholarchain/institution/v1", ["harvard university", "US"])
TOPIC_ID = "topic:sc1:" + h("scholarchain/topic/v1", ["graph mining"])
GRAPH_POLICY = "graph-v1"
ER_POLICY = "er-v1"
INGEST_POLICY = "dblp-ingest-v1"
WINDOW = (2010, 2024)

CONFIG_DIGEST = text_hash("contract-test-config")
RUN_PARAMS = {"subset": "kdd", "maxRecords": "1000"}
RUN_SNAPSHOTS = [SNAPSHOT_ID]
RUN_INPUTS = []


def run_id(job, code, cfg_version, digest, attempt, snaps, inputs, params):
    fields = [job, code, str(cfg_version), digest, str(attempt), str(len(snaps))]
    fields += sorted(snaps)
    fields += [str(len(inputs))] + sorted(inputs)
    fields += [str(len(params))]
    for k in sorted(params):
        fields += [k, params[k]]
    return "run:" + h("scholarchain/run/v1", fields)


RUN_ID = run_id("hadoop-dblp-ingest", "0.1.0", 1, CONFIG_DIGEST, 1, RUN_SNAPSHOTS, RUN_INPUTS,
                RUN_PARAMS)

COAUTHOR_EDGE_ID = "coauthor:" + h(
    "scholarchain/coauthor-edge/v1",
    [RES_A, RES_B, str(WINDOW[0]), str(WINDOW[1]), GRAPH_POLICY])


def graph_edge_id(edge_type, frm, to, policy, evidence):
    if edge_type == "COAUTHORED_WITH":
        frm, to = sorted([frm, to])
    ev = sorted(set(evidence))
    return "edge:" + h("scholarchain/graph-edge/v1",
                       [edge_type, frm, to, policy, str(len(ev))] + ev)


AUTHORED_EDGE_ID = graph_edge_id("AUTHORED", RES_A, WORK_ID, GRAPH_POLICY, [DBLP_KEY])

PATH = [RES_A, WORK_ID, RES_B]
EVIDENCE_URI = "graph://coauthor-path/" + COAUTHOR_EDGE_ID
EVIDENCE_ID = "evidence:" + h(
    "scholarchain/evidence/v1",
    ["GRAPH_PATH", opt(None), EVIDENCE_URI, opt(None), str(len(PATH))] + PATH)

QUERY_ID = "query:" + h("scholarchain/query/v1", ["contract-request-0001"])
BUNDLE_ID = "bundle:" + h("scholarchain/evidence-bundle/v1",
                          [QUERY_ID, "1", EVIDENCE_ID])
CLAIM_TEXT = "Jane Smith coauthored with José Müller in 2019."
CLAIM_ID = "claim:" + h("scholarchain/claim/v1", [QUERY_ID, "0", text_hash(CLAIM_TEXT)])


def prov(source="DBLP", records=(DBLP_KEY,), snapshot=SNAPSHOT_ID, policy=INGEST_POLICY,
         prompt=None):
    """AGENTS.md hard rule 3: data carries a policy or prompt version (core enforces it)."""
    return {
        "sourceType": source,
        "sourceRecordIds": list(records),
        "snapshotId": snapshot,
        "runId": RUN_ID,
        "policyVersion": policy,
        "promptVersion": prompt,
    }


SCHEMA_VERSIONS = {"PublicationTeam": 2, "CoauthorPairCandidate": 2}


def version_of(record_type):
    return SCHEMA_VERSIONS.get(record_type, 1)


def env(record_type, body, version):
    out = {"recordType": record_type, "schemaVersion": version}
    out.update(body)
    return out


mention0 = {
    "mentionId": MENTION_0, "workId": WORK_ID, "position": 0,
    "rawName": "Jane Smith", "normalizedName": "jane smith",
    "orcid": ORCID, "dblpPersonKey": PERSON_KEY_A, "openAlexAuthorId": None,
    "institutionIds": [INSTITUTION_ID], "provenance": prov(),
}
mention1 = {
    "mentionId": MENTION_1, "workId": WORK_ID, "position": 1,
    "rawName": "José Müller", "normalizedName": "jose muller",
    "orcid": None, "dblpPersonKey": PERSON_KEY_B, "openAlexAuthorId": OA_AUTHOR_B,
    "institutionIds": [], "provenance": prov(),
}

# v2 (P04-T6a): the team carries mentionIds and positions parallel to researcherIds, in
# author order (positions strictly ascending), each the first mention of its researcher.
TEAM_V2 = {
    "workId": WORK_ID, "year": 2019, "researcherIds": [RES_A, RES_B],
    "mentionIds": [MENTION_0, MENTION_1], "positions": [0, 1], "teamSize": 2,
    "provenance": prov(records=(WORK_ID,), policy="publication-team-v1"),
}


def pair_from_team(team, i, j):
    """The documented expansion: endpoints in canonical order (String order, which Python's
    str comparison matches for these ASCII IDs); the mention and position of each endpoint
    swap with it, never follow author order."""
    members = list(zip(team["researcherIds"], team["mentionIds"], team["positions"]))
    a, b = sorted([members[i], members[j]], key=lambda m: m[0])
    assert a[0] != b[0]
    return {
        "researcherA": a[0], "researcherB": b[0], "workId": team["workId"],
        "year": team["year"], "mentionIdA": a[1], "positionA": a[2],
        "mentionIdB": b[1], "positionB": b[2],
        "provenance": prov(records=(team["workId"],), policy="coauthor-pair-expansion-v1"),
    }


# Superseded shapes, frozen as history: v1 documents a v2 reader must reject.
HISTORY = {
    ("PublicationTeam", 1): {
        "workId": WORK_ID, "year": 2019, "researcherIds": [RES_A, RES_B], "teamSize": 2,
        "provenance": prov(policy=ER_POLICY),
    },
    ("CoauthorPairCandidate", 1): {
        "researcherA": RES_A, "researcherB": RES_B, "workId": WORK_ID, "year": 2019,
        "provenance": prov(policy=ER_POLICY),
    },
}

docs = {
    "Provenance": prov(policy=ER_POLICY),
    "AuthorMention": mention0,
    "WorkRecord": {
        "workId": WORK_ID, "source": "DBLP", "sourceRecordId": DBLP_KEY,
        "title": "Graph Mining at Scale.", "normalizedTitle": "graph mining at scale",
        "year": 2019, "venueId": VENUE_ID, "doi": "10.1145/3292500.3330001",
        "arxivId": None, "authors": [mention0, mention1], "abstractTextRef": None,
        "provenance": prov(),
    },
    "CanonicalResearcher": {
        "researcherId": RES_A, "displayName": "Jane Smith", "normalizedName": "jane smith",
        "orcid": ORCID, "dblpPersonKeys": [PERSON_KEY_A], "openAlexAuthorIds": [],
        "mentionIds": [MENTION_0], "institutionIds": [INSTITUTION_ID],
        "provenance": prov(policy=ER_POLICY),
    },
    "AuthorshipRecord": {
        "researcherId": RES_A, "workId": WORK_ID, "mentionId": MENTION_0, "position": 0,
        "year": 2019, "matchConfidence": 0.97, "provenance": prov(policy=ER_POLICY),
    },
    "PublicationTeam": TEAM_V2,
    "CoauthorPairCandidate": pair_from_team(TEAM_V2, 0, 1),
    "CoauthorEdge": {
        "edgeId": COAUTHOR_EDGE_ID, "researcherA": RES_A, "researcherB": RES_B,
        "jointPublicationCount": 1, "firstCollaborationYear": 2019,
        "lastCollaborationYear": 2019, "representativeWorkIds": [WORK_ID],
        "windowStartYear": WINDOW[0], "windowEndYear": WINDOW[1],
        "provenance": prov(policy=GRAPH_POLICY),
    },
    "ResearcherMetrics": {
        "researcherId": RES_A, "publicationCount": 1, "distinctCoauthorCount": 1,
        "totalCoauthorOccurrences": 1, "averageCoauthorsPerPaper": 1.0,
        "maximumCoauthorsOnOnePaper": 1, "maximumTeamWorkIds": [WORK_ID],
        "weightedDegree": 1.0, "componentId": "component-0001", "componentSize": 2,
        "communityId": "community-0007", "bridgeScore": 0.25, "coreness": 1,
        "windowStartYear": WINDOW[0], "windowEndYear": WINDOW[1],
        "provenance": prov(policy=GRAPH_POLICY),
    },
    "Venue": {
        "venueId": VENUE_ID, "name": "Knowledge Discovery and Data Mining",
        "acronym": "KDD", "provenance": prov(records=("conf/kdd",)),
    },
    "Institution": {
        "institutionId": INSTITUTION_ID, "name": "Harvard University", "rorId": None,
        "countryCode": "US", "provenance": prov(policy=ER_POLICY),
    },
    "Topic": {
        "topicId": TOPIC_ID, "label": "Graph Mining", "normalizedLabel": "graph mining",
        "parentTopicId": "topic:openalex:T10064", "provenance": prov(policy=ER_POLICY),
    },
    "MatchDecision": {
        "sourceId": MENTION_1, "targetId": RES_B,
        "features": {"nameSimilarity": 0.98, "coauthorOverlap": 0.5},
        "rulesFired": ["dblp-person-key-exact"], "decision": "ACCEPTED",
        "confidence": 0.99, "reasonCodes": ["DBLP_PERSON_KEY_MATCH"], "modelId": None,
        "decidedAt": "2024-06-02T10:15:30Z", "provenance": prov(policy=ER_POLICY),
    },
    "GraphNode": {
        "nodeId": RES_A, "nodeClass": "Researcher", "label": "Jane Smith",
        "properties": {"orcid": ORCID}, "provenance": prov(policy=GRAPH_POLICY),
    },
    "GraphEdge": {
        "edgeId": AUTHORED_EDGE_ID, "fromId": RES_A, "edgeType": "AUTHORED",
        "toId": WORK_ID, "properties": {"position": "0"},
        "provenance": prov(policy=GRAPH_POLICY),
    },
    "EvidenceItem": {
        "evidenceId": EVIDENCE_ID, "evidenceType": "GRAPH_PATH", "workId": None,
        "subjectIds": [RES_A, RES_B], "sourceUri": EVIDENCE_URI, "chunkId": None,
        "graphPath": PATH, "score": 0.92, "text": None,
        "provenance": prov(source="SCHOLARCHAIN", records=(COAUTHOR_EDGE_ID,),
                           snapshot=None, policy=GRAPH_POLICY),
    },
}
docs["EvidenceBundle"] = {
    "bundleId": BUNDLE_ID, "queryId": QUERY_ID, "items": [docs["EvidenceItem"]],
    "provenance": prov(source="SCHOLARCHAIN", records=(QUERY_ID,), snapshot=None,
                       policy="fusion-v1"),
}
docs["QueryPlan"] = {
    "queryId": QUERY_ID,
    "question": "Who has Jane Smith coauthored with between 2010 and 2024?",
    "operations": ["RESOLVE_RESEARCHER", "DIRECT_COAUTHORS"], "seedEntityIds": [RES_A],
    "rankingMetric": "JOINT_PUBLICATION_COUNT", "windowStartYear": WINDOW[0],
    "windowEndYear": WINDOW[1], "parameters": {"limit": "10"},
    "provenance": prov(source="SCHOLARCHAIN", records=(QUERY_ID,), snapshot=None, policy=None,
                       prompt="planner-v1"),
}
docs["AnswerClaim"] = {
    "claimId": CLAIM_ID, "text": CLAIM_TEXT, "evidenceIds": [EVIDENCE_ID],
    "verificationStatus": "VERIFIED", "uncertainty": None,
    "provenance": prov(source="SCHOLARCHAIN", records=(EVIDENCE_ID,), snapshot=None, policy=None,
                       prompt="verifier-v1"),
}
docs["AnswerResponse"] = {
    "queryId": QUERY_ID, "answer": CLAIM_TEXT, "claims": [docs["AnswerClaim"]],
    "evidenceIds": [EVIDENCE_ID], "abstained": False,
    "uncertainty": "One joint publication in the window.",
    "provenance": prov(source="SCHOLARCHAIN", records=(QUERY_ID,), snapshot=None, policy=None,
                       prompt="synthesis-v1"),
}
docs["RunManifest"] = {
    "runId": RUN_ID, "jobName": "hadoop-dblp-ingest", "codeVersion": "0.1.0",
    "configVersion": 1, "configDigest": CONFIG_DIGEST, "attempt": 1,
    "inputSnapshotIds": RUN_SNAPSHOTS, "inputRunIds": RUN_INPUTS,
    "parameters": RUN_PARAMS,
}

# The IDs the Scala tests compare against StableIds, recomputed here independently.
expected_ids = {
    "runId": RUN_ID,
    "configDigest": CONFIG_DIGEST,
    "researcherB": RES_B,
    "mention0": MENTION_0,
    "mention1": MENTION_1,
    "institution": INSTITUTION_ID,
    "topic": TOPIC_ID,
    "coauthorEdge": COAUTHOR_EDGE_ID,
    "authoredEdge": AUTHORED_EDGE_ID,
    "evidence": EVIDENCE_ID,
    "query": QUERY_ID,
    "bundle": BUNDLE_ID,
    "claim": CLAIM_ID,
    "claimTextHash": text_hash(CLAIM_TEXT),
    "scWork": "work:sc1:" + h("scholarchain/work/v1",
                              ["graph mining at scale", "2019", "jane smith"]),
    "scWorkNoYear": "work:sc1:" + h("scholarchain/work/v1",
                                    ["graph mining at scale", "", ""]),
    "chunk": "chunk:" + h("scholarchain/chunk/v1",
                          [RES_A, "v1", "RESEARCHER_PROFILE", "",
                           text_hash("Jane Smith works on graph mining.")]),
}


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    files = [(name, version_of(name), body) for name, body in docs.items()]
    for (name, version), body in HISTORY.items():
        assert version < version_of(name), (name, version)
        files.append((name, version, body))
    for name, version, body in files:
        (OUT / f"{name}.v{version}.json").write_text(
            json.dumps(env(name, body, version), ensure_ascii=False, indent=2) + "\n",
            encoding="utf-8")
    (OUT.parent / "expected-ids.json").write_text(
        json.dumps(expected_ids, ensure_ascii=False, indent=2, sort_keys=True) + "\n",
        encoding="utf-8")
    print(f"wrote {len(docs)} current and {len(HISTORY)} history wire examples and "
          f"expected-ids.json under {OUT.parent}")


if __name__ == "__main__":
    main()
