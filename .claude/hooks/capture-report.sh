#!/usr/bin/env bash
# SubagentStop hook - report capture. Harness-neutral: registered by .claude/settings.json
# and .codex/hooks.json.
# Saves the final message of a role subagent (agent_type names a file in .agents/roles/)
# verbatim to docs/agent-runs/inbox/<UTC time>-<agent>-<agent id>.md, so the
# orchestrator never re-types a report; documentation-engineer files it into the phase
# folder (docs/agents.md section 1, list E; docs/agent-runs/README.md).
# Message source: the payload field last_assistant_message; else the last assistant text
# in agent_transcript_path (Claude Code JSONL). A later stop of the same agent (after a
# blocked stop) overwrites its file, so the file always holds the final report.
# Payload fields read: agent_type, agent_id, last_assistant_message,
# agent_transcript_path, cwd. Claude Code 2.1.323 documents agent_id, agent_type and
# agent_transcript_path for SubagentStop; last_assistant_message and every Codex field
# are [PROPOSED - verify against harness docs] until the post-ratification probe.
# Never blocks and never prints to stdout (Codex rejects plain-text stdout on stop
# events): every outcome exits 0, a failure only warns on stderr.
# Owner: factory-engineer (constitutional).
set -uo pipefail

payload=$(cat)
printf '%s' "$payload" | python3 -c '
import datetime, json, os, re, subprocess, sys, tempfile

def warn(msg):
    print("capture-report: " + msg, file=sys.stderr)
    sys.exit(0)

try:
    d = json.load(sys.stdin)
except Exception:
    sys.exit(0)
agent = str(d.get("agent_type") or "")
aid = re.sub(r"[^A-Za-z0-9_-]", "", str(d.get("agent_id") or ""))[:40]
if not re.fullmatch(r"[a-z][a-z0-9-]*", agent):
    sys.exit(0)                               # main session or no identity: nothing to do
cwd = d.get("cwd") or os.getcwd()
try:
    root = subprocess.run(["git", "-C", cwd, "rev-parse", "--show-toplevel"],
                          capture_output=True, text=True, check=True).stdout.strip()
except Exception:
    sys.exit(0)
root = os.path.realpath(root)
if not os.path.isfile(os.path.join(root, ".agents/roles", agent + ".md")):
    sys.exit(0)                               # built-in helper agent, not a role

def text_of(v):
    if isinstance(v, str):
        return v
    if isinstance(v, dict):
        v = v.get("content", v.get("text", ""))
        if isinstance(v, str):
            return v
    if isinstance(v, list):
        return "\n".join(b.get("text", "") for b in v
                         if isinstance(b, dict) and b.get("type") == "text")
    return ""

msg = text_of(d.get("last_assistant_message"))
if not msg.strip():
    tp = d.get("agent_transcript_path") or ""
    try:
        with open(os.path.expanduser(tp), encoding="utf-8") as f:
            for line in f:
                try:
                    e = json.loads(line)
                except Exception:
                    continue
                if e.get("type") == "assistant":
                    t = text_of((e.get("message") or {}).get("content"))
                    if t.strip():
                        msg = t
    except Exception:
        pass
if not msg.strip():
    warn(f"no final message found for {agent} {aid}; the orchestrator must paste it")

inbox = os.path.join(root, "docs/agent-runs/inbox")
if os.path.islink(inbox) or os.path.islink(os.path.dirname(inbox)):
    warn("docs/agent-runs/inbox is a symlink; refusing to write")
os.makedirs(inbox, exist_ok=True)
now = datetime.datetime.now(datetime.timezone.utc)
existing = [n for n in os.listdir(inbox) if aid and n.endswith(f"-{agent}-{aid}.md")]
name = existing[0] if existing else f"{now:%Y%m%dT%H%M%SZ}-{agent}-{aid or 'noid'}.md"
harness = "claude-code" if os.environ.get("CLAUDE_PROJECT_DIR") else "codex"
head = (f"<!-- captured by .claude/hooks/capture-report.sh: agent={agent} "
        f"agent_id={aid or 'none'} harness={harness} "
        f"captured={now:%Y-%m-%dT%H:%M:%SZ} -->\n")
try:
    fd, tmp = tempfile.mkstemp(dir=inbox, prefix=".capture-")
    with os.fdopen(fd, "w", encoding="utf-8") as f:
        f.write(head + msg.rstrip("\n") + "\n")
    os.chmod(tmp, 0o644)
    os.replace(tmp, os.path.join(inbox, name))
except Exception as e:
    warn(f"could not save the report of {agent}: {e}")
sys.exit(0)
'
exit 0
