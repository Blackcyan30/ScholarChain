# /// script
# requires-python = ">=3.11"
# dependencies = []
# ///
"""Bounded sample selection, fetching and building. Owner: dataset-engineer.

Subcommands (all read and write the cache under --work, default datasets/.work):
  select-dblp     pick the seed records from the DBLP release prefix (fetch-dblp.sh --sample)
  fetch-crossref  one REST call per seed DOI            (cached; --refresh refetches)
  fetch-openalex  one API call per seed DOI and ORCID   (cached; --refresh refetches)
  fetch-orcid     one public API call per seed ORCID    (cached; --refresh refetches)
  build           write datasets/samples from the cache, deterministically, and print
                  path, bytes, sha256 and record count for each file

Every network call is listed by the seeds, so the number of calls is bounded by the seed
files (17 DBLP keys, 3 ORCID iDs). Cached responses are reused, so reruns are idempotent and
a build from an unchanged cache is byte-identical. Standard library only.
"""

from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import html
import io
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from linkage_keys import normalize_doi, normalize_openalex, normalize_orcid  # noqa: E402

SCRIPTS = Path(__file__).resolve().parent
DATASETS = SCRIPTS.parent
SEEDS = SCRIPTS / "seeds"
USER_AGENT = "scholarchain-dataset-sampler/0.1"
DBLP_SNAPSHOT = "2026-11-01"
DBLP_PREFIX_BYTES = 8 * 1024 * 1024
DBLP_TYPES = (
    "article", "inproceedings", "proceedings", "book", "incollection",
    "phdthesis", "mastersthesis", "www", "person", "data",
)
ORCID_KEEP_OTHER_WORK_GROUPS = 3
ORCID_NS = {
    "record": "http://www.orcid.org/ns/record",
    "person": "http://www.orcid.org/ns/person",
    "activities": "http://www.orcid.org/ns/activities",
    "common": "http://www.orcid.org/ns/common",
}
# Person sections removed for data minimisation (kept: name, other-names, external ids).
ORCID_DROP_PERSON = ("biography", "emails", "addresses", "keywords", "researcher-urls")
# Activity sections removed (kept: employments, pruned; works, filtered).
ORCID_DROP_ACTIVITIES = (
    "educations", "qualifications", "invited-positions", "distinctions", "memberships",
    "services", "fundings", "peer-reviews", "research-resources",
)
ORCID_DROP_EMPLOYMENT_FIELDS = ("department-name", "role-title", "url", "external-ids")


def read_seed_list(name: str) -> list[str]:
    lines = (SEEDS / name).read_text(encoding="utf-8").splitlines()
    return [ln.strip() for ln in lines if ln.strip() and not ln.lstrip().startswith("#")]


def safe_name(identifier: str) -> str:
    return urllib.parse.quote(identifier, safe="")


def http_get(url: str, accept: str, extra_headers: dict[str, str] | None = None) -> tuple[int, bytes]:
    headers = {"User-Agent": USER_AGENT, "Accept": accept}
    if extra_headers:
        headers.update(extra_headers)
    req = urllib.request.Request(url, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=60) as resp:
            return resp.status, resp.read()
    except urllib.error.HTTPError as err:
        return err.code, err.read()


def cached_fetch(cache: Path, url: str, accept: str, refresh: bool,
                 extra_headers: dict[str, str] | None = None, pause: float = 0.25) -> bool:
    """Fetch url into cache (with a .meta.json sidecar) unless already cached."""
    meta = cache.with_name(cache.name + ".meta.json")
    if meta.exists() and not refresh:
        print(f"  cached  {url}", file=sys.stderr)
        return json.loads(meta.read_text())["status"] == 200
    cache.parent.mkdir(parents=True, exist_ok=True)
    status, body = http_get(url, accept, extra_headers)
    if status == 200:
        cache.write_bytes(body)
    elif cache.exists():
        cache.unlink()
    meta.write_text(json.dumps({
        "url": url,
        "status": status,
        "retrieved_at": dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "bytes": len(body) if status == 200 else 0,
    }, indent=2) + "\n")
    print(f"  fetched {url} -> HTTP {status}, {len(body)} bytes", file=sys.stderr)
    time.sleep(pause)
    return status == 200


