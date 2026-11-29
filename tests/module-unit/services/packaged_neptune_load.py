"""Exercise the private packaged loader with a sealed DBLP sample and local AWS stand-ins."""

import argparse
from collections import Counter
from contextlib import contextmanager
from hashlib import sha256
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from importlib.util import module_from_spec, spec_from_file_location
import json
from pathlib import Path
import subprocess
from threading import Thread
from urllib.parse import parse_qs, unquote, urlsplit
from xml.etree import ElementTree as ET


REPOSITORY = Path(__file__).resolve().parents[3]
SPEC = spec_from_file_location("known_answer_sample", REPOSITORY / "tests/integration/known_answer_sample.py")
SAMPLE = module_from_spec(SPEC)
SPEC.loader.exec_module(SAMPLE)

ACCOUNT = "123456789012"
REGION = "us-east-2"
CLUSTER = "cluster-TESTCLUSTER1"
WRITER = "fixture.cluster-local.us-east-2.neptune.amazonaws.com"
LOADER_ROLE = f"arn:aws:iam::{ACCOUNT}:role/fixture-graph-bulk-reader"
TABLE = f"arn:aws:dynamodb:{REGION}:{ACCOUNT}:table/fixture-ArtifactRegistry"
LOAD_ID = "f02357ec-b912-4a1b-bbee-69cbb0486961"
PRIVATE_ERROR = "private service failure fixture"
ABSENT = object()


def entity_tag(data):
    return '"' + sha256(data).hexdigest()[:32] + '"'


class LoadFixture(SAMPLE.SMOKE.CloudFixture):
    def __init__(self, publication, start_id=LOAD_ID, start_http=200, start_status="200 OK"):
        super().__init__()
        self.publication = publication
        self.objects = dict(publication.objects)
        self.start_id = start_id
        self.start_http = start_http
        self.start_status = start_status
        self.source = publication.prefix + "replay/neptune/"
        self.source_key = urlsplit(self.source).path.removeprefix("/")
        path = urlsplit(self.source)
        self.pk = f"neptune:{ACCOUNT}:{REGION}:{CLUSTER}:" + sha256(
            (path.hostname + path.path).encode()
        ).hexdigest()
        self.status = "LOAD_IN_PROGRESS"
        self.get_http = 200
        self.get_status = "200 OK"
        self.failed_feeds = ABSENT
        self.load_calls = Counter()
        self.load_manifest, = (row for row in SAMPLE.rows(self.objects[SAMPLE.MANIFEST])
                               if row["destination"] == "NEPTUNE")
        assert self.load_manifest["artifactUri"] == self.source
        assert self.load_manifest["recordCount"] == 334

    def key(self, table, row):
        assert table == TABLE, table
        assert row["pk"] == {"S": self.pk}, row["pk"]
        assert row["sk"] == {"S": "neptune-load-submission-v1"}, row["sk"]
        return table, row["pk"]["S"], row["sk"]["S"]

    def dispatch_load(self, method, address, headers, body):
        assert "Authorization" not in headers and "X-Amz-Security-Token" not in headers
        parts = urlsplit(address)
        path = unquote(parts.path)
        query = parse_qs(parts.query)
        target = headers.get("X-Amz-Target", "")
        if target.startswith("DynamoDB_"):
            operation = target.rsplit(".", 1)[1]
            self.load_calls[operation] += 1
            if operation == "GetItem":
                assert body["ConsistentRead"] is True
            return self.dynamo(operation, body)
        if path == "/loader" and method == "POST":
            self.load_calls["start"] += 1
            assert body == {"source": self.source, "format": "csv", "iamRoleArn": LOADER_ROLE,
                            "region": REGION, "mode": "NEW", "failOnError": True,
                            "userProvidedEdgeIds": True}, body
            result = {"payload": {"loadId": self.start_id}}
            if self.start_status is not None:
                result["status"] = self.start_status
            return self.start_http, result
        if path == f"/loader/{self.start_id}" and method == "GET":
            self.load_calls["status"] += 1
            if self.status == "upstream-error":
                return 500, {"message": PRIVATE_ERROR}
            payload = {"overallStatus": {
                "fullUri": self.source, "status": self.status, "totalRecords": 786,
                "totalDuplicates": 0, "parsingErrors": 0,
                "datatypeMismatchErrors": 0, "insertErrors": 0,
            }}
            if self.failed_feeds is not ABSENT:
                payload["failedFeeds"] = self.failed_feeds
            result = {"payload": payload}
            if self.get_status is not None:
                result["status"] = self.get_status
            return self.get_http, result
        assert method == "GET" and headers["x-amz-expected-bucket-owner"] == ACCOUNT
        if "list-type" in query:
            assert path.rstrip("/") == f"/{self.publication.bucket}"
            assert query["list-type"] == ["2"] and query["prefix"] == [self.source_key]
            root = ET.Element("ListBucketResult")
            ET.SubElement(root, "IsTruncated").text = "false"
            for relative, data in sorted(self.objects.items()):
                if relative.startswith("replay/neptune/"):
                    entry = ET.SubElement(root, "Contents")
                    ET.SubElement(entry, "Key").text = self.source_key.removesuffix(
                        "replay/neptune/"
                    ) + relative
                    ET.SubElement(entry, "ETag").text = entity_tag(data)
                    ET.SubElement(entry, "Size").text = str(len(data))
            return 200, (ET.tostring(root), {"Content-Type": "application/xml"})
        assert not query and path.startswith(self.publication.http_prefix)
        relative = path.removeprefix(self.publication.http_prefix)
        data = self.objects[relative]
        etag = entity_tag(data)
        if relative.startswith("replay/neptune/"):
            assert headers["If-Match"] == etag, relative
        return 200, (data, {"ETag": etag})

    def configuration(self):
        return {"version": 1, "accountId": ACCOUNT, "writerEndpoint": WRITER,
                "clusterResourceId": CLUSTER, "bulkRoleArn": LOADER_ROLE,
                "dynamoTables": SAMPLE.SMOKE.TABLES, "runId": self.publication.run["runId"],
                "exportUri": self.publication.prefix.removesuffix("/"),
                "publicationIndexHash": SAMPLE.SMOKE.digest(self.objects[SAMPLE.INDEX]),
                "loadManifestsHash": self.publication.manifest_hash}


