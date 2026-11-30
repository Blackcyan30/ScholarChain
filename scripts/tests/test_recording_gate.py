"""The Phase 15 teardown waits for the human's "recording done" (P15-T1-R1, demo gap G5)."""

from datetime import datetime, timezone
import unittest
from unittest.mock import patch


NOW = datetime(2026, 12, 1, 3, 50, 0, tzinfo=timezone.utc)


class RecordingGateTest(unittest.TestCase):
    def check(self, gate, content):
        from scripts.lib import window_teardown as window

        with patch.object(window.release_tools, "git", return_value=content) as git:
            window.require_recording_done(gate, now=NOW)
        return git

    def test_phase_14_and_earlier_windows_need_no_recording_line(self):
        git = self.check("docs/agent-runs/phase-14/human-gate.md", "")
        git.assert_not_called()

    def test_a_phase_15_teardown_needs_one_past_recording_done_line(self):
        from scripts.lib import window_teardown as window

        self.check("docs/agent-runs/phase-15/human-gate.md", "RECORDING-DONE-UTC: 2026-12-01T03:45:00Z\n")
        for content in ("", "RECORDING-DONE-UTC: 2026-12-01T03:55:00Z\n", "RECORDING-DONE-UTC: soon\n",
                        "RECORDING-DONE-UTC: 2026-12-01T03:40:00Z\nRECORDING-DONE-UTC: 2026-12-01T03:41:00Z\n"):
            with self.subTest(content=content), self.assertRaises(window.ops.OperationError):
                self.check("docs/agent-runs/phase-15/human-gate.md", content)


class RecordingGateCliTest(unittest.TestCase):
    """Drives the real `teardown-window.sh retire` entry point through read_request."""

    def retire(self, gate_text):
        from contextlib import redirect_stderr
        from io import StringIO
        from scripts.lib import window_teardown as window

        reached = []

        def gate(path):
            reached.append(path)
            raise window.ops.OperationError("SENTINEL: the window fields were read")

        argv = ["retire", "--environment", "course", "--account", "123456789012", "--profile", "fixture",
                "--run-id", "phase15-window", "--plan", "plan.tfplan", "--backend-config", "backend.hcl",
                "--human-gate", "docs/agent-runs/phase-15/human-gate.md", "--receipt", "receipt.json",
                "--watch-seconds", "60", "--dashboard-hashes", "hashes.json", "--loader-evidence", "loader.json"]
        error = StringIO()
        with patch.object(window, "_quiet_target", return_value=object()), \
                patch.object(window.release_tools, "clean_commit", return_value="a" * 40), \
                patch.object(window.release_tools, "git", return_value=gate_text), \
                patch.object(window, "_gate", gate), \
                patch.object(window, "retire", side_effect=AssertionError("retire must not start")), \
                redirect_stderr(error):
            code = window.main(argv)
        return code, error.getvalue(), reached

    def test_a_phase_15_retirement_without_recording_done_holds_before_any_window_field(self):
        code, error, reached = self.retire("APPROVED-COMMIT: " + "a" * 40 + "\n")
        self.assertEqual(1, code)
        self.assertIn("RECORDING-DONE-UTC", error)
        self.assertEqual([], reached)

    def test_a_signed_past_recording_done_lets_the_retirement_read_its_window(self):
        code, error, reached = self.retire("RECORDING-DONE-UTC: 2026-11-30T03:00:00Z\n")
        self.assertEqual(1, code)
        self.assertIn("SENTINEL", error)
        self.assertEqual(["docs/agent-runs/phase-15/human-gate.md"], reached)


if __name__ == "__main__":
    unittest.main()
