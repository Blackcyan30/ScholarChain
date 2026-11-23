"""Python side of the core vs linkage_keys.py normalizer agreement contract (P04-T4).

Owner: test-engineer. Run by NormalizerAgreementContractSuite as
    python3 -I -B tests/contracts/python/normalizer_oracle.py <linkage_keys.py> <in> <out>
never by hand in normal use. Standard library only, no network.

Input file: UTF-8 JSON {"cases": [{"kind": ..., "input": ...}, ...]}.
Output file: UTF-8 JSON (ASCII-escaped) with the Python version, the unicodedata version and
one result per case, in input order: {"ok": true, "value": ...} or
{"ok": false, "error": "<exception type>: <message>"}.

Kinds:
- doi, orcid, openalex_W, openalex_A, openalex_any, dblp_key: the functions of
  datasets/scripts/linkage_keys.py, loaded from the given path without touching sys.path.
- text: a reference of the documented core text rule (modules/core/MODULE.md, "Text
  normalization"), because linkage_keys.py has no name or title normalizer.
- category: the Unicode general category of each code point of the input, so the suite
  can tell a Unicode table version skew between the two runtimes from a normalizer defect.
"""

import importlib.util
import json
import sys
import unicodedata


def load_linkage_keys(path):
    spec = importlib.util.spec_from_file_location("scholarchain_linkage_keys", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def reference_text(s):
    """NFKD, remove \\p{M}, lowercase, each run of [^\\p{L}\\p{N}] to one space, trim."""
    decomposed = unicodedata.normalize("NFKD", s)
    unmarked = "".join(c for c in decomposed if not unicodedata.category(c).startswith("M"))
    lowered = unmarked.lower()
    out = []
    in_run = False
    for c in lowered:
        if unicodedata.category(c)[0] in ("L", "N"):
            out.append(c)
            in_run = False
        elif not in_run:
            out.append(" ")
            in_run = True
    return "".join(out).strip(" ")


def categories(s):
    return " ".join(unicodedata.category(c) for c in s)


def main(argv):
    if len(argv) != 4:
        sys.stderr.write("usage: normalizer_oracle.py <linkage_keys.py> <in.json> <out.json>\n")
        return 2
    lk = load_linkage_keys(argv[1])
    functions = {
        "doi": lk.normalize_doi,
        "orcid": lk.normalize_orcid,
        "openalex_W": lambda s: lk.normalize_openalex(s, "W"),
        "openalex_A": lambda s: lk.normalize_openalex(s, "A"),
        "openalex_any": lambda s: lk.normalize_openalex(s, None),
        "dblp_key": lk.normalize_dblp_key,
        "text": reference_text,
        "category": categories,
    }
    with open(argv[2], "rb") as f:
        request = json.loads(f.read().decode("utf-8"))
    results = []
    for case in request["cases"]:
        fn = functions[case["kind"]]
        try:
            results.append({"ok": True, "value": fn(case["input"])})
        except ValueError as e:  # includes UnicodeDecodeError from strict percent-decoding
            results.append({"ok": False, "error": f"{type(e).__name__}: {e}"})
    response = {
        "python": sys.version.split()[0],
        "unidata": unicodedata.unidata_version,
        "results": results,
    }
    with open(argv[3], "wb") as f:
        f.write(json.dumps(response, ensure_ascii=True).encode("ascii"))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
