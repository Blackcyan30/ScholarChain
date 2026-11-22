#!/usr/bin/env bash
# Regenerate datasets/samples from the seed lists. Owner: dataset-engineer.
#
# Default: dry run. Prints every fetch it would make and its size bound; fetches nothing.
#   --run      fetch (bounded, cached under datasets/.work) and rebuild datasets/samples
#   --refresh  with --run, refetch API responses instead of reusing the cache
# Network bound for --run: one 8 MiB DBLP range request, one 13 KB DTD, and one API call
# per sample DOI or seed ORCID iD (48 small calls now). No AWS, nothing billed.
# After a rebuild, copy the printed bytes and sha256 values into the samples sections of
# datasets/dataset-manifest.yaml, then run datasets/scripts/validate-manifest.sh.
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
here="$(dirname "$0")"

mode="dry-run"; refresh=()
while [[ $# -gt 0 ]]; do
  case "$1" in
    --dry-run) mode="dry-run" ;;
    --run) mode="run" ;;
    --refresh) refresh=(--refresh) ;;
    -h|--help) sed -n '2,11p' "$0"; exit 0 ;;
    *) die "unknown argument: $1" ;;
  esac
  shift
done

seed_count() { grep -cv '^[[:space:]]*\(#\|$\)' "${here}/seeds/$1"; }
keys="$(seed_count dblp-keys.txt)"
orcids="$(seed_count orcid-ids.txt)"

if [[ "$mode" == "dry-run" ]]; then
  echo "DRY RUN: nothing is downloaded. Pass --run to fetch and rebuild the samples."
  echo "Seeds: ${keys} DBLP keys (seeds/dblp-keys.txt), ${orcids} ORCID iDs (seeds/orcid-ids.txt)"
  echo "Would fetch:"
  echo "  dblp      DTD (13134 bytes) + first 8388608 bytes (8.00 MiB) of dblp-2026-11-01.xml.gz"
  echo "  The DOIs are those of the seed records plus their parent proceedings records:"
  echo "  21 with the current seeds (one record carries two DOIs)."
  echo "  crossref  1 REST call per DOI (21), about 7 KB each"
  echo "  openalex  1 API call per DOI (21) + ${orcids} author calls, about 15 KB each"
  echo "  orcid     ${orcids} public API record calls, up to about 2.5 MB each before pruning"
  echo "Would write: datasets/samples/{dblp,crossref,openalex,orcid,linkage}/ (well under 5 MiB)"
  for s in dblp openalex crossref orcid; do
    echo "--- fetch-${s}.sh (dry run) ---"
    bash "${here}/fetch-${s}.sh"
  done
  exit 0
fi

require_cmd curl gzip shasum uv
bash "${here}/fetch-dblp.sh" --sample
run_uv_script "${here}/samples.py" select-dblp --work "${WORK_DIR}"
run_uv_script "${here}/samples.py" fetch-crossref --work "${WORK_DIR}" ${refresh[@]+"${refresh[@]}"}
run_uv_script "${here}/samples.py" fetch-openalex --work "${WORK_DIR}" ${refresh[@]+"${refresh[@]}"}
run_uv_script "${here}/samples.py" fetch-orcid --work "${WORK_DIR}" ${refresh[@]+"${refresh[@]}"}
run_uv_script "${here}/samples.py" build --work "${WORK_DIR}" --out "${DATASETS_DIR}/samples"
enforce_local_cap "${WORK_DIR}"
