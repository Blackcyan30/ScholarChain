# ScholarChain datasets

Owner: dataset-engineer.
The manifest `dataset-manifest.yaml` pins DBLP (seed) plus OpenAlex, Crossref and ORCID.
Every license, snapshot, size and checksum in it carries the URL where it was observed.

## Commands (run from the repository root)

| Command | What it does |
|---|---|
| `bash datasets/scripts/validate-manifest.sh` | validates the manifest and samples |
| `bash datasets/scripts/selftest-validate-manifest.sh` | tests the validator |
| `bash datasets/scripts/make-samples.sh` | dry run: lists every fetch and its size |
| `bash datasets/scripts/make-samples.sh --run` | bounded fetch, rebuilds `samples/` |
| `bash datasets/scripts/fetch-<source>.sh` | dry run for one source |
| `bash datasets/scripts/fetch-<source>.sh --check-remote` | also checks live sizes |
| `bash datasets/scripts/fetch-<source>.sh --full --dest s3://${RAW_BUCKET}/...` | whole corpus, cloud job only (`SCHOLARCHAIN_CLOUD_JOB=1`), refuses local disk |

Sources are `dblp`, `openalex`, `crossref` and `orcid`.
Every script is a dry run unless a flag asks for data.
Sample caches go to `datasets/.work/` and never enter git; a run writes at most 100 MiB
locally. Full corpora are never fetched to a laptop, only streamed into S3 by a cloud job.
Tools: bash, curl, gzip, shasum, jq, xmllint and uv (the validator pins `pyyaml==6.0.3`).

## Layout

- `samples/`: small committed samples that share real DOIs and ORCID iDs across sources;
  the redistribution basis of each file is in the manifest.
- `schemas/`: field notes per source and `linkage-keys.md` with identifier normal forms.
- `scripts/seeds/`: the DBLP keys and ORCID iDs the samples are built from.

## Changing a sample

Rebuilding from an unchanged cache is byte-identical.
A refetch (`--run --refresh`) may change bytes because the sources change.
Copy the new bytes and sha256 printed by `make-samples.sh --run` into the manifest, then
run the validator.
