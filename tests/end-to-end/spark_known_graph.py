"""Generate fixture decisions from real J09 mentions and check public Spark artifacts."""

import argparse
from base64 import b64decode
from decimal import Decimal
import gzip
from hashlib import sha256
import json
from pathlib import Path
import subprocess
from urllib.parse import unquote, urlsplit


LABELS = dict(zip("ABCDEFG", ("Ada", "Bo", "Cai", "Dina", "Eli", "Flo", "Gia")))
BASELINE = (2000, 2002)
COMPARISON = (2001, 2003)


def stable_hash(domain, *fields):
    return sha256("\x1f".join((domain, *fields)).encode()).hexdigest()[:32]


def researcher_ids():
    # The order makes tied choices hand-checkable and still uses valid stable IDs.
    anchors = (f"dblp-person:fixture/{name.lower()}" for name in LABELS.values())
    digests = sorted(stable_hash("scholarchain/researcher/v1", anchor) for anchor in anchors)
    return dict(zip(LABELS, (f"researcher:sc1:{digest}" for digest in digests)))


def write_decisions(j09, destination, provenance_style):
    mentions = []
    for shard in sorted((j09 / "mentions").glob("part-*.gz")):
        with gzip.open(shard, "rt", encoding="utf-8") as lines:
            mentions.extend(map(json.loads, lines))
    ids = researcher_ids()
    by_name = {f"{name} Fixture": ids[label] for label, name in LABELS.items()}
    assert len(mentions) == 15, f"expected 15 mentions from J09, got {len(mentions)}"
    assert {m["rawName"] for m in mentions} == by_name.keys(), "J09 fixture author names"
    assert len({m["mentionId"] for m in mentions}) == len(mentions), "unique source mentions"
    run = "run:" + stable_hash("scholarchain/known-graph-test-decisions/v1", "DBLP")
    with destination.open("x", encoding="utf-8") as output:
        for mention in sorted(mentions, key=lambda m: m["mentionId"]):
            provenance = dict(mention["provenance"], runId=run, policyVersion="known-graph-v1")
            if provenance_style == "scholarchain":
                provenance.update(sourceType="SCHOLARCHAIN", sourceRecordIds=[mention["mentionId"]],
                                  snapshotId=None)
            target = by_name[mention["rawName"]]
            row = dict(
                recordType="MatchDecision", schemaVersion=1, sourceId=mention["mentionId"],
                targetId=target, features={}, rulesFired=["fixture-identities"],
                decision="ACCEPTED", confidence=1.0, reasonCodes=["FIXTURE_IDENTITY"],
                modelId=None, decidedAt="2026-11-23T00:00:00Z", provenance=provenance,
            )
            print(json.dumps(row, ensure_ascii=False), file=output)
    print(f"Wrote {len(mentions)} acceptance assertions for actual J09 mentions to {destination}")
    print(json.dumps(ids, sort_keys=True))


def ndjson(directory):
    return [json.loads(line) for shard in sorted(directory.glob("part-*"))
            for line in shard.read_text(encoding="utf-8").splitlines()]


class PhysicalRow:
    def __init__(self, fields):
        self.fields = fields

    def get(self, name, kind, nullable=False):
        actual, value = self.fields[name]
        if nullable and actual == "null":
            return None
        assert actual == kind, (name, kind, actual)
        if kind == "BINARY":
            return b64decode(value, validate=True).decode()
        if kind == "list":
            return [self.get(f"{name}.{i}", "BINARY") for i in range(int(value))]
        if kind == "struct":
            prefix = name + "."
            return PhysicalRow({k.removeprefix(prefix): v for k, v in self.fields.items()
                                if k.startswith(prefix)})
        if kind == "DOUBLE":
            return float(value)
        if kind == "BOOLEAN":
            return {"true": True, "false": False}[value]
        return int(value)


TEXT = "BINARY"
INT = "INT32"
LONG = "INT64"
DOUBLE = "DOUBLE"


def read_parquet(root, classpath, tables):
    source = Path(__file__).with_name("SparkAnalyticsRows.java")
    result = subprocess.run(
        ["java", "-cp", classpath, str(source), str(root), *tables],
        check=True, stdout=subprocess.PIPE, text=True,
    )
    rows = {table: [] for table in tables}
    for line in result.stdout.splitlines():
        table, *cells = line.split("\t")
        fields = {}
        for cell in cells:
            name, kind, value = cell.split(":", 2)
            assert name not in fields, (table, name)
            fields[name] = (kind, value)
        rows[table].append(PhysicalRow(fields))
    return rows


def equal(actual, expected, clue):
    assert actual == expected, f"{clue}: expected {expected!r}, got {actual!r}"


