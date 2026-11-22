#!/usr/bin/env bash
# Self-test for validate-manifest.sh: a clean copy must pass, and each seeded defect must
# fail with the matching check. Owner: dataset-engineer. Works on a temporary copy only.
# Usage: bash datasets/scripts/selftest-validate-manifest.sh
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
require_cmd uv rsync sed

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
validator="${DATASETS_DIR}/scripts/validate_manifest.py"
failures=0

fresh_copy() {
  rm -rf "${tmp}/repo"; mkdir -p "${tmp}/repo"
  rsync -a --exclude .work --exclude __pycache__ "${DATASETS_DIR}/" "${tmp}/repo/datasets/"
}

run_validator() {
  run_uv_script "$validator" --repo-root "${tmp}/repo" \
    --manifest "${tmp}/repo/datasets/dataset-manifest.yaml" --skip-commands
}

expect() {
  # expect pass|fail LABEL GREP_PATTERN
  local want="$1" label="$2" pattern="$3" out rc=0
  out="$(run_validator 2>&1)" || rc=$?
  if [[ "$want" == pass && $rc -eq 0 ]] || { [[ "$want" == fail && $rc -ne 0 ]] \
      && grep -q -- "$pattern" <<<"$out"; }; then
    echo "ok    ${label}"
  else
    echo "NOT OK ${label} (exit ${rc})"; grep -E '^(FAIL|RESULT)' <<<"$out" | head -5
    failures=$((failures + 1))
  fi
}

fresh_copy
expect pass "clean copy passes" ""

fresh_copy
# Rename the first update_strategy key (the dblp entry); awk is portable across BSD and GNU.
m="${tmp}/repo/datasets/dataset-manifest.yaml"
awk '!done && /^    update_strategy:/ { sub(/update_strategy:/, "update_strategy_renamed:"); done = 1 }
  { print }' "$m" >"${m}.new" && mv "${m}.new" "$m"
expect fail "missing required field is caught" "FAIL  dblp: all .* required fields present"

fresh_copy
printf 'x' >>"${tmp}/repo/datasets/samples/crossref/crossref-works.jsonl"
expect fail "changed sample bytes are caught" "crossref-works.jsonl: sha256 matches"

fresh_copy
sed -i.bak 's/^      record_count: 586176148$/      record_count: "UNVERIFIED: selftest"/' \
  "${tmp}/repo/datasets/dataset-manifest.yaml"
expect fail "unlisted UNVERIFIED value is caught" "UNVERIFIED values are listed as unresolved"

fresh_copy
printf 'stray\n' >"${tmp}/repo/datasets/samples/stray.txt"
expect fail "unlisted sample file is caught" "no unlisted files under datasets/samples"

fresh_copy
sed -i.bak 's/^RELEASE_MD5=.*/RELEASE_MD5="00000000000000000000000000000000"/' \
  "${tmp}/repo/datasets/scripts/fetch-dblp.sh"
expect fail "script drifting from the manifest is caught" "fetch-dblp.sh pins"

fresh_copy
sed -i.bak 's/^        example: "0000-0001-7348-5625"$/        example: "0000-0001-7348-5626"/' \
  "${tmp}/repo/datasets/dataset-manifest.yaml"
expect fail "ORCID example with a bad check character is caught" "(orcid) example"

fresh_copy
# Seed a local --out write path back into a --full branch: the cloud-only rule must catch it.
sed -i.bak 's/^    require_cloud_dest "\$dest"$/    mkdir -p "$out"/' \
  "${tmp}/repo/datasets/scripts/fetch-orcid.sh"
expect fail "local --full write path is caught" "orcid: fetch-orcid.sh --full is cloud-only"

fresh_copy
sed -i.bak 's/^LOCAL_RUN_CAP_BYTES=.*/LOCAL_RUN_CAP_BYTES=$((500 * 1024 * 1024))/' \
  "${tmp}/repo/datasets/scripts/common.sh"
expect fail "local cap above 100 MiB is caught" "local run cap is at most 100 MiB"

