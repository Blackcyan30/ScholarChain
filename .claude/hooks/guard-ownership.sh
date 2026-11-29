#!/usr/bin/env bash
# PreToolUse hook - the ownership guard. Harness-neutral. Registered for the file tools
# (Claude Code Write|Edit|MultiEdit|NotebookEdit, Codex apply_patch|Edit|Write) and for
# the shell tool (Bash in both harnesses).
# 1. Territory: every path a file tool or an apply_patch text is about to create, change
#    or delete is checked against the write territories in docs/agents.md section 2 for
#    the calling agent; a path outside it is blocked (exit 2), naming the owner.
#    The root target/ scratch territory also applies to explicit shell writes below.
# 2. Deny paths (denied-action amendment, 2026-11-21): every write target, from a file
#    tool or from a shell command, is checked against the Write and Edit deny rules in
#    .claude/settings.json, read on every call, so the list is never kept twice.
#    A Write rule protects a path from every write, move and delete.
#    An Edit rule without a Write rule makes a path create-only: an existing file is
#    never overwritten, appended to or deleted, and a new file needs a territory row of
#    the caller; moving a file out stays allowed.
#    Append-only paths (repair P04-F1-R1): a path inside the area of a territory append
#    row (the inbox, releases/, experiments/*/raw/, load-tests/*/raw/) that no actor may
#    allow-write is create-only from the territory block alone: an existing file is
#    never overwritten, appended to, moved or deleted, except that documentation-engineer
#    moves inbox files out at milestones, and a new file needs a row of the caller.
#    Shell writes recognized: redirections (> >> >| &> <>), tee, cp, mv, install, ln,
#    rsync, sed -i, perl -i, dd of=, truncate, touch, rm, unlink, shred, and git mv, rm,
#    checkout and restore; also inside sh -c, bash -c, eval, command substitutions,
#    find -exec and xargs, and after cd or git -C.
#    Not recognized: files written by a program the command runs (python, a build tool,
#    patch, git apply) or through a path computed at run time; AGENTS.md hard rule 9
#    (a denied action is a stop) covers those by instruction.
# 3. Git (two-track amendment, 2026-11-22; repair P04-F1-R1): git push is blocked for
#    every caller. In this repository and its worktrees git add, commit, merge,
#    cherry-pick, revert, am, pull and rebase are blocked for every caller but the
#    orchestrator; rebase, commit --amend, pull and cherry-pick always; commit-making
#    commands outside the worktree the session started in (CLAUDE_PROJECT_DIR, else the
#    payload cwd) or off its own track-1 or track-2 branch; and a merge of anything but
#    main. Aliases (git -c alias.x=..., repository config) are resolved. It fails closed:
#    an unresolvable directory, GIT_DIR or --git-dir redirection, a computed subcommand,
#    a shell alias, xargs or unparsable quoting is blocked. Single-quoted text is data.
#    Git run by a script or program is not recognized (instruction-only).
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
GIT_HISTORY = {"add", "commit", "merge", "cherry-pick", "revert", "am", "pull", "rebase",
               "push", "commit-tree", "update-ref", "fast-import", "replace",
               "filter-branch", "checkout", "switch", "branch", "symbolic-ref", "fetch",
               "worktree"}
GIT_ENV = {"GIT_DIR", "GIT_WORK_TREE", "GIT_COMMON_DIR", "GIT_INDEX_FILE",
           "GIT_OBJECT_DIRECTORY", "GIT_NAMESPACE"}
git_ops = []                                   # one dict per git invocation
git_env = []                                   # GIT_* set by a separate assignment

def git_env_name(e):
    return e in GIT_ENV or e.startswith("GIT_CONFIG")

