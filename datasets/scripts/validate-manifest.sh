#!/usr/bin/env bash
# Validate datasets/dataset-manifest.yaml and datasets/samples. Owner: dataset-engineer.
# Usage, from any folder: bash datasets/scripts/validate-manifest.sh [--manifest PATH]
#                         [--repo-root DIR] [--skip-commands]
# Needs bash, uv (fetches the pinned pyyaml==6.0.3 on first use), xmllint and jq.
# Offline after the first run. Exit status 0 only when every check passes.
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
require_cmd uv xmllint jq
run_uv_script "$(dirname "${BASH_SOURCE[0]}")/validate_manifest.py" "$@"
