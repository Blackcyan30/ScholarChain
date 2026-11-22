# /// script
# requires-python = ">=3.11"
# dependencies = []
# ///
"""Statistics of the cached 8 MiB DBLP release prefix. Owner: dataset-engineer.

Reads only the decompressed prefix that fetch-dblp.sh --sample writes (default
datasets/.work/dblp/dblp-2026-11-01.head-8388608.xml); it fetches nothing. Every number the
manifest and schemas cite about the DBLP release comes from this command:
  bash -c 'uv run --quiet --no-project --script datasets/scripts/prefix_stats.py'
The prefix is cut mid-record, so a last partial record is ignored by the regular expressions.
"""
from __future__ import annotations

import re
import sys
import urllib.parse
from collections import Counter
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from linkage_keys import normalize_orcid  # noqa: E402

default = Path(__file__).resolve().parents[1] / ".work/dblp/dblp-2026-11-01.head-8388608.xml"
path = Path(sys.argv[1]) if len(sys.argv) > 1 else default
text = path.read_text(encoding="utf-8", errors="replace")

keys = re.findall(r'<(?:article|inproceedings|proceedings|book|incollection|phdthesis|'
                  r'mastersthesis|www|data)\b[^>]*?\skey="([^"]+)"', text)
sections: list[str] = []
for k in keys:
    s = k.split("/")[0]
    if s not in sections:
        sections.append(s)
chars = Counter(c for k in keys for c in k if not c.isalnum())
authors = re.findall(r"<author\b([^>]*)>([^<]*)</author>", text)
orcids = re.findall(r'orcid="([^"]+)"', text)
bad_orcids = []
for o in set(orcids):
    try:
        normalize_orcid(o)
    except ValueError:
        bad_orcids.append(o)
ees = re.findall(r"<ee\b[^>]*>([^<]*)</ee>", text)
doi_ees = [e for e in ees if "doi.org/" in e.lower()]
upper = [e for e in doi_ees if re.search(r"[A-Z]", e.split("doi.org/", 1)[1])]
nondoi = [e for e in doi_ees if not re.match(r"https?://(dx\.)?doi\.org/10\.", e, re.I)]
print(f"prefix file: {path.name} ({path.stat().st_size} bytes)")
print(f"record keys: {len(keys)}; first-seen sections: {sections}")
print(f"key characters other than letters and digits: {dict(chars)}")
print(f"homepages/ keys: {sum(k.startswith('homepages/') for k in keys)}")
print(f"author elements: {len(authors)}; with orcid attribute: {len(orcids)}; "
      f"distinct orcids: {len(set(orcids))}; failing check: {sorted(bad_orcids)}")
print(f"author names with a 4-digit homonym suffix: "
      f"{sum(bool(re.search(r' [0-9]{4}$', n)) for _, n in authors)}")
print(f"doi.org ee links: {len(doi_ees)}; with uppercase: {len(upper)}; "
      f"http://: {sum(e.lower().startswith('http://') for e in doi_ees)}; "
      f"dx.doi.org: {sum('dx.doi.org' in e.lower() for e in doi_ees)}; "
      f"not a 10.* DOI: {nondoi}")
