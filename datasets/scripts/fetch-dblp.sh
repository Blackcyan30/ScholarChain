#!/usr/bin/env bash
# Fetch the pinned DBLP monthly XML release and its DTD. Owner: dataset-engineer.
#
# Default: dry run. Prints what would be fetched and how big it is; fetches nothing.
#   --check-remote     also send HEAD requests and print the live sizes (no body download)
#   --sample           fetch only the DTD and the first --max-bytes of the release (bounded)
#   --max-bytes N      sample prefix size in bytes (default 8388608, ceiling 33554432);
#                      the whole local output (prefix plus its decompressed copy) stays
#                      under the 100 MiB per-run cap
#   --full             stream the whole release (about 1.04 GiB) plus DTD straight into S3;
#                      needs --dest s3://${RAW_BUCKET}/... and runs in a cloud job only
#   --dest URI         cloud destination for --full (never a local path)
#   --out DIR          local folder for --sample only (default datasets/.work/dblp)
# Idempotent: files already present with the recorded size and MD5 are kept.
# Values below must match datasets/dataset-manifest.yaml (validate-manifest.sh checks this).
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"

SNAPSHOT="2026-11-01"
RELEASE_URL="https://drops.dagstuhl.de/storage/artifacts/dblp/xml/2026/dblp-2026-11-01.xml.gz"
RELEASE_BYTES=1116142729
RELEASE_MD5="18ad5db59592406ec74289975c4b44cb"
DTD_URL="https://drops.dagstuhl.de/storage/artifacts/dblp/xml/2023/dblp-2023-06-28.dtd"
DTD_BYTES=13134
DTD_MD5="96e4283e71886dec2173718957293648"
DTD_SHA256="03ec35cb34a4227572a0e89da407b06b6e44a6cc23e19cabc3b49b702a5f897d"

mode="dry-run"; check_remote=0; max_bytes=$((8 * 1024 * 1024)); out=""; dest=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --dry-run) mode="dry-run" ;;
    --check-remote) check_remote=1 ;;
    --sample) mode="sample" ;;
    --full) mode="full" ;;
    --max-bytes) max_bytes="${2:?--max-bytes needs a value}"; shift ;;
    --dest) dest="${2:?--dest needs a value}"; shift ;;
    --out) out="${2:?--out needs a value}"; shift ;;
    -h|--help) sed -n '2,17p' "$0"; exit 0 ;;
    *) die "unknown argument: $1" ;;
  esac
  shift
done

[[ "$max_bytes" =~ ^[0-9]+$ ]] || die "--max-bytes must be an integer"
(( max_bytes <= SAMPLE_BYTE_CEILING )) || die "--max-bytes above ceiling ${SAMPLE_BYTE_CEILING}"

plan() {
  echo "DBLP monthly release ${SNAPSHOT} (DOI 10.4230/dblp.xml.${SNAPSHOT}, CC0 1.0)"
  printf '  %-8s %s\n' "release" "$RELEASE_URL"
  printf '  %-8s %s bytes (%s), md5 %s\n' "" "$RELEASE_BYTES" "$(human_bytes "$RELEASE_BYTES")" "$RELEASE_MD5"
  printf '  %-8s %s\n' "dtd" "$DTD_URL"
  printf '  %-8s %s bytes (%s), md5 %s\n' "" "$DTD_BYTES" "$(human_bytes "$DTD_BYTES")" "$DTD_MD5"
  echo "  --sample would fetch: DTD plus the first ${max_bytes} bytes ($(human_bytes "$max_bytes")) of the release"
  echo "  --full would fetch:   $(human_bytes $((RELEASE_BYTES + DTD_BYTES))) in total, cloud only"
  echo "  --sample lands in:    ${WORK_DIR}/dblp (local cap $(human_bytes "$LOCAL_RUN_CAP_BYTES"))"
  echo "  --full would land in: s3://\${RAW_BUCKET}/dblp/snapshot_date=${SNAPSHOT}/ (via --dest)"
  if (( check_remote )); then
    echo "  live HEAD sizes: release $(remote_bytes "$RELEASE_URL") bytes, dtd $(remote_bytes "$DTD_URL") bytes"
  fi
}

case "$mode" in
  dry-run)
    echo "DRY RUN: nothing is downloaded. Pass --sample or --full to fetch."
    plan
    ;;
  sample)
    require_cmd curl gzip shasum
    out="${out:-${WORK_DIR}/dblp}"; mkdir -p "$out"
    plan
    fetch_verified "$DTD_URL" "${out}/dblp-2023-06-28.dtd" "$DTD_BYTES" "$DTD_MD5"
    [[ "$(sha256_of "${out}/dblp-2023-06-28.dtd")" == "$DTD_SHA256" ]] || die "DTD sha256 mismatch"
    prefix="${out}/dblp-${SNAPSHOT}.head-${max_bytes}.xml.gz"
    if [[ -f "$prefix" && "$(file_bytes "$prefix")" == "$max_bytes" ]]; then
      log "kept existing $prefix"
    else
      log "fetching bytes 0-$((max_bytes - 1)) of the release (HTTP range request)"
      curl_get "$RELEASE_URL" "$prefix" --range "0-$((max_bytes - 1))"
      [[ "$(file_bytes "$prefix")" == "$max_bytes" ]] || die "range fetch returned the wrong size"
    fi
    # A truncated gzip stream decompresses up to the cut and then reports an error; expected.
    # Bound the decompressed copy so the run stays under the local cap.
    gzip -dc "$prefix" 2>/dev/null | head -c $((LOCAL_RUN_CAP_BYTES - 2 * max_bytes - DTD_BYTES)) >"${prefix%.xml.gz}.xml" || true
    enforce_local_cap "$out"
    log "prefix decompressed to ${prefix%.gz} ($(human_bytes "$(file_bytes "${prefix%.gz}")"))"
    ;;
  full)
    [[ -z "$out" ]] || die "--full never writes locally; --out is for --sample only, use --dest s3://..."
    require_cloud_dest "$dest"
    require_cloud_job
    dest="${dest%/}"
    plan
    cloud_stream "$DTD_URL" "${dest}/dblp-2023-06-28.dtd" "$DTD_BYTES" "$DTD_MD5"
    cloud_stream "$RELEASE_URL" "${dest}/dblp-${SNAPSHOT}.xml.gz" "$RELEASE_BYTES" "$RELEASE_MD5"
    log "streamed; record the sha256 (aws s3api head-object checksum or a cloud-side hash) in the manifest"
    ;;
esac
