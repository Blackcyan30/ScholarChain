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


    def test_root_build_scratch_has_one_owner(self):
        target = "target/hook-gate/receipt.txt"
        self.check([f"printf x > {target}"], 0, agent="")
        self.check([f"printf x > {target}"], 2, agent="factory-engineer")
        allowed = self.hook({"file_path": target}, agent="", tool="Write")
        denied = self.hook({"file_path": target}, agent="infra-engineer", tool="Write")
        self.assertEqual(0, allowed.returncode, allowed.stderr)
        self.assertEqual(2, denied.returncode, denied.stderr)

    def test_each_role_owns_its_own_target_scratch(self):
        """C14: target/<role>/ is that role's scratch; the orchestrator keeps target/**."""
        mine = "target/spark-engineer/probe.txt"
        for agent, expected in (("spark-engineer", 0), ("", 0), ("infra-engineer", 2),
                                ("code-reviewer", 2), ("factory-engineer", 2)):
            with self.subTest(agent=agent):
                self.check([f"printf x > {mine}"], expected, agent=agent)
                result = self.hook({"file_path": mine}, agent=agent, tool="Write")
                self.assertEqual(expected, result.returncode, result.stderr)
        for role in ("factory-engineer", "build-engineer", "documentation-engineer",
                     "incident-responder", "deploy-engineer"):
            with self.subTest(role=role):
                own = self.hook({"file_path": f"target/{role}/x.txt"}, agent=role, tool="Write")
                self.assertEqual(0, own.returncode, own.stderr)
                other = self.hook({"file_path": "target/spark-engineer/x.txt"},
                                  agent=role, tool="Write")
                self.assertEqual(2, other.returncode, other.stderr)
        self.check(["printf x > target/hook-gate/receipt.txt"], 2, agent="spark-engineer")
        result = self.hook({"file_path": "target/code-reviewer/x.txt"},
                           agent="code-reviewer", tool="Write")
        self.assertEqual(2, result.returncode, result.stderr)

    def test_scratch_shell_exception_is_documented(self):
        matrix = (REPO / "docs/agents.md").read_text()
        scope_note = "Explicit shell writes to root `target/` scratch follow its territory"
        self.assertTrue(scope_note in matrix, "Section 2 must state the scratch exception")


