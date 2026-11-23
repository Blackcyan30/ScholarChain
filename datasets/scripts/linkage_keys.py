"""Source identifier normal forms for ScholarChain linkage. Owner: dataset-engineer.

These functions are the executable statement of the normal forms recorded under
linkage_fields in datasets/dataset-manifest.yaml and in datasets/schemas/linkage-keys.md.
They are used by samples.py and validate_manifest.py only; the runtime implementation of
stable IDs lives in modules/core (domain-engineer) and must agree with these rules.
Standard library only.
"""

from __future__ import annotations

import re
import urllib.parse

# DOI ------------------------------------------------------------------------------------
# Crossref: "Suffixes are case insensitive, so 10.1006/abc is the same in the system as
# 10.1006/ABC" (https://www.crossref.org/documentation/member-setup/constructing-your-dois/).
_OPENALEX_URL_PREFIXES = ("https://openalex.org/", "http://openalex.org/")
_PCT_BAD = re.compile(r"%(?![0-9A-Fa-f]{2})")
_DOI_URL_PREFIXES = (
    "https://doi.org/",
    "http://doi.org/",
    "https://dx.doi.org/",
    "http://dx.doi.org/",
)
_DOI_SCHEME_PREFIX = "doi:"
DOI_REGEX = re.compile(r"^10\.[0-9]{4,9}(\.[0-9]+)*/\S+$")
_ASCII_UPPER = str.maketrans("ABCDEFGHIJKLMNOPQRSTUVWXYZ", "abcdefghijklmnopqrstuvwxyz")
_ASCII_LOWER = str.maketrans("abcdefghijklmnopqrstuvwxyz", "ABCDEFGHIJKLMNOPQRSTUVWXYZ")


def _fold(s: str) -> str:
    """Lowercase A-Z only, one character in and one out, like core's startsWithAsciiCi.

    str.lower() is not used: it maps U+212A (Kelvin sign) to "k" and U+0130 to two
    characters, so a non-ASCII input could match an ASCII prefix or shift the slice.
    """
    return s.translate(_ASCII_UPPER)


def _upper_first(s: str) -> str:
    """Uppercase an ASCII first letter only (str.upper() maps U+017F and U+0131 to S and I)."""
    return s[:1].translate(_ASCII_LOWER) + s[1:]


def normalize_doi(raw: str) -> str:
    """Return the DOI normal form or raise ValueError.

    1. Trim surrounding whitespace.
    2. Remove one leading resolver prefix, matched case-insensitively:
       https://doi.org/, http://doi.org/, https://dx.doi.org/, http://dx.doi.org/.
       Only when such a URL prefix was removed, percent-decode the remainder (UTF-8).
       Otherwise remove a leading "doi:" scheme, case-insensitively, without decoding.
    3. Lowercase ASCII letters A-Z only; other characters are kept as they are.
    4. The result must match DOI_REGEX: "10." registrant code, "/", non-empty suffix
       without whitespace.
    """
    s = raw.strip()
    low = _fold(s)
    for prefix in _DOI_URL_PREFIXES:
        if low.startswith(prefix):
            body = s[len(prefix):]
            if _PCT_BAD.search(body):
                raise ValueError(f"malformed percent-encoding in a DOI URL: {raw!r}")
            s = urllib.parse.unquote(body, encoding="utf-8", errors="strict")
            break
    else:
        if low.startswith(_DOI_SCHEME_PREFIX):
            s = s[len(_DOI_SCHEME_PREFIX):]
    s = s.translate(_ASCII_UPPER)
    if not DOI_REGEX.fullmatch(s):
        raise ValueError(f"not a DOI: {raw!r}")
    return s


# ORCID ----------------------------------------------------------------------------------
# Format: 16 characters in four hyphenated groups; the last is an ISO/IEC 7064 MOD 11-2
# check character, 0-9 or X (https://support.orcid.org/hc/articles/360006897674).
ORCID_REGEX = re.compile(r"^[0-9]{4}-[0-9]{4}-[0-9]{4}-[0-9]{3}[0-9X]$")
_ORCID_URL_PREFIXES = ("https://orcid.org/", "http://orcid.org/")