# DBLP -----------------------------------------------------------------------------------

def dblp_records(text: str) -> dict[str, tuple[int, str, str]]:
    """Map key -> (offset, element type, verbatim record text) for complete records."""
    pattern = re.compile(
        r"<(" + "|".join(DBLP_TYPES) + r")\s[^>]*?key=\"([^\"]+)\"[^>]*>.*?</\1>", re.S)
    return {m.group(2): (m.start(), m.group(1), m.group(0)) for m in pattern.finditer(text)}


def dblp_record_facts(rec: str) -> dict:
    dois = []
    for url in re.findall(r"<ee[^>]*>([^<]+)</ee>", rec):
        if "doi.org/" in url:
            try:
                dois.append(normalize_doi(url))
            except ValueError:
                pass
    authors = [{"name": name, "orcid": (re.search(r'orcid="([^"]+)"', attrs) or [None, None])[1]}
               for attrs, name in re.findall(r"<author([^>]*)>([^<]+)</author>", rec)]
    year = re.search(r"<year>([0-9]{4})</year>", rec)
    crossref = re.search(r"<crossref>([^<]+)</crossref>", rec)
    return {
        "dois": dois,
        "authors": authors,
        "year": int(year.group(1)) if year else None,
        "crossref": crossref.group(1) if crossref else None,
    }


def cmd_select_dblp(work: Path) -> None:
    prefix = work / "dblp" / f"dblp-{DBLP_SNAPSHOT}.head-{DBLP_PREFIX_BYTES}.xml"
    if not prefix.exists():
        sys.exit(f"missing {prefix}; run datasets/scripts/fetch-dblp.sh --sample first")
    text = prefix.read_bytes().decode("latin-1")
    header = text[: text.index("<dblp>") + len("<dblp>")]
    records = dblp_records(text)
    wanted = read_seed_list("dblp-keys.txt")
    missing = [k for k in wanted if k not in records]
    if missing:
        sys.exit(f"seed keys not found in the prefix: {missing}")
    chosen = {k: records[k] for k in wanted}
    # Add the parent proceedings record when the prefix contains it.
    for key in wanted:
        parent = dblp_record_facts(records[key][2])["crossref"]
        if parent and parent in records:
            chosen[parent] = records[parent]
    ordered = sorted(chosen.items(), key=lambda kv: kv[1][0])
    selection = []
    for key, (_, etype, rec) in ordered:
        facts = dblp_record_facts(rec)
        selection.append({"key": key, "type": etype, **facts})
    out = work / "dblp"
    (out / "selection.json").write_text(json.dumps({
        "snapshot": DBLP_SNAPSHOT, "header": header, "records": selection,
        "texts": {k: v[2] for k, v in ordered}}, ensure_ascii=False, indent=1) + "\n")
    print(f"selected {len(selection)} DBLP records ({len(wanted)} seeds)", file=sys.stderr)


def load_selection(work: Path) -> dict:
    path = work / "dblp" / "selection.json"
    if not path.exists():
        sys.exit(f"missing {path}; run samples.py select-dblp first")
    return json.loads(path.read_text())


def selection_dois(sel: dict) -> list[str]:
    seen: list[str] = []
    for rec in sel["records"]:
        for doi in rec["dois"]:
            if doi not in seen:
                seen.append(doi)
    return seen


# Fetchers -------------------------------------------------------------------------------

def cmd_fetch_crossref(work: Path, refresh: bool) -> None:
    mailto = os.environ.get("CROSSREF_MAILTO")
    headers = {"User-Agent": f"{USER_AGENT} (mailto:{mailto})"} if mailto else None
    for doi in selection_dois(load_selection(work)):
        url = "https://api.crossref.org/works/" + urllib.parse.quote(doi, safe="/")
        cached_fetch(work / "crossref" / f"{safe_name(doi)}.json", url, "application/json",
                     refresh, headers)


