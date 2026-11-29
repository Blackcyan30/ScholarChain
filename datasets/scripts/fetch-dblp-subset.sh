#!/usr/bin/env bash
# Produce a bounded DBLP subset straight into S3. Owner: dataset-engineer.
#
# Default: dry run, prints the plan and the named bounds; fetches nothing.
#   --bound NAME      integrated-100k (102,000 works: the 100,000 floor plus a 2% margin)
#                     or burst-250k (255,000 works: the 250,000 floor plus a 2% margin)
#   --run             stream source | dblp_subset.py | scratch file | one put-object; cloud job only
#   --dest URI        s3://${RAW_BUCKET}/... prefix; default
#                     s3://${RAW_BUCKET}/dblp-subset/snapshot_date=2026-11-01/<bound>/
#   --source URI      only the pinned release URL (default) or the pinned s3:// copy,
#                     s3://${RAW_BUCKET}/dblp/snapshot_date=2026-11-01/dblp-2026-11-01.xml.gz
#                     (its size must equal the pinned release size, else refused)
#   --source-sha256 H sha256 of the pinned full file, when known (else recorded UNVERIFIED)
# Output keys under --dest: dblp-2026-11-01.<bound>.xml and dblp-2026-11-01.<bound>.manifest.json
# How it uploads: the subset is streamed to a temporary file in the cloud job's scratch
# directory (SCHOLARCHAIN_SCRATCH_DIR, else TMPDIR, else /tmp), at most 256 MiB
# (SCHOLARCHAIN_SUBSET_MAX_BYTES lowers or raises it, never above the 5 GiB single PUT
# limit); the producer computes the sha256 and byte count while streaming. One
# put-object with --checksum-algorithm SHA256 --checksum-sha256 and --if-none-match '*'
# writes the final key (S3 then stores a FULL_OBJECT SHA-256, which the launcher checks;
# a multipart upload never has one). head-object --checksum-mode ENABLED must return the
# same ChecksumSHA256 and ChecksumType FULL_OBJECT before the manifest is written, last.
# The temporary file is removed on success and on failure. The dblp-subset prefix is
# create-only, so a failed run leaves no object to delete and a rerun needs a new key.
# Needs Python 3.7 or newer.
# Reads only as much of the source as the bound needs; curl is cut when the producer exits.
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"

SNAPSHOT="2026-11-01"
RELEASE_URL="https://drops.dagstuhl.de/storage/artifacts/dblp/xml/2026/dblp-2026-11-01.xml.gz"
RELEASE_BYTES=1116142729   # pinned size of dblp-2026-11-01.xml.gz (manifest expected_bytes)
PRODUCER="${DATASETS_DIR}/scripts/dblp_subset.py"

mode="dry-run"; bound=""; dest=""; source_uri="$RELEASE_URL"; source_sha="UNVERIFIED: not published for the release"
while [[ $# -gt 0 ]]; do
  case "$1" in
    --dry-run) mode="dry-run" ;;
    --run) mode="run" ;;
    --bound) bound="${2:?--bound needs a value}"; shift ;;
    --dest) dest="${2:?--dest needs a value}"; shift ;;
    --source) source_uri="${2:?--source needs a value}"; shift ;;
    --source-sha256) source_sha="${2:?--source-sha256 needs a value}"; shift ;;
    -h|--help) sed -n '2,27p' "$0"; exit 0 ;;
    *) die "unknown argument: $1" ;;
  esac
  shift
done

case "$bound" in
  integrated-100k) works=102000; max_time=1800 ;;
  burst-250k) works=255000; max_time=3600 ;;
  "") works="" ;;
  *) die "unknown --bound $bound (integrated-100k or burst-250k)" ;;
esac
pinned_s3="s3://${RAW_BUCKET:-}/dblp/snapshot_date=${SNAPSHOT}/dblp-${SNAPSHOT}.xml.gz"
if [[ "$source_uri" != "$RELEASE_URL" && ( -z "${RAW_BUCKET:-}" || "$source_uri" != "$pinned_s3" ) ]]; then
  die "--source must be the pinned release URL ${RELEASE_URL} or the pinned copy s3://\${RAW_BUCKET}/dblp/snapshot_date=${SNAPSHOT}/dblp-${SNAPSHOT}.xml.gz (got ${source_uri})"
fi

if [[ "$mode" == "dry-run" ]]; then
  echo "DRY RUN: nothing is fetched. Bounds: integrated-100k = 102000 works, burst-250k = 255000 works (floor plus 2%)."
  echo "  source: ${source_uri}"
  echo "  would write: s3://\${RAW_BUCKET}/dblp-subset/snapshot_date=${SNAPSHOT}/<bound>/dblp-${SNAPSHOT}.<bound>.xml (+ .manifest.json)"
  exit 0
fi

[[ -n "$bound" ]] || die "--run needs --bound"
[[ -n "$dest" ]] || dest="s3://${RAW_BUCKET:-}/dblp-subset/snapshot_date=${SNAPSHOT}/${bound}/"
require_cloud_dest "$dest"
require_cloud_job
require_cmd python3
python3 -c 'import sys; sys.exit(0 if sys.version_info >= (3, 7) else 1)' \
  || die "python3 3.7 or newer is required"
