# shellcheck shell=bash
# Shared helpers for the ScholarChain dataset scripts. Source it; do not execute it.
# Owner: dataset-engineer. Every fetch is bounded, resumable-safe and checksum-aware.

set -euo pipefail

DATASETS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO_ROOT="$(cd "${DATASETS_DIR}/.." && pwd)"
WORK_DIR="${SCHOLARCHAIN_DATASET_WORK:-${DATASETS_DIR}/.work}"
# A generic client name; never put a personal e-mail here (privacy rule).
# Crossref asks polite clients for a mailto; set CROSSREF_MAILTO yourself if you want one.
USER_AGENT="scholarchain-dataset-sampler/0.1"
# Hard ceiling for any single sample fetch, whatever flag is passed.
SAMPLE_BYTE_CEILING=$((32 * 1024 * 1024))
# Hard cap on local disk use per script run (human rule, 2026-11-21): --sample can never
# exceed it and nothing else may write bulk data locally. The Mac has about 2 GB free.
LOCAL_RUN_CAP_BYTES=$((100 * 1024 * 1024))

log() { printf '[%s] %s\n' "$(basename "$0")" "$*" >&2; }
die() { log "ERROR: $*"; exit 1; }

require_cmd() {
  local c
  for c in "$@"; do
    command -v "$c" >/dev/null 2>&1 || die "required command not found: $c"
  done
}

human_bytes() {
  awk -v b="$1" 'BEGIN {
    split("B KiB MiB GiB TiB", u, " "); i = 1
    while (b >= 1024 && i < 5) { b /= 1024; i++ }
    printf (i == 1 ? "%d %s" : "%.2f %s"), b, u[i]
  }'
}

