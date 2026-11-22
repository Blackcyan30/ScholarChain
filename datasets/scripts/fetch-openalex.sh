#!/usr/bin/env bash
# Fetch OpenAlex snapshot parts or bounded API samples. Owner: dataset-engineer.
#
# Default: dry run. Prints what would be fetched and how big it is; fetches nothing.
#   --check-remote       also fetch the 672 KB snapshot manifest.json and print live sizes
#   --sample             fetch the sample works (by seed DOI) and authors (by seed ORCID)
#                        from the anonymous API into datasets/.work/openalex (24 calls)
#   --full --entity E    stream every JSONL part of entity E listed in the snapshot
#                        manifest straight into S3 (works is about 629 GiB); needs
#                        --dest s3://${RAW_BUCKET}/... and runs in a cloud job only
#   --max-files N        with --full, stop after N parts (bounded subset, a few GB)
#   --dest URI           cloud destination for --full (never a local path)
# Anonymous HTTPS reads of the public bucket; no AWS account or credentials are used.
# Each part is staged, its S3 size must equal the manifest content_length, then promoted;
# on a mismatch the staging key is deleted and the run fails.
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"

SNAPSHOT="2026-10-14"
MANIFEST_URL="https://openalex.s3.amazonaws.com/data/jsonl/manifest.json"
MANIFEST_BYTES=671964
MANIFEST_SHA256="2b3d611b3ec93912b7b655ee139310936048a689c0f3508052a73af03a6c453f"
SNAPSHOT_BYTES=755513952946
# entity:record_count:content_length:files, copied from manifest.json of ${SNAPSHOT}.
ENTITIES=(
  "works:464765485:675298563638:1898"
  "authors:101066311:74121890690:517"
  "institutions:143455:200441980:83"
  "sources:268629:364324898:136"
  "topics:4516:7130725:6"
)

mode="dry-run"; check_remote=0; entity=""; max_files=""; out=""; dest=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --dry-run) mode="dry-run" ;;
    --check-remote) check_remote=1 ;;
    --sample) mode="sample" ;;
    --full) mode="full" ;;
    --entity) entity="${2:?--entity needs a value}"; shift ;;
    --max-files) max_files="${2:?--max-files needs a value}"; shift ;;
    --dest) dest="${2:?--dest needs a value}"; shift ;;
    --out) out="${2:?--out needs a value}"; shift ;;
    -h|--help) sed -n '2,16p' "$0"; exit 0 ;;
    *) die "unknown argument: $1" ;;
  esac
  shift
done

plan() {
  echo "OpenAlex JSONL snapshot ${SNAPSHOT} (CC0 1.0), whole snapshot $(human_bytes "$SNAPSHOT_BYTES")"
  printf '  manifest %s (%s bytes)\n' "$MANIFEST_URL" "$MANIFEST_BYTES"
  local e name records bytes files
  for e in "${ENTITIES[@]}"; do
    IFS=: read -r name records bytes files <<<"$e"
    printf '  %-13s %10s records %5s parts %12s\n' "$name" "$records" "$files" "$(human_bytes "$bytes")"
  done
  echo "  --full would land in: s3://\${RAW_BUCKET}/openalex/snapshot_date=${SNAPSHOT}/ (via --dest), cloud only"
  echo "  --sample lands in:    ${WORK_DIR}/openalex (local cap $(human_bytes "$LOCAL_RUN_CAP_BYTES"))"
  echo "  --sample would fetch: 1 call per sample DOI + 1 per seed ORCID (24 now), under 1 MiB"
  if (( check_remote )); then
    require_cmd curl jq
    local tmp; tmp="$(mktemp -d)"
    curl_get "$MANIFEST_URL" "${tmp}/manifest.json"
    echo "  live manifest: date $(jq -r .date "${tmp}/manifest.json"), sha256 $(sha256_of "${tmp}/manifest.json")"
    jq -r '.entities[] | select(.entity|test("^(works|authors|institutions|sources|topics)$"))
      | "  live \(.entity): \(.record_count) records, \(.content_length) bytes"' "${tmp}/manifest.json"
    rm -rf "$tmp"
  fi
}

case "$mode" in
  dry-run)
    echo "DRY RUN: nothing is downloaded. Pass --sample or --full --entity E to fetch."
    plan
    ;;
  sample)
    plan
    run_uv_script "$(dirname "$0")/samples.py" fetch-openalex --work "${WORK_DIR}"
    enforce_local_cap "${WORK_DIR}/openalex"
    ;;
  full)
    [[ -z "$out" ]] || die "--full never writes locally; use --dest s3://..."
    require_cloud_dest "$dest"
    require_cloud_job
    require_cmd jq
    [[ -n "$entity" ]] || die "--full needs --entity (works, authors, institutions, sources, topics)"
    [[ -z "$max_files" || "$max_files" =~ ^[0-9]+$ ]] || die "--max-files must be an integer"
    dest="${dest%/}"
    plan
    tmp="$(mktemp -d)"   # the 672 KB manifest only; deleted on exit
    trap 'rm -rf "$tmp"; rm -f "$RUN_MARK"' EXIT
    curl_get "$MANIFEST_URL" "${tmp}/manifest.json"
    got="$(sha256_of "${tmp}/manifest.json" 2>/dev/null || sha256sum "${tmp}/manifest.json" | awk '{print $1}')"
    if [[ "$got" != "$MANIFEST_SHA256" ]]; then
      die "manifest.json changed (sha256 ${got}); a new snapshot is out, update the manifest first"
    fi
    n=0
    while IFS=$'\t' read -r url bytes; do
      [[ -n "$max_files" && "$n" -ge "$max_files" ]] && { log "stopped at --max-files ${max_files}"; break; }
      rel="${url#s3://openalex/}"
      cloud_stream "https://openalex.s3.amazonaws.com/${rel}" "${dest}/${rel}" "$bytes" "-" check-size
      n=$((n + 1))
    done < <(jq -r --arg e "$entity" \
      '.entities[] | select(.entity == $e) | .files[] | [.url, .meta.content_length] | @tsv' \
      "${tmp}/manifest.json")
    (( n > 0 )) || die "entity ${entity} not found in the manifest"
    log "streamed ${n} parts of ${entity} into ${dest}"
    ;;
esac
