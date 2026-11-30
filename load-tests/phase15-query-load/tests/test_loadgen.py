"""Feature tests for the bounded D load generator and E request driver (offline, loopback)."""

import hashlib
import json
import os
import shutil
import stat
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
sys.path.insert(0, str(HERE))

import loadgen  # noqa: E402
from fake_query_server import Drip, FakeQueryServer  # noqa: E402
from unittest import mock  # noqa: E402

TOKEN = "fake-test-token.ABC123~xyz"
ISO_Z = r"^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d\.\d{6}Z$"


def sha(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def rows(path):
    return [json.loads(line) for line in Path(path).read_text(encoding="utf-8").splitlines()]


class Scratch(unittest.TestCase):
    def setUp(self):
        # SIGTERM tests set the module stop flag; no test may inherit it.
        loadgen.STOP.clear()
        self.addCleanup(loadgen.STOP.clear)
        self.root = Path(tempfile.mkdtemp())
        self.addCleanup(self.unlock_and_remove)
        (self.root / "load-tests/phase15-query-load").mkdir(parents=True)
        shutil.copy(loadgen.GENERATOR, self.root / loadgen.GENERATOR_PATH)
        shutil.copy(loadgen.GENERATOR.parent / "derive.py",
                    self.root / "load-tests/phase15-query-load/derive.py")
        cohort = {"schemaVersion": 1, "cohortId": "test-cohort",
                  "questions": [{"id": f"Q{i}", "question": f"Who has the most distinct "
                                 f"coauthors from {1990 + i} to 2026?"} for i in range(3)]}
        self.cohort = self.root / "load-tests/phase15-query-load/cohort.json"
        self.cohort.write_text(json.dumps(cohort), encoding="utf-8")
        cases = [{"id": f"SCB-{i:02d}", "question": f"Question {i}?"} for i in range(1, 4)]
        self.benchmark = self.root / "bench.json"
        self.benchmark.write_text(json.dumps({"cases": cases}), encoding="utf-8")
        self.raw = self.root / "rehearsal/raw/run-test-1"

    def unlock_and_remove(self):
        for path in self.root.rglob("*"):
            if path.is_file():
                path.chmod(0o644)
        shutil.rmtree(self.root, True)

    def generator_pin(self):
        return {"path": loadgen.GENERATOR_PATH,
                "sha256": sha(self.root / loadgen.GENERATOR_PATH)}

    def derivation_pin(self):
        path = "load-tests/phase15-query-load/derive.py"
        return {"path": path, "sha256": sha(self.root / path)}

    def d_manifest(self, levels=((1, 4, 30), (3, 6, 30)), request_ms=2000, total=None,
                   state="DRAFT"):
        return {
            "state": state, "experiment_id": "d-query-load", "region": "us-east-2",
            "execution": {"run_id": None, "commit_sha": None},
            "dataset_requirements": {
                "query_cohort": {"path": "load-tests/phase15-query-load/cohort.json",
                                 "sha256": sha(self.cohort)}},
            "configuration": {
                "retrieval_mode": "fused",
                "retrieval": {"graphLimit": 8, "vectorLimit": 5, "maxPathDepth": 2},
                "load_levels": [dict(concurrent_clients=c, max_post_requests=p,
                                     max_level_seconds=s) for c, p, s in levels],
                "inter_level_pause_seconds": 0,
                "retry_requests": False,
                "load_generator": self.generator_pin(),
                "derivation": self.derivation_pin(),
            },
            "limits": {"elapsed_seconds": 120, "max_request_elapsed_ms": request_ms,
                       "max_post_requests": total if total is not None
                       else sum(level[1] for level in levels)},
        }

    def e_manifest(self, gets_per_response=2, total_gets=900, seconds=120, posts=None,
                   request_ms=2000):
        return {
            "state": "DRAFT", "experiment_id": "e-retrieval-modes", "region": "us-east-2",
            "execution": {"run_id": None, "commit_sha": None},
            "dataset_requirements": {
                "benchmark": {"path": "bench.json", "sha256": sha(self.benchmark)},
                "exact_case_count": 3},
            "configuration": {
                "modes": ["graph-only", "vector-only", "fused"],
                "retrieval": {"graphLimit": 8, "vectorLimit": 5, "maxPathDepth": 2},
                "max_evidence_gets_per_response": gets_per_response,
                "retry_requests": False,
                "load_generator": self.generator_pin(),
                "derivation": self.derivation_pin(),
            },
            "limits": {"elapsed_seconds": seconds, "max_request_elapsed_ms": request_ms,
                       "max_post_requests": 9 if posts is None else posts,
                       "max_evidence_get_requests": total_gets},
        }

    def target(self, server):
        return loadgen.Target(server.origin, cafile=None, rehearsal=True)


class QueryLoadTest(Scratch):
    def run_d(self, server, manifest):
        plan = loadgen.d_plan(manifest, self.root)
        return loadgen.run_d(plan, self.target(server), TOKEN, "run-test-1", self.raw,
                             manifest_bytes=json.dumps(manifest).encode())

    def test_every_request_is_a_raw_row_with_utc_status_latency_and_trace(self):
        with FakeQueryServer() as server:
            self.run_d(server, self.d_manifest())
        requests = rows(self.raw / "requests.jsonl")
        self.assertEqual(len(requests), 10)
        self.assertEqual(len(server.posts), 10)
        for row in requests:
            self.assertRegex(row["started_at_utc"], ISO_Z)
            self.assertRegex(row["ended_at_utc"], ISO_Z)
            self.assertEqual(row["http_status"], 200)
            self.assertEqual(row["outcome"], "ok")
            self.assertGreaterEqual(row["latency_ms"], 0)
            self.assertRegex(row["trace_id"], r"^trace-[0-9a-f-]{36}$")
            self.assertEqual(row["retrieval_mode"], "fused")
        self.assertEqual(sorted(r["concurrent_clients"] for r in requests), [1] * 4 + [3] * 6)
        keys = [post["idempotency_key"] for post in server.posts]
        self.assertEqual(len(set(keys)), 10)
        self.assertEqual({post["body"]["retrieval"]["mode"] for post in server.posts}, {"fused"})
        self.assertEqual(server.posts[0]["body"]["mode"], "synchronous")
        levels = rows(self.raw / "levels.jsonl")
        self.assertEqual([(lv["planned_posts"], lv["sent_posts"], lv["stopped_reason"])
                          for lv in levels], [(4, 4, "completed"), (6, 6, "completed")])

    def test_raw_files_are_sealed_read_only_and_hashed(self):
        with FakeQueryServer() as server:
            self.run_d(server, self.d_manifest())
        generator = json.loads((self.raw / "generator.json").read_text(encoding="utf-8"))
        self.assertEqual(generator["terminal_outcome"], "completed")
        for name in ("requests.jsonl", "levels.jsonl"):
            self.assertEqual(generator["files"][name]["sha256"], sha(self.raw / name))
            mode = stat.S_IMODE(os.stat(self.raw / name).st_mode)
            self.assertEqual(mode & 0o222, 0, name)
        self.assertEqual(stat.S_IMODE(os.stat(self.raw / "generator.json").st_mode) & 0o222, 0)
        self.assertEqual(generator["generator_sha256"], sha(loadgen.GENERATOR))

    def test_existing_raw_file_is_never_overwritten(self):
        self.raw.mkdir(parents=True)
        (self.raw / "requests.jsonl").write_text("earlier run\n", encoding="utf-8")
        with FakeQueryServer() as server:
            with self.assertRaises(FileExistsError):
                self.run_d(server, self.d_manifest())
            self.assertEqual(server.posts, [])
        self.assertEqual((self.raw / "requests.jsonl").read_text(), "earlier run\n")

    def test_errors_and_timeouts_stay_in_the_denominator_without_retries(self):
        def behavior(body):
            question = body["question"]
            if "1990" in question:
                return 503, 0.0, None
            if "1991" in question:
                return 200, 1.5, None
            return 200, 0.0, None
        with FakeQueryServer(behavior) as server:
            self.run_d(server, self.d_manifest(levels=((1, 6, 30),), request_ms=500))
        requests = rows(self.raw / "requests.jsonl")
        self.assertEqual(len(requests), 6)
        self.assertEqual(len(server.posts), 6)
        outcomes = sorted(row["outcome"] for row in requests)
        self.assertEqual(outcomes, ["http_error", "http_error", "ok", "ok", "timeout", "timeout"])
        error = next(row for row in requests if row["outcome"] == "http_error")
        self.assertEqual((error["http_status"], error["error_code"]), (503, "SERVICE_UNAVAILABLE"))
        self.assertRegex(error["trace_id"], r"^trace-")
        timeout = next(row for row in requests if row["outcome"] == "timeout")
        self.assertIsNone(timeout["http_status"])
        self.assertEqual(timeout["error_type"], "DeadlineExceeded")
        self.assertLess(timeout["latency_ms"], 500 + 300)

    def test_pending_202_is_recorded_as_pending(self):
        with FakeQueryServer(lambda body: (202, 0.0, None)) as server:
            self.run_d(server, self.d_manifest(levels=((1, 2, 30),)))
        self.assertEqual([row["outcome"] for row in rows(self.raw / "requests.jsonl")],
                         ["pending", "pending"])

    def test_wall_clock_cap_stops_new_requests_and_records_the_shortfall(self):
        with FakeQueryServer(lambda body: (200, 0.25, None)) as server:
            started = time.monotonic()
            self.run_d(server, self.d_manifest(levels=((1, 50, 1),)))
            elapsed = time.monotonic() - started
        level = rows(self.raw / "levels.jsonl")[0]
        self.assertEqual(level["stopped_reason"], "wall_clock_cap")
        self.assertLess(level["sent_posts"], 50)
        self.assertEqual(level["not_started"], 50 - level["sent_posts"])
        self.assertEqual(len(server.posts), level["sent_posts"])
        self.assertLess(elapsed, 1 + 2 + 1)

    def test_clients_really_overlap(self):
        with FakeQueryServer(lambda body: (200, 0.4, None)) as server:
            self.run_d(server, self.d_manifest(levels=((5, 5, 30),)))
        self.assertEqual(server.max_inflight, 5)
        self.assertEqual(rows(self.raw / "levels.jsonl")[0]["max_overlap"], 5)

    def test_token_is_sent_but_never_written(self):
        with FakeQueryServer() as server:
            self.run_d(server, self.d_manifest())
        self.assertEqual({post["authorization"] for post in server.posts}, {f"Bearer {TOKEN}"})
        for path in self.raw.iterdir():
            self.assertNotIn(TOKEN.encode(), path.read_bytes(), path.name)

    def test_hard_caps_reject_oversized_plans(self):
        for manifest, reason in (
            (self.d_manifest(levels=((1, 301, 30),)), "hard cap"),
            (self.d_manifest(levels=((101, 101, 30),)), "hard cap"),
            (self.d_manifest(levels=((1, 4, 601),)), "hard cap"),
            (self.d_manifest(request_ms=20001), "hard cap"),
            (self.d_manifest(total=9), "sum"),
        ):
            with self.subTest(reason=reason), self.assertRaisesRegex(ValueError, reason):
                loadgen.d_plan(manifest, self.root)

    def test_stale_cohort_or_generator_pin_is_rejected(self):
        manifest = self.d_manifest()
        manifest["dataset_requirements"]["query_cohort"]["sha256"] = "0" * 64
        with self.assertRaisesRegex(ValueError, "pin"):
            loadgen.d_plan(manifest, self.root)
        manifest = self.d_manifest()
        manifest["configuration"]["load_generator"]["sha256"] = "0" * 64
        with self.assertRaisesRegex(ValueError, "pin"):
            loadgen.d_plan(manifest, self.root)

    def test_draft_needs_loopback_rehearsal_and_approved_needs_its_run_id(self):
        with self.assertRaisesRegex(ValueError, "https"):
            loadgen.Target("http://example.com", cafile=None, rehearsal=False)
        with self.assertRaisesRegex(ValueError, "loopback"):
            loadgen.Target("https://example.com", cafile=None, rehearsal=True)
        with self.assertRaisesRegex(ValueError, "origin"):
            loadgen.Target("https://example.com/v1", cafile=None, rehearsal=False)
        bundle = self.root / "test-ca-bundle"
        bundle.write_text("test bundle stand-in\n", encoding="utf-8")
        with mock.patch.object(loadgen.ssl, "create_default_context", lambda cafile: object()):
            remote = loadgen.Target("https://abc.us-east-2.elb.amazonaws.com", cafile=bundle,
                                    rehearsal=False)
        with self.assertRaisesRegex(ValueError, "APPROVED"):
            loadgen.check_binding(self.d_manifest(), remote, "run-test-1")
        approved = self.d_manifest(state="APPROVED")
        approved["execution"] = {"run_id": "other-run", "commit_sha": "a" * 40}
        with self.assertRaisesRegex(ValueError, "run ID"):
            loadgen.check_binding(approved, remote, "run-test-1")
        approved["execution"]["run_id"] = "run-test-1"
        loadgen.check_binding(approved, remote, "run-test-1")

    def test_hostile_bodies_each_get_a_raw_row(self):
        bodies = [b'{"queryId": ' + b"9" * 5000 + b"}", b"[" * 100000, b"not json",
                  b"\xff\xfe\x00", b"x" * (loadgen.MAX_RESPONSE_BYTES + 10)]
        replies = iter(bodies)
        with FakeQueryServer(lambda body: (200, 0.0, next(replies))) as server:
            self.run_d(server, self.d_manifest(levels=((1, 5, 30),)))
        requests = sorted(rows(self.raw / "requests.jsonl"), key=lambda row: row["seq"])
        self.assertEqual(len(server.posts), 5)
        self.assertEqual([row["outcome"] for row in requests],
                         ["invalid_response"] * 4 + ["oversize"])
        self.assertTrue(all(row["error_type"] for row in requests))
        self.assertEqual(rows(self.raw / "levels.jsonl")[0]["sent_posts"], 5)

    def test_deeply_nested_ok_body_is_invalid_and_keeps_its_row(self):
        deep = b"[" * 9998 + b"]" * 9998
        with FakeQueryServer(lambda body: (200, 0.0, deep)) as server:
            self.run_d(server, self.d_manifest(levels=((1, 2, 30),)))
        requests = rows(self.raw / "requests.jsonl")
        self.assertEqual([(r["outcome"], r["error_type"]) for r in requests],
                         [("invalid_response", "TooDeep")] * 2)

    def test_non_object_200_or_202_body_is_invalid_not_ok(self):
        bodies = [b"", b"[]", b'"x"', b"null", b"5", b"true"]
        replies = iter(bodies)
        with FakeQueryServer(lambda body: (200, 0.0, next(replies))) as server:
            self.run_d(server, self.d_manifest(levels=((1, len(bodies), 30),)))
        requests = rows(self.raw / "requests.jsonl")
        self.assertEqual([r["outcome"] for r in requests], ["invalid_response"] * len(bodies))
        self.assertTrue(all(r["error_type"] == "NotAnObject" for r in requests))

    def test_row_that_cannot_be_serialized_is_kept_without_its_response(self):
        writer = loadgen.RawWriter(self.raw, ["requests.jsonl"])
        deep = []
        for _ in range(200000):
            deep = [deep]
        writer.append("requests.jsonl", {"seq": 0, "outcome": "ok", "response": deep})
        writer.seal({"run_id": "x"})
        row = rows(self.raw / "requests.jsonl")[0]
        self.assertEqual((row["seq"], row["response"]), (0, None))
        self.assertEqual(row["row_serialization_error"], "RecursionError")

    def test_cacert_help_requires_it_for_live_runs(self):
        text = loadgen.parser().format_help()
        self.assertNotIn("default is the system trust store", " ".join(text.split()))
        self.assertIn("required for a live run", " ".join(text.split()))

    def test_slow_drip_is_cut_at_the_whole_request_deadline(self):
        drip = Drip(b'{"queryId": "q"}' + b" " * 40, 0.05)
        with FakeQueryServer(lambda body: (200, 0.0, drip)) as server:
            self.run_d(server, self.d_manifest(levels=((1, 1, 30),), request_ms=500))
        row = rows(self.raw / "requests.jsonl")[0]
        self.assertEqual((row["outcome"], row["error_type"]), ("timeout", "DeadlineExceeded"))
        self.assertLess(row["latency_ms"], 500 + 300)
        self.assertTrue(row["over_deadline"] or row["latency_ms"] >= 500)

    def test_slow_headers_are_cut_at_the_whole_request_deadline(self):
        with FakeQueryServer(lambda body: (200, 2.0, None)) as server:
            self.run_d(server, self.d_manifest(levels=((1, 1, 30),), request_ms=400))
        row = rows(self.raw / "requests.jsonl")[0]
        self.assertEqual(row["outcome"], "timeout")
        self.assertLess(row["latency_ms"], 400 + 300)

    def test_a_failure_after_sending_still_seals_and_is_not_called_refused(self):
        manifest = self.root / "d.json"
        manifest.write_text(json.dumps(self.d_manifest(levels=((1, 2, 30),))), encoding="utf-8")
        original = loadgen.RawWriter.append

        def append(writer, name, record):
            if name == "levels.jsonl":
                raise RuntimeError("collector disk full")
            return original(writer, name, record)

        from contextlib import redirect_stderr
        from io import StringIO
        with FakeQueryServer() as server, \
                mock.patch.object(loadgen, "REPO", self.root), \
                mock.patch.object(loadgen.RawWriter, "append", append), \
                mock.patch.dict(os.environ, {"SCHOLARCHAIN_SMOKE_BEARER_TOKEN": TOKEN}), \
                redirect_stderr(StringIO()) as err:
            code = loadgen.main(["d", "--manifest", str(manifest), "--origin", server.origin,
                                 "--run-id", "run-test-1", "--raw-dir", str(self.raw),
                                 "--rehearsal"])
        self.assertEqual(code, 3)
        self.assertNotIn("refused", err.getvalue())
        self.assertIn("after sending", err.getvalue())
        self.assertEqual(len(server.posts), 2)
        generator = json.loads((self.raw / "generator.json").read_text(encoding="utf-8"))
        self.assertEqual(generator["terminal_outcome"], "interrupted")
        self.assertEqual(generator["files"]["requests.jsonl"]["lines"], 2)

    def test_append_after_seal_is_refused(self):
        writer = loadgen.RawWriter(self.raw, ["requests.jsonl"])
        writer.seal({"run_id": "x"})
        with self.assertRaises(RuntimeError):
            writer.append("requests.jsonl", {"late": True})

    def test_generator_records_provenance(self):
        with FakeQueryServer() as server:
            self.run_d(server, self.d_manifest(levels=((1, 1, 30),)))
        generator = json.loads((self.raw / "generator.json").read_text(encoding="utf-8"))
        self.assertTrue(generator["rehearsal"])
        self.assertEqual(generator["origin"], server.origin)
        self.assertEqual(generator["manifest_experiment_id"], "d-query-load")
        self.assertEqual(generator["manifest_state"], "DRAFT")
        self.assertEqual(generator["derivation_sha256"],
                         self.derivation_pin()["sha256"])

    def test_live_token_goes_only_to_an_alb_host(self):
        for origin in ("https://example.com", "https://evil.us-east-2.elb.amazonaws.com.x.io",
                       "https://a.us-west-2.elb.amazonaws.com"):
            with self.subTest(origin=origin), self.assertRaisesRegex(ValueError, "ALB"):
                loadgen.Target(origin, cafile=None, rehearsal=False)

    def test_rehearsal_raw_cannot_land_in_the_experiment_tree(self):
        manifest = self.root / "d.json"
        manifest.write_text(json.dumps(self.d_manifest()), encoding="utf-8")
        raw = self.root / "experiments/phase15-course/raw/run-test-1"
        from contextlib import redirect_stderr
        from io import StringIO
        with FakeQueryServer() as server, \
                mock.patch.object(loadgen, "REPO", self.root), \
                mock.patch.dict(os.environ, {"SCHOLARCHAIN_SMOKE_BEARER_TOKEN": TOKEN}), \
                redirect_stderr(StringIO()) as err:
            code = loadgen.main(["d", "--manifest", str(manifest), "--origin", server.origin,
                                 "--run-id", "run-test-1", "--raw-dir", str(raw),
                                 "--rehearsal"])
        self.assertEqual(code, 2)
        self.assertIn("rehearsal", err.getvalue())
        self.assertEqual(server.posts, [])
        self.assertFalse(raw.exists())

    def live_main(self, extra):
        from contextlib import redirect_stderr
        from io import StringIO
        manifest = self.root / "d-approved.json"
        approved = self.d_manifest(state="APPROVED")
        approved["execution"] = {"run_id": "run-test-1", "commit_sha": "a" * 40}
        manifest.write_text(json.dumps(approved), encoding="utf-8")

        def no_send(*args, **kwargs):
            raise AssertionError("a request was sent")

        with mock.patch.object(loadgen, "REPO", self.root), \
                mock.patch.object(loadgen, "send", no_send), \
                mock.patch.dict(os.environ, {"SCHOLARCHAIN_SMOKE_BEARER_TOKEN": TOKEN}), \
                redirect_stderr(StringIO()) as err:
            code = loadgen.main(["d", "--manifest", str(manifest), "--origin",
                                 "https://abc-1.us-east-2.elb.amazonaws.com",
                                 "--run-id", "run-test-1", "--raw-dir",
                                 str(self.root / "live-raw")] + extra)
        return code, err.getvalue()

    def test_live_run_without_cacert_is_refused_before_any_send(self):
        code, err = self.live_main([])
        self.assertEqual(code, 2)
        self.assertIn("refused before any request", err)
        self.assertIn("--cacert", err)
        self.assertFalse((self.root / "live-raw").exists())

    def test_live_run_with_a_missing_cacert_path_is_refused_before_any_send(self):
        code, err = self.live_main(["--cacert", str(self.root / "no-such-bundle")])
        self.assertEqual(code, 2)
        self.assertIn("missing or unreadable", err)
        self.assertFalse((self.root / "live-raw").exists())

    def test_live_run_with_an_unloadable_cacert_is_refused_before_any_send(self):
        bundle = self.root / "not-a-bundle"
        bundle.write_text("not a certificate\n", encoding="utf-8")
        code, err = self.live_main(["--cacert", str(bundle)])
        self.assertEqual(code, 2)
        self.assertIn("could not be loaded", err)

    def test_rehearsal_needs_no_cacert(self):
        target = loadgen.Target("http://127.0.0.1:9", cafile=None, rehearsal=True)
        self.assertIsNone(target.context)

    def test_missing_derivation_pin_is_rejected(self):
        manifest = self.d_manifest()
        del manifest["configuration"]["derivation"]
        with self.assertRaisesRegex(ValueError, "derivation"):
            loadgen.d_plan(manifest, self.root)


class RetrievalModesTest(Scratch):
    def run_e(self, server, manifest):
        plan = loadgen.e_plan(manifest, self.root)
        return loadgen.run_e(plan, self.target(server), TOKEN, "run-test-1", self.raw,
                             manifest_bytes=json.dumps(manifest).encode())

    def test_full_case_mode_matrix_with_bounded_evidence_reads(self):
        with FakeQueryServer() as server:
            self.run_e(server, self.e_manifest(gets_per_response=2))
        responses = rows(self.raw / "requests.jsonl")
        self.assertEqual(sorted((r["case_id"], r["mode"]) for r in responses),
                         sorted((f"SCB-{i:02d}", m) for i in range(1, 4)
                                for m in ("graph-only", "vector-only", "fused")))
        self.assertEqual({post["body"]["retrieval"]["mode"] for post in server.posts},
                         {"graph-only", "vector-only", "fused"})
        self.assertEqual(len({post["idempotency_key"] for post in server.posts}), 9)
        self.assertTrue(all(r["response"]["claims"] for r in responses))
        evidence = rows(self.raw / "evidence.jsonl")
        self.assertEqual(len(evidence), 18)
        self.assertEqual(len(server.gets), 18)
        self.assertTrue(all(row["outcome"] == "ok" and row["case_id"] for row in evidence))
        self.assertTrue(all(get["authorization"] == f"Bearer {TOKEN}" for get in server.gets))

    def test_total_evidence_read_cap_holds(self):
        with FakeQueryServer() as server:
            self.run_e(server, self.e_manifest(gets_per_response=3, total_gets=5))
        self.assertEqual(len(server.gets), 5)
        self.assertEqual(len(rows(self.raw / "evidence.jsonl")), 5)

    def test_wall_clock_cap_records_unsent_cells_as_not_started(self):
        with FakeQueryServer(lambda body: (200, 0.4, None)) as server:
            self.run_e(server, self.e_manifest(seconds=8, gets_per_response=0))
        responses = rows(self.raw / "requests.jsonl")
        self.assertEqual(len(responses), 9)
        skipped = [r for r in responses if r["outcome"] == "not_started"]
        self.assertTrue(skipped)
        self.assertTrue(all(r["error_detail"] == "wall-clock cap reached" for r in skipped))
        self.assertEqual(len(server.posts), 9 - len(skipped))

    def test_hostile_body_does_not_abort_the_matrix(self):
        def behavior(body):
            if body["question"] == "Question 2?" and body["retrieval"]["mode"] == "fused":
                return 200, 0.0, b"[" * 100000
            return 200, 0.0, None
        with FakeQueryServer(behavior) as server:
            document = self.run_e(server, self.e_manifest(gets_per_response=0))
        responses = rows(self.raw / "requests.jsonl")
        self.assertEqual(len(responses), 9)
        self.assertEqual(document["terminal_outcome"], "completed")
        bad = [r for r in responses if r["outcome"] != "ok"]
        self.assertEqual([(r["case_id"], r["mode"], r["outcome"]) for r in bad],
                         [("SCB-02", "fused", "invalid_response")])

    def test_an_aborted_e_run_still_writes_rows_for_unreached_cells(self):
        calls = []
        real = loadgen.send

        def failing(*args, **kwargs):
            calls.append(1)
            if len(calls) == 3:
                raise RuntimeError("simulated generator fault")
            return real(*args, **kwargs)

        with FakeQueryServer() as server, mock.patch.object(loadgen, "send", failing):
            with self.assertRaises(RuntimeError):
                self.run_e(server, self.e_manifest(gets_per_response=0))
        requests = rows(self.raw / "requests.jsonl")
        self.assertEqual(len(requests), 9)
        aborted = [r for r in requests if r["outcome"] == "not_started"]
        self.assertEqual(len(aborted), 7)
        self.assertTrue(all(r["error_detail"].startswith("run aborted") for r in aborted))
        generator = json.loads((self.raw / "generator.json").read_text(encoding="utf-8"))
        self.assertEqual(generator["terminal_outcome"], "interrupted")

    def test_e_caps_and_pins(self):
        with self.assertRaisesRegex(ValueError, "hard cap"):
            loadgen.e_plan(self.e_manifest(posts=91), self.root)
        with self.assertRaisesRegex(ValueError, "hard cap"):
            loadgen.e_plan(self.e_manifest(total_gets=901), self.root)
        with self.assertRaisesRegex(ValueError, "matrix"):
            loadgen.e_plan(self.e_manifest(posts=8), self.root)
        manifest = self.e_manifest()
        manifest["dataset_requirements"]["benchmark"]["sha256"] = "0" * 64
        with self.assertRaisesRegex(ValueError, "pin"):
            loadgen.e_plan(manifest, self.root)


class CommandLineTest(Scratch):
    def test_cli_rehearsal_then_derive_and_check(self):
        import derive
        from contextlib import redirect_stdout
        from io import StringIO
        from unittest import mock
        manifest = self.root / "d.json"
        manifest.write_text(json.dumps(self.d_manifest()), encoding="utf-8")
        with FakeQueryServer() as server, \
                mock.patch.object(loadgen, "REPO", self.root), \
                mock.patch.dict(os.environ, {"SCHOLARCHAIN_SMOKE_BEARER_TOKEN": TOKEN}), \
                redirect_stdout(StringIO()) as out:
            args = ["d", "--manifest", str(manifest), "--origin", server.origin,
                    "--run-id", "run-test-1", "--raw-dir", str(self.raw), "--rehearsal"]
            self.assertEqual(loadgen.main(args + ["--plan-only"]), 0)
            self.assertEqual(server.posts, [])
            self.assertEqual(loadgen.main(args), 0)
        self.assertNotIn(TOKEN, out.getvalue())
        self.assertEqual(len(server.posts), 10)
        derived = self.root / "derived/run-test-1"
        self.assertEqual(derive.main(["--raw", str(self.raw), "--out", str(derived)]), 0)
        self.assertEqual(derive.main(["--raw", str(self.raw), "--out", str(derived),
                                      "--check"]), 0)
        summary = json.loads((derived / "summary.json").read_text(encoding="utf-8"))
        self.assertEqual([lv["sent"] for lv in summary["levels"]], [4, 6])
        self.assertEqual({lv["error_rate"] for lv in summary["levels"]}, {0.0})


class RunnerPlanTest(Scratch):
    """The scripts/lib/course_window.py contract: --plan plan.json --out dir."""

    def plan(self, server, mode, origin=None, seconds=60, **workload_changes):
        from datetime import datetime, timedelta, timezone
        deadline = (datetime.now(timezone.utc) + timedelta(seconds=seconds)).isoformat()
        if mode == "query-load":
            text = self.cohort.read_text(encoding="utf-8")
            workload = {"levels": [{"clients": 1, "requests": 2}, {"clients": 2, "requests": 2}],
                        "requestTimeoutMs": 2000, "retrievalMode": "fused",
                        "questionsSha256": sha(self.cohort), "questionsDocument": text}
            bound = 4
        else:
            text = self.benchmark.read_text(encoding="utf-8")
            workload = {"benchmarkPath": "modules/rag/evaluation/collaboration-v1.json",
                        "benchmarkSha256": sha(self.benchmark), "benchmarkDocument": text,
                        "modes": ["graph-only", "vector-only", "fused"], "caseCount": 3,
                        "requestTimeoutMs": 2000}
            bound = 9
        workload["derivationSha256"] = self.derivation_pin()["sha256"]
        workload.update(workload_changes)
        workload = {key: value for key, value in workload.items() if value is not None}
        path = self.root / f"plan-{mode}.json"
        path.write_text(json.dumps({"schemaVersion": 1, "runId": "run-test-1",
                                    "experimentId": "D" if mode == "query-load" else "E",
                                    "mode": mode, "origin": origin or server.origin,
                                    "maxRequests": bound, "workload": workload,
                                    "deadlineUtc": deadline}),
                        encoding="utf-8")
        return path

    def run_plan(self, server, path, rehearsal=True, env_changes=None, stderr=None):
        env = {"SCHOLARCHAIN_SMOKE_BEARER_TOKEN": TOKEN, "SCHOLARCHAIN_RUN_ID": "run-test-1"}
        env.update(env_changes or {})
        from contextlib import redirect_stderr, redirect_stdout
        from io import StringIO
        with mock.patch.object(loadgen, "DEFAULT_PAUSE_SECONDS", 0), \
                mock.patch.dict(os.environ, env), redirect_stdout(StringIO()), \
                redirect_stderr(stderr if stderr is not None else StringIO()):
            if "CURL_CA_BUNDLE" not in (env_changes or {}):
                os.environ.pop("CURL_CA_BUNDLE", None)
            return loadgen.main(["--plan", str(path), "--out", str(self.raw)]
                                + (["--rehearsal"] if rehearsal else []))

    def live_plan_refused(self, env_changes):
        from io import StringIO
        err = StringIO()

        def no_send(*args, **kwargs):
            raise AssertionError("a request was sent")

        with FakeQueryServer() as server, mock.patch.object(loadgen, "send", no_send):
            path = self.plan(server, "query-load",
                             origin="https://abc-1.us-east-2.elb.amazonaws.com")
            code = self.run_plan(server, path, rehearsal=False, env_changes=env_changes,
                                 stderr=err)
        self.assertEqual(code, 2)
        self.assertIn("refused before any request", err.getvalue())
        self.assertFalse(self.raw.exists())
        return err.getvalue()

    def test_live_plan_without_curl_ca_bundle_is_refused_before_any_send(self):
        self.assertIn("CA bundle", self.live_plan_refused({}))

    def test_live_plan_with_an_unreadable_curl_ca_bundle_is_refused_before_any_send(self):
        message = self.live_plan_refused({"CURL_CA_BUNDLE": str(self.root / "missing")})
        self.assertIn("missing or unreadable", message)

    def test_runner_plan_records_and_requires_the_derivation_pin(self):
        with FakeQueryServer() as server:
            self.assertEqual(self.run_plan(server, self.plan(server, "query-load")), 0)
        generator = json.loads((self.raw / "generator.json").read_text(encoding="utf-8"))
        self.assertEqual(generator["derivation_sha256"], self.derivation_pin()["sha256"])
        shutil.rmtree(self.raw)
        with FakeQueryServer() as server:
            code = self.run_plan(server, self.plan(server, "query-load",
                                                   derivationSha256=None))
            self.assertEqual(server.posts, [])
        self.assertEqual(code, 2)

    def sigterm_after(self, seconds):
        import signal
        timer = threading.Timer(seconds, os.kill, (os.getpid(), signal.SIGTERM))
        timer.daemon = True
        timer.start()
        return timer

    def test_sigterm_stops_d_and_still_seals(self):
        import signal
        previous = signal.getsignal(signal.SIGTERM)
        with FakeQueryServer(lambda body: (200, 0.2, None)) as server:
            path = self.plan(server, "query-load",
                             levels=[{"clients": 1, "requests": 50}], seconds=120)
            path_doc = json.loads(path.read_text(encoding="utf-8"))
            path_doc["maxRequests"] = 50
            path.write_text(json.dumps(path_doc), encoding="utf-8")
            self.sigterm_after(0.7)
            code = self.run_plan(server, path)
        self.assertIs(signal.getsignal(signal.SIGTERM), previous)
        self.assertEqual(code, 3)
        generator = json.loads((self.raw / "generator.json").read_text(encoding="utf-8"))
        self.assertEqual(generator["terminal_outcome"], "stopped")
        summary = json.loads((self.raw / "summary.json").read_text(encoding="utf-8"))
        self.assertEqual(summary["status"], "INCOMPLETE")
        self.assertEqual(summary["requestsSent"], len(server.posts))
        self.assertLess(len(server.posts), 50)
        self.assertEqual(len(rows(self.raw / "requests.jsonl")), len(server.posts))

    def test_sigterm_stops_e_and_unsent_cells_get_rows(self):
        with FakeQueryServer(lambda body: (200, 0.2, None)) as server:
            path = self.plan(server, "retrieval-modes", seconds=120)
            self.sigterm_after(0.5)
            code = self.run_plan(server, path)
        self.assertEqual(code, 3)
        requests = rows(self.raw / "requests.jsonl")
        self.assertEqual(len(requests), 9)
        stopped = [row for row in requests if row["outcome"] == "not_started"]
        self.assertTrue(stopped)
        self.assertTrue(all(row["error_detail"] == "stopped by SIGTERM" for row in stopped))
        self.assertEqual(len(server.posts), 9 - len(stopped))

    def test_sigterm_during_the_level_pause_ends_within_seconds(self):
        with FakeQueryServer() as server:
            path = self.plan(server, "query-load", seconds=120)
            env = {"SCHOLARCHAIN_SMOKE_BEARER_TOKEN": TOKEN, "SCHOLARCHAIN_RUN_ID": "run-test-1"}
            from contextlib import redirect_stdout
            from io import StringIO
            with mock.patch.object(loadgen, "DEFAULT_PAUSE_SECONDS", 30), \
                    mock.patch.dict(os.environ, env), redirect_stdout(StringIO()):
                self.sigterm_after(0.5)
                started = time.monotonic()
                code = loadgen.main(["--plan", str(path), "--out", str(self.raw),
                                     "--rehearsal"])
                elapsed = time.monotonic() - started
        self.assertEqual(code, 3)
        self.assertLess(elapsed, 3)
        levels = rows(self.raw / "levels.jsonl")
        self.assertEqual([lv["stopped_reason"] for lv in levels], ["completed", "sigterm"])

    def test_the_sigterm_handler_takes_no_lock(self):
        # A handler runs in the main thread between bytecodes; if it needs a lock the main
        # thread already holds (Event.set inside Event.wait), the generator hangs for good.
        held = getattr(loadgen.STOP, "_cond", None)
        done = threading.Event()

        def deliver():
            loadgen.on_sigterm(15, None)
            done.set()

        if held is not None:
            held.acquire()
        try:
            worker = threading.Thread(target=deliver, daemon=True)
            worker.start()
            self.assertTrue(done.wait(1), "the SIGTERM handler blocked on a lock")
        finally:
            if held is not None:
                held.release()
        self.assertTrue(loadgen.STOP.is_set())

    def test_stop_flag_is_reset_when_main_returns(self):
        with FakeQueryServer(lambda body: (200, 0.2, None)) as server:
            path = self.plan(server, "retrieval-modes", seconds=120)
            self.sigterm_after(0.3)
            self.assertEqual(self.run_plan(server, path), 3)
        self.assertFalse(loadgen.STOP.is_set())

    def test_query_load_plan_writes_the_contract_files(self):
        with FakeQueryServer() as server:
            code = self.run_plan(server, self.plan(server, "query-load"))
        self.assertEqual(code, 0)
        summary = json.loads((self.raw / "summary.json").read_text(encoding="utf-8"))
        self.assertEqual(summary, {"requestsSent": 4, "status": "COMPLETE"})
        self.assertEqual(len(rows(self.raw / "requests.jsonl")), 4)
        self.assertEqual(len(server.posts), 4)
        generator = json.loads((self.raw / "generator.json").read_text(encoding="utf-8"))
        self.assertEqual(generator["manifest_state"], "RUNNER_PLAN")

    def test_retrieval_plan_counts_posts_in_requests_jsonl(self):
        with FakeQueryServer() as server:
            code = self.run_plan(server, self.plan(server, "retrieval-modes"))
        self.assertEqual(code, 0)
        summary = json.loads((self.raw / "summary.json").read_text(encoding="utf-8"))
        self.assertEqual(summary["requestsSent"], 9)
        self.assertEqual(len(rows(self.raw / "requests.jsonl")), 9)

    def test_plan_without_the_signed_text_is_refused_before_any_send(self):
        with FakeQueryServer() as server:
            code = self.run_plan(server, self.plan(server, "query-load",
                                                   questionsDocument=None))
            self.assertEqual(server.posts, [])
        self.assertEqual(code, 2)
        self.assertFalse(self.raw.exists())

    def test_plan_over_the_hard_cap_is_refused(self):
        with FakeQueryServer() as server:
            path = self.plan(server, "query-load",
                             levels=[{"clients": 1, "requests": 301}])
            code = self.run_plan(server, path)
            self.assertEqual(server.posts, [])
        self.assertEqual(code, 2)


class TokenTest(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.dir, True)

    def test_env_source(self):
        self.assertEqual(loadgen.resolve_token(env={"SCHOLARCHAIN_SMOKE_BEARER_TOKEN": TOKEN}),
                         TOKEN)
        with self.assertRaisesRegex(ValueError, "token") as caught:
            loadgen.resolve_token(env={"SCHOLARCHAIN_SMOKE_BEARER_TOKEN": "bad token\n"})
        self.assertNotIn("bad token", str(caught.exception))

    def test_file_source_requires_private_mode(self):
        path = self.dir / "smoke-token"
        path.write_text(TOKEN + "\n", encoding="utf-8")
        path.chmod(0o600)
        self.assertEqual(loadgen.resolve_token(token_file=path, env={}), TOKEN)
        path.chmod(0o644)
        with self.assertRaisesRegex(ValueError, "private"):
            loadgen.resolve_token(token_file=path, env={})

    def test_secret_source_uses_the_cli_without_echoing_the_value(self):
        arn = ("arn:aws:secretsmanager:us-east-2:123456789012:secret:"
               "scholarchain/course/smoke-token-AbCdEf")
        seen = {}

        class Done:
            returncode = 0
            stdout = TOKEN + "\n"
            stderr = ""

        def runner(argv, **kwargs):
            seen["argv"] = argv
            seen["kwargs"] = kwargs
            return Done()

        self.assertEqual(loadgen.resolve_token(secret_arn=arn, profile="ops", env={},
                                               runner=runner), TOKEN)
        self.assertEqual(seen["argv"][:3], ["aws", "secretsmanager", "get-secret-value"])
        self.assertIn("--profile", seen["argv"])
        self.assertTrue(seen["kwargs"]["capture_output"])

        class Failed(Done):
            returncode = 255
            stdout = TOKEN

        with self.assertRaises(ValueError) as caught:
            loadgen.resolve_token(secret_arn=arn, env={}, runner=lambda a, **k: Failed())
        self.assertNotIn(TOKEN, str(caught.exception))
        with self.assertRaisesRegex(ValueError, "ARN"):
            loadgen.resolve_token(secret_arn="arn:aws:s3:::bucket", env={}, runner=runner)

    def test_exactly_one_source(self):
        with self.assertRaisesRegex(ValueError, "one token source"):
            loadgen.resolve_token(token_file=self.dir / "x", secret_arn="arn", env={})


if __name__ == "__main__":
    unittest.main()