def unknown_op(here):
    return {"sub": None, "rest": [], "base": here, "cvals": [], "redirect": False,
            "xargs": False}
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
    """Command substitutions bash runs: unquoted or double-quoted, never single-quoted."""
    out, i, q = [], 0, None
    while i < len(t):
        c = t[i]
        if q == "\x27":
            q = None if c == "\x27" else q
            i += 1
            continue
        if c == "\\":
            i += 2
            continue
        if c == "\x27" and q is None:
            q = c
        elif c == "\"":
            q = None if q == c else c
        elif t.startswith("$(", i) and not t.startswith("$((", i):
            depth, j = 1, i + 2
            while j < len(t) and depth:
                depth += {"(": 1, ")": -1}.get(t[j], 0)
                j += 1
            out.append(t[i + 2:j - 1])
            i = j
            continue
        elif c == "`":
            j = t.find("`", i + 1)
            if j < 0:
                break
            out.append(t[i + 1:j])
            i = j + 1
            continue
        i += 1
    return out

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
    envs, via_xargs = [], False
    while argv:
        a = argv[0]
        if a == "eval":
            run(" ".join(argv[1:]), here, depth + 1, out)
            return here
        if (a in WRAP or re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]*=.*", a)
                or re.fullmatch(r"-\S*|\d+[smhd]?", a)):
            if a == "xargs":
                via_xargs = True
            elif re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]*=.*", a):
                envs.append(a.split("=", 1)[0])
            argv = argv[1:]
            continue
        break
    if not argv:
        git_env.extend(e for e in envs if git_env_name(e))   # X=1 alone: shell state
        return here
    if re.search(r"[$`]", argv[0]):
        git_ops.append(unknown_op(here))       # a command word from an expansion
        return here
    name, args = os.path.basename(argv[0]), argv[1:]
    if name in ("export", "declare", "typeset", "readonly", "local"):
        git_env.extend(a.split("=", 1)[0] for a in args
                       if git_env_name(a.split("=", 1)[0]))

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
        i, base, cvals = 0, here, []
        redirect = any(git_env_name(e) for e in envs)
        while i < len(args) and args[i].startswith("-"):
            if args[i] == "-C" and i + 1 < len(args):
                base = resolve(base, args[i + 1])
            elif args[i] == "-c" and i + 1 < len(args):
                cvals.append(args[i + 1])
            elif args[i].split("=")[0] in ("--git-dir", "--work-tree", "--namespace",
                                           "--config-env"):
                redirect = True
            i += 2 if args[i] in GIT_VAL else 1
        sub, rest = (args[i], args[i + 1:]) if i < len(args) else ("", [])
        git_ops.append({"sub": sub, "rest": rest, "base": base, "cvals": cvals,
                        "redirect": redirect, "xargs": via_xargs})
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
start = cwd
if isinstance(ti.get("workdir"), str) and ti.get("workdir"):
    start = os.path.realpath(os.path.join(cwd, os.path.expanduser(ti["workdir"])))
if shell:
    cmd = presub(raw, start)
    try:
        run(cmd, start, 0, shell_targets)
    except (ValueError, RecursionError):
        # Unparsable quoting: every path-like word of a write-shaped command is a target.
        if re.search(r">|\b(tee|cp|mv|install|ln|rsync|sed|perl|dd|truncate|touch|rm|"
                     r"unlink|shred|git)\b", cmd):
            for w in re.findall(r"[^\s\x27\"<>|;&()`]+", cmd):
                shell_targets.append((resolve(start, w), "write", False))
        if re.search(r"\bgit\b|\$", cmd):    # cannot tell which git command: unknown
            git_ops.append(unknown_op(start))

# Git check (two-track amendment, 2026-11-22; repair P04-F1-R1). See header item 3.
def git_out(base, *a):
    try:
        out = subprocess.run(["git", "-C", base] + list(a), capture_output=True,
                             text=True, check=True).stdout.strip()
        return out or None
    except Exception:
        return None

TRACKS = ("track-1", "track-2")
# Every git subcommand the hook knows, sorted by what it can write (repair P04-F1-R4).
# A subcommand outside these sets is blocked in this repository, so a missed built-in
# fails closed instead of open.
GIT_READ = {"status", "diff", "log", "show", "blame", "annotate", "ls-files", "ls-tree",
            "ls-remote", "rev-parse", "rev-list", "grep", "describe", "shortlog",
            "cat-file", "for-each-ref", "merge-base", "show-ref", "show-branch", "cherry",
            "check-ignore", "check-attr", "check-ref-format", "check-mailmap", "name-rev",
            "count-objects", "var", "whatchanged", "range-diff", "diff-files",
            "diff-index", "diff-tree", "patch-id", "verify-commit", "verify-tag",
            "interpret-trailers", "column", "get-tar-commit-id", "help", "version",
            "difftool", "init", "clone", ""}
