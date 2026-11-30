import unittest

import g5_performance as g5
from support import FIXTURES, Case

RUNS = [str(FIXTURES / "d-run-1"), str(FIXTURES / "d-run-2")]


class PerformanceTest(Case):
    def test_fixture_cycle_levels_scaling_and_cost(self):
        out = self.assert_replay_cycle(g5.main, ["--raw", *RUNS, "--ops", str(FIXTURES / "ops")],
                                       ["g5-load", "g5-scaling", "g5-cost"])
        load = {r[0]: r for r in self.csv_rows(out / "g5-load.csv")[1:]}
        self.assertEqual(load["1"][1:6], ["2", "20", "20", "0", "0.0000"])
        self.assertEqual(load["10"][1:6], ["2", "40", "39", "1", "0.0250"])
        scaling = self.csv_rows(out / "g5-scaling.csv")[1:]
        self.assertEqual([r[4] for r in scaling], ["90.0000", "not reached", "45.0000"])
        cost = self.csv_rows(out / "g5-cost.csv")
        self.assertEqual(cost[-1][:2], ["total", "0.55"])

    def test_single_run_has_no_interval(self):
        out = self.tmp / "o"
        code, _, _ = self.run_main(g5.main, ["--raw", RUNS[0], "--out", str(out)])
        self.assertEqual(code, 0)
        self.assertEqual(self.csv_rows(out / "g5-load.csv")[1][7], "-")
        self.assertFalse((out / "g5-scaling.csv").exists())

    def test_changed_requests_are_refused(self):
        raw = self.copy("d-run-1")
        with open(raw / "requests.jsonl", "a") as handle:
            handle.write("\n")
        code, _, err = self.run_main(g5.main, ["--raw", str(raw), "--out", str(self.tmp / "o")])
        self.assertEqual(code, 2)
        self.assertIn("changed", err)


if __name__ == "__main__":
    unittest.main()
