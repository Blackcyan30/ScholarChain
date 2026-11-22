# OpenAlex schema notes

Owner: dataset-engineer.
Schema version in the manifest: `openalex-jsonl-2026-10-14`.
Docs: [snapshot](https://help.openalex.org/access/snapshot/),
[data model and ID scheme](https://help.openalex.org/data/).

## Snapshot shape

- Bucket root `s3://openalex` (HTTPS `https://openalex.s3.amazonaws.com/`), public.
- `data/jsonl/<entity>/updated_date=YYYY-MM-DD/part_NNNN.gz`: gzip JSON Lines, one entity
  per line; `data/parquet/` holds a second complete copy.
- `data/jsonl/manifest.json` is written last; per the bucket README its presence means the
  release is complete.
  It records `date`, `meta.record_count`, `meta.content_length` and, per entity, the file
  list with per-file `content_length` and `record_count`.
  It carries no checksum per file.
- `legacy-data/` is the frozen pre-2026 layout and is not updated (bucket README).

## Entities used and their keys

- works, key `id` (`W...`): `doi`, `locations[].landing_page_url` (doi.org only), `ids`,
  `title`, `publication_year`, `authorships`.
- authors, key `id` (`A...`): `orcid`, `ids.orcid`, `display_name`,
  `display_name_alternatives`, `last_known_institutions`.
- institutions, key `id` (`I...`): `ror`, `display_name`, `country_code`.
- sources, key `id` (`S...`): `issn_l`, `display_name`.
- topics, key `id` (`T...`): `display_name`, `subfield`, `field`, `domain`.

`authorships[]` per work: `author_position`, `author.id`, `author.orcid`,
`author.display_name`, `raw_author_name`, `institutions[]`, `raw_affiliation_strings`,
`raw_orcid` (added in the 2026-04-29 release per `RELEASE_NOTES.txt`).
`author.id` can be null (seen for the first author of `W2173213060`).

## Observed quirks

- One primary `doi` per work; alternate DOIs of the same paper sit in
  `locations[].landing_page_url` (see `linkage-keys.md`).
- Looking up the Zenodo version DOI `10.5281/zenodo.22115603` returned a work whose
  primary DOI is the concept DOI `10.5281/zenodo.22115602`.
- Display names may contain non-ASCII punctuation: `Yao‐Wen Chang` uses U+2010, not `-`.

## Samples

- `openalex/openalex-works.jsonl`: 20 works, one API lookup per seed DOI, deduplicated by
  `id`, with `abstract_inverted_index` removed.
- `openalex/openalex-authors.jsonl`: 3 authors looked up by seed ORCID.
- API objects come from `https://api.openalex.org`; the snapshot rows are expected to have
  the same shape, but this was not compared field by field (unresolved question
  Q-OA-3).
