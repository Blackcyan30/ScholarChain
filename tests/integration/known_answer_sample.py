"""Replay a sealed DBLP sample publication through packaged query and evidence roles."""

import argparse
from collections import defaultdict
from hashlib import file_digest, sha256
from importlib.util import module_from_spec, spec_from_file_location
import json
from pathlib import Path, PurePosixPath
import re
from urllib.parse import urlsplit


REPOSITORY = Path(__file__).resolve().parents[2]
LOOPBACK_FIXTURE = REPOSITORY / "tests/module-unit/services/packaged_smoke.py"
SPEC = spec_from_file_location("packaged_service_fixture", LOOPBACK_FIXTURE)
SMOKE = module_from_spec(SPEC)
SPEC.loader.exec_module(SMOKE)

WINDOW = (1989, 2026)
SNAPSHOT = "snapshot:dblp:sample"
QUESTION = "Who has the most distinct coauthors from 1989 to 2026?"
SAMPLE_SHA = "60070d172bf81e6afc44d8d1678e8a2ccb330a1713764cac1c21dca37c06a30f"
INDEX = "_publication-index.ndjson"
MANIFEST = "_load-manifests.ndjson"
LIMIT = 32 * 1024 * 1024


def checked_read(path):
    with path.open("rb") as stream:
        raw = stream.read(LIMIT + 1)
    assert len(raw) <= LIMIT, f"sample export object exceeds replay limit: {path.name}"
    return raw


def rows(raw):
    return [json.loads(line) for line in raw.splitlines()]


class SamplePublication:
    def __init__(self, directory):
        self.root = directory.resolve(strict=True)
        index = checked_read(self.root / INDEX)
        seal = checked_read(self.root / "_SUCCESS")
        assert seal == (SMOKE.digest(index) + "\n").encode(), "sample index seal differs"
        self.objects = {INDEX: index, "_SUCCESS": seal}
        remaining = LIMIT - len(index) - len(seal)
        for entry in rows(index):
            relative = PurePosixPath(entry["path"])
            path = (self.root / relative).resolve(strict=True)
            assert relative.as_posix() == entry["path"] and path.is_relative_to(self.root)
            assert entry["path"] not in self.objects, "duplicate indexed object"
            raw = checked_read(path)
            remaining -= len(raw)
            assert remaining >= 0, "sample export exceeds 32 MiB replay limit"
            assert sha256(raw).hexdigest() == entry["sha256"], f"checksum differs: {relative}"
            self.objects[entry["path"]] = raw
        self.run = json.loads(self.objects["_run-manifest.json"])
        self.manifest_hash = SMOKE.digest(self.objects[MANIFEST])
        assert self.run["parameters"]["exportFormatVersion"] == "4"
        assert SNAPSHOT in self.run["inputSnapshotIds"]
        window_keys = ("windowStartYear", "windowEndYear")
        assert tuple(int(self.run["parameters"][key]) for key in window_keys) == WINDOW
        counters = json.loads(self.objects["_counters.json"])
        counts = tuple(counters[name] for name in ("works", "coauthor-edges", "runtime-metrics"))
        assert counts == (24, 107, 59)
        metric_paths = sorted(
            path for path in self.objects if path.startswith("replay/runtime-metrics/part-")
        )
        assert len(metric_paths) == 2
        self.metrics = {}
        self.metric_uris = {}
        manifests = {row["artifactUri"]: row for row in rows(self.objects[MANIFEST])}
        prefixes = set()
        for path in metric_paths:
            uri, = [uri for uri in manifests if uri.endswith("/" + path)]
            document = manifests[uri]
            assert document["runId"] == self.run["runId"]
            assert document["contentHash"] == SMOKE.digest(self.objects[path])
            prefixes.add(uri[:-len(path)])
            metric_rows = rows(self.objects[path])
            assert document["recordCount"] == len(metric_rows)
            for record in metric_rows:
                researcher = record["researcherId"]
                assert researcher not in self.metrics
                self.metrics[researcher] = record
                self.metric_uris[researcher] = uri
        self.prefix, = prefixes
        address = urlsplit(self.prefix)
        assert address.scheme == "s3" and address.netloc and address.path.endswith("/")
        self.bucket = address.netloc
        self.http_prefix = "/" + address.netloc + address.path
        self.winners, self.top_count = self.ranking_from_edges()

    def ranking_from_edges(self):
        neighbors = defaultdict(set)
        edges = set()
        graph_paths = [path for path in self.objects if path.startswith("replay/graph/part-")]
        assert graph_paths, "sample graph has no typed replay records"
        for path in graph_paths:
            for row in rows(self.objects[path]):
                if row["recordType"] != "CoauthorEdge":
                    continue
                left, right = row["researcherA"], row["researcherB"]
                assert (row["windowStartYear"], row["windowEndYear"]) == WINDOW
                edges.add(tuple(sorted((left, right))))
                neighbors[left].add(right)
                neighbors[right].add(left)
        assert len(edges) == 107
        assert len(self.metrics) == 59 and neighbors.keys() <= self.metrics.keys()
        assert all(len(neighbors[researcher]) == record["distinctCoauthorCount"]
                   for researcher, record in self.metrics.items())
        top = max(len(adjacent) for adjacent in neighbors.values())
        winners = {researcher for researcher, adjacent in neighbors.items() if len(adjacent) == top}
        assert (top, len(winners)) == (7, 8)
        return winners, top


