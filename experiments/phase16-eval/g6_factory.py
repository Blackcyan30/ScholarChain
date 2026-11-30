"""Group 6, agentic software factory: counts from the agent reports.

Input (sealed): --runs, a docs/agent-runs tree (inbox and phase folders), sealed by a seal
file (--seal; default <runs>/seal.json) that holds the sha256 over the sorted list of its
.md files.  The tree is only read.
What is counted, and how (the regexes below are the definitions):
  report      a .md file with an OWNER: header field (reports) .
  status      the first word of its STATUS: line.
  task        the file name after the owner, with -R<n> and -addendum removed; a report
              whose task ends -R<n> (n >= 1) is a repair round of that task.
  first pass  a task whose reports hold no repair round; accepted when its first report
              is COMPLETE.
  finding     a line naming F<n> and a severity word (BLOCKER, CRITICAL, MAJOR, MINOR, NIT)
              in a file whose OWNER is code-reviewer or whose name starts review-.
  denial      a BLOCKED-ON report whose text contains "denied" or "denial".
  ownership   reports whose text contains "ownership violation", "guard-ownership" or
              "outside its territory" (reports mentioning it, not unique events).
  hook        reports whose text names a guard- hook or says a hook blocked the action.
  manual      reports whose MANUAL ACTION REQUIRED first line is not "none".
Not derivable from reports: artifacts that needed substantial human rewrite; that row says so.
Intervals: Wilson 95% on first-pass rates.
"""

import re
import sys
from collections import Counter, defaultdict
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import common  # noqa: E402

FIELD = r"^\s*\**{}\**\s*:\**\s*(.*)$"
SEVERITY = r"\b(BLOCKER|CRITICAL|MAJOR|MINOR|NIT)\b"
FINDING = re.compile(rf"\bF\d+\b.*?{SEVERITY}")
REPAIR = re.compile(r"-R(\d+)(?=-|$)")
STAMP = re.compile(r"^\d{8}T\d{6}Z-")


def field(text, name):
    found = re.search(FIELD.format(re.escape(name)), text, re.M)
    return found.group(1).strip() if found else None


def parse(path, root):
    text = path.read_text(encoding="utf-8", errors="replace")
    owner = field(text, "OWNER")
    stem = path.stem
    reviewish = stem.startswith("review-") or (owner or "").startswith("code-reviewer")
    if owner is None and not reviewish:
        return None
    rel = path.relative_to(root).parts
    phase = rel[0] if rel[0].startswith("phase-") else "inbox"
    task = STAMP.sub("", stem)
    if owner and f"{owner.split()[0]}-" in task:
        task = task.split(f"{owner.split()[0]}-", 1)[1]
    task = re.sub(r"-addendum$", "", task)
    repair = REPAIR.search(task)
    status = (field(text, "STATUS") or "").split(" ")[0].strip(".,;").upper()
    manual = (field(text, "MANUAL ACTION REQUIRED") or "none").lower().strip(" .")
    low = text.lower()
    return {
        "owner": (owner or "code-reviewer").split()[0], "phase": phase, "status": status,
        "task": task, "base": REPAIR.sub("", task), "round": int(repair.group(1)) if repair
        else 0, "addendum": stem.endswith("-addendum"), "review": reviewish,
        "findings": Counter(m.group(1) for line in text.splitlines()
                            if (m := FINDING.search(line))) if reviewish else Counter(),
        "denial": status == "BLOCKED-ON" and ("denied" in low or "denial" in low),
        "ownership": any(s in low for s in ("ownership violation", "guard-ownership",
                                            "outside its territory")),
        "hook": "guard-" in low or bool(re.search(r"hook (blocked|denied)", low)),
        "manual": manual not in ("none", ""),
        "blocked_owner": (field(text, "BLOCKED-ON OWNER") or "none").lower().strip(" ."),
    }