def orcid_check_char(first15: str) -> str:
    """ISO/IEC 7064 MOD 11-2 check character for the first 15 digits."""
    total = 0
    for ch in first15:
        total = (total + int(ch)) * 2
    result = (12 - total % 11) % 11
    return "X" if result == 10 else str(result)


def normalize_orcid(raw: str) -> str:
    """Return the ORCID normal form 0000-0000-0000-000X or raise ValueError.

    1. Trim whitespace. 2. Remove one leading https://orcid.org/ or http://orcid.org/,
    case-insensitively. 3. Uppercase a final "x". 4. Require ORCID_REGEX (hyphens are
    required; unhyphenated input is rejected, not repaired). 5. Require a valid check
    character.
    """
    s = raw.strip()
    low = _fold(s)
    for prefix in _ORCID_URL_PREFIXES:
        if low.startswith(prefix):
            s = s[len(prefix):]
            break
    if s.endswith("x"):
        s = s[:-1] + "X"
    if not ORCID_REGEX.fullmatch(s):
        raise ValueError(f"not an ORCID iD: {raw!r}")
    digits = s.replace("-", "")
    if orcid_check_char(digits[:15]) != digits[15]:
        raise ValueError(f"ORCID check character mismatch: {raw!r}")
    return s


# OpenAlex -------------------------------------------------------------------------------
# "W for works, A for authors, S for sources, I for institutions, P for publishers,
# F for funders, G for awards, T for topics" (https://help.openalex.org/data/).
OPENALEX_REGEX = re.compile(r"^[WASIPFGT][1-9][0-9]*$")
_OPENALEX_PATHS = (
    "works/", "authors/", "sources/", "institutions/",
    "publishers/", "funders/", "awards/", "topics/",
)


def normalize_openalex(raw: str, kind: str | None = None) -> str:
    """Return the short OpenAlex ID such as W2064053341, or raise ValueError.

    1. Trim whitespace. 2. Remove a leading https://openalex.org/ or http://openalex.org/ (case-insensitive) and,
    if present, one entity path segment such as works/. 3. Uppercase the first letter.
    4. Require OPENALEX_REGEX, and when kind is given ("W", "A", ...), that prefix.
    """
    s = raw.strip()
    prefix = next((p for p in _OPENALEX_URL_PREFIXES if _fold(s).startswith(p)), None)
    if prefix:
        s = s[len(prefix):]
        for path in _OPENALEX_PATHS:
            if _fold(s).startswith(path):
                s = s[len(path):]
                break
    s = _upper_first(s)
    if not OPENALEX_REGEX.fullmatch(s) or (kind is not None and not s.startswith(kind)):
        raise ValueError(f"not an OpenAlex {kind or ''} ID: {raw!r}")
    return s


# DBLP -----------------------------------------------------------------------------------
# Record keys are taken verbatim from the key attribute (case-sensitive). The rule: two or
# more "/"-separated segments, none empty, no whitespace, and not a homepages/ person key
# (those are dblp_person_key). In 85,637 keys of the first 8 MiB of
# dblp-2026-11-01.xml.gz (prefix_stats.py) only letters, digits, "/" and "-" occur; the rule is broader on
# purpose so that the T5a 2-segment keys (ms/..., dblpnote/...) are not rejected.
DBLP_KEY_REGEX = re.compile(r"^(?!homepages/)[a-z]+(/[^\s/]+)+$")


def normalize_dblp_key(raw: str) -> str:
    """Return the DBLP record key unchanged after trimming, or raise ValueError."""
    s = raw.strip()
    if not DBLP_KEY_REGEX.fullmatch(s):
        raise ValueError(f"not a DBLP record key: {raw!r}")
    return s


NORMALIZERS = {
    "doi": normalize_doi,
    "orcid": normalize_orcid,
    "openalex_work": lambda s: normalize_openalex(s, "W"),
    "openalex_author": lambda s: normalize_openalex(s, "A"),
    "dblp_key": normalize_dblp_key,
}