class LocalSampleServices(SMOKE.CloudFixture):
    def __init__(self, publication):
        super().__init__()
        self.publication = publication
        self.manifest_hash = publication.manifest_hash
        self.model_requests = []

    def dispatch(self, method, path, target, body):
        if target.startswith("DynamoDB_"):
            return self.dynamo(target.rsplit(".", 1)[1], body)
        if method == "GET" and path.startswith(self.publication.http_prefix):
            key = path.removeprefix(self.publication.http_prefix)
            if key in self.publication.objects:
                return 200, (self.publication.objects[key], {})
            return 404, {}
        assert method == "POST" and path.endswith("/converse"), (method, path, target)
        prompt = json.loads(body["messages"][0]["content"][0]["text"])
        assert prompt["question"] == QUESTION
        claims = [claim for claim in prompt["authoritativeClaims"]
                  if claim["field"] == "DISTINCT_COAUTHOR_COUNT"]
        self.model_requests.append(claims)
        # The stand-in echoes the application's offered claims, including any wrong ones.
        proposal = {"schemaVersion": "answer-claims-v1", "claims": claims}
        return 200, {"output": {"message": {"role": "assistant", "content": [
            {"text": SMOKE.encoded(proposal).decode()}
        ]}}, "stopReason": "end_turn", "usage": {"inputTokens": 20, "outputTokens": 10,
                                                   "totalTokens": 30}}

    def role_environment(self, endpoint, role):
        env = SMOKE.environment(self, endpoint, role)
        graph = json.loads(env["SCHOLARCHAIN_GRAPH_CONFIG"])
        graph["tenants"]["course"].update(
            runId=self.publication.run["runId"], snapshotId=SNAPSHOT,
            yearFrom=WINDOW[0], yearTo=WINDOW[1], manifestUri=self.publication.prefix + MANIFEST,
        )
        env["SCHOLARCHAIN_GRAPH_CONFIG"] = SMOKE.encoded(graph).decode()
        env["SCHOLARCHAIN_RAG_BUCKET"] = self.publication.bucket
        return env


def verify_metric_item(item, researcher, publication):
    lineage = publication.metrics[researcher]["provenance"]
    locator = f"urn:scholarchain:researcher-metric:{publication.metric_uris[researcher]}:{researcher}"
    assert item["sourceUri"] == locator, ("wrong metric locator", item)
    assert item["sourceRecordId"] == lineage["sourceRecordIds"][0], item
    assert item["sourceDataset"] == "scholarchain", item
    # The public evidence representation may omit an unset snapshot or prompt version.
    optional = {"snapshotId": None, "promptVersion": None}
    actual = optional | item["provenance"]
    expected = optional | lineage | {"schemaVersion": "evidence-v1"}
    assert actual == expected and actual["runId"] == publication.run["runId"], (
        "wrong metric provenance", item,
    )


