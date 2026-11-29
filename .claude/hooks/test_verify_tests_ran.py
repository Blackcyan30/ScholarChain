"""Run verify-tests-ran.sh in a throwaway git repository holding one untested source file."""

import json
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


HOOK = Path(__file__).with_name("verify-tests-ran.sh")


class VerifyTestsRanTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.mkdtemp(prefix="verify-tests-ran-")
        subprocess.run(["git", "init", "-q", cls.tmp], check=True)
        # Untracked source with no .claude/.last-test-run marker: the gate must fire.
        (Path(cls.tmp) / "A.scala").write_text("object A\n")

    @classmethod
    def tearDownClass(cls):
        shutil.rmtree(cls.tmp)

    def run_hook(self, payload):
        text = payload if isinstance(payload, str) else json.dumps(payload)
        return subprocess.run([HOOK], input=text, capture_output=True, text=True,
                              check=False, cwd=self.tmp)

    def test_gate_blocks_roles_that_write_source(self):
        for payload in ({}, {"agent_type": "spark-engineer"}, {"agent_type": ""},
                        {"agent_type": None}, {"agent_type": "default"}, "not json"):
            with self.subTest(payload=payload):
                result = self.run_hook(payload)
                self.assertEqual(result.returncode, 2, result.stderr)
                self.assertIn("sbt check", result.stderr)

    def test_review_and_notes_roles_are_skipped(self):
        for role in ("code-reviewer", "documentation-engineer"):
            with self.subTest(role=role):
                result = self.run_hook({"agent_type": role})
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual(result.stdout, "")

    def test_stop_hook_active_floor_invariant(self):
        result = self.run_hook({"stop_hook_active": True, "agent_type": "spark-engineer"})
        self.assertEqual(result.returncode, 0, result.stderr)
        result = self.run_hook({"stop_hook_active": True})
        self.assertEqual(result.returncode, 0, result.stderr)


if __name__ == "__main__":
    unittest.main()