def build(args):
    root = Path(args.runs)
    label, _ = common.verify(root, (), seal=args.seal or root / "seal.json", tree=".md")
    records = [r for p in sorted(root.rglob("*.md")) if (r := parse(p, root))]
    reports = [r for r in records if r["status"]]
    tasks = defaultdict(list)
    for r in reports:
        if not r["addendum"] and r["owner"] != "code-reviewer":
            tasks[(r["owner"], r["phase"], r["base"])].append(r)
    agent_rows = []
    for owner in sorted({r["owner"] for r in reports}):
        mine = [r for r in reports if r["owner"] == owner]
        own_tasks = [v for (o, _, _), v in tasks.items() if o == owner]
        first = sum(1 for v in own_tasks if not any(r["round"] >= 1 for r in v)
                    and min(v, key=lambda r: r["round"])["status"] == "COMPLETE")
        agent_rows.append([owner, len(mine), sum(r["status"] == "COMPLETE" for r in mine),
                           sum(r["status"] == "BLOCKED-ON" for r in mine),
                           sum(r["status"] == "FAILED" for r in mine), len(own_tasks), first,
                           common.ratio(first, len(own_tasks)),
                           common.interval(common.wilson(first, len(own_tasks)))])
    phase_rows = []
    for phase in sorted({r["phase"] for r in reports}):
        mine = [r for r in reports if r["phase"] == phase]
        rounds = sum(max(r["round"] for r in v) for (o, p, _), v in tasks.items()
                     if p == phase)
        findings = sum((r["findings"] for r in records if r["phase"] == phase), Counter())
        phase_rows.append([phase, len(mine), sum(r["status"] == "BLOCKED-ON" for r in mine),
                           rounds, sum(r["round"] >= 1 for r in mine),
                           findings["BLOCKER"] + findings["CRITICAL"], findings["MAJOR"],
                           findings["MINOR"], findings["NIT"],
                           sum(r["denial"] for r in mine), sum(r["manual"] for r in mine)])
    total_findings = sum((r["findings"] for r in records), Counter())
    blocked_by = Counter(r["blocked_owner"] for r in reports if r["status"] == "BLOCKED-ON")
    totals = [
        ["Reports (OWNER header)", len(reports)],
        ["BLOCKED-ON reports", sum(r["status"] == "BLOCKED-ON" for r in reports)],
        ["FAILED reports", sum(r["status"] == "FAILED" for r in reports)],
        ["Denials (BLOCKED-ON reports naming a denial)", sum(r["denial"] for r in reports)],
        ["Reports mentioning an ownership violation or guard-ownership",
         sum(r["ownership"] for r in reports)],
        ["Reports naming a hook or guard that stopped an action",
         sum(r["hook"] for r in reports)],
        ["Reviewer findings: BLOCKER or CRITICAL",
         total_findings["BLOCKER"] + total_findings["CRITICAL"]],
        ["Reviewer findings: MAJOR", total_findings["MAJOR"]],
        ["Reviewer findings: MINOR", total_findings["MINOR"]],
        ["Reviewer findings: NIT", total_findings["NIT"]],
        ["Repair rounds (sum over tasks of the highest -R number)",
         sum(max(r["round"] for r in v) for v in tasks.values())],
        ["Manual interventions (MANUAL ACTION REQUIRED not none)",
         sum(r["manual"] for r in reports)],
        ["Artifacts needing substantial human rewrite", "not derivable from reports"],
    ] + [[f"BLOCKED-ON owner: {o}", n] for o, n in sorted(blocked_by.items())]
    return label, [root], [
        common.table("g6-factory-totals", "Group 6: agentic factory counts", ["Measure",
                                                                              "Count"], totals,
                     ["Counting rules are in the generator's docstring; a count of reports "
                      "mentioning a word is an upper bound on events."]),
        common.table("g6-factory-by-agent", "Group 6: reports and first-pass acceptance by agent",
                     ["Agent", "Reports", "COMPLETE", "BLOCKED-ON", "FAILED", "Tasks",
                      "First-pass tasks", "First-pass rate", "95% CI"], agent_rows),
        common.table("g6-factory-by-phase", "Group 6: repair rounds and findings by phase",
                     ["Phase folder", "Reports", "BLOCKED-ON", "Repair iterations",
                      "Repair reports", "Findings BLOCKER/CRITICAL", "MAJOR", "MINOR", "NIT",
                      "Denials", "Manual interventions"], phase_rows)]


def add_args(cli):
    cli.add_argument("--runs", type=Path, required=True)
    cli.add_argument("--seal", type=Path, default=None)


def main(argv=None):
    return common.run_cli("g6_factory.py", __doc__, add_args, build, argv)


if __name__ == "__main__":
    sys.exit(main())
