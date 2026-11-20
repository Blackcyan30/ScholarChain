# Phase 1 repair round 3 of 3

[Review 03](review-03-report.md) requested one change for n1.
Factory-engineer owned the repair.
The fresh reviewer records the verdict in [review 04](review-04-report.md).

## Factory-engineer report

HARNESS: Codex  
MODEL: gpt-6.2-astra, high  
STATUS: COMPLETE  
OWNER: factory-engineer  
WORK ORDER: Phase 1 repair 3. Correct the punctuation false positive in the shared
dangerous-command hook and retain the m1 floor.  
FILES CREATED: `.claude/hooks/test_guard_dangerous.py`. Matrix sections 1 and 4
assign control-plane regression checks to factory-engineer.  
FILES MODIFIED: `.claude/hooks/guard-dangerous.sh`. The same matrix rows assign
the shared hook to factory-engineer under both harnesses.  
COMMANDS RUN: Hook JSON reproduction, `python3 .claude/hooks/test_guard_dangerous.py`,
`bash guardr1.sh`, `bash guardr2.sh`, `.agents/githooks/pre-commit`, `git diff --check`.  
TEST RESULTS: The benign `printf` fixture returned exit 2 before the fix and exit 0
after it. All 7 new cases passed. Prior classifier drivers passed 36/36 and 49/49.
The test drivers executed only the hook.  
VALIDATION RESULTS: Pre-commit passed. All 44 generated files matched their sources.
JSON, TOML, shell syntax, executable bits, frontmatter, fences and registration
passed. The validator found one writer for each of 103 files. This repair changed
no routing description. Neither live routing suite was rerun.  
ASSUMPTIONS: The round 2 working copy was the comparison baseline.  
RISKS: The m1 floor from the substring list through the secret-read check is
byte-identical to round 2. A supplemental five-case m1 rerun was intercepted by
the active hook before execution. The previous review recorded 5/5 blocked.
Phase 1 has no `build.sbt`. The changes are uncommitted.  
MANUAL ACTION REQUIRED: Following independent review, human ratification, restart
of both harnesses, Codex hook trust and post-ratification probes.  
BLOCKED-ON OWNER: None.  
BLOCKED-ON EVIDENCE: None.  
NEXT GATE: Fresh code-reviewer verification of repair 3. Complete repair diff follows.

```diff
--- a/.claude/hooks/guard-dangerous.sh
+++ b/.claude/hooks/guard-dangerous.sh
@@ -39,5 +39,5 @@
 }
 
-# Structural pass: a shell-aware tokenizer (python shlex, posix, with punctuation) splits
+# Structural pass: identify shell operators before shlex decodes words. The guard splits
 # the command into segments on unquoted ; & | ( ) ` and newlines, drops redirections,
 # strips wrappers and VAR=value prefixes, recurses into sh -c / bash -c strings and eval,
@@ -76,14 +76,29 @@
 blocks, canon = [], []
 
+# Consume quotes and escapes before recognizing a run of unquoted operators.
+syntax = re.compile(
+    r"""\\. | "(?:\\.|[^"\\])*" | \x27[^\x27]*\x27 | (?P<op>[;&|()<>`\n]+)""",
+    re.S | re.X,
+)
+
+def tokens(s):
+    start = 0
+    for match in syntax.finditer(s):
+        if match.lastgroup == "op":
+            for word in shlex.split(s[start:match.start()]):
+                yield False, word
+            yield True, match.group()
+            start = match.end()
+    for word in shlex.split(s[start:]):
+        yield False, word
+
 def segments(s):
-    lx = shlex.shlex(s, posix=True, punctuation_chars=";&|()<>`\n")
-    lx.whitespace, lx.whitespace_split, lx.commenters = " \t\r", True, ""
     segs, cur, skip = [], [], False
-    for tok in lx:
+    for operator, tok in tokens(s):
         if skip:
             skip = False; continue
-        if tok and set(tok) <= set("<>&") and ("<" in tok or ">" in tok):
+        if operator and set(tok) <= set("<>&") and ("<" in tok or ">" in tok):
             skip = True; continue
-        if tok and set(tok) <= SEP:
+        if operator and set(tok) <= SEP:
             segs.append(cur); cur = []; continue
         cur.append(tok)
--- /dev/null
+++ b/.claude/hooks/test_guard_dangerous.py
@@ -0,0 +1,34 @@
+"""Pass inert command strings to guard-dangerous.sh through its normal JSON input."""
+
+import json
+from pathlib import Path
+import subprocess
+import unittest
+
+
+HOOK = Path(__file__).with_name("guard-dangerous.sh")
+
+
+class GuardPunctuationTest(unittest.TestCase):
+    def test_operator_positions(self):
+        cases = [
+            ("printf %s ';' git push --forc", 0),
+            ('printf %s "||" git push --forc', 0),
+            (r"printf %s \; git push --forc", 0),
+            # Each -o consumes one argument, including punctuation or flag-like text.
+            ('git push -o ">" origin -o --forc', 0),
+            (r"git push -o \< origin -o --forc", 0),
+            ("printf %s sample; git push --forc", 2),
+            ("git push > sample --forc", 2),
+        ]
+        for command, expected in cases:
+            with self.subTest(command=command):
+                result = subprocess.run(
+                    [HOOK], input=json.dumps({"tool_input": {"command": command}}),
+                    capture_output=True, text=True, check=False,
+                )
+                self.assertEqual(result.returncode, expected, result.stderr)
+
+
+if __name__ == "__main__":
+    unittest.main()
```
