import json
import unittest

import regenerate_all
from support import Case, common


class RegenerateTest(Case):
    def test_replay_config_regenerates_and_matches_committed_tables(self):
        code, _, _ = self.run_main(regenerate_all.main, [
            "--config", str(common.HERE / "inputs.replay.json"), "--check"])
        self.assertEqual(code, 0)

    def test_live_config_is_refused_while_placeholders_remain(self):
        code, _, err = self.run_main(regenerate_all.main, [
            "--config", str(common.HERE / "inputs.live.json")])
        self.assertEqual(code, 2)
        self.assertIn("placeholder", err)
        self.assertFalse((common.HERE / "derived/live/g3").exists())

    def test_only_selects_groups(self):
        code, out, _ = self.run_main(regenerate_all.main, [
            "--config", str(common.HERE / "inputs.replay.json"), "--check", "--only", "g1"])
        self.assertEqual(code, 0)
        self.assertIn("g1_entity_resolution.py", out)
        self.assertNotIn("g3_retrieval.py", out)


if __name__ == "__main__":
    unittest.main()
