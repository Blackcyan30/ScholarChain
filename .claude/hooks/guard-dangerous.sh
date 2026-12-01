#!/usr/bin/env bash
# PreToolUse hook - the guard archetype. Harness-neutral: registered by
# .claude/settings.json and .codex/hooks.json for the shell tool (Bash) and for the
# aws-api MCP tool (mcp__aws-api__call_aws). Both harnesses send the command in
# tool_input.command (call_aws sends tool_input.cli_command) and treat exit 2 with stderr
# as "block, show the message to the model".
# A deterministic backstop under the permission rules: it blocks command shapes that must
# never run from an agent context, however the model was prompted, and shell reads of
# secret files (Codex has no per-file read deny rule).
# Owner: factory-engineer. Floor invariant: patterns may be added, never removed.
# Known false positive: patterns also match prose inside heredocs; report the false alarm
# in one park line, then continue with other work, never weaken the list. Fails open if
# the payload cannot be parsed.
set -uo pipefail

payload=$(cat)
cmd=$(printf '%s' "$payload" | python3 -c '
import json, sys
d = json.load(sys.stdin)
ti = d.get("tool_input", {}) or {}
c = ti.get("command") or ti.get("cmd") or ti.get("cli_command") or ""
print(" ".join(map(str, c)) if isinstance(c, list) else c)
' 2>/dev/null || true)
[ -z "$cmd" ] && exit 0
# Commit and merge messages are data (repair P04-F1-R2): every quoted -m or --message
# value of a git commit or git merge that is one single-quoted string, or one
# double-quoted string with no $( or backtick, is replaced by MSG before every check
# below. Such a value never runs, so no pattern is lost; flags outside it still match.
# Anything else (unquoted, concatenated, a substitution) is kept and checked as before.
# Literal search patterns and Git config query keys are data too.
# Search file operands, including quoted paths and -f values, are still checked.
# Only a git or grep word in command position is read this way, and nothing is masked
# when the text could run as code (a pipe into a shell, eval or source, $( or a
# backtick, xargs into a shell, or a shell -c).
cmd=$(printf '%s' "$cmd" | python3 -c '
import re, shlex, sys
raw = sys.stdin.read()
n, Q, STOP = len(raw), "\x27\"", " \t;&|\n()<>"
def words(i):
    out = []
    while i < n:
        if raw[i] in " \t":
            i += 1; continue
        if raw[i] in STOP:
            break
        s = i
        while i < n and raw[i] not in STOP:
            ch = raw[i]
            if ch == "\\":
                i += 2; continue
            if ch in Q:
                i += 1
                while i < n and raw[i] != ch:
                    i += 2 if ch == "\"" and raw[i] == "\\" else 1
                i += 1; continue
            i += 1
        out.append((s, min(i, n)))
    return out
def quoted(v):
    if re.fullmatch(r"\x27[^\x27]*\x27", v):
        return True
    return (re.fullmatch(r"\"(?:\\.|[^\"\\])*\"", v) is not None
            and "$(" not in v and "`" not in v)
def literal(v):
    # Unquoted glob patterns could expand to multiple file operands.
    return quoted(v) or re.fullmatch(r"[\w./-]+", v) is not None
def search_patterns(ws, rg):
    spans, implicit, explicit, options = [], None, False, True
    short_flags = "bFHilnopqsvwx" + ("PS" if rg else "aEGLPrR")
    regex_opts = ("-e", "--regexp")
    pattern_file_opts = ("-f", "--file")
    glob_opts = ("-g", "--glob", "--iglob") if rg else ()
    long_flags = {"--ignore-case", "--case-sensitive", "--smart-case", "--fixed-strings",
                  "--line-number", "--word-regexp", "--line-regexp", "--invert-match",
                  "--files-with-matches", "--files-without-match", "--only-matching",
                  "--count", "--quiet", "--recursive", "--with-filename", "--no-filename"}
    i = 0
    while i < len(ws):
        s, e = ws[i]
        word = raw[s:e]
        if options and word == "--":
            options = False
        elif options and shlex.split(word)[0].startswith("-") and word != "-":
            flag, equals, _ = word.partition("=")
            # Ripgrep accepts glob filters after positionals without changing their roles.
            if implicit is not None and flag not in glob_opts:
                return []
            if flag in regex_opts + pattern_file_opts + glob_opts:
                explicit = explicit or flag not in glob_opts
                if not equals:
                    i += 1
                    if i == len(ws):
                        return []
                    s, e = ws[i]
                else:
                    s += len(flag) + 1
                if flag in regex_opts and literal(raw[s:e]):
                    spans.append((s, e))
            elif word not in long_flags and not (
                    re.fullmatch(r"-[A-Za-z]+", word)
                    and all(c in short_flags for c in word[1:])):
                return []
        elif implicit is None:
            implicit = (s, e)
        i += 1
    if not explicit and implicit and literal(raw[slice(*implicit)]):
        spans.append(implicit)
    return spans
WRAPS = ("env", "command", "exec", "time", "nohup", "nice", "timeout", "xargs")
def at_command(i):
    # The word at i starts a command: after a separator or a wrapper, never after
    # another word such as echo, whose output a shell could run.
    before = raw[:i].rstrip(" \t")
    while True:
        w = re.search(r"(?:^|[\s;&|(])([A-Za-z_][A-Za-z0-9_]*=\S*|[a-z]+)$", before)
        if not w or not (w.group(1) in WRAPS or "=" in w.group(1)):
            break
        before = before[:w.start(1)].rstrip(" \t")
    return before == "" or before[-1] in ";&|(\n"
spans = []
SHELL = r"(?:\S+/)?(?:sh|bash|zsh|dash|ksh)"
if re.search(r"\|\s*(?:" + SHELL + r"|eval|source|\.)(?:\s|$)|\beval\b|\$\(|`|"
             r"\bxargs\s+(?:-\S+\s+)*" + SHELL + r"\b|"
             r"\b" + SHELL + r"\s+(?:-\S+\s+)*-[a-zA-Z]*c\b", raw):
    sys.stdout.write(raw); sys.exit(0)    # text may run as code: mask nothing
for m in re.finditer(r"(?:^|(?<=[\s;&|(]))(grep|egrep|fgrep|rg)(?=[ \t])", raw):
    ws = words(m.end())
    if at_command(m.start()) and not any(raw[s:e].startswith("--pre") for s, e in ws):
        spans += search_patterns(ws, m.group(1) == "rg")
for m in re.finditer(r"(?:^|(?<=[\s;&|(]))git(?=[ \t])", raw):
    if not at_command(m.start()):
        continue
    ws = words(m.end())
    tx = [raw[s:e] for s, e in ws]
    j = 0
    while j < len(tx) and tx[j].startswith("-"):
        j += 2 if tx[j] in ("-C", "-c", "--git-dir", "--work-tree", "--namespace",
                            "--config-env") else 1
    if j >= len(tx):
        continue
    if tx[j] == "config":
        scope = {"--global", "--system", "--local", "--worktree", "--show-origin",
                 "--show-scope", "--name-only", "--null", "--includes", "--no-includes"}
        opts = [(t, w) for t, w in zip(tx[j + 1:], ws[j + 1:]) if t not in scope]
        values = [t.strip(Q) for t, _ in opts]
        if values and values[-1].lower() == "core.hookspath" and values[:-1] in (
                [], ["get"], ["--get"], ["--get-all"], ["--get-regexp"], ["get", "--all"],
                ["get", "--regexp"]):
            spans.append(opts[-1][1])
        continue
    if tx[j] not in ("commit", "merge"):
        continue
    k = j + 1
    while k < len(tx):
        t, (s, e) = tx[k], ws[k]
        if (t == "--message" or re.fullmatch(r"-[a-zA-Z]*m", t)) and k + 1 < len(tx):
            if quoted(tx[k + 1]):
                spans.append(ws[k + 1])
            k += 2; continue
        a = re.fullmatch(r"(--message=|-[a-zA-Z]*m)([\x27\"].*)", t)
        if a and quoted(a.group(2)):
            spans.append((s + len(a.group(1)), e))
        k += 1
out, last = [], 0
for s, e in sorted(set(spans)):
    if s >= last:
        out.append(raw[last:s] + "MSG"); last = e
sys.stdout.write("".join(out) + raw[last:])
' 2>/dev/null || printf '%s' "$cmd")
# A normalized copy closes spelling bypasses: backslash-newline joined, quotes removed,
# runs of spaces and tabs collapsed. Every check below matches the raw command OR this
# copy, so normalization only ever adds matches.
norm=$(printf '%s' "$cmd" | python3 -c '
import re, sys
c = re.sub(r"\\\r?\n", " ", sys.stdin.read())
c = c.replace(chr(34), "").replace(chr(39), "")
sys.stdout.write(re.sub(r"[ \t]+", " ", c))
' 2>/dev/null || printf '%s' "$cmd")

block() {
  echo "Blocked by guard-dangerous hook: $1." \
       "Agents never run this. If it is really needed, a human runs it manually;" \
       "the approved paths are in docs/agents.md section 6." >&2
  exit 2
}

# Structural pass: identify shell operators before shlex decodes words. The guard splits
# the command into segments on unquoted ; & | ( ) ` and newlines, drops redirections,
# strips wrappers and VAR=value prefixes, recurses into sh -c / bash -c strings and eval,
# and checks argv tokens: terraform or tofu with an apply or destroy token; git push with
# a force flag (-f in any short group, --force*, --mirror, +refspec); git commit with
# --no-verify or n in a short group (values of -m, -F and similar are skipped). It also
# prints each segment in canonical form (quotes and escapes resolved; for aws, global
# options removed so service and operation are adjacent), and the pattern list below is
# matched against those too. Malformed quoting: the pass adds nothing and the raw and
# normalized checks still apply (it fails open, not closed, so odd commands still run).
structural=$(printf '%s' "$cmd" | python3 -c '
import os, re, shlex, sys
raw = sys.stdin.read()
lines, kept, i = raw.split("\n"), [], 0
while i < len(lines):
    kept.append(lines[i])
    delims = re.findall(r"<<-?\s*[\x27\"]?([A-Za-z_][A-Za-z0-9_]*)[\x27\"]?", lines[i])
    i += 1
    for d in delims:
        while i < len(lines) and lines[i].strip() != d:
            i += 1
        i += 1
SEP = set(";&|()`\n")
WRAP = {"command", "exec", "env", "nohup", "time", "nice", "timeout", "stdbuf", "xargs",
        "builtin", "then", "do", "else", "elif", "if", "while", "until", "!", "{", "}",
        "sudo", "doas"}
SHELLS = {"sh", "bash", "zsh", "dash", "ksh"}
AWS_NOVAL = {"--debug", "--no-verify-ssl", "--no-paginate", "--no-sign-request",
             "--no-cli-pager", "--cli-auto-prompt", "--no-cli-auto-prompt"}
PUSH_VAL = {"--push-option", "--repo", "--receive-pack", "--exec"}
COMMIT_VAL = {"--message", "--file", "--reuse-message", "--reedit-message", "--template",
              "--author", "--date", "--fixup", "--squash", "--cleanup", "--trailer",
              "--pathspec-from-file"}
GIT_GLOBAL_VAL = {"-C", "-c", "--git-dir", "--work-tree", "--namespace", "--config-env",
                  "--super-prefix"}
blocks, canon = [], []

# Consume quotes and escapes before recognizing a run of unquoted operators.
syntax = re.compile(
    r"""\\. | "(?:\\.|[^"\\])*" | \x27[^\x27]*\x27 | (?P<op>[;&|()<>`\n]+)""",
    re.S | re.X,
)

def tokens(s):
    start = 0
    for match in syntax.finditer(s):
        if match.lastgroup == "op":
            for word in shlex.split(s[start:match.start()]):
                yield False, word
            yield True, match.group()
            start = match.end()
    for word in shlex.split(s[start:]):
        yield False, word

HG = "human-gate.md"
HG_WRITERS = {"tee", "cp", "mv", "rm", "truncate", "dd", "install", "ln", "touch",
              "rsync", "unlink", "shred"}

def segments(s):
    segs, cur, skip = [], [], False
    for operator, tok in tokens(s):
        if skip:
            if skip == ">" and tok.endswith(HG):
                blocks.append("a shell write to human-gate.md (written only by the human)")
            skip = False; continue
        if operator and set(tok) <= set("<>&") and ("<" in tok or ">" in tok):
            skip = ">" if ">" in tok else True; continue
        if operator and set(tok) <= SEP:
            segs.append(cur); cur = []; continue
        cur.append(tok)
    segs.append(cur)
    return [x for x in segs if x]

def flags(args, hit, vals, longval, longhit, optional=""):
    i = 0
    while i < len(args):
        a = args[i]
        if a.startswith("--"):
            if longhit(a.split("=")[0]): return True
            if "=" not in a and a in longval: i += 1
        elif a.startswith("-") and len(a) > 1:
            for k, ch in enumerate(a[1:]):
                if ch == hit: return True
                if ch in optional: break
                if ch in vals:
                    if k == len(a) - 2: i += 1
                    break
        i += 1
    return False

def cleanup_inspection(argv):
    """Allow ordinary read/stage shapes after shell quoting has been decoded."""
    name, args = os.path.basename(argv[0]), argv[1:]
    if name in {"shellcheck", "cat", "head", "tail", "grep", "egrep", "fgrep",
                "wc", "ls", "stat", "nl"}:
        return True
    if name in {"bash", "sh"}:
        return len(args) in (2, 3) and args[:-1] in (["-n"], ["-n", "--"])
    if name == "sed":
        return len(args) == 3 and args[0] == "-n" and bool(
            re.fullmatch(r"[0-9]+(,[0-9]+)?p", args[1]))
    if name == "rg":
        return not any(a.startswith("--pre") for a in args)
    if name != "git":
        return False
    while args and args[0] in ("-C", "-P", "--no-pager"):
        args = args[2 if args[0] == "-C" else 1:]
    if not args or args[0] not in {"add", "stage", "diff", "log", "show", "status",
                                   "grep", "ls-files"}:
        return False
    sub, rest = args[0], args[1:]
    opts = rest[:rest.index("--")] if "--" in rest else rest
    if any(a.startswith(("--ext-d", "--outp", "--textc")) for a in opts):
        return False
    def pager_prefix(key):
        return len(key) > 2 and "--open-files-in-pager".startswith(key)
    return sub != "grep" or not flags(opts, "O", "ABCef", set(), pager_prefix)

def analyze(argv, depth):
    if any("cleanup.sh" in a for a in argv) and not cleanup_inspection(argv):
        blocks.append("running scripts/cleanup.sh (human only)")
    while argv:
        a = argv[0]
        if a == "eval":
            run(" ".join(argv[1:]), depth + 1); return
        if a in WRAP or re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]*=.*", a) or re.fullmatch(r"-\S*|\d+[smhd]?", a):
            argv = argv[1:]; continue
        break
    if not argv: return
    name, args = os.path.basename(argv[0]), argv[1:]
    if name == "aws":
        pos, rest, i = [], [], 0
        while i < len(args):
            a = args[i]
            if len(pos) < 2 and a.startswith("--"):
                i += 1 if ("=" in a or a in AWS_NOVAL) else 2; continue
            (pos if len(pos) < 2 else rest).append(a); i += 1
        canon.append(" ".join(["aws"] + pos + rest))
    else:
        canon.append(" ".join([name] + args))
    if name in SHELLS:
        for j, a in enumerate(args):
            if re.fullmatch(r"-[a-zA-Z]*c[a-zA-Z]*", a) and j + 1 < len(args):
                run(args[j + 1], depth + 1); break
    # A real write to human-gate.md: a writer command, sed -i or perl -i, or git mv, rm,
    # checkout or restore naming that file (a read or a mention elsewhere is data).
    hg = any(a.endswith(HG) for a in args)
    inplace = any(re.fullmatch(r"-[a-zA-Z]*i\S*|--in-place\S*", a) for a in args)
    gitw = name == "git" and any(a in ("mv", "rm", "checkout", "restore") for a in args)
    ops = [a for a in args if not a.startswith("-")]
    if name in ("cp", "install", "ln", "rsync"):
        # Copying from the file is a read; the write is a destination named for it, or
        # a source named for it copied into a directory.
        hg = bool(ops) and (ops[-1].endswith(HG) or (
            any(a.endswith(HG) for a in ops[:-1])
            and (ops[-1].endswith("/") or "-t" in args or os.path.isdir(ops[-1]))))
    if hg and (name in HG_WRITERS or (name in ("sed", "gsed", "perl") and inplace) or gitw):
        blocks.append("a shell write to human-gate.md (written only by the human)")
    if name in ("terraform", "tofu") and any(a in ("apply", "destroy") for a in args):
        blocks.append("raw terraform apply or destroy (the only apply path is scripts/deploy.sh)")
    if name == "git":
        i = 0
        while i < len(args) and args[i].startswith("-"):
            i += 2 if args[i] in GIT_GLOBAL_VAL else 1
        sub, rest = (args[i], args[i + 1:]) if i < len(args) else ("", [])
        if sub == "push":
            force = lambda t: t.startswith("--force") or (len(t) >= 4 and ("--force".startswith(t) or "--mirror".startswith(t)))
            if flags(rest, "f", "o", PUSH_VAL, force) or any(r.startswith("+") and len(r) > 1 for r in rest):
                blocks.append("a force push")
        if sub == "commit":
            nov = lambda t: t == "--no-verify" or (len(t) >= 9 and "--no-verify".startswith(t))
            if flags(rest, "n", "mFCct", COMMIT_VAL, nov, optional="S"):
                blocks.append("a commit that skips the gate")

def run(s, depth):
    if depth > 4: return
    for seg in segments(s):
        analyze(seg, depth)

try:
    run(re.sub(r"\\\r?\n", " ", "\n".join(kept)), 0)
except ValueError:
    print("UNPARSED"); sys.exit(0)
print(("BLOCK " + blocks[0]) if blocks else "OK")
print("\n".join(canon))
' 2>/dev/null || true)
verdict=${structural%%$'\n'*}
canon=""
[[ "$structural" == *$'\n'* ]] && canon=${structural#*$'\n'}
[[ "$verdict" == "BLOCK "* ]] && block "${verdict#BLOCK }"

# Substring patterns, case-insensitive.
blocked_patterns=(
  # template floor: SQL, filesystem, git
  "DROP TABLE" "DROP DATABASE" "TRUNCATE " "--force-delete" "rm -rf /"
  "push --force" "push -f " "push --force-with-lease" "push --mirror"
  "--no-verify" "core.hooksPath" "filter-branch" "filter-repo" "reflog expire"
  "reset --hard" "update-ref -d"
  # Terraform state surgery
  "terraform destroy" "terraform apply" "tofu apply" "tofu destroy"
  "terraform state rm" "terraform state push" "terraform force-unlock"
  "terraform workspace delete"
  # S3 and S3 Vectors
  "s3 rb" "s3api delete-bucket" "s3api delete-objects" "delete-vector-bucket"
  "s3vectors delete-index" "s3vectors delete-vectors"
  # DynamoDB and Neptune (also through the rds alias)
  "dynamodb delete-table" "dynamodb delete-backup" "delete-db-cluster"
  "delete-db-instance" "delete-graph" "initiateDatabaseReset" "performDatabaseReset"
  "DETACH DELETE" "g.V().drop()" "g.E().drop()" "no-deletion-protection" "reset-graph"
  "neptune delete-" "neptune-graph delete-" "neptunedata delete-"
  # ECR, KMS, Secrets Manager, credentials
  "ecr delete-repository" "ecr batch-delete-image" "kms schedule-key-deletion"
  "kms disable-key" "kms delete-alias" "delete-imported-key-material"
  "secretsmanager delete-secret" "secretsmanager get-secret-value"
  "batch-get-secret-value" "--with-decryption" "get-login-password"
  "export-credentials" "aws_secret_access_key"
  # EMR and ECS
  "emr terminate-clusters" "no-termination-protected" "ecs delete-service"
  "ecs delete-cluster" "deregister-task-definition" "delete-task-definitions"
  # other destructive AWS verbs
  "cloudformation delete-stack" "sqs delete-queue" "sqs purge-queue"
  "logs delete-log-group" "cloudtrail delete-trail" "cloudtrail stop-logging"
  "opensearch delete-domain" "aoss delete-collection" "ec2 terminate-instances"
  "elbv2 delete-load-balancer" "stepfunctions delete-state-machine"
  "budgets delete-budget" "iam delete-"
)
shopt -s nocasematch
for pat in "${blocked_patterns[@]}"; do
  [[ "$cmd" == *"$pat"* || "$norm" == *"$pat"* || "$canon" == *"$pat"* ]] \
    && block "the command matches forbidden pattern '$pat'"
done
shopt -u nocasematch

# Shape patterns (extended regex) for forms a substring cannot express.
s='[[:space:]]'
[[ "$cmd" =~ (terraform|tofu)($s+-[^[:space:]]+)*$s+(apply|destroy) ]] \
  && block "raw terraform apply or destroy (the only apply path is scripts/deploy.sh)"
[[ "$cmd" =~ s3$s+rm$s.*--recursive|--recursive.*s3$s+rm$s ]] \
  && block "recursive S3 deletion"
[[ "$cmd" =~ s3$s+sync$s.*--delete ]] && block "S3 sync with --delete"
[[ "$cmd" =~ git$s(.*$s)?push$s(.*$s)?\+[^[:space:]] ]] && block "a force push (+refspec)"
[[ "$cmd" =~ git$s+clean$s+-[a-zA-Z]*f ]] && block "git clean -f"
# Per command segment (repair P04-F1-R3): -n after the commit, up to the next ; & | or
# newline, so a later `git log -n 3` or `grep -n` is not read as a gate skip.
seg="[^;&|"$'\n'"]"
[[ "$cmd" =~ git$s+commit$s($seg*$s)?-n($s|$) ]] && block "a commit that skips the gate"
# The same shapes on the normalized copy, with flags anywhere after the subcommand.
w="[^;&|"$'\n'"]"                        # stays inside one command segment
g="git($s-[^[:space:]]+($s[^-[:space:]][^[:space:]]*)?)*$s"   # git plus global options
[[ "$norm" =~ (^|[^[:alnum:]_-])(terraform|tofu)$s($w*$s)?(apply|destroy)($s|$) ]] \
  && block "raw terraform apply or destroy (the only apply path is scripts/deploy.sh)"
[[ "$norm" =~ ${g}push($s$w*)?$s(-[a-zA-Z]*f[a-zA-Z]*|--force[^[:space:]]*|--mirror)($s|$) ]] \
  && block "a force push"
[[ "$norm" =~ ${g}push$s($w*$s)?\+[^[:space:]] ]] && block "a force push (+refspec)"
[[ "$norm" =~ ${g}commit($s$w*)?$s(-[a-zA-Z]*n[a-zA-Z]*|--no-verify)($s|$) ]] \
  && block "a commit that skips the gate"
[[ "$norm" =~ s3$s+rm$s.*--recursive|--recursive.*s3$s+rm$s ]] && block "recursive S3 deletion"
[[ "$norm" =~ s3$s+sync$s.*--delete ]] && block "S3 sync with --delete"
[[ "$canon" =~ s3$s+rm$s.*--recursive|--recursive.*s3$s+rm$s ]] && block "recursive S3 deletion"
[[ "$canon" =~ s3$s+sync$s.*--delete ]] && block "S3 sync with --delete"

# Every AWS delete or terminate operation (P17-T5, V1 check R03): an agent tool call
# never deletes or terminates an AWS resource, whatever the service; cleanup is
# scripts/cleanup.sh (human only) and teardown is Terraform through scripts/deploy.sh.
# canon has aws global options removed, so service and operation are adjacent there;
# the normalized copy covers commands the structural pass could not parse.
# Neptune gets its own line: every delete or reset in neptune, neptune-graph and
# neptunedata, wherever the operation sits in the command segment.
aws_op="([a-z0-9]+-)*(delete|terminate)(-[a-z0-9-]+)?($s|$)"
aws_glob="($s+--[^[:space:]]+($s+[^-[:space:]][^[:space:]]*)?)*"
neptune_op="([a-z0-9]+-)*(delete|reset)(-[a-z0-9-]+)?($s|$)"
shopt -s nocasematch
[[ "$canon" =~ (^|$'\n')aws$s+[a-z0-9-]+$s+$aws_op ]] \
  && block "an AWS delete or terminate operation"
[[ "$norm" =~ (^|[^[:alnum:]_-])aws$aws_glob$s+[a-z0-9-]+$s+$aws_op ]] \
  && block "an AWS delete or terminate operation"
[[ "$canon" =~ (^|[^[:alnum:]_-])neptune(-graph|data)?$s($w*$s)?$neptune_op ]] \
  && block "a Neptune delete or reset"
[[ "$norm" =~ (^|[^[:alnum:]_-])neptune(-graph|data)?$s($w*$s)?$neptune_op ]] \
  && block "a Neptune delete or reset"
shopt -u nocasematch

# Privilege escalation (sudo, su, doas, pkexec), matched only where a command runs: at
# the start, after ; & | ( $( or a backtick or newline, inside a shell's -c string, or
# after wrappers such as env, exec, nohup, time, nice, timeout and xargs. Heredoc bodies
# and other quoted text are data, so a file that mentions the word is not blocked.
priv=$(printf '%s' "$cmd" | python3 -c '
import re, sys
lines, kept, i = sys.stdin.read().split("\n"), [], 0
while i < len(lines):
    kept.append(lines[i])
    delims = re.findall(r"<<-?\s*[\x27\"]?([A-Za-z_][A-Za-z0-9_]*)[\x27\"]?", lines[i])
    i += 1
    for d in delims:
        while i < len(lines) and lines[i].strip() != d:
            i += 1
        i += 1
c = re.sub(r"(?:^|\s)-c\s+[\x27\"]", ";", "\n".join(kept))
wrap = {"env", "exec", "nohup", "time", "command", "builtin", "nice", "xargs", "timeout",
        "stdbuf"}
for seg in re.split(r"[;&|()`\n]|\$\(", c):
    w = seg.split()
    while w and (w[0] in wrap or "=" in w[0] or re.fullmatch(r"-\S*|\d+[smhd]?", w[0])):
        w.pop(0)
    if w and w[0].rsplit("/", 1)[-1] in ("sudo", "su", "doas", "pkexec"):
        print(w[0]); break
' 2>/dev/null || true)
[ -n "$priv" ] && block "privilege escalation ('$priv'); tools install in user space without root"

# Large EMR or ECS scale-outs: any instance, task or capacity count above SCALE_MAX.
SCALE_MAX=4
if [[ "$cmd" =~ (emr|ecs|application-autoscaling|autoscaling) ]]; then
  counts=$(printf '%s' "$cmd" | grep -oiE \
    '(desired-count|instance-count|max-capacity|min-capacity|InstanceCount|DesiredCount|MaximumCapacityUnits|MaxCapacity|TargetOnDemandCapacity|TargetSpotCapacity)"?[[:space:]]*[=:]?[[:space:]]*"?[0-9]+' \
    | grep -oE '[0-9]+$' || true)
  for n in $counts; do
    [ "$n" -gt "$SCALE_MAX" ] && block "an EMR or ECS scale-out to $n (cap $SCALE_MAX)"
  done
fi

# Cleanup inspection must reach the structural classifier. Keep shell constructs whose
# code or file operands it does not inspect out of this exemption.
if [[ "$cmd" == *cleanup.sh* || "$canon" == *cleanup.sh* ]]; then
  cleanup_sink='sh|bash|zsh|dash|ksh|eval|source|env|command|exec|xargs|time|nohup'
  if [[ "$verdict" != "OK" || "$canon" != *cleanup.sh* || "$cmd" == *'$('* ||
        "$cmd" == *'`'* || "$cmd" == *'<<'* || "$norm" =~ \|$s*($cleanup_sink)($s|$) ]]; then
    block "running scripts/cleanup.sh (human only)"
  fi
fi

# Shell writes to human-gate.md (human only). The structural pass above blocks real
# writes (a redirect to it, or a writer command naming it) and treats mentions as data
# (repair P04-F1-R1); this text match stays only as the fallback when that pass could
# not parse the command.
if [[ "$verdict" != "OK" ]] && [[ "$cmd" == *human-gate.md* ]] && [[ "$cmd" =~ ([>]|tee|sed$s+-i|perl$s+-i|mv$s|cp$s|rm$s|truncate|dd$s|install$s|ln$s) ]]; then
  block "a shell write to human-gate.md (written only by the human)"
fi

# Secret-file reads through the shell: .env files, secrets/, keys, credentials, state.
b='[[:space:]/"'"'"'=]'          # characters that may precede a path
e='([[:space:]"'"'"';|&)]|$)'      # characters that may follow a file name
hit=""
if [[ "$cmd" =~ (^|$b)(\.env(\.[A-Za-z0-9_-]+)?)$e ]]; then hit=${BASH_REMATCH[2]}
elif [[ "$cmd" =~ (^|$b)([A-Za-z0-9_.-]*\.(pem|key|p12|pfx)|id_rsa|id_ed25519|id_ecdsa)$e ]]; then hit=${BASH_REMATCH[2]}
elif [[ "$cmd" =~ (^|$b)(\.env[^[:space:]]*[*?]) ]]; then hit=${BASH_REMATCH[2]}
elif [[ "$cmd" =~ (^|$b)(secrets/) ]]; then hit=${BASH_REMATCH[2]}
elif [[ "$cmd" =~ (\.aws/credentials|credentials\.json|\.netrc|\.tfstate) ]]; then hit=${BASH_REMATCH[1]}
fi
if [ -n "$hit" ]; then
  echo "Blocked by guard-dangerous hook: the command touches a secret file ('$hit')." \
       "Agents never read secrets; use the documented environment variable names" \
       "instead, or ask a human." >&2
  exit 2
fi
exit 0
