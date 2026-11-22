#!/usr/bin/env bash
# PreToolUse hook - the ownership guard. Harness-neutral. Registered for the file tools
# (Claude Code Write|Edit|MultiEdit|NotebookEdit, Codex apply_patch|Edit|Write) and for
# the shell tool (Bash in both harnesses).
# 1. Territory: every path a file tool or an apply_patch text is about to create, change
#    or delete is checked against the write territories in docs/agents.md section 2 for
#    the calling agent; a path outside it is blocked (exit 2), naming the owner.
# 2. Deny paths (denied-action amendment, 2026-11-21): every write target, from a file
#    tool or from a shell command, is checked against the Write and Edit deny rules in
#    .claude/settings.json, read on every call, so the list is never kept twice.
#    A Write rule protects a path from every write, move and delete.
#    An Edit rule without a Write rule makes a path create-only: an existing file is
#    never overwritten, appended to or deleted, and a new file needs a territory row of
#    the caller; moving a file out stays allowed (documentation-engineer files the
#    inbox with mv).
#    Shell writes recognized: redirections (> >> >| &> <>), tee, cp, mv, install, ln,
#    rsync, sed -i, perl -i, dd of=, truncate, touch, rm, unlink, shred, and git mv, rm,
#    checkout and restore; also inside sh -c, bash -c, eval, command substitutions,
#    find -exec and xargs, and after cd or git -C.
#    Not recognized: files written by a program the command runs (python, a build tool,
#    patch, git apply) or through a path computed at run time; AGENTS.md hard rule 9
#    (a denied action is a stop) covers those by instruction.
# Caller identity: the payload field agent_type (sent by Claude Code and by Codex for
# subagents, probed 2026-11-19); without it, the SCHOLARCHAIN_ROLE environment variable
# the human set when launching a role session; without that, the orchestrator.
# Each check fails open with a warning when its source (docs/agents.md or
# .claude/settings.json) cannot be parsed; the other check still runs.
# Tests: .claude/hooks/test_guard_ownership.py. Owner: factory-engineer (constitutional).
set -uo pipefail

payload=$(cat)
printf '%s' "$payload" | SCHOLARCHAIN_ROLE="${SCHOLARCHAIN_ROLE:-}" python3 -c '
import glob, json, os, re, shlex, subprocess, sys

def say(msg):
    print("Blocked by guard-ownership hook: " + msg, file=sys.stderr)

STOP = (" A denied action is a stop (AGENTS.md, Hard rules): report BLOCKED-ON with this"
        " message verbatim and stop; never reach the same result through another tool"
        " (a shell redirect, tee, cp, mv, a script or another agent).")

try:
    d = json.load(sys.stdin)
except Exception:
    sys.exit(0)
ti = d.get("tool_input", {}) or {}
tool = str(d.get("tool_name") or "")
cwd = d.get("cwd") or os.getcwd()
try:
    root = subprocess.run(["git", "-C", cwd, "rev-parse", "--show-toplevel"],
                          capture_output=True, text=True, check=True).stdout.strip()
except Exception:
    sys.exit(0)
root = os.path.realpath(root)
cwd = os.path.realpath(cwd)
agent = d.get("agent_type") or os.environ.get("SCHOLARCHAIN_ROLE") or "orchestrator"

def glob_re(g):
    out, i = "", 0
    while i < len(g):
        if g.startswith("**/", i): out += "(?:.*/)?"; i += 3
        elif g.startswith("**", i): out += ".*"; i += 2
        elif g[i] == "*": out += "[^/]*"; i += 1
        elif g[i] == "?": out += "[^/]"; i += 1
        else: out += re.escape(g[i]); i += 1
    return re.compile(out + r"\Z")

# Territory rules from docs/agents.md section 2 (None when unparsable).
try:
    text = open(os.path.join(root, "docs/agents.md"), encoding="utf-8").read()
    block = re.search(r"```territory\n(.*?)```", text, re.S).group(1)
    rules = [l.split() for l in block.splitlines() if l.strip() and not l.startswith("#")]
    assert rules and all(len(r) == 3 for r in rules)
