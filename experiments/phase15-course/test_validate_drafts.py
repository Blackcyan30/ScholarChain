"""Regression checks for the offline Phase 15 draft validator."""

import json
import shutil
import tempfile
import unittest
from contextlib import redirect_stdout
from decimal import Decimal
from io import StringIO
from pathlib import Path
from unittest import mock

import validate_drafts as validator


class DraftValidationTest(unittest.TestCase):
    def validate(self, name, draft):
        validator.validate_draft(name, draft, validator.EXPECTED[name])

    def drafts(self):
        return {name: self.read(name) for name in validator.EXPECTED}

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
        draft["dataset_requirements"]["serving_graph_run_id"] = "integrated-run-1"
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

    def test_recovery_has_a_fresh_empty_publication(self):
        draft = self.read("f-recovery")
        publication = draft["configuration"]["publication"]
        self.assertEqual(publication["identity"], "new_experiment_publication")
        self.assertIsNone(publication["run_id"])
        self.assertTrue(publication["require_empty_initial_output"])
        publication["identity"] = "integrated_publication"
        with self.assertRaises(ValueError):
            self.validate("f-recovery", draft)

    def test_backlog_is_bound_to_the_integrated_publication(self):
        draft = self.read("c-embedding-backlog")
        self.assertEqual(draft["dataset_requirements"]["bound_to"], "integrated")
        self.assertEqual((draft["dataset_requirements"]["minChunks"],
                          draft["dataset_requirements"]["maxChunks"]), (10000, 10500))
        publication = draft["configuration"]["publication"]
        self.assertEqual(publication["identity"], "integrated_publication")
        publication["identity"] = "new_experiment_publication"
        with self.assertRaises(ValueError):
            self.validate("c-embedding-backlog", draft)

    def test_backlog_scales_out_past_the_per_task_target(self):
        drafts = self.drafts()
        validator.validate_suite(drafts)
        backlog = drafts["c-embedding-backlog"]
        configuration = backlog["configuration"]
        self.assertEqual((configuration["message_count"],
                          configuration["backlog_target_messages_per_task"]), (16, 1))
        self.assertTrue(configuration["backlog_counts_in_flight"])
        # The P15-T1 send rule: messages > target x maximum workers.
        configuration["backlog_target_messages_per_task"] = 8
        with self.assertRaisesRegex(ValueError, "scale"):
            validator.validate_suite(drafts)

        drafts = self.drafts()
        drafts["c-embedding-backlog"]["configuration"]["backlog_target_messages_per_task"] = 100
        with self.assertRaisesRegex(ValueError, "scale"):
            validator.validate_suite(drafts)

        drafts = self.drafts()
        drafts["c-embedding-backlog"]["configuration"]["message_count"] = 9
        drafts["c-embedding-backlog"]["limits"]["max_messages"] = 9
        with self.assertRaisesRegex(ValueError, "arithmetic"):
            validator.validate_suite(drafts)

        drafts = self.drafts()
        drafts["c-embedding-backlog"]["configuration"]["message_count"] = 17
        with self.assertRaisesRegex(ValueError, "arithmetic"):
            validator.validate_suite(drafts)

    def test_integrated_cost_limit_is_recomputed_from_cut_list_prices(self):
        draft = self.read("integrated")
        self.assertEqual(validator.integrated_cost_limit(draft), Decimal("4.59"))
        self.validate("integrated", draft)
        for change in (
            lambda d: d.update(cost_limit_usd="4.55"),
            lambda d: d["limits"].update(nat_seconds=25200),
            lambda d: d["limits"].update(priced_neptune_alb_seconds=19800),
            lambda d: d["cost_limit_basis"].update(ecs_usd_per_hour="0.0100"),
            lambda d: d["cost_limit_basis"].update(arithmetic="3.69 + 0.10 = 3.79"),
        ):
            draft = self.read("integrated")
            change(draft)
            with self.assertRaises(ValueError):
                self.validate("integrated", draft)

    def test_integrated_window_covers_the_backlog_with_margin(self):
        drafts = self.drafts()
        integrated = drafts["integrated"]["limits"]
        self.assertGreaterEqual(integrated["priced_neptune_alb_seconds"],
                                drafts["c-embedding-backlog"]["timeout_seconds"])
        # The loader (0.4 h) needs Neptune too: loader plus ingestion with no margin fails.
        for seconds in (10800, 14400, 15840):
            with self.subTest(seconds=seconds):
                drafts = self.drafts()
                drafts["integrated"]["limits"]["priced_neptune_alb_seconds"] = seconds
                with self.assertRaisesRegex(ValueError, "window"):
                    validator.validate_suite(drafts)
        drafts = self.drafts()
        drafts["integrated"]["timeout_seconds"] = 18000
        drafts["integrated"]["limits"]["elapsed_seconds"] = 18000
        with self.assertRaisesRegex(ValueError, "margin"):
            validator.validate_suite(drafts)

    def test_every_manifest_states_cost_limit_timeout_and_spec_line(self):
        for name in validator.EXPECTED:
            with self.subTest(name=name):
                draft = self.read(name)
                self.assertGreaterEqual(Decimal(draft["cost_limit_usd"]),
                                        Decimal(draft["estimated_cost_usd"]))
                self.assertEqual(draft["timeout_seconds"], draft["limits"]["elapsed_seconds"])
                self.assertTrue(draft["serves"])
                validator.verify_serves(draft["serves"])
        draft = self.read("d-query-load")
        draft["serves"][0]["text"] = "Run at least two concurrency levels."
        with self.assertRaisesRegex(ValueError, "spec line"):
            validator.verify_serves(draft["serves"])
        draft = self.read("d-query-load")
        draft["timeout_seconds"] = 3600
        with self.assertRaises(ValueError):
            self.validate("d-query-load", draft)
        draft = self.read("b-burst")
        draft["cost_limit_usd"] = "1.00"
        with self.assertRaises(ValueError):
            self.validate("b-burst", draft)

    def test_query_load_is_plan_a_and_the_generator_accepts_it(self):
        draft = self.read("d-query-load")
        levels = draft["configuration"]["load_levels"]
        self.assertEqual([(lv["concurrent_clients"], lv["max_post_requests"]) for lv in levels],
                         [(1, 40), (10, 60), (50, 100), (100, 100)])
        plan = validator.loadgen.d_plan(draft)
        self.assertEqual(sum(level["posts"] for level in plan["levels"]), 300)
        levels[2]["max_post_requests"] = 200
        with self.assertRaises(ValueError):
            self.validate("d-query-load", draft)
        retrieval = self.read("e-retrieval-modes")
        self.assertEqual(len(validator.loadgen.e_plan(retrieval)["cells"]), 90)

    def test_shared_window_holds_d_e_f_back_to_back(self):
        drafts = self.drafts()
        window = drafts["d-query-load"]["configuration"]["shared_window"]
        self.assertEqual(window["seconds"], sum(drafts[name]["timeout_seconds"]
                                                for name in window["order"]))
        self.assertEqual(window["seconds"], 5400)
        drafts["f-recovery"]["configuration"]["shared_window"] = dict(window, seconds=10800)
        with self.assertRaisesRegex(ValueError, "window"):
            validator.validate_suite(drafts)

    def test_baseline_reuses_the_integrated_trace_at_zero_added_cost(self):
        draft = self.read("a-baseline")
        self.assertEqual(draft["configuration"]["reuse_trace_of"], "integrated")
        self.assertEqual((draft["estimated_cost_usd"], draft["limits"]["added_cost_usd"]),
                         ("0.00", "0.00"))
        self.assertEqual(draft["configuration"]["fallback"]["estimated_cost_usd"], "1.50")
        draft["limits"]["spot_task_nodes"] = 1
        with self.assertRaises(ValueError):
            self.validate("a-baseline", draft)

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
        output = self.run_main(validator.HERE)
        self.assertIn("Validated 7 DRAFT manifests", output)
        self.assertIn("Plan A manifests: expected $5.20, limit $9.69", output)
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

    def test_stale_generator_or_cohort_pin_fails_main(self):
        for field in ("load_generator", "query_cohort"):
            with self.subTest(field=field):
                here = self.scratch()
                path = here / "d-query-load.json"
                draft = json.loads(path.read_text(encoding="utf-8"))
                section = "configuration" if field == "load_generator" else "dataset_requirements"
                draft[section][field]["sha256"] = "0" * 64
                path.write_text(json.dumps(draft), encoding="utf-8")
                with self.assertRaisesRegex(ValueError, "stale"):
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