# Writes the worktree, the index, objects, tags, notes or the stash, never a branch:
# allowed only in the worktree the session started in.
GIT_LOCAL = {"mv", "rm", "restore", "apply", "clean", "update-index", "hash-object",
             "mergetool", "rerere", "sparse-checkout", "stash", "format-patch",
             "archive", "bundle", "notes", "tag", "gc", "fsck", "maintenance", "reflog",
             "bisect", "submodule", "read-tree", "write-tree", "checkout-index", "mktree",
             "mktag", "prune", "repack", "pack-refs", "merge-file", "merge-tree",
             "checkout", "switch", "reset"}
GIT_KNOWN = GIT_READ | GIT_LOCAL | GIT_HISTORY | {"config", "remote", "stage"}
# Long options of the subcommands checked below: git accepts any unique prefix, so a
# prefix is read as the full option before any check.
LONG = {
    "checkout": ["--ignore-other-worktrees", "--orphan", "--force", "--detach", "--track",
                 "--no-track", "--merge", "--conflict", "--patch", "--quiet",
                 "--progress", "--no-progress", "--overlay", "--no-overlay", "--ours",
                 "--theirs", "--recurse-submodules", "--no-recurse-submodules",
                 "--guess", "--no-guess", "--pathspec-from-file", "--pathspec-file-nul",
                 "--ignore-skip-worktree-bits"],
    "switch": ["--create", "--force-create", "--orphan", "--ignore-other-worktrees",
               "--detach", "--guess", "--no-guess", "--force", "--discard-changes",
               "--merge", "--conflict", "--quiet", "--progress", "--no-progress",
               "--track", "--no-track", "--recurse-submodules",
               "--no-recurse-submodules"],
    "branch": ["--force", "--move", "--copy", "--delete", "--create-reflog",
               "--set-upstream-to", "--unset-upstream", "--track", "--no-track",
               "--list", "--show-current", "--all", "--remotes", "--verbose", "--quiet",
               "--abbrev", "--no-abbrev", "--column", "--no-column", "--sort",
               "--merged", "--no-merged", "--contains", "--no-contains", "--points-at",
               "--format", "--color", "--no-color", "--ignore-case",
               "--edit-description", "--recurse-submodules", "--omit-empty"],
    "fetch": ["--update-head-ok", "--refmap", "--all", "--append", "--atomic", "--depth",
              "--deepen", "--shallow-since", "--shallow-exclude", "--unshallow",
              "--update-shallow", "--negotiation-tip", "--negotiate-only", "--dry-run",
              "--porcelain", "--write-fetch-head", "--no-write-fetch-head", "--force",
              "--keep", "--multiple", "--auto-maintenance", "--no-auto-maintenance",
              "--auto-gc", "--no-auto-gc", "--write-commit-graph",
              "--no-write-commit-graph", "--prefetch", "--prune", "--no-prune",
              "--prune-tags", "--no-tags", "--tags", "--refetch",
              "--recurse-submodules", "--no-recurse-submodules", "--jobs",
              "--set-upstream", "--submodule-prefix", "--upload-pack", "--quiet",
              "--verbose", "--progress", "--server-option", "--show-forced-updates",
              "--no-show-forced-updates", "--ipv4", "--ipv6", "--filter"],
    "reset": ["--soft", "--mixed", "--hard", "--merge", "--keep", "--quiet", "--no-quiet",
              "--recurse-submodules", "--no-recurse-submodules", "--patch",
              "--intent-to-add", "--pathspec-from-file", "--pathspec-file-nul",
              "--refresh", "--no-refresh"],
    "symbolic-ref": ["--delete", "--quiet", "--short", "--recurse", "--no-recurse"],
    "update-ref": ["--stdin", "--no-deref", "--create-reflog", "--batch-updates"],
    "config": ["--add", "--replace-all", "--unset", "--unset-all", "--rename-section",
               "--remove-section", "--edit", "--get", "--get-all", "--get-regexp",
               "--get-urlmatch", "--list", "--global", "--system", "--local",
               "--worktree", "--file", "--blob", "--type", "--bool", "--int", "--null",
               "--name-only", "--show-origin", "--show-scope", "--default",
               "--includes", "--no-includes", "--fixed-value", "--comment"],
    "merge": ["--abort", "--continue", "--quit", "--no-edit", "--edit", "--no-ff", "--ff",
              "--ff-only", "--message", "--file", "--strategy", "--strategy-option",
              "--into-name", "--cleanup", "--quiet", "--verbose", "--stat", "--no-stat",
              "--log", "--no-log", "--squash", "--no-squash", "--commit", "--no-commit",
              "--signoff", "--no-signoff", "--autostash", "--no-autostash"],
}
CONFIG_WRITE = {"--add", "--replace-all", "--unset", "--unset-all", "--rename-section",
                "--remove-section", "--edit"}