except Exception:
    rules = None
actors = sorted({a for a, _, _ in rules}) if rules else []

def grants(actor, rel):
    """Modes in which actor may write rel, after its own except rules."""
    excepted = any(a == actor and m == "except" and glob_re(g).match(rel)
                   for a, m, g in rules)
    modes = set()
    for a, m, g in rules:
        if a == actor and glob_re(g).match(rel):
            if m == "append" or (m in ("allow", "values") and not excepted):
                modes.add(m)
    return modes

def owners_of(rel):
    return [a for a in actors if grants(a, rel)] if rules else []

# Deny rules from .claude/settings.json (None when unparsable).
try:
    st = json.load(open(os.path.join(root, ".claude/settings.json"), encoding="utf-8"))
    pairs = [re.fullmatch(r"(Write|Edit)\((.+)\)", str(r).strip())
             for r in st.get("permissions", {}).get("deny", [])]
    wdeny = [m.group(2) for m in pairs if m and m.group(1) == "Write"]
    edeny = [m.group(2) for m in pairs if m and m.group(1) == "Edit"
             and m.group(2) not in wdeny]
except Exception:
    wdeny = edeny = None

# File-tool and patch targets: (path, kind) with kind in create, modify, delete.
targets = []
fp = ti.get("file_path") or ti.get("notebook_path")
if fp:
    full = os.path.join(cwd, fp)
    targets.append((full, "modify" if os.path.exists(full) else "create"))
raw = ti.get("command") or ti.get("cmd") or ti.get("patch") or ""
SHELLS = {"sh", "bash", "zsh", "dash", "ksh"}
if isinstance(raw, list):
    parts = [str(x) for x in raw]
    if (len(parts) >= 3 and os.path.basename(parts[0]) in SHELLS
            and re.fullmatch(r"-[a-zA-Z]*c[a-zA-Z]*", parts[1])):
        raw = parts[2]
    else:
        raw = shlex.join(parts)
raw = str(raw)
kinds = {"Add File": "create", "Update File": "modify", "Delete File": "delete",
         "Move to": "create"}
for m in re.finditer(r"^\*\*\* (Add File|Update File|Delete File|Move to): (.+)$",
                     raw, re.M):
    full = os.path.join(cwd, m.group(2).strip())
    k = kinds[m.group(1)]
    if k == "create" and os.path.exists(full):
        k = "modify"
    targets.append((full, k))

# 1. Territory check (file tools and patch texts only).
if targets and rules is None:
    print("guard-ownership: cannot parse the territory block in docs/agents.md;"
          " ownership is not enforced for this call", file=sys.stderr)
elif targets:
    for full, kind in targets:
        real = os.path.realpath(full)
        if real != root and not real.startswith(root + os.sep):
            continue                      # outside the repository: not governed here
        rel = os.path.relpath(real, root)
        owners = owners_of(rel)
        if "generated" in owners:
            say(f"{rel} is generated by .agents/render.sh; edit its source under .agents/"
                " (factory-engineer) and re-render.")
            sys.exit(2)
        if "human" in owners or "none" in owners:
            say(f"{rel} is written only by the human (or by no one); agents never touch it.")
            sys.exit(2)
        modes = grants(agent, rel) if agent in actors else set()
        if not modes:
            who = ", ".join(owners) if owners else "no owner in docs/agents.md (a matrix"\
                  " gap: the orchestrator escalates it to the human)"
            say(f"{agent} may not write {rel}; it belongs to {who}. Decline, name the owner"
                " in your report, and let the orchestrator route it.")
            sys.exit(2)
        if modes == {"append"} and kind != "create":
            say(f"{rel} is append-only for {agent}: write a new file, never edit or delete"
                " an existing one.")
            sys.exit(2)
        if modes == {"values"} and kind != "modify":
            say(f"{agent} only edits version values in {rel}; it never creates or deletes"
                " files (build-engineer owns the ledger structure).")
            sys.exit(2)

