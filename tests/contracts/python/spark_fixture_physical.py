"""Check physical Parquet and Neptune CSV from a bounded Spark run without AWS."""

import argparse
import csv
import json
import subprocess
from pathlib import Path
from urllib.parse import urlsplit


def ndjson(file):
    with file.open(encoding="utf-8") as lines:
        return [json.loads(line) for line in lines]


def check_parquet(root, classpath, manifests):
    source = Path(__file__).resolve().parents[1] / "resources" / "SparkFixtureParquet.java"
    process = subprocess.run(
        ["java", "-cp", classpath, str(source), str(root)],
        stdout=subprocess.PIPE,
        text=True,
    )
    process.check_returncode()
    actual = {}
    for line in process.stdout.splitlines():
        path, count = line.split("\t")
        assert path not in actual, path
        actual[path] = int(count)
    base = f"/spark/{root.parent.name}/{root.name}/"
    parquet_manifests = {}
    for record in manifests:
        uri = urlsplit(record["artifactUri"])
        assert uri.path.startswith(base), uri
        path = uri.path.removeprefix(base)
        if record["destination"] == "S3" and path.startswith("parquet/"):
            assert path not in parquet_manifests, path
            parquet_manifests[path] = record["recordCount"]
    mirror = {
        path: count for path, count in actual.items()
        if path.startswith("parquet/load-manifests/")
    }
    v1_tables = {
        "community-memberships", "community-sizes", "cross-community-edges",
        "path-evidence", "semantic-documents", "load-manifests",
    }
    assert v1_tables <= {Path(file).parent.name for file in actual}, "missing v1 table"
    assert mirror and sum(mirror.values()) == len(manifests), mirror
    assert actual == parquet_manifests | mirror, "Parquet footer counts differ from manifests"
    print(f"Parquet footers verified {len(actual)} files, including {len(mirror)} manifest mirror")


def check_csv(root, manifests):
    nodes, edges = {}, {}
    for shard in sorted((root / "replay/graph").glob("part-*")):
        for record in ndjson(shard):
            if record["recordType"] == "GraphNode":
                nodes[record["nodeId"]] = record
            elif record["recordType"] == "GraphEdge":
                edges[record["edgeId"]] = record
    count = len(nodes) + len(edges)
    neptune = [row for row in manifests if row["destination"] == "NEPTUNE"]
    assert len(neptune) == 1 and neptune[0]["recordCount"] == count, neptune
    csv_files = sorted((root / "replay/neptune").glob("*.csv"))
    seen_nodes, seen_edges = set(), set()
    int_fields = {
        "firstCollaborationYear", "lastCollaborationYear", "windowStartYear", "windowEndYear"
    }
    for file in csv_files:
        with file.open(encoding="utf-8", newline="") as raw:
            reader = csv.DictReader(raw, strict=True)
            headers = reader.fieldnames
            assert headers and len(headers) == len(set(headers)), file
            is_edge = headers[:4] == ["~id", "~from", "~to", "~label"]
            metadata = ("~id", "~from", "~to", "~label") if is_edge else ("~id", "~label")
            assert headers[:len(metadata)] == list(metadata), file
            if is_edge:
                assert {f"{field}:Int" for field in int_fields} <= set(headers), file
                assert "jointPublicationCount:Long" in headers, file
            else:
                assert "displayName:String(single)" in headers, file
            for csv_row in reader:
                assert None not in csv_row and all(v is not None for v in csv_row.values()), file
                row_id = csv_row["~id"]
                source = (edges if is_edge else nodes)[row_id]
                seen = seen_edges if is_edge else seen_nodes
                assert row_id not in seen, row_id
                seen.add(row_id)
                props = {
                    key.split(":", 1)[0]: value for key, value in csv_row.items()
                    if not key.startswith("~")
                }
                assert len(props) == len(headers) - len(metadata), file
                expected = dict(source["properties"])
                expected.update(source["provenance"])
                for key in ("snapshotId", "policyVersion", "promptVersion"):
                    expected[key] = expected[key] or ""
                assert json.loads(props.pop("sourceRecordIds")) == expected.pop(
                    "sourceRecordIds"
                ), row_id
                if is_edge:
                    assert csv_row["~label"] == source["edgeType"], row_id
                    assert csv_row["~from"] == source["fromId"], row_id
                    assert csv_row["~to"] == source["toId"], row_id
                else:
                    assert csv_row["~label"] == source["nodeClass"], row_id
                    expected["displayName"] = source["label"]
                assert expected.keys() <= props.keys(), row_id
                assert all(props[k] == expected.get(k, "") for k in props), row_id
    assert seen_nodes == nodes.keys() and seen_edges == edges.keys(), "Neptune IDs differ"
    print(f"Neptune CSV verified {count} records and payloads across {len(csv_files)} shards")


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("output_root", type=Path, help="completed Spark run/window directory")
    cli.add_argument("--classpath", required=True, help="pinned Spark test full classpath")
    args = cli.parse_args()
    root = args.output_root.resolve(strict=True)
    manifests = ndjson(root / "_load-manifests.ndjson")
    check_parquet(root, args.classpath, manifests)
    check_csv(root, manifests)


if __name__ == "__main__":
    main()