def check_records(rows, manifest, window=None, record_type=None):
    for row in rows:
        equal(row.get("schemaVersion", INT), 1, "schema version")
        label = row.get("recordType", TEXT)
        assert label, "typed record name"
        if record_type:
            equal(label, record_type, "record type")
        if window:
            found = (row.get("windowStartYear", INT), row.get("windowEndYear", INT))
            equal(found, window, "inclusive window")
        provenance = row.get("provenance", "struct")
        equal(provenance.get("sourceType", TEXT), "SCHOLARCHAIN", "derived source type")
        equal(provenance.get("runId", TEXT), manifest["runId"], "producing run")
        sources = provenance.get("sourceRecordIds", "list")
        assert sources and all(sources), "nonempty provenance sources"
        version = provenance.get("policyVersion", TEXT, nullable=True)
        prompt = provenance.get("promptVersion", TEXT, nullable=True)
        assert version or prompt, "required provenance version"


def index_rows(rows, name):
    result = {}
    for row in rows:
        key = row.get(name, TEXT)
        assert key not in result, f"duplicate {name}: {key}"
        result[key] = row
    return result


def check_pairs(root, ids):
    rows = ndjson(root / "replay/graph")
    coauthors = [r for r in rows if r["recordType"] == "CoauthorEdge"]
    pairs = {(r["researcherA"], r["researcherB"]): r for r in coauthors}
    equal(len(pairs), len(coauthors), "unique coauthor pairs")
    triangle = (2000, 2001, ["triangle-first", "triangle-second"])
    expected = dict(AB=triangle, AC=triangle, BC=triangle,
                    CD=(2002, 2002, ["tail"]), EF=(2001, 2001, ["dyad"]))
    equal(set(pairs), {(ids[a], ids[b]) for a, b in expected}, "baseline coauthor pairs")
    weights = {r["properties"]["coauthorEdgeId"]: Decimal(r["properties"]["influenceWeight"])
               for r in rows if r.get("edgeType") == "COAUTHORED_WITH"}
    for (a, b), (first, last, works) in expected.items():
        pair = pairs[ids[a], ids[b]]
        equal((pair["jointPublicationCount"], pair["firstCollaborationYear"],
               pair["lastCollaborationYear"]), (len(works), first, last), f"{a}{b} joint works")
        equal(pair["representativeWorkIds"], list(map(work_id, works)), f"{a}{b} support IDs")
        equal(weights[pair["edgeId"]], Decimal(1), f"{a}{b} D3 influence")
    return {endpoints: pair["edgeId"] for endpoints, pair in pairs.items()}


def work_id(suffix):
    return f"work:dblp:conf/fixture/{suffix}"


def check_metrics(metrics, ids, expected):
    equal(set(metrics), {ids[label] for label in expected}, "metric researcher coverage")
    names = (
        ("publicationCount", LONG), ("distinctCoauthorCount", LONG),
        ("totalCoauthorOccurrences", LONG), ("averageCoauthorsPerPaper", DOUBLE),
        ("maximumCoauthorsOnOnePaper", LONG), ("weightedDegree", DOUBLE),
        ("componentSize", LONG), ("coreness", INT), ("bridgeScore", DOUBLE),
    )
    for label, (values, works, comp, community) in expected.items():
        row = metrics[ids[label]]
        equal(tuple(row.get(name, kind) for name, kind in names), values, f"{label} metrics")
        equal(row.get("maximumTeamWorkIds", "list"), sorted(map(work_id, works)),
              f"{label} supporting maximum works")
        equal(row.get("componentId", TEXT), ids[comp], f"{label} component representative")
        equal(row.get("communityId", TEXT), ids[community], f"{label} community representative")