# 2. Shell write targets: (path, kind, tree) with kind in write, delete, move_out; tree
# marks targets whose directory contents are written, moved or deleted with them.
FILE_TOOLS = {"Write", "Edit", "MultiEdit", "NotebookEdit", "apply_patch"}
shell = bool(raw) and tool not in FILE_TOOLS and not (
    not tool and "*** Begin Patch" in raw)
WOPS = {">", ">>", ">|", "&>", "&>>", "<>", ">&"}
ROPS = {"<", "<<", "<<<", "<&"}
SUBOP = re.compile(r"&>>|&>|>>|>\||>&|<>|<<<|<<|<&|<\(|>\(|\|\||&&|;;|[;&|()<>`]")
TOK = re.compile(r"""
    (?P<sp>[ \t\r]+) | (?P<nl>\n) | (?P<op>[;&|()<>`]+) | (?P<cm>\#[^\n]*) |
    (?P<w>(?:\\. | "(?:\\.|[^"\\])*" | \x27[^\x27]*\x27 |
             \$\((?:[^()]|\([^()]*\))*\) | \$\{[^}]*\} | [^\s;&|()<>`"\x27\\])+) |
    (?P<bad>.)""", re.S | re.X)
WRAP = {"command", "exec", "env", "nohup", "time", "nice", "timeout", "stdbuf", "xargs",
        "builtin", "then", "do", "else", "elif", "if", "while", "until", "!", "{", "}",
        "sudo", "doas"}
GIT_VAL = {"-C", "-c", "--git-dir", "--work-tree", "--namespace", "--config-env"}
COPY_VAL = {"cp": "St", "mv": "St", "ln": "St", "install": "Stmog", "rsync": "efBTM"}
LONG_VAL = {"--target-directory", "--suffix", "--mode", "--owner", "--group", "--rsh",
            "--filter", "--exclude", "--include", "--exclude-from", "--include-from",
            "--files-from", "--temp-dir", "--backup-dir", "--compare-dest", "--copy-dest",
            "--link-dest", "--chmod", "--chown", "--partial-dir", "--log-file",
            "--password-file", "--size", "--reference", "--date", "--time"}

def presub(s, here):
    def var(name, value, t):
        return re.sub(r"\$(?:\{" + name + r"\}|" + name + r"\b)", lambda m: value, t)
    s = var("CLAUDE_PROJECT_DIR", root, s)
    s = var("PWD", here, s)
    s = var("HOME", os.path.expanduser("~"), s)
    s = re.sub(r"\$\(\s*pwd\s*\)|`\s*pwd\s*`", lambda m: here, s)
    s = re.sub(r"\$\(\s*git\s+rev-parse\s+--show-toplevel\s*\)"
               r"|`\s*git\s+rev-parse\s+--show-toplevel\s*`", lambda m: root, s)
    return s

def tokenize(s):
    s = re.sub(r"\\\r?\n", "", s)
    out, pos, pending, want_delim = [], 0, [], False
    while pos < len(s):
        m = TOK.match(s, pos)
        if m.lastgroup == "bad":
            raise ValueError("unbalanced quoting")
        pos, g, t = m.end(), m.lastgroup, m.group()
        if g in ("sp", "cm"):
            continue
        if g == "nl":
            out.append(("op", "\n"))
            for dl in pending:                     # skip each heredoc body
                while pos < len(s):
                    e = s.find("\n", pos)
                    line = s[pos:] if e < 0 else s[pos:e]
                    pos = len(s) if e < 0 else e + 1
                    if line.strip() == dl:
                        break
            pending = []
            continue
        if g == "op":
            for sub in SUBOP.findall(t):
                out.append(("op", sub))
                want_delim = want_delim or sub == "<<"
            continue
        if t.isdigit() and s[pos:pos + 1] in ("<", ">"):
            continue                               # a file descriptor number
        kept = []                                  # shlex must not split $( ) or ${ }
        t2 = re.sub(r"\$\((?:[^()]|\([^()]*\))*\)|\$\{[^}]*\}",
                    lambda m: kept.append(m.group()) or "\x00%d\x00" % (len(kept) - 1), t)
        words = shlex.split(t2)
        w = re.sub(r"\x00(\d+)\x00", lambda m: kept[int(m.group(1))],
                   words[0]) if words else ""
        if want_delim:
            pending.append(w[1:] if t.startswith("-") else w)
            want_delim = False
        out.append(("w", w, t))
    return out