class GuardOwnershipGitTest(unittest.TestCase):
    """Two-track amendment: who may commit, on which branch, and what is never run."""

    @classmethod
    def setUpClass(cls):
        cls.tmp = os.path.realpath(tempfile.mkdtemp(prefix="guard-git-"))
        cls.main = os.path.join(cls.tmp, "repo")
        cls.t1 = os.path.join(cls.tmp, "repo-t1")
        cls.other = os.path.join(cls.tmp, "scratch")
        git = ["git", "-c", "user.name=t", "-c", "user.email=t@t", "-c",
               "commit.gpgsign=false"]
        for repo in (cls.main, cls.other):
            subprocess.run(["git", "init", "-q", "-b", "main", repo], check=True)
            for rel, src in (("docs/agents.md", "docs/agents.md"),
                             (".claude/settings.json", ".claude/settings.json")):
                path = os.path.join(repo, rel)
                os.makedirs(os.path.dirname(path), exist_ok=True)
                Path(path).write_text((REPO / src).read_text())
            subprocess.run(git + ["-C", repo, "add", "-A"], check=True)
            subprocess.run(git + ["-C", repo, "commit", "-q", "--no-verify", "-m", "init"],
                           check=True)
        cls.t2 = os.path.join(cls.tmp, "repo-t2")
        cls.home = os.path.join(cls.tmp, "home")             # not a repository
        os.makedirs(cls.home)
        for branch, path in (("track-1", cls.t1), ("track-2", cls.t2)):
            subprocess.run(["git", "-C", cls.main, "worktree", "add", "-q", "-b", branch,
                            path], check=True)
        subprocess.run(["git", "-C", cls.main, "config", "alias.ci", "commit"], check=True)
        # A Track 1 path forced onto track-2 (git worktree add -f, like checkout
        # --ignore-other-worktrees): its home branch is still track-1.
        cls.forced = os.path.join(cls.tmp, "forced-t1")
        subprocess.run(["git", "-C", cls.main, "worktree", "add", "-q", "-f", cls.forced,
                        "track-2"], check=True)

    @classmethod
    def tearDownClass(cls):
        shutil.rmtree(cls.tmp)

    def check(self, cases, expected, agent=None, root=None, project=None):
        root = root or self.t1
        for command in cases:
            with self.subTest(command=command, agent=agent, root=root):
                payload = {"tool_name": "Bash", "tool_input": {"command": command},
                           "cwd": root}
                if agent:
                    payload["agent_type"] = agent
                env = {k: v for k, v in os.environ.items() if k != "SCHOLARCHAIN_ROLE"}
                env["CLAUDE_PROJECT_DIR"] = project or root
                env["HOME"] = self.home
                result = subprocess.run([HOOK], input=json.dumps(payload),
                                        capture_output=True, text=True, check=False,
                                        env=env)
                self.assertEqual(result.returncode, expected, result.stderr)

    def test_orchestrator_commits_on_its_track_branch(self):
        self.check([
            "git add -- notes.md",
            "git add -- a.md && git commit -m 'feat(hadoop): add parser' -m 'phase 04'",
            "git commit -q -m 'docs(notes): git push and rebase are prose here'",
            "git merge --no-edit main",
            "git merge --abort",
            "git log --oneline -5 && git merge-base main track-1",
            "git status --short",
        ], 0)

    def test_commits_never_land_off_a_track_branch(self):
        self.check(["git commit -m x", "git merge track-1"], 2, root=self.main)
        # R2: staging gets the same worktree and branch check as a commit.
        self.check(["git add notes.md"], 2, root=self.main)
        self.check([
            f"git -C {self.main} commit -m x",
            f"cd {self.main} && git commit -m x",
            f"git -C {self.main} merge --ff-only track-1",
            f"cd {self.main} && git cherry-pick track-1",
        ], 2)

    def test_subagents_never_stage_or_commit(self):
        self.check(["git add notes.md", "git commit -m x", "git merge main",
                    "git revert HEAD", "bash -c 'git commit -m x'"],
                   2, agent="spark-engineer")
        self.check(["git diff --stat", "git log -1", "git status"], 0,
                   agent="spark-engineer")

    def test_no_push_and_no_history_rewrite(self):
        self.check(["git push", "git push origin track-1", "git rebase main",
                    "git commit --amend -m x", "git commit --amen --no-edit",
                    f"git -C {self.other} push"], 2)

    def test_other_repositories_are_not_governed(self):
        self.check([f"git -C {self.other} commit -m x", f"cd {self.other} && git add ."],
                   0, agent="factory-engineer")

    def test_fails_closed_when_the_directory_or_command_is_unknown(self):
        unknown = ["cd <repo> && git commit -m x",              # cd reads a file: cd ~
                   "mkdir -p zz && cd zz && git commit -m x",
                   "git -c alias.ci=commit ci -m x",
                   "git ci -m x"]                                 # repository alias
        self.check(unknown, 2, root=self.main)
        self.check(unknown, 2, agent="spark-engineer", root=self.main)
        self.check(unknown, 2, agent="spark-engineer")
        self.check([
            "cd <repo> && git commit -m x",
            "GIT_DIR=../repo/.git git commit -m x",
            "git --git-dir=../repo/.git commit -m x",
            "git $(echo commit) -m x",
            "echo commit | xargs git",
            "git -c alias.x=!sh x",
            "git -c alias.p=push p",
            "git commit -m \"it's",
            "cd \"$SOMEWHERE\" && git commit -m x",
        ], 2)
        self.check([
            "mkdir -p zz && cd zz && git commit -m x",
            "git -c alias.ci=commit ci -m x",
            "git ci -m x",
            "GIT_AUTHOR_NAME=t git commit -m x",
        ], 0)

    def test_single_quoted_text_is_data(self):
        self.check(["grep -n 'use `git add` here' notes.md",
                    "grep -n 'and $(git commit) too' notes.md"], 0, agent="spark-engineer")
        self.check(["git commit -m 'mention `git push` and $(git rebase) here'"], 0)
        # Double-quoted substitutions run in bash, so they stay commands.
        self.check(["echo \"`git add .`\"", "echo \"$(git commit -m x)\""], 2,
                   agent="spark-engineer")

    def test_each_track_commits_only_on_its_own_branch(self):
        self.check([
            f"git -C {self.t2} commit -m x",
            f"cd {self.t2} && git commit -m x",
            "git merge track-2",
            "git merge --no-edit main track-2",
            "git cherry-pick track-2",
            "git pull",
        ], 2)
        self.check(["git commit -m x", "git merge main"], 0, root=self.t2)
        # A session started in t1 that changed directory into t2 stays a Track 1 session.
        self.check(["git commit -m x"], 2, root=self.t2, project=self.t1)

    def test_everyday_overnight_commands_pass(self):
        daily = ["git status", "git status --short", "git log --oneline -5",
                 "git diff --stat", "git show HEAD", "git branch --show-current",
                 "source toolchain/env.sh && sbt check",
                 "grep -rn 'git push --force' docs", "grep -n \"git commit -n\" notes.md"]
        self.check(daily, 0)
        self.check(daily, 0, agent="spark-engineer")
        self.check([
            "git add -- a.md b.md",
            "git add -- a.md && git commit -m 'feat(hadoop): add the parser'"
            " -m 'phase 04, hadoop-engineer'",
            "git merge main",
            "git merge --no-edit main",
        ], 0)

    def test_expansions_and_git_config_fail_closed(self):
        cases = [
            "g=git; $g push",
            "g=git; $g status",
            "$(echo git) commit -m x",
            "eval \"$CMD\"",
            "X=push git --config-env=alias.ci=X ci",
            "GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=alias.ci GIT_CONFIG_VALUE_0=commit git ci",
            "export GIT_CONFIG_PARAMETERS=x; git commit -m x",
            "GIT_CONFIG_PARAMETERS=x; git status",
            "GIT_WORK_TREE=. git commit -m x",
            "GIT_INDEX_FILE=/tmp/i git add a.md",
            "GIT_DIR=.git git log",
        ]
        self.check(cases, 2)
        self.check(cases, 2, agent="spark-engineer")

    def test_plumbing_counts_as_commits(self):
        self.check(["git commit-tree HEAD^{tree} -m x",
                    "git update-ref refs/heads/track-1 HEAD",
                    "git update-ref HEAD HEAD"], 0)
        self.check(["git update-ref refs/heads/main HEAD",
                    "git update-ref refs/heads/track-2 HEAD",
                    "git update-ref -m x refs/heads/main HEAD",
                    "git update-ref --stdin",
                    "git fast-import",
                    "git replace HEAD HEAD^",
                    "git filter-branch --tree-filter true"], 2)
        self.check(["git commit-tree HEAD^{tree} -m x",
                    "git update-ref refs/heads/track-1 HEAD"], 2, agent="spark-engineer")
        self.check(["git commit-tree HEAD^{tree} -m x"], 2, root=self.main)

    def test_branch_and_head_writes(self):
        self.check(["git branch -f main HEAD", "git branch -D track-2",
                    "git branch -m track-1 x", "git branch --copy track-1 y",
                    "git branch -fD x", "git branch --delete x",
                    "git symbolic-ref HEAD refs/heads/track-2",
                    "git symbolic-ref --delete HEAD"], 2)
        self.check(["git branch", "git branch -a", "git branch --list",
                    "git symbolic-ref --short HEAD"], 0)

    def test_home_branch_comes_from_the_worktree_path(self):
        self.check(["git checkout track-2", "git switch main", "git checkout master",
                    "git checkout --ignore-other-worktrees track-2",
                    "git switch --ignore-other-worktrees main"], 2)
        self.check(["git checkout -- notes.md", "git checkout main -- notes.md",
                    "git switch track-1", "git checkout -b scratch main"], 0)
        # The reviewer case: a t1 worktree forced onto track-2 never commits there.
        self.check(["git commit -m x", "git add a.md", "git merge main"], 2,
                   root=self.forced)
        # git add gets the worktree and branch check too.
        self.check([f"git -C {self.t2} add x", f"cd {self.t2} && git add x"], 2)

    def test_nothing_creates_resets_or_fetches_into_main(self):
        # R3: create and reset flags no longer exempt checkout or switch.
        self.check(["git checkout -B main", "git checkout -B main --ignore-other-worktrees",
                    "git switch -C main", "git switch -c track-2", "git checkout -b track-2",
                    "git checkout --orphan=master",
                    "git checkout --ignore-other-worktrees track-1",
                    "git fetch --update-head-ok . track-1:main",
                    "git fetch . track-1:main", "git fetch . +track-1:refs/heads/track-2",
                    "git fetch -u . x:track-1",
                    "git -c remote.o.fetch=+refs/heads/*:refs/heads/* fetch o",
                    "git worktree add -B main ../x", "git worktree add -f ../x track-2",
                    "git worktree remove ../repo-t2"], 2)
        self.check(["git checkout -b feature-x", "git checkout -- notes.md",
                    "git switch -c feature-y main", "git fetch", "git fetch origin",
                    "git worktree list"], 0)
        self.check(["git checkout -B main", "git fetch . track-1:main"], 2,
                   agent="spark-engineer")

    def test_reset_never_moves_a_branch(self):
        # R4: reset with a commit, from t1 into the main folder or anywhere.
        self.check([f"git -C {self.main} reset --soft track-1",
                    f"git -C {self.main} reset --keep track-1",
                    f"git -C {self.main} reset --mixed track-1",
                    f"git -C {self.main} reset --merge track-1",
                    f"git -C {self.main} reset -- notes.md",
                    "git reset --soft HEAD~1", "git reset track-2", "git reset notes.md"],
                   2)
        self.check(["git reset", "git reset -- notes.md", "git reset HEAD -- notes.md",
                    "git reset -q HEAD", "git reset --soft"], 0)
        self.check(["git reset -- notes.md"], 0, agent="spark-engineer")

    def test_abbreviated_long_options_are_read_in_full(self):
        self.check(["git switch --force-create=main", "git switch --force-create main x",
                    "git switch --force-c=main", "git switch --create=track-2",
                    "git checkout --ignore-o track-1", "git checkout --ignore-o -b z",
                    "git branch --forc main HEAD", "git branch --del x",
                    "git fetch --update-h . x", "git fetch --refm=+refs/heads/*:refs/heads/* o",
                    "git symbolic-ref --del HEAD"], 2)
        self.check(["git switch --create=feature-z", "git branch --list",
                    "git fetch --prune"], 0)

    def test_git_stage_is_add(self):
        self.check(["git stage a.md"], 2, agent="spark-engineer")
        self.check(["git stage a.md"], 2, root=self.main)
        self.check(["git stage -- a.md"], 0)

    def test_unknown_subcommands_and_writes_fail_closed(self):
        self.check(["git frobnicate", "git config alias.x commit",
                    "git config remote.origin.fetch +refs/heads/*:refs/heads/*",
                    "git config --unset user.name", "git config --add a.b c",
                    "git remote add -f x ../repo", "git remote set-url origin x",
                    "git stash branch track-2", "git reflog delete HEAD@{0}",
                    f"git -C {self.t2} stash", f"git -C {self.t2} restore notes.md"], 2)
        self.check(["git config --get user.name", "git config user.name",
                    "git config --list", "git config get user.name", "git remote -v",
                    "git remote show origin", "git stash", "git stash list",
                    "git tag -f v1", "git restore notes.md", "git ls-remote origin",
                    "git show-branch", "git init /tmp/x"], 0)

    def test_inspection_does_not_change_git_permissions(self):
        self.check(["git add -- scripts/cleanup.sh"], 0)
        self.check(["git add -- scripts/cleanup.sh"], 2, agent="infra-engineer")
        self.check(["git diff -- scripts/cleanup.sh", "git config --get core.hooksPath"],
                   0, agent="code-reviewer")
        self.check(["git config core.hooksPath some/path"], 2)

    def test_hook_has_no_single_quote_inside_its_python(self):
        text = HOOK.read_text()
        start = text.index("python3 -c \x27") + len("python3 -c \x27")
        end = text.rindex("\n\x27")
        self.assertNotIn("\x27", text[start:end])


