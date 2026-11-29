"""Run the publisher CLI with local Hadoop and S3 command doubles."""

import gzip
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest


PUBLISHER = Path(__file__).resolve().parents[1] / "lib/bounded_hadoop_publication.py"
DOUBLES = Path(__file__).with_name("fixtures") / "bounded_hadoop_command.py"
REVISION = "4" * 40
SAMPLE_SHA = "60070d172bf81e6afc44d8d1678e8a2ccb330a1713764cac1c21dca37c06a30f"
JOBS = (
    "J01-dblp-extract", "J07-publication-team", "J08-coauthor-pair-expansion",
    "J09-graph-candidate-export",
)


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def record(path, payload):
    path.write_text(json.dumps(payload) + "\n", encoding="utf-8")


class BoundedHadoopPublicationTest(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.bin = self.root / "bin"
        self.bin.mkdir()
        for name in ("hadoop", "aws"):
            launcher = self.bin / name
            launcher.write_text(
                f'#!/bin/sh\nexec "{sys.executable}" -B "{DOUBLES}" {name} "$@"\n',
                encoding="utf-8",
            )
            launcher.chmod(0o700)
        self.env = {
            **os.environ, "PATH": str(self.bin) + os.pathsep + os.environ["PATH"],
            "SC_FIXTURE_ROOT": tmp.name,
        }
        self.prefix = self.root / "s3/fixture-curated/pipeline-work/fixture/hadoop"
        parent = self.root / "hdfs/tmp/scholarchain/fixture/hadoop/snapshot=dblp.sample"
        self.stages = [
            parent / f"run_id={idx:032x}" / job for idx, job in enumerate(JOBS, 1)
        ]
        self.result = self.root / "result.json"
        self.write_stages()

    def write_stages(self, *, pair_version=3, source=SAMPLE_SHA, scale=1, field_drops=0):
        snapshot = "snapshot:dblp:sample"
        ids = [f"run:{idx:032x}" for idx in range(1, 5)]
        parents = [[], ids[:1], ids[1:2], ids[:3]]
        counters = [
            dict(INPUT_RECORDS=24 * scale + 1, ACCEPTED_RECORDS=24 * scale, REJECTED_RECORDS=1,
                 WORKS_WRITTEN=24 * scale, MENTIONS_WRITTEN=59 * scale,
                 DETAILS_WRITTEN=24 * scale, REJECTS_WRITTEN=1 + field_drops,
                 **({"FIELD_DROPS": field_drops} if field_drops else {})),
            dict(INPUT_RECORDS=24 * scale, ACCEPTED_RECORDS=24 * scale, REJECTED_RECORDS=0,
                 AUTHORSHIP_WRITTEN=59 * scale, TEAMS_WRITTEN=15 * scale),
            dict(INPUT_RECORDS=15 * scale, ACCEPTED_RECORDS=15 * scale, REJECTED_RECORDS=0,
                 EMITTED_PAIRS=107 * scale),
            dict(INPUT_RECORDS=264 * scale, ACCEPTED_RECORDS=264 * scale, REJECTED_RECORDS=0,
                 REJECTS_WRITTEN=0),
        ]
        j09_rows = {
            "works": ("WorkRecord", 1, 24 * scale), "mentions": ("AuthorMention", 1, 59 * scale),
            "authorship": ("AuthorshipRecord", 1, 59 * scale),
            "teams": ("PublicationTeam", 2, 15 * scale),
            "pairs": ("CoauthorPairCandidate", pair_version, 107 * scale),
        }
        stage_specs = [
            {name: j09_rows[name] for name in ("works", "mentions")} |
            {"details": ("DblpWorkDetails", 1, 24 * scale), "rejects": ("RejectRecord", 1, 1 + field_drops)},
            {name: j09_rows[name] for name in ("authorship", "teams")},
            {"pairs": j09_rows["pairs"]},
            j09_rows,
        ]
        result_stages = []
        for idx, (stage, job, row_types) in enumerate(zip(self.stages, JOBS, stage_specs)):
            stage.mkdir(parents=True, exist_ok=True)
            (stage / "_SUCCESS").touch()
            manifest = stage / "_run-manifest.json"
            record(manifest, {
                "recordType": "RunManifest", "schemaVersion": 1, "codeVersion": REVISION,
                "jobName": job, "runId": ids[idx], "inputRunIds": parents[idx],
                "inputSnapshotIds": [snapshot], "configVersion": 1,
                "configDigest": "sha256:" + "b" * 64, "attempt": 1,
                "parameters": {
                    "policyVersion": "graph-export-v2", "outputSnapshotId": snapshot,
                    "sourceInputSha256": source,
                } if idx == 3 else {},
            })
            record(stage / "_counters.json", counters[idx])
            for name, (record_type, version, count) in row_types.items():
                partition = stage / name
                partition.mkdir(exist_ok=True)
                data = ("\n".join(
                    json.dumps({"recordType": record_type, "schemaVersion": version, "workId": n})
                    for n in range(count)
                ) + "\n").encode()
                mode = "m" if idx == 2 else "r"
                (partition / f"part-{mode}-00000.gz").write_bytes(gzip.compress(data, mtime=0))
            receipt = stage / "_bounded-hadoop-receipt.json"
            artifacts = {
                p.relative_to(stage).as_posix() + ("/" if p.is_dir() else ""):
                "directory" if p.is_dir() else "sha256:" + digest(p)
                for p in stage.rglob("*") if p != receipt
            }
            record(receipt, {
                "version": 1, "stage": "/".join(stage.parts[-3:]), "artifacts": artifacts,
            })
            result_stages.append({
                "path": "hdfs://fixture-host:8020/" +
                stage.relative_to(self.root / "hdfs").as_posix(),
                "jobName": job, "runId": ids[idx], "inputRunIds": parents[idx],
                "manifestSha256": digest(manifest), "receiptSha256": digest(receipt),
            })
        record(self.result, {
            "version": 1, "codeVersion": REVISION, "sourceSha256": source,
            "j09ManifestSha256": result_stages[-1]["manifestSha256"], "stages": result_stages,
        })

    def invoke(self, action, *flags):
        args = [sys.executable, "-B", str(PUBLISHER), action, "--bucket", "fixture-curated",
                "--run-id", "fixture", "--snapshot-label", "sample", "--code-version", REVISION,
                "--expected-bucket-owner", "123456789012"]
        if action == "publish":
            args += ["--result-file", str(self.result)]
        return subprocess.run(
            args + list(flags), env=self.env, capture_output=True, text=True, timeout=45,
        )

    def test_publish_seals_valid_bytes_last_and_supports_separate_readback(self):
        result = self.invoke("publish")
        self.assertEqual(result.returncode, 0, result.stderr)
        log = (self.root / "puts").read_text().splitlines()
        self.assertTrue(log[-1].endswith("/_PUBLICATION_SUCCESS"), log)
        self.assertIn("pipeline-work/fixture/hadoop/j09/pairs/part-r-00000.gz", log)
        index = self.prefix / "_publication-index.json"
        self.assertEqual((self.prefix / "_PUBLICATION_SUCCESS").read_text(),
                         "sha256:" + digest(index) + "\n")
        readback = self.invoke("verify")
        self.assertEqual(readback.returncode, 0, readback.stderr)
        result_json = json.loads(readback.stdout)
        self.assertEqual(result_json["acceptedRecords"], 264)
        self.assertEqual(result_json["pairRecords"], 107)
        s3_j09 = self.prefix / "j09"
        bridge = json.loads((s3_j09 / "_input-inventory.json").read_text())
        self.assertEqual(bridge["schemaVersion"], 1)
        self.assertEqual(bridge["decisions"], [])
        self.assertIn({"path": "_run-manifest.json",
                       "sha256": digest(s3_j09 / "_run-manifest.json")}, bridge["j09"])

    def test_a_larger_signed_input_is_checked_by_lineage_not_sample_counts(self):
        larger = "ab" * 32
        self.write_stages(source=larger, scale=3)
        flags = ("--source-sha256", larger, "--min-accepted-works", "72",
                 "--max-objects", "400", "--max-bytes", str(1 << 30))
        published = self.invoke("publish", *flags)
        self.assertEqual(published.returncode, 0, published.stderr)
        readback = self.invoke("verify", *flags)
        self.assertEqual(readback.returncode, 0, readback.stderr)
        report = json.loads(readback.stdout)
        self.assertEqual((report["acceptedRecords"], report["rejectedRecords"],
                          report["pairRecords"]), (792, 0, 321))
        # A post-Hadoop gate reads the J01 counters from the same receipt.
        self.assertEqual((report["hadoopAcceptedRecords"], report["hadoopInputRecords"]), (72, 73))
        self.assertEqual(report["sourceSha256"], larger)
        index = json.loads((self.prefix / "_publication-index.json").read_text())
        self.assertEqual(index["sourceSha256"], larger)

    def test_a_larger_input_is_refused_over_its_bounds_or_a_different_source(self):
        larger = "ab" * 32
        self.write_stages(source=larger, scale=3)
        flags = ["--source-sha256", larger, "--min-accepted-works", "72",
                 "--max-objects", "400", "--max-bytes", str(1 << 30)]
        for changed, message in (
            ({"--source-sha256": "cd" * 32}, "sample or code revision"),
            ({"--min-accepted-works": "74"}, "signed input"),
            # INPUT_RECORDS is 73, but only the 72 accepted works count toward the floor.
            ({"--min-accepted-works": "73"}, "signed input"),
            ({"--max-objects": "10"}, "artifact count"),
            ({"--max-bytes": "100"}, "oversized"),
        ):
            with self.subTest(changed=changed):
                args = dict(zip(flags[::2], flags[1::2])) | changed
                result = self.invoke("publish", *[x for pair in args.items() for x in pair])
                self.assertNotEqual(result.returncode, 0)
                self.assertRegex(result.stderr, message)
                self.assertFalse((self.root / "puts").exists())

    @staticmethod
    def library():
        sys.path.insert(0, str(PUBLISHER.parent))
        try:
            import bounded_hadoop_publication as publication
            import phase12_ops as ops
        finally:
            sys.path.remove(str(PUBLISHER.parent))
        return publication, ops

    def test_the_floor_counts_accepted_works_not_every_input_record(self):
        publication, ops = self.library()
        scope = publication.Scope("fixture-curated", "123456789012", "fixture", "label", REVISION,
                                  source_sha="ab" * 32, min_works=102000)
        # All record types counted as input would pass: 120,000 input, 50,000 accepted works.
        counters = dict(INPUT_RECORDS=120000, ACCEPTED_RECORDS=50000, REJECTED_RECORDS=70000,
                        WORKS_WRITTEN=50000, MENTIONS_WRITTEN=1, DETAILS_WRITTEN=50000,
                        REJECTS_WRITTEN=70000)
        with self.assertRaisesRegex(ops.OperationError, "below the signed input floor"):
            publication.stage_counters(0, counters, [], scope)
        accepted = counters | {"ACCEPTED_RECORDS": 102000, "REJECTED_RECORDS": 18000,
                               "WORKS_WRITTEN": 102000, "DETAILS_WRITTEN": 102000,
                               "REJECTS_WRITTEN": 18000}
        publication.stage_counters(0, accepted, [], scope)

    def test_rejects_written_reconcile_with_rejected_records_plus_field_drops(self):
        publication, ops = self.library()
        scope = publication.Scope("fixture-curated", "123456789012", "fixture", "label", REVISION,
                                  source_sha="ab" * 32)
        base = dict(INPUT_RECORDS=11, ACCEPTED_RECORDS=10, REJECTED_RECORDS=1, WORKS_WRITTEN=10,
                    MENTIONS_WRITTEN=20, DETAILS_WRITTEN=10)
        # Hadoop's invariant: REJECTS_WRITTEN = REJECTED_RECORDS + FIELD_DROPS.
        publication.stage_counters(0, base | {"REJECTS_WRITTEN": 3, "FIELD_DROPS": 2}, [], scope)
        publication.stage_counters(0, base | {"REJECTS_WRITTEN": 1}, [], scope)
        for changed in ({"REJECTS_WRITTEN": 1, "FIELD_DROPS": 2},
                        {"REJECTS_WRITTEN": 3, "FIELD_DROPS": 1},
                        {"REJECTS_WRITTEN": 2}):
            with self.subTest(changed=changed), self.assertRaisesRegex(
                ops.OperationError, "differ from the signed input",
            ):
                publication.stage_counters(0, base | changed, [], scope)

    def test_a_run_with_field_drops_publishes_and_reads_back(self):
        larger = "ab" * 32
        self.write_stages(source=larger, scale=3, field_drops=2)
        flags = ("--source-sha256", larger, "--min-accepted-works", "72",
                 "--max-objects", "400", "--max-bytes", str(1 << 30))
        published = self.invoke("publish", *flags)
        self.assertEqual(published.returncode, 0, published.stderr)
        readback = self.invoke("verify", *flags)
        self.assertEqual(readback.returncode, 0, readback.stderr)
        self.assertEqual(json.loads(readback.stdout)["hadoopAcceptedRecords"], 72)

    def test_a_larger_input_still_requires_consistent_stage_lineage(self):
        larger = "ab" * 32
        self.write_stages(source=larger, scale=3)
        counters = self.stages[2] / "_counters.json"
        # Hash-consistent receipts cannot hide a J08 input that differs from J07 teams.
        record(counters, json.loads(counters.read_text()) | {"INPUT_RECORDS": 14})
        receipt_path = self.stages[2] / "_bounded-hadoop-receipt.json"
        receipt = json.loads(receipt_path.read_text())
        receipt["artifacts"]["_counters.json"] = "sha256:" + digest(counters)
        record(receipt_path, receipt)
        result = json.loads(self.result.read_text())
        result["stages"][2]["receiptSha256"] = digest(receipt_path)
        record(self.result, result)
        published = self.invoke("publish", "--source-sha256", larger)
        self.assertNotEqual(published.returncode, 0)
        self.assertIn("inconsistent record counters", published.stderr)
        self.assertFalse((self.root / "puts").exists())

    def test_sample_counts_stay_pinned_when_the_sample_digest_is_signed(self):
        self.write_stages(scale=3)
        result = self.invoke("publish")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("sample counters", result.stderr)

    def test_replay_compares_bytes_and_refuses_to_heal_a_sealed_run(self):
        self.assertEqual(self.invoke("publish").returncode, 0)
        original_puts = (self.root / "puts").read_bytes()
        self.assertEqual(self.invoke("publish").returncode, 0)
        self.assertEqual((self.root / "puts").read_bytes(), original_puts)
        pair = self.prefix / "j09/pairs/part-r-00000.gz"
        original_size = pair.stat().st_size
        pair.write_bytes(b"x" * original_size)
        result = self.invoke("verify")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("SHA-256", result.stderr)
        self.assertNotEqual(self.invoke("publish").returncode, 0)
        self.assertEqual(pair.read_bytes(), b"x" * original_size)

    def test_rejects_corrupt_hadoop_bytes_before_the_first_put(self):
        (self.stages[0] / "works/part-r-00000.gz").write_bytes(b"replacement")
        result = self.invoke("publish")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("SHA-256", result.stderr)
        self.assertFalse((self.root / "puts").exists())

    def test_rejects_stage_paths_outside_the_submitted_hdfs_run(self):
        receipt = json.loads(self.result.read_text())
        receipt["stages"][2]["path"] = receipt["stages"][2]["path"].replace("/fixture/", "/other/")
        record(self.result, receipt)
        result = self.invoke("publish")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("stage path", result.stderr)
        self.assertFalse((self.root / "puts").exists())

    def test_rejects_receipt_stages_from_different_hdfs_namespaces(self):
        receipt = json.loads(self.result.read_text())
        receipt["stages"][2]["path"] = receipt["stages"][2]["path"].replace(
            "fixture-host:8020", "other-host:8020",
        )
        record(self.result, receipt)
        result = self.invoke("publish")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("HDFS namespace", result.stderr)
        self.assertFalse((self.root / "puts").exists())

    def test_rejects_hash_consistent_non_v3_pairs(self):
        self.write_stages(pair_version=2)
        result = self.invoke("publish")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("typed J09", result.stderr)
        self.assertFalse((self.root / "puts").exists())

    def test_rejects_a_hash_consistent_receipt_with_missing_j01_reject_evidence(self):
        result = json.loads(self.result.read_text())
        receipt_path = self.stages[0] / "_bounded-hadoop-receipt.json"
        receipt = json.loads(receipt_path.read_text())
        for key in tuple(receipt["artifacts"]):
            if key.startswith("rejects/"):
                del receipt["artifacts"][key]
        record(receipt_path, receipt)
        result["stages"][0]["receiptSha256"] = digest(receipt_path)
        record(self.result, result)
        publication = self.invoke("publish")
        self.assertNotEqual(publication.returncode, 0)
        self.assertIn("rejects", publication.stderr)
        self.assertFalse((self.root / "puts").exists())

    def test_interrupted_publication_resumes_only_with_matching_bytes(self):
        pending = self.prefix / "j09/_run-manifest.json"
        pending.parent.mkdir(parents=True)
        pending.write_bytes((self.stages[-1] / pending.name).read_bytes())
        bad = self.prefix / "j09/pairs/part-r-00000.gz"
        bad.parent.mkdir(parents=True)
        bad.write_bytes(b"conflict")
        self.assertNotEqual(self.invoke("publish").returncode, 0)
        self.assertEqual(bad.read_bytes(), b"conflict")
        self.assertFalse((self.prefix / "_PUBLICATION_SUCCESS").exists())
        bad.unlink()
        resumed = self.invoke("publish")
        self.assertEqual(resumed.returncode, 0, resumed.stderr)
        self.assertTrue((self.prefix / "_PUBLICATION_SUCCESS").is_file())


if __name__ == "__main__":
    unittest.main()
