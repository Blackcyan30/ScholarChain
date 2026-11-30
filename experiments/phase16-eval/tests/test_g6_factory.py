import unittest

import g6_factory as g6
from support import FIXTURES, Case

ARGV = ["--runs", str(FIXTURES / "agent-runs"), "--seal", str(FIXTURES / "agent-runs-seal.json")]


class FactoryTest(Case):
    def test_fixture_cycle_counts(self):
        out = self.assert_replay_cycle(
            g6.main, ARGV, ["g6-factory-totals", "g6-factory-by-agent", "g6-factory-by-phase"])
        totals = {r[0]: r[1] for r in self.csv_rows(out / "g6-factory-totals.csv")[1:]}
        self.assertEqual(totals["Reports (OWNER header)"], "8")
        self.assertEqual(totals["BLOCKED-ON reports"], "1")
        self.assertEqual(totals["FAILED reports"], "1")
        self.assertEqual(totals["Reviewer findings: MAJOR"], "1")
        self.assertEqual(totals["Reviewer findings: MINOR"], "2")
        self.assertEqual(totals["Reviewer findings: NIT"], "1")
        self.assertEqual(totals["Repair rounds (sum over tasks of the highest -R number)"], "3")
        self.assertEqual(totals["BLOCKED-ON owner: deploy-engineer"], "1")
        agents = {r[0]: r for r in self.csv_rows(out / "g6-factory-by-agent.csv")[1:]}
        self.assertEqual(agents["spark-engineer"][5:8], ["2", "1", "0.5000"])
        self.assertEqual(agents["infra-engineer"][5:8], ["2", "0", "0.0000"])

    def test_parse_extracts_repair_round_and_task(self):
        root = FIXTURES / "agent-runs"
        record = g6.parse(root / "phase-02/20261102T010000Z-infra-engineer-P2-T1-R1.md", root)
        self.assertEqual((record["owner"], record["task"], record["base"], record["round"]),
                         ("infra-engineer", "P2-T1-R1", "P2-T1", 1))
        self.assertEqual(record["phase"], "phase-02")

    def test_a_new_report_after_the_seal_is_refused(self):
        import shutil
        tree = self.tmp / "tree"
        shutil.copytree(FIXTURES / "agent-runs", tree)
        (tree / "inbox/20261103T000000Z-spark-engineer-P3-T1.md").write_text("OWNER: x\n")
        code, _, err = self.run_main(g6.main, ["--runs", str(tree), "--seal", str(
            FIXTURES / "agent-runs-seal.json"), "--out", str(self.tmp / "o")])
        self.assertEqual(code, 2)
        self.assertIn("differs from the seal", err)


if __name__ == "__main__":
    unittest.main()
