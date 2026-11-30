"""Feature tests: percentiles, throughput and error rate come from the raw rows only."""

import hashlib
import json
import shutil
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))

import derive  # noqa: E402


def request(level, clients, seq, outcome, latency, start, status=None):
    status = status if status is not None else {"ok": 200, "pending": 202}.get(outcome)
    return {"level_index": level, "concurrent_clients": clients, "seq": seq,
            "outcome": outcome, "http_status": status, "latency_ms": latency,
            "start_offset_ms": start, "end_offset_ms": start + latency,
            "inflight_at_start": 1, "started_at_utc": "2026-11-30T10:00:00.000000Z",
            "ended_at_utc": "2026-11-30T10:00:01.000000Z", "server_date": None}


class DeriveTest(unittest.TestCase):
    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.root, True)
        self.raw = self.root / "raw/run-x"
        self.raw.mkdir(parents=True)

    def seal(self, experiment, files, rehearsal=True, origin="http://127.0.0.1:9",
             derivation=None):
        meta = {}
        for name, records in files.items():
            data = "".join(json.dumps(r, sort_keys=True) + "\n" for r in records).encode()
            (self.raw / name).write_bytes(data)
            meta[name] = {"sha256": hashlib.sha256(data).hexdigest(), "bytes": len(data),
                          "lines": len(records)}
        own = hashlib.sha256(Path(derive.__file__).read_bytes()).hexdigest()
        (self.raw / "generator.json").write_text(json.dumps({
            "run_id": "run-x", "experiment": experiment, "files": meta,
            "terminal_outcome": "completed", "rehearsal": rehearsal, "origin": origin,
            "manifest_experiment_id": experiment, "manifest_state": "DRAFT",
            "manifest_sha256": "a" * 64, "generator_sha256": "b" * 64,
            "derivation_sha256": own if derivation is None else derivation}),
            encoding="utf-8")

    def level(self, index=0, clients=1, planned=1, sent=1):
        return {"level_index": index, "concurrent_clients": clients, "planned_posts": planned,
                "sent_posts": sent, "not_started": planned - sent, "max_overlap": clients,
                "start_offset_ms": 0, "end_offset_ms": 1000, "stopped_reason": "completed"}

    def test_nearest_rank_percentiles(self):
        values = list(range(100, 0, -1))
        self.assertEqual([derive.percentile(values, p) for p in (50, 95, 99)], [50, 95, 99])
        self.assertEqual(derive.percentile([7], 99), 7)
        self.assertIsNone(derive.percentile([], 50))
        self.assertEqual(derive.percentile([1, 2, 3, 4], 50), 2)

    def test_errors_stay_in_the_denominator(self):
        requests = [request(0, 10, i, "ok", 100 * (i + 1), 0) for i in range(8)]
        requests.append(request(0, 10, 8, "http_error", 50, 0, status=503))
        requests.append(request(0, 10, 9, "timeout", 20000, 0))
        levels = [{"level_index": 0, "concurrent_clients": 10, "planned_posts": 12,
                   "sent_posts": 10, "not_started": 2, "max_overlap": 10,
                   "start_offset_ms": 0, "end_offset_ms": 20000,
                   "stopped_reason": "wall_clock_cap"}]
        self.seal("d-query-load", {"requests.jsonl": requests, "levels.jsonl": levels})
        level = derive.derive(self.raw)["levels"][0]
        self.assertEqual(level["sent"], 10)
        self.assertEqual(level["planned"], 12)
        self.assertEqual(level["outcomes"], {"http_error": 1, "ok": 8, "timeout": 1})
        self.assertEqual(level["error_rate"], 0.2)
        self.assertEqual(level["latency_ms_all"], {"p50": 400, "p95": 20000, "p99": 20000})
        self.assertEqual(level["latency_ms_ok"], {"p50": 400, "p95": 800, "p99": 800})
        self.assertEqual(level["throughput_ok_per_s"], 0.4)
        self.assertFalse(level["complete"])

    def test_tampered_raw_is_refused(self):
        self.seal("d-query-load", {"requests.jsonl": [request(0, 1, 0, "ok", 5, 0)],
                                   "levels.jsonl": []})
        path = self.raw / "requests.jsonl"
        path.write_bytes(path.read_bytes().replace(b'"latency_ms": 5', b'"latency_ms": 1'))
        with self.assertRaisesRegex(ValueError, "sha256"):
            derive.derive(self.raw)

    def test_rerun_is_byte_identical_and_check_detects_edits(self):
        requests = [request(0, 1, i, "ok", 10 + i, i * 20) for i in range(5)]
        levels = [{"level_index": 0, "concurrent_clients": 1, "planned_posts": 5,
                   "sent_posts": 5, "not_started": 0, "max_overlap": 1,
                   "start_offset_ms": 0, "end_offset_ms": 100,
                   "stopped_reason": "completed"}]
        self.seal("d-query-load", {"requests.jsonl": requests, "levels.jsonl": levels})
        first, second = self.root / "d1", self.root / "d2"
        derive.write(self.raw, first)
        derive.write(self.raw, second)
        for name in ("summary.json", "summary.md"):
            self.assertEqual((first / name).read_bytes(), (second / name).read_bytes())
        self.assertTrue(derive.check(self.raw, first))
        (first / "summary.md").write_text("edited\n", encoding="utf-8")
        self.assertFalse(derive.check(self.raw, first))
        self.assertTrue(derive.derive(self.raw)["levels"][0]["complete"])

    def test_retrieval_summary_by_mode(self):
        responses = []
        for case in range(3):
            for mode, latency in (("graph-only", 100), ("vector-only", 200), ("fused", 300)):
                outcome = "not_started" if (case, mode) == (2, "fused") else "ok"
                responses.append({"case_id": f"SCB-{case:02d}", "mode": mode,
                                  "outcome": outcome,
                                  "latency_ms": None if outcome == "not_started" else latency,
                                  "http_status": None if outcome == "not_started" else 200,
                                  "response": {"abstained": case == 0} if outcome == "ok"
                                  else None})
        evidence = [{"case_id": "SCB-00", "mode": "fused", "outcome": "ok"},
                    {"case_id": "SCB-00", "mode": "fused", "outcome": "http_error"}]
        self.seal("e-retrieval-modes", {"requests.jsonl": responses,
                                        "evidence.jsonl": evidence})
        modes = derive.derive(self.raw)["modes"]
        fused = modes["fused"]
        self.assertEqual((fused["cells"], fused["sent"], fused["not_started"]), (3, 2, 1))
        self.assertEqual(fused["abstained"], 1)
        self.assertEqual(fused["error_rate"], 0.0)
        self.assertEqual(fused["case_coverage"], round(2 / 3, 4))
        self.assertEqual(fused["evidence_reads"], {"http_error": 1, "ok": 1})
        self.assertEqual(modes["graph-only"]["latency_ms_all"]["p95"], 100)

    def test_over_deadline_rows_are_errors(self):
        late = dict(request(0, 1, 1, "ok", 25000, 0), over_deadline=True)
        self.seal("d-query-load", {"requests.jsonl": [request(0, 1, 0, "ok", 10, 0), late],
                                   "levels.jsonl": [self.level(planned=2, sent=2)]})
        level = derive.derive(self.raw)["levels"][0]
        self.assertEqual(level["outcomes"], {"ok": 1, "timeout": 1})
        self.assertEqual(level["error_rate"], 0.5)
        self.assertEqual(level["latency_ms_ok"]["p99"], 10)

    def test_summary_carries_provenance_and_marks_rehearsal(self):
        self.seal("d-query-load", {"requests.jsonl": [request(0, 1, 0, "ok", 10, 0)],
                                   "levels.jsonl": [self.level()]})
        summary = derive.derive(self.raw)
        self.assertEqual(summary["provenance"]["rehearsal"], True)
        self.assertEqual(summary["provenance"]["origin_host"], "127.0.0.1")
        self.assertEqual(summary["provenance"]["manifest_sha256"], "a" * 64)
        self.assertEqual(summary["provenance"]["generator_sha256"], "b" * 64)
        self.assertEqual(summary["provenance"]["manifest_experiment_id"], "d-query-load")
        self.assertEqual(summary["data_class"], "REHEARSAL, NOT A LIVE MEASUREMENT")
        self.assertIn("REHEARSAL", derive.markdown(summary).splitlines()[0])

    def test_live_raw_needs_an_alb_origin(self):
        self.seal("d-query-load", {"requests.jsonl": [], "levels.jsonl": []},
                  rehearsal=False, origin="https://example.com")
        with self.assertRaisesRegex(ValueError, "ALB"):
            derive.derive(self.raw)
        self.seal("d-query-load", {"requests.jsonl": [], "levels.jsonl": []},
                  rehearsal=False, origin="https://abc-1.us-east-2.elb.amazonaws.com")
        self.assertEqual(derive.derive(self.raw)["data_class"], "LIVE")

    def test_rehearsal_cannot_be_derived_into_the_experiment_tree(self):
        self.seal("d-query-load", {"requests.jsonl": [], "levels.jsonl": []})
        with mock.patch.object(derive, "REPO", self.root):
            with self.assertRaisesRegex(ValueError, "rehearsal"):
                derive.write(self.raw, self.root / "experiments/phase15-course/derived/run-x")
            self.assertFalse((self.root / "experiments").exists())

    def test_live_raw_without_a_derivation_pin_is_refused(self):
        self.seal("d-query-load", {"requests.jsonl": [], "levels.jsonl": []},
                  rehearsal=False, origin="https://abc-1.us-east-2.elb.amazonaws.com")
        generator = json.loads((self.raw / "generator.json").read_text(encoding="utf-8"))
        generator["derivation_sha256"] = None
        (self.raw / "generator.json").write_text(json.dumps(generator), encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "derivation"):
            derive.derive(self.raw)

    def test_derivation_pin_is_enforced(self):
        self.seal("d-query-load", {"requests.jsonl": [], "levels.jsonl": []},
                  derivation="0" * 64)
        with self.assertRaisesRegex(ValueError, "derive.py"):
            derive.derive(self.raw)

    def test_rows_of_unrecorded_levels_are_flagged(self):
        self.seal("d-query-load", {"requests.jsonl": [request(0, 1, 0, "ok", 10, 0),
                                                      request(1, 5, 0, "ok", 20, 0)],
                                   "levels.jsonl": [self.level()]})
        levels = derive.derive(self.raw)["levels"]
        self.assertEqual(len(levels), 2)
        missing = levels[1]
        self.assertEqual((missing["level_index"], missing["sent"]), (1, 1))
        self.assertEqual(missing["stopped_reason"], "missing_level_record")
        self.assertFalse(missing["complete"])

    def test_bad_date_headers_are_flagged_not_fatal(self):
        rows = []
        for seq, date in enumerate(("Mon, 30 Nov 2026 10:00:00 GMT", "garbage",
                                    "Mon, 30 Nov 2026 10:00:00 -0000")):
            row = request(0, 1, seq, "ok", 10, 0)
            row.update(server_date=date, ended_at_utc="2026-11-30T10:00:01.000000Z")
            rows.append(row)
        self.seal("d-query-load", {"requests.jsonl": rows,
                                   "levels.jsonl": [self.level(planned=3, sent=3)]})
        summary = derive.derive(self.raw)
        self.assertEqual(summary["clock_skew_seconds_max"], 1.0)
        self.assertEqual(summary["unparsed_server_dates"], 2)


if __name__ == "__main__":
    unittest.main()