def replay(java, service_jar, publication):
    fixture = LocalSampleServices(publication)
    query = {"question": QUESTION, "retrieval": {"mode": "graph-only", "graphLimit": 8}}
    evidence_items = {}
    with SMOKE.cloud_server(fixture) as endpoint:
        env = fixture.role_environment(endpoint, "query")
        base = f"http://127.0.0.1:{env['SCHOLARCHAIN_PORT']}"
        with SMOKE.service(java, service_jar, env) as process:
            SMOKE.wait_until_ready(process, base)
            assert SMOKE.request(base, "/healthz", authorize=False) == (200, {"status": "ok"})
            status, answer = SMOKE.request(base, "/v1/query", body=query, key="sample-v4")
            assert status == 200 and not answer["abstained"], (status, answer, fixture.failures)
            public_answer = answer["answer"]
            # This graph-only sample reports its ranking in the verified claims.
            assert public_answer["researchers"] == [], (
                "unexpected structured researcher ranking", public_answer["researchers"],
            )
            model_claims, = fixture.model_requests
            actual = {subject: claim["value"]
                      for claim in model_claims for subject in claim["subjects"]}
            expected = dict.fromkeys(publication.winners, str(publication.top_count))
            assert actual == expected and len(model_claims) == len(expected), (
                "model received different top ranking", actual, expected,
            )
            summary_lines = []
            for claim in answer["claims"]:
                assert claim["verificationStatus"] == "VERIFIED", claim
                evidence_id, = claim["evidenceIds"]
                assert re.fullmatch(r"evidence:[0-9a-f]{32}", evidence_id)
                status, item = SMOKE.request(base, f"/v1/evidence/{evidence_id}")
                assert status == 200 and item["evidenceId"] == evidence_id, (status, item)
                researcher, = item["subjectIds"]
                assert researcher not in evidence_items, "duplicate claim for one tied researcher"
                assert item["evidenceType"] == "METRIC" and researcher in expected, item
                text = (f"{researcher}: collaboration breadth (distinct coauthors) = "
                        f"{expected[researcher]} in {WINDOW[0]}-{WINDOW[1]}.")
                assert claim["text"] == text, ("wrong public metric claim", claim)
                summary_lines.append(f"{text} [{evidence_id}]")
                verify_metric_item(item, researcher, publication)
                evidence_items[researcher] = item
            assert evidence_items.keys() == publication.winners
            citations = {item["evidenceId"] for item in evidence_items.values()}
            query_citations = answer["evidenceIds"]
            assert len(query_citations) == len(citations) and set(query_citations) == citations, (
                "wrong top-level query citations", query_citations,
            )
            assert public_answer["summary"] == "\n".join(summary_lines), "wrong public summary"
            status, audit = SMOKE.request(base, f"/v1/explain/{answer['queryId']}")
            assert status == 200, (status, audit)
            plan = audit["plan"]
            assert audit["queryId"] == plan["queryId"] == answer["queryId"], "wrong explain query ID"
            assert (plan["windowStartYear"], plan["windowEndYear"]) == WINDOW, "wrong explain window"
            selection = plan["provenance"]
            assert selection["snapshotId"] == SNAPSHOT
            assert selection["runId"] == publication.run["runId"]
            assert SMOKE.request(base, "/v1/query", body=query, key="sample-v4") == (200, answer)
        assert len(fixture.model_requests) == 1, "idempotent replay called the model again"
        env = fixture.role_environment(endpoint, "evidence")
        base = f"http://127.0.0.1:{env['SCHOLARCHAIN_PORT']}"
        with SMOKE.service(java, service_jar, env) as process:
            SMOKE.wait_until_ready(process, base)
            for item in evidence_items.values():
                assert SMOKE.request(base, f"/v1/evidence/{item['evidenceId']}") == (200, item)
        assert not fixture.failures, fixture.failures
    evidence_ids = {researcher: item["evidenceId"] for researcher, item in evidence_items.items()}
    return {"runId": publication.run["runId"], "snapshotId": SNAPSHOT,
            "window": list(WINDOW), "queryId": answer["queryId"],
            "distinctCoauthors": publication.top_count, "evidenceIds": evidence_ids,
            "standIns": ["S3", "DynamoDB", "Bedrock"]}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--publication", type=Path, required=True)
    parser.add_argument("--java", type=Path, required=True)
    parser.add_argument("--jar", type=Path, required=True)
    args = parser.parse_args()
    sample = checked_read(REPOSITORY / "datasets/samples/dblp/dblp-sample.xml")
    assert len(sample) == 12587 and sha256(sample).hexdigest() == SAMPLE_SHA
    jar = args.jar.resolve(strict=True)
    with jar.open("rb") as stream:
        jar_hash = file_digest(stream, "sha256").hexdigest()
    java = args.java.resolve(strict=True)
    result = replay(str(java), str(jar), SamplePublication(args.publication))
    result.update(serviceJarSha256=jar_hash, sampleSha256=SAMPLE_SHA)
    print(json.dumps(result, sort_keys=True))


if __name__ == "__main__":
    main()