def substitutions(t):
    inner = re.findall(r"\$\(((?:[^()]|\([^()]*\))*)\)", t) + re.findall(r"`([^`]*)`", t)
    return [x for x in inner if not x.startswith("(")]

def resolve(base, p):
    return os.path.normpath(os.path.join(base, os.path.expanduser(p)))

def push(out, base, p, kind, tree=False):
    if p == "":
        return
    out.append((resolve(base, p), kind, tree))
    m = re.match(r"\$\{?[A-Za-z_][A-Za-z0-9_]*\}?/(.*)", p)
    if m:                                      # an unresolved variable prefix
        out.append((resolve(root, m.group(1)), kind, tree))

def operands(args, valued=""):
    ops, i, end = [], 0, False
    while i < len(args):
        a = args[i]
        if end or a == "-" or not a.startswith("-"):
            ops.append(a)
        elif a == "--":
            end = True
        elif a.startswith("--"):
            if "=" not in a and a in LONG_VAL:
                i += 1
        else:
            for k, ch in enumerate(a[1:]):
                if ch in valued:
                    if k == len(a) - 2:
                        i += 1
                    break
        i += 1
    return ops

def opt_value(args, short, long):
    for i, a in enumerate(args):
        if a == "--":
            break
        if a.startswith(long + "="):
            return a[len(long) + 1:]
        if a == long:
            return args[i + 1] if i + 1 < len(args) else None
        if re.fullmatch(r"-[A-Za-z]*" + short + r".*", a) and not a.startswith("--"):
            rest = a[a.index(short, 1) + 1:]
            return rest or (args[i + 1] if i + 1 < len(args) else None)
    return None

def short_flag(args, ch):
    return any(a.startswith("-") and not a.startswith("--") and ch in a[1:] for a in args)

