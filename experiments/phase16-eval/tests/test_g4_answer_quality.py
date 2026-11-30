import unittest

import g4_answer_quality as g4
from support import FIXTURES, Case


class AnswerQualityTest(Case):
    def test_fixture_cycle_rates_and_abstention(self):
        argv = ["--raw", str(FIXTURES / "e-run"), "--reviewed", str(FIXTURES / "reviewed")]
        out = self.assert_replay_cycle(
            g4.main, argv, ["g4-answer-quality", "g4-abstention", "g4-human-ratings"])
        quality = self.csv_rows(out / "g4-answer-quality.csv")
        head, rows = quality[0], {r[0]: r for r in quality[1:]}
        self.assertEqual(set(rows), {"graph-only", "vector-only", "fused", "all"})
        support = head.index("Claim support rate: true")
        total = int(rows["all"][1])
        self.assertEqual(sum(int(rows[m][1]) for m in ("graph-only", "vector-only", "fused")),
                         total)
        self.assertLess(int(rows["vector-only"][support]), int(rows["vector-only"][1]))
        self.assertEqual(rows["fused"][support], rows["fused"][1])
        abstain = {r[0]: r for r in self.csv_rows(out / "g4-abstention.csv")[1:]}
        self.assertEqual(abstain["fused"][4:7], ["5", "5", "1.0000"])
        self.assertEqual(abstain["vector-only"][4:7], ["5", "6", "0.8333"])
        self.assertEqual(abstain["graph-only"][8], "1")

    def test_null_judgments_stay_out_of_the_denominator(self):
        reviewed = self.copy("reviewed")
        rows = ['{"case_id": "SCB-01", "mode": "fused", "claim_id": "c0", "supported": true,'
                ' "edge_valid": null, "contradicted": false}']
        (reviewed / "claim-judgments.jsonl").write_text("\n".join(rows) + "\n")
        (reviewed / "ratings.jsonl").unlink()
        import seal
        (reviewed / "seal.json").unlink()
        seal.seal(reviewed, ["selectors.jsonl", "claim-judgments.jsonl"],
                  data_class="offline replay fixture")
        out = self.tmp / "o"
        code, _, _ = self.run_main(g4.main, ["--raw", str(FIXTURES / "e-run"),
                                             "--reviewed", str(reviewed), "--out", str(out)])
        self.assertEqual(code, 0)
        table = self.csv_rows(out / "g4-answer-quality.csv")
        fused = next(r for r in table[1:] if r[0] == "fused")
        self.assertEqual(fused[table[0].index("Edge validity: true"):][:3], ["0", "0", "-"])
        self.assertFalse((out / "g4-human-ratings.csv").exists())


if __name__ == "__main__":
    unittest.main()
