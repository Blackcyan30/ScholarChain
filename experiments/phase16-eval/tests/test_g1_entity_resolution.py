import unittest

import g1_entity_resolution as g1
from support import FIXTURES, Case


class EntityResolutionTest(Case):
    def test_prf_hand_computed(self):
        p, r, f1 = g1.prf(tp=9, fp=1, fn=2)
        self.assertAlmostEqual(p, 0.9)
        self.assertAlmostEqual(r, 9 / 11)
        self.assertAlmostEqual(f1, 2 * 0.9 * (9 / 11) / (0.9 + 9 / 11))
        self.assertEqual(g1.prf(0, 0, 0), (None, None, None))

    def test_metrics_row_counts_missing_as_not_accepted(self):
        items = [(True, "ACCEPTED", "EXACT_ID"), (True, "MISSING", None),
                 (False, "ACCEPTED", "PROBABILISTIC"), (False, "UNRESOLVED", "LLM_ADJUDICATED")]
        row = g1.metrics_row("t", items)
        self.assertEqual(row[1:6], [4, 1, 1, 1, 1])
        self.assertEqual(row[11], 0.75)
        self.assertEqual(row[12], 0.25)

    def test_fixture_cycle_confusion_and_paths(self):
        out = self.assert_replay_cycle(
            g1.main, ["--raw", str(FIXTURES / "er")],
            ["g1-er-summary", "g1-er-by-path", "g1-er-confusion"])
        confusion = self.csv_rows(out / "g1-er-confusion.csv")
        self.assertEqual(confusion[1], ["same entity", "9", "1", "1", "0"])
        self.assertEqual(confusion[2], ["distinct entities", "1", "4", "1", "1"])
        summary = self.csv_rows(out / "g1-er-summary.csv")
        self.assertEqual(summary[1][:7], ["all", "18", "9", "1", "2", "6", "0.9000"])
        paths = {r[0]: r for r in self.csv_rows(out / "g1-er-by-path.csv")[1:]}
        self.assertEqual(paths["PROBABILISTIC"][2:5], ["4", "3", "1"])
        self.assertEqual(paths["LLM_ADJUDICATED"][5], "-")

    def test_unlabeled_gold_is_refused(self):
        raw = self.copy("er")
        import seal
        lines = (raw / "gold.jsonl").read_text().replace('"SAME"', "null", 1)
        (raw / "gold.jsonl").write_text(lines)
        (raw / "seal.json").unlink()
        seal.seal(raw, ["gold.jsonl", "predictions.jsonl"], data_class="offline replay fixture")
        code, _, err = self.run_main(g1.main, ["--raw", str(raw), "--out", str(self.tmp / "o")])
        self.assertEqual(code, 2)
        self.assertIn("no usable label", err)


if __name__ == "__main__":
    unittest.main()
