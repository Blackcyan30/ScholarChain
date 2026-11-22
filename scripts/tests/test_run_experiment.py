"""Offline contract checks for the Phase 15 vector preflight."""

import json
from pathlib import Path
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts/run-experiment.sh"
TEMPLATE = ROOT / "experiments/phase15-vector-ingestion/manifest.template.json"


def candidate():
    manifest = json.loads(TEMPLATE.read_text(encoding="utf-8"))
    manifest["state"] = "APPROVED"
    manifest["execution"].update(
        commit_sha="a" * 40,
        dataset_snapshot="local-test-snapshot",
        dataset_manifest_sha256="b" * 64,
        run_id="local-test-run",
        aws_profile="local-test-profile",
        live_embedding_adapter="aws-bedrock",
        embedding_model_version="test-model@v1#32",
        configuration={"fixture": "local-test"},
    )
    manifest["bounds"].update(
        maximum_units=10_000,
        maximum_attempts_per_unit=2,
        maximum_elapsed_seconds=300,
        estimated_cost_usd=1.25,
        approved_cost_usd=1.50,
        remaining_project_budget_usd=5,
        cost_signoff_reference="docs/agent-runs/phase-15/human-gate.md#local-test",
    )
    manifest["evidence"]["raw_directory"] = (
        "experiments/phase15-vector-ingestion/raw/local-test-run/"
    )
    return manifest


class ExperimentCommandTest(unittest.TestCase):
    def invoke(self, payload, mode="--validate-only"):
        with tempfile.TemporaryDirectory() as directory:
            manifest = Path(directory) / "candidate.json"
            content = payload if isinstance(payload, bytes) else json.dumps(payload).encode()
            manifest.write_bytes(content)
            command = ["bash", SCRIPT, "--manifest", manifest]
            if mode:
                command.append(mode)
            return subprocess.run(command, capture_output=True, text=True, timeout=10)

    def test_offline_preflight_accepts_a_complete_candidate(self):
        result = self.invoke(candidate())
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("offline manifest preflight passed", result.stdout)

    def test_execution_is_blocked_even_with_a_complete_candidate(self):
        for mode in (None, "--execute"):
            with self.subTest(mode=mode):
                result = self.invoke(candidate(), mode)
                self.assertNotEqual(0, result.returncode)
                if mode:
                    self.assertIn("P08-B1/P08-B2", result.stderr)

    def test_template_is_not_an_approved_candidate(self):
        result = self.invoke(TEMPLATE.read_bytes())
        self.assertNotEqual(0, result.returncode)
        self.assertIn("state", result.stderr)

    def test_adapter_profile_region_and_hashes_fail_closed(self):
        for field, invalid in (
            ("live_embedding_adapter", "aws-bedrock-fake"),
            ("aws_profile", " "),
            ("region", "us-west-2"),
            ("dataset_manifest_sha256", "missing"),
            ("commit_sha", "invalid"),
        ):
            with self.subTest(field=field):
                manifest = candidate()
                manifest["execution"][field] = invalid
                result = self.invoke(manifest)
                self.assertNotEqual(0, result.returncode)
                self.assertIn(field, result.stderr)

    def test_missing_approvals_and_unbounded_or_inconsistent_work_are_rejected(self):
        for field, invalid in (
            ("maximum_units", 9999),
            ("maximum_attempts_per_unit", True),
            ("maximum_elapsed_seconds", 0),
            ("cost_signoff_reference", None),
            ("approved_cost_usd", 1),
            ("remaining_project_budget_usd", 26),
        ):
            with self.subTest(field=field):
                manifest = candidate()
                manifest["bounds"][field] = invalid
                result = self.invoke(manifest)
                self.assertNotEqual(0, result.returncode)
                self.assertIn(field, result.stderr)

    def test_smaller_corpus_requires_explicit_approval_and_a_matching_bound(self):
        manifest = candidate()
        manifest["bounds"].update(
            target_meaningful_units=120, minimum_meaningful_units=120, maximum_units=120
        )
        denied = self.invoke(manifest)
        self.assertNotEqual(0, denied.returncode)
        self.assertIn("smaller_corpus_instructor_approval", denied.stderr)
        manifest["bounds"]["smaller_corpus_instructor_approval"] = "local-test-reference"
        accepted = self.invoke(manifest)
        self.assertEqual(0, accepted.returncode, accepted.stderr)

    def test_malformed_duplicate_or_oversized_json_is_rejected(self):
        for payload, message in (
            (b"{", "invalid JSON"),
            (b'{"schema_version":1,"schema_version":2}', "duplicate"),
            (b" " * 65537, "64 KiB"),
        ):
            with self.subTest(message=message):
                result = self.invoke(payload)
                self.assertNotEqual(0, result.returncode)
                self.assertIn(message, result.stderr)

    def test_rejects_unscoped_evidence_and_undeclared_indexes(self):
        manifest = candidate()
        manifest["evidence"]["raw_directory"] = "../raw/"
        self.assertIn("raw_directory", self.invoke(manifest).stderr)

        manifest = candidate()
        manifest["indexes"].append(manifest["indexes"][0])
        self.assertIn("indexes", self.invoke(manifest).stderr)

    def test_run_id_fits_the_evidence_path_component(self):
        for length in (128, 129, 256):
            with self.subTest(length=length):
                manifest = candidate()
                run_id = "a" * length
                manifest["execution"]["run_id"] = run_id
                manifest["evidence"]["raw_directory"] = (
                    f"experiments/phase15-vector-ingestion/raw/{run_id}/"
                )
                result = self.invoke(manifest)
                if length == 128:
                    self.assertEqual(0, result.returncode, result.stderr)
                else:
                    self.assertNotEqual(0, result.returncode)
                    self.assertIn("run_id", result.stderr)

    def test_candidate_requires_explicit_null_timestamps(self):
        for field in ("started_at_utc", "ended_at_utc"):
            with self.subTest(field=field):
                manifest = candidate()
                del manifest["execution"][field]
                missing = self.invoke(manifest)
                self.assertNotEqual(0, missing.returncode)
                self.assertIn(field, missing.stderr)
                manifest["execution"][field] = "2026-11-22T10:00:00Z"
                recorded = self.invoke(manifest)
                self.assertNotEqual(0, recorded.returncode)
                self.assertIn(field, recorded.stderr)


if __name__ == "__main__":
    unittest.main()
