# DBLP XML schema notes

Owner: dataset-engineer.
Schema version in the manifest: `dblp-dtd-2023-06-28`.
Authoritative schema: `dblp-2023-06-28.dtd` (DOI 10.4230/dblp.xml.dtd.2023-06-28), copied
into `datasets/samples/dblp/` with sha256
`03ec35cb34a4227572a0e89da407b06b6e44a6cc23e19cabc3b49b702a5f897d`.
Change log: [dblp.org/xml/CHANGES.txt](https://dblp.org/xml/CHANGES.txt).

## File shape

- One XML document, `<dblp>` root, about 1.04 GiB gzip-compressed for the 2026-11-01
  release.
- Declared encoding `ISO-8859-1`; non-ASCII characters are written as character entities
  that the DTD defines (65 named entities, for example `&ouml;`).
  A parser must load the DTD or entity resolution fails.
- The release names its DTD by file name: `<!DOCTYPE dblp SYSTEM "dblp-2023-06-28.dtd">`.
- Records follow each other without newlines between them
  (`</incollection><incollection ...>`), so line-based splitting is wrong.
- Stream order is by section, not by key: `reference/`, `ms/`, `data/`, `dblpnote/`,
  `series/`, `conf/` came first in the first 8 MiB prefix.
- No `homepages/` record appeared in that prefix (`datasets/scripts/prefix_stats.py`).

## Record elements

`article`, `inproceedings`, `proceedings`, `book`, `incollection`, `phdthesis`,
`mastersthesis`, `www`, `data` share the field list:
`author editor title booktitle pages year address journal volume number month url ee cdrom
cite publisher note crossref isbn series school chapter publnr stream rel`.
`person` is declared separately.
Record attributes used downstream: `key` (unique record key), `mdate` (last modification
date), `publtype` (for example `encyclopedia`).

## Fields that matter for ScholarChain

| Element | Meaning | Notes |
|---|---|---|
| `@key` | DBLP record key | linkage key, verbatim, see `linkage-keys.md` |
| `author` | author name, document order | may carry `orcid`; may have a homonym suffix |
| `author/@orcid` | ORCID iD | bare form; one observed value fails its check digit |
| `title` | title | mixed content (`sub`, `sup`, `i`, `tt`, `ref`) |
| `year` | publication year | four digits |
| `booktitle`, `journal` | venue label | free text; `stream` is the structured venue |
| `stream` | venue stream key | added 2023-05-10, for example `streams/repo/zenodo` |
| `ee` | electronic edition URL | DOIs appear as `https://doi.org/...` URLs; may repeat |
| `ee/@type` | for example `oa` | open access marker |
| `crossref` | key of the parent proceedings record | used to join papers to proceedings |
| `rel` | relation to another record | `type`, `uri`, `label`, `sort` attributes |
| `url` | DBLP table-of-contents path | internal |

## Sample

`datasets/samples/dblp/dblp-sample.xml` holds 25 records copied byte for byte from the
first 8 MiB (compressed) of `dblp-2026-11-01.xml.gz`: the 17 seeds in
`datasets/scripts/seeds/dblp-keys.txt` and the 8 parent proceedings records found in that
prefix, in stream order.
It validates against the DTD: `xmllint --noout --valid` from its folder.
It contains no `www` person record (unresolved question Q-DBLP-2).

## Bounded subsets (cloud producer)

`datasets/scripts/fetch-dblp-subset.sh` streams the pinned release through
`datasets/scripts/dblp_subset.py` through a scratch file in the cloud job (at most 256 MiB, removed on every exit) into S3
and keeps only the first N complete works
(`integrated-100k` = 102,000, `burst-250k` = 255,000: the floors of 100,000 and 250,000 plus a
2% margin for Hadoop rejects) in stream order.
The prolog and DOCTYPE are copied verbatim, entities stay as written (the Hadoop parser
replaces them from its bundled table), each record is followed by one newline and the
document is closed with `</dblp>`.
Run on the committed sample it reproduces the sample byte for byte (sha256 `60070d17...`).
A producer manifest (`snapshot_label`, `source_uri`, `source_sha256`, `subset_rule`,
`works`, `records`, `bytes`, `sha256`, `s3_key`) is written next to the XML, last.
The XML is uploaded once with `put-object --checksum-algorithm SHA256 --checksum-sha256
--if-none-match '*'` to its final key (S3 keeps a FULL_OBJECT SHA-256 only for a single PUT,
which the launcher verifies); `head-object --checksum-mode ENABLED` must confirm it before
the manifest is written.
Output above 256 MiB, or any bound above the 5 GiB PUT limit, is refused.
No enrichment is included.
