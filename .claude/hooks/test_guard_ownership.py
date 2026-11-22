"""Feed inert payloads to guard-ownership.sh in a throwaway git repository.

The repository copies the real docs/agents.md and .claude/settings.json, so the guard
reads the same territory block and the same deny list as in the project. Every command
here is only parsed by the hook, never run.
"""

import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


HOOK = Path(__file__).with_name("guard-ownership.sh")
REPO = Path(__file__).resolve().parents[2]
INBOX = "docs/agent-runs/inbox"
OLD = f"{INBOX}/20261122T011232Z-factory-engineer-P03-F2-diff.diff"
NEW = f"{INBOX}/20261122T030000Z-factory-engineer-P03-F3-diff.diff"


class GuardOwnershipShellTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.mkdtemp(prefix="guard-ownership-")
        cls.root = os.path.join(cls.tmp, "repo")
        os.makedirs(cls.root)
        subprocess.run(["git", "init", "-q", cls.root], check=True)
        cls.put("docs/agents.md", (REPO / "docs/agents.md").read_text())
        cls.put(".claude/settings.json", (REPO / ".claude/settings.json").read_text())
        for rel in ("docs/spec/assignment.md", "LICENSE",
                    "docs/agent-runs/phase-03/human-gate.md", OLD, "notes.md"):
            cls.put(rel, "fixture\n")

    @classmethod
    def tearDownClass(cls):
        shutil.rmtree(cls.tmp)

    @classmethod
    def put(cls, rel, text):
        path = os.path.join(cls.root, rel)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        Path(path).write_text(text)

    def hook(self, tool_input, agent="factory-engineer", tool="Bash", root=None):
        payload = {"tool_name": tool, "tool_input": tool_input, "cwd": root or self.root}
        if agent:
            payload["agent_type"] = agent
        env = {k: v for k, v in os.environ.items() if k != "SCHOLARCHAIN_ROLE"}
        env["CLAUDE_PROJECT_DIR"] = root or self.root
        return subprocess.run([HOOK], input=json.dumps(payload), capture_output=True,
                              text=True, check=False, env=env)

    def check(self, cases, expected, agent="factory-engineer"):
        for command in cases:
            with self.subTest(command=command, agent=agent):
                result = self.hook({"command": command}, agent)
                self.assertEqual(result.returncode, expected, result.stderr)
                if expected == 2:
                    self.assertIn("A denied action is a stop", result.stderr)

    def test_blocks_shell_writes_to_write_denied_paths(self):
        self.check([
            "echo x > docs/spec/assignment.md",
            "printf x >> docs/spec/new.md",
            "echo x >| LICENSE",
            "echo x &> docs/spec/assignment.md",
            "echo x | tee LICENSE",
            "echo x | tee -a /tmp/out docs/spec/assignment.md",
            "cp /tmp/a docs/spec/",
            "cp -f /tmp/a LICENSE 2>/dev/null",
            "cp -t docs/spec /tmp/a",
            "mv notes.md LICENSE",
            "mv docs/spec/assignment.md /tmp/x",
            "git mv LICENSE LICENSE.txt",
            "install -m 644 /tmp/a docs/spec/b.md",
            "ln -sf /tmp/x docs/spec/link.md",
            "rsync -a /tmp/x/ docs/spec/",
            "sed -i 's/a/b/' docs/spec/assignment.md",
            "sed -i '' -e 's/a/b/' LICENSE",
            "sed -Ei.bak -e 's/a/b/' LICENSE",
            "perl -pi -e 's/a/b/' LICENSE",
            "dd if=/dev/zero of=docs/spec/assignment.md count=1",
            "truncate -s 0 LICENSE",
            "touch docs/spec/new.md",
            "rm docs/spec/assignment.md",
            "rm -rf docs",
            "git rm -q LICENSE",
            "git checkout -- docs/spec/assignment.md",
            "cat > docs/agent-runs/phase-03/human-gate.md <<'EOF'\napproved\nEOF",
            "bash -c 'echo x > docs/spec/a.md'",
            "sh -lc \"printf x | tee LICENSE\"",
            "eval 'echo x > LICENSE'",
            "cd docs/spec && echo x > a.md",
            "git -C docs/spec rm assignment.md",
            "echo x > \"$CLAUDE_PROJECT_DIR/docs/spec/a.md\"",
            "echo x > \"$(git rev-parse --show-toplevel)/LICENSE\"",
            "echo x > $SOMEWHERE/docs/spec/a.md",
            "echo \"$(echo x > docs/spec/a.md)\"",
            "true && (echo x > LICENSE)",
            "find . -name a -exec cp {} docs/spec/ \\;",
            "ls | xargs -n 1 cp -t docs/spec",
            "echo x > docs/spec/*",
            "echo it's > LICENSE",
        ], 2)

    def test_inbox_files_are_create_only_for_shell_writes(self):
        self.check([
            # The exact P03-F2 bypass shape, against an inbox file that already exists.
            f"git diff > {OLD}",
            f"git diff -- .claude .agents > {OLD}",
            f"echo more >> {OLD}",
            f"echo more | tee -a {OLD}",
            f"cp /tmp/a {OLD}",
            f"mv /tmp/a {OLD}",
            f"sed -i 's/a/b/' {OLD}",
            f"truncate -s 0 {OLD}",
            f"rm {OLD}",
            f"rm -rf {INBOX}",
            f"cat > {OLD} <<'EOF'\nreplacement\nEOF",
            # Creating a new inbox file named for another role.
            f"echo x > {INBOX}/20261122T030000Z-build-engineer-T1.md",
        ], 2)
        self.check([f"echo x > {INBOX}/20261122T030000Z-orchestrator-T1.md"], 2,
                   agent=None)

    def test_allows_creating_own_inbox_files_and_other_shell_work(self):
        self.check([
            # The P03-F2 shape, creating a new file in the caller's own territory row.
            f"git diff > {NEW}",
            f"cat > {INBOX}/20261122T030000Z-factory-engineer-P03-F3-addendum.md <<'EOF'\n"
            f"Names the original {OLD}; echo x > docs/spec/a.md is prose here.\nEOF",
            f"echo x > \"{INBOX}/$(date -u +%Y%m%dT%H%M%SZ)-factory-engineer-T2.md\"",
            "cat docs/spec/assignment.md",
            "sed -n 1,5p docs/spec/assignment.md",
            f"sed -n p {OLD}",
            "cp docs/spec/assignment.md notes.md",
            "grep -c x LICENSE > /tmp/count",
            "cat LICENSE | tee notes.md",
            "echo 'a > docs/spec/x'",
            "echo x > notes.md 2>&1",
            "echo x 2>&1 >/dev/null",
            "cat > notes.md <<'EOF'\necho x > docs/spec/a.md\nrm LICENSE\nEOF",
            "git diff --stat",
            "sbt check",
        ], 0)
        # documentation-engineer files inbox reports by moving them out.
        self.check([f"mv {OLD} docs/agent-runs/phase-03/step-01-report.md"], 0,
                   agent="documentation-engineer")

    def test_deny_paths_come_from_settings_json(self):
        # With the old session settings (Write denied on the whole inbox), the P03-F2
        # shape is blocked even for a new file, so the guard reads the live deny list.
        other = os.path.join(self.tmp, "old-settings")
        shutil.copytree(self.root, other, ignore=shutil.ignore_patterns(".git"))
        subprocess.run(["git", "init", "-q", other], check=True)
        path = os.path.join(other, ".claude/settings.json")
        settings = json.loads(Path(path).read_text())
        settings["permissions"]["deny"].append(f"Write(./{INBOX}/**)")
        Path(path).write_text(json.dumps(settings))
        result = self.hook({"command": f"git diff > {NEW}"}, root=other)
        self.assertEqual(result.returncode, 2, result.stderr)
        self.assertIn(f"Write(./{INBOX}/**)", result.stderr)

    def test_file_tools_keep_territory_and_deny_checks(self):
        cases = [
            ({"file_path": "docs/spec/new.md", "content": "x"}, "Write", 2),
            ({"file_path": OLD, "content": "x"}, "Write", 2),
            ({"file_path": NEW, "content": "x"}, "Write", 0),
            ({"file_path": ".claude/hooks/x.sh", "content": "x"}, "Write", 0),
        ]
        for tool_input, tool, expected in cases:
            with self.subTest(tool_input=tool_input):
                result = self.hook(tool_input, tool=tool)
                self.assertEqual(result.returncode, expected, result.stderr)


if __name__ == "__main__":
    unittest.main()