@contextmanager
def endpoint(fixture):
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *_):
            pass

        def respond(self):
            length = int(self.headers.get("Content-Length", "0"))
            try:
                body = json.loads(self.rfile.read(length)) if length else None
                status, response = fixture.dispatch_load(self.command, self.path, self.headers, body)
            except (AssertionError, KeyError, ValueError) as error:
                fixture.failures.append(str(error))
                status, response = 500, {"message": PRIVATE_ERROR}
            if isinstance(response, tuple):
                data, headers = response
            else:
                data, headers = SAMPLE.SMOKE.encoded(response), {"Content-Type": "application/json"}
            try:
                self.send_response(status)
                self.send_header("Content-Length", str(len(data)))
                for key, value in headers.items():
                    self.send_header(key, value)
                self.end_headers()
                self.wfile.write(data)
            except (BrokenPipeError, ConnectionResetError):
                pass

        do_GET = respond
        do_POST = respond

    with ThreadingHTTPServer(("127.0.0.1", 0), Handler) as server:
        thread = Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            yield f"http://127.0.0.1:{server.server_port}"
        finally:
            server.shutdown()
            thread.join()


@contextmanager
def packaged_loader(java, jar, fixture):
    config = fixture.configuration()
    command = [str(java), "-jar", str(jar), "neptune-load"]
    with endpoint(fixture) as local:
        environment = {"AWS_REGION": REGION, "AWS_EC2_METADATA_DISABLED": "true",
                       "SCHOLARCHAIN_NEPTUNE_LOAD_FIXTURE_ENDPOINT": local}

        def invoke(expected, selected=config, extra=()):
            raw = SAMPLE.SMOKE.encoded(selected).decode() if isinstance(selected, dict) else selected
            result = subprocess.run([*command, *extra],
                                    env={**environment, "SCHOLARCHAIN_NEPTUNE_LOAD_CONFIG": raw},
                                    check=False, timeout=45, capture_output=True, text=True)
            assert (result.returncode, fixture.failures) == (expected, []), (result, fixture.failures)
            assert not result.stderr and PRIVATE_ERROR not in result.stdout
            return json.loads(result.stdout)

        yield invoke


