"""Regression checks for the offline Phase 15 draft validator."""

import unittest

import validate_drafts as validator


class DraftValidationTest(unittest.TestCase):
    def validate(self, name, draft):
        validator.validate_draft(name, draft, validator.EXPECTED[name])

    def read(self, name):
        return validator.read_json(validator.HERE / f"{name}.json")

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


if __name__ == "__main__":
    unittest.main()