dest="${dest%/}"
base="dblp-${SNAPSHOT}.${bound}"
xml_uri="${dest}/${base}.xml"
man_uri="${dest}/${base}.manifest.json"
s3_key="${xml_uri#s3://*/}"
xml_bucket="${xml_uri#s3://}"; xml_bucket="${xml_bucket%%/*}"
SINGLE_PUT_LIMIT=$((5 * 1024 * 1024 * 1024))
max_bytes="${SCHOLARCHAIN_SUBSET_MAX_BYTES:-$((256 * 1024 * 1024))}"
[[ "$max_bytes" =~ ^[0-9]+$ ]] || die "SCHOLARCHAIN_SUBSET_MAX_BYTES must be a number of bytes"
(( max_bytes <= SINGLE_PUT_LIMIT )) \
  || die "the subset bound ${max_bytes} bytes exceeds the 5 GiB single PutObject limit (${SINGLE_PUT_LIMIT}); refusing"
work="$(mktemp -d "${SCHOLARCHAIN_SCRATCH_DIR:-${TMPDIR:-/tmp}}/dblp-subset.XXXXXX")"
subset_file="${work}/${base}.xml"   # the scratch copy, removed by the trap on every exit
trap 'rm -rf "$work"; rm -f "$RUN_MARK"' EXIT

# s3_head_size URI: object size from head-object
s3_head_size() {
  local u="${1#s3://}" b k
  b="${u%%/*}"; k="${u#*/}"
  aws s3api head-object --bucket "$b" --key "$k" --query ContentLength --output text
}

if [[ "$source_uri" == s3://* ]]; then
  src_size="$(s3_head_size "$source_uri")" || die "cannot read the size of $source_uri"
  [[ "$src_size" == "$RELEASE_BYTES" ]] \
    || die "$source_uri is ${src_size} bytes, the pinned release is ${RELEASE_BYTES}; refusing"
fi

log "streaming ${source_uri} -> ${subset_file} (${works} works, at most ${max_bytes} bytes)"
if [[ "$source_uri" == s3://* ]]; then
  reader=(aws s3 cp "$source_uri" -)
else
  reader=(curl --fail --silent --show-error --location --retry 3 \
    --speed-limit 10240 --speed-time 120 --max-time "$max_time" -A "${USER_AGENT}" "$source_uri")
fi
set +e
# head -c cuts the stream one byte past the cap, so a runaway subset cannot fill the scratch disk.
"${reader[@]}" | python3 -I "$PRODUCER" --bound "$bound" --snapshot-label "$SNAPSHOT" \
    --source-uri "$source_uri" --source-sha256 "$source_sha" --s3-key "$s3_key" \
    --manifest-out "${work}/manifest.json" \
  | head -c "$((max_bytes + 1))" > "$subset_file"
rcs=("${PIPESTATUS[@]}")
set -e
got_bytes="$(wc -c < "$subset_file" | tr -d ' ')"
if (( got_bytes > max_bytes )); then
  die "the subset exceeds ${max_bytes} bytes; refusing to upload (the single PutObject limit is ${SINGLE_PUT_LIMIT}); nothing written to S3"
fi
# The producer closes its input once it has enough, so the reader (curl 23 or 56, or
# aws s3 cp cut by SIGPIPE) ending early is expected and ignored; the producer (a short or
# malformed input exits non-zero) decides success, and so does the scratch write.
if (( rcs[1] != 0 || rcs[2] != 0 )); then
  die "producer exit ${rcs[1]}, scratch write exit ${rcs[2]}; nothing written to S3"
fi
read -r want_bytes want_hex < <(python3 -I -c 'import json,sys; m=json.load(open(sys.argv[1])); print(m["bytes"], m["sha256"])' "${work}/manifest.json")
[[ "$got_bytes" == "$want_bytes" ]] \
  || die "scratch file is ${got_bytes} bytes, the producer counted ${want_bytes}; nothing written to S3"
want_b64="$(python3 -I -c 'import base64,sys; print(base64.b64encode(bytes.fromhex(sys.argv[1])).decode())' "$want_hex")"

aws s3api put-object --bucket "$xml_bucket" --key "$s3_key" --body "$subset_file" \
    --checksum-algorithm SHA256 --checksum-sha256 "$want_b64" --if-none-match '*' >/dev/null \
  || die "put-object of ${xml_uri} failed (an existing key is refused by --if-none-match); no manifest written"
got_sum="$(aws s3api head-object --bucket "$xml_bucket" --key "$s3_key" --checksum-mode ENABLED \
    --query '[ChecksumSHA256, ChecksumType, ContentLength]' --output text 2>/dev/null || true)"
want_sum="${want_b64}"$'\t'"FULL_OBJECT"$'\t'"${want_bytes}"
[[ "$got_sum" == "$want_sum" ]] \
  || die "head-object returned '${got_sum:-none}', wanted '${want_sum}' (ChecksumSHA256, ChecksumType, ContentLength); no manifest written"
man_key="${man_uri#s3://*/}"
man_b64="$(python3 -I -c 'import base64,hashlib,sys; print(base64.b64encode(hashlib.sha256(open(sys.argv[1],"rb").read()).digest()).decode())' "${work}/manifest.json")"
aws s3api put-object --bucket "$xml_bucket" --key "$man_key" --body "${work}/manifest.json" \
    --checksum-algorithm SHA256 --checksum-sha256 "$man_b64" --if-none-match '*' >/dev/null \
  || die "manifest write to ${man_uri} failed AFTER the XML was written: ${xml_uri} (key ${s3_key}) now exists and cannot be deleted by this pipeline; a rerun needs a new snapshot label or the human-only cleanup"
log "done: ${xml_uri} (${want_bytes} bytes, FULL_OBJECT SHA-256 ${want_b64} confirmed by head-object) and ${man_uri}"
