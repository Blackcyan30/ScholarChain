#!/usr/bin/env bash
# Fetch the Crossref March 2026 public data file or bounded REST API samples.
# Owner: dataset-engineer.
#
# Default: dry run. Prints what would be fetched and how big it is; fetches nothing.
#   --check-remote   also fetch the 3.5 MiB .torrent metainfo and verify its sha256
#   --sample         fetch the seed DOIs from the public REST API into datasets/.work/crossref
#                    (21 calls with the current seeds, abstracts removed at build time)
#   --full           fetch the whole file (35909 parts, about 208 GiB) inside a cloud job
#                    only: aria2c over BitTorrent onto the job's scratch volume, then sync
#                    to S3 after gzip -t on every part; needs --dest s3://${RAW_BUCKET}/...; integrity comes from the
#                    torrent piece hashes
#   --dest URI       cloud destination for --full (never a local path)
# Optional: CROSSREF_MAILTO=<address> adds a mailto to the User-Agent (Crossref polite pool).
# Idempotent: aria2c resumes and re-checks pieces; the metainfo is re-verified by sha256.
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"

SNAPSHOT="2026-03"
TORRENT_URL="https://academictorrents.com/download/b5ee0e102689b3e67023dd024694c0f5f124646f.torrent"
TORRENT_BYTES=3697773
TORRENT_SHA256="05c50d80d51b5b8f26bbd9b48a2f3de74df4621a978c0fd3b555ec6a00e90f1f"
INFOHASH="b5ee0e102689b3e67023dd024694c0f5f124646f"
PAYLOAD_BYTES=223053729528
PAYLOAD_FILES=35909

mode="dry-run"; check_remote=0; out=""; dest=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --dry-run) mode="dry-run" ;;
    --check-remote) check_remote=1 ;;
    --sample) mode="sample" ;;
    --full) mode="full" ;;
    --dest) dest="${2:?--dest needs a value}"; shift ;;
    --out) out="${2:?--out needs a value}"; shift ;;
    -h|--help) sed -n '2,17p' "$0"; exit 0 ;;
    *) die "unknown argument: $1" ;;
  esac
  shift
done

plan() {
  echo "Crossref public data file ${SNAPSHOT} (DOI 10.13003/nggf-vt1j)"
  printf '  torrent  %s (%s bytes, sha256 %s)\n' "$TORRENT_URL" "$TORRENT_BYTES" "$TORRENT_SHA256"
  printf '  payload  %s files, %s bytes (%s), infohash %s\n' \
    "$PAYLOAD_FILES" "$PAYLOAD_BYTES" "$(human_bytes "$PAYLOAD_BYTES")" "$INFOHASH"
  echo "  --full would land in: s3://\${RAW_BUCKET}/crossref/snapshot_date=2026-03-17/ (via --dest), cloud only"
  echo "  --sample lands in:    ${WORK_DIR}/crossref (local cap $(human_bytes "$LOCAL_RUN_CAP_BYTES"))"
  echo "  --sample would fetch: 1 REST call per sample DOI (21 with the current seeds), under 1 MiB"
  if (( check_remote )); then
    local tmp; tmp="$(mktemp -d)"
    curl_get "$TORRENT_URL" "${tmp}/meta.torrent"
    local got; got="$(sha256_of "${tmp}/meta.torrent")"
    echo "  live torrent metainfo: $(file_bytes "${tmp}/meta.torrent") bytes, sha256 ${got}"
    [[ "$got" == "$TORRENT_SHA256" ]] && echo "  metainfo matches the manifest" \
      || echo "  WARNING: metainfo differs from the manifest"
    rm -rf "$tmp"
  fi
}

case "$mode" in
  dry-run)
    echo "DRY RUN: nothing is downloaded. Pass --sample or --full to fetch."
    plan
    ;;
  sample)
    plan
    run_uv_script "$(dirname "$0")/samples.py" fetch-crossref --work "${WORK_DIR}"
    enforce_local_cap "${WORK_DIR}/crossref"
    ;;
  full)
    [[ -z "$out" ]] || die "--full never writes locally; use --dest s3://..."
    require_cloud_dest "$dest"
    require_cloud_job
    require_cmd aria2c
    dest="${dest%/}"
    plan
    scratch="$(mktemp -d)"   # cloud-job scratch volume, removed on exit
    trap 'rm -rf "$scratch"; rm -f "$RUN_MARK"' EXIT
    fetch_verified "$TORRENT_URL" "${scratch}/crossref-${SNAPSHOT}.torrent" "$TORRENT_BYTES" "-"
    [[ "$(sha256_of "${scratch}/crossref-${SNAPSHOT}.torrent")" == "$TORRENT_SHA256" ]] \
      || die "torrent metainfo sha256 mismatch"
    aria2c --dir="${scratch}/payload" --seed-time=0 --check-integrity=true --continue=true \
      "${scratch}/crossref-${SNAPSHOT}.torrent"
    # Added over the torrent piece hashes: every .jsonl.gz must be a complete gzip stream.
    bad=0
    while IFS= read -r -d '' f; do
      gzip -t "$f" || { log "gzip integrity failure: $f"; bad=$((bad + 1)); }
    done < <(find "${scratch}/payload" -type f -name '*.jsonl.gz' -print0)
    (( bad == 0 )) || die "${bad} payload files failed gzip -t; nothing synced to S3"
    aws s3 sync "${scratch}/payload" "$dest"
    ;;
esac
