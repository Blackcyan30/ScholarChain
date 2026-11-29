"""Regression checks for the offline Phase 15 draft validator."""

import json
import shutil
import tempfile
import unittest
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from unittest import mock

import validate_drafts as validator


class DraftValidationTest(unittest.TestCase):
    def validate(self, name, draft):
        validator.validate_draft(name, draft, validator.EXPECTED[name])

    def read(self, name):
        return validator.read_json(validator.HERE / f"{name}.json")

    def test_work_bounds_match_registry_and_drafts_name_them(self):
        self.assertEqual(validator.manifest_bounds(),
                         {"integrated-100k": 102000, "burst-250k": 255000})
        for name, label, bound in (("integrated", "integrated-100k", 102000),
                                   ("a-baseline", "integrated-100k", 102000),
                                   ("b-burst", "burst-250k", 255000)):
            with self.subTest(name=name):
                draft = self.read(name)
                requirements = draft["dataset_requirements"]
                self.assertEqual(requirements["dblp_bound_label"], label)
                self.assertEqual(requirements["accepted_works_floor"],
                                 validator.manifest_floors()[label])
                self.assertEqual(requirements["maximum_dblp_works"], bound)
                self.validate(name, draft)
                requirements["maximum_dblp_works"] = bound - 1
                with self.assertRaises(ValueError):
                    self.validate(name, draft)

    def test_floors_match_registry_accepted_floors(self):
        self.assertEqual(validator.manifest_floors(),
                         {"integrated-100k": 100000, "burst-250k": 250000})
        draft = self.read("b-burst")
        self.assertEqual(draft["dataset_requirements"]["accepted_works_floor"], 250000)
        self.validate("b-burst", draft)
        draft["dataset_requirements"]["accepted_works_floor"] = 100000
        with self.assertRaises(ValueError):
            self.validate("b-burst", draft)

    def test_rejects_unpriced_emr_time_and_instance(self):
        draft = self.read("b-burst")
        draft["limits"]["emr_seconds"] = 36000
        with self.assertRaises(ValueError):
            self.validate("b-burst", draft)

        draft = self.read("b-burst")
        draft["limits"]["preferred_instance_type"] = "m6g.16xlarge"
        with self.assertRaises(ValueError):
            self.validate("b-burst", draft)

    def test_rejects_unpriced_worker_and_read_bounds(self):
        draft = self.read("c-embedding-backlog")
        draft["limits"]["max_embedding_workers"] = 1000
        with self.assertRaises(ValueError):
            self.validate("c-embedding-backlog", draft)

        draft = self.read("e-retrieval-modes")
        draft["limits"]["max_evidence_get_requests"] = 901
        with self.assertRaises(ValueError):
            self.validate("e-retrieval-modes", draft)

    def test_rejects_missing_capacity_evidence_and_required_metric(self):
        draft = self.read("b-burst")
        del draft["evidence"]["required"]["capacity.jsonl"]
        with self.assertRaises(ValueError):
            self.validate("b-burst", draft)

        draft = self.read("b-burst")
        draft["evidence"]["required"]["capacity.jsonl"].remove("released task capacity")
        with self.assertRaises(ValueError):
            self.validate("b-burst", draft)

    def test_rejects_live_load_binding(self):
        draft = self.read("d-query-load")
        draft["dataset_requirements"]["query_cohort_manifest_sha256"] = "a" * 64
        with self.assertRaises(ValueError):
            self.validate("d-query-load", draft)

    def test_rejects_unknown_root_and_nested_operation_fields(self):
        draft = self.read("integrated")
        draft["command"] = "execute-elsewhere"
        with self.assertRaises(ValueError):
            self.validate("integrated", draft)

        draft = self.read("d-query-load")
        draft["configuration"]["load_levels"][0]["command"] = "execute-elsewhere"
        with self.assertRaises(ValueError):
            self.validate("d-query-load", draft)

    def test_backlog_and_recovery_have_fresh_empty_publications(self):
        for name in ("c-embedding-backlog", "f-recovery"):
            with self.subTest(name=name):
                draft = self.read(name)
                publication = draft["configuration"]["publication"]
                self.assertEqual(publication["identity"], "new_experiment_publication")
                self.assertIsNone(publication["run_id"])
                self.assertTrue(publication["require_empty_initial_output"])
                publication["identity"] = "integrated_publication"
                with self.assertRaises(ValueError):
                    self.validate(name, draft)

    def test_recovery_requires_first_write_and_zero_duplicate_writes(self):
        draft = self.read("f-recovery")
        draft["configuration"]["expected_new_writes"] = [0, 0]
        with self.assertRaises(ValueError):
            self.validate("f-recovery", draft)

    def test_rejects_burst_with_scaling_disabled(self):
        draft = self.read("b-burst")
        draft["configuration"]["scaling_policy"] = "fixed capacity; scaling disabled"
        with self.assertRaises(ValueError):
            self.validate("b-burst", draft)

        draft = self.read("b-burst")
        draft["configuration"]["scaling_policy"]["required_events"] = ["scale_out"]
        with self.assertRaises(ValueError):
            self.validate("b-burst", draft)

    def test_rejects_backlog_with_changed_replay_inputs_or_model(self):
        draft = self.read("c-embedding-backlog")
        draft["dataset_requirements"]["same_input_on_replay"] = "replace text and model"
        with self.assertRaises(ValueError):
            self.validate("c-embedding-backlog", draft)

        for key, value in (
            ("embedding_model_id", "amazon.titan-embed-text-v1"),
            ("embedding_model_version", "unreviewed-version"),
            ("required_pins", ["ordered_chunk_ids"]),
        ):
            with self.subTest(key=key):
                draft = self.read("c-embedding-backlog")
                draft["dataset_requirements"]["same_input_on_replay"][key] = value
                with self.assertRaises(ValueError):
                    self.validate("c-embedding-backlog", draft)

    def test_rejects_instance_fleet_scaling_the_launcher_refuses(self):
        draft = self.read("b-burst")
        modes = draft["configuration"]["scaling_policy"]["allowed_modes"]
        self.assertEqual(modes, ["emr_managed_scaling"])
        modes.append("reviewed_instance_fleet")
        with self.assertRaises(ValueError):
            self.validate("b-burst", draft)