def cmd_fetch_openalex(work: Path, refresh: bool) -> None:
    for doi in selection_dois(load_selection(work)):
        url = "https://api.openalex.org/works/doi:" + urllib.parse.quote(doi, safe="/")
        cached_fetch(work / "openalex" / "works" / f"{safe_name(doi)}.json", url,
                     "application/json", refresh)
    for orcid in read_seed_list("orcid-ids.txt"):
        url = "https://api.openalex.org/authors/orcid:" + normalize_orcid(orcid)
        cached_fetch(work / "openalex" / "authors" / f"{orcid}.json", url,
                     "application/json", refresh)


def cmd_fetch_orcid(work: Path, refresh: bool) -> None:
    token = os.environ.get("ORCID_PUBLIC_TOKEN")
    headers = {"Authorization": f"Bearer {token}"} if token else None
    for orcid in read_seed_list("orcid-ids.txt"):
        url = f"https://pub.orcid.org/v3.0/{normalize_orcid(orcid)}/record"
        cached_fetch(work / "orcid" / f"{orcid}.xml", url, "application/vnd.orcid+xml",
                     refresh, headers, pause=1.0)


# Build ----------------------------------------------------------------------------------

def write_jsonl(path: Path, objs: list[dict]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8", newline="\n") as fh:
        for obj in objs:
            fh.write(json.dumps(obj, ensure_ascii=False, separators=(",", ":")) + "\n")


def local(tag: str) -> str:
    return tag.rsplit("}", 1)[-1]


def prune_orcid(raw: bytes, sample_dois: set[str], source_url: str, retrieved_at: str) -> bytes:
    namespaces = []
    for _, (prefix, uri) in ET.iterparse(io.BytesIO(raw), events=("start-ns",)):
        namespaces.append((prefix, uri))
    for prefix, uri in namespaces:
        ET.register_namespace(prefix, uri)
    root = ET.fromstring(raw)
    for child in list(root):
        if local(child.tag) in ("history", "preferences"):
            root.remove(child)
    person = root.find("person:person", ORCID_NS)
    if person is not None:
        for child in list(person):
            if local(child.tag) in ORCID_DROP_PERSON:
                person.remove(child)
    acts = root.find("activities:activities-summary", ORCID_NS)
    kept_groups = total_groups = 0
    if acts is not None:
        for child in list(acts):
            if local(child.tag) in ORCID_DROP_ACTIVITIES:
                acts.remove(child)
        for summary in acts.iter():
            if local(summary.tag) == "employment-summary":
                for field in list(summary):
                    if local(field.tag) in ORCID_DROP_EMPLOYMENT_FIELDS:
                        summary.remove(field)
        works = acts.find("activities:works", ORCID_NS)
        if works is not None:
            others = 0
            for group in list(works):
                if local(group.tag) != "group":
                    continue
                total_groups += 1
                dois = set()
                for ext in group.iter():
                    if local(ext.tag) == "external-id":
                        typ = ext.find("common:external-id-type", ORCID_NS)
                        val = ext.find("common:external-id-value", ORCID_NS)
                        if typ is not None and val is not None and typ.text == "doi" and val.text:
                            try:
                                dois.add(normalize_doi(val.text))
                            except ValueError:
                                pass
                if dois & sample_dois:
                    kept_groups += 1
                elif others < ORCID_KEEP_OTHER_WORK_GROUPS:
                    others += 1
                    kept_groups += 1
                else:
                    works.remove(group)
    note = ET.Comment(
        f" ScholarChain sample. Source: {source_url} retrieved {retrieved_at}, CC0 1.0. "
        f"Pruned for data minimisation: removed history, preferences, person/"
        f"{{{','.join(ORCID_DROP_PERSON)}}}, activities/{{{','.join(ORCID_DROP_ACTIVITIES)}}}, "
        f"employment {{{','.join(ORCID_DROP_EMPLOYMENT_FIELDS)}}}; kept {kept_groups} of "
        f"{total_groups} work groups (those with a sample DOI plus the first "
        f"{ORCID_KEEP_OTHER_WORK_GROUPS} others). ")
    root.insert(0, note)
    ET.indent(root, space="  ")
    return ET.tostring(root, encoding="utf-8", xml_declaration=True) + b"\n"


def cmd_build(work: Path, out: Path) -> None:
    sel = load_selection(work)
    dois = selection_dois(sel)
    files: list[tuple[Path, int]] = []

    # DBLP: verbatim records in stream order, ISO-8859-1 as in the release.
    dblp_dir = out / "dblp"
    dblp_dir.mkdir(parents=True, exist_ok=True)
    body = sel["header"] + "\n" + "\n".join(sel["texts"][r["key"]] for r in sel["records"])
    (dblp_dir / "dblp-sample.xml").write_bytes((body + "\n</dblp>\n").encode("latin-1"))
    files.append((dblp_dir / "dblp-sample.xml", len(sel["records"])))
    dtd = (work / "dblp" / "dblp-2023-06-28.dtd").read_bytes()
    (dblp_dir / "dblp-2023-06-28.dtd").write_bytes(dtd)
    files.append((dblp_dir / "dblp-2023-06-28.dtd", 0))

    # Crossref: the "message" object per DOI, abstract removed (publisher copyright).
    cr = []
    for doi in dois:
        path = work / "crossref" / f"{safe_name(doi)}.json"
        if path.exists():
            msg = json.loads(path.read_text(encoding="utf-8"))["message"]
            msg.pop("abstract", None)
            cr.append(msg)
    write_jsonl(out / "crossref" / "crossref-works.jsonl", cr)
    files.append((out / "crossref" / "crossref-works.jsonl", len(cr)))

    # OpenAlex works and authors, abstract_inverted_index removed (see manifest).
    # A DOI lookup can return a work whose primary doi is another DOI of the same paper
    # (ACM and IEEE DOIs of one DAC paper), so keep the lookup map and dedupe by ID.
    oaw = []
    oa_by_lookup: dict[str, dict] = {}
    for doi in dois:
        path = work / "openalex" / "works" / f"{safe_name(doi)}.json"
        if path.exists():
            obj = json.loads(path.read_text(encoding="utf-8"))
            obj.pop("abstract_inverted_index", None)
            oa_by_lookup[doi] = obj
            if all(o["id"] != obj["id"] for o in oaw):
                oaw.append(obj)
    write_jsonl(out / "openalex" / "openalex-works.jsonl", oaw)
    files.append((out / "openalex" / "openalex-works.jsonl", len(oaw)))
    oaa = []
    orcids = [normalize_orcid(o) for o in read_seed_list("orcid-ids.txt")]
    for orcid in orcids:
        path = work / "openalex" / "authors" / f"{orcid}.json"
        if path.exists():
            oaa.append(json.loads(path.read_text(encoding="utf-8")))
    write_jsonl(out / "openalex" / "openalex-authors.jsonl", oaa)
    files.append((out / "openalex" / "openalex-authors.jsonl", len(oaa)))

    # ORCID: privacy-pruned public records in the record_3.0 XML of the summaries file.
    orcid_dir = out / "orcid"
    orcid_dir.mkdir(parents=True, exist_ok=True)
    orcid_work_dois: dict[str, set[str]] = {}
    for orcid in orcids:
        path = work / "orcid" / f"{orcid}.xml"
        if not path.exists():
            continue
        meta = json.loads(path.with_name(path.name + ".meta.json").read_text())
        pruned = prune_orcid(path.read_bytes(), set(dois), meta["url"], meta["retrieved_at"])
        (orcid_dir / f"{orcid}.xml").write_bytes(pruned)
        files.append((orcid_dir / f"{orcid}.xml", 1))
        found = set()
        for m in re.finditer(rb"<common:external-id-type>doi</common:external-id-type>\s*"
                             rb"<common:external-id-value>([^<]+)<", pruned):
            try:
                found.add(normalize_doi(m.group(1).decode("utf-8")))
            except ValueError:
                pass
        orcid_work_dois[orcid] = found

    # Crosswalks derived only from the files above.
    oa_author_ids: dict[str, set[str]] = {}
    for w in oaw:
        for a in w.get("authorships", []):
            auth = a.get("author") or {}
            if auth.get("orcid") and auth.get("id"):
                oa_author_ids.setdefault(normalize_orcid(auth["orcid"]), set()).add(
                    normalize_openalex(auth["id"], "A"))
    cr_dois = {normalize_doi(m["DOI"]) for m in cr}
    rows = ["dblp_key\tdblp_type\tyear\tdoi\tin_crossref_sample"
            "\topenalex_work_id_by_doi_lookup\topenalex_primary_doi"]
    for r in sel["records"]:
        for doi in r["dois"] or [""]:
            hit = oa_by_lookup.get(doi)
            rows.append("\t".join([
                r["key"], r["type"], str(r["year"] or ""), doi,
                "yes" if doi in cr_dois else "no",
                normalize_openalex(hit["id"], "W") if hit else "",
                normalize_doi(hit["doi"]) if hit and hit.get("doi") else ""]))
    (out / "linkage").mkdir(parents=True, exist_ok=True)
    (out / "linkage" / "crosswalk-works.tsv").write_text("\n".join(rows) + "\n", encoding="utf-8")
    files.append((out / "linkage" / "crosswalk-works.tsv", len(rows) - 1))

    names: dict[str, list[str]] = {}
    for r in sel["records"]:
        for a in r["authors"]:
            if a["orcid"]:
                lst = names.setdefault(normalize_orcid(a["orcid"]), [])
                # DBLP names carry DTD character entities; the DTD's names match HTML's.
                name = html.unescape(a["name"])
                if name not in lst:
                    lst.append(name)
    oa_lookup = {normalize_orcid(a["orcid"]): normalize_openalex(a["id"], "A")
                 for a in oaa if a.get("orcid")}
    arows = ["orcid\tdblp_names\topenalex_author_id_by_orcid\topenalex_author_ids_in_works"
             "\torcid_record_in_sample\torcid_work_dois_in_dblp_sample"]
    for orcid in sorted(names):
        arows.append("\t".join([
            orcid, "|".join(names[orcid]), oa_lookup.get(orcid, ""),
            "|".join(sorted(oa_author_ids.get(orcid, set()))),
            "yes" if orcid in orcid_work_dois else "no",
            str(len(orcid_work_dois.get(orcid, set()) & set(dois))) if orcid in orcid_work_dois else ""]))
    (out / "linkage" / "crosswalk-authors.tsv").write_text("\n".join(arows) + "\n", encoding="utf-8")
    files.append((out / "linkage" / "crosswalk-authors.tsv", len(arows) - 1))

    total = 0
    print("path\tbytes\tsha256\trecords")
    for path, records in files:
        data = path.read_bytes()
        total += len(data)
        rel = path.relative_to(DATASETS.parent)
        print(f"{rel}\t{len(data)}\t{hashlib.sha256(data).hexdigest()}\t{records}")
    print(f"total\t{total}")


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawTextHelpFormatter)
    ap.add_argument("command", choices=["select-dblp", "fetch-crossref", "fetch-openalex",
                                        "fetch-orcid", "build"])
    ap.add_argument("--work", type=Path, default=DATASETS / ".work")
    ap.add_argument("--out", type=Path, default=DATASETS / "samples")
    ap.add_argument("--refresh", action="store_true", help="refetch cached responses")
    args = ap.parse_args()
    if args.command == "select-dblp":
        cmd_select_dblp(args.work)
    elif args.command == "fetch-crossref":
        cmd_fetch_crossref(args.work, args.refresh)
    elif args.command == "fetch-openalex":
        cmd_fetch_openalex(args.work, args.refresh)
    elif args.command == "fetch-orcid":
        cmd_fetch_orcid(args.work, args.refresh)
    else:
        cmd_build(args.work, args.out)


if __name__ == "__main__":
    main()
