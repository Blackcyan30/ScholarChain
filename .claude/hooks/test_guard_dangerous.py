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


class GuardHumanGateTest(unittest.TestCase):
    """Repair P04-F1-R1: real writes to human-gate.md are blocked, mentions are data."""

    def run_hook(self, command):
        return subprocess.run(
            [HOOK], input=json.dumps({"tool_input": {"command": command}}),
            capture_output=True, text=True, check=False,
        )

    def test_mentions_and_reads_pass(self):
        for command in [
            "mv docs/agent-runs/inbox/a.md docs/agent-runs/phase-03/",
            "ls docs/agent-runs/phase-03/human-gate.md; mv a b",
            "cat docs/agent-runs/phase-03/human-gate.md > /tmp/x",
            "grep -n APPROVED docs/agent-runs/phase-03/human-gate.md | tee /tmp/out",
            "cp docs/agent-runs/phase-03/human-gate.md /tmp/gate.txt",
            "cat > notes.md <<'EOF'\necho x > docs/agent-runs/phase-03/human-gate.md\nEOF",
        ]:
            with self.subTest(command=command):
                result = self.run_hook(command)
                self.assertEqual(result.returncode, 0, result.stderr)

    def test_real_writes_are_blocked(self):
        gate = "docs/agent-runs/phase-03/human-gate.md"
        for command in [
            f"echo x > {gate}",
            f"printf x | tee {gate}",
            f"cp /tmp/x {gate}",
            "cp docs/agent-runs/phase-02/human-gate.md docs/agent-runs/phase-03/",
            f"rm {gate}",
            f"sed -i s/a/b/ {gate}",
            f"mv {gate} /tmp/",
            f"git checkout -- {gate}",
            f"dd if=/dev/zero of={gate}",
            f"cat > {gate} <<'EOF'\nok\nEOF",
        ]:
            with self.subTest(command=command):
                result = self.run_hook(command)
                self.assertEqual(result.returncode, 2, result.stderr)
                self.assertIn("human-gate.md", result.stderr)


class GuardCommitMessageTest(unittest.TestCase):
    """Repair P04-F1-R2: commit message text is data; real gate-skipping flags block."""

    def run_hook(self, command):
        return subprocess.run(
            [HOOK], input=json.dumps({"tool_input": {"command": command}}),
            capture_output=True, text=True, check=False,
        )

    def test_realistic_messages_pass(self):
        for command in [
            "git commit -m 'fix(storage): truncate long titles'",
            'git commit -m "fix(storage): truncate long titles"',
            "git commit -m 'feat(hadoop): add the parser' -m 'phase 04, hadoop-engineer'",
            "git commit -m 'fix(spark): run -n times when needed'",
            'git commit -m "docs(notes): never pass -n or --no-verify"',
            "git commit -m 'docs(agents): agents never push --force or drop table'",
            "git commit -q -m 'chore(rag): renaming and tuning' -m 'no notes, no -n here'",
            "git add -- a.md && git commit -m 'test(core): an inline -n in text'",
            "git commit --message='fix(core): rm -rf / is only prose'",
            "git commit -m'fix(core): -n in an attached message'",
            "git merge --no-edit -m 'merge main: truncate notes' main",
            # R3: flags are read per command segment; search patterns are data.
            "git commit -m 'x' && git log -n 3",
            "git commit -m 'x' && grep -n x notes.md",
            "git commit -m 'x'\ngit log -n 3",
            "rg 'reset --hard' docs",
            "grep -rn \"push --force\" docs | head -5",
            "source toolchain/env.sh && git commit -m 'fix(storage): truncate long titles'",
        ]:
            with self.subTest(command=command):
                result = self.run_hook(command)
                self.assertEqual(result.returncode, 0, result.stderr)

    def test_real_flags_still_block(self):
        for command in [
            "git commit --no-verify -m 'fix(core): x'",
            "git commit -n -m 'fix(core): x'",
            "git commit -m 'fix(core): x' -n",
            "git commit -anm 'fix(core): x'",
            "git commit -m 'fix(core): x' --no-verify",
            'git commit -m "$(echo --no-verify)" --no-verify',
            "git commit -m 'msg' && git push --force",
            "git commit -m 'msg'; rm -rf /",
            'git commit -m "`git push --force`"',
            "git -c core.hooksPath=/dev/null commit -m 'x'",
            "git commit -n -m 'x'",
            "git commit -m 'x' && git commit -n -m 'y'",
        ]:
            with self.subTest(command=command):
                result = self.run_hook(command)
                self.assertEqual(result.returncode, 2, result.stderr)


class GuardMaskNeverHidesCodeTest(unittest.TestCase):
    """R3: masked text is data only where nothing can run it as code."""

    def test_text_that_can_run_stays_checked(self):
        for command in [
            "echo grep 'x; rm -rf /' | sh",
            "echo git commit -m 'x; rm -rf /' | bash",
            "git commit -m '; rm -rf /' | sh",
            "eval grep 'reset --hard'",
            "bash -c \"grep 'x' f; git reset --hard\"",
            "rg --pre 'git reset --hard' x",
            "echo 'git reset --hard'",
        ]:
            with self.subTest(command=command):
                result = subprocess.run(
                    [HOOK], input=json.dumps({"tool_input": {"command": command}}),
                    capture_output=True, text=True, check=False,
                )
                self.assertEqual(result.returncode, 2, result.stderr)


if __name__ == "__main__":
    unittest.main()
