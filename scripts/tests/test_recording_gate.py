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


if __name__ == "__main__":
    unittest.main()
