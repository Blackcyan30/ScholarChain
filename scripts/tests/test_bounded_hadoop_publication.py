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

    def write_stages(self, *, pair_version=3):
        snapshot = "snapshot:dblp:sample"
        ids = [f"run:{idx:032x}" for idx in range(1, 5)]
        parents = [[], ids[:1], ids[1:2], ids[:3]]
        counters = [
            dict(INPUT_RECORDS=25, ACCEPTED_RECORDS=24, REJECTED_RECORDS=1,
                 WORKS_WRITTEN=24, MENTIONS_WRITTEN=59, DETAILS_WRITTEN=24, REJECTS_WRITTEN=1),
            dict(INPUT_RECORDS=24, ACCEPTED_RECORDS=24, REJECTED_RECORDS=0,
                 AUTHORSHIP_WRITTEN=59, TEAMS_WRITTEN=15),
            dict(INPUT_RECORDS=15, ACCEPTED_RECORDS=15, REJECTED_RECORDS=0,
                 EMITTED_PAIRS=107),
            dict(INPUT_RECORDS=264, ACCEPTED_RECORDS=264, REJECTED_RECORDS=0,
                 REJECTS_WRITTEN=0),
        ]
        j09_rows = {
            "works": ("WorkRecord", 1, 24), "mentions": ("AuthorMention", 1, 59),
            "authorship": ("AuthorshipRecord", 1, 59), "teams": ("PublicationTeam", 2, 15),
            "pairs": ("CoauthorPairCandidate", pair_version, 107),
        }
        stage_specs = [
            {name: j09_rows[name] for name in ("works", "mentions")} |
            {"details": ("DblpWorkDetails", 1, 24), "rejects": ("RejectRecord", 1, 1)},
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
                    "sourceInputSha256": SAMPLE_SHA,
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
            "version": 1, "codeVersion": REVISION, "sourceSha256": SAMPLE_SHA,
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