def analyze(argv, here, depth, out):
    while argv:
        a = argv[0]
        if a == "eval":
            run(" ".join(argv[1:]), here, depth + 1, out)
            return here
        if (a in WRAP or re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]*=.*", a)
                or re.fullmatch(r"-\S*|\d+[smhd]?", a)):
            argv = argv[1:]
            continue
        break
    if not argv:
        return here
    name, args = os.path.basename(argv[0]), argv[1:]

    def add(p, kind, tree=False, base=None):
        push(out, base or here, p, kind, tree)

    def copy_like(args, base, move, valued):
        ops = operands(args, valued)
        tdir = opt_value(args, "t", "--target-directory") if "t" in valued else None
        if name == "install" and (short_flag(args, "d") or "--directory" in args):
            for x in ops:
                add(x, "write", False, base)
            return
        if tdir is not None:
            dest, srcs, isdir = tdir, ops, True
        elif len(ops) >= 2:
            dest, srcs, isdir = ops[-1], ops[:-1], None
        elif name == "ln" and len(ops) == 1:
            dest, srcs, isdir = ".", ops, True
        else:
            return
        rd = resolve(base, dest)
        if isdir is None:
            isdir = ("-T" not in args and "--no-target-directory" not in args
                     and (os.path.isdir(rd) or dest.endswith("/")))
        if isdir:
            for s in srcs or ["*"]:
                n = os.path.basename(s.rstrip("/")) or s
                out.append((os.path.join(rd, n), "write", True))
            if name == "rsync" or any(s.endswith("/") for s in srcs):
                out.append((rd, "write", True))
        else:
            out.append((rd, "write", True))
        if move:
            for s in srcs:
                add(s, "move_out", True, base)

    if name in ("cd", "pushd"):
        ops = [x for x in args if not x.startswith("-")]
        return resolve(here, ops[0]) if ops else os.path.expanduser("~")
    if name in SHELLS:
        for j, a in enumerate(args):
            if re.fullmatch(r"-[a-zA-Z]*c[a-zA-Z]*", a) and j + 1 < len(args):
                run(args[j + 1], here, depth + 1, out)
                break
    elif name == "find":
        i = 0
        while i < len(args):
            if args[i] in ("-exec", "-execdir", "-ok", "-okdir"):
                j = i + 1
                while j < len(args) and args[j] not in (";", "+"):
                    j += 1
                analyze(args[i + 1:j], here, depth + 1, out)
                i = j
            i += 1
    elif name == "git":
        i, base = 0, here
        while i < len(args) and args[i].startswith("-"):
            if args[i] == "-C" and i + 1 < len(args):
                base = resolve(base, args[i + 1])
            i += 2 if args[i] in GIT_VAL else 1
        sub, rest = (args[i], args[i + 1:]) if i < len(args) else ("", [])
        if sub == "mv":
            copy_like(rest, base, True, "")
        elif sub == "rm" and "--cached" not in rest:
            for x in operands(rest):
                add(x, "delete", True, base)
        elif sub in ("checkout", "restore"):
            staged = "--staged" in rest or short_flag(rest, "S")
            worktree = "--worktree" in rest or short_flag(rest, "W")
            if not (sub == "restore" and staged and not worktree):
                if "--" in rest:
                    paths = rest[rest.index("--") + 1:]
                else:
                    paths = operands(rest, "bBs")
                for x in paths:
                    add(x, "write", True, base)
    elif name == "tee":
        for x in operands(args):
            add(x, "write")
    elif name in COPY_VAL:
        copy_like(args, here, name == "mv", COPY_VAL[name])
    elif name in ("sed", "gsed"):
        inplace, script, files, i = False, False, [], 0
        while i < len(args):
            a = args[i]
            if a == "--in-place" or a.startswith("--in-place="):
                inplace = True
            elif a in ("--expression", "--file"):
                script = True; i += 1
            elif a.startswith(("--expression=", "--file=")):
                script = True
            elif a.startswith("-") and len(a) > 1 and not a.startswith("--"):
                for k, ch in enumerate(a[1:]):
                    if ch == "i":
                        inplace = True; break
                    if ch in "efl":
                        script = script or ch in "ef"
                        if k == len(a) - 2:
                            i += 1
                        break
            elif not a.startswith("--"):
                files.append(a)
            i += 1
        if inplace:
            for x in (files if script else files[1:]):
                add(x, "write")
    elif name == "perl":
        inplace, code, files, i = False, False, [], 0
        while i < len(args):
            a = args[i]
            if a == "--":
                files += args[i + 1:]; break
            if a.startswith("-") and len(a) > 1:
                for k, ch in enumerate(a[1:]):
                    if ch == "i":
                        inplace = True; break
                    if ch in "eE":
                        code = True
                        if k == len(a) - 2:
                            i += 1
                        break
                    if ch in "IMmlx0C":
                        break
            else:
                files.append(a)
            i += 1
        if inplace:
            for x in (files if code else files[1:]):
                add(x, "write")
    elif name == "dd":
        for a in args:
            if a.startswith("of="):
                add(a[3:], "write")
    elif name in ("truncate", "touch"):
        for x in operands(args, "srtdA"):
            add(x, "write")
    elif name in ("rm", "unlink", "shred", "srm"):
        for x in operands(args, "n" if name == "shred" else ""):
            add(x, "delete", True)
    return here

def run(s, here, depth, out):
    if depth > 4:
        return here
    argv, pending = [], None
    for tok in tokenize(s):
        if tok[0] == "op":
            o = tok[1]
            if o in WOPS or o in ROPS:
                pending = o
                continue
            pending = None
            if argv:
                here = analyze(argv, here, depth, out)
            argv = []
            continue
        _, w, t = tok
        for inner in substitutions(t):
            run(inner, here, depth + 1, out)
        if pending:
            p, pending = pending, None
            if p in WOPS and not (p == ">&" and re.fullmatch(r"\d+|-", w)):
                push(out, here, w, "write")
            continue
        argv.append(w)
    if argv:
        here = analyze(argv, here, depth, out)
    return here