class PinAndMainTest(unittest.TestCase):
    def scratch(self):
        root = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, root, True)
        here = root / "drafts"
        here.mkdir()
        for name in validator.EXPECTED:
            shutil.copy(validator.HERE / f"{name}.json", here / f"{name}.json")
        return here

    def run_main(self, here):
        with mock.patch.object(validator, "HERE", here), \
                redirect_stdout(StringIO()) as out:
            validator.main()
        return out.getvalue()

    def test_current_drafts_pass_main_and_pins(self):
        self.assertIn("Validated 7 DRAFT manifests", self.run_main(validator.HERE))
        pin = validator.read_json(validator.HERE / "a-baseline.json")["input_registry"]
        validator.verify_pin(pin, validator.REGISTRY)

    def test_stale_registry_pin_fails_verify_pin_and_main(self):
        here = self.scratch()
        path = here / "a-baseline.json"
        draft = json.loads(path.read_text(encoding="utf-8"))
        draft["input_registry"]["sha256"] = "0" * 64
        path.write_text(json.dumps(draft), encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "stale pin"):
            validator.verify_pin(draft["input_registry"], validator.REGISTRY)
        with self.assertRaisesRegex(ValueError, "stale pin"):
            self.run_main(here)

    def test_stale_benchmark_pin_fails_main(self):
        here = self.scratch()
        path = here / "e-retrieval-modes.json"
        draft = json.loads(path.read_text(encoding="utf-8"))
        draft["dataset_requirements"]["benchmark"]["sha256"] = "0" * 64
        path.write_text(json.dumps(draft), encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "stale pin"):
            self.run_main(here)

    def test_registry_parse_tolerates_trailing_comments(self):
        text = (validator.REPO / validator.REGISTRY).read_text(encoding="utf-8")
        commented = text.replace("integrated-100k: 102000", "integrated-100k: 102000  # note")
        commented = commented.replace("burst-250k: 100000", "burst-250k: 100000")
        commented = commented.replace("integrated-100k: 100000", "integrated-100k: 100000 # floor")
        self.assertNotEqual(commented, text)
        root = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, root, True)
        (root / "datasets").mkdir()
        (root / validator.REGISTRY).write_text(commented, encoding="utf-8")
        with mock.patch.object(validator, "REPO", root):
            self.assertEqual(validator.manifest_bounds(), validator.BOUNDS)
            self.assertEqual(validator.manifest_floors(), validator.FLOORS)


if __name__ == "__main__":
    unittest.main()
