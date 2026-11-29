#!/usr/bin/env bash
set -euo pipefail

if (( $# != 20 )); then
  printf '%s\n' '==> Expected twenty pinned Hadoop step arguments' >&2
  exit 2
fi

artifact_bucket=$1
curated_bucket=$2
account=$3
revision=$4
jar=$5
jar_sha=$6
publisher_sha=$7
ops_sha=$8
raw_bucket=$9
source_key=${10}
source_sha=${11}
snapshot_label=${12}
source_bytes=${13}
source_max_bytes=${14}
source_works=${15}
handoff_max_bytes=${16}
handoff_max_objects=${17}
hadoop_timeout=${18}
publish_timeout=${19}
run_id=${20}

if [[ ! $revision =~ ^[0-9a-f]{40}$ || ! $account =~ ^[0-9]{12}$ ||
      ! $jar =~ ^[A-Za-z0-9][A-Za-z0-9._-]{0,79}[.]jar$ ||
      ! $run_id =~ ^[a-z0-9][a-z0-9-]{0,47}$ ||
      ! $source_sha =~ ^[0-9a-f]{64}$ ||
      ! $source_key =~ ^[A-Za-z0-9_=./-]{1,250}[.]xml$ || $source_key == *..* ||
      ! $source_bytes =~ ^[1-9][0-9]{0,12}$ || ! $source_max_bytes =~ ^[1-9][0-9]{0,12}$ ||
      $source_bytes -gt 536870912 || $source_max_bytes -gt 536870912 ||
      ! $source_works =~ ^[0-9]{1,12}$ ||
      ! $handoff_max_bytes =~ ^[1-9][0-9]{0,12}$ || ! $handoff_max_objects =~ ^[1-9][0-9]{0,6}$ ||
      ! $hadoop_timeout =~ ^[1-9][0-9]{1,5}$ || ! $publish_timeout =~ ^[1-9][0-9]{1,4}$ ]]; then
  printf '%s\n' '==> Invalid pinned Hadoop step arguments' >&2
  exit 2
fi

umask 077
scratch=$(mktemp -d)
trap 'rm -rf -- "$scratch"' EXIT
mkdir -p -- "$scratch/scripts/lib"
result_file="$scratch/driver-result.json"

export AWS_MAX_ATTEMPTS=1 AWS_IGNORE_CONFIGURED_ENDPOINT_URLS=true AWS_PAGER=''

fetch_release_file() {
  local name=$1 digest=$2 destination=$3
  if [[ ! $digest =~ ^[A-Za-z0-9+/]{43}=$ ]]; then
    printf '==> Invalid SHA-256 for %s\n' "$name" >&2
    exit 2
  fi
  timeout --kill-after=5s 25s aws --region us-east-2 --no-cli-pager \
    --cli-connect-timeout 5 --cli-read-timeout 15 s3api get-object \
    --bucket "$artifact_bucket" --expected-bucket-owner "$account" \
    --key "releases/$revision/jobs/$name" "$destination" >/dev/null
  local actual
  actual=$(openssl dgst -sha256 -binary "$destination" | openssl base64 -A)
  if [[ $actual != "$digest" ]]; then
    printf '==> Release SHA-256 mismatch for %s\n' "$name" >&2
    exit 1
  fi
}

printf '%s\n' '==> Fetch and verify the bounded Hadoop release'
fetch_release_file "$jar" "$jar_sha" "$scratch/$jar"
fetch_release_file bounded_hadoop_publication.py "$publisher_sha" \
  "$scratch/scripts/lib/bounded_hadoop_publication.py"
fetch_release_file phase12_ops.py "$ops_sha" "$scratch/scripts/lib/phase12_ops.py"

printf '%s\n' '==> Verify the exact staged input object, its bound and its FULL_OBJECT SHA-256'
# S3 stores a FULL_OBJECT SHA-256 only for a single PutObject. A multipart upload (aws s3 cp -
# or aws s3 mv) has no full-object digest, so such an input is refused here, before any EMR work.
expected_checksum=$(python3 -E -B -c \
  'import base64, sys; print(base64.b64encode(bytes.fromhex(sys.argv[1])).decode())' "$source_sha")
staged=$(timeout --kill-after=5s 25s aws --region us-east-2 --no-cli-pager \
  --cli-connect-timeout 5 --cli-read-timeout 15 s3api head-object \
  --bucket "$raw_bucket" --expected-bucket-owner "$account" --key "$source_key" \
  --checksum-mode ENABLED --query '[ContentLength,ChecksumType,ChecksumSHA256]' --output text)
read -r staged_bytes staged_type staged_checksum <<<"$staged"
if [[ ! ${staged_bytes:-} =~ ^[0-9]+$ ]] || (( staged_bytes != source_bytes || staged_bytes > source_max_bytes )); then
  printf '==> Staged input size %s differs from the signed %s bytes or exceeds %s\n' \
    "${staged_bytes:-}" "$source_bytes" "$source_max_bytes" >&2
  exit 1
fi
if [[ ${staged_type:-} != FULL_OBJECT || ${staged_checksum:-} == None || -z ${staged_checksum:-} ]]; then
  printf '==> Staged input has no FULL_OBJECT SHA-256 (type %s); upload it with one single PutObject and --checksum-sha256, not in parts\n' \
    "${staged_type:-none}" >&2
  exit 1
fi
if [[ $staged_checksum != "$expected_checksum" ]]; then
  printf '==> Staged input SHA-256 differs from the signed %s\n' "$source_sha" >&2
  exit 1
fi

printf '%s\n' '==> Run J01, J07, J08 and J09'
timeout --kill-after=10s "${hadoop_timeout}s" hadoop jar "$scratch/$jar" \
  scholarchain.hadoop.graphoutput.BoundedDblpGraphPipeline \
  --input "s3://$raw_bucket/$source_key" --source-sha256 "$source_sha" \
  --output-base "hdfs:///tmp/scholarchain/$run_id/hadoop" \
  --snapshot-label "$snapshot_label" --code-version "$revision" --reducers 1 \
  --max-input-bytes "$source_bytes" --result-file "$result_file"

printf '%s\n' '==> Publish and seal verified J09 bytes'
timeout --kill-after=10s "${publish_timeout}s" python3 -E -B \
  "$scratch/scripts/lib/bounded_hadoop_publication.py" \
  publish --bucket "$curated_bucket" --expected-bucket-owner "$account" \
  --run-id "$run_id" --snapshot-label "$snapshot_label" --code-version "$revision" \
  --source-sha256 "$source_sha" --min-accepted-works "$source_works" \
  --max-bytes "$handoff_max_bytes" --max-objects "$handoff_max_objects" \
  --result-file "$result_file"