fresh_copy
sed -i.bak 's/^SAMPLE_BYTE_CEILING=.*/SAMPLE_BYTE_CEILING=$((200 * 1024 * 1024))/' \
  "${tmp}/repo/datasets/scripts/common.sh"
expect fail "sample ceiling above the cap is caught" "sample ceiling is below the local run cap"

# --- common.sh behavior: cap and cloud_stream -------------------------------------------
# Runs in a subshell with a tiny cap; the pre-existing file must survive a breach.
cap_out="$(
  d="${tmp}/capdir"; mkdir -p "$d"; printf 'precious\n' >"${d}/notes.txt"
  sleep 1
  RUN_MARK="$(mktemp)"   # a run that starts after the pre-existing file was written
  sleep 1
  LOCAL_RUN_CAP_BYTES=100
  head -c 500 /dev/zero >"${d}/new.bin"
  ( enforce_local_cap "$d" ) 2>&1 || true
  [[ -f "${d}/notes.txt" && ! -e "${d}/new.bin" ]] && echo "CAP-OK" || echo "CAP-BAD"
)"
if grep -q "CAP-OK" <<<"$cap_out"; then echo "ok    cap breach keeps pre-existing files"
else echo "NOT OK cap breach keeps pre-existing files"; echo "$cap_out"; failures=$((failures + 1)); fi

# Stubbed aws and curl: a bad MD5 must leave no promoted object, a good one is promoted.
stub="${tmp}/stub"; store="${tmp}/store"; mkdir -p "$stub" "$store"
cat >"${stub}/curl" <<'STUB'
#!/usr/bin/env bash
printf 'hello release'
STUB
cat >"${stub}/aws" <<'STUB'
#!/usr/bin/env bash
# aws s3 cp - KEY ... | aws s3 mv A B | aws s3 rm KEY (objects are files under $STORE)
k() { printf '%s/%s' "$STORE" "$(printf '%s' "$1" | tr '/:' '__')"; }
case "$2" in
  cp) cat >"$(k "$4")" ;;
  mv) mv "$(k "$3")" "$(k "$4")" ;;
  ls) printf '2026-01-01 00:00:00 %s %s\n' "$(wc -c <"$(k "$3")" | tr -d ' ')" "$3" ;;
  rm) rm -f "$(k "$3")" ;;
esac
STUB
chmod +x "${stub}/curl" "${stub}/aws"
good_md5="$(printf 'hello release' | stream_md5)"
run_stream() { ( export STORE="$store" PATH="${stub}:${PATH}"; cloud_stream "http://x/r" "s3://b/r.gz" 13 "$1" ) >/dev/null 2>&1; }
rm -f "${store}"/*
if ! run_stream "00000000000000000000000000000000" && [[ -z "$(ls "$store")" ]]; then
  echo "ok    MD5 mismatch leaves no staging or promoted object"
else echo "NOT OK MD5 mismatch leaves no staging or promoted object"; failures=$((failures + 1)); fi
rm -f "${store}"/*
if run_stream "$good_md5" && [[ "$(ls "$store")" == "s3___b_r.gz" ]]; then
  echo "ok    matching MD5 promotes the staging object"
else echo "NOT OK matching MD5 promotes the staging object"; ls "$store"; failures=$((failures + 1)); fi

run_sized() { ( export STORE="$store" PATH="${stub}:${PATH}"; cloud_stream "http://x/r" "s3://b/r.gz" "$1" "-" check-size ) >/dev/null 2>&1; }
rm -f "${store}"/*
if ! run_sized 99 && [[ -z "$(ls "$store")" ]]; then
  echo "ok    size mismatch leaves no staging or promoted object"
else echo "NOT OK size mismatch leaves no staging or promoted object"; failures=$((failures + 1)); fi
rm -f "${store}"/*
if run_sized 13 && [[ "$(ls "$store")" == "s3___b_r.gz" ]]; then
  echo "ok    matching size promotes the staging object"
else echo "NOT OK matching size promotes the staging object"; failures=$((failures + 1)); fi

echo
if (( failures == 0 )); then echo "SELFTEST: PASS (15 cases)"; else echo "SELFTEST: FAIL (${failures})"; exit 1; fi