GIT_RULE = (" (AGENTS.md, hard rule 8 and Two-track mode; docs/agents.md section 4,"
            " two-track amendment).")

def git_block(msg):
    say(msg + GIT_RULE + STOP)
    sys.exit(2)

def git_dir_of(base):
    """(nearest existing directory, common dir, top level), None if unresolvable."""
    if re.search(r"[$`]", base):
        return None
    p = base
    while p and not os.path.isdir(p):
        p = os.path.dirname(p)
    common = git_out(p, "rev-parse", "--path-format=absolute", "--git-common-dir")
    top = git_out(p, "rev-parse", "--show-toplevel")
    return (p, os.path.realpath(common) if common else None,
            os.path.realpath(top) if top else None)

def effective(op):
    """The git subcommand that really runs, after aliases; None when unknowable."""
    sub, rest = op["sub"], list(op["rest"])
    if sub is None or op["xargs"]:
        return None, rest
    for _ in range(5):
        if sub in GIT_KNOWN:
            return ("add" if sub == "stage" else sub), rest
        if re.search(r"[$`]", sub) or sub.startswith("-"):
            return None, rest
        key = "alias." + sub.lower()
        inline = [v.split("=", 1)[1] for v in op["cvals"]
                  if "=" in v and v.split("=", 1)[0].lower() == key]
        d = git_dir_of(op["base"])
        if inline:
            alias = inline[-1]
        elif d is None:
            return None, rest
        else:
            alias = git_out(d[0], "config", "--get", key)
        if not alias:
            return sub, rest                   # not an alias: checked as unknown below
        if alias.startswith("!") or not alias.split():
            return None, rest
        words = alias.split()
        sub, rest = words[0], words[1:] + rest
    return None, rest

def normalize(sub, rest):
    opts = LONG.get(sub)
    if not opts:
        return rest
    out, done = [], False
    for a in rest:
        if done or a == "--" or not a.startswith("--"):
            done = done or a == "--"
            out.append(a)
            continue
        name, eq, val = a.partition("=")
        if name not in opts:
            cands = [o for o in opts if o.startswith(name)]
            if len(cands) == 1:
                name = cands[0]
        out.append(name + eq + val)
    return out

home_common = git_out(root, "rev-parse", "--path-format=absolute", "--git-common-dir")
home_common = os.path.realpath(home_common) if home_common else None
pdir = os.environ.get("CLAUDE_PROJECT_DIR") or ""
home_top = git_out(pdir, "rev-parse", "--show-toplevel") if os.path.isdir(pdir) else None
home_top = os.path.realpath(home_top or root)
# The session own track branch comes from its worktree path, never from the live HEAD
# (repair P04-F1-R2): ~/dev/ScholarChain-t1 is track-1, ~/dev/ScholarChain-t2 is
# track-2, and any other worktree (the main folder) has none, so it never commits.
TRACK_DIRS = (("-t1", "track-1"), ("-t2", "track-2"))
home_track = next((b for s, b in TRACK_DIRS if home_top.endswith(s)), None)
BRANCHES = {"main", "master"} | set(TRACKS)
NEVER = {"fast-import", "replace", "filter-branch"}
BRANCH_WRITE = {"-f", "--force", "-m", "-M", "--move", "-c", "-C", "--copy", "-d", "-D",
                "--delete"}
VALUED = {"-m", "-F", "-s", "-X", "-b", "-B", "-c", "-C", "--orphan", "--create",
          "--force-create", "--strategy", "--strategy-option", "--file", "--message",
          "--into-name", "--cleanup"}

def opt_values(rest, opts):
    vals = []
    for i, a in enumerate(rest):
        if a == "--":
            break
        for o in opts:
            if a == o and i + 1 < len(rest):
                vals.append(rest[i + 1])
            elif o.startswith("--") and a.startswith(o + "="):
                vals.append(a[len(o) + 1:])
            elif not o.startswith("--") and a.startswith(o) and len(a) > len(o):
                vals.append(a[len(o):])
    return vals

def foreign(ref):
    name = ref.lstrip("+")
    name = name[len("refs/heads/"):] if name.startswith("refs/heads/") else name
    return name in BRANCHES and name != home_track

