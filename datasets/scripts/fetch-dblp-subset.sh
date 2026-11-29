#!/usr/bin/env bash
# Produce a bounded DBLP subset straight into S3. Owner: dataset-engineer.
#
# Default: dry run, prints the plan and the named bounds; fetches nothing.
#   --bound NAME      integrated-100k (102,000 works: the 100,000 floor plus a 2% margin)
#                     or burst-250k (255,000 works: the 250,000 floor plus a 2% margin)
#   --run             stream source | dblp_subset.py | S3; cloud job only, never local disk
#   --dest URI        s3://${RAW_BUCKET}/... prefix; default
#                     s3://${RAW_BUCKET}/dblp-subset/snapshot_date=2026-11-01/<bound>/
#   --source URI      only the pinned release URL (default) or the pinned s3:// copy,
#                     s3://${RAW_BUCKET}/dblp/snapshot_date=2026-11-01/dblp-2026-11-01.xml.gz
#                     (its size must equal the pinned release size, else refused)
#   --source-sha256 H sha256 of the pinned full file, when known (else recorded UNVERIFIED)
# Output keys under --dest: dblp-2026-11-01.<bound>.xml and dblp-2026-11-01.<bound>.manifest.json
# What is checked: the producer's sha256 and byte count are computed while streaming and
# recorded in the manifest; after the upload the object size from head-object must equal
# that byte count; the manifest is written last, so its presence means the XML object was
# uploaded with the recorded size. The sha256 is not re-read from S3 (head-object cannot
# give a whole-file sha256).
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
    -h|--help) sed -n '2,20p' "$0"; exit 0 ;;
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
staging="${xml_uri}.staging"
work="$(mktemp -d)"   # holds only the small manifest JSON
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

log "streaming ${source_uri} -> ${xml_uri} (${works} works)"
if [[ "$source_uri" == s3://* ]]; then
  reader=(aws s3 cp "$source_uri" -)
else
  reader=(curl --fail --silent --show-error --location --retry 3 \
    --speed-limit 10240 --speed-time 120 --max-time "$max_time" -A "${USER_AGENT}" "$source_uri")
fi
set +e
"${reader[@]}" | python3 -I "$PRODUCER" --bound "$bound" --snapshot-label "$SNAPSHOT" \
    --source-uri "$source_uri" --source-sha256 "$source_sha" --s3-key "$s3_key" \
    --manifest-out "${work}/manifest.json" \
  | aws s3 cp - "$staging"
rcs=("${PIPESTATUS[@]}")
set -e
# The producer closes its input once it has enough, so the reader (curl 23 or 56, or
# aws s3 cp cut by SIGPIPE) ending early is expected and ignored; the producer (a short or
# malformed input exits non-zero) and the upload, the last stage, decide success.
if (( rcs[1] != 0 || rcs[2] != 0 )); then
  aws s3 rm "$staging" >/dev/null 2>&1 || true
  die "producer exit ${rcs[1]}, upload exit ${rcs[2]}; staging object removed, nothing promoted"
fi
want_bytes="$(python3 -I -c 'import json,sys; print(json.load(open(sys.argv[1]))["bytes"])' "${work}/manifest.json")"
got_bytes="$(s3_head_size "$staging" 2>/dev/null || true)"
if [[ "$got_bytes" != "$want_bytes" ]]; then
  aws s3 rm "$staging" >/dev/null 2>&1 || true
  die "uploaded size ${got_bytes:-none} differs from the produced ${want_bytes} bytes; staging object removed, nothing promoted"
fi
aws s3 mv "$staging" "$xml_uri" >/dev/null || die "could not promote $staging"
aws s3 cp "${work}/manifest.json" "$man_uri" >/dev/null || die "could not write $man_uri"
log "done: ${xml_uri} (${want_bytes} bytes, size checked by head-object) and ${man_uri}; sha256 is the one computed while streaming, recorded in the manifest"
