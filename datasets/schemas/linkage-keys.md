# Linkage keys and their normal forms

Owner: dataset-engineer.
Executable form: `datasets/scripts/linkage_keys.py`.
Manifest form: `linkage_fields` of each entry in `datasets/dataset-manifest.yaml`.
The core stable ID functions (domain-engineer, `modules/core`) must agree with this page.
Observations below were made on 2026-11-21 (UTC) unless a line says otherwise.

## Evidence order

The spec's entity linkage policy puts exact identifiers first.
For ScholarChain the exact identifiers are DOI, ORCID iD, OpenAlex ID and DBLP record key.
A matching author name is never an identifier.

## DOI (DBLP, Crossref, OpenAlex, ORCID works)

Normal form: the bare DOI, `10.<registrant>/<suffix>`, with ASCII letters lowercased.
Steps, in order:

1. Trim surrounding whitespace.
2. Remove one resolver prefix, matched case-insensitively: `https://doi.org/`,
   `http://doi.org/`, `https://dx.doi.org/`, `http://dx.doi.org/`.
3. Only when step 2 removed a URL prefix, percent-decode the rest as UTF-8.
4. Otherwise remove a leading `doi:` scheme, case-insensitively, without decoding.
5. Lowercase ASCII `A-Z` only; leave every other character unchanged.
6. Require `^10\.[0-9]{4,9}(\.[0-9]+)*/\S+$`; anything else is not a DOI.

Example: `https://doi.org/10.1109/DAC18072.2020.9218722` becomes
`10.1109/dac18072.2020.9218722`.

Basis: Crossref states that DOI suffixes are case insensitive and that lowercase is better
for accessibility
([Crossref, constructing your DOIs](https://www.crossref.org/documentation/member-setup/constructing-your-dois/)).
Step 5 lowercases ASCII only, because case folding of non-ASCII DOI characters is not
settled by the sources fetched in this phase (unresolved question Q-LINK-1).

Observed source forms:

- DBLP: `<ee>` URL `https://doi.org/...`; in the first 8 MiB prefix of the release,
  3,788 of 83,373 doi.org links have uppercase letters, none use `http://` or `dx.`
  (`datasets/scripts/prefix_stats.py`, run on the cached prefix).
- DBLP: a doi.org link that is not a DOI is rejected by step 6; none occurs in the
  8 MiB prefix, so their frequency in the full release is UNVERIFIED.
- Crossref: `DOI` field, bare and lowercase in all 20 sample records.
- OpenAlex: `doi` field and `ids.doi` as `https://doi.org/...` URLs.
- OpenAlex keeps one primary `doi` per work; other DOIs of the same paper appear only in
  `locations[].landing_page_url`.
  Example: the DOI lookup of `10.1145/1065579.1065734` (DBLP `conf/dac/HoCCC05`) returns
  `W2126950153`, whose primary `doi` is `10.1109/dac.2005.193880`.
  A join on the primary `doi` alone misses such works.
- ORCID: `common:external-id-value` with `common:external-id-type` `doi`; the value is not
  guaranteed to be bare (normalise it the same way).

## ORCID iD (DBLP, ORCID, OpenAlex, Crossref)

Normal form: `0000-0000-0000-000X`, 16 characters in four hyphenated groups.
Steps: trim; remove one `https://orcid.org/` or `http://orcid.org/` prefix,
case-insensitively; uppercase a final `x`; require
`^[0-9]{4}-[0-9]{4}-[0-9]{4}-[0-9]{3}[0-9X]$`; require a valid check character.
Input without hyphens is rejected, not repaired.
Check character: ISO/IEC 7064 MOD 11-2 over the first 15 digits; value 10 is written `X`
([ORCID, format of the ORCID iD](https://support.orcid.org/hc/articles/360006897674);
that page answers automated clients with HTTP 403, so its text was read through search
results, see Q-LINK-2).
Empirical check: all 42,141 distinct DBLP ORCIDs in the first 8 MiB prefix match the
pattern and pass the check character (`datasets/scripts/prefix_stats.py`).
The rest of the release was not scanned; an invalid check character is rejected, not
repaired.

Observed source forms:

- DBLP: `orcid` attribute on `<author>`, bare form.
- ORCID API and public data file: `common:path` bare form, `common:uri` as
  `https://orcid.org/...`.
- OpenAlex: `authorships[].author.orcid` and author `orcid` as `https://orcid.org/...`.
- Crossref: `author[].ORCID` as `https://orcid.org/...` (8 occurrences in the samples),
  with `authenticated-orcid` true or false.

## OpenAlex IDs (OpenAlex)

Normal form: the short ID, one entity letter plus digits: `W2064053341`, `A5062800747`.
Steps: trim; remove `https://openalex.org/` or `http://openalex.org/` (case-insensitive) and an optional entity path
such as `works/`; uppercase the first letter; require `^[WASIPFGT][1-9][0-9]*$` (no leading zero, so one spelling per ID, as in core), and the
expected letter for the field.
Letters: W works, A authors, S sources, I institutions, P publishers, F funders, G awards,
T topics ([OpenAlex data docs](https://help.openalex.org/data/)).
The data emits `https://openalex.org/W...`; the docs call `https://openalex.org/works/W...`
canonical; both reduce to the same short ID.
OpenAlex says merged IDs usually redirect but are not a permanence promise, and advises
storing the DOI or ORCID next to the OpenAlex ID.

## DBLP record key (DBLP)

Normal form: the `key` attribute verbatim, case-sensitive, for example
`conf/dac/TsengLHS15`.
Required pattern (applied to samples): `^(?!homepages/)[a-z]+(/[^\s/]+)+$`.
The pattern needs two or more segments, so `ms/...` and `dblpnote/...` keys qualify.
Keys under `homepages/` are person keys, not record keys.
In 85,637 record start tags of the first 8 MiB prefix only letters, digits, `/` and `-`
occur (`datasets/scripts/prefix_stats.py`).
The rest of the release was not scanned, so the pattern is not proven for every key.
Whether `dblpnote/` records are kept is a parser policy, open as Q-DBLP-4.

## DBLP person key (DBLP)

Expected form: the `key` of a `<www>` person record under `homepages/`.
UNVERIFIED in this phase: person records sit near the end of the 1 GiB stream, past any
bounded prefix, and dblp.org person pages answer automated clients with a bot challenge.
No person record is in the samples (Q-DBLP-2).
DBLP author names carry a four-digit homonym suffix (`Bing Li 0005`); in the first 8 MiB prefix,
19,739 of 234,919 author elements have one (`prefix_stats.py`).
The suffixed name is a DBLP disambiguation label, not an external identifier.
The same person can appear under several names (`D. F. Wong 0001` and
`Martin D. F. Wong` share ORCID `0000-0001-8274-9688` in the samples).

## Keys deliberately not used as linkage keys

- ROR IDs appear in OpenAlex institutions and ORCID employments; their normal form was not
  verified at ror.org in this phase, so they are carried as attributes only.
- MAG IDs (`ids.mag` in OpenAlex) are legacy and not used.
- Crossref member IDs and ORCID put-codes are source-internal.