shell_targets = []
if shell:
    cmd = presub(raw, cwd)
    try:
        run(cmd, cwd, 0, shell_targets)
    except (ValueError, RecursionError):
        # Unparsable quoting: every path-like word of a write-shaped command is a target.
        if re.search(r">|\b(tee|cp|mv|install|ln|rsync|sed|perl|dd|truncate|touch|rm|"
                     r"unlink|shred|git)\b", cmd):
            for w in re.findall(r"[^\s\x27\"<>|;&()`]+", cmd):
                shell_targets.append((resolve(cwd, w), "write", False))

# 3. Deny-path check (file tools and shell writes).
deny_targets = [(f, "write" if k != "delete" else "delete", False) for f, k in targets]
deny_targets += shell_targets
if deny_targets and wdeny is None:
    print("guard-ownership: cannot parse .claude/settings.json; its Write and Edit deny"
          " paths are not enforced for this call", file=sys.stderr)
    sys.exit(0)

def pmatch(p, rel):
    p = p[2:] if p.startswith("./") else p
    if p.startswith(("//", "~")):
        return False                           # absolute rules: outside the repository
    return bool(glob_re(p.lstrip("/")).match(rel))

found = {}
def existing(p):
    if p not in found:
        g = os.path.join(root, (p[2:] if p.startswith("./") else p).lstrip("/"))
        try:
            found[p] = [os.path.realpath(x)
                        for x in glob.glob(g, recursive=True, include_hidden=True)]
        except Exception:
            found[p] = []
    return found[p]

def under(x, top):
    return x == top or x.startswith(top.rstrip(os.sep) + os.sep)

ADDENDUM = (" To add to or correct a report, write a new file"
            " <UTC timestamp>-<role>-<task id>-addendum.md that names the original"
            " (AGENTS.md, Reports).")

def deny_check(full, kind, tree):
    if any(c in full for c in "*?["):
        for x in glob.glob(full):
            msg = deny_check(x, kind, tree)
            if msg:
                return msg
    real = os.path.realpath(full)
    if real != root and not real.startswith(root + os.sep):
        return None                            # outside the repository: not governed here
    rel = os.path.relpath(real, root)
    exists = os.path.lexists(real)
    isdir = tree and os.path.isdir(real)
    if kind == "write":
        kind = "modify" if exists else "create"
    hint = ADDENDUM if rel.startswith("docs/agent-runs/inbox/") else ""
    for p in wdeny:
        if pmatch(p, rel):
            return (f"{rel} is protected by the deny rule Write({p}) in"
                    " .claude/settings.json: no agent creates, changes, moves or deletes"
                    " it, through any tool.")
        hit = next((x for x in existing(p) if under(x, real)), None) if isdir else None
        if hit:
            return (f"{rel} holds {os.path.relpath(hit, root)}, which the deny rule"
                    f" Write({p}) in .claude/settings.json protects from every write, move"
                    " and delete.")
    for p in edeny:
        if pmatch(p, rel):
            if exists and kind in ("modify", "delete"):
                return (f"{rel} already exists, and the deny rule Edit({p}) in"
                        " .claude/settings.json makes it create-only: never overwrite,"
                        " append to or delete it." + hint)
            # A run-time substitution in the name may stand for any text.
            names = {rel} | {re.sub(r"\$\((?:[^()]|\([^()]*\))*\)", v, rel)
                             for v in ("", "Z")}
            if (kind == "create" and rules is not None
                    and not any(grants(agent, n) for n in names)):
                who = ", ".join(owners_of(rel)) or "no role"
                return (f"{agent} may not create {rel}: the deny rule Edit({p}) makes it"
                        f" create-only, and only its territory owner ({who}) creates it.")
        if isdir and kind != "move_out":
            hit = next((x for x in existing(p)
                        if under(x, real) and os.path.isfile(x)), None)
            if hit:
                return (f"{rel} holds the existing file {os.path.relpath(hit, root)}, which"
                        f" the deny rule Edit({p}) in .claude/settings.json makes"
                        " create-only." + ADDENDUM)
    return None

for full, kind, tree in deny_targets:
    msg = deny_check(full, kind, tree)
    if msg:
        say(msg + STOP)
        sys.exit(2)
sys.exit(0)
'