def exercise(java, jar, publication):
    fixture = LoadFixture(publication)
    config = fixture.configuration()
    with packaged_loader(java, jar, fixture) as invoke:
        for invalid in (config | {"extra": "value"}, config | {"version": 2},
                        config | {"runId": "run:" + "a" * 32},
                        config | {"accountId": "987654321098"},
                        '{"version":2,' + SAMPLE.SMOKE.encoded(config).decode()[1:]):
            assert invoke(1, invalid) == {"schemaVersion": 1, "outcome": "invalid-config"}
        assert invoke(1, extra=("unexpected",)) == {"schemaVersion": 1, "outcome": "invalid-config"}
        assert not fixture.load_calls
        wrong = invoke(1, config | {"loadManifestsHash": "sha256:" + "a" * 64})
        assert wrong == {"schemaVersion": 1, "outcome": "failed"}
        assert not fixture.load_calls
        csv_path, = sorted(name for name in fixture.objects if name.startswith("replay/neptune/"))[:1]
        fixture.objects["replay/neptune/extra.csv"] = fixture.objects[csv_path]
        assert invoke(1) == wrong
        del fixture.objects["replay/neptune/extra.csv"]
        assert not fixture.load_calls
        pending = invoke(3)
        assert (pending["outcome"], pending["loadId"], pending["loadStatus"]) == (
            "pending", LOAD_ID, "LOAD_IN_PROGRESS")
        fixture.status = "upstream-error"
        assert invoke(1) == wrong
        assert fixture.load_calls["status"] == 2
        fixture.status = "LOAD_COMPLETED"
        for body_status in ("500 Internal Server Error", None):
            fixture.get_status = body_status
            assert invoke(1) == wrong
        fixture.get_status = "200 OK"
        fixture.get_http = 201
        assert invoke(1) == wrong
        fixture.get_http = 200
        for diagnostic in ([{"fullUri": fixture.source, "runNumber": 1,
                             "status": "LOAD_FAILED", "insertErrors": 1}], {}, None):
            fixture.failed_feeds = diagnostic
            assert invoke(1) == wrong
        fixture.failed_feeds = ABSENT
        receipt = invoke(0)
        fixture.failed_feeds = []
        assert receipt == invoke(0)
        assert receipt == {"schemaVersion": 1, "outcome": "verified", "runId": config["runId"],
                           "exportUri": config["exportUri"], "sourceUri": fixture.source,
                           "clusterResourceId": CLUSTER, "loadId": LOAD_ID,
                           "loadStatus": "LOAD_COMPLETED", "approvedRows": 334,
                           "publicationIndexHash": config["publicationIndexHash"],
                           "loadManifestsHash": config["loadManifestsHash"],
                           "counters": {"totalRecords": 786, "totalDuplicates": 0, "parsingErrors": 0,
                                        "datatypeMismatchErrors": 0, "insertErrors": 0}}
        assert fixture.load_calls["start"] == 1 and fixture.load_calls["status"] == 10
        record, = fixture.items.values()
        assert record["revision"] == {"N": "2"}
    return {"verified": receipt, "starts": 1, "statusReads": 10,
            "rejectedStatusReads": 7, "rejectedBeforeStart": 8,
            "jarSha256": sha256(jar.read_bytes()).hexdigest()}


def invalid_acknowledgement(java, jar, publication, **response):
    fixture = LoadFixture(publication, **response)
    with packaged_loader(java, jar, fixture) as invoke:
        held = invoke(4)
        assert held["outcome"] == "held-unknown" and "loadId" not in held
        assert fixture.start_id not in json.dumps(held)
        assert invoke(4) == held
        assert fixture.load_calls["start"] == 1 and fixture.load_calls["status"] == 0
        record, = fixture.items.values()
        assert record["revision"] == {"N": "2"}
        assert fixture.start_id not in record["payload"]["S"]
    return {"outcome": held["outcome"], "starts": 1, "statusReads": 0}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--publication", type=Path, required=True)
    parser.add_argument("--java", type=Path, required=True)
    parser.add_argument("--jar", type=Path, required=True)
    args = parser.parse_args()
    publication = SAMPLE.SamplePublication(args.publication)
    result = exercise(args.java, args.jar, publication)
    cases = {"invalidId": {"start_id": "malformed-load-id"},
             "contradictoryStatus": {"start_status": "500 Internal Server Error"},
             "omittedStatus": {"start_status": None},
             "unexpectedHttp": {"start_http": 201}}
    result["invalidAcknowledgements"] = {
        name: invalid_acknowledgement(args.java, args.jar, publication, **response)
        for name, response in cases.items()
    }
    print(json.dumps(result, sort_keys=True))


if __name__ == "__main__":
    main()
