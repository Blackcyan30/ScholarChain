import math
import unittest

import g3_retrieval as g3
from support import FIXTURES, Case


class RetrievalTest(Case):
    CASE = {"requiredEvidence": ["x", "y"], "oracleEvidence": ["z"]}

    def test_hand_computed_metrics(self):
        m = g3.case_metrics(self.CASE, ["x", "n", "y"], ks=(1, 3))
        self.assertEqual(m["mrr"], 1.0)
        self.assertEqual(m["recall@1"], 0.5)
        self.assertEqual(m["recall@3"], 1.0)
        self.assertAlmostEqual(m["precision@3"], 2 / 3)
        dcg = 2 + 2 / math.log2(4)
        idcg = 2 + 2 / math.log2(3) + 1 / 2
        self.assertAlmostEqual(m["ndcg@3"], dcg / idcg)

    def test_no_hit_scores_zero(self):
        m = g3.case_metrics(self.CASE, ["n1", "n2"], ks=(3,))
        self.assertEqual((m["mrr"], m["recall@3"], m["ndcg@3"]), (0.0, 0.0, 0.0))

    def test_rank_of_first_required_sets_mrr(self):
        self.assertEqual(g3.case_metrics(self.CASE, ["n", "z", "y"], ks=(3,))["mrr"], 1 / 3)

    def test_ranked_dedupes_in_claim_order(self):
        response = {"claims": [{"evidenceIds": ["a", "b"]}, {"evidenceIds": ["b", "c"]}]}
        self.assertEqual(g3.ranked(response), ["a", "b", "c"])
        self.assertEqual(g3.ranked(None), [])

    def test_fixture_cycle_and_exclusions(self):
        argv = ["--raw", str(FIXTURES / "e-run"), "--reviewed", str(FIXTURES / "reviewed")]
        out = self.assert_replay_cycle(g3.main, argv, ["g3-retrieval", "g3-retrieval-coverage"])
        rows = {r[0]: r for r in self.csv_rows(out / "g3-retrieval.csv")[1:]}
        self.assertEqual(set(rows), {"graph-only", "vector-only", "fused"})
        self.assertEqual(rows["fused"][1], "24")
        cover = {r[0]: r for r in self.csv_rows(out / "g3-retrieval-coverage.csv")[1:]}
        self.assertIn("unscorable (not ok)=1", cover["fused"][3])

    def test_changed_raw_is_refused(self):
        raw = self.copy("e-run")
        with open(raw / "requests.jsonl", "a") as handle:
            handle.write("{}\n")
        code, _, err = self.run_main(g3.main, [
            "--raw", str(raw), "--reviewed", str(FIXTURES / "reviewed"),
            "--out", str(self.tmp / "o")])
        self.assertEqual(code, 2)
        self.assertIn("changed", err)
        self.assertFalse((self.tmp / "o").exists())


if __name__ == "__main__":
    unittest.main()
