#!/usr/bin/env bash
set -euo pipefail

if (( $# != 13 )); then
  printf '%s\n' '==> Expected thirteen pinned Hadoop step arguments' >&2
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
run_id=${13}

if [[ ! $revision =~ ^[0-9a-f]{40}$ || ! $account =~ ^[0-9]{12}$ ||
      ! $jar =~ ^[A-Za-z0-9][A-Za-z0-9._-]{0,79}[.]jar$ ||
      ! $run_id =~ ^[a-z0-9][a-z0-9-]{0,47}$ ||
      ! $source_sha =~ ^[0-9a-f]{64}$ ]]; then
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

printf '%s\n' '==> Run J01, J07, J08 and J09'
timeout --kill-after=10s 360s hadoop jar "$scratch/$jar" \
  scholarchain.hadoop.graphoutput.BoundedDblpGraphPipeline \
  --input "s3://$raw_bucket/$source_key" --source-sha256 "$source_sha" \
  --output-base "hdfs:///tmp/scholarchain/$run_id/hadoop" \
  --snapshot-label "$snapshot_label" --code-version "$revision" --reducers 1 \
  --result-file "$result_file"

printf '%s\n' '==> Publish and seal verified J09 bytes'
timeout --kill-after=10s 150s python3 -E -B "$scratch/scripts/lib/bounded_hadoop_publication.py" \
  publish --bucket "$curated_bucket" --expected-bucket-owner "$account" \
  --run-id "$run_id" --snapshot-label "$snapshot_label" --code-version "$revision" \
  --result-file "$result_file"