class GuardOwnershipInboxTest(unittest.TestCase):
    """Repair P04-F1-R1: the inbox is create-only from the territory block alone."""

    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.mkdtemp(prefix="guard-inbox-")
        cls.root = os.path.join(cls.tmp, "repo")
        os.makedirs(cls.root)
        subprocess.run(["git", "init", "-q", cls.root], check=True)
        settings = json.loads((REPO / ".claude/settings.json").read_text())
        deny = settings["permissions"]["deny"]
        settings["permissions"]["deny"] = [r for r in deny if "agent-runs/inbox" not in r]
        GuardOwnershipShellTest.put.__func__(cls, ".claude/settings.json",
                                             json.dumps(settings))
        GuardOwnershipShellTest.put.__func__(cls, "docs/agents.md",
                                             (REPO / "docs/agents.md").read_text())
        for rel in (OLD, "docs/agent-runs/phase-03/run-log.md", "releases/r1.md"):
            GuardOwnershipShellTest.put.__func__(cls, rel, "fixture\n")

    @classmethod
    def tearDownClass(cls):
        shutil.rmtree(cls.tmp)

    hook = GuardOwnershipShellTest.hook
    check = GuardOwnershipShellTest.check

    def test_existing_inbox_files_are_never_overwritten(self):
        self.check([f"echo x > {OLD}", f"echo x >> {OLD}", f"rm {OLD}", f"rm -rf {INBOX}",
                    f"cp /tmp/a {OLD}", f"mv {OLD} /tmp/x",
                    f"echo x > {INBOX}/20261122T030000Z-build-engineer-T1.md"], 2)
        self.check([f"mv {OLD} /tmp/x"], 2, agent="spark-engineer")
        self.check([f"echo x > {INBOX}/20261122T030000Z-orchestrator-T1.md"], 2,
                   agent=None)
        self.check(["echo x > releases/r1.md", "rm releases/r1.md"], 2,
                   agent="deploy-engineer")

    def test_roles_create_their_own_reports(self):
        self.check([f"echo x > {NEW}", f"git diff > {NEW}"], 0)
        self.check(["echo x > releases/r2.md"], 0, agent="deploy-engineer")

    def test_documentation_engineer_moves_inbox_files_out(self):
        self.check([f"mv {OLD} docs/agent-runs/phase-03/",
                    f"mv {INBOX}/* docs/agent-runs/phase-03/"], 0,
                   agent="documentation-engineer")

    def test_file_tools_keep_create_only(self):
        for tool_input, expected in (({"file_path": OLD, "content": "x"}, 2),
                                     ({"file_path": NEW, "content": "x"}, 0)):
            with self.subTest(tool_input=tool_input):
                result = self.hook(tool_input, tool="Write")
                self.assertEqual(result.returncode, expected, result.stderr)


if __name__ == "__main__":
    unittest.main()
