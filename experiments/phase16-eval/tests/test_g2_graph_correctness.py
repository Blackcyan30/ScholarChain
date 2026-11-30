import unittest

import g2_graph_correctness as g2
from support import FIXTURES, Case


class GraphTest(Case):
    def test_same_tolerates_float_and_list_order(self):
        self.assertTrue(g2.same(5 / 3, 1.6666666666666667))
        self.assertFalse(g2.same(1.0, 1.1))
        self.assertTrue(g2.same(["a", "b"], ["b", "a"]))
        self.assertFalse(g2.same(["a", "b"], ["a"]))
        self.assertFalse(g2.same("Cai", "Ada"))

    def test_fixture_cycle_rates_by_hand(self):
        out = self.assert_replay_cycle(
            g2.main, ["--raw", str(FIXTURES / "graph")], ["g2-graph-rates", "g2-known-graph"])
        rates = {r[0]: r for r in self.csv_rows(out / "g2-graph-rates.csv")[1:]}
        self.assertEqual(rates["Dangling endpoints"][1:3], ["1", "5"])
        self.assertEqual(rates["Duplicate researcher nodes"][1:3], ["1", "7"])
        self.assertEqual(rates["Duplicate coauthor edges"][1:3], ["1", "5"])
        self.assertEqual(rates["Orphan researchers"][1:3], ["2", "7"])
        self.assertEqual(rates["Coauthor-edge support rate"][1:3], ["3", "5"])
        self.assertEqual(rates["Provenance audit supported (all)"][1:4], ["9", "10", "0.9000"])
        known = self.csv_rows(out / "g2-known-graph.csv")[1:]
        results = [r[3] for r in known]
        self.assertEqual(results.count("MISSING"), 1)
        self.assertEqual(results.count("FAIL"), 1)
        self.assertEqual(len(results), 24)

    def test_missing_input_is_refused(self):
        raw = self.copy("graph")
        (raw / "edges.jsonl").unlink()
        code, _, err = self.run_main(g2.main, ["--raw", str(raw), "--out", str(self.tmp / "o")])
        self.assertEqual(code, 2)
        self.assertIn("edges.jsonl", err)


if __name__ == "__main__":
    unittest.main()
