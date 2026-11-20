"""Pass inert command strings to guard-dangerous.sh through its normal JSON input."""

import json
from pathlib import Path
import subprocess
import unittest


HOOK = Path(__file__).with_name("guard-dangerous.sh")


class GuardPunctuationTest(unittest.TestCase):
    def test_operator_positions(self):
        cases = [
            ("printf %s ';' git push --forc", 0),
            ('printf %s "||" git push --forc', 0),
            (r"printf %s \; git push --forc", 0),
            # Each -o consumes one argument, including punctuation or flag-like text.
            ('git push -o ">" origin -o --forc', 0),
            (r"git push -o \< origin -o --forc", 0),
            ("printf %s sample; git push --forc", 2),
            ("git push > sample --forc", 2),
        ]
        for command, expected in cases:
            with self.subTest(command=command):
                result = subprocess.run(
                    [HOOK], input=json.dumps({"tool_input": {"command": command}}),
                    capture_output=True, text=True, check=False,
                )
                self.assertEqual(result.returncode, expected, result.stderr)


if __name__ == "__main__":
    unittest.main()
