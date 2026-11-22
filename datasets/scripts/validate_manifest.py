# /// script
# requires-python = ">=3.11"
# dependencies = ["pyyaml==6.0.3"]
# ///
"""Validate datasets/dataset-manifest.yaml and the committed samples. Owner: dataset-engineer.

Checks, each reported as PASS or FAIL:
  1. structure: top-level keys; DBLP present and required; at least 3 enrichments.
  2. completeness: every required field of every dataset entry is present and non-empty.
  3. citations: license, snapshot, size and checksum citations are https URLs.
  4. dates: snapshot and observation dates are YYYY-MM-DD strings.
  5. UNVERIFIED: every value starting with UNVERIFIED is listed in unresolved_questions,
     and every listed field path exists.
  6. scripts: each retrieval script exists, passes `bash -n`, and pins the manifest's
     download URL and published checksums.
  7. samples: every listed file exists with the recorded bytes and sha256 and a
     redistribution basis; no unlisted file under datasets/samples; total under the cap.
  8. linkage: every linkage example matches its regex and normal form; every identifier
     found in the samples normalises; DOIs and ORCIDs are shared across sources.
  6b. local disk: common.sh caps a run at 100 MiB and the sample ceiling is below it; every
     script enforces the cap after --sample and runs --full only with an s3:// destination
     under RAW_BUCKET in a cloud job; the manifest's retrieval.full names --dest s3:// and
     no local --out; resolved decisions are recorded with a date.
  9. sample_commands: every validation.sample_commands entry exits 0 from the repo root.
Exit status 0 only when every check passes. Run from anywhere:
  bash datasets/scripts/validate-manifest.sh [--manifest PATH]
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import subprocess
import sys
from pathlib import Path

import yaml

sys.path.insert(0, str(Path(__file__).resolve().parent))
from linkage_keys import NORMALIZERS, normalize_doi, normalize_orcid  # noqa: E402

SAMPLE_CAP_BYTES = 5 * 1024 * 1024
LOCAL_RUN_CAP_MAX = 100 * 1024 * 1024
MIN_ENRICHMENTS = 3
CORE_DATASET_ID_RE = re.compile(r"^[a-z0-9]+(-[a-z0-9]+)*$")
CORE_SNAPSHOT_LABEL_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]*$")
DATE_RE = re.compile(r"^[0-9]{4}-[0-9]{2}-[0-9]{2}$")
REQUIRED_TOP = ["manifest_version", "schema_version", "observed_on", "owner_agent",
                "s3_layout", "selection_rationale", "datasets", "unresolved_questions"]
REQUIRED_FIELDS = [
    "name", "purpose", "required", "role", "owner_agent", "why_selected",
    "official_source.landing_url", "official_source.download_url",
    "official_source.documentation_urls",
    "license.name", "license.url", "license.citation_url", "license.statement",
    "snapshot.id", "snapshot.dataset_id", "snapshot.label", "snapshot.core_id", "snapshot.date", "snapshot.citation_url", "snapshot.retrieval_date",
    "retrieval.script", "retrieval.dry_run", "retrieval.sample", "retrieval.full",
    "retrieval.cheapest_bounded_plan",
    "format.format", "format.compression",
    "size.expected_bytes", "size.expected_citation", "size.observed_remote_bytes",
    "size.observed_remote_citation", "size.downloaded_bytes",
    "s3.raw_prefix", "s3.sample_prefix",
    "integrity.method", "integrity.sha256", "integrity.etag_policy",
    "schema.version", "schema.notes",
    "subset_rule.smoke", "subset_rule.functional", "subset_rule.scale",
    "update_strategy", "linkage_fields", "privacy", "limitations",
    "validation.sample_commands", "validation.corpus_commands", "samples",
]
CITATION_FIELDS = ["license.citation_url", "snapshot.citation_url", "size.expected_citation",
                   "size.observed_remote_citation"]
LINKAGE_KEYS = ["field", "identifier", "source_form", "normal_form", "regex", "example",
                "citation_url"]
SAMPLE_KEYS = ["path", "bytes", "sha256", "records", "redistribution_basis", "provenance"]


class Report:
    def __init__(self) -> None:
        self.failures = 0
        self.passes = 0

    def check(self, ok: bool, label: str, detail: str = "") -> bool:
        if ok:
            self.passes += 1
            print(f"PASS  {label}")
        else:
            self.failures += 1
            print(f"FAIL  {label}" + (f": {detail}" if detail else ""))
        return ok


def get(obj, dotted: str):
    cur = obj
    for part in dotted.split("."):
        if not isinstance(cur, dict) or part not in cur:
            return None
        cur = cur[part]
    return cur


def resolve_path(root, path: str):
    """Resolve 'datasets.dblp.linkage_fields[1].example' style paths; None if absent."""
    cur = root
    for token in re.findall(r"[^.\[\]]+|\[\d+\]", path):
        if token.startswith("["):
            idx = int(token[1:-1])
            if not isinstance(cur, list) or idx >= len(cur):
                return None
            cur = cur[idx]
        else:
            if not isinstance(cur, dict) or token not in cur:
                return None
            cur = cur[token]
    return cur


def walk_unverified(node, path: str, out: list[str]) -> None:
    if isinstance(node, dict):
        for k, v in node.items():
            walk_unverified(v, f"{path}.{k}" if path else str(k), out)
    elif isinstance(node, list):
        for i, v in enumerate(node):
            walk_unverified(v, f"{path}[{i}]", out)
    elif isinstance(node, str) and node.startswith("UNVERIFIED"):
        out.append(path)


def empty(v) -> bool:
    return v is None or (isinstance(v, (str, list, dict)) and len(v) == 0)


def sha256_file(p: Path) -> str:
    return hashlib.sha256(p.read_bytes()).hexdigest()


# Identifier extraction from samples, per source --------------------------------------

def ids_dblp(path: Path) -> dict[str, set[str]]:
    text = path.read_bytes().decode("latin-1")
    found = {"dblp_key": set(re.findall(r' key="([^"]+)"', text)),
             "orcid": set(re.findall(r'orcid="([^"]+)"', text)), "doi": set()}
    for url in re.findall(r"<ee[^>]*>([^<]+)</ee>", text):
        if "doi.org/" in url:
            found["doi"].add(url)
    return found


def ids_jsonl(path: Path, source: str) -> dict[str, set[str]]:
    found: dict[str, set[str]] = {"doi": set(), "orcid": set(), "openalex_work": set(),
                                  "openalex_author": set()}
    for line in path.read_text(encoding="utf-8").splitlines():
        obj = json.loads(line)
        if source == "crossref":
            found["doi"].add(obj["DOI"])
            for a in obj.get("author", []):
                if a.get("ORCID"):
                    found["orcid"].add(a["ORCID"])
        elif source == "openalex-works":
            found["openalex_work"].add(obj["id"])
            if obj.get("doi"):
                found["doi"].add(obj["doi"])
            for a in obj.get("authorships", []):
                au = a.get("author") or {}
                if au.get("id"):
                    found["openalex_author"].add(au["id"])
                if au.get("orcid"):
                    found["orcid"].add(au["orcid"])
        elif source == "openalex-authors":
            found["openalex_author"].add(obj["id"])
            if obj.get("orcid"):
                found["orcid"].add(obj["orcid"])
    return found


def ids_orcid(path: Path) -> dict[str, set[str]]:
    text = path.read_text(encoding="utf-8")
    found = {"orcid": set(re.findall(r"<common:path>([0-9X-]{19})</common:path>", text)[:1]),
             "doi": set()}
    for m in re.finditer(r"<common:external-id-type>doi</common:external-id-type>\s*"
                         r"<common:external-id-value>([^<]+)<", text):
        found["doi"].add(m.group(1))
    return found


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--manifest", type=Path,
                    default=Path(__file__).resolve().parents[1] / "dataset-manifest.yaml")
    ap.add_argument("--repo-root", type=Path, default=None)
    ap.add_argument("--skip-commands", action="store_true",
                    help="do not run validation.sample_commands")
    args = ap.parse_args()
    manifest_path = args.manifest.resolve()
    root = (args.repo_root or manifest_path.parent.parent).resolve()
    r = Report()
    print(f"manifest: {manifest_path}")
    print(f"repo root: {root}")

    try:
        m = yaml.safe_load(manifest_path.read_text(encoding="utf-8"))
    except (OSError, yaml.YAMLError) as err:
        r.check(False, "manifest parses as YAML", str(err))
        return 1
    r.check(isinstance(m, dict), "manifest parses as a YAML mapping")
    if not isinstance(m, dict):
        return 1

    # 1. structure
    for key in REQUIRED_TOP:
        r.check(not empty(m.get(key)), f"top-level field {key}")
    datasets = m.get("datasets") or {}
    r.check("dblp" in datasets and datasets["dblp"].get("required") is True,
            "dblp entry present and required")
    enrich = [k for k, v in datasets.items() if v.get("role") == "enrichment"]
    r.check(len(enrich) >= MIN_ENRICHMENTS, f"at least {MIN_ENRICHMENTS} enrichments",
            f"found {enrich}")
    r.check(isinstance(m.get("observed_on"), str) and bool(DATE_RE.match(m["observed_on"])),
            "observed_on is a YYYY-MM-DD string")

    # 2-4. completeness, citations, dates
    for name, ds in datasets.items():
        missing = [f for f in REQUIRED_FIELDS if empty(get(ds, f))]
        r.check(not missing, f"{name}: all {len(REQUIRED_FIELDS)} required fields present",
                f"missing {missing}")
        bad = [f for f in CITATION_FIELDS
               if not str(get(ds, f) or "").startswith(("https://", "UNVERIFIED"))]
        for i, c in enumerate(get(ds, "integrity.published_checksums") or []):
            if not str(c.get("citation_url", "")).startswith("https://"):
                bad.append(f"integrity.published_checksums[{i}].citation_url")
        for i, lf in enumerate(ds.get("linkage_fields") or []):
            if not str(lf.get("citation_url", "")).startswith("https://"):
                bad.append(f"linkage_fields[{i}].citation_url")
        r.check(not bad, f"{name}: citations are https URLs", f"bad {bad}")
        dates = [f for f in ("snapshot.date", "snapshot.retrieval_date")
                 if not (isinstance(get(ds, f), str) and DATE_RE.match(get(ds, f)))]
        r.check(not dates, f"{name}: snapshot dates are YYYY-MM-DD strings", f"bad {dates}")
        did, lab = str(get(ds, "snapshot.dataset_id") or ""), str(get(ds, "snapshot.label") or "")
        r.check(bool(CORE_DATASET_ID_RE.match(did)) and did == name,
                f"{name}: snapshot.dataset_id matches core pattern and the datasets key", did)
        r.check(bool(CORE_SNAPSHOT_LABEL_RE.match(lab)),
                f"{name}: snapshot.label matches core pattern", lab)
        r.check(get(ds, "snapshot.core_id") == f"snapshot:{did}:{lab}",
                f"{name}: snapshot.core_id is snapshot:<dataset_id>:<label>")
        r.check(get(ds, "owner_agent") == "dataset-engineer", f"{name}: owner_agent")
        for f in ("s3.raw_prefix", "s3.sample_prefix"):
            v = str(get(ds, f) or "")
            r.check(v.startswith("s3://${") and v.endswith("/"),
                    f"{name}: {f} is a placeholder-bucket S3 prefix", v)

    # 5. UNVERIFIED bookkeeping
    unverified: list[str] = []
    walk_unverified(datasets, "datasets", unverified)
    questions = m.get("unresolved_questions") or []
    listed = {f for q in questions for f in (q.get("fields") or [])}
    unlisted = [p for p in unverified if p not in listed]
    r.check(not unlisted, f"all {len(unverified)} UNVERIFIED values are listed as unresolved",
            f"unlisted {unlisted}")
    dangling = [p for p in listed if resolve_path(m, p) is None]
    r.check(not dangling, "every unresolved field path exists", f"dangling {dangling}")
    incomplete = [q.get("id") for q in questions
                  if empty(q.get("id")) or empty(q.get("question")) or empty(q.get("escalate_to"))]
    r.check(not incomplete, f"all {len(questions)} unresolved questions have id, question, owner",
            f"incomplete {incomplete}")
    ids = [q.get("id") for q in questions]
    r.check(len(ids) == len(set(ids)), "unresolved question ids are unique")

    # 6. scripts pin the manifest values
    for name, ds in datasets.items():
        script = root / str(get(ds, "retrieval.script") or "")
        if not r.check(script.is_file(), f"{name}: retrieval script exists", str(script)):
            continue
        syntax = subprocess.run(["bash", "-n", str(script)], capture_output=True, text=True)
        r.check(syntax.returncode == 0, f"{name}: bash -n {script.name}", syntax.stderr.strip())
        text = script.read_text(encoding="utf-8")
        pins = [str(get(ds, "official_source.download_url"))]
        pins += [str(c["value"]) for c in get(ds, "integrity.published_checksums") or []]
        pins += [str(c["value"]) for c in get(ds, "integrity.computed_checksums") or []]
        absent = [p for p in pins if p not in text]
        r.check(not absent, f"{name}: {script.name} pins {len(pins)} manifest values",
                f"absent {absent}")
        r.check(str(get(ds, "size.expected_bytes")) in text,
                f"{name}: {script.name} pins expected_bytes")

    # 6b. local disk cap and cloud-only --full
    common = (root / "datasets" / "scripts" / "common.sh").read_text(encoding="utf-8")
    cap_m = re.search(r"^LOCAL_RUN_CAP_BYTES=\$\(\((\d+) \* 1024 \* 1024\)\)", common, re.M)
    ceil_m = re.search(r"^SAMPLE_BYTE_CEILING=\$\(\((\d+) \* 1024 \* 1024\)\)", common, re.M)
    cap = int(cap_m.group(1)) * 1024 * 1024 if cap_m else None
    ceil = int(ceil_m.group(1)) * 1024 * 1024 if ceil_m else None
    r.check(cap is not None and cap <= LOCAL_RUN_CAP_MAX,
            "common.sh local run cap is at most 100 MiB", f"cap {cap}")
    r.check(cap is not None and ceil is not None and ceil < cap,
            "common.sh sample ceiling is below the local run cap", f"ceiling {ceil}, cap {cap}")
    pol = m.get("local_disk_policy") or {}
    r.check(pol.get("local_cap_bytes") == cap,
            "manifest local_disk_policy.local_cap_bytes equals common.sh cap",
            f"manifest {pol.get('local_cap_bytes')}, common.sh {cap}")
    for name, ds in datasets.items():
        script = root / str(get(ds, "retrieval.script") or "")
        if not script.is_file():
            continue
        text = script.read_text(encoding="utf-8")
        full_part = text[text.find("\n  full)\n"):] if "\n  full)\n" in text else ""
        ok = ("require_cloud_dest" in full_part and "require_cloud_job" in full_part
              and "--dest" in text and "enforce_local_cap" in text)
        r.check(ok, f"{name}: {script.name} --full is cloud-only and --sample enforces the cap")
        r.check(not re.search(r'mkdir -p "\$\{?out\}?"|\$\{out\}/|--dir="\$\{?out', full_part),
                f"{name}: {script.name} --full has no local --out path")
        full_cmd = str(get(ds, "retrieval.full") or "")
        r.check("--dest s3://${RAW_BUCKET}/" in full_cmd and "--out" not in full_cmd,
                f"{name}: manifest retrieval.full names an s3://${{RAW_BUCKET}} destination, no --out")
    resolved = m.get("resolved_questions") or []
    bad = [q.get("id") for q in resolved
           if empty(q.get("decision")) or not DATE_RE.match(str(q.get("decided_on", "")))]
    r.check(bool(resolved) and not bad, f"{len(resolved)} resolved decisions have decision and date",
            f"bad {bad}")
    reopened = {q.get("id") for q in questions} & {q.get("id") for q in resolved}
    r.check(not reopened, "no question is both resolved and unresolved", f"{sorted(reopened)}")

    # 7. samples
    samples_dir = root / "datasets" / "samples"
    entries = [s for ds in datasets.values() for s in ds.get("samples") or []]
    entries += m.get("derived_samples") or []
    listed_paths = set()
    total = 0
    for s in entries:
        missing = [k for k in SAMPLE_KEYS if empty(s.get(k)) and s.get(k) != 0]
        path = root / str(s.get("path", ""))
        listed_paths.add(path.resolve())
        label = f"sample {s.get('path')}"
        if not r.check(not missing, f"{label}: fields present", f"missing {missing}"):
            continue
        if not r.check(path.is_file(), f"{label}: exists"):
            continue
        size = path.stat().st_size
        total += size
        r.check(size == s["bytes"], f"{label}: {s['bytes']} bytes", f"actual {size}")
        digest = sha256_file(path)
        r.check(digest == s["sha256"], f"{label}: sha256 matches", f"actual {digest}")
    on_disk = {p.resolve() for p in samples_dir.rglob("*") if p.is_file()} if samples_dir.is_dir() else set()
    extra = sorted(str(p.relative_to(root)) for p in on_disk - listed_paths)
    r.check(not extra, "no unlisted files under datasets/samples", f"unlisted {extra}")
    r.check(total <= SAMPLE_CAP_BYTES, f"samples total {total} bytes <= {SAMPLE_CAP_BYTES}")

    # 8. linkage keys
    for name, ds in datasets.items():
        for i, lf in enumerate(ds.get("linkage_fields") or []):
            label = f"{name}: linkage_fields[{i}] ({lf.get('identifier')})"
            missing = [k for k in LINKAGE_KEYS if empty(lf.get(k))]
            if not r.check(not missing, f"{label} fields present", f"missing {missing}"):
                continue
            ex = str(lf["example"])
            if ex.startswith("UNVERIFIED"):
                continue
            ok = re.match(lf["regex"], ex) is not None
            norm = NORMALIZERS.get(lf["identifier"])
            if ok and norm is not None:
                try:
                    ok = norm(ex) == ex
                except ValueError:
                    ok = False
            r.check(ok, f"{label} example {ex[:40]!r} is in normal form")

    def sample(rel: str) -> Path:
        return root / "datasets" / "samples" / rel

    per_source: dict[str, dict[str, set[str]]] = {}
    try:
        per_source["dblp"] = ids_dblp(sample("dblp/dblp-sample.xml"))
        per_source["crossref"] = ids_jsonl(sample("crossref/crossref-works.jsonl"), "crossref")
        w = ids_jsonl(sample("openalex/openalex-works.jsonl"), "openalex-works")
        a = ids_jsonl(sample("openalex/openalex-authors.jsonl"), "openalex-authors")
        per_source["openalex"] = {k: w.get(k, set()) | a.get(k, set()) for k in set(w) | set(a)}
        orc: dict[str, set[str]] = {"orcid": set(), "doi": set()}
        for p in sorted(sample("orcid").glob("*.xml")):
            for k, v in ids_orcid(p).items():
                orc[k] |= v
        per_source["orcid"] = orc
    except (OSError, json.JSONDecodeError, KeyError) as err:
        r.check(False, "sample identifiers can be extracted", str(err))
        per_source = {}
    normalized: dict[str, dict[str, set[str]]] = {}
    for src, kinds in per_source.items():
        normalized[src] = {}
        for kind, values in kinds.items():
            if not values:
                continue
            fn = NORMALIZERS[kind]
            good, bad = set(), []
            for v in values:
                try:
                    good.add(fn(v))
                except ValueError:
                    bad.append(v)
            normalized[src][kind] = good
            r.check(not bad, f"{src}: all {len(values)} {kind} values normalise", f"bad {bad[:5]}")
    if normalized:
        doi_all = normalized["dblp"]["doi"] & normalized["crossref"]["doi"] & normalized["openalex"]["doi"]
        r.check(len(doi_all) >= 5, f"{len(doi_all)} DOIs shared by DBLP, Crossref and OpenAlex samples")
        doi_orcid = normalized["dblp"]["doi"] & normalized["orcid"]["doi"]
        r.check(len(doi_orcid) >= 3, f"{len(doi_orcid)} DOIs shared by DBLP and ORCID samples")
        orcid_all = normalized["dblp"]["orcid"] & normalized["openalex"]["orcid"] & normalized["orcid"]["orcid"]
        r.check(len(orcid_all) >= 3, f"{len(orcid_all)} ORCIDs shared by DBLP, OpenAlex and ORCID samples")

    # 8b. validator test vectors: these must agree with modules/core ExternalIds
    vectors = [
        ("doi", "https://doi.org/10.1234/a%zz", None),
        ("doi", "https://doi.org/10.1234/abc%0A", None),
        ("openalex_work", "http://openalex.org/W123", "W123"),
        ("openalex_author", "https://openalex.org/A0123", None),
    ]
    for kind, raw, want in vectors:
        try:
            got = NORMALIZERS[kind](raw)
        except ValueError:
            got = None
        r.check(got == want, f"normalizer vector {kind} {raw!r} -> {want!r}", f"got {got!r}")

    # 9. sample commands
    if not args.skip_commands:
        for name, ds in datasets.items():
            for cmd in get(ds, "validation.sample_commands") or []:
                res = subprocess.run(["bash", "-c", cmd], cwd=root, capture_output=True, text=True)
                r.check(res.returncode == 0, f"{name}: sample command `{cmd[:70]}`",
                        (res.stderr or res.stdout).strip()[:300])

    print()
    print(f"Unresolved questions ({len(questions)}):")
    for q in questions:
        fields = ", ".join(q.get("fields") or []) or "-"
        print(f"  {q.get('id')} [{q.get('escalate_to')}] fields: {fields}")
    print(f"UNVERIFIED values ({len(unverified)}):")
    for p in unverified:
        print(f"  {p}")
    print()
    print(f"RESULT: {'PASS' if r.failures == 0 else 'FAIL'} "
          f"({r.passes} passed, {r.failures} failed)")
    return 0 if r.failures == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