def check_baseline(tables, root, ids):
    ties = ("triangle-first", "triangle-second")
    expected = {
        "A": ((2, 2, 4, 2.0, 2, 4.0, 4, 2, 1.0), ties, "A", "A"),
        "B": ((2, 2, 4, 2.0, 2, 4.0, 4, 2, 1.0), ties, "A", "A"),
        "C": ((3, 3, 5, 5 / 3, 2, 5.0, 4, 2, 3.0), ties, "A", "C"),
        "D": ((1, 1, 1, 1.0, 1, 1.0, 4, 1, 1.0), ("tail",), "A", "D"),
        "E": ((1, 1, 1, 1.0, 1, 1.0, 2, 1, 0.0), ("dyad",), "E", "E"),
        "F": ((1, 1, 1, 1.0, 1, 1.0, 2, 1, 0.0), ("dyad",), "E", "E"),
        "G": ((1, 0, 0, 0.0, 0, 0.0, 1, 0, 0.0), ("solo",), "G", "G"),
    }
    check_metrics(index_rows(tables["researcher-metrics"], "researcherId"), ids, expected)
    components = index_rows(tables["components"], "researcherId")
    cores = index_rows(tables["k-core"], "researcherId")
    bridges = index_rows(tables["bridges"], "researcherId")
    for table in (components, cores, bridges):
        equal(set(table), set(ids.values()), "one row per researcher")
    for label, (values, _, comp, _) in expected.items():
        key = ids[label]
        equal(components[key].get("componentId", TEXT), ids[comp], f"{label} component")
        equal(components[key].get("componentSize", LONG), values[6], f"{label} component size")
        equal(cores[key].get("coreness", INT), values[7], f"{label} coreness")
        distinct, neighbors = {"A": (1, 1), "B": (1, 1), "C": (2, 3),
                               "D": (1, 1)}.get(label, (0, 0))
        bridge = bridges[key]
        equal(bridge.get("externalCommunityCount", LONG), distinct, f"{label} external groups")
        equal(bridge.get("crossCommunityCoauthorCount", LONG), neighbors, f"{label} cross degree")
        equal(bridge.get("fractionalCrossCommunityDegree", DOUBLE), values[8],
              f"{label} bridge influence")
    sizes = index_rows(tables["component-sizes"], "componentId")
    equal({key: row.get("memberCount", LONG) for key, row in sizes.items()},
          {ids["A"]: 4, ids["E"]: 2, ids["G"]: 1}, "component size distribution")

    paths = {}
    for row in tables["path-queries"]:
        key = row.get("researcherA", TEXT), row.get("researcherB", TEXT)
        assert key not in paths, f"duplicate query {key}"
        paths[key] = row
    equal(set(paths), {(ids["A"], ids[end]) for end in "DF"}, "canonical query endpoints")
    found = paths[ids["A"], ids["D"]]
    equal(found.get("status", TEXT), "FOUND", "A to D status")
    equal(found.get("hopCount", INT), 2, "A to D hop count")
    edge_ids = check_pairs(root, ids)
    replay = ndjson(root / "replay/dynamodb")
    evidence_id = found.get("evidenceId", TEXT)
    evidence, = [row for row in replay if row.get("evidenceId") == evidence_id]
    equal(evidence["researcherIds"], [ids[key] for key in "ACD"], "A to D path")
    equal(evidence["coauthorEdgeIds"], [edge_ids[ids[a], ids[b]] for a, b in ("AC", "CD")],
          "ordered coauthor evidence")
    disconnected = paths[ids["A"], ids["F"]]
    equal(disconnected.get("status", TEXT), "DISCONNECTED", "A to F status")
    equal(disconnected.get("hopCount", INT, nullable=True), None, "A to F hops")
    equal(disconnected.get("evidenceId", TEXT, nullable=True), None, "A to F evidence")
    equal({r["researcherId"]: r["communityId"] for r in replay
           if r["recordType"] == "CommunityMembership"},
          {ids[key]: ids[value[3]] for key, value in expected.items()}, "replayed communities")


def check_temporal(rows, ids):
    temporal = index_rows(rows, "researcherId")
    equal(set(temporal), set(ids.values()), "outer temporal join covers vanished researchers")
    expected = {
        "A": ((1, 2, 2, 2.0, 2, 2.0, 6, 2, 0.5), ("triangle-second",), "A", "A"),
        "B": ((1, 2, 2, 2.0, 2, 2.0, 6, 2, 0.5), ("triangle-second",), "A", "A"),
        "C": ((2, 3, 3, 1.5, 2, 3.0, 6, 2, 1.0), ("triangle-second",), "A", "C"),
        "D": ((2, 2, 2, 1.0, 1, 2.0, 6, 1, 1.0), ("tail", "merge"), "A", "C"),
        "E": ((2, 2, 2, 1.0, 1, 2.0, 6, 1, 2.0), ("dyad", "merge"), "A", "E"),
        "F": ((1, 1, 1, 1.0, 1, 1.0, 6, 1, 1.0), ("dyad",), "A", "F"),
    }
    comparison = {key: row.get("comparison", "struct", nullable=True)
                  for key, row in temporal.items()}
    equal(comparison.pop(ids["G"]), None, "the 2000 solo work left the comparison window")
    check_metrics(comparison, ids, expected)
    kinds = (
        ("distinctCoauthorChange", LONG), ("averageCoauthorsChange", DOUBLE),
        ("maximumCoauthorsChange", LONG), ("componentChanged", "BOOLEAN"),
        ("componentSizeChange", LONG), ("communityChanged", "BOOLEAN"),
        ("bridgeScoreChange", DOUBLE), ("externalCommunityCountChange", LONG),
    )
    changes = {
        "A": (0, 0.0, 0, True, 2, False, -0.5, 0),
        "B": (0, 0.0, 0, True, 2, False, -0.5, 0),
        "C": (0, 1.5 - 5 / 3, 0, True, 2, True, -2.0, -1),
        "D": (1, 0.0, 0, True, 2, True, 0.0, 0),
        "E": (1, 0.0, 0, True, 4, True, 2.0, 2),
        "F": (0, 0.0, 0, True, 4, True, 1.0, 1),
        "G": (None,) * len(kinds),
    }
    for label, expected_change in changes.items():
        row = temporal[ids[label]]
        equal(tuple(row.get(f"{side}Window{endpoint}Year", INT)
                    for side in ("baseline", "comparison") for endpoint in ("Start", "End")),
              BASELINE + COMPARISON, f"{label} temporal windows")
        baseline = row.get("baseline", "struct")
        equal(baseline.get("researcherId", TEXT), ids[label], f"{label} baseline identity")
        for side, window in ((baseline, BASELINE), (comparison.get(ids[label]), COMPARISON)):
            if side is not None:
                equal((side.get("windowStartYear", INT), side.get("windowEndYear", INT)),
                      window, f"{label} nested metrics window")
                provenance = side.get("provenance", "struct")
                assert provenance.get("sourceRecordIds", "list"), "nested provenance sources"
                equal(provenance.get("runId", TEXT), row.get("provenance", "struct")
                      .get("runId", TEXT), "nested producing run")
        actual_change = tuple(row.get(name, kind, nullable=True) for name, kind in kinds)
        equal(actual_change, expected_change, f"{label} temporal deltas")


