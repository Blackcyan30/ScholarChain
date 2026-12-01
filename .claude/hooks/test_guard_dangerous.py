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


class GuardInspectionTest(unittest.TestCase):
    def check(self, cases, expected):
        for command in cases:
            with self.subTest(command=command):
                result = subprocess.run(
                    [HOOK], input=json.dumps({"tool_input": {"command": command}}),
                    capture_output=True, text=True, check=False,
                )
                self.assertEqual(result.returncode, expected, result.stderr)

    def test_cleanup_review_and_staging_pass(self):
        self.check([
            "git add -- scripts/cleanup.sh scripts/lib/phase12_parked_cleanup.py",
            "git -C . --no-pager diff -- scripts/cleanup.sh",
            "git show HEAD:scripts/cleanup.sh",
            "git grep usage -- scripts/cleanup.sh",
            "git grep --only-matching usage -- scripts/cleanup.sh",
            "cat scripts/cleanup.sh",
            "sed -n '1,80p' scripts/cleanup.sh",
            "rg -n 'usage' scripts/cleanup.sh",
            "nl -ba scripts/cleanup.sh",
        ], 0)

    def test_cleanup_execution_stays_blocked(self):
        self.check([
            "./scripts/cleanup.sh",
            "bash ./scripts/cleanup.sh",
            "source scripts/cleanup.sh",
            "bash -c 'scripts/cleanup.sh'",
            "git add -- scripts/cleanup.sh && bash scripts/cleanup.sh",
            "rg --pre bash usage scripts/cleanup.sh",
            "rg --pr'e' bash usage scripts/cleanup.sh",
            "git grep --open-files-in-pager=cat usage -- scripts/cleanup.sh",
            "git grep --open=cat usage -- scripts/cleanup.sh",
            "git grep --op=cat usage -- scripts/cleanup.sh",
            "git grep -Ocat usage -- scripts/cleanup.sh",
            'rg "$(bash scripts/cleanup.sh)" docs',
            "rg -n usage scripts/cleanup.sh | env bash",
            "cat scripts/cleanup.sh | bash",
            "sed -n '1,80p' scripts/cleanup.sh -e '1e bash scripts/cleanup.sh'",
        ], 2)

    def test_git_config_queries_pass_and_mutation_stays_blocked(self):
        self.check([
            "git config --get core.hooksPath",
            "git -C . config --local --get-all core.hooksPath",
            "git config get core.hooksPath",
            "git config 'core.hooksPath'",
        ], 0)
        self.check([
            "git config core.hooksPath some/path",
            "git config --unset core.hooksPath",
            "git config set core.hooksPath some/path",
            "git -c core.hooksPath=some/path status",
            "git config --get core.hooksPath && git config core.hooksPath some/path",
        ], 2)

    def test_secret_search_patterns_pass_and_file_reads_stay_blocked(self):
        self.check([
            "rg -n each.key infra/terraform",
            "rg -g '*.tf' each.key infra/terraform",
            "rg --glob='*.tf' each.key infra/terraform",
            "rg each.key -g '*.tf' infra/terraform",
            "rg each.key --glob='*.tf' infra/terraform",
            "grep -n -e .env docs/agents.md",
            "rg -F -- 'credentials.json' docs",
            "rg -n --regexp=secrets/ docs",
        ], 0)
        self.check([
            "cat '.env'",
            "rg -n needle '.env'",
            "rg -g '*.tf' each.key '.env'",
            "rg each.key '.env' -g '*.tf'",
            "grep -e needle 'example.key'",
            "rg --regexp=needle 'credentials.json'",
            "rg --regexp= '.env'",
            "grep -f '.env' docs/agents.md",
            "rg -n needle < '.env'",
        ], 2)


class GuardAwsDeleteTest(unittest.TestCase):
    """P17-T5 (V1 check R03): every AWS delete or terminate and every Neptune delete or
    reset is blocked from an agent tool call; reads and mentions pass."""

    def run_hook(self, tool_input):
        return subprocess.run(
            [HOOK], input=json.dumps({"tool_input": tool_input}),
            capture_output=True, text=True, check=False,
        )

    def check(self, cases, expected):
        for command in cases:
            with self.subTest(command=command):
                result = self.run_hook({"command": command})
                self.assertEqual(result.returncode, expected, result.stderr)

    def test_aws_delete_and_terminate_are_blocked(self):
        self.check([
            "aws s3api delete-object --bucket b --key k",
            "aws --region us-east-2 --no-cli-pager s3api delete-object --bucket b",
            "aws glue delete-database --name d",
            "aws sqs delete-message --queue-url q --receipt-handle r",
            "aws cloudwatch delete-alarms --alarm-names a",
            "aws ec2 delete-key-pair --key-name k",
            "aws autoscaling terminate-instance-in-auto-scaling-group --instance-id i",
            "AWS_PAGER= aws --output json events delete-rule --name r",
            "env aws scheduler delete-schedule --name s",
            "bash -c 'aws lambda delete-function --function-name f'",
            "aws sts get-caller-identity; aws iot delete-thing --thing-name t",
            'aws "glue" "delete-table" --database-name d --name t',
            'aws glue delete-table --database-name "d --name t',
            "AWS GLUE DELETE-TABLE --database-name d --name t",
        ], 2)

    def test_neptune_delete_and_reset_are_blocked(self):
        self.check([
            "aws neptune delete-db-cluster --db-cluster-identifier c",
            "aws neptune --no-cli-pager delete-db-instance --db-instance-identifier i",
            "aws neptune delete-db-cluster-snapshot --db-cluster-snapshot-identifier s",
            "aws neptune-graph delete-graph --graph-identifier g",
            "aws neptune-graph reset-graph --graph-identifier g",
            "aws neptunedata delete-propertygraph-statistics --endpoint-url https://x",
            "aws neptunedata --endpoint-url https://x reset-database",
        ], 2)

    def test_aws_mcp_delete_is_blocked(self):
        for cli in ["aws glue delete-database --name d",
                    "aws neptune-graph delete-graph --graph-identifier g"]:
            with self.subTest(cli=cli):
                result = self.run_hook({"cli_command": cli})
                self.assertEqual(result.returncode, 2, result.stderr)

    def test_reads_and_mentions_pass(self):
        self.check([
            "aws dynamodb describe-table --table-name t",
            "aws --no-cli-pager s3api list-objects-v2 --bucket b --prefix delete-me/",
            "aws s3 ls s3://b/terminate/",
            "aws neptune describe-db-clusters --no-cli-pager",
            "aws neptune-graph get-graph --graph-identifier g",
            "aws emr describe-cluster --cluster-id j-1",
            "aws ec2 describe-instances --filters Name=tag:delete,Values=no",
            "rg -n 'aws glue delete-database' docs",
            "git commit -m 'docs(agents): block aws neptune delete-db-cluster'",
            "sbt 'storage/testOnly scholarchain.storage.neptune.NeptuneLoaderSuite'",
            "ls modules/storage/src/main/scala/scholarchain/storage/neptune",
        ], 0)


if __name__ == "__main__":
    unittest.main()
