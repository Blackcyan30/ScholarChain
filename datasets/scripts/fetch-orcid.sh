#!/usr/bin/env bash
# Fetch the ORCID Public Data File 2026 or bounded public API samples.
# Owner: dataset-engineer.
#
# Default: dry run. Prints what would be fetched and how big it is; fetches nothing.
#   --check-remote   also query the figshare article API (one small JSON call)
#   --sample         fetch the seed ORCID records from the public API into datasets/.work/orcid
#                    (3 calls); records are privacy-pruned when samples are built
#   --full           stream all 12 archives (about 271 GiB) straight into S3 with MD5
#                    checks; needs --dest s3://${RAW_BUCKET}/... and runs in a cloud job only
#   --summaries-only with --full, stream only ORCID_2026_10_summaries.tar.gz (53.4 GiB)
#   --dest URI       cloud destination for --full (never a local path)
# Optional: ORCID_PUBLIC_TOKEN=<token> sends a public API bearer token (see the manifest
# unresolved question on anonymous public API use).
# Idempotent: archives already present with the recorded size and MD5 are kept.
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"

SNAPSHOT="ORCID_2026_10"
ARTICLE_URL="https://orcid.figshare.com/articles/dataset/ORCID_Public_Data_File_2026/34697766"
ARTICLE_API="https://api.figshare.com/v2/articles/34697766"
TOTAL_BYTES=290958772512
# name:bytes:md5:download_url, copied from the figshare article API on 2026-11-21.
FILES=(
  "ORCID_2026_10_activities_0.tar.gz:22873370376:b4408eaed823afbd42d6a800b01c821c:https://ndownloader.figshare.com/files/70335732"
  "ORCID_2026_10_activities_1.tar.gz:20750970476:17fd95ff1cd557902e219e6e5e1c3f9c:https://ndownloader.figshare.com/files/70342284"
  "ORCID_2026_10_activities_2.tar.gz:20472804989:21c7be85e944d8a0a9580e29c617cdaa:https://ndownloader.figshare.com/files/70342578"
  "ORCID_2026_10_activities_3.tar.gz:21754893809:c350088e3653d51ff7f39467bf338bb1:https://ndownloader.figshare.com/files/70335711"
  "ORCID_2026_10_activities_4.tar.gz:22288197758:483d5a5c63bc5ec8f8bf88d0d92e41bd:https://ndownloader.figshare.com/files/70335720"
  "ORCID_2026_10_activities_5.tar.gz:21736843783:99ebd6b33c5d6ed39cbd62fae7550c89:https://ndownloader.figshare.com/files/70346007"
  "ORCID_2026_10_activities_6.tar.gz:20123581975:87a4b05d567436110b01b916a8c119fa:https://ndownloader.figshare.com/files/70335660"
  "ORCID_2026_10_activities_7.tar.gz:21116685124:378338721f5d913cb231a0fee0bb114e:https://ndownloader.figshare.com/files/70342662"
  "ORCID_2026_10_activities_8.tar.gz:20418791870:3d14bdda9e5ebb8c94b0701c99c9bb7f:https://ndownloader.figshare.com/files/70335666"
  "ORCID_2026_10_activities_9.tar.gz:21591658921:54f6739ed5de832fc32b79df6a39daf6:https://ndownloader.figshare.com/files/70342671"
  "ORCID_2026_10_activities_X.tar.gz:20540018885:ba665d7d3471ac873d1d7b4ed93d3a1f:https://ndownloader.figshare.com/files/70335672"
  "ORCID_2026_10_summaries.tar.gz:57290954546:a55a16fe0b292bda03cc6016546c8984:https://ndownloader.figshare.com/files/70342863"
)

mode="dry-run"; check_remote=0; summaries_only=0; out=""; dest=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --dry-run) mode="dry-run" ;;
    --check-remote) check_remote=1 ;;
    --sample) mode="sample" ;;
    --full) mode="full" ;;
    --summaries-only) summaries_only=1 ;;
    --dest) dest="${2:?--dest needs a value}"; shift ;;
    --out) out="${2:?--out needs a value}"; shift ;;
    -h|--help) sed -n '2,17p' "$0"; exit 0 ;;
    *) die "unknown argument: $1" ;;
  esac
  shift
done

selected() {
  local f
  for f in "${FILES[@]}"; do
    if (( summaries_only )) && [[ "$f" != *_summaries.tar.gz:* ]]; then continue; fi
    printf '%s\n' "$f"
  done
}

plan() {
  echo "ORCID Public Data File 2026, ${SNAPSHOT} (DOI 10.23640/07243.34697766.v1, CC0 1.0)"
  echo "  article ${ARTICLE_URL}"
  local total=0 name bytes md5 url
  while IFS=: read -r name bytes md5 url; do
    printf '  %-36s %12s  md5 %s\n' "$name" "$(human_bytes "$bytes")" "$md5"
    total=$((total + bytes))
  done < <(selected)
  if (( ! summaries_only && total != TOTAL_BYTES )); then
    die "file list sums to ${total} bytes, manifest says ${TOTAL_BYTES}"
  fi
  echo "  --full would fetch: $(human_bytes "$total") (${total} bytes)"
  echo "  --full would land in: s3://\${RAW_BUCKET}/orcid/snapshot_date=2026-10-22/ (via --dest), cloud only"
  echo "  --sample lands in:    ${WORK_DIR}/orcid (local cap $(human_bytes "$LOCAL_RUN_CAP_BYTES"))"
  echo "  --sample would fetch: 3 public API record calls, about 7 MiB raw before pruning"
  if (( check_remote )); then
    require_cmd curl jq
    curl --fail --silent --show-error --max-time 30 -A "${USER_AGENT}" "$ARTICLE_API" \
      | jq -r '"  live figshare: \(.title), published \(.published_date), license \(.license.name), \(.files|length) files, \([.files[].size]|add) bytes"'
  fi
}

case "$mode" in
  dry-run)
    echo "DRY RUN: nothing is downloaded. Pass --sample or --full to fetch."
    plan
    ;;
  sample)
    plan
    run_uv_script "$(dirname "$0")/samples.py" fetch-orcid --work "${WORK_DIR}"
    enforce_local_cap "${WORK_DIR}/orcid"
    ;;
  full)
    [[ -z "$out" ]] || die "--full never writes locally; use --dest s3://..."
    require_cloud_dest "$dest"
    require_cloud_job
    dest="${dest%/}"
    plan
    # read gives the last variable the rest of the line, so the URL keeps its "https:".
    while IFS=: read -r name bytes md5 url; do
      cloud_stream "$url" "${dest}/${name}" "$bytes" "$md5"
    done < <(selected)
    ;;
esac
