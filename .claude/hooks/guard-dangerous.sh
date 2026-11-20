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
# Known false positive: patterns also match prose inside heredocs or messages; reword
# the prose, never weaken the list. Fails open if the payload cannot be parsed.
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

def segments(s):
    segs, cur, skip = [], [], False
    for operator, tok in tokens(s):
        if skip:
            skip = False; continue
        if operator and set(tok) <= set("<>&") and ("<" in tok or ">" in tok):
            skip = True; continue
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

def analyze(argv, depth):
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
[[ "$cmd" =~ git$s+commit$s(.*$s)?-n($s|$) ]] && block "a commit that skips the gate"
# The same shapes on the normalized copy, with flags anywhere after the subcommand.
w='[^;&|]'                               # stays inside one command segment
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

# scripts/cleanup.sh is human-only; agents may only inspect it.
if [[ "$cmd" == *cleanup.sh* ]]; then
  ok=1
  while IFS= read -r seg; do
    [[ "$seg" == *cleanup.sh* ]] || continue
    seg="${seg#"${seg%%[![:space:]]*}"}"
    [[ "$seg" =~ ^(bash$s+-n|sh$s+-n|shellcheck|cat|head|tail|grep|wc|ls|stat|git$s+(diff|log|show|status))$s ]] || ok=0
  done < <(printf '%s\n' "$cmd" | tr ';&|' '\n\n\n')
  [ "$ok" -eq 1 ] || block "running scripts/cleanup.sh (human only)"
fi

# Shell writes to human-gate.md (human only).
if [[ "$cmd" == *human-gate.md* ]] && [[ "$cmd" =~ ([>]|tee|sed$s+-i|perl$s+-i|mv$s|cp$s|rm$s|truncate|dd$s|install$s|ln$s) ]]; then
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
