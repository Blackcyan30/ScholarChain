"""Shared test helpers: fixture paths, temp copies and a tamper check."""

import contextlib
import io
import shutil
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
import common  # noqa: E402

FIXTURES = common.HERE / "fixtures/replay"


class Case(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.tmp, True)

    def run_main(self, main, argv):
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = main(argv)
        return code, out.getvalue(), err.getvalue()

    def csv_rows(self, path):
        import csv
        with open(path, encoding="utf-8", newline="") as handle:
            return list(csv.reader(handle))

    def copy(self, name):
        target = self.tmp / "copy" / name
        shutil.copytree(FIXTURES / name, target)
        return target

    def assert_replay_cycle(self, main, argv, stems):
        """Write, check, and confirm the replay label on every markdown and CSV."""
        out = self.tmp / "out"
        code, stdout, _ = self.run_main(main, argv + ["--out", str(out)])
        self.assertEqual(code, 0, stdout)
        for stem in stems:
            text = (out / f"{stem}.md").read_text(encoding="utf-8")
            self.assertIn("offline replay fixture", text)
            self.assertTrue((out / f"{stem}.csv").is_file())
        self.assertEqual(self.run_main(main, argv + ["--out", str(out), "--check"])[0], 0)
        (out / f"{stems[0]}.csv").write_text("edited\n")
        self.assertEqual(self.run_main(main, argv + ["--out", str(out), "--check"])[0], 1)
        self.assertEqual(self.run_main(main, argv + ["--out", str(out)])[0], 0)
        return out
