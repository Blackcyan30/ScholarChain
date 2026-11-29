# P15-B1-DATASET producer manifest (JSON, written next to the XML, last)

Fields, in this order, exactly these nine:

| Field | Value |
|---|---|
| `snapshot_label` | `2026-11-01` |
| `source_uri` | official release URL or the s3:// copy that was streamed |
| `source_sha256` | sha256 of the pinned full file, else `UNVERIFIED: not published for the release` (only MD5 `18ad5db59592406ec74289975c4b44cb` is published; pass `--source-sha256` once recorded) |
| `subset_rule` | `integrated-100k` or `burst-250k` (a test-only run writes `custom-<N>`) |
| `works` | works copied (article, inproceedings, proceedings, book, incollection, phdthesis, mastersthesis) |
| `records` | all complete records copied (works plus data/www/person before the Nth work) |
| `bytes` | size of the produced XML |
| `sha256` | sha256 of the produced XML |
| `s3_key` | key of the XML in the raw bucket |

Keys: `dblp-subset/snapshot_date=2026-11-01/<bound>/dblp-2026-11-01.<bound>.xml` and
`...<bound>.manifest.json` under `${RAW_BUCKET}`. The manifest key appears last, so its
presence means the XML was promoted. The XML sits at `<key>.staging` until then.
Bounds: integrated-100k = 100000, burst-250k = 250000. Exit 2 if the source ends early.