# --full refuses local disk: it needs an s3:// destination under ${RAW_BUCKET}, and runs
# only inside a cloud job (SCHOLARCHAIN_CLOUD_JOB=1, set by the phase 15 job definition).
require_cloud_dest() {
  # require_cloud_dest DEST_URI
  local dest="$1"
  [[ -n "$dest" ]] || die '--full needs --dest s3://${RAW_BUCKET}/<dataset>/snapshot_date=<date>/ (it never writes to local disk)'
  [[ "$dest" == s3://* ]] || die "--full refuses local paths ($dest); give an s3:// URI built from \${RAW_BUCKET}"
  [[ -n "${RAW_BUCKET:-}" ]] || die 'RAW_BUCKET is not set; the destination must be s3://${RAW_BUCKET}/...'
  [[ "$dest" == "s3://${RAW_BUCKET}/"* ]] || die "destination must live under s3://\${RAW_BUCKET}/ (got $dest)"
}

require_cloud_job() {
  [[ "${SCHOLARCHAIN_CLOUD_JOB:-}" == "1" ]] \
    || die "--full runs only inside a cloud job (SCHOLARCHAIN_CLOUD_JOB=1, phase 15); refusing on this machine"
  require_cmd aws curl
  command -v md5sum >/dev/null 2>&1 || command -v md5 >/dev/null 2>&1 \
    || die "required command not found: md5sum or md5"
}

stream_md5() {
  # Reads stdin, prints its MD5 (GNU md5sum, or BSD md5 on macOS).
  if command -v md5sum >/dev/null 2>&1; then md5sum | awk '{print $1}'; else md5 -q; fi
}

cloud_stream() {
  # cloud_stream URL DEST_URI EXPECTED_BYTES EXPECTED_MD5|- [check-size]: curl straight into
  # S3, no local file. With a 5th argument "check-size" the staged object size, read back with
  # aws s3 ls, must equal EXPECTED_BYTES (else the staging object is deleted). The stream lands on a staging key (DEST.staging), its MD5 is verified when one is
  # given, and only then is it promoted to DEST; on any failure the staging object is
  # deleted so a corrupt release never sits under the raw prefix. Cloud job only.
  local url="$1" dest="$2" bytes="$3" md5="$4" chk="${5:-}" size
  local staging="${dest}.staging" work fifo got pid rc=0
  work="$(mktemp -d)"; fifo="${work}/md5.fifo"; mkfifo "$fifo"
  stream_md5 <"$fifo" >"${work}/md5.txt" &
  pid=$!
  curl --fail --silent --show-error --location --retry 3 -A "${USER_AGENT}" "$url" \
    | tee "$fifo" \
    | aws s3 cp - "$staging" --expected-size "$bytes" || rc=$?
  wait "$pid" || rc=$?
  got="$(cat "${work}/md5.txt" 2>/dev/null || true)"; rm -rf "$work"
  if (( rc != 0 )); then
    aws s3 rm "$staging" >/dev/null 2>&1 || true
    die "streaming $url failed (exit ${rc}); staging object removed"
  fi
  if [[ "$md5" != "-" && "$got" != "$md5" ]]; then
    aws s3 rm "$staging" >/dev/null 2>&1 || true
    die "MD5 mismatch streaming $url (got $got); staging object removed, nothing promoted"
  fi
  if [[ "$chk" == "check-size" ]]; then
    size="$(aws s3 ls "$staging" | awk '{print $3}')"
    if [[ "$size" != "$bytes" ]]; then
      aws s3 rm "$staging" >/dev/null 2>&1 || true
      die "size mismatch streaming $url (got ${size:-none}, expected $bytes); staging object removed, nothing promoted"
    fi
  fi
  aws s3 mv "$staging" "$dest" >/dev/null || die "could not promote $staging to $dest"
  log "streamed $url -> $dest (md5 ${got})"
}

# Files this run writes are those newer than this marker, created when common.sh is sourced.
# (Removed at exit; a fetch script that sets its own EXIT trap must also rm -f "$RUN_MARK".)
RUN_MARK="$(mktemp)"
trap 'rm -f "$RUN_MARK"' EXIT

enforce_local_cap() {
  # enforce_local_cap DIR: count only the files this run wrote (newer than RUN_MARK); when
  # they exceed the cap, delete just those files and fail. Pre-existing files and the
  # directory itself are never removed.
  local dir="$1" used
  [[ -d "$dir" ]] || return 0
  used="$(find "$dir" -type f -newer "$RUN_MARK" -exec wc -c {} + 2>/dev/null \
    | awk '$2 != "total" {s += $1} END {print s + 0}')"
  if (( used > LOCAL_RUN_CAP_BYTES )); then
    find "$dir" -type f -newer "$RUN_MARK" -delete
    die "this run wrote ${used} bytes under ${dir}, above the ${LOCAL_RUN_CAP_BYTES} byte cap; removed those files only"
  fi
  log "this run wrote ${used} bytes under ${dir}, under the $(human_bytes "$LOCAL_RUN_CAP_BYTES") cap"
}

sha256_of() { shasum -a 256 "$1" | awk '{print $1}'; }

md5_of() {
  if command -v md5sum >/dev/null 2>&1; then md5sum "$1" | awk '{print $1}'
  else md5 -q "$1"; fi
}

file_bytes() { wc -c <"$1" | tr -d ' '; }

curl_get() {
  # curl_get URL DEST [extra curl args...]: download to DEST.part, then move into place.
  local url="$1" dest="$2"; shift 2
  mkdir -p "$(dirname "$dest")"
  curl --fail --silent --show-error --location --retry 3 --retry-delay 2 \
    --max-time "${CURL_MAX_TIME:-120}" -A "${USER_AGENT}" "$@" -o "${dest}.part" "$url"
  mv "${dest}.part" "$dest"
}

remote_bytes() {
  # Content-Length of URL from a HEAD request (follows redirects), or "unknown".
  local n
  n="$(curl --silent --show-error --location --head --max-time 30 -A "${USER_AGENT}" "$1" \
    | tr -d '\r' | awk 'tolower($1) == "content-length:" {v = $2} END {print v}')"
  printf '%s\n' "${n:-unknown}"
}

fetch_verified() {
  # fetch_verified URL DEST EXPECTED_BYTES EXPECTED_MD5|-
  # Idempotent: an existing DEST with the right size (and MD5 when given) is kept.
  local url="$1" dest="$2" bytes="$3" md5="$4" chk="${5:-}" size
  if [[ -f "$dest" && "$(file_bytes "$dest")" == "$bytes" ]]; then
    if [[ "$md5" == "-" || "$(md5_of "$dest")" == "$md5" ]]; then
      log "kept existing $dest ($(human_bytes "$bytes"))"; return 0
    fi
    log "checksum mismatch on existing $dest, refetching"
  fi
  log "fetching $url -> $dest ($(human_bytes "$bytes"))"
  CURL_MAX_TIME=0 curl_get "$url" "$dest" --continue-at - || CURL_MAX_TIME=0 curl_get "$url" "$dest"
  [[ "$(file_bytes "$dest")" == "$bytes" ]] || die "size mismatch for $dest"
  if [[ "$md5" != "-" ]]; then
    [[ "$(md5_of "$dest")" == "$md5" ]] || die "MD5 mismatch for $dest"
  fi
  # "hash  name" format, so `shasum -a 256 -c` (or sha256sum -c) works in that folder.
  printf '%s  %s\n' "$(sha256_of "$dest")" "$(basename "$dest")" >"${dest}.sha256"
  log "verified $dest; $(cat "${dest}.sha256")"
}

run_uv_script() {
  # Run a PEP 723 Python script with uv in isolated mode.
  require_cmd uv
  PYTHONDONTWRITEBYTECODE=1 uv run --quiet --no-project --script "$@"
}
