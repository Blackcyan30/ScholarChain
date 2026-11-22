# Crossref schema notes

Owner: dataset-engineer.
Schema version in the manifest: `crossref-rest-works-2026-03`.
Docs: [public data file](https://www.crossref.org/services/metadata-retrieval/public-data-file/),
[tips for public data files](https://www.crossref.org/documentation/retrieve-metadata/rest-api/tips-for-using-public-data-files-and-plus-snapshots/).

## Public data file shape

- Distributed over BitTorrent: 35,909 files, 223,053,729,528 bytes in total, per the
  torrent metainfo (infohash `b5ee0e102689b3e67023dd024694c0f5f124646f`).
- File names seen in the metainfo are `N.jsonl.gz`; the release blog says the records are
  JSON Lines.
- Each record is expected to be the same object the REST API returns as `message` for
  `GET /works/{doi}`; this was not confirmed against a file of the torrent (Q-CR-2).

## Fields that matter for ScholarChain

| Field | Meaning | Notes |
|---|---|---|
| `DOI` | the DOI | bare and lowercase in all 20 samples; normalise anyway |
| `title[]` | title strings | array |
| `author[]` | authors in order | see the list below the table |
| `container-title[]` | venue | for example the DAC proceedings title |
| `issued`, `published` | `date-parts` arrays | year is `date-parts[0][0]` |
| `type` | `proceedings-article`, `proceedings`, `book-chapter`, ... | |
| `reference[]` | deposited references | facts per Crossref; may hold DOIs |
| `abstract` | JATS abstract | publisher or author copyright; removed from samples |
| `member`, `prefix`, `publisher` | depositor | |
| `relation` | typed links to other DOIs | only `is-part-of` in the samples, once |

Each `author[]` item has `given`, `family`, `sequence`, `affiliation[]` and, when the
publisher deposited one, `ORCID` (a URL) with `authenticated-orcid`.
`published-print` and `published-online` hold the same `date-parts` shape as `issued`.

## Observed gaps

- DOIs registered with DataCite (for example Zenodo `10.5281/zenodo.22115603`) are not in
  Crossref; the REST API answered HTTP 404.
- ORCIDs are present only when the publisher deposits them: of 20 sample records only
  `10.1145/3649329.3656250` (2024) has any, 8 author ORCIDs.

## Sample

`crossref/crossref-works.jsonl`: the `message` object for each seed DOI found in Crossref
(20 of 21), in seed order, with `abstract` removed.