def short_has(rest, ch):
    return any(a.startswith("-") and not a.startswith("--") and ch in a[1:] for a in rest)

def positionals(rest):
    pos, i = [], 0
    while i < len(rest):
        if rest[i] == "--":
            break
        if rest[i] in VALUED:
            i += 2
            continue
        if not rest[i].startswith("-"):
            pos.append(rest[i])
        i += 1
    return pos

for op in git_ops:
    sub, rest = effective(op)
    d = git_dir_of(op["base"])
    if sub == "push":
        git_block("agents never push; only the human pushes")
    if op["redirect"] or git_env:
        git_block("git run with GIT_DIR, --git-dir, --config-env or a GIT_CONFIG*"
                  " variable cannot be checked; run plain git in your own worktree")
    if d is not None and d[1] is not None and d[1] != home_common:
        continue                               # another repository: not governed here
    if sub is None:
        git_block("this command cannot be checked (a command word from a variable or"
                  " substitution, a shell alias, xargs or unparsable quoting); run the plain"
                  " command in your own worktree")
    rest = normalize(sub, rest)
    pos = positionals(rest)
    if sub in GIT_READ:
        continue
    if sub not in GIT_KNOWN:
        git_block(f"git {sub} is not a subcommand this hook knows, so it cannot be"
                  " checked; use a common one (docs/agents.md section 4)")
    if sub == "config":
        if (any(a.partition("=")[0] in CONFIG_WRITE or a == "-e" for a in rest)
                or pos[:1] in (["set"], ["unset"], ["rename-section"],
                               ["remove-section"], ["edit"])
                or (len(pos) >= 2 and pos[0] not in ("get", "list"))):
            git_block("agents only read git config; a config write could change what"
                      " later git commands do")
        continue
    if sub == "remote":
        if pos and pos[0] not in ("show", "get-url"):
            git_block("agents only read git remotes (git remote, -v, show, get-url)")
        continue
    if sub == "fetch":
        if ("--update-head-ok" in rest or short_has(rest, "u")
                or any(a.partition("=")[0] == "--refmap" for a in rest)
                or any(v.lower().startswith("remote.") for v in op["cvals"])
                or any(foreign(p.rsplit(":", 1)[1]) for p in pos if ":" in p)):
            git_block("git fetch never writes main, master or another track branch (no"
                      " --update-head-ok, --refmap, refspec or remote config into them)")
        continue
    if sub == "worktree":
        if pos[:1] != ["list"]:
            git_block("only the human adds, moves or removes worktrees; agents run git"
                      " worktree list only")
        continue
    if sub == "branch":
        if any(a.partition("=")[0] in BRANCH_WRITE
               or (a.startswith("-") and not a.startswith("--")
                   and set(a[1:]) & set("fmMcCdD")) for a in rest):
            git_block("agents never force, move, copy or delete a branch")
        continue
    if sub == "symbolic-ref":
        if len(pos) >= 2 or "-d" in rest or "--delete" in rest:
            git_block("agents never repoint HEAD with git symbolic-ref")
        continue
    if sub in NEVER:
        git_block(f"agents never run git {sub} (it rewrites history or refs)")
    if d is None or d[1] is None or d[2] != home_top:
        where = (d[2] or d[0]) if d else op["base"]
        git_block(f"git {sub} runs only in the worktree the session started in"
                  f" ({home_top}), not in {where}")
    if sub in ("checkout", "switch"):
        made = opt_values(rest, ("-b", "-B", "-c", "-C", "--orphan", "--create",
                                 "--force-create"))
        target = made + (pos[:1] if "--" not in rest and not made else [])
        if "--ignore-other-worktrees" in rest or any(foreign(t) for t in target):
            git_block(f"never create, reset or switch to main, master or another track"
                      f" branch, and never use --ignore-other-worktrees (git {sub})")
        continue
    if sub == "reset":
        if pos and pos[:1] != ["HEAD"]:
            git_block("git reset only unstages (git reset, git reset -- <paths>, git reset"
                      " HEAD -- <paths>); it never moves a branch")
        continue
    if sub == "stash" and pos[:1] == ["branch"]:
        git_block("agents never create a branch with git stash branch")
    if sub == "reflog" and pos[:1] in (["delete"], ["expire"], ["drop"]):
        git_block("agents never delete reflog entries")
    if sub in GIT_LOCAL:
        continue
    # What is left makes commits or moves the own branch: add, commit, merge,
    # cherry-pick, revert, am, pull, rebase, commit-tree and update-ref.
    if agent != "orchestrator":
        git_block(f"{agent} may not run git {sub}: only the track orchestrator stages and"
                  " commits")
    if sub == "rebase" or (sub == "commit" and any(
            len(a) >= 4 and "--amend".startswith(a.split("=")[0]) for a in rest)):
        git_block("agents never rewrite history (rebase, commit --amend); make a new"
                  " commit")
    if sub in ("pull", "cherry-pick"):
        git_block(f"the orchestrator never runs git {sub}; it merges only main into its"
                  " own track branch")
    branch = git_out(d[0], "symbolic-ref", "--short", "-q", "HEAD")
    if home_track is None or branch != home_track:
        on = branch or "a detached HEAD"
        own = home_track or "no track branch"
        git_block(f"agents stage and commit only on their own track branch, in the"
                  f" worktree the session started in ({home_top}, {own}); it is on {on};"
                  " main changes only through the human")
    if sub == "update-ref" and ("--stdin" in rest or not pos
                                or pos[0] not in ("HEAD", "refs/heads/" + home_track)):
        git_block(f"git update-ref may move only the session own branch ({home_track})")
    if sub == "merge":
        ctrl = any(x in ("--abort", "--continue", "--quit") for x in rest)
        if not (pos == ["main"] or (ctrl and not pos)):
            git_block("the orchestrator merges only main into its own track branch (git"
                      " merge main, or git merge --abort, --continue or --quit)")