def check_chain(manifest, j09, decisions):
    original = json.loads((j09 / "_run-manifest.json").read_text(encoding="utf-8"))
    assert original["runId"] in manifest["inputRunIds"], "J09 source run was not selected"
    assert set(original["inputSnapshotIds"]) <= set(manifest["inputSnapshotIds"]), "J09 snapshots"
    selected, = json.loads(manifest["parameters"]["decisionArtifacts"])
    uri = urlsplit(selected["uri"])
    equal(uri.scheme, "file", "local decision artifact URI")
    equal(Path(unquote(uri.path)).resolve(), decisions.resolve(strict=True), "decision artifact")
    equal(selected["sha256"].removeprefix("sha256:"), sha256(decisions.read_bytes()).hexdigest(),
          "selected decision bytes")


def check(root, classpath, j09, decisions):
    assert (root / "_SUCCESS").is_file(), "Spark publication marker"
    manifest = json.loads((root / "_run-manifest.json").read_text(encoding="utf-8"))
    check_chain(manifest, j09, decisions)
    counters = json.loads((root / "_counters.json").read_text(encoding="utf-8"))
    for key, expected in (("largest-component-size", 4), ("singleton-researchers", 1),
                          ("component-sizes", 3), ("researcher-metrics", 7)):
        equal(counters[key], expected, f"published {key} counter")
    expected = {
        "researcher-metrics": "ResearcherMetrics",
        "components": None, "component-sizes": None, "bridges": None,
        "k-core": None, "path-queries": None, "temporal-comparison": None,
    }
    tables = read_parquet(root, classpath, expected)
    for name, rows in tables.items():
        assert rows, f"{name} has no output rows"
        check_records(rows, manifest, None if name == "temporal-comparison" else BASELINE,
                      expected[name])
    ids = researcher_ids()
    check_baseline(tables, root, ids)
    check_temporal(tables["temporal-comparison"], ids)
    print("Known graph passed: 7 researchers, 5 pairs, component sizes 4/2/1")
    print("Path A-C-D: 2 hops; A-F: disconnected; triangle cores 2; singleton core 0")
    print("Inclusive 2000-2002 vs 2001-2003: 6 retained, 1 departed")
    print("Verified physical Parquet rows: " + json.dumps({k: len(v) for k, v in tables.items()}))


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    actions = cli.add_subparsers(dest="action", required=True)
    decisions = actions.add_parser("decisions", help="build fixture inputs from J09 mentions")
    decisions.add_argument("j09", type=Path)
    decisions.add_argument("destination", type=Path)
    decisions.add_argument("--provenance", choices=("dblp", "scholarchain"), default="dblp")
    verify = actions.add_parser("check", help="verify the completed Spark window")
    verify.add_argument("root", type=Path)
    verify.add_argument("--classpath", required=True, help="pinned Spark test classpath")
    verify.add_argument("--j09", required=True, type=Path, help="input J09 directory")
    verify.add_argument("--decisions", required=True, type=Path, help="input decision artifact")
    args = cli.parse_args()
    if args.action == "decisions":
        write_decisions(args.j09, args.destination, args.provenance)
    else:
        check(args.root, args.classpath, args.j09, args.decisions)


if __name__ == "__main__":
    main()