# 3. Deny-path check (file tools and shell writes).
deny_targets = [(f, "write" if k != "delete" else "delete", False) for f, k in targets]
deny_targets += shell_targets
if deny_targets and wdeny is None:
    print("guard-ownership: cannot parse .claude/settings.json; its Write and Edit deny"
          " paths are not enforced for this call", file=sys.stderr)
    wdeny, edeny = [], []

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

AREAS = sorted({os.path.dirname(g) + "/**" for a, m, g in rules if m == "append"}) \
    if rules else []
INBOX_DIR = "docs/agent-runs/inbox/"

def append_only(rel):
    """Inside an append row area, and no actor may allow-write or value-edit it."""
    if not any(glob_re(g).match(rel) for g in AREAS):
        return False
    modes = set()
    for a in actors:
        modes |= grants(a, rel)
    return not (modes & {"allow", "values"})

def append_check(rel, real, kind, exists, isdir, hint):
    if isdir:
        files = [x for g in AREAS for x in existing(g)
                 if os.path.isfile(x) and under(x, real)
                 and append_only(os.path.relpath(x, root))]
        if not files:
            return None
        rels = [os.path.relpath(x, root) for x in files]
        if (kind == "move_out" and agent == "documentation-engineer"
                and all(r.startswith(INBOX_DIR) for r in rels)):
            return None
        return (f"{rel} holds the append-only file {rels[0]} (docs/agents.md section 2):"
                " never overwrite, move or delete it." + hint)
    if not append_only(rel):
        return None
    if exists:
        if (kind == "move_out" and agent == "documentation-engineer"
                and rel.startswith(INBOX_DIR)):
            return None
        return (f"{rel} already exists and is append-only (docs/agents.md section 2):"
                " never overwrite, append to, move or delete it; only"
                " documentation-engineer moves inbox files out." + hint)
    names = {rel} | {re.sub(r"\$\((?:[^()]|\([^()]*\))*\)", v, rel) for v in ("", "Z")}
    if kind == "create" and not any(grants(agent, n) for n in names):
        who = ", ".join(owners_of(rel)) or "no role"
        return (f"{agent} may not create {rel}: it is append-only, and only its territory"
                f" owner ({who}) creates it." + hint)
    return None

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
    if rules is not None:
        if rel == "target" or rel.startswith("target/"):
            # The root directory follows the same row as its contents.
            scratch = rel if rel != "target" else "target/.scratch"
            if "allow" not in grants(agent, scratch):
                who = ", ".join(owners_of(scratch)) or "no role"
                return f"{agent} may not write {rel}; root target/ scratch belongs to {who}."
        return append_check(rel, real, kind, exists, isdir, hint)
    return None

for full, kind, tree in deny_targets:
    msg = deny_check(full, kind, tree)
    if msg:
        say(msg + STOP)
        sys.exit(2)
sys.exit(0)
'
